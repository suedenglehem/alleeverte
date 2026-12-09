package dev.rallypulse.capture.capture

import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import dev.rallypulse.capture.data.db.RallyPulseDatabase
import dev.rallypulse.capture.data.db.SourceGroupEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

/**
 * Continuous capture-health state for the UI (PRD 9.5: the app must know and
 * show when capture is degraded — muted groups, DND, unbound listener, app
 * killed by the OEM — never present a green "all good" state on weak evidence).
 *
 * Wording rule (PRD 9.5): health is expressed as *observed signals only*.
 * Absence of notifications is NOT proof of absence of messages, so degraded
 * states read as "capture degraded / unverified", never "no messages".
 */
class CaptureHealthMonitor private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val db = RallyPulseDatabase.get(appContext)

    private val _permissionGranted = MutableStateFlow(permissionGranted(appContext))
    private val _listenerConnected = MutableStateFlow(false)

    val permissionGranted: StateFlow<Boolean> = _permissionGranted.asStateFlow()

    /** True between a LISTENER_CONNECTED and the next LISTENER_DISCONNECTED. */
    val listenerConnected: StateFlow<Boolean> = _listenerConnected.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val health: StateFlow<CaptureHealth> = combine(
        db.sourceGroups().observeAll(),
        db.notifications().observeLastReceivedMs(),
        db.messages().observeCount(),
        _permissionGranted,
        _listenerConnected,
    ) { groups, lastMs, messageCount, granted, connected ->
        CaptureHealth(
            permissionGranted = granted,
            listenerConnected = connected,
            lastNotificationMs = lastMs,
            messageCount = messageCount,
            groupSilencesMs = groups.associate { g ->
                g.id to db.sourceGroups().lastObservedNotificationMs(g.id)?.let { System.currentTimeMillis() - it }
            },
        ).withState()
    }.stateIn(scope, SharingStarted.WhileSubscribed(5_000), CaptureHealth.initial())

    /** Re-reads the grant state (call on app foreground / periodic UI tick). */
    fun refreshPermission() {
        _permissionGranted.value = permissionGranted(appContext)
    }

    /** Called by the listener on connect/disconnect — single source for binding state. */
    fun onListenerConnected() {
        _listenerConnected.value = true
    }

    fun onListenerDisconnected() {
        _listenerConnected.value = false
    }

    companion object {
        fun permissionGranted(context: Context): Boolean {
            val enabled = Settings.Secure.getString(
                context.contentResolver,
                "enabled_notification_listeners",
            ).orEmpty()
            val component = ComponentName(context, CaptureListenerService::class.java).flattenToString()
            return enabled.split(':').any { it == component || it.endsWith(component) }
        }

        @Volatile
        private var instance: CaptureHealthMonitor? = null

        fun get(context: Context): CaptureHealthMonitor = instance ?: synchronized(this) {
            instance ?: CaptureHealthMonitor(context).also { instance = it }
        }
    }
}

enum class CaptureState { HEALTHY, STALLED, SILENT, LISTENER_UNBOUND, NO_PERMISSION }

data class CaptureHealth(
    val permissionGranted: Boolean,
    val listenerConnected: Boolean,
    val lastNotificationMs: Long?,
    val messageCount: Int,
    val groupSilencesMs: Map<Long, Long?>,
    val state: CaptureState = CaptureState.NO_PERMISSION,
) {
    val minutesSinceLastNotification: Long? =
        lastNotificationMs?.let { (System.currentTimeMillis() - it) / 60_000 }

    fun withState(now: Long = System.currentTimeMillis()): CaptureHealth = copy(
        state = when {
            !permissionGranted -> CaptureState.NO_PERMISSION
            !listenerConnected -> CaptureState.LISTENER_UNBOUND
            else -> {
                val quietMs = maxOf(
                    lastNotificationMs?.let { now - it } ?: 0L,
                    groupSilencesMs.values.mapNotNull { it }.maxOrNull() ?: 0L,
                )
                when {
                    quietMs < 60 * 60_000L -> CaptureState.HEALTHY
                    quietMs < 24 * 60 * 60_000L -> CaptureState.STALLED
                    else -> CaptureState.SILENT
                }
            }
        },
    )

    companion object {
        fun initial() = CaptureHealth(
            permissionGranted = false,
            listenerConnected = false,
            lastNotificationMs = null,
            messageCount = 0,
            groupSilencesMs = emptyMap(),
        )
    }
}
