package dev.rallypulse.capture.data.extract

import android.content.Context
import dev.rallypulse.capture.AppRuntime
import dev.rallypulse.capture.data.db.MessageEntity
import dev.rallypulse.capture.data.prefs.OnboardingStore
import dev.rallypulse.capture.data.repository.CaptureRepository
import dev.rallypulse.capture.domain.extraction.ExtractionInput
import dev.rallypulse.capture.domain.extraction.ExtractionParseException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * The BACKGROUND auto-extraction engine (user 2026-12-13: "app has been
 * running the whole day, it got quite a few new messages, and llm hasn't been
 * fired a single time! periodicity is set to 15 min, new messages are there,
 * why llm is not fired?!").
 *
 * WHY THIS EXISTS: the periodic ticker lived in AppViewModel.viewModelScope.
 * A Compose `viewModel()` is scoped to the Activity — the moment the app
 * leaves the foreground (screen off, home, any other app), the ViewModel is
 * cleared and viewModelScope is cancelled: the 15-min ticker died with it.
 * The keep-alive foreground service kept the PROCESS alive and capturing
 * messages all day, but NOTHING consumed them. The phone proved it
 * (2026-12-13): "Dernier run LLM" frozen at 2026-12-11 21:29 while the day's
 * messages piled up — zero ticks, zero runs.
 *
 * This engine lives in the Application (process lifetime = the keep-alive
 * lifetime), so extraction runs unattended. Cooperation with the UI ticker:
 * [AppRuntime.lastUiMs] says when a UI is alive — the UI ticker is then the
 * owner and this engine idles; when no UI touched the heartbeat within the
 * fresh window, the engine fires the tick itself. [AppRuntime.extractionRunning]
 * is the shared lock so a UI run and an engine run never overlap.
 *
 * Headless rules:
 *  - obeys the same prefs (period, backend) and the same guards as the UI;
 *  - LiteRT: loads an EXISTING model file from disk only — the engine never
 *    downloads a model (consent and network belong to the UI);
 *  - DeepSeek backend obeys the same rules as the UI ticker (user 2026-12-09:
 *    "it's the same logic for external llm (deepseek)");
 *  - every attempt stamps "Dernier run LLM" (prefs), success or failure —
 *    a silent failure must never look like "no messages arrived".
 */
class AutoExtractionEngine(application: Context) {

    private val app = application.applicationContext
    private val repo = CaptureRepository(app)
    private val prefs = OnboardingStore(app)
    private val config = ExtractionConfig(app)
    private val litert = LiteRtLmExtractor.get(app)
    private val deepseek = DeepseekExtractor(app)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun start() {
        // Keeper-job wake hook: every guaranteed system wake runs the SAME
        // gated tick — the coroutine delay below can sit frozen in EMUI's
        // doze; the job's wake cannot (2026-12-21: no tick ever stamped
        // with the screen off).
        AppRuntime.wakeTick = { scope.launch { runCatching { gatedTick() } } }
        scope.launch {
            var period = prefs.llmPeriodMinutes
            while (true) {
                delay(period * 60_000L)
                period = prefs.llmPeriodMinutes
                runCatching { gatedTick() }
                    .onFailure { android.util.Log.w(TAG, "tick: ${it.javaClass.simpleName}") }
            }
        }
    }

    /** The loop's gates: the UI ticker owns the cycle while any UI is alive
     *  (init + every RootScreen composition stamp the heartbeat); one run at
     *  a time on the singleton model. */
    private suspend fun gatedTick() {
        if (AppRuntime.uiTickerAlive || AppRuntime.uiFresh()) return
        if (AppRuntime.extractionRunning) return
        tick()
    }

    private suspend fun tick() {
        val provider = provider()
        val count = repo.messageCount()
        val backlog = runCatching { repo.messagesForExtraction(provider, 1).isNotEmpty() }
            .getOrDefault(false)
        // Same firing rule as the UI ticker (2026-12-11): new messages arrived
        // while no UI ran, or a pending backlog sits — fire. (The engine never
        // baselines a count, so "moved" does not exist headless: the backlog
        // query IS the truth — a message nobody extracted by this provider.)
        android.util.Log.i(TAG, "tick moteur: msgs=$count backlog=$backlog backend=${config.backend}")
        // Tick telemetry for /health (chatty eats logcat): stamp the time once,
        // then the exact gate this tick stopped at.
        AppRuntime.tickMoteurMs = System.currentTimeMillis()
        AppRuntime.tickMoteurReason = "start"
        if (count == 0 || !backlog) { AppRuntime.tickMoteurReason = "rien-a-faire"; return }

        // Backend readiness, mirroring the UI gates.
        when (config.backend) {
            ExtractionConfig.BACKEND_DEEPSEEK ->
                if (!config.isConfigured) { AppRuntime.tickMoteurReason = "deepseek-pas-configure"; return }
            else -> {
                if (!litert.isLoaded) {
                    val target = litert.availableModels.firstOrNull { it.name == config.lastLitertModel }
                        ?: litert.availableModels.firstOrNull()
                    // Engine never downloads: load an existing file, obey the
                    // RAM guard (a resident 3B model below 6 Go gets killed).
                    if (target == null) { AppRuntime.tickMoteurReason = "aucun-modele-sur-disque"; return }
                    if (!ModelGuards.ramOk(app)) { AppRuntime.tickMoteurReason = "garde-ram"; return }
                    runCatching { litert.loadModel(target) }
                        .onFailure {
                            android.util.Log.w(TAG, "loadModel: ${it.message?.take(120)}")
                            AppRuntime.tickMoteurReason = "loadModel: ${it.message?.take(120)}"
                        }
                    if (!litert.isLoaded) return
                }
            }
        }

        val inputs = buildInputs(provider)
        if (inputs.isEmpty()) { AppRuntime.tickMoteurReason = "inputs-vides"; return }
        AppRuntime.tickMoteurReason = "run"

        AppRuntime.extractionRunning = true
        try {
            val modelId = if (config.backend == ExtractionConfig.BACKEND_DEEPSEEK) deepseek.model
                          else litert.model
            val onEvents: suspend (List<dev.rallypulse.capture.domain.extraction.ValidatedEvent>) -> Unit = { evs ->
                if (evs.isNotEmpty()) repo.storeExtraction(evs, provider, modelId)
            }
            val out = if (config.backend == ExtractionConfig.BACKEND_DEEPSEEK)
                deepseek.extract(prefs.timezoneId, inputs, onEvents)
            else litert.extract(prefs.timezoneId, inputs, onEvents)
            android.util.Log.i(TAG, "run: ${out.events.size} event(s) from ${inputs.size} msg(s)")
        } catch (e: ExtractionParseException) {
            android.util.Log.w(TAG, "run: invalid JSON answer")
        } catch (e: DeepseekExtractor.ExtractionException) {
            android.util.Log.w(TAG, "run: ${e.message?.take(120)}")
        } catch (e: Exception) {
            android.util.Log.w(TAG, "run: ${e.message?.take(120) ?: e.javaClass.simpleName}")
        } finally {
            // Every ATTEMPT stamps the line — a failed run must be visible as
            // "the LLM ran and failed", never as "nothing happened".
            prefs.lastLlmRunMs = System.currentTimeMillis()
            AppRuntime.extractionRunning = false
        }
    }

    private fun provider(): String =
        if (config.backend == ExtractionConfig.BACKEND_DEEPSEEK) PROVIDER_DEEPSEEK
        else LiteRtLmExtractor.PROVIDER

    private suspend fun buildInputs(provider: String): List<ExtractionInput> {
        val pending = repo.messagesForExtraction(provider, 24)
        if (pending.isEmpty()) return emptyList()
        val roles = repo.groupRolesFor(pending.map { it.id }).associate { it.messageId to it.groupRole }
        val tz = ZoneId.of(prefs.timezoneId)
        val iso = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssxxx")
        return pending.map { m ->
            val ts = m.messageTimestampMs ?: m.createdAtMs
            ExtractionInput(
                id = m.id,
                senderName = m.senderDisplayName,
                groupRole = roles[m.id] ?: "ATTENDANCE",
                sentAtIso = java.time.ZonedDateTime.ofInstant(Instant.ofEpochMilli(ts), tz).format(iso),
                text = m.text,
            )
        }
    }

    private companion object {
        const val TAG = "AUTOEXTRACT"
    }
}

/** DeepSeek provenance key — same value as AppViewModel.PROVIDER_DEEPSEEK. */
private const val PROVIDER_DEEPSEEK = "deepseek"
