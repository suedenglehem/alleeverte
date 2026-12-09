package dev.rallypulse.capture.domain.dedupe

import java.security.MessageDigest

/**
 * Phase 1 message-level dedupe — settled by Phase 0 field evidence
 * (docs/FEASIBILITY_REPORT.md §5).
 *
 * WhatsApp re-posts the same notification on every new group message, each
 * re-post carrying the accumulated message list. The stable identity of a
 * message is (package, sender, text, msgTs) — postTime is NOT part of the
 * key because it changes on every re-post. Summary-delivered messages have
 * no msgTs: they use (package, sender, text, postTimeBucket) as a weaker key
 * and are flagged so Phase 2 can lower their date confidence.
 */
object MessageDedupe {

    data class LogicalMessage(
        val packageName: String,
        val groupTitleRaw: String?,
        val senderName: String?,
        /** Stable Android Person.key when the app provided one (identity > display name). */
        val senderPersonKey: String? = null,
        val senderPersonUri: String? = null,
        val text: String,
        /** Real WhatsApp send time when known (messages[].timestampMs). */
        val messageTimestampMs: Long?,
        /** True when the message came only from a summary payload (no msgTs). */
        val summaryOnly: Boolean,
        /** Notification post time — date fallback source, recorded, not assumed. */
        val postTimeMs: Long?,
    )

    fun dedupeKey(m: LogicalMessage): String {
        val timePart = m.messageTimestampMs?.toString()
            // Summary-only messages: bucket post time so a re-post of the same
            // summary within the bucket does not duplicate, while genuinely new
            // messages keep distinct keys.
            ?: m.postTimeMs?.let { "post${it / SUMMARY_TIME_BUCKET_MS}" }
            ?: "notime"
        val sender = m.senderName?.trim()?.lowercase().orEmpty()
        val text = m.text.trim()
        return sha1("${m.packageName}|$sender|$text|$timePart")
    }

    /**
     * Content identity: (group, sender, text) — NO timestamp.
     *
     * Field finding (P30, 2026-12-07): the same message reaches us twice —
     * once in the MessagingStyle payload (real msgTs) and once in a summary
     * (post-time bucket) — so a time-keyed key produces two rows for one
     * message. Storage merges on CONTENT identity and upgrades the surviving
     * row to the real send time when the richer copy arrives; the time-keyed
     * dedupeKey above stays as the notification-repost guard.
     */
    data class ContentIdentity(val groupId: Long?, val senderName: String?, val text: String)

    fun contentIdentity(m: LogicalMessage, groupId: Long?): ContentIdentity =
        ContentIdentity(groupId, m.senderName?.trim(), m.text.trim())

    fun sha1(input: String): String =
        MessageDigest.getInstance("SHA-1").digest(input.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    /** Bucket width for summary-only fallback keys. */
    const val SUMMARY_TIME_BUCKET_MS = 10 * 60 * 1000L
}
