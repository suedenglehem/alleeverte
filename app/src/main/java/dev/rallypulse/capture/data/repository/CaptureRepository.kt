package dev.rallypulse.capture.data.repository

import android.content.Context
import dev.rallypulse.capture.capture.CaptureRecord
import dev.rallypulse.capture.capture.PayloadKind
import dev.rallypulse.capture.data.db.CapturedNotificationEntity
import dev.rallypulse.capture.data.db.MessageEntity
import dev.rallypulse.capture.data.db.RallyPulseDatabase
import dev.rallypulse.capture.data.db.SourceGroupEntity
import dev.rallypulse.capture.domain.dedupe.MessageDedupe
import dev.rallypulse.capture.domain.ingest.IngestLogic
import dev.rallypulse.capture.domain.normalize.GroupTitleNormalizer
import dev.rallypulse.capture.data.db.MemberEntity
import dev.rallypulse.capture.util.CaptureLog
import kotlinx.coroutines.flow.Flow

/**
 * Phase 1 ingest repository: notification → CapturedNotification (once, by
 * dedupeKey) → group match → logical messages (union of payload sources) →
 * Messages (once, by content-stable dedupeKey).
 *
 * Nothing here interprets meaning — extraction/classification is Phase 2.
 * Every stored message records WHICH timestamp it has (real msgTs vs post-time
 * fallback), so later phases never confuse the two (PRD 7.3).
 */
class CaptureRepository(context: Context) {

    private val appContext = context.applicationContext
    private val db = RallyPulseDatabase.get(context)

    fun observeGroups(): Flow<List<SourceGroupEntity>> = db.sourceGroups().observeAll()

    suspend fun configureGroup(displayName: String, role: String, packageName: String): Long {
        val now = System.currentTimeMillis()
        val matchKey = GroupTitleNormalizer.matchKey(displayName) ?: displayName.lowercase()
        val id = db.sourceGroups().insert(
            SourceGroupEntity(
                displayName = displayName,
                matchKey = matchKey,
                role = role,
                packageName = packageName,
                createdAtMs = now,
                updatedAtMs = now,
            ),
        )
        // Retro-association (PRD 5.3): captures observed BEFORE the group was
        // configured must be attributed to it — the notification's observed
        // title and the messages it produced.
        val notificationsAssigned = db.notifications().assignByObservedTitle(matchKey, id)
        val messagesAssigned = db.messages().backfillGroupFromSourceNotification()
        dev.rallypulse.capture.util.CaptureLog.d(
            "group #$id configured: $notificationsAssigned notification(s), " +
                "$messagesAssigned message(s) retro-assigned",
        )
        return id
    }

