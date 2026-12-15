package dev.rallypulse.capture.data.extract

import android.content.Context
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.ResponseFormat
import com.google.ai.edge.litertlm.SamplerConfig
import dev.rallypulse.capture.domain.extraction.ExtractionInput
import dev.rallypulse.capture.domain.extraction.ExtractionParseException
import dev.rallypulse.capture.domain.extraction.ExtractionPrompt
import dev.rallypulse.capture.domain.extraction.ExtractionParser
import dev.rallypulse.capture.domain.extraction.ValidatedEvent
import dev.rallypulse.capture.util.CaptureLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * LiteRT-LM on-device extractor — the PRIMARY backend (docs/LLM_PHASE2_PLAN.md,
 * user decision 2026-12-08). Runs a .litertlm model entirely on the phone:
 * zero network, zero club content leaving the device (PRD §11).
 *
 * Model discovery: every `*.litertlm` under the app's external files dir
 * `models/` — i.e. Android/data/dev.rallypulse.capture/files/models/ — which
 * the user populates by manual copy (in-app HF download comes later; the
 * INTERNET decision is already made for the API path anyway).
 *
 * Shared prompt + parser with [DeepseekExtractor] so the eval harness compares
 * runtimes on identical output contracts.
 *
 * Artifact pin: 0.20.1 (bumped 2026-12-08 from 0.8.0: the 0.8 native runtime
 * predates the Qwen3 architectures in our model bundles and dies on init with
 * an opaque LiteRtLmJniException). 0.20 API notes:
 *  - `Backend` is sealed classes now: `Backend.CPU()` (constructor, not enum).
 *  - `ConversationConfig` takes `systemInstruction: Contents`, not a Message.
 *  - `ResponseFormat.json(schema)` = grammar-constrained decoding: the model
 *    CANNOT emit prose — the single biggest win for a 1.7B local model.
 *    Requires `enableResponseFormat = true` on the conversation.
 *  - The Flow `sendMessageAsync` emits INCREMENTAL chunks (verified against
 *    upstream source), so we accumulate them ourselves.
 * -Xskip-metadata-version-check (app/build.gradle.kts) stays: every published
 *  version ships Kotlin-2.2 metadata, rejected by our 1.9.22 compiler.
 */
class LiteRtLmExtractor private constructor(context: Context) {

    private val appContext = context.applicationContext

    /** Where the user drops model bundles (external files dir — easy adb copy). */
    val modelDir: File = File(appContext.getExternalFilesDir(null), "models").apply { mkdirs() }

    val availableModels: List<File>
        get() = modelDir.listFiles { f -> f.isFile && f.extension.equals("litertlm", ignoreCase = true) }
            ?.sortedBy { it.name.lowercase() }
            ?: emptyList()

    @Volatile private var engine: Engine? = null
    @Volatile private var loadedModel: File? = null

    /** Reasoning models answer through a chain of thought (Ministral-3,
     *  QwQ, DeepSeek-R1…): grammar decoding starves them (2026-12-09: 0
     *  events from 17 messages). Detected by model file NAME — the shipped
     *  file is renamed with its family so this is deterministic. */
    val isReasoningModel: Boolean
        get() = loadedModel?.name?.lowercase()?.let { n ->
            listOf("reason", "ministral", "qwq", "r1", "thinking", "o1", "o3")
                .any { n.contains(it) }
        } == true

    /** Engine init takes ~10 s on a phone — always off the main thread.
     *  Serialized (P30 log 2026-12-15 22:11: two loadModel calls 60 ms apart on
     *  two threads — UI ticker + engine tick): loadModel self-unloads first, so
     *  concurrent loads kill each other's engine mid-init on a 2.2 Go model.
     *  The mutex + same-file short-circuit makes a second concurrent load a
     *  no-op and a reload of the loaded model free. */
    private val loadMutex = kotlinx.coroutines.sync.Mutex()

