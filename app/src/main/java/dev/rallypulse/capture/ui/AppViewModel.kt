package dev.rallypulse.capture.ui

import android.app.ActivityManager
import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.StatFs
import android.provider.Settings
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.rallypulse.capture.AppRuntime
import dev.rallypulse.capture.capture.CaptureHealthMonitor
import dev.rallypulse.capture.capture.CaptureKeepAliveService
import dev.rallypulse.capture.capture.CaptureKeeperJob
import dev.rallypulse.capture.capture.CaptureWatchdog
import dev.rallypulse.capture.data.db.EventWithSource
import dev.rallypulse.capture.data.db.MessageEntity
import dev.rallypulse.capture.data.extract.DeepseekExtractor
import dev.rallypulse.capture.data.extract.ExtractionConfig
import dev.rallypulse.capture.data.extract.LiteRtLmExtractor
import dev.rallypulse.capture.data.extract.ModelGuards
import dev.rallypulse.capture.domain.extraction.ExtractionInput
import dev.rallypulse.capture.domain.extraction.ExtractionParseException
import dev.rallypulse.capture.domain.extraction.ValidatedEvent
import dev.rallypulse.capture.domain.schedule.ClubSchedule
import dev.rallypulse.capture.domain.schedule.ScheduleLoader
import dev.rallypulse.capture.data.db.ObservedTitle
import dev.rallypulse.capture.data.db.SourceGroupEntity
import dev.rallypulse.capture.data.prefs.OnboardingStore
import dev.rallypulse.capture.data.repository.CaptureRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay

data class AppUiState(
    val onboarded: Boolean = false,
    val groups: List<SourceGroupEntity> = emptyList(),
    val messages: List<MessageEntity> = emptyList(),
    val observedTitles: List<ObservedTitle> = emptyList(),
    val permissionGranted: Boolean = false,
    /** Hall planning fixture (Phase 1 UI, source: PDF planning 2026-2027). */
    val schedule: ClubSchedule? = null,
)

class AppViewModel(application: Application) : AndroidViewModel(application) {

    private val repo = CaptureRepository(application)
    private val prefs = OnboardingStore(application)
    private val healthMonitor = CaptureHealthMonitor.get(application)
    private val extractor = DeepseekExtractor(application)
    val extractionConfig: ExtractionConfig = ExtractionConfig(application)
    // On-device PRIMARY backend (docs/LLM_PHASE2_PLAN.md): zero network.
    // Process singleton — the background engine shares the SAME loaded model
    // (2026-12-13; two loads of the 3B model = OOM on the P30).
    private val litertExtractor = LiteRtLmExtractor.get(application)

    /** Which tab is active on the extraction screen — persisted in prefs so the
     *  choice survives leaving the screen ("Retour") and app restarts. */
    enum class ExtractBackend { DEEPSEEK, LITERT }
    private val _extractBackend = MutableStateFlow(
        if (extractionConfig.backend == ExtractionConfig.BACKEND_DEEPSEEK) ExtractBackend.DEEPSEEK
        else ExtractBackend.LITERT,
    )
    val extractBackend: StateFlow<ExtractBackend> = _extractBackend.asStateFlow()

    fun setExtractBackend(b: ExtractBackend) {
        _extractBackend.value = b
        extractionConfig.backend = when (b) {
            ExtractBackend.LITERT -> ExtractionConfig.BACKEND_LITERT
            ExtractBackend.DEEPSEEK -> ExtractionConfig.BACKEND_DEEPSEEK
        }
    }

    /** *.litertlm bundles in the app's external files/models/ dir. */
    private val _litertModels = MutableStateFlow(litertExtractor.availableModels)
    val litertModels: StateFlow<List<java.io.File>> = _litertModels.asStateFlow()
    private val _litertLoadedModel = MutableStateFlow<String?>(null)
    val litertLoadedModel: StateFlow<String?> = _litertLoadedModel.asStateFlow()

    /** Download progress for the model bundle: null = idle, "12.3 %"… (user 2026-12-08:
     *  first run must fetch the model by itself — "people want things to work
     *  right after installation", no URLs, no buttons for a 70-year-old user). */
    private val _litertDownload = MutableStateFlow<String?>(null)
    val litertDownload: StateFlow<String?> = _litertDownload.asStateFlow()

    /** First-run model dialog dismissed in THIS session (fix 2026-12-09:
     *  "Fermer" saved `litertAsked` to prefs, which `shouldAskModelSetup()`
     *  reads non-observably → no recomposition → the dialog never closed).
     *  This StateFlow is observed by MainActivity, so dismissal recomposes. */
    private val _modelDialogDone = MutableStateFlow(false)
    val modelDialogDone: StateFlow<Boolean> = _modelDialogDone.asStateFlow()

    /** "AVTT complet" build flag: the APK ships the model in its assets. */
    val hasBakedModel: Boolean get() = litertExtractor.bakedAssetNames.isNotEmpty()

    /** First launch, LiteRT default, no model on device, never asked → show consent (user 2026-12-08). */
    fun shouldAskModelSetup(): Boolean =
        _extractBackend.value == ExtractBackend.LITERT &&
            !extractionConfig.litertAsked &&
            litertExtractor.availableModels.isEmpty()

