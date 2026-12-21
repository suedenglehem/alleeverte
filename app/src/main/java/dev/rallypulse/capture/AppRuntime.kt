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

    /** True exactly while a UI ViewModel's ticker is alive: set in
     *  AppViewModel.init, cleared in onCleared — which is precisely when
     *  viewModelScope is cancelled (2026-12-15: the engine and the UI ticker
     *  loaded the model twice in parallel, 60 ms apart — "UI fresh by
     *  timestamp" is too generous a proxy for ticker life). The engine skips
     *  its tick while this is true; loadModel is mutex-serialized as backstop. */
    @Volatile
    var uiTickerAlive: Boolean = false

    /** Shared extraction lock: the UI ticker and the background engine take
     *  it around a run so the two never feed the model simultaneously (the
     *  3B reasoning model cannot survive two loads). */
    @Volatile
    var extractionRunning: Boolean = false

    /** Tick telemetry (P30 2026-12-21: "why didn't it run?"). EMUI's chatty
     *  eats the AUTOEXTRACT logcat lines, so each tick — UI and engine —
     *  leaves its time + return reason here, exposed verbatim by /health.
     *  Reason "run" = the tick reached runExtraction; anything else is the
     *  gate that stopped it ("rien-a-faire", "run-en-cours", "loadModel: …"). */
    @Volatile
    var tickUiMs: Long = 0L
    @Volatile
    var tickUiReason: String = ""
    @Volatile
    var tickMoteurMs: Long = 0L
    @Volatile
    var tickMoteurReason: String = ""

    /** Set by the background engine at start. The keeper JOB (a GUARANTEED
     *  system wake — 2026-12-21: the engine's 15-min coroutine delay is
     *  frozen with the screen off on EMUI, a tick never stamped) calls it so
     *  every keeper wake is also an extraction attempt. Gates unchanged. */
    @Volatile
    var wakeTick: (() -> Unit)? = null

    fun touchUi() {
        lastUiMs = System.currentTimeMillis()
    }

    fun uiFresh(): Boolean = System.currentTimeMillis() - lastUiMs < UI_FRESH_MS
}