    suspend fun loadModel(modelFile: File) = withContext(Dispatchers.IO) {
        loadMutex.withLock {
        if (engine?.isInitialized() == true && loadedModel?.absolutePath == modelFile.absolutePath) return@withLock
        if (!modelFile.isFile) throw DeepseekExtractor.ExtractionException("modèle introuvable : ${modelFile.name}")
        // Free-RAM gate (user 2026-12-08: "are you checking free memory before
        // loading?"): refuse a model that cannot fit — the native loader dies
        // with an opaque LiteRtLmJniException on OOM, so fail early with a
        // readable reason. Rule: availMem ≥ fileSize + ~800 Mo headroom.
        val am = appContext.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
        val mem = android.app.ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        val needMo = modelFile.length() / 1048576
        val availMo = mem.availMem / 1048576
        // Headroom rule relaxed 2026-12-09 for the 2.34 GB Ministral on an 8 GB
        // phone: the LiteRT-LM loader MAPS the weights — file-backed pages are
        // reclaimable and already counted in availMem, so demanding the whole
        // fileSize + 800 Mo up front double-counts and refused a model that
        // fits. 1.15x with a 300 Mo floor still refuses models that genuinely
        // cannot fit (the OOM early-fail the user asked for 2026-12-08).
        val minAvailMo = (needMo * 115 / 100).coerceAtLeast(needMo + 300)
        if (mem.lowMemory || availMo < minAvailMo) {
            throw DeepseekExtractor.ExtractionException(
                "mémoire insuffisante : ${availMo} Mo libres pour un modèle de ${needMo} Mo",
            )
        }
        CaptureLog.d("litertlm: RAM check ok — ${availMo} Mo libres pour ${needMo} Mo")
        unload()
        val cfg = EngineConfig(
            modelPath = modelFile.absolutePath,
            backend = Backend.CPU(),        // Kirin 980: no Qualcomm NPU; GPU (OpenCL) measured later
            cacheDir = appContext.cacheDir.absolutePath,
        )
        val e = Engine(cfg)
        try {
            e.initialize()
        } catch (t: Throwable) {
            runCatching { e.close() }
            // Native init errors reference the model file, not club content —
            // surfacing them is privacy-safe and the only way to debug format
            // mismatches (e.g. a runtime older than the model architecture).
            // Full stack to logcat (2026-12-08: the 200-char UI truncation cut
            // off the part of the loader message that says WHY the file failed).
            android.util.Log.e("litertlm", "model init failed: ${modelFile.name}", t)
            throw DeepseekExtractor.ExtractionException(
                "initialisation impossible : ${t.message?.take(400) ?: t.javaClass.simpleName}",
            )
        }
        engine = e
        loadedModel = modelFile
        CaptureLog.d("litertlm: model loaded ${modelFile.name} (${modelFile.length() / 1048576} MB)")
        }
    }

    fun unload() {
        runCatching { engine?.close() }
        engine = null
        loadedModel = null
    }

    val isLoaded: Boolean get() = engine?.isInitialized() == true

    /** Display name for the stored-event provenance (model file basename). */
    val model: String? get() = loadedModel?.nameWithoutExtension

    /**
     * Install the model bundle baked into the APK's assets into [modelDir]
     * (asset paths from `models/baked.txt`, absent in the normal build).
     * Returns the installed file, or null when the APK ships no baked model.
     * Skips a re-copy when the size already matches — the copy is GBs.
     *
     * Chunked baking (2026-12-10): AGP 8.2's asset packer reads each asset
     * WHOLE into a Java byte[] — hard cap 2^31-1 bytes — so Ministral (2,34 Go)
     * cannot ship as a single asset (Qwen3, 1,75 Go, fit). The packer chunks it
     * into ordered parts, each named "<base>-NN.litertlm"; we concatenate them
     * in baked.txt order on first launch. Single-line baked.txt = the old
     * one-asset format (Qwen3 builds).
     * (User 2026-12-08: the "AVTT complet" APK carries the model baked in so a
     * fresh install runs extraction with NO download at all.)
     */
    val bakedAssetNames: List<String>
        get() = runCatching {
            appContext.assets.open("models/baked.txt").bufferedReader().use { it.readText() }
        }.getOrNull()
            ?.lines()?.map { it.trim() }?.filter { it.isNotEmpty() && it.endsWith(".litertlm") }
            .orEmpty()