    suspend fun ingest(record: CaptureRecord): IngestOutcome {
        if (record.kind != PayloadKind.POSTED || !record.contentStored) {
            return IngestOutcome.Ignored(record.kind.name)
        }

        val pkg = record.packageName ?: return IngestOutcome.Ignored("NO_PACKAGE")
        val groups = db.sourceGroups().all()
        val group = IngestLogic.matchGroup(record, groups)

        // PRD §11 (privacy): content is stored ONLY for notifications that
        // belong to a configured club group. Everything else (personal chats,
        // other apps) keeps discovery metadata at most — observed title, no
        // text, no sender. Field finding 2026-12-07: a day-long run captured
        // the owner's personal chats into the corpus; storage must not do that.
        val contentAllowed = group != null

        val notificationRow = CapturedNotificationEntity(
            dedupeKey = record.dedupeKey ?: MessageDedupe.sha1(record.toString()),
            packageName = pkg,
            notificationKey = record.notificationKey,
            groupKey = record.groupKey,
            postedAtMs = record.postTimeEpochMs,
            receivedAtMs = record.receivedAtEpochMs,
            groupId = group?.id,
            senderDisplayName = if (contentAllowed) record.messages?.firstOrNull()?.senderName else null,
            rawText = if (contentAllowed)
                record.messages?.mapNotNull { it.text }?.joinToString(" ⏎ ")
                    ?: record.textLines?.joinToString(" ⏎ ")
                    ?: record.text
            else null,
            observedTitleRaw = observedTitle(record),
            observedTitleKey = observedTitle(record)?.let { GroupTitleNormalizer.matchKey(it) },
            payloadKind = if (record.isGroupSummary) "SUMMARY" else "MESSAGING_STYLE",
            isTruncatedOrSummary = record.isGroupSummary ||
                record.contentCompleteness.name == "SUSPECTED_TRUNCATED",
            captureQuality = record.contentCompleteness.name,
            processingStatus = if (contentAllowed) "INGESTED" else "UNMATCHED",
        )
        val notificationId = db.notifications().insert(notificationRow)
        if (notificationId == -1L) return IngestOutcome.DuplicateNotification

        val logical = IngestLogic.extractAll(record)
        var inserted = 0
        var duplicates = 0
        var skippedUnmatched = 0
        val now = System.currentTimeMillis()
        for (m in logical) {
            // Per-message group routing: cross-chat summaries carry lines from
            // several chats; each line keeps only if ITS group is configured.
            val msgGroupId = group?.id
                ?: m.groupTitleRaw?.let { title ->
                    GroupTitleNormalizer.matchKey(title)?.let { key -> groups.firstOrNull { g -> g.enabled && g.matchKey == key }?.id }
                }
            if (msgGroupId == null) {
                skippedUnmatched++
                continue // no configured club group → content never stored
            }
            val key = MessageDedupe.dedupeKey(m)
            val row = MessageEntity(
                dedupeKey = key,
                groupId = msgGroupId,
                senderDisplayName = m.senderName,
                senderMemberId = m.senderName?.let { resolveMemberId(it) },
                messageTimestampMs = m.messageTimestampMs ?: m.postTimeMs,
                timestampIsFallback = m.summaryOnly || m.messageTimestampMs == null,
                text = m.text,
                sourceNotificationId = notificationId,
                contentCompleteness = if (m.summaryOnly) "SUMMARY_ONLY" else "FULL",
                createdAtMs = now,
            )
            // Content identity (group, sender, text) is the merge axis: the
            // same message arrives once with a real msgTs (MessagingStyle) and
            // once in a summary bucket. When the richer copy arrives, the
            // existing row is upgraded to the real timestamp, never duplicated.
            val existing = db.messages().findByContent(row.groupId, row.senderDisplayName, row.text)
            if (existing != null) {
                if (m.messageTimestampMs != null && existing.timestampIsFallback) {
                    db.messages().upgradeToRealTimestamp(existing.id, m.messageTimestampMs)
                }
                duplicates++
            } else if (db.messages().insert(row) != -1L) {
                inserted++
            } else {
                duplicates++
            }
        }
        if (skippedUnmatched > 0) {
            CaptureLog.d("ingest: $skippedUnmatched message(s) from non-configured chats discarded")
        }

        return IngestOutcome.Ingested(
            notificationId = notificationId,
            insertedMessages = inserted,
            duplicateMessages = duplicates,
            matchedGroupId = group?.id,
        )
    }

    private suspend fun resolveMemberId(senderName: String): Long? {
        val name = senderName.trim()
        if (name.isEmpty()) return null
        db.members().findByCanonicalName(name)?.let { return it.id }
        // Auto-created with identityConfidence 0: sender identity is NOT trusted
        // from a display name (PRD 7.1 — never merge on similar names).
        return db.members().insert(
            MemberEntity(
                canonicalName = name,
                identityConfidence = 0.0,
            ),
        )
    }

    /**
     * Conversation title as observed, used for onboarding group discovery
     * (PRD 5.3). MessagingStyle payloads carry android.conversationTitle;
     * summaries carry the notification title. "WhatsApp" (cross-chat summary)
     * is not a group name and is excluded.
     */
    private fun observedTitle(record: CaptureRecord): String? {
        // Never treat OUR OWN notifications (keepalive banner, synthetic test
        // posts) as group titles — field finding 2026-12-07: the keepalive
        // notification was discovered as a "group".
        if (record.packageName == appContext.packageName) return null
        val raw = record.conversationTitle ?: record.title ?: return null
        val normalized = GroupTitleNormalizer.normalize(raw) ?: return null
        if (normalized.equals("whatsapp", ignoreCase = true)) return null
        return normalized
    }

    // ---- UI-facing flows (feed, onboarding discovery, health) ----

    /**
     * Retro-association sweep (PRD 5.3): for every enabled group, attribute the
     * already-captured notifications whose observed title matches, then backfill
     * the messages those notifications produced. Runs at app start and after a
     * group is configured — captures never stay orphaned because they arrived
     * before the group existed.
     */
    /**
     * Club group presets (user-supplied 2026-12-07): seeded once, then fully
     * editable in settings. Seeding happens WITHOUT any test traffic — these
     * are the real club groups, real messages arrive on their own.
     * Matching is via GroupTitleNormalizer.matchKey, so case/accents in the
     * notification title do not have to match the typed name exactly.
     */
    suspend fun seedPresets(): List<Long> {
        val now = System.currentTimeMillis()
        val seeded = mutableListOf<Long>()
        for ((name, role) in PRESET_GROUPS) {
            val matchKey = GroupTitleNormalizer.matchKey(name) ?: name.lowercase()
            if (db.sourceGroups().findByMatchKey(matchKey) != null) continue
            seeded += db.sourceGroups().insert(
                SourceGroupEntity(
                    displayName = name,
                    matchKey = matchKey,
                    role = role,
                    packageName = "com.whatsapp",
                    createdAtMs = now,
                    updatedAtMs = now,
                ),
            )
        }
        if (seeded.isNotEmpty()) CaptureLog.d("presets seeded: ${seeded.size} group(s)")
        return seeded
    }

