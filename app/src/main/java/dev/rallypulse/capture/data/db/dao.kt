package dev.rallypulse.capture.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface SourceGroupDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(group: SourceGroupEntity): Long

    @Query("SELECT * FROM source_groups ORDER BY displayName")
    suspend fun all(): List<SourceGroupEntity>

    @Query("SELECT * FROM source_groups ORDER BY displayName")
    fun observeAll(): Flow<List<SourceGroupEntity>>

    @Query("SELECT * FROM source_groups WHERE matchKey = :matchKey AND enabled = 1 LIMIT 1")
    suspend fun findByMatchKey(matchKey: String): SourceGroupEntity?

    @Query("UPDATE source_groups SET displayName = :displayName, matchKey = :matchKey, updatedAtMs = :updatedAtMs WHERE id = :id")
    suspend fun rename(id: Long, displayName: String, matchKey: String, updatedAtMs: Long)

    @Query("UPDATE source_groups SET enabled = :enabled, updatedAtMs = :updatedAtMs WHERE id = :id")
    suspend fun setEnabled(id: Long, enabled: Boolean, updatedAtMs: Long)

    @Query("UPDATE source_groups SET role = :role, updatedAtMs = :updatedAtMs WHERE id = :id")
    suspend fun setRole(id: Long, role: String, updatedAtMs: Long)

    /** Remove a group discovered from the app's own notification title (keepalive banner). */
    @Query("DELETE FROM source_groups WHERE matchKey = :matchKey")
    suspend fun deleteByMatchKey(matchKey: String): Int

    @Query("SELECT MAX(receivedAtMs) FROM captured_notifications WHERE groupId = :groupId")
    suspend fun lastObservedNotificationMs(groupId: Long): Long?
}

@Dao
interface CapturedNotificationDao {
    /** INSERT-or-ignore on the unique dedupeKey: redelivered notifications are inert. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(notification: CapturedNotificationEntity): Long

    @Query("SELECT * FROM captured_notifications WHERE processingStatus = :status ORDER BY receivedAtMs LIMIT :limit")
    suspend fun byStatus(status: String, limit: Int): List<CapturedNotificationEntity>

    @Query("UPDATE captured_notifications SET processingStatus = :status, errorCode = :errorCode WHERE id = :id")
    suspend fun setStatus(id: Long, status: String, errorCode: String? = null)

    @Query("UPDATE captured_notifications SET groupId = :groupId WHERE id = :id")
    suspend fun assignGroup(id: Long, groupId: Long)

    /** Captured notifications with an observed title that no group owned yet. */
    @Query("""
        SELECT * FROM captured_notifications
        WHERE groupId IS NULL AND observedTitleKey IS NOT NULL
        ORDER BY receivedAtMs
    """)
    suspend fun unassignedWithObservedTitle(): List<CapturedNotificationEntity>

    /** Attribute every unowned notification whose observed title matches a configured group. */
    @Query("""
        UPDATE captured_notifications
        SET groupId = :groupId
        WHERE groupId IS NULL AND observedTitleKey = :matchKey
    """)
    suspend fun assignByObservedTitle(matchKey: String, groupId: Long): Int

    /**
     * Privacy sweep (PRD §11): for notifications that belong to no configured
     * club group, drop the message content (raw text, sender) — only the
     * discovery metadata (observed title) is kept, used to add new groups.
     */
    @Query("""
        UPDATE captured_notifications
        SET rawText = NULL, senderDisplayName = NULL, processingStatus = 'UNMATCHED'
        WHERE groupId IS NULL AND (rawText IS NOT NULL OR senderDisplayName IS NOT NULL)
    """)
    suspend fun stripUnmatchedContent(): Int

    /**
     * Privacy sweep step (PRD §11): a group row can be deleted (self-notification
     * purge, wrong group removed) while its captured rows still reference its id —
     * an orphan groupId escapes stripUnmatchedContent/deleteUnmatched (field
     * finding 2026-12-08: "RallyPulse — capture active" rows kept content with
     * groupId=3 pointing at a deleted group). Nulling groupId re-orphans them
     * into the regular unmatched sweeps below.
     */
    @Query("""
        UPDATE captured_notifications
        SET groupId = NULL
        WHERE groupId IS NOT NULL AND groupId NOT IN (SELECT id FROM source_groups)
    """)
    suspend fun orphanDeletedGroups(): Int