    fun installBakedModel(): File? {
        val names = bakedAssetNames
        if (names.isEmpty()) return null
        val assetPaths = names.map { n -> if (n.startsWith("models/")) n else "models/$n" }
        val destName =
            if (assetPaths.size == 1) assetPaths[0].substringAfterLast('/')
            else assetPaths[0].substringAfterLast('/').replace(Regex("-\\d+\\.litertlm$"), "") + ".litertlm"

        val dest = File(modelDir, destName)
        val expected = assetPaths.sumOf { n ->
            runCatching { appContext.assets.openFd(n).use { it.length } }.getOrDefault(-1L)
        }
        if (dest.isFile && expected >= 0 && dest.length() == expected) return dest

        dest.parentFile?.mkdirs()
        val tmp = File(modelDir, dest.name + ".part")
        try {
            tmp.outputStream().use { out ->
                assetPaths.forEach { n ->
                    appContext.assets.open(n).use { input -> input.copyTo(out, 1 shl 18) }
                }
            }
            if (expected >= 0 && tmp.length() != expected) {
                tmp.delete()
                throw DeepseekExtractor.ExtractionException("modèle intégré incomplet (${tmp.length()} / $expected o)")
            }
            dest.delete()
            tmp.renameTo(dest)
            return dest
        } catch (e: Exception) {
            tmp.delete()
            throw e
        }
    }

    /**
     * Run extraction over a batch, chunked like the DeepSeek path (small local
     * models truncate more easily; per-chunk failure keeps the others).
     */
    suspend fun extract(
        timezoneId: String,
        batch: List<ExtractionInput>,
        onEvents: suspend (List<ValidatedEvent>) -> Unit = {},
    ): DeepseekExtractor.Result = withContext(Dispatchers.IO) {
        val e = engine ?: throw DeepseekExtractor.ExtractionException("modèle LiteRT-LM non chargé")
        require(batch.isNotEmpty()) { "empty batch" }

        var events = emptyList<ValidatedEvent>()
        var failures = 0
        // One question for many messages (user 2026-12-10: "80 mins is
        // UNACCEPTABLE — max 3-5 mins… feed the model ONE single question
        // instead of one per message"). Generation cost is dominated by
        // OUTPUT tokens: per-message prompts re-prefill the system prompt
        // every time and pay full chain-of-thought per message. One batched
        // prompt answers all messages in a single CoT. Truncated tails are
        // salvaged by the parser's positional fallback + per-message rescue.
        val chunkSize = if (isReasoningModel) REASONING_CHUNK_SIZE else CHUNK_SIZE
        // Token-budget chunking (user 2026-12-11, phone proof "Input token ids
        // are too long: 4617 >= 4096"): a fixed 8-message chunk overflows the
        // model's 4096-token input when one message is a long announcement (the
        // galette-tournament post) — the whole run dies and the backlog STALLS.
        // Chunks come from the real prompt sizes: ≤ chunkSize messages AND ≤
        // ExtractionPrompt.CHUNK_CHAR_BUDGET prompt chars per chunk.
        for (chunk in ExtractionPrompt.chunksFor(batch, chunkSize)) {
            // A chunk is only truly answered when EVERY message id came back.
            // 2026-12-09 (Enzo): a 4-message chunk returned 1 object, the run
            // called it success, and Enzo's closure announcement was silently
            // never extracted — the model returns partial arrays.
            val covered = HashSet<Long>()
            try {
                val got = extractChunk(e, timezoneId, chunk)
                events += got
                onEvents(got) // persist per chunk — the 1.7B run is long; EMUI kills processes
                covered += got.map { it.messageId }
            } catch (_: ExtractionParseException) { /* whole chunk dead — rescue below */ }
            val missing = chunk.filter { it.id !in covered }
            if (missing.isNotEmpty()) {
                CaptureLog.d("litertlm: ${missing.size}/${chunk.size} unanswered, retrying per message")
                for (one in missing) {
                    try {
                        val got = extractChunk(e, timezoneId, listOf(one))
                        events += got
                        onEvents(got)
                        covered += one.id
                    } catch (t: Throwable) {
                        // Why does the 1.7B miss single messages? Failure class
                        // only — the parser's message can embed model output
                        // snippets, and echoes must never reach the log (PRD §11).
                        CaptureLog.d("litertlm: msg ${one.id} rescue failed: ${t.javaClass.simpleName}")
                    }
                }
                if (covered.isEmpty()) failures++
            }
        }
        if (events.isEmpty() && failures > 0) {
            throw ExtractionParseException("tous les lots ont échoué (réponses invalides)")
        }
        CaptureLog.d("litertlm: ok, ${events.size}/${batch.size} event(s), $failures chunk(s) failed")
        DeepseekExtractor.Result(events, "chunks=$failures")
    }

