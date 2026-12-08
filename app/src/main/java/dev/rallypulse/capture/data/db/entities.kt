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
