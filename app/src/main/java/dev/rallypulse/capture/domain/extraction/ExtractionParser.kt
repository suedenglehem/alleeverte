package dev.rallypulse.capture.domain.extraction

import kotlinx.serialization.json.Json
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeParseException

/**
 * Parses + validates raw model output into [ValidatedEvent]s. The model is an
 * UNTRUSTED producer (PRD §6.4/§8: validate extracted fields, never trust raw
 * LLM output), so every field is shape-checked and unknown/invalid values are
 * downgraded to AMBIGUOUS + requires_review rather than trusted or crashed on.
 *
 * Tolerates the two classic small-model glitches: a JSON object wrapped in
 * ``` fences, and a bare object instead of an array.
 */
object ExtractionParser {

    private val json = Json { ignoreUnknownKeys = true; isLenient = false }

    private val ISO_DATE = Regex("""\d{4}-\d{2}-\d{2}""")
    private val HHMM = Regex("""\d{2}:\d{2}""")

    /**
     * @throws ExtractionParseException when no parseable JSON array/object is in
     * the payload at all. A response that merely *starts* with prose (some models
     * do that even under json_object) is recovered; a response truncated at the
     * token limit is salvaged up to its last complete event, and every salvaged
     * event is flagged for review (PRD §8: never trust a repaired LLM response).
     *
     * [expectedIds]: the message ids of the batch. Small models frequently omit
     * `message_id`; when the event count matches the batch we map events
     * positionally (the prompt contract is one per message, in order). When the
     * counts mismatch, positional mapping is unreliable → review flag.
     *
     * [roles]: messageId → group role ("ATTENDANCE" | "ANNOUNCEMENTS"). The
     * non-admin closure gate (user 2026-12-11): a closure from the players
     * group needs [CLOSURE_NON_ADMIN_MIN_CONFIDENCE] to count — the prompt
     * asks for it, the parser ENFORCES it (the model is untrusted).
     */
    fun parse(raw: String, expectedIds: List<Long> = emptyList(), roles: Map<Long, String> = emptyMap()): List<ValidatedEvent> {
        val cleaned = locateJson(stripFences(raw))
        val arrayText = when {
            cleaned.startsWith("[") -> cleaned
            cleaned.startsWith("{") -> "[$cleaned]"
            else -> throw ExtractionParseException("output contains no JSON array/object")
        }
        var partial = false
        val dtos = try {
            json.decodeFromString(ListSerializerForDto, arrayText)
        } catch (e: Exception) {
            val salvaged = salvageArray(cleaned)
                ?: throw ExtractionParseException("invalid JSON: ${e.message?.take(160)}")
            try {
                partial = true
                json.decodeFromString(ListSerializerForDto, salvaged)
            } catch (e2: Exception) {
                throw ExtractionParseException("invalid JSON: ${e.message?.take(160)}")
            }
        }
        val positionalReliable = expectedIds.size == dtos.size
        return dtos.mapIndexedNotNull { i, d ->
            validate(
                d,
                extraReview = partial,
                fallbackMessageId = expectedIds.getOrNull(i),
                fallbackReliable = positionalReliable,
                allowedIds = expectedIds.toSet(),
                roles = roles,
            )
        }
    }

    /** Skip leading prose like "Voici le résultat :" — JSON starts at the first bracket. */
    private fun locateJson(s: String): String {
        val t = s.trim()
        if (t.startsWith("[") || t.startsWith("{")) return t
        val i = listOf("[", "{").mapNotNull { t.indexOf(it).takeIf { p -> p >= 0 } }.minOrNull()
        return if (i == null) t else t.substring(i).trim()
    }

    /**
     * Cut a truncated array at the last complete top-level element and close it.
     * Works for a bare array AND for a truncated `{"events": [ …` wrapper (the
     * json_object shape — that's exactly what the 2026-12-08 "Ré-extraire"
     * failure was: a wrapper cut mid-array). Returns null when nothing complete
     * can be kept, which the caller turns into a normal parse failure.
     */
    private fun salvageArray(text: String): String? {
        val open = text.indexOf('[')
        if (open < 0) return null
        val t = text.substring(open).trim()
        if (!t.startsWith("[")) return null
        var depth = 0
        var inString = false
        var esc = false
        var lastGood = -1
        for (i in t.indices) {
            val c = t[i]
            when {
                esc -> esc = false
                inString && c == '\\' -> esc = true
                c == '"' -> inString = !inString
                !inString && (c == '{' || c == '[') -> depth++
                !inString && (c == '}' || c == ']') -> {
                    depth--
                    if (depth == 1) lastGood = i   // end of a top-level element
                }
            }
        }
        if (lastGood < 0) return null
        return t.substring(0, lastGood + 1) + "]"
    }