    private suspend fun extractChunk(
        engine: Engine,
        timezoneId: String,
        batch: List<ExtractionInput>,
    ): List<ValidatedEvent> {
        val ids = batch.map { it.id }
        // Group roles travel with the batch: the non-admin closure gate
        // (user 2026-12-11, Pierre's question as a 0.7 closure) is enforced in
        // ExtractionParser.parse via this map.
        val roles = batch.associate { it.id to it.groupRole }
        val prompt = ExtractionPrompt.batchUserPrompt(timezoneId, batch)
        // Reasoning models (Ministral-3, 2026-12-09) MUST think before answering
        // (card: "works the problem step-by-step", "generous token budget").
        // Grammar-constrained decoding forbids the chain of thought and the
        // model collapses to {"events":[]} — 0 events from 17 messages. So for
        // reasoning models: free-form answer with the strict JSON reminder;
        // the parser already tolerates fences/prose/truncation.
        if (isReasoningModel) {
            val rawR = send(
                engine,
                prompt + "\nRÉPONDS UNIQUEMENT PAR LE TABLEAU JSON, RIEN D'AUTRE.",
                batch = batch,
                sampler = SamplerConfig(topK = 20, topP = 0.95, temperature = 0.3),
            )
            return try {
                ExtractionParser.parse(extractEventsArray(rawR), ids, roles)
            } catch (pe: ExtractionParseException) {
                CaptureLog.d("litertlm: reasoning free-form parse failed (raw=${rawR.length})")
                throw pe
            }
        }
        val raw = send(engine, prompt, responseFormat = EVENTS_FORMAT, batch = batch)
        val payload = extractEventsArray(raw)
        val got = try {
            ExtractionParser.parse(payload, ids, roles)
        } catch (pe: ExtractionParseException) {
            // Grammar decoding can be refused by a model whose template the
            // runtime doesn't support; fall back to the same blunt reminder
            // the API path uses. Never log the echo (PRD §11).
            CaptureLog.d("litertlm: parse failed (grammar on, raw=${raw.length}), retrying without grammar")
            val raw2 = send(
                engine,
                prompt + "\nRÉPONDS UNIQUEMENT PAR LE TABLEAU JSON, RIEN D'AUTRE.",
                batch = batch,
            )
            try {
                ExtractionParser.parse(extractEventsArray(raw2), ids, roles)
            } catch (pe2: ExtractionParseException) {
                CaptureLog.d("litertlm: parse failed too (grammar off, raw2=${raw2.length})")
                throw pe2
            }
        }
        // Grammar's "empty array" attractor (2026-12-09, Enzo): under strict
        // grammar + greedy sampling the 1.7B answers {"events":[]} for many
        // single messages. One ungrammatical, sampled retry breaks the attractor.
        if (got.isEmpty() && batch.size == 1) {
            CaptureLog.d("litertlm: grammar answered empty for single msg, retrying ungrammatical")
            val raw3 = send(
                engine,
                prompt + "\nRÉPONDS UNIQUEMENT PAR LE TABLEAU JSON, RIEN D'AUTRE.",
                batch = batch,
                sampler = SamplerConfig(topK = 40, topP = 0.9, temperature = 0.4),
            )
            return runCatching { ExtractionParser.parse(extractEventsArray(raw3), ids, roles) }.getOrDefault(got)
        }
        return got
    }