    /** User hit OK in the consent dialog: asked + silent auto-fetch allowed from now on. */
    fun beginModelSetup() {
        extractionConfig.litertAsked = true
        extractionConfig.litertAccepted = true
    }

    /** Dialog closed (later/close): asked once, never nag again (user's spec). */
    fun markModelAsked() {
        extractionConfig.litertAsked = true
        _modelDialogDone.value = true
    }

    /**
     * Disk guard (user 2026-12-11: "on install app should check if there's
     * enough disk space for download of 4gb of model file ! if not, it should
     * show an error message and NOT install itself"). Measures the partition
     * the models dir lives on via StatFs; budget = [MODEL_DISK_BUDGET]
     * (4 Go: the 2.34 Go bundle + headroom for a partial download).
     */
    fun hasRoomForModel(): Boolean = ModelGuards.roomOk(litertExtractor.modelDir)

    /**
     * RAM guard (user 2026-12-11: "it should not install itself on phones with
     * less than 6gb of ram"). The 3B reasoning model needs ~4.5 Go resident —
     * below 6 Go total the phone kills it mid-run.
     */
    fun hasRamForModel(): Boolean = ModelGuards.ramOk(getApplication())

    /** Non-null = the model install is blocked, with the French message to
     *  show (disk and/or RAM guard). Null = install allowed. Shared with the
     *  background engine via [ModelGuards] (2026-12-13) so UI and background
     *  obey the identical budget. */
    fun modelBlockedMsg(): String? = ModelGuards.blockedMsg(getApplication(), litertExtractor.modelDir)

    /** Re-scan the models dir (file copied/removed while the app was open). */
    fun refreshLitertModels() {
        _litertModels.value = litertExtractor.availableModels
    }

    /**
     * The LiteRT-LM path's one entry point (user 2026-12-08, "why one has to
     * manually load the model"): when the LiteRT backend is active —
     *  1. the "AVTT complet" APK copies its baked model out of the APK assets
     *     (no network at all — user: "use that prebaked qwen without any
     *     downloads on first use");
     *  2. a model file on disk → load it;
     *  3. nothing and the user accepted the download (consent dialog OK) →
     *     fetch from [ExtractionConfig.modelUrl] with progress.
     * Never 3 without consent. Idempotent; safe on every screen open/tab switch.
     */
    fun ensureLitertReady() {
        if (_extractBackend.value != ExtractBackend.LITERT) return
        if (_extractionBusy.value) return
        var models = litertExtractor.availableModels
        _litertModels.value = models
        val loaded = _litertLoadedModel.value
        if (models.isNotEmpty() && loaded != null && models.any { it.name == loaded } && litertExtractor.isLoaded) return
        viewModelScope.launch {
            // Install guards (user 2026-12-11): no room / no RAM → show the
            // error, do NOT download, do NOT copy the baked model.
            val blocked = modelBlockedMsg()
            if (blocked != null) {
                _extractionStatus.value = blocked
                return@launch
            }
            if (models.isEmpty() && litertExtractor.bakedAssetNames.isNotEmpty()) {
                try {
                    val baked = withContext(Dispatchers.IO) { litertExtractor.installBakedModel() }
                    models = litertExtractor.availableModels
                    _litertModels.value = models
                    if (baked != null && models.any { it.name == baked.name }) {
                        loadLitertModel(baked)
                        return@launch
                    }
                } catch (e: Exception) {
                    _extractionStatus.value =
                        "Modèle intégré illisible (${e.message}). Ouvrez Paramètres → Configuration LLM."
                }
            }
            val target =
                models.firstOrNull { it.name == extractionConfig.lastLitertModel }
                    ?: models.firstOrNull()
            if (target != null) {
                loadLitertModel(target)
            } else if (extractionConfig.litertAccepted) {
                downloadLitertModel(extractionConfig.modelUrl)
            }
        }
    }

