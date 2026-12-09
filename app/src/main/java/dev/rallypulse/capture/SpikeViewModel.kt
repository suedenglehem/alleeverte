package dev.rallypulse.capture

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.service.notification.NotificationListenerService
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.rallypulse.capture.capture.CaptureListenerService
import dev.rallypulse.capture.capture.CaptureRecord
import dev.rallypulse.capture.capture.CaptureStore
import dev.rallypulse.capture.util.LocalNotifier
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

data class SpikeUiState(
    val permissionGranted: Boolean = false,
    val records: List<CaptureRecord> = emptyList(),
    val totalLines: Int = 0,
    val fileLabel: String = "",
)

class SpikeViewModel(application: Application) : AndroidViewModel(application) {

    private val store = CaptureStore.get(application)
    private val json = Json { ignoreUnknownKeys = true }

    private val _state = MutableStateFlow(SpikeUiState())
    val state: StateFlow<SpikeUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            while (isActive) {
                refresh()
                delay(1000)
            }
        }
    }

    private suspend fun refresh() {
        val permission = notificationAccessGranted(getApplication())
        val records = withContext(Dispatchers.IO) {
            runCatching {
                store.file().readLines().mapNotNull { line ->
                    runCatching { json.decodeFromString<CaptureRecord>(line) }.getOrNull()
                }
            }.getOrDefault(emptyList())
        }
        _state.value = SpikeUiState(
            permissionGranted = permission,
            records = records,
            totalLines = records.size,
            fileLabel = store.fileLabel(),
        )
    }

    fun notificationAccessGranted(context: Context): Boolean {
        val enabled = Settings.Secure.getString(
            context.contentResolver,
            "enabled_notification_listeners",
        ).orEmpty()
        val component = ComponentName(context, CaptureListenerService::class.java).flattenToString()
        return enabled.split(':').any { it == component || it.endsWith(component) }
    }

    fun openNotificationAccessSettings() {
        val context = getApplication<Application>()
        val intent = Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
            .onFailure {
                // Some OEMs lack the standard screen: open system settings generally.
                runCatching {
                    context.startActivity(
                        Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }
            }
    }

    fun sendTestPlain() = LocalNotifier.postPlain(
        getApplication(),
        "Club Ping (spike test)",
        "Pierre: je viens ce soir vers 19h.",
    )

    fun sendTestMessaging() = LocalNotifier.postMessagingStyle(
        getApplication(),
        "Club Ping — test",
        listOf(
            Triple("Pierre", "je serai là demain à 18h", System.currentTimeMillis()),
            Triple("Marie", "moi pas avant 20h", System.currentTimeMillis()),
        ),
    )

    fun sendTestBundle() = LocalNotifier.postBundle(getApplication())

    fun sendTestLong() = LocalNotifier.postLongMessage(getApplication())

    fun clearLog() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { store.reset() }
            refresh()
        }
    }

    fun exportFile(): android.net.Uri? = runCatching {
        val context = getApplication<Application>()
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val out = java.io.File(
            java.io.File(context.cacheDir, "export").apply { mkdirs() },
            "capture_report_$stamp.jsonl",
        )
        store.file().copyTo(out, overwrite = true)
        androidx.core.content.FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            out,
        )
    }.getOrNull()
}

/** Stable reference to the listener class for component-name checks. */
object CaptureListenerServiceRef {
    val value: Class<out NotificationListenerService> =
        dev.rallypulse.capture.capture.CaptureListenerService::class.java
}
