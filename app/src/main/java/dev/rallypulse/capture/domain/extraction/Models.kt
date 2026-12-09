package dev.rallypulse.capture.domain.extraction

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Phase 2 extraction domain (PRD §6): message → structured event candidates.
 * This layer is backend-agnostic on purpose — the same [EXTRACTION_SYSTEM]
 * prompt and [ExtractionParser] are shared by the DeepSeek (API) backend and,
 * later, the on-device LiteRT-LM backend (docs/LLM_PHASE2_PLAN.md).
 */

/** PRD §6.2 intent taxonomy — kept complete so unknown intents get flagged, never dropped. */
@Serializable
enum class IntentType {
    ATTENDANCE_COMMITMENT,
    ATTENDANCE_TENTATIVE,
    ATTENDANCE_UPDATE,
    ATTENDANCE_CANCELLATION,
    ASKING_WHO_IS_COMING,
    /** "Quelqu'un pour jouer ?" / "Marco, tu joues avec moi ?" — seeking a playing partner. */
    WANT_TO_PLAY,
    CLUB_CLOSURE,
    PARTIAL_CLOSURE,
    OPENING_HOURS_CHANGE,
    SPECIAL_OPENING,
    GENERAL_ANNOUNCEMENT,
    IRRELEVANT_CHAT,
    AMBIGUOUS,
}

/**
 * The two rosters the admin actually manages (user decision 2026-12-08):
 * people engaged to come, and people who want to play with someone.
 */
object EventGroups {
    val ENGAGED = setOf(
        IntentType.ATTENDANCE_COMMITMENT,
        IntentType.ATTENDANCE_TENTATIVE,
        IntentType.ATTENDANCE_UPDATE,
        IntentType.ATTENDANCE_CANCELLATION,
    )
    val PLAYING = setOf(IntentType.WANT_TO_PLAY)
    /** Announced unavailability (user 2026-12-09: "la salle est prise jeudi soir"). */
    val CLOSED = setOf(IntentType.CLUB_CLOSURE, IntentType.PARTIAL_CLOSURE)
    fun of(intent: IntentType): EventGroup = when (intent) {
        in ENGAGED -> EventGroup.ENGAGED
        in PLAYING -> EventGroup.PLAYING
        in CLOSED -> EventGroup.CLOSED
        else -> EventGroup.OTHER
    }
}

enum class EventGroup { ENGAGED, PLAYING, CLOSED, OTHER }

/**
 * One extracted event. LLM output fields are validated by [ExtractionParser];
 * nothing unvalidated ever reaches Room. `requiresReview` + confidence are
 * decision-support, never claims of certainty (PRD §7.6).
 */
@Serializable
data class ExtractedEventDto(
    // Optional on purpose: models frequently omit it; the parser then maps
    // events positionally onto the batch (the prompt demands one per message).
    @SerialName("message_id") val messageId: Long? = null,
    val intent: String,
    val person: String? = null,
    @SerialName("date_start") val dateStart: String? = null,
    @SerialName("time_start") val timeStart: String? = null,
    @SerialName("time_end") val timeEnd: String? = null,
    val confidence: Double? = null,
    @SerialName("requires_review") val requiresReview: Boolean? = null,
    val reason: String? = null,
)

data class ValidatedEvent(
    val messageId: Long,
    val intent: IntentType,
    val intentRaw: String,
    val person: String?,
    val dateStart: String?,   // ISO yyyy-MM-dd, resolved by the model against the supplied timestamp+tz
    val timeStart: String?,   // HH:MM 24h
    val timeEnd: String?,
    val confidence: Double,   // clamped 0..1
    val requiresReview: Boolean,
    val reason: String?,
)

class ExtractionParseException(message: String) : Exception(message)
