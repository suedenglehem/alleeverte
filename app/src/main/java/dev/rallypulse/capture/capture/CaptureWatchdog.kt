package dev.rallypulse.capture.capture

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import dev.rallypulse.capture.data.prefs.OnboardingStore

/**
 * Capture watchdog (user 2026-12-15: "capture of messages stops without any
 * reason! is there any way to restart app periodically?").
 *
 * WHY: on EMUI the notification listener is bound by the system's goodwill.
 * When EMUI unbinds it (battery optimization, aggressive kills) capture goes
 * DARK while the app looks fine — requestRebind is best-effort and often
 * ignored. An alarm is the one primitive EMUI respects: it fires even after
 * the process was killed, waking everything back up.
 *
 * Every fire (CaptureWatchdogReceiver): ensure the keep-alive foreground
 * service is running, request the listener rebind, optionally relaunch the
 * UI, log the wake for debug (/health). The engine's own loop lives as long
 * as the process — the watchdog's job is keeping the process alive and the
 * listener bound.
 *
 * Schedule: exact-and-allow-while-idle when the device allows exact alarms
 * (user 2026-12-15 accepts battery cost for reliability), else a repeating
 * inexact alarm. Reschedules itself after every fire (chained exact alarms)
 * and on boot (CaptureBootReceiver).
 */
object CaptureWatchdog {

    private const val ACTION_FIRE = "dev.rallypulse.capture.WATCHDOG_FIRE"

    private fun intent(context: Context) = Intent(context, CaptureWatchdogReceiver::class.java)
        .setAction(ACTION_FIRE)

    private fun pi(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context, 0, intent(context),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    /** (Re)arm the watchdog every [minutes] minutes (same floor as the LLM period). */
    fun schedule(context: Context, minutes: Int) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val periodMs = minutes.coerceAtLeast(5) * 60_000L
        val next = System.currentTimeMillis() + periodMs
        runCatching {
            if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) {
                // OEM blocks exact alarms → repeating inexact is the best available.
                am.setRepeating(AlarmManager.RTC_WAKEUP, next, periodMs, pi(context))
            } else if (Build.VERSION.SDK_INT >= 23) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pi(context))
            } else {
                am.setExact(AlarmManager.RTC_WAKEUP, next, pi(context))
            }
        }
        OnboardingStore(context).watchdogNextMs = next
    }

    fun cancel(context: Context) {
        runCatching {
            (context.getSystemService(Context.ALARM_SERVICE) as AlarmManager).cancel(pi(context))
        }
        OnboardingStore(context).watchdogNextMs = 0L
    }

    /** Called by the receiver: chain the next exact alarm (repeating alarms
     *  are inexact on API 19+, chaining keeps the period precise). */
    fun rescheduleAfterFire(context: Context) {
        val prefs = OnboardingStore(context)
        if (prefs.watchdogEnabled) schedule(context, prefs.llmPeriodMinutes)
    }
}