    @Query("SELECT COUNT(*) FROM captured_notifications WHERE processingStatus = 'PENDING'")
    fun observePendingCount(): Flow<Int>

    @Query("SELECT MAX(receivedAtMs) FROM captured_notifications")
    suspend fun lastReceivedMs(): Long?

    @Query("SELECT MAX(receivedAtMs) FROM captured_notifications")
    fun observeLastReceivedMs(): Flow<Long?>

    /** Distinct observed titles for group discovery (PRD 5.3), newest first. */
    @Query("""
        SELECT observedTitleKey AS titleKey, MAX(observedTitleRaw) AS titleRaw,
               MAX(receivedAtMs) AS lastSeenMs
        FROM captured_notifications
        WHERE observedTitleRaw IS NOT NULL AND observedTitleKey IS NOT NULL
        GROUP BY observedTitleKey
        ORDER BY lastSeenMs DESC
        LIMIT :limit
    """)
    fun observeObservedTitles(limit: Int): Flow<List<ObservedTitle>>

    @Query("SELECT COUNT(*) FROM captured_notifications")
    fun observeNotificationCount(): Flow<Int>

    /** Retention sweep: notifications whose own age passed (see MessageDao.purgeOlderThan). */
    @Query("DELETE FROM captured_notifications WHERE receivedAtMs < :beforeMs")
    suspend fun deleteOlderThan(beforeMs: Long): Int

    /** "purger" cascade: source notifications of purged noise messages. */
    @Query("DELETE FROM captured_notifications WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<Long>): Int

    @Query("DELETE FROM captured_notifications")
    suspend fun clear()
}

/** Projection of one observed notification title, for onboarding discovery. */
data class ObservedTitle(val titleKey: String, val titleRaw: String, val lastSeenMs: Long)

@Dao
interface MessageDao {
    /** INSERT-or-ignore on unique dedupeKey — the msgTs-stable dedupe (Phase 0 §5). */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(message: MessageEntity): Long

    @Query("SELECT EXISTS(SELECT 1 FROM messages WHERE dedupeKey = :dedupeKey)")
    suspend fun existsByDedupeKey(dedupeKey: String): Boolean

    @Query("SELECT * FROM messages WHERE groupId = :groupId ORDER BY messageTimestampMs DESC LIMIT :limit")
    suspend fun recentForGroup(groupId: Long, limit: Int): List<MessageEntity>

    /**
     * Content identity of a message: (group, sender, text). The same content
     * reaches us twice — once in the MessagingStyle payload (real msgTs),
     * once in a summary (post-time bucket) — so content, not time, is the
     * merge axis (field finding on P30, 2026-12-07: same message produced
     * two rows under the time-keyed dedupe). `IS` semantics match NULL senders.
     */
    @Query("""
        SELECT * FROM messages
        WHERE groupId IS :groupId AND senderDisplayName IS :sender AND text = :text
        LIMIT 1
    """)
    suspend fun findByContent(groupId: Long?, sender: String?, text: String): MessageEntity?

    /** Upgrade a summary-only row's date to a real send time when it arrives later. */
    @Query("""
        UPDATE messages
        SET messageTimestampMs = :timestampMs, timestampIsFallback = 0, contentCompleteness = 'FULL'
        WHERE id = :id
    """)
    suspend fun upgradeToRealTimestamp(id: Long, timestampMs: Long)

    /** Admin identity merge: all messages of one display name → one member. */
    @Query("UPDATE messages SET senderMemberId = :memberId WHERE senderDisplayName = :name")
    suspend fun setMemberBySenderName(name: String, memberId: Long)

    /**
     * Collapse rows already stored with the same content (group, sender, text):
     * keep the row that has a real send timestamp (or the oldest when tied),
     * delete the weaker copies. Same rule the ingest path enforces going
     * forward; this repairs the time-keyed duplicates the earlier build left.
     */
    @Query("""
        DELETE FROM messages
        WHERE EXISTS (
            SELECT 1 FROM messages m2
            WHERE m2.groupId IS messages.groupId
              AND m2.senderDisplayName IS messages.senderDisplayName
              AND m2.text = messages.text
              AND (
                  (m2.timestampIsFallback = 0 AND messages.timestampIsFallback = 1)
                  OR (m2.timestampIsFallback = messages.timestampIsFallback AND m2.id < messages.id)
              )
        )
    """)
    suspend fun deleteContentDuplicates(): Int

