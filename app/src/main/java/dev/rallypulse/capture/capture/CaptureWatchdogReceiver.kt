package dev.rallypulse.capture.capture

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.service.notification.NotificationListenerService
import androidx.core.app.NotificationCompat
import dev.rallypulse.capture.R
import dev.rallypulse.capture.data.prefs.OnboardingStore

/**
 * Watchdog fire (user 2026-12-15: "capture of messages stops without any
 * reason! is there any way to restart app periodically?"). Each alarm wake:
 *  1. the keep-alive foreground service is re-assured (EMUI spares FG processes);
 *  2. the notification listener re-bind is requested (the capture pipeline);
 *  3. when the user enabled "relancer l'écran" — a full-screen-intent
 *     notification brings the UI back (EMUI 10 honors it; the tap path works
 *     everywhere);
 *  4. the next alarm is chained, and a log line makes every wake visible
 *     (logcat WATCHDOG + the /health diagnostics).
 */
class CaptureWatchdogReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val prefs = OnboardingStore(context)
        android.util.Log.i("WATCHDOG", "fire ${System.currentTimeMillis()}")
        // User stop (Paramètres → "Arrêter l'appli"): stay down — cancel the
        // alarm chain and the keeper job, no rebind, no UI raise.
        if (prefs.appStopped) {
            CaptureWatchdog.cancel(context)
            CaptureKeeperJob.cancel(context)
            return
        }
        if (!prefs.watchdogEnabled) {
            CaptureWatchdog.cancel(context)
            return
        }
        runCatching {
            context.startForegroundService(
                Intent(context, CaptureKeepAliveService::class.java),
            )
        }
        runCatching {
            NotificationListenerService.requestRebind(
                ComponentName(context, CaptureListenerService::class.java),
            )
        }
        if (prefs.watchdogUiRestart) runCatching { raiseUi(context) }
        // A job context is exempt from the Android 10 background rule, so the
        // keeper job is what actually guarantees the keep-alive starts on a
        // headless alarm fire (the startForegroundService above is best-effort).
        CaptureKeeperJob.scheduleNow(context)
        CaptureWatchdog.rescheduleAfterFire(context)
    }

    private fun raiseUi(context: Context) {
        val launch = Intent(context, dev.rallypulse.capture.MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val pi = PendingIntent.getActivity(
            context, 1, launch,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    context.getString(R.string.watchdog_channel),
                    NotificationManager.IMPORTANCE_LOW,
                ),
            )
        }
        val n = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle(context.getString(R.string.watchdog_title))
            .setContentText(context.getString(R.string.watchdog_text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setFullScreenIntent(pi, true)
            .setAutoCancel(true)
            .build()
        manager.notify(NOTIFICATION_ID, n)
    }

    private companion object {
        const val CHANNEL_ID = "capture_watchdog"
        const val NOTIFICATION_ID = 43
    }
}

/** Boot → re-arm the watchdog (alarms die with a reboot; the pref survives). */
class CaptureBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED) return
        val prefs = OnboardingStore(context)
        if (prefs.watchdogEnabled && !prefs.appStopped) {
            CaptureWatchdog.schedule(context, prefs.llmPeriodMinutes)
            android.util.Log.i("WATCHDOG", "armed on boot")
        }
    }
}
