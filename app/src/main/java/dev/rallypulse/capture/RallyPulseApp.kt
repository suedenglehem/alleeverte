package dev.rallypulse.capture

import android.app.Application
import dev.rallypulse.capture.data.extract.AutoExtractionEngine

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
    }
}
