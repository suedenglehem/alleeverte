package dev.rallypulse.capture.capture

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.service.notification.NotificationListenerService
import dev.rallypulse.capture.AppRuntime
import dev.rallypulse.capture.data.prefs.OnboardingStore

/**
 * THE ON-PHONE KEEPER (user 2026-12-19: "keeper loop should be running on
 * P30!"). A non-rooted phone runs no shell subprocess — JobScheduler is the
 * Android-native equivalent: the system starts the app for each job, and a
 * job context is EXEMPT from the Android 10 background rule that silently
 * fails the alarm receiver's startForegroundService (dumpsys 2026-12-19: the
 * keep-alive ServiceRecord was missing after alarm fires).
 *
 * Every job (≥ 15 min, the JobScheduler minimum): ensure the keep-alive
 * foreground service runs (capture process EMUI spares), request the
 * listener rebind (capture pipeline), keep the periodic job scheduled.
 * setPersisted(true) → the job SURVIVES PHONE REBOOT (needs
 * RECEIVE_BOOT_COMPLETED, already declared).
 *
 * Limits stated honestly: EMUI force-stop removes the app's jobs AND alarms
 * (Android policy — nothing inside an app survives force-stop on a non-rooted
 * phone). Recovery paths after a force-stop: listener rebind wake, boot
 * receiver, START_STICKY, and the alarm chain re-arming at process start.
 *
 * [scheduleNow] = one-shot job: the watchdog receiver calls it after every
 * fire, so the service start runs in a job context (allowed) — the alarm
 * wake's best-effort startForegroundService is then backed by a guaranteed one.
 */
object CaptureKeeperJob {

    private const val JOB_PERIODIC = 71
    private const val JOB_ONCE = 72

    private fun scheduler(context: Context): JobScheduler? =
        context.getSystemService(JobScheduler::class.java)

    /** Arm the periodic keeper (every ≥ 15 min — JobScheduler's floor). */
    fun ensureScheduled(context: Context) {
        val jm = scheduler(context) ?: return
        if (jm.allPendingJobs.any { it.id == JOB_PERIODIC }) return
        val periodMs = 15L * 60_000L
        val info = JobInfo.Builder(JOB_PERIODIC, ComponentName(context, CaptureKeeperJobService::class.java))
            .setPeriodic(periodMs)
            .setPersisted(true)
            .build()
        runCatching { jm.schedule(info) }
            .onSuccess { android.util.Log.i(TAG, "periodic keeper scheduled") }
            .onFailure { android.util.Log.w(TAG, "schedule: ${it.message?.take(120)}") }
    }

    /** One-shot job NOW (service-start-exempt context). */
    fun scheduleNow(context: Context) {
        val jm = scheduler(context) ?: return
        val info = JobInfo.Builder(JOB_ONCE, ComponentName(context, CaptureKeeperJobService::class.java)).build()
        runCatching { jm.schedule(info) }
    }

    fun cancel(context: Context) {
        runCatching { scheduler(context)?.cancel(JOB_PERIODIC) }
        runCatching { scheduler(context)?.cancel(JOB_ONCE) }
    }

    internal const val TAG = "KEEPERJOB"
}

/** The job body: keep-alive + listener rebind — the phone-side keeper tick. */
class CaptureKeeperJobService : JobService() {

    override fun onStartJob(params: JobParameters?): Boolean {
        val prefs = OnboardingStore(this)
        android.util.Log.i(CaptureKeeperJob.TAG, "job ${params?.jobId}")
        // User stop (Paramètres → "Arrêter l'appli"): stay down — cancel the
        // periodic job, otherwise a re-arm brings the app back in one period.
        if (prefs.appStopped) {
            CaptureKeeperJob.cancel(this)
            return false
        }
        if (!prefs.watchdogEnabled) {
            CaptureKeeperJob.cancel(this)
            return false
        }
        runCatching {
            startForegroundService(Intent(this, CaptureKeepAliveService::class.java))
        }.onFailure { android.util.Log.w(CaptureKeeperJob.TAG, "startForegroundService: ${it.message?.take(120)}") }
        runCatching {
            NotificationListenerService.requestRebind(
                ComponentName(this, CaptureListenerService::class.java),
            )
        }
        // Extraction wake (2026-12-21): the keeper's system wake drives the
        // engine's gated tick too — the 15-min coroutine delay can sit frozen
        // in EMUI doze, this wake cannot. The run continues on the engine's
        // own scope; the keep-alive service just re-assured keeps the process
        // spared for its minutes.
        AppRuntime.wakeTick?.invoke()
        CaptureKeeperJob.ensureScheduled(this)
        return false // synchronous — nothing running after return
    }

    override fun onStopJob(params: JobParameters?): Boolean = true // reschedule
}