    /** Stream the .litertlm bundle from [url] into models/ with progress, then load it. */
    fun downloadLitertModel(url: String = extractionConfig.modelUrl) {
        if (_extractionBusy.value) return
        if (url.isBlank()) {
            _extractionStatus.value = "Aucune URL de modèle configurée."
            return
        }
        // Install guards (user 2026-12-11): explicit "Télécharger" obeys them
        // too — show the error, no download.
        modelBlockedMsg()?.let { _extractionStatus.value = it; return }
        viewModelScope.launch {
            _extractionBusy.value = true
            _litertDownload.value = "0 %"
            _extractionStatus.value = null
            val tmp = java.io.File(litertExtractor.modelDir, "download.tmp.litertlm")
            try {
                withContext(Dispatchers.IO) {
                    // 5 redirects max: huggingface resolve → CDN is a CROSS-HOST
                    // 302, and HttpURLConnection.instanceFollowRedirects never
                    // follows cross-host redirects (2026-12-09 download failure).
                    var target = java.net.URL(url)
                    var conn: java.net.HttpURLConnection? = null
                    try {
                        var hops = 0
                        while (true) {
                            val c = target.openConnection() as java.net.HttpURLConnection
                            c.instanceFollowRedirects = true // same-host only
                            c.connectTimeout = 15_000
                            c.readTimeout = 30_000
                            c.connect()
                            val loc = c.getHeaderField("Location")
                            if (c.responseCode in 301..308 && loc != null) {
                                c.disconnect()
                                target = java.net.URL(target, loc) // relative Location safe
                                if (++hops > 5) throw java.io.IOException("trop de redirections")
                                continue
                            }
                            if (c.responseCode !in 200..299) {
                                c.disconnect()
                                throw java.io.IOException("HTTP ${c.responseCode}")
                            }
                            conn = c
                            break
                        }
                    val c = conn!! // local val: smart-cast works inside the lambdas
                    val total = c.contentLengthLong.takeIf { it > 0 }
                    tmp.outputStream().use { out ->
                        c.inputStream.use { input ->
                            val buf = ByteArray(256 * 1024)
                            var done = 0L
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                out.write(buf, 0, n)
                                done += n
                                _litertDownload.value = if (total != null && total > 0) {
                                    "Téléchargement " + (done * 100 / total) + " %"
                                } else {
                                    "Téléchargement " + (done / 1048576) + " Mo"
                                }
                            }
                        }
                    }
                } finally {
                    conn?.disconnect()
                }
                }
                // < 100 Mo = a repo error page, not a model — refuse it loudly.
                if (tmp.length() < 100L * 1048576) {
                    tmp.delete()
                    _extractionStatus.value = "Téléchargement invalide (page d'erreur ? vérifiez l'URL)."
                } else {
                    val name = url.substringAfterLast('/').ifBlank { "model.litertlm" }
                    val dest = java.io.File(litertExtractor.modelDir, name)
                    tmp.renameTo(dest)
                    _litertModels.value = litertExtractor.availableModels
                    _extractionStatus.value = "Modèle téléchargé : ${dest.name}"
                    loadLitertModel(dest)
                }
            } catch (e: Exception) {
                tmp.delete()
                _extractionStatus.value = "Téléchargement échoué : ${e.message}"
            } finally {
                _litertDownload.value = null
                _extractionBusy.value = false
            }
        }
    }

    fun loadLitertModel(file: java.io.File) {
        if (_extractionBusy.value) return
        viewModelScope.launch {
            _extractionBusy.value = true
            _extractionStatus.value = null
            try {
                litertExtractor.loadModel(file)
                _litertLoadedModel.value = file.name
                extractionConfig.lastLitertModel = file.name
                _extractionStatus.value = "Modèle chargé : ${file.name}"
            } catch (e: Exception) {
                _litertLoadedModel.value = null
                _extractionStatus.value = e.message ?: "échec du chargement du modèle"
            } finally {
                _extractionBusy.value = false
            }
        }
    }

    val health = healthMonitor.health

    /** "suspendre" (user 2026-12-11): the user paused capture from the Messages
     *  title row. While set: the listener records nothing (CaptureListenerService
     *  gate), the Messages banner shows a calm "en sourdine" (not the pink
     *  "arrêtée" alarm), and launching the app first shows the warning dialog. */
    private val _captureSuspended = MutableStateFlow(prefs.captureSuspended)
    val captureSuspended: StateFlow<Boolean> = _captureSuspended.asStateFlow()

    /** Pause/resume capture. Resuming re-requests the listener binding — EMUI
     *  does not rebind on its own (finding 2026-12-07). */
    fun setCaptureSuspended(suspended: Boolean) {
        prefs.captureSuspended = suspended
        _captureSuspended.value = suspended
        if (!suspended && permissionGranted(getApplication())) rebindListener()
    }

    /** LAN debug API (user 2026-12-11): the Paramètres switch mirrors the app's
     *  data over plain HTTP on the wifi LAN, for a PC app to consume. Debug
     *  only — NO auth, LAN only, off by default. */
    private val lanApi = LanApiServer(
        repo = repo,
        prefs = prefs,
        getSchedule = { _schedule.value },
        diagnostics = {
            // Read-only engine state for /health (debug). Every field answers
            // a "why didn't the LLM fire?" question.
            mapOf(
                "periodeMin" to prefs.llmPeriodMinutes,
                "dernierRunMs" to prefs.lastLlmRunMs,
                "dernierRunIlYAMin" to ((System.currentTimeMillis() - prefs.lastLlmRunMs) / 60_000L)
                    .takeIf { prefs.lastLlmRunMs > 0 },
                "backend" to _extractBackend.value.name,
                "provider" to activeProvider(),
                "modeleCharge" to litertExtractor.isLoaded,
                "modele" to litertExtractor.model,
                "modeleSurDisque" to litertExtractor.availableModels.size,
                "consentDownload" to extractionConfig.litertAccepted,
                "gardeDisqueOk" to hasRoomForModel(),
                "gardeRamOk" to hasRamForModel(),
                "extractionEnCours" to AppRuntime.extractionRunning,
                "uiVivante" to AppRuntime.uiFresh(),
                "gardeActive" to prefs.watchdogEnabled,
                "gardeProchainMs" to prefs.watchdogNextMs,
                "gardeUIRelance" to prefs.watchdogUiRestart,
                // "why is capture dark?" — listener binding + suspend flag are
                // the two answers the banner gives; /health must show them too
                // (P30 2026-12-21: app stuck, no messages, phone-side truth
                // was only readable via dumpsys).
                "ecouteLiee" to healthMonitor.listenerConnected.value,
                "ecouteSuspendue" to prefs.captureSuspended,
                "permissionAccordee" to healthMonitor.permissionGranted.value,
                // Tick telemetry: when each ticker last ran and WHERE it
                // stopped (chatty eats the AUTOEXTRACT logcat lines).
                "tickUiMs" to AppRuntime.tickUiMs,
                "tickUiReason" to AppRuntime.tickUiReason,
                "tickMoteurMs" to AppRuntime.tickMoteurMs,
                "tickMoteurReason" to AppRuntime.tickMoteurReason,
                "messages" to runCatching {
                    kotlinx.coroutines.runBlocking { repo.messageCount() }
                }.getOrDefault(-1),
                "enAttenteProvider" to runCatching {
                    kotlinx.coroutines.runBlocking { repo.messagesForExtraction(activeProvider(), 100).size }
                }.getOrDefault(-1),
                "deepseekConfigure" to extractionConfig.isConfigured,
            )
        },
    )
    private val _lanApiEnabled = MutableStateFlow(prefs.lanApiEnabled)
    val lanApiEnabled: StateFlow<Boolean> = _lanApiEnabled.asStateFlow()

    fun setLanApiEnabled(enabled: Boolean) {
        prefs.lanApiEnabled = enabled
        _lanApiEnabled.value = enabled
        if (enabled) lanApi.start() else lanApi.stop()
    }

    /** "http://192.168.x.x:8444" when the phone has a LAN address, null on wifi-off. */
    fun lanApiUrl(): String? = LanApiServer.baseUrl()

    /** "purger" (user 2026-12-11): delete every message that never contributed to
     *  Planning; [onDone] reports how many went (for the one-line feedback). */
    fun purgeNoiseMessages(onDone: (Int) -> Unit = {}) {
        viewModelScope.launch(Dispatchers.IO) {
            val n = runCatching { repo.purgeNoiseMessages() }.getOrDefault(0)
            withContext(Dispatchers.Main) { onDone(n) }
        }
    }

    // ---- Phase 2 extraction state ----
    private val _extractionBusy = MutableStateFlow(false)
    val extractionBusy: StateFlow<Boolean> = _extractionBusy.asStateFlow()
    private val _extractionStatus = MutableStateFlow<String?>(null)
    val extractionStatus: StateFlow<String?> = _extractionStatus.asStateFlow()
    val extractedEvents: StateFlow<List<EventWithSource>> =
        repo.observeExtractedEvents().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val eventsNeedingReview: StateFlow<List<EventWithSource>> =
        repo.observeEventsNeedingReview().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    private val _unextractedCount = MutableStateFlow(0)
    val unextractedCount: StateFlow<Int> = _unextractedCount.asStateFlow()

    // ---- Members (identity registry) ----
    val observedSenders: StateFlow<List<dev.rallypulse.capture.data.db.ObservedSender>> =
        repo.observeObservedSenders().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    private val _members = MutableStateFlow<List<dev.rallypulse.capture.data.db.MemberEntity>>(emptyList())
    val members: StateFlow<List<dev.rallypulse.capture.data.db.MemberEntity>> = _members.asStateFlow()

    fun refreshMembers() {
        viewModelScope.launch { _members.value = repo.allMembers() }
    }

    fun addMember(name: String, aliases: String) {
        if (name.isBlank()) return
        viewModelScope.launch {
            repo.addMember(name, aliases.split(',', ';').map { it.trim() }.filter { it.isNotEmpty() })
            _members.value = repo.allMembers()
        }
    }

    fun setMemberAliases(id: Long, aliases: String) {
        viewModelScope.launch {
            repo.setMemberAliases(id, aliases.split(',', ';').map { it.trim() }.filter { it.isNotEmpty() })
            _members.value = repo.allMembers()
        }
    }

    /** Admin confirms: every message of this display name belongs to this member. */
    fun linkSenderName(displayName: String, memberId: Long) {
        viewModelScope.launch {
            repo.linkSenderNameToMember(displayName, memberId)
            _members.value = repo.allMembers()
        }
    }

    fun deleteMember(id: Long) {
        viewModelScope.launch {
            repo.deleteMember(id)
            _members.value = repo.allMembers()
        }
    }

    private val _onboarded = MutableStateFlow(prefs.onboarded)

    /** Hall planning fixture, loaded once from assets (read-only reference data). */
    private val _schedule = MutableStateFlow<ClubSchedule?>(null)
    val schedule: StateFlow<ClubSchedule?> = _schedule.asStateFlow()

    private val _state = MutableStateFlow(AppUiState(onboarded = prefs.onboarded))
    val state: StateFlow<AppUiState> = _state.asStateFlow()

    init {
        healthMonitor.refreshPermission()
        // LAN debug API survives app restarts if the user left the switch on.
        if (prefs.lanApiEnabled) lanApi.start()
        // Seed club group presets once (no test traffic needed — real messages
        // arrive on their own), then sweep retro-assignments.
        viewModelScope.launch {
            runCatching {
                if (!prefs.presetsSeeded) {
                    repo.seedPresets()
                    prefs.presetsSeeded = true
                }
                repo.sweepRetroAssignments()
            }
        }
        // EMUI field finding (Phase 0 + confirmed on P30 2026-12-07): after the
        // process is killed, the system does NOT rebind the listener on app
        // start — capture stays dark while the grant survives. Re-request the
        // binding at startup; the banner shows the truth meanwhile.
        viewModelScope.launch { if (permissionGranted(getApplication())) rebindListener() }
        // Keep-alive: foreground process for unattended runs (EMUI kills
        // background processes, which unbinds the listener → silent gaps).
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                getApplication<Application>().startForegroundService(
                    Intent(getApplication(), dev.rallypulse.capture.capture.CaptureKeepAliveService::class.java),
                )
            }
        }
        // Watchdog (user 2026-12-15): arm the periodic alarm at every app start.
        // (No flow write here — the flow's own initialization reads the pref.)
        if (prefs.watchdogEnabled) CaptureWatchdog.schedule(getApplication(), prefs.llmPeriodMinutes)
        CaptureKeeperJob.ensureScheduled(getApplication())
        // Keep the diagnostics log's privacy filter in sync with configured groups.
        viewModelScope.launch {
            repo.observeGroupsFlow().collect { groups ->
                dev.rallypulse.capture.capture.CaptureStore.get(getApplication()).clubTitleKeys =
                    groups.filter { it.enabled }.map { it.matchKey }.toSet()
            }
        }
        viewModelScope.launch {
            combine(
                repo.observeGroupsFlow(),
                repo.observeRecentMessages(),
                repo.observeObservedTitles(),
                healthMonitor.permissionGranted,
                _schedule,
            ) { groups, messages, titles, granted, schedule ->
                AppUiState(
                    onboarded = _onboarded.value,
                    groups = groups,
                    messages = messages,
                    observedTitles = titles,
                    permissionGranted = granted,
                    schedule = schedule,
                )
            }.collect { _state.value = it }
        }
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { _schedule.value = ScheduleLoader.load(getApplication()) }
        }
    }

    /** One-line feedback in the extraction status slot (save confirmed, etc.). */
    fun notice(message: String) {
        _extractionStatus.value = message
    }

    /** Refresh how many club messages no extraction has covered yet (screen entry). */
    fun refreshExtractionQueue() {
        viewModelScope.launch {
            runCatching {
                _unextractedCount.value = repo.messagesForExtraction(activeProvider(), 500).size
            }
        }
    }

    /** Per-backend provenance key so the two runtimes' coverage stays separate. */
    private fun activeProvider(): String = when (_extractBackend.value) {
        ExtractBackend.DEEPSEEK -> PROVIDER_DEEPSEEK
        ExtractBackend.LITERT -> LiteRtLmExtractor.PROVIDER
    }

    // ---- Periodic auto-extraction (user 2026-12-09) ------------------------
    // Every `llmPeriodMinutes` (Parameters, default 15, allowed 5..60): compare
    // the message count with the last tick; if it CHANGED, run extraction on
    // the ACTIVE backend — LiteRT-LM on-device, DeepSeek over the API, same
    // logic for both (user 2026-12-09, explicit: "it's the same logic for
    // external llm (deepseek)"). If nothing changed → no LLM run at all.
    // The loop lives in viewModelScope → it ticks while the app process is
    // alive (the keep-alive foreground service keeps the process up unattended).

    private var lastTickMessageCount = -1

    private val _llmPeriodMinutes = MutableStateFlow(prefs.llmPeriodMinutes)
    val llmPeriodMinutes: StateFlow<Int> = _llmPeriodMinutes.asStateFlow()

    private val _lastLlmRunMs = MutableStateFlow(prefs.lastLlmRunMs)
    val lastLlmRunMs: StateFlow<Long> = _lastLlmRunMs.asStateFlow()

    fun setLlmPeriodMinutes(min: Int) {
        prefs.llmPeriodMinutes = min // OnboardingStore clamps to 5..60
        _llmPeriodMinutes.value = prefs.llmPeriodMinutes
        // The watchdog alarm follows the same heartbeat (user 2026-12-15).
        if (prefs.watchdogEnabled) {
            CaptureWatchdog.schedule(getApplication(), min)
            _watchdogNextMs.value = prefs.watchdogNextMs
        }
    }

    // ---- Capture watchdog (user 2026-12-15: "capture of messages stops
    // without any reason! is there any way to restart app periodically?") ----
    private val _watchdogEnabled = MutableStateFlow(prefs.watchdogEnabled)
    val watchdogEnabled: StateFlow<Boolean> = _watchdogEnabled.asStateFlow()

    private val _watchdogNextMs = MutableStateFlow(prefs.watchdogNextMs)
    val watchdogNextMs: StateFlow<Long> = _watchdogNextMs.asStateFlow()

    fun setWatchdogEnabled(enabled: Boolean) {
        prefs.watchdogEnabled = enabled
        _watchdogEnabled.value = enabled
        if (enabled) CaptureWatchdog.schedule(getApplication(), prefs.llmPeriodMinutes)
        else CaptureWatchdog.cancel(getApplication())
        _watchdogNextMs.value = prefs.watchdogNextMs
    }

    /** Stop the app entirely (user 2027-01-01): persist the stop flag so
     *  every wake path (watchdog alarm, keeper job, START_STICKY restart)
     *  stays down, then cancel the alarm chain + keeper job, stop the
     *  keep-alive service, and kill the process. An explicit reopen clears
     *  the flag (MainActivity.onCreate). */
    fun stopApp() {
        prefs.appStopped = true
        runCatching { CaptureWatchdog.cancel(getApplication()) }
        runCatching { CaptureKeeperJob.cancel(getApplication()) }
        runCatching {
            getApplication<Application>().startService(
                Intent(getApplication(), CaptureKeepAliveService::class.java)
                    .setAction(CaptureKeepAliveService.ACTION_STOP),
            )
        }
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            android.os.Process.killProcess(android.os.Process.myPid())
        }, 300)
    }

    /** True when the device refuses exact alarms (API 31+ OEM rule) — the
     *  watchdog then uses inexact repeating and the Paramètres line says so. */
    fun watchdogExactBlocked(): Boolean =
        android.os.Build.VERSION.SDK_INT >= 31 && runCatching {
            (getApplication<Application>().getSystemService(android.app.AlarmManager::class.java))
                .canScheduleExactAlarms() == false
        }.getOrDefault(false)

    private fun recordLlmRun() {
        prefs.lastLlmRunMs = System.currentTimeMillis()
        _lastLlmRunMs.value = prefs.lastLlmRunMs
    }

    /** One periodic tick: fire extraction when the message count moved — OR
     *  when messages sit un-extracted (backlog). The backlog case (user
     *  2026-12-11: "12 en attente", "Dernier run LLM : il y a 1102 min") —
     *  a failed pass (the 4617-token overflow) left the verdicts pending
     *  FOREVER: count stopped moving, so the count-diff rule never fired
     *  again. Any pending backlog re-fires on the next tick. */
    private suspend fun autoExtractOnce() {
        val count = repo.messageCount()
        val prev = lastTickMessageCount
        lastTickMessageCount = count
        val moved = prev >= 0 && count != prev
        val backlog = runCatching { repo.messagesForExtraction(activeProvider(), 1).isNotEmpty() }
            .getOrDefault(false)
        if (!moved && !backlog) { AppRuntime.tickUiReason = "rien-a-faire"; return } // first tick after launch: baseline, no run
        AppRuntime.tickUiMs = System.currentTimeMillis()
        AppRuntime.tickUiReason = "start"
        if (_extractionBusy.value) { AppRuntime.tickUiReason = "run-en-cours"; return }
        android.util.Log.i("AUTOEXTRACT", "tick UI: msgs=$count moved=$moved backlog=$backlog backend=${_extractBackend.value}")
        when (_extractBackend.value) {
            ExtractBackend.LITERT -> if (!litertExtractor.isLoaded) {
                // ensureLitertReady only guarantees the FILE (download/copy);
                // the model must then be LOADED (2026-12-13: runs stamped and
                // died at "Chargez d'abord un modèle" for 15 min on end — the
                // ticker prepared the file and never opened it).
                ensureLitertReady()
                if (!litertExtractor.isLoaded) {
                    val target = litertExtractor.availableModels
                        .firstOrNull { it.name == extractionConfig.lastLitertModel }
                        ?: litertExtractor.availableModels.firstOrNull()
                    if (target == null) {
                        android.util.Log.w("AUTOEXTRACT", "tick UI: aucun modèle sur disque")
                        AppRuntime.tickUiReason = "aucun-modele-sur-disque"
                        return
                    }
                    runCatching { litertExtractor.loadModel(target) }
                        .onFailure {
                            android.util.Log.w("AUTOEXTRACT", "tick UI loadModel: ${it.message?.take(160)}")
                            AppRuntime.tickUiReason = "loadModel: ${it.message?.take(160)}"
                        }
                    if (!litertExtractor.isLoaded) return
                }
            }
            ExtractBackend.DEEPSEEK -> if (!extractionConfig.isConfigured) { AppRuntime.tickUiReason = "deepseek-pas-configure"; return }
        }
        AppRuntime.tickUiReason = "run"
        runExtraction(24) // stamps recordLlmRun() on success — AND on failure
    }

    init {
        // The UI ticker (below) owns the extraction cycle while a UI is alive;
        // the process-scope engine (RallyPulseApp → AutoExtractionEngine)
        // takes over the moment this ViewModel dies (Activity leaves the
        // foreground, 2026-12-13). The heartbeat tells the engine we are here.
        AppRuntime.touchUi()
        AppRuntime.uiTickerAlive = true
        // Baseline the count at startup (user 2026-12-09): a periodic run fires
        // only when messages arrive while the app is running — never on launch
        // over pre-existing backlog.
        viewModelScope.launch {
            lastTickMessageCount = repo.messageCount()
            startAutoExtractionTicker()
        }
    }

    private fun startAutoExtractionTicker() {
        viewModelScope.launch {
            // viewModelScope cancellation (ViewModel cleared = Activity gone)
            // lands in the finally: the ticker announces its own death so the
            // background engine takes over on the very next tick — and never
            // loads the model in parallel with this one (2026-12-15 race).
            try {
                var period = prefs.llmPeriodMinutes
                while (true) {
                    delay(period * 60_000L)
                    runCatching { autoExtractOnce() }
                    // Re-read each tick: the interval can be reconfigured in Parameters.
                    period = prefs.llmPeriodMinutes
                }
            } finally {
                AppRuntime.uiTickerAlive = false
            }
        }
    }

    /**
     * Run extraction over the newest `limit` club messages not yet covered by
     * the ACTIVE backend. LiteRT-LM never leaves the device. The DeepSeek path
     * sends message content over the API — it runs from an explicit UI tap AND
     * from the periodic ticker when the DeepSeek tab is active (user 2026-12-09,
     * explicit: "it's the same logic for external llm (deepseek)"); the privacy
     * disclosure stays on the Extraction screen.
     */
    fun runExtraction(limit: Int = 12) {
        if (_extractionBusy.value) return
        // Shared with the background engine (2026-12-13): ONE run at a time on
        // the singleton model — a tap while a background pass is chewing the
        // backlog must not load the 3B engine a second time.
        if (AppRuntime.extractionRunning) {
            _extractionStatus.value = "Extraction déjà en cours en arrière-plan…"
            return
        }
        viewModelScope.launch {
            _extractionBusy.value = true
            AppRuntime.extractionRunning = true
            _extractionStatus.value = null
            try {
                val provider = activeProvider()
                val litert = _extractBackend.value == ExtractBackend.LITERT
                val pending = repo.messagesForExtraction(provider, limit)
                if (pending.isEmpty()) {
                    _extractionStatus.value = "Rien à extraire — tout est couvert."
                    return@launch
                }
                if (litert && !litertExtractor.isLoaded) {
                    _extractionStatus.value = "Chargez d'abord un modèle LiteRT-LM."
                    return@launch
                }
                val roles = repo.groupRolesFor(pending.map { it.id }).associate { it.messageId to it.groupRole }
                val tz = java.util.TimeZone.getTimeZone(prefs.timezoneId)
                val iso = java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssxxx")
                val inputs = pending.mapNotNull { m ->
                    val ts = m.messageTimestampMs ?: m.createdAtMs
                    ExtractionInput(
                        id = m.id,
                        senderName = m.senderDisplayName,
                        groupRole = roles[m.id] ?: "ATTENDANCE",
                        sentAtIso = java.time.ZonedDateTime.ofInstant(
                            java.time.Instant.ofEpochMilli(ts), tz.toZoneId(),
                        ).format(iso),
                        text = m.text,
                    )
                }
                // Persist per chunk (2026-12-09 — the real reason Enzo's closures
                // never showed): a 15-min on-device run ended in a force-stop and
                // the in-memory results evaporated before the final store. Every
                // chunk now lands in Room the moment it completes.
                val modelId = if (litert) litertExtractor.model else extractor.model
                val onEvents: suspend (List<ValidatedEvent>) -> Unit = { evs ->
                    if (evs.isNotEmpty()) repo.storeExtraction(evs, provider, modelId)
                }
                val out = if (litert) litertExtractor.extract(prefs.timezoneId, inputs, onEvents)
                          else extractor.extract(prefs.timezoneId, inputs, onEvents)
                recordLlmRun() // any run — tap or periodic — stamps "last LLM run"
                val review = out.events.count { it.requiresReview }
                _extractionStatus.value = "${out.events.size} événement(s) extrait(s)" +
                    if (review > 0) " · $review à vérifier" else ""
                // Re-read from the DB: messages whose chunk failed keep no rows
                // and stay pending — decrementing by inputs.size lied "0 en
                // attente" while Enzo's message was never extracted (2026-12-09).
                _unextractedCount.value = repo.messagesForExtraction(provider, 500).size
            } catch (e: DeepseekExtractor.ExtractionException) {
                _extractionStatus.value = e.message
            } catch (e: ExtractionParseException) {
                _extractionStatus.value = "Réponse de l'IA non reconnue (JSON invalide) — réessayez."
            } catch (e: Exception) {
                _extractionStatus.value = "Échec : ${e.message?.take(120) ?: e.javaClass.simpleName}"
            } finally {
                recordLlmRun() // every ATTEMPT — a failed run stamps "last LLM run" too
                AppRuntime.extractionRunning = false
                _extractionBusy.value = false
            }
        }
    }

    fun reviewEvent(id: Long, accepted: Boolean) {
        viewModelScope.launch { repo.reviewEvent(id, accepted) }
    }

    /** Wipe stored verdicts and re-extract the whole corpus with the CURRENT prompt
     *  (needed whenever the taxonomy changes — e.g. the WANT_TO_PLAY addition). */
    fun rerunExtraction() {
        if (_extractionBusy.value) return
        viewModelScope.launch {
            repo.clearExtractionResults()
            val total = repo.messagesForExtraction(activeProvider(), 500).size
            _unextractedCount.value = total
            runExtraction(total.coerceAtLeast(1))
        }
    }

    /** API connectivity/auth smoke test (no club content leaves the phone). */
    fun testApi() {
        if (_extractionBusy.value) return
        viewModelScope.launch {
            _extractionBusy.value = true
            _extractionStatus.value = null
            try {
                _extractionStatus.value = extractor.testConnection()
            } finally {
                _extractionBusy.value = false
            }
        }
    }

    fun openNotificationAccessSettings() {
        val context = getApplication<Application>()
        val intent = Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
            .onFailure {
                runCatching {
                    context.startActivity(
                        Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }
            }
    }

    fun refreshPermission() = healthMonitor.refreshPermission()

    /** Ask the system to (re)bind the listener — public API 24+, recovery after kill/reboot. */
    fun rebindListener() {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                android.service.notification.NotificationListenerService.requestRebind(
                    ComponentName(getApplication(), dev.rallypulse.capture.capture.CaptureListenerService::class.java),
                )
            }
        }
    }

    fun addGroup(title: String, role: String) {
        viewModelScope.launch {
            repo.configureGroup(
                displayName = title,
                role = role,
                packageName = "com.whatsapp",
            )
        }
    }

    /** Onboarding completes only from the final step (gated on permission + ≥1 group). */
    fun finishOnboarding() {
        prefs.onboarded = true
        _onboarded.value = true
        _state.value = _state.value.copy(onboarded = true)
    }

    fun setGroupEnabled(id: Long, enabled: Boolean) {
        viewModelScope.launch { repo.setGroupEnabled(id, enabled) }
    }

    fun renameGroup(id: Long, displayName: String) {
        viewModelScope.launch { repo.renameGroup(id, displayName) }
    }

    fun toggleGroupRole(id: Long, currentRole: String) {
        val next = if (currentRole == "ATTENDANCE") "ANNOUNCEMENTS" else "ATTENDANCE"
        viewModelScope.launch { repo.setGroupRole(id, next) }
    }

    var diagnosticsEnabled: Boolean
        get() = prefs.diagnosticsEnabled
        set(value) {
            prefs.diagnosticsEnabled = value
            dev.rallypulse.capture.capture.CaptureStore.get(getApplication()).diagnosticsEnabled = value
        }

    /** JSON-lines export via FileProvider — feasibility reruns only (Phase 0 tooling). */
    fun exportDiagnosticsFile(): android.net.Uri? = runCatching {
        val context = getApplication<Application>()
        val store = dev.rallypulse.capture.capture.CaptureStore.get(context)
        require(store.diagnosticsEnabled)
        val stamp = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US)
            .format(java.util.Date())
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

    fun diagnosticsRecordCount(): Int =
        dev.rallypulse.capture.capture.CaptureStore.get(getApplication()).count()

    fun clearDiagnosticsLog() {
        val context = getApplication<Application>()
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            runCatching { dev.rallypulse.capture.capture.CaptureStore.get(context).reset() }
        }
    }

    /**
     * Corpus export (unrooted-safe, 2026-12-07): copies the Room DB (db + wal)
     * into the export dir and returns a shareable URI — works on a release
     * build too, where `run-as` no longer applies. Contains club message
     * content: user (club admin) handles the file (PRD §11).
     */
    fun exportCorpus(): android.net.Uri? = runCatching {
        val context = getApplication<Application>()
        val stamp = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US)
            .format(java.util.Date())
        val dir = java.io.File(context.cacheDir, "export").apply { mkdirs() }
        val out = java.io.File(dir, "rallypulse_corpus_$stamp.db")
        // Checkpoint the WAL into the main file so the export is one self-contained db.
        val dbFile = context.getDatabasePath("rallypulse.db")
        val checkpoint = android.database.sqlite.SQLiteDatabase.openDatabase(
            dbFile.absolutePath, null,
            android.database.sqlite.SQLiteDatabase.OPEN_READWRITE,
        )
        runCatching {
            checkpoint.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { /* fold WAL */ }
        }
        checkpoint.close()
        dbFile.copyTo(out, overwrite = true)
        androidx.core.content.FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            out,
        )
    }.getOrNull()

    val timezoneId: String get() = prefs.timezoneId
    val slotMinutes: Int get() = prefs.slotMinutes

    /** Feed timestamps in the club timezone (PRD §3.3), not the device default. */
    fun formatStamp(epochMs: Long): String = java.text.SimpleDateFormat
        .getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT)
        .apply { timeZone = java.util.TimeZone.getTimeZone(prefs.timezoneId) }
        .format(java.util.Date(epochMs))

    companion object {
        const val PROVIDER_DEEPSEEK = "deepseek"

        // Model install guards (user 2026-12-11): refuse the model on phones
        // with < 4 Go free disk (the 2.34 Go bundle + headroom for a partial
        // download) or < 6 Go RAM (the 3B reasoning model needs ~4.5 Go
        // resident — below that the phone kills it mid-run).
        const val MODEL_DISK_BUDGET = 4L * 1024 * 1024 * 1024
        const val MODEL_RAM_MIN = 6L * 1024 * 1024 * 1024

        fun permissionGranted(context: Context): Boolean =
            CaptureHealthMonitor.permissionGranted(context)

        fun listenerComponent(context: Context): String =
            ComponentName(context, dev.rallypulse.capture.capture.CaptureListenerService::class.java)
                .flattenToString()
    }
}
