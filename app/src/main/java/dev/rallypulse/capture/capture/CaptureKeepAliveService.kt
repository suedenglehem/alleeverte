package dev.rallypulse.capture.capture

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import dev.rallypulse.capture.R

/**
 * Keep-alive foreground service for unattended capture runs (field finding,
 * Phase 0 on EMUI: the system kills background app processes, and a killed
 * process means the listener is unbound → silent capture gaps).
 *
 * Foreground + persistent notification: EMUI spares foreground processes, and
 * the visible notification is the honest indicator that capture is running —
 * never a "everything is fine" claim.
 */
class CaptureKeepAliveService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundCompat(buildNotification())
        // START_STICKY: if the system ever kills us, it recreates the service.
        return START_STICKY
    }

    private fun buildNotification(): Notification {
        val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    getString(R.string.keepalive_channel),
                    NotificationManager.IMPORTANCE_LOW, // silent, persistent
                ),
            )
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle(getString(R.string.keepalive_title))
            .setContentText(getString(R.string.keepalive_text))
            .setOngoing(true)
            .setSilent(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    override fun onDestroy() {
        // If the system destroys us, re-ask for the listener binding so the
        // next notification rebinds the capture pipeline.
        runCatching {
            android.service.notification.NotificationListenerService.requestRebind(
                android.content.ComponentName(this, CaptureListenerService::class.java),
            )
        }
        super.onDestroy()
    }

    private companion object {
        const val CHANNEL_ID = "capture_keepalive"
        const val NOTIFICATION_ID = 42
    }
}
