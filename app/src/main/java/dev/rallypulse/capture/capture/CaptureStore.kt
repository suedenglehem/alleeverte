package dev.rallypulse.capture.capture

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.encodeToString

/**
 * Append-only JSON-lines log of captured notifications (PRD 10.4: the capture
 * callback does minimal work — we enqueue here, the write happens on an IO
 * thread). Records live in the app's private storage only; this spike has no
 * INTERNET permission at all.
 *
 * Phase 0 only: the production data layer is Room (PRD §8) and arrives in
 * Phase 1.
 */
class CaptureStore private constructor(private val file: File, private val prefs: android.content.SharedPreferences) {

    private val json = Json { prettyPrint = false }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val queue = Channel<CaptureRecord>(capacity = Channel.UNLIMITED)
    private val dedupe = ArrayDeque<String>()
    private val dedupeSet = HashSet<String>()
    private val timeFormat = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    /**
     * Diagnostics switch (Phase 1): the JSON-lines feasibility log is no longer
     * the primary storage — Room is. When OFF, records are not written to the
     * file (in-memory dedupe keeps working; Room ingest is independent).
     */
    var diagnosticsEnabled: Boolean
        get() = prefs.getBoolean(KEY_DIAGNOSTICS, false)
        set(value) = prefs.edit().putBoolean(KEY_DIAGNOSTICS, value).apply()

    /**
     * Privacy filter for the diagnostics log (PRD §11, field finding
     * 2026-12-07: a day-long run logged the owner's personal chats).
     *
     * When club keys are set, a record whose conversation/group title does not
     * match a configured club group is written with its CONTENT stripped
     * (text, bodies, messages, text lines) — only the payload metadata stays,
     * which is what feasibility reruns actually need. Records with no title
     * are treated as non-club (conservative).
     */
    @Volatile
    var clubTitleKeys: Set<String> = emptySet()

    fun redactForPrivacy(record: CaptureRecord): CaptureRecord {
        val keys = clubTitleKeys
        val key = (record.conversationTitle ?: record.title)
            ?.let { dev.rallypulse.capture.domain.normalize.GroupTitleNormalizer.matchKey(it) }
        if (key != null && key in keys) return record
        return record.copy(
            text = null,
            titleBig = null,
            bigText = null,
            subText = null,
            contentInfo = null,
            textLines = null,
            messages = null,
            contentStored = false,
            contentCompleteness = ContentCompleteness.PARTIAL_METADATA_ONLY,
        )
    }

    init {
        scope.launch {
            for (record in queue) {
                if (!diagnosticsEnabled) continue
                runCatching { file.appendText(json.encodeToString(redactForPrivacy(record)) + "\n") }
            }
        }
    }

    fun enqueue(record: CaptureRecord) {
        queue.trySend(record)
    }

    /** Returns false and skips storage when this exact payload was seen before (PRD 5.1 dedup). */
    fun acceptByDedupe(dedupeKey: String?): Boolean {
        val key = dedupeKey ?: return true
        if (key in dedupeSet) return false
        dedupeSet.add(key)
        dedupe.addLast(key)
        while (dedupe.size > DEDUPE_WINDOW) {
            dedupeSet.remove(dedupe.removeFirst())
        }
        return true
    }

    fun reset() {
        file.delete()
        dedupe.clear()
        dedupeSet.clear()
    }

    fun file(): File = file

    fun fileLabel(): String =
        "${file.absolutePath}  ·  ${file.length()} bytes  ·  ${count()} records"

    fun count(): Int = if (file.exists()) file.readLines().size else 0

    fun nowLabel(receivedAtEpochMs: Long): String = timeFormat.format(Date(receivedAtEpochMs))

    companion object {
        private const val DEDUPE_WINDOW = 300
        private const val PREFS = "capture_diagnostics"
        private const val KEY_DIAGNOSTICS = "diagnostics_enabled"

        @Volatile
        private var instance: CaptureStore? = null

        fun get(context: Context): CaptureStore = instance ?: synchronized(this) {
            instance ?: CaptureStore(
                File(context.filesDir, "capture_records.jsonl"),
                context.getSharedPreferences(PREFS, Context.MODE_PRIVATE),
            ).also { instance = it }
        }
    }
}