    private val ListSerializerForDto
        get() = kotlinx.serialization.builtins.ListSerializer(ExtractedEventDto.serializer())

    private fun stripFences(s: String): String {
        var t = s.trim()
        if (t.startsWith("```")) {
            t = t.removePrefix("```json").removePrefix("```").trim()
            if (t.endsWith("```")) t = t.removeSuffix("```").trim()
        }
        return t
    }

    private fun validate(
        d: ExtractedEventDto,
        extraReview: Boolean = false,
        fallbackMessageId: Long? = null,
        fallbackReliable: Boolean = true,
        allowedIds: Set<Long> = emptySet(),
        roles: Map<Long, String> = emptyMap(),
    ): ValidatedEvent? {
        // An id the model invented (the on-device 1.7B answers "message_id":1
        // whatever the real ids are, 2026-12-09) must NOT win: it would land
        // the event on an unrelated message while the real one stays pending
        // forever. A foreign id degrades to positional attribution + review.
        val modelId = d.messageId?.takeIf { allowedIds.isEmpty() || it in allowedIds }
        val foreignId = d.messageId != null && modelId == null
        val positionalGuess = modelId == null && fallbackMessageId != null
        val resolvedId = modelId ?: fallbackMessageId ?: return null
        val intent = IntentType.entries.firstOrNull { it.name.equals(d.intent.trim(), ignoreCase = true) }
        val confidence = (d.confidence ?: 0.0).coerceIn(0.0, 1.0)
        // Non-admin closure gate (user 2026-12-11): official closures come from
        // the announcements group; a closure from the PLAYERS group counts only
        // at confidence ≥ [CLOSURE_NON_ADMIN_MIN_CONFIDENCE], below that it is
        // demoted to AMBIGUOUS + review. The phone proved the need: Pierre's
        // question « C est ouvert et dispo la salle entre midi et 14h? » landed
        // as a 0.7 CLUB_CLOSURE on Friday — the model is untrusted, so the
        // parser enforces what the prompt only asks for.
        val nonAdminClosure = intent != null &&
            EventGroups.of(intent) == EventGroup.CLOSED &&
            roles[resolvedId] == "ATTENDANCE" &&
            confidence < CLOSURE_NON_ADMIN_MIN_CONFIDENCE
        val flagged = intent == null || d.requiresReview == true || confidence < REVIEW_THRESHOLD ||
            extraReview || foreignId || (positionalGuess && !fallbackReliable)
        return ValidatedEvent(
            messageId = resolvedId,
            intent = if (nonAdminClosure) IntentType.AMBIGUOUS else (intent ?: IntentType.AMBIGUOUS),
            intentRaw = d.intent,
            person = d.person?.trim()?.takeIf { it.isNotEmpty() && it.length <= 80 },
            dateStart = normalizeDate(d.dateStart),
            timeStart = normalizeTime(d.timeStart),
            timeEnd = normalizeTime(d.timeEnd),
            confidence = if (intent == null) 0.0 else confidence,
            // Unknown intent is the strongest signal of all that a human must look.
            requiresReview = flagged || intent == null || nonAdminClosure,
            reason = d.reason?.trim()?.takeIf { it.isNotEmpty() }?.take(200),
        )
    }

    /** Anything below this confidence needs a human (PRD §7.6). */
    const val REVIEW_THRESHOLD = 0.7

    /** A closure stated in the players group needs this confidence to count
     *  (user 2026-12-11 — official closures come from the announcements group). */
    const val CLOSURE_NON_ADMIN_MIN_CONFIDENCE = 0.95

    private fun normalizeDate(s: String?): String? {
        val t = s?.trim() ?: return null
        if (!ISO_DATE.matches(t)) return null
        return try {
            LocalDate.parse(t).toString()
        } catch (_: DateTimeParseException) {
            null
        }
    }

    private fun normalizeTime(s: String?): String? {
        val t = s?.trim() ?: return null
        if (!HHMM.matches(t)) return null
        // "24:00" is legal speech for end-of-night but not a LocalTime; map to 23:59 marker.
        if (t == "24:00") return "23:59"
        return try {
            LocalTime.of(t.substring(0, 2).toInt(), t.substring(3, 5).toInt()).toString()
        } catch (_: Exception) {
            null
        }
    }
}
