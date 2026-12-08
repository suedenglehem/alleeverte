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

    @Query("SELECT COUNT(*) FROM messages")
    fun observeCount(): Flow<Int>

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

    @Query("DELETE FROM messages")
    suspend fun clear()
}

@Dao
interface MemberDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(member: MemberEntity): Long

    @Query("SELECT * FROM members ORDER BY canonicalName")
    suspend fun all(): List<MemberEntity>

    @Query("SELECT * FROM members WHERE LOWER(canonicalName) = LOWER(:name) LIMIT 1")
    suspend fun findByCanonicalName(name: String): MemberEntity?
}

@Dao
interface ProcessingRunDao {
    @Insert
    suspend fun insert(run: ProcessingRunEntity): Long

    @Query("UPDATE processing_runs SET finishedAtMs = :finishedAtMs, status = :status, errorSummary = :errorSummary WHERE id = :id")
    suspend fun finish(id: Long, finishedAtMs: Long, status: String, errorSummary: String? = null)

    @Query("SELECT * FROM processing_runs ORDER BY startedAtMs DESC LIMIT :limit")
    suspend fun recent(limit: Int): List<ProcessingRunEntity>
}
