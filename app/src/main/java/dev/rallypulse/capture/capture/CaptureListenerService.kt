package dev.rallypulse.capture.capture

import android.content.ComponentName
import android.os.Build
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import kotlinx.coroutines.launch

/**
 * Phase 0 capture spike listener.
 *
 * Design rules (PRD 10.4):
 *  - the callback does minimal work: filter → normalize → enqueue; no parsing,
 *    no network, no model work here;
 *  - only target (WhatsApp) notifications keep their content; everything else
 *    is recorded as metadata only, and non-app notifications are ignored;
 *  - every accessor is guarded — a capture spike that crashes teaches nothing;
 *  - parameters are nullable (the framework declares them @Nullable on API 33+)
 *    and hidden/obscure members are read via reflection so this file compiles
 *    against any android.jar >= 26 and records null where the runtime lacks a
 *    field (PRD 5.4, 12).
 */
class CaptureListenerService : NotificationListenerService() {

    private val store: CaptureStore get() = CaptureStore.get(applicationContext)
    private val health: CaptureHealthMonitor get() = CaptureHealthMonitor.get(applicationContext)
    private val prefs: dev.rallypulse.capture.data.prefs.OnboardingStore by lazy {
        dev.rallypulse.capture.data.prefs.OnboardingStore(applicationContext)
    }
    private val repository: dev.rallypulse.capture.data.repository.CaptureRepository by lazy {
        dev.rallypulse.capture.data.repository.CaptureRepository(applicationContext)
    }
    private val ingestScope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO,
    )

    private fun isTarget(packageName: String?): Boolean =
        PureCapture.isTargetPackage(packageName, applicationContext.packageName)

    override fun onListenerConnected() {
        health.onListenerConnected()
        store.enqueue(
            CaptureRecord(
                kind = PayloadKind.LISTENER_CONNECTED,
                receivedAtEpochMs = System.currentTimeMillis(),
                contentStored = false,
            ),
        )
        // Snapshot of target notifications on the status bar at connect time:
        // shows bundling and what a listener sees on cold start (feasibility data).
        runCatching { activeNotificationsSnapshot() }
    }

    override fun onListenerDisconnected() {
        health.onListenerDisconnected()
        store.enqueue(
            CaptureRecord(
                kind = PayloadKind.LISTENER_DISCONNECTED,
                receivedAtEpochMs = System.currentTimeMillis(),
                contentStored = false,
            ),
        )
        // Request rebind (API 24+): keeps the spike alive across process death.
        runCatching { requestRebind(ComponentName(this, CaptureListenerService::class.java)) }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val receivedAt = System.currentTimeMillis()
        if (sbn == null) return

        // "suspendre" (user 2026-12-11): while the user suspended capture, the
        // listener stays bound (permission untouched) but records NOTHING.
        if (prefs.captureSuspended) return

        val pkg = runCatching { sbn.packageName }.getOrNull()
        val target = isTarget(pkg)

        if (!target) {
            val isAppNotification = if (Build.VERSION.SDK_INT >= 29)
                Reflection.callBoolean(sbn, "isAppNotification") ?: true
            else true
            if (!isAppNotification) return // system notifications: ignore entirely
            // Discard content, keep metadata only (PRD 11: no unrelated retention).
            store.enqueue(
                CaptureRecord(
                    kind = PayloadKind.NON_TARGET_METADATA,
                    receivedAtEpochMs = receivedAt,
                    packageName = pkg,
                    contentStored = false,
                    contentCompleteness = ContentCompleteness.PARTIAL_METADATA_ONLY,
                ),
            )
            return
        }

        val record = runCatching {
            NotificationExtrasExtractor.extract(sbn, receivedAt, applicationContext)
        }.getOrNull() ?: CaptureRecord(
            kind = PayloadKind.POSTED,
            receivedAtEpochMs = receivedAt,
            packageName = pkg,
            contentCompleteness = ContentCompleteness.UNKNOWN,
            contentStored = false,
        )

        if (!store.acceptByDedupe(record.dedupeKey)) return
        store.enqueue(record)
        // Phase 1: persist to Room off the callback thread (PRD 10.4 — the
        // callback does minimal work; ingest never blocks notification delivery).
        ingestScope.launch {
            runCatching { repository.ingest(record) }
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        if (sbn == null) return
        val pkg = runCatching { sbn.packageName }.getOrNull()
        if (!isTarget(pkg)) return
        val key = if (Build.VERSION.SDK_INT >= 29) runCatching { sbn.key }.getOrNull() else null
        store.enqueue(
            CaptureRecord(
                kind = PayloadKind.REMOVED,
                receivedAtEpochMs = System.currentTimeMillis(),
                packageName = pkg,
                notificationKey = key,
                groupKey = runCatching { sbn.groupKey }.getOrNull(),
                contentStored = false,
                contentCompleteness = ContentCompleteness.PARTIAL_METADATA_ONLY,
            ),
        )
    }

    private fun activeNotificationsSnapshot() {
        // getActiveNotifications() reached reflectively: public API 23, absent
        // from some SDK jars. Returns null where unavailable.
        val array = Reflection.callAny(this, "getActiveNotifications")
            as? Array<StatusBarNotification> ?: return
        array.filter { PureCapture.isTargetPackage(runCatching { it.packageName }.getOrNull()) }
            .forEach { sbn ->
                val record = runCatching {
                    NotificationExtrasExtractor.extract(sbn, System.currentTimeMillis(), applicationContext)
                }.getOrNull() ?: return@forEach
                store.enqueue(record)
            }
    }
}