    @Query("""
        SELECT * FROM messages
        WHERE groupId IS NOT NULL
        ORDER BY createdAtMs DESC LIMIT :limit
    """)
    fun observeRecent(limit: Int): Flow<List<MessageEntity>>

    /**
     * Privacy sweep (PRD §11 — minimize retention): messages without a club
     * group are unrelated-chat content and must not exist in the database.
     */
    @Query("DELETE FROM messages WHERE groupId IS NULL")
    suspend fun deleteUnmatched(): Int

    /**
     * Retention (user 2026-12-09: "max retention time of messages = 1 week,
     * older messages are purged, no question"): age is the REAL send time when
     * known, capture time as fallback.
     */
    @Query("DELETE FROM messages WHERE COALESCE(messageTimestampMs, createdAtMs) < :beforeMs")
    suspend fun deleteOlderThan(beforeMs: Long): Int

    /** Ids of the rows [deleteOlderThan] will take — for the detach pass first. */
    @Query("SELECT id FROM messages WHERE COALESCE(messageTimestampMs, createdAtMs) < :beforeMs")
    suspend fun idsOlderThan(beforeMs: Long): List<Long>

    /** See CapturedNotificationDao.orphanDeletedGroups — same repair for messages. */
    @Query("""
        UPDATE messages
        SET groupId = NULL
        WHERE groupId IS NOT NULL AND groupId NOT IN (SELECT id FROM source_groups)
    """)
    suspend fun orphanDeletedGroups(): Int

    @Query("SELECT COUNT(*) FROM messages")
    fun observeCount(): Flow<Int>

    /** One-shot count for the periodic auto-extraction change check (2026-12-09). */
    @Query("SELECT COUNT(*) FROM messages")
    suspend fun countNow(): Int

    /**
     * Retro-association: messages whose SOURCE notification has since been
     * matched to a group. Messages are created before group configuration
     * (discovery comes first in onboarding), so this closes the gap after a
     * group is configured (PRD 5.3).
     */
    @Query("""
        UPDATE messages
        SET groupId = (
            SELECT n.groupId FROM captured_notifications n
            WHERE n.id = messages.sourceNotificationId AND n.groupId IS NOT NULL
        )
        WHERE groupId IS NULL AND sourceNotificationId IS NOT NULL
          AND EXISTS (
            SELECT 1 FROM captured_notifications n
            WHERE n.id = messages.sourceNotificationId AND n.groupId IS NOT NULL
        )
    """)
    suspend fun backfillGroupFromSourceNotification(): Int

    /**
     * Extraction queue (Phase 2): club messages not yet seen by `provider`.
     * Newest first so the freshest events appear first; bounded by caller `limit`.
     */
    @Query("""
        SELECT m.* FROM messages m
        WHERE m.groupId IS NOT NULL
          AND NOT EXISTS (
              SELECT 1 FROM extracted_events e
              WHERE e.messageId = m.id AND e.provider = :provider
          )
        ORDER BY m.messageTimestampMs DESC
        LIMIT :limit
    """)
    suspend fun forExtraction(provider: String, limit: Int): List<MessageEntity>

    /** Messages joined with their group role (needed to build the prompt context). */
    @Query("""
        SELECT m.id AS messageId, g.role AS groupRole
        FROM messages m JOIN source_groups g ON g.id = m.groupId
        WHERE m.id IN (:ids)
    """)
    suspend fun rolesFor(ids: List<Long>): List<MessageGroupRole>

    /**
     * "purger" (user 2026-12-11): ids of club messages that contributed NOTHING
     * to Planning — no non-rejected event in the engaged/playing/closed intent
     * sets (EventGroups: venues, partner searches, closures). Pure noise.
     */
    @Query("""
        SELECT m.id FROM messages m
        WHERE NOT EXISTS (
            SELECT 1 FROM extracted_events e
            WHERE e.messageId = m.id
              AND e.humanStatus != 'REJECTED' AND e.intent IN (:usefulIntents)
        )
    """)
    suspend fun idsWithoutUsefulEvents(usefulIntents: List<String>): List<Long>

    /** Cascade ids for the purge: the source notifications of the given messages. */
    @Query("SELECT sourceNotificationId FROM messages WHERE id IN (:ids) AND sourceNotificationId IS NOT NULL")
    suspend fun sourceNotificationIdsFor(ids: List<Long>): List<Long>

