package dev.rallypulse.capture

/**
 * Process-lifetime heartbeat of the UI (user 2026-12-13: "app has been running
 * the whole day, llm hasn't been fired a single time").
 *
 * The auto-extraction ticker lived in AppViewModel.viewModelScope — the
 * ViewModel dies when the Activity leaves the foreground, the ticker with it:
 * a day in background = ZERO ticks, while the keep-alive notification service
 * kept capturing messages. The process-scope engine (data/extract/
 * AutoExtractionEngine.kt) uses this heartbeat to know when the UI ticker is
 * alive (fresh) and must be left alone, versus when the UI is gone and the
 * engine must fire the run itself.
 */
object AppRuntime {

    /** UI considered alive when touched within this window (3 × the typical
     *  15-min period; AppViewModel.init + RootScreen composition stamp it).
     *  Generous on purpose: a false "UI alive" only skips background runs for
     *  at most one window, while a false "UI dead" risks a double run. */
    const val UI_FRESH_MS = 45L * 60_000L

    @Volatile
    var lastUiMs: Long = 0L

    /** Shared extraction lock: the UI ticker and the background engine take
     *  it around a run so the two never feed the model simultaneously (the
     *  3B reasoning model cannot survive two loads). */
    @Volatile
    var extractionRunning: Boolean = false

    fun touchUi() {
        lastUiMs = System.currentTimeMillis()
    }

    fun uiFresh(): Boolean = System.currentTimeMillis() - lastUiMs < UI_FRESH_MS
}
