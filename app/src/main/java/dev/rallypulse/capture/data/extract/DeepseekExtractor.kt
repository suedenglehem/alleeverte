package dev.rallypulse.capture.data.extract

import android.content.Context
import dev.rallypulse.capture.domain.extraction.ExtractionInput
import dev.rallypulse.capture.domain.extraction.ExtractionParseException
import dev.rallypulse.capture.domain.extraction.ExtractionPrompt
import dev.rallypulse.capture.domain.extraction.ExtractionParser
import dev.rallypulse.capture.domain.extraction.ValidatedEvent
import dev.rallypulse.capture.util.CaptureLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import javax.net.ssl.HttpsURLConnection

/**
 * DeepSeek (OpenAI-compatible chat-completions) extractor — the FIRST backend
 * per the user (2026-12-08: "make it work with external api. i have deepseek api
 * access"). LiteRT-LM stays the planned primary once integrated
 * (docs/LLM_PHASE2_PLAN.md); both share [ExtractionPrompt] + [ExtractionParser]
 * so results are comparable.
 *
 * Privacy (PRD §11): this is the ONLY path that sends club content off the
 * phone. It runs only on explicit user action (per-run opt-in in the UI), sends
 * sender name + text + capture time for the selected messages, and logs no
 * message content. Key lives in app-private SharedPreferences, never logged.
 */
class DeepseekExtractor(context: Context) {

    private val config = ExtractionConfig(context)
    private val json = Json { ignoreUnknownKeys = true }

    data class Result(val events: List<ValidatedEvent>, val rawPreview: String)

    class ExtractionException(message: String) : Exception(message)

    val isConfigured: Boolean get() = config.isConfigured

    val model: String get() = config.model

    /**
     * Connectivity + auth smoke test: one tiny chat-completions call (no club
     * content in the body). Returns a short human-readable verdict.
     */
    suspend fun testConnection(): String = withContext(Dispatchers.IO) {
        if (!config.isConfigured) return@withContext "Clé API manquante"
        val body = buildJsonObject {
            put("model", config.model)
            put("max_tokens", 16)
            putJsonArray("messages") {
                add(buildJsonObject {
                    put("role", "user")
                    put("content", "Réponds par un seul mot : OK")
                })
            }
        }
        runCatching { postChatCompletion(body.toString()) }
            .fold(
                onSuccess = { reply ->
                    "Connexion OK — ${config.model} a répondu : « ${reply.trim().take(40)} »"
                },
                onFailure = { e ->
                    when (e) {
                        is ExtractionException -> "Échec : ${e.message}"
                        else -> "Échec : ${e.message?.take(80) ?: e.javaClass.simpleName}"
                    }
                },
            )
    }

    /**
     * One chat-completions call for the whole batch (formulaic club messages;
     * one JSON array back). Throws [ExtractionException] on transport/HTTP/shape
     * failure, [ExtractionParseException] when the model answered but not in JSON.
     */
    /**
     * Extract over an arbitrary-size batch in small chunks. Chunk size matters:
     * deepseek-flash spends hidden reasoning tokens, and a 20-message answer
     * overruns the output limit and comes back truncated mid-JSON (the
     * 2026-12-08 "Ré-extraire → JSON invalide" failure). 5 messages/call keeps
     * answers comfortably inside the cap; failures in one chunk never lose the
     * others — a chunk that still fails after the reminder retry is skipped
     * (those messages stay in the pending queue).
     */
    suspend fun extract(
        timezoneId: String,
        batch: List<ExtractionInput>,
        onEvents: suspend (List<ValidatedEvent>) -> Unit = {},
    ): Result = withContext(Dispatchers.IO) {
        require(batch.isNotEmpty()) { "empty batch" }
        if (!config.isConfigured) throw ExtractionException("DeepSeek non configuré (clé API manquante)")

        val events = mutableListOf<ValidatedEvent>()
        var failures = 0
        for (chunk in batch.chunked(CHUNK_SIZE)) {
            // A chunk is only truly answered when EVERY message id came back.
            // 2026-12-09 (Enzo): the model returned 1 object for a 4-message
            // chunk and the run called it success — the other 3 messages, the
            // closure announcement among them, were silently never extracted.
            val covered = HashSet<Long>()
            try {
                val got = extractChunk(timezoneId, chunk).events
                events += got
                onEvents(got) // persist per chunk: a killed process must not lose finished work
                covered += got.map { it.messageId }
            } catch (e: ExtractionException) {
                throw e  // auth/network: abort immediately, don't hammer the API
            } catch (_: ExtractionParseException) { /* whole chunk dead — rescue below */ }
            val missing = chunk.filter { it.id !in covered }
            if (missing.isNotEmpty()) {
                CaptureLog.d("extract: ${missing.size}/${chunk.size} unanswered, retrying per message")
                var saved = 0
                for (one in missing) {
                    try {
                        val got = extractChunk(timezoneId, listOf(one)).events
                        events += got
                        onEvents(got)
                        covered += one.id
                        saved++
                    } catch (e2: ExtractionException) {
                        throw e2  // auth/network: abort the whole run
                    } catch (_: ExtractionParseException) { /* stays pending */ }
                }
                if (covered.isEmpty()) failures++
            }
        }
        if (events.isEmpty() && failures > 0) {
            throw ExtractionParseException("tous les lots ont échoué (réponses invalides)")
        }
        CaptureLog.d("extract: deepseek ok, ${events.size}/${batch.size} event(s), $failures chunk(s) failed, model=${config.model}")
        Result(events, "chunks=$failures")
    }