    @Query("DELETE FROM messages WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<Long>): Int

    @Query("DELETE FROM messages")
    suspend fun clear()
}

/** (messageId, group role) projection for extraction context. */
data class MessageGroupRole(val messageId: Long, val groupRole: String)

@Dao
interface ExtractedEventDao {
    @Insert
    suspend fun insert(event: ExtractedEventEntity): Long

    /** Replace-on-rerun: one stored event per (message, provider+model). */
    @Query("DELETE FROM extracted_events WHERE messageId = :messageId AND provider = :provider")
    suspend fun deleteForMessage(messageId: Long, provider: String)

    @Query("SELECT * FROM extracted_events ORDER BY extractedAtMs DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<ExtractedEventEntity>>

    /** Events with their source message (review UI: PRD §7.5 — show the exact source message).
     *  After a detach (retention/purge), the source snapshot columns stand in.
     *  messageGroup (non-admin closure gate, user 2026-12-11): the source
     *  message's group role; NULL after a detach — a detached closure is shown
     *  (its group is unknown, the gate only fires on a KNOWN players group). */
    @Query("""
        SELECT e.*, COALESCE(m.text, e.sourceText) AS messageText,
               COALESCE(m.senderDisplayName, e.sourceSender) AS messageSender,
               COALESCE(m.messageTimestampMs, e.sourceTs) AS messageTs,
               g.role AS messageGroup
        FROM extracted_events e
        LEFT JOIN messages m ON m.id = e.messageId
        LEFT JOIN source_groups g ON g.id = m.groupId
        ORDER BY e.extractedAtMs DESC, e.id DESC
        LIMIT :limit
    """)
    fun observeRecentWithSource(limit: Int): Flow<List<EventWithSource>>

    /** Oldest-of-the-needing-review first, low confidence on top. */
    @Query("""
        SELECT e.*, COALESCE(m.text, e.sourceText) AS messageText,
               COALESCE(m.senderDisplayName, e.sourceSender) AS messageSender,
               COALESCE(m.messageTimestampMs, e.sourceTs) AS messageTs,
               g.role AS messageGroup
        FROM extracted_events e
        LEFT JOIN messages m ON m.id = e.messageId
        LEFT JOIN source_groups g ON g.id = m.groupId
        WHERE e.requiresReview = 1 AND e.humanStatus = 'UNREVIEWED'
        ORDER BY e.confidence ASC
        LIMIT :limit
    """)
    fun observeNeedsReviewWithSource(limit: Int): Flow<List<EventWithSource>>

    @Query("SELECT * FROM extracted_events WHERE messageId = :messageId AND provider = :provider")
    suspend fun forMessage(messageId: Long, provider: String): List<ExtractedEventEntity>

    @Query("UPDATE extracted_events SET humanStatus = :status WHERE id = :id")
    suspend fun setHumanStatus(id: Long, status: String)

    @Query("SELECT COUNT(*) FROM extracted_events")
    fun observeCount(): Flow<Int>

    /** Retention cascade: verdicts whose source message was purged. */
    @Query("DELETE FROM extracted_events WHERE messageId NOT IN (SELECT id FROM messages)")
    suspend fun deleteOrphans(): Int

    /**
     * Detach (user 2026-12-11): verdicts of messages about to be purged take a
     * source snapshot with them and survive with messageId = NULL. The Planning
     * keeps seeing them (dateStart is on the event); the review UI keeps the
     * exact WhatsApp text. Runs BEFORE the message DELETE.
     */
    @Query("""
        UPDATE extracted_events
        SET sourceText = (SELECT text FROM messages WHERE messages.id = extracted_events.messageId),
            sourceSender = (SELECT senderDisplayName FROM messages WHERE messages.id = extracted_events.messageId),
            sourceTs = (SELECT messageTimestampMs FROM messages WHERE messages.id = extracted_events.messageId),
            messageId = NULL
        WHERE messageId IN (:ids) AND intent IN (:usefulIntents)
    """)
    suspend fun detachForMessages(ids: List<Long>, usefulIntents: List<String>): Int

    /**
     * Safety net (runs with [deleteOrphans]): verdicts whose message row is
     * already gone take a snapshot and become detached — ONLY the ones that
     * matter to Planning. Noise verdicts stay as-is so [deleteOrphans] sweeps them.
     */
    @Query("""
        UPDATE extracted_events
        SET sourceText = (SELECT text FROM messages WHERE messages.id = extracted_events.messageId),
            sourceSender = (SELECT senderDisplayName FROM messages WHERE messages.id = extracted_events.messageId),
            sourceTs = (SELECT messageTimestampMs FROM messages WHERE messages.id = extracted_events.messageId),
            messageId = NULL
        WHERE messageId IS NOT NULL AND intent IN (:usefulIntents)
          AND messageId NOT IN (SELECT id FROM messages)
    """)
    suspend fun detachAllOrphans(usefulIntents: List<String>): Int

    @Query("DELETE FROM extracted_events")
    suspend fun clear()
}

/** An extracted event joined with its source message for the review UI (PRD §7.5). */
data class EventWithSource(
    @androidx.room.Embedded val event: ExtractedEventEntity,
    val messageText: String?,
    val messageSender: String?,
    val messageTs: Long?,
    /** Source message's group role ("ATTENDANCE" | "ANNOUNCEMENTS"); null once
     *  detached — the non-admin closure gate (user 2026-12-11) fires only on a
     *  KNOWN players group, a detached closure stays shown. */
    val messageGroup: String? = null,
)

@Dao
interface MemberDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(member: MemberEntity): Long