    /**
     * One streaming generation; accumulates the incremental Flow chunks.
     * [responseFormat] = grammar-constrained JSON decoding when non-null.
     */
    private suspend fun send(
        engine: Engine,
        prompt: String,
        responseFormat: ResponseFormat? = null,
        batch: List<ExtractionInput> = emptyList(),
        sampler: SamplerConfig = SamplerConfig(topK = 1, topP = 0.9, temperature = 0.1),
    ): String {
        val convo = engine.createConversation(
            ConversationConfig(
                systemInstruction = Contents.of(ExtractionPrompt.EXTRACTION_SYSTEM),
                samplerConfig = sampler,
                enableResponseFormat = true,
                // One full event is ~180 tokens; the library default cut the
                // array after the first object (Enzo's 3 closures arrived as 1,
                // 2026-12-09). Ministral-3 REASONS before answering (the card:
                // "works the problem step-by-step", "generous token budget") —
                // its thought tokens count here too. KV context is 4096, so cap
                // the output below it: prompt + thought + JSON must co-fit.
                maxOutputToken = (1024 + batch.size * 500).coerceAtMost(2400),
            ),
        )
        return try {
            val sb = StringBuilder()
            convo.sendMessageAsync(Message.of(prompt), responseFormat = responseFormat).collect { msg ->
                msg.contents.contents.filterIsInstance<Content.Text>().forEach { sb.append(it.text) }
            }
            sb.toString()
        } finally {
            runCatching { convo.close() }
        }
    }

    /** Unwrap {"events": [...]}; pass through a bare [...]; otherwise hand the
     *  whole string to the parser, which reports a clear parse failure. */
    private fun extractEventsArray(modelContent: String): String {
        val t = modelContent.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        val el = runCatching { JSON.parseToJsonElement(t) }.getOrNull() ?: return t
        return when {
            el is kotlinx.serialization.json.JsonObject && el.containsKey("events") -> el["events"].toString()
            el is kotlinx.serialization.json.JsonArray -> t
            else -> t
        }
    }

    private val JSON = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }

    companion object {
        /** Small models overrun their context/output more easily than the API.
         *  Non-reasoning (grammar path): 4 messages per prompt.
         *  Reasoning (Ministral-3, user 2026-12-10): ONE question for 8
         *  messages — the whole 17-message backlog is ~3 generations instead
         *  of 17. 8 events × ~180 tokens + CoT ≈ 2400 = the output cap; a
         *  truncated tail is rescued per message by the loop below. */
        private const val CHUNK_SIZE = 4
        private const val REASONING_CHUNK_SIZE = 8

        const val PROVIDER = "litertlm"

        /** Process singleton (2026-12-13): the UI ViewModel and the background
         *  engine share ONE loaded model. Two instances would load the 3B
         *  reasoning model twice — ~9 Go on an 8 Go phone, killed on the spot. */
        @Volatile
        private var instance: LiteRtLmExtractor? = null

        fun get(context: Context): LiteRtLmExtractor = instance ?: synchronized(this) {
            instance ?: LiteRtLmExtractor(context).also { instance = it }
        }

        /** Grammar schema for ResponseFormat.json: the events envelope the
         *  parser expects. Nullable fields mirror the prompt's `... ou null`. */
        private val EVENTS_FORMAT: ResponseFormat = ResponseFormat.json(
            """
            {
              "type": "object",
              "properties": {
                "events": {
                  "type": "array",
                  "items": {
                    "type": "object",
                    "properties": {
                      "message_id":    { "type": "integer" },
                      "intent":        { "type": "string" },
                      "person":        { "type": ["string", "null"] },
                      "date_start":    { "type": ["string", "null"] },
                      "time_start":    { "type": ["string", "null"] },
                      "time_end":      { "type": ["string", "null"] },
                      "confidence":    { "type": "number" },
                      "requires_review": { "type": "boolean" },
                      "reason":        { "type": "string" }
                    },
                    "required": ["message_id", "intent", "confidence", "requires_review", "reason"]
                  }
                }
              },
              "required": ["events"]
            }
            """.trimIndent(),
        )
    }
}
