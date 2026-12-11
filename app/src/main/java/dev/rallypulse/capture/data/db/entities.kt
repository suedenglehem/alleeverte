package dev.rallypulse.capture.data.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Room entities — Phase 1 scope of the PRD §8 data model: the capture and
 * message layer (SourceGroup, CapturedNotification, Message, Member).
 * ExtractedEvent / OpeningHours / AvailabilityException arrive in Phase 2
 * with the event engine. Schema is versioned from v1 with exportSchema=true
 * (PRD 17.13: versioned migrations).
 */

@Entity(
    tableName = "source_groups",
    indices = [Index("matchKey", unique = false), Index("role")],
)
data class SourceGroupEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val displayName: String,
    /** Normalized, accent/case-insensitive matching key (GroupTitleNormalizer.matchKey). */
    val matchKey: String,
    /** "ATTENDANCE" | "ANNOUNCEMENTS" — PRD §3.3. */
    val role: String,
    val packageName: String,
    val conversationKey: String? = null,
    val enabled: Boolean = true,
    val createdAtMs: Long,
    val updatedAtMs: Long,
)

@Entity(
    tableName = "captured_notifications",
    indices = [Index(value = ["dedupeKey"], unique = true), Index("groupId"), Index("receivedAtMs")],
)
data class CapturedNotificationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val dedupeKey: String,
    val packageName: String,
    val notificationKey: String? = null,
    val groupKey: String? = null,
    val postedAtMs: Long? = null,
    val receivedAtMs: Long,
    /** Null until the payload's conversation title matched a configured group. */
    val groupId: Long? = null,
    val senderDisplayName: String? = null,
    /** Minimized raw text (PRD §8: minimize retention of raw text). */
    val rawText: String? = null,
    /** Raw conversation/notification title as observed — feeds group discovery (PRD 5.3). */
    val observedTitleRaw: String? = null,
    /** Normalized match key of observedTitleRaw (GroupTitleNormalizer.matchKey). */
    val observedTitleKey: String? = null,
    val payloadKind: String,
    val isTruncatedOrSummary: Boolean = false,
    val captureQuality: String,
    val processingStatus: String = "PENDING",
    val errorCode: String? = null,
)

@Entity(
    tableName = "messages",
    indices = [Index(value = ["dedupeKey"], unique = true), Index("groupId"), Index("messageTimestampMs")],
)
data class MessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** Content-stable key (MessageDedupe.dedupeKey) — unique across re-posts. */
    val dedupeKey: String,
    val groupId: Long? = null,
    val senderDisplayName: String? = null,
    val senderMemberId: Long? = null,
    /** Real WhatsApp send time when known. */
    val messageTimestampMs: Long? = null,
    /** True when date must fall back to notification post time (summary-only). */
    val timestampIsFallback: Boolean = false,
    val text: String,
    val sourceNotificationId: Long? = null,
    /** "FULL" | "SUMMARY_ONLY" | "TRUNCATED_SUSPECTED". */
    val contentCompleteness: String,
    val createdAtMs: Long,
)

@Entity(tableName = "members")
data class MemberEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val canonicalName: String,
    /** JSON array of administrator-managed aliases (PRD 7.1). */
    val aliasesJson: String = "[]",
    /**
     * Stable Android Person.key captured from notifications (2026-12-08: user
     * decision — use every identity signal WhatsApp exposes). When set, messages
     * with the same key are the SAME person regardless of display name.
     */
    val personKey: String? = null,
    val personUri: String? = null,
    /** 0.0..1.0 — identity is never inferred as certain from display names (PRD 7.1). */
    val identityConfidence: Double = 0.0,
    val isActive: Boolean = true,
)

@Entity(tableName = "processing_runs")
data class ProcessingRunEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val startedAtMs: Long,
    val finishedAtMs: Long? = null,
    val provider: String,
    val modelId: String? = null,
    val status: String,
    val errorSummary: String? = null,
)

/**
 * Extracted event (PRD §6.3/§8), schema v3. Deliberately denormalized snapshot:
 * the source text is NOT copied here (PRD §8 minimize retention) — the event
 * points back at its message row, which is the retained single copy. Confidence
 * and requires_review are decision-support only (PRD §7.6); the human verdict
 * ([humanStatus]) is what the ledger trusts once set.
 */
@Entity(
    tableName = "extracted_events",
    indices = [Index("messageId"), Index("requiresReview"), Index("intent"), Index("dateStart")],
)
data class ExtractedEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /**
     * Source message — NULL once the message is gone (retention/purge DETACH the
     * verdict, they never delete it: user 2026-12-11, the Sunday message that
     * announces next week's Tuesday must not die with its 7-day message).
     */
    val messageId: Long?,
    val intent: String,
    val intentRaw: String,
    val person: String?,
    val dateStart: String?,
    val timeStart: String?,
    val timeEnd: String?,
    val confidence: Double,
    val requiresReview: Boolean,
    val reason: String?,
    /** "deepseek" | later "litertlm:qwen-1.5b" — provenance (PRD §5.1 step 12). */
    val provider: String,
    val modelId: String?,
    val extractedAtMs: Long,
    /** "UNREVIEWED" | "ACCEPTED" | "REJECTED" — admin audit (PRD §7.5 corrections). */
    val humanStatus: String = "UNREVIEWED",
    /**
     * Source snapshot (v5): taken from the message the moment the verdict is
     * detached — the review UI and the band-source popup keep showing the
     * exact WhatsApp text after the message row itself is purged.
     */
    val sourceText: String? = null,
    val sourceSender: String? = null,
    val sourceTs: Long? = null,
)