    @Query("SELECT * FROM members ORDER BY canonicalName")
    suspend fun all(): List<MemberEntity>

    @Query("SELECT * FROM members WHERE LOWER(canonicalName) = LOWER(:name) LIMIT 1")
    suspend fun findByCanonicalName(name: String): MemberEntity?

    /** Stable-notification-identity lookup — beats name matching when present. */
    @Query("SELECT * FROM members WHERE personKey = :key LIMIT 1")
    suspend fun findByPersonKey(key: String): MemberEntity?

    @Query("UPDATE members SET personKey = :key, personUri = :uri, identityConfidence = :confidence WHERE id = :id")
    suspend fun attachPersonIdentity(id: Long, key: String?, uri: String?, confidence: Double)

    @Query("UPDATE members SET canonicalName = :name WHERE id = :id")
    suspend fun rename(id: Long, name: String)

    @Query("UPDATE members SET aliasesJson = :json WHERE id = :id")
    suspend fun setAliases(id: Long, json: String)

    @Query("DELETE FROM members WHERE id = :id")
    suspend fun delete(id: Long)

    /**
     * Privacy self-heal (2026-12-08 incident): early field runs stored senders
     * from NON-club chats before the strict group gate existed. Later privacy
     * passes purged those message rows, but member rows survived — including
     * the owner's family contacts. A member is safe from this delete when the
     * admin created/confirmed it (identityConfidence > 0) or it carries a
     * stable person key, or some club message still references it.
     */
    @Query("""
        DELETE FROM members
        WHERE identityConfidence <= 0.0 AND personKey IS NULL
          AND id NOT IN (
              SELECT DISTINCT senderMemberId FROM messages WHERE senderMemberId IS NOT NULL
          )
    """)
    suspend fun deleteUnreferencedAutoCreated(): Int

    /** Display names seen on messages, with the member they resolved to (identity UI). */
    @Query("""
        SELECT senderDisplayName AS displayName, COUNT(*) AS messageCount, senderMemberId AS memberId
        FROM messages
        WHERE senderDisplayName IS NOT NULL AND senderDisplayName != ''
        GROUP BY senderDisplayName, senderMemberId
        ORDER BY messageCount DESC
    """)
    fun observeObservedSenders(): Flow<List<ObservedSender>>
}

/** One display name seen on captured messages + how many messages, and its member link. */
data class ObservedSender(
    val displayName: String,
    val messageCount: Int,
    val memberId: Long?,
)

@Dao
interface ProcessingRunDao {
    @Insert
    suspend fun insert(run: ProcessingRunEntity): Long

    @Query("UPDATE processing_runs SET finishedAtMs = :finishedAtMs, status = :status, errorSummary = :errorSummary WHERE id = :id")
    suspend fun finish(id: Long, finishedAtMs: Long, status: String, errorSummary: String? = null)

    @Query("SELECT * FROM processing_runs ORDER BY startedAtMs DESC LIMIT :limit")
    suspend fun recent(limit: Int): List<ProcessingRunEntity>
}