    suspend fun sweepRetroAssignments(): Int {
        // Self-discovery cleanup: the app's OWN notifications (keepalive
        // banner, synthetic test posts) are not club groups — field finding
        // 2026-12-07: "RallyPulse — capture active" was discovered as one.
        // Group rows store the MONITORED package (com.whatsapp), so match on
        // the app's own notification titles instead.
        val selfKeys = setOf(
            GroupTitleNormalizer.matchKey(appContext.getString(dev.rallypulse.capture.R.string.keepalive_title)),
            GroupTitleNormalizer.matchKey(appContext.getString(dev.rallypulse.capture.R.string.app_name)),
        ).filterNotNull()
        var removed = 0
        for (key in selfKeys) removed += db.sourceGroups().deleteByMatchKey(key)
        if (removed > 0) CaptureLog.d("sweep: $removed self-notification group(s) deleted")
        var assigned = 0
        val groups = db.sourceGroups().all().filter { it.enabled }
        CaptureLog.d("sweep: ${groups.size} enabled group(s) loaded")
        for (group in groups) {
            val n = db.notifications().assignByObservedTitle(group.matchKey, group.id)
            CaptureLog.d("sweep: group #${group.id} (${group.matchKey}) ← $n notification(s)")
            assigned += n
        }
        val m = db.messages().backfillGroupFromSourceNotification()
        CaptureLog.d("sweep: $m message(s) backfilled")
        assigned += m
        // Repair pass: collapse rows the time-keyed dedupe left behind (same
        // content via MessagingStyle + summary). Keeps the real-timestamp copy.
        val dupes = db.messages().deleteContentDuplicates()
        if (dupes > 0) CaptureLog.d("sweep: $dupes content-duplicate row(s) removed")
        // Privacy pass (PRD §11): no content without a configured club group —
        // deletes messages from unconfigured chats, strips text/sender from
        // unmatched notifications (observed titles kept for group discovery).
        val stripped = db.notifications().stripUnmatchedContent()
        val purged = db.messages().deleteUnmatched()
        if (stripped > 0 || purged > 0) {
            CaptureLog.d("sweep: $stripped notification(s) content-stripped, $purged non-club message(s) purged")
        }
        return assigned
    }

    fun observeRecentMessages(limit: Int = 60) = db.messages().observeRecent(limit)

    fun observeObservedTitles(limit: Int = 20) = db.notifications().observeObservedTitles(limit)

    fun observeGroupsFlow(): Flow<List<SourceGroupEntity>> = db.sourceGroups().observeAll()

    fun observeMessageCount(): Flow<Int> = db.messages().observeCount()

    fun observeNotificationCount(): Flow<Int> = db.notifications().observeNotificationCount()

    fun observeLastNotificationMs(): Flow<Long?> = db.notifications().observeLastReceivedMs()

    suspend fun setGroupEnabled(id: Long, enabled: Boolean) =
        db.sourceGroups().setEnabled(id, enabled, System.currentTimeMillis())

    suspend fun setGroupRole(id: Long, role: String) =
        db.sourceGroups().setRole(id, role, System.currentTimeMillis())

    suspend fun renameGroup(id: Long, displayName: String) = db.sourceGroups().rename(
        id = id,
        displayName = displayName,
        // Renaming changes the match key too — a stale key silently stops
        // matching real notifications.
        matchKey = GroupTitleNormalizer.matchKey(displayName) ?: displayName.lowercase(),
        updatedAtMs = System.currentTimeMillis(),
    )

    sealed interface IngestOutcome {
        data class Ingested(
            val notificationId: Long,
            val insertedMessages: Int,
            val duplicateMessages: Int,
            val matchedGroupId: Long?,
        ) : IngestOutcome

        data object DuplicateNotification : IngestOutcome
        data class Ignored(val reason: String) : IngestOutcome
    }

    companion object {
        /** Club group presets (redefinable in settings — not hard-coded behavior). */
        val PRESET_GROUPS = listOf(
            "AVTT pour RDV joueurs" to "ATTENDANCE",
            "AVTT Annonces importantes" to "ANNOUNCEMENTS",
        )
    }
}
