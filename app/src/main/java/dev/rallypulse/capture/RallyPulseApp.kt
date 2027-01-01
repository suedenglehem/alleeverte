package dev.rallypulse.capture

import android.app.Application
import dev.rallypulse.capture.capture.CaptureKeeperJob
import dev.rallypulse.capture.capture.CaptureWatchdog
import dev.rallypulse.capture.data.extract.AutoExtractionEngine
import dev.rallypulse.capture.data.prefs.OnboardingStore

/**
 * Process-lifetime owner of the background auto-extraction engine
 * (user 2026-12-13: "app has been running the whole day, llm hasn't been
 * fired a single time" — the ticker lived in the Activity-scoped ViewModel
 * and died whenever the app left the foreground).
 *
 * The engine ticks on the prefs' period, cooperates with the UI ticker
 * through [AppRuntime], and runs extraction in-process (LiteRT-LM: on-device
 * only, never a background download; DeepSeek obeys the UI's existing rules).
 */
class RallyPulseApp : Application() {

    override fun onCreate() {
        super.onCreate()
        AppRuntime.touchUi() // a fresh launch: the UI ticker owns the cycle
        AutoExtractionEngine(this).start()
        // Re-arm the watchdog HERE, not only in AppViewModel.init (P30 2026-12-19:
        // EMUI force-stop wipes the app's alarms; the sticky-restarted process has
        // no UI, so the UI's arm never ran → capture stayed dead, zero alarms in
        // dumpsys). Application.onCreate runs on EVERY process start — UI or not.
        val prefs = OnboardingStore(this)
        // User stop: a START_STICKY restart that wakes the process must not
        // re-arm anything — the app stays down until an explicit reopen.
        if (prefs.appStopped) return
        if (prefs.watchdogEnabled) {
            CaptureWatchdog.schedule(this, prefs.llmPeriodMinutes)
            // The phone-side keeper: a persisted JobScheduler job (≥15 min,
            // survives reboot, runs with the screen off — the non-root
            // equivalent of the keeper loop the user asked to run ON the P30).
            CaptureKeeperJob.ensureScheduled(this)
            android.util.Log.i("WATCHDOG", "armed at process start")
        }
    }
}