    private suspend fun extractChunk(
        timezoneId: String,
        batch: List<ExtractionInput>,
    ): Result {
        // ~250 output tokens per event: a full JSON object with reason + all nulls
        // runs 120–180 tokens; too small a cap truncates the array mid-answer.
        val body = buildJsonObject {
            put("model", config.model)
            put("temperature", 0.1)          // extraction, not creativity
            put("max_tokens", (batch.size * 250).coerceAtMost(8000))
            put("response_format", buildJsonObject { put("type", "json_object") })
            putJsonArray("messages") {
                add(buildJsonObject {
                    put("role", "system")
                    put("content", ExtractionPrompt.EXTRACTION_SYSTEM)
                })
                add(buildJsonObject {
                    put("role", "user")
                    put("content", ExtractionPrompt.batchUserPrompt(timezoneId, batch))
                })
            }
        }

        val raw = postChatCompletion(body.toString())
        // response_format=json_object makes the model answer {"events": [...]};
        // tolerate a bare array too (older endpoints / other providers).
        val ids = batch.map { it.id }
        val roles = batch.associate { it.id to it.groupRole } // non-admin closure gate
        val payloadText = extractEventsArray(raw)
        val events = try {
            ExtractionParser.parse(payloadText, ids, roles)
        } catch (pe: ExtractionParseException) {
            // One retry with a blunt reminder — small models sometimes answer in
            // prose on the first pass even under json_object. The exception text
            // can echo model output (club content) — never log it (PRD §11).
            CaptureLog.d("extract: parse failed, retrying once")
            val body2 = buildJsonObject {
                put("model", config.model)
                put("temperature", 0.0)
                put("max_tokens", (batch.size * 250).coerceAtMost(8000))
                put("response_format", buildJsonObject { put("type", "json_object") })
                putJsonArray("messages") {
                    add(buildJsonObject {
                        put("role", "system")
                        put("content", ExtractionPrompt.EXTRACTION_SYSTEM)
                    })
                    add(buildJsonObject {
                        put("role", "user")
                        put("content", ExtractionPrompt.batchUserPrompt(timezoneId, batch) +
                            "\nRÉPONDS UNIQUEMENT PAR LE TABLEAU JSON, RIEN D'AUTRE.")
                    })
                }
            }
            ExtractionParser.parse(extractEventsArray(postChatCompletion(body2.toString())), ids, roles)
        }
        return Result(events, raw.take(400))
    }

    private fun postChatCompletion(bodyJson: String): String {
        val url = URL(config.baseUrl.trimEnd('/') + "/chat/completions")
        val conn = (url.openConnection() as HttpsURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 20_000
            readTimeout = 120_000   // a hosted reasoning call can be slow
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Authorization", "Bearer ${config.apiKey}")
        }
        try {
            conn.outputStream.use { it.write(bodyJson.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                // Body may echo request content on 4xx — never log it (PRD §11).
                throw ExtractionException("HTTP $code de l'API DeepSeek")
            }
            val root = json.parseToJsonElement(text).jsonObject
            val content = root["choices"]?.jsonArray?.firstOrNull()?.jsonObject
                ?.get("message")?.jsonObject?.get("content")?.jsonPrimitive?.content
                ?: throw ExtractionException("réponse de l'API sans contenu")
            return content
        } catch (e: IOException) {
            throw ExtractionException("réseau indisponible : ${e.message?.take(80)}")
        } finally {
            conn.disconnect()
        }
    }

    /** Unwrap {"events": [...]}; pass through a bare [...]; otherwise hand the
     *  whole string to the parser, which reports a clear parse failure. */
    private fun extractEventsArray(modelContent: String): String {
        val t = modelContent.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        val el = runCatching { json.parseToJsonElement(t) }.getOrNull() ?: return t
        return when {
            el is JsonObject && el.containsKey("events") -> el["events"].toString()
            el is kotlinx.serialization.json.JsonArray -> t
            // Some models answer {"0": {...}, "1": {...}} — collect the object values.
            el is JsonObject && el.values.all { it is JsonObject } ->
                "[" + el.values.joinToString(",") { it.toString() } + "]"
            else -> t
        }
    }

    companion object {
        /** Messages per API call — bigger answers overrun the reasoning-model output cap. */
        private const val CHUNK_SIZE = 5
    }
}
