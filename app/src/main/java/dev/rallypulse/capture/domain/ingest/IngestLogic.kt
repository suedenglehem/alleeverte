package dev.rallypulse.capture.domain.ingest

import dev.rallypulse.capture.capture.CaptureRecord
import dev.rallypulse.capture.data.db.SourceGroupEntity
import dev.rallypulse.capture.domain.dedupe.MessageDedupe
import dev.rallypulse.capture.domain.normalize.GroupTitleNormalizer

/**
 * Pure ingestion logic (no framework, no Room) — unit-tested against real
 * Phase 0 payload shapes (docs/PHASE0_FIELD_NOTES.md, captures/live.jsonl).
 *
 * Ingestion sources, settled by the feasibility report:
 *  1. MessagingStyle payload → `messages[]` (sender + text + real msgTs)
 *  2. GROUP_SUMMARY payload  → `textLines` ("sender @ group: text" or
 *     "sender: text") — content arrives ONLY here in the merge case
 *  3. Summary `text` fallback "sender: message"
 * All sources are unioned; MessageDedupe merges duplicates by content.
 */
object IngestLogic {

    /** A configured group the payload's title matched, if any. */
    fun matchGroup(record: CaptureRecord, configuredGroups: List<SourceGroupEntity>): SourceGroupEntity? {
        val candidates = listOfNotNull(record.conversationTitle, record.title)
        for (raw in candidates) {
            val key = GroupTitleNormalizer.matchKey(raw) ?: continue
            configuredGroups.firstOrNull { it.enabled && it.matchKey == key }?.let { return it }
        }
        return null
    }

    /** Messages from a MessagingStyle payload (the rich shape). */
    fun fromMessagesPayload(record: CaptureRecord): List<MessageDedupe.LogicalMessage> {
        val pkg = record.packageName ?: return emptyList()
        return (record.messages ?: emptyList()).mapNotNull { m ->
            val text = m.text?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            MessageDedupe.LogicalMessage(
                packageName = pkg,
                groupTitleRaw = record.conversationTitle ?: record.title,
                senderName = m.senderName,
                senderPersonKey = m.senderPersonKey,
                senderPersonUri = m.senderPersonUri,
                text = text,
                messageTimestampMs = m.timestampMs,
                summaryOnly = false,
                postTimeMs = record.postTimeEpochMs ?: record.receivedAtEpochMs,
            )
        }
    }

    /**
     * Messages from summary `textLines` — the merge-case source.
     * Line shapes seen on the target device:
     *   "АК Other @ ping: text"      (cross-chat summary)
     *   "АК Other: text"             (single-group summary)
     *   "ping administratif: text"   (group-prefixed)
     *   "plain text"                 (falls back to the notification's title)
     */
    fun fromSummaryLines(record: CaptureRecord): List<MessageDedupe.LogicalMessage> {
        val pkg = record.packageName ?: return emptyList()
        val postTime = record.postTimeEpochMs ?: record.receivedAtEpochMs
        return (record.textLines ?: emptyList()).mapNotNull { line ->
            parseSummaryLine(line, fallbackGroup = record.conversationTitle ?: record.title)
                ?.let { (sender, groupTitle, text) ->
                    MessageDedupe.LogicalMessage(
                        packageName = pkg,
                        groupTitleRaw = groupTitle,
                        senderName = sender,
                        text = text,
                        messageTimestampMs = null,
                        summaryOnly = true,
                        postTimeMs = postTime,
                    )
                }
        }
    }

    /** Summary single-message `text` fallback: "sender: message". */
    fun fromSummaryText(record: CaptureRecord): List<MessageDedupe.LogicalMessage> {
        val pkg = record.packageName ?: return emptyList()
        if (record.text == null || record.messages != null || record.textLines != null) return emptyList()
        val (sender, text) = splitSenderPrefix(record.text) ?: return emptyList()
        if (text.isBlank()) return emptyList()
        return listOf(
            MessageDedupe.LogicalMessage(
                packageName = pkg,
                groupTitleRaw = record.conversationTitle ?: record.title,
                senderName = sender,
                text = text.trim(),
                messageTimestampMs = null,
                summaryOnly = true,
                postTimeMs = record.postTimeEpochMs ?: record.receivedAtEpochMs,
            ),
        )
    }

    /** All sources unioned. */
    fun extractAll(record: CaptureRecord): List<MessageDedupe.LogicalMessage> =
        fromMessagesPayload(record) + fromSummaryLines(record) + fromSummaryText(record)

    /**
     * Returns (sender, groupTitle?, text). groupTitle null → caller uses the
     * notification's own title as the group.
     */
    private fun parseSummaryLine(line: String, fallbackGroup: String?): Triple<String?, String?, String>? {
        val trimmed = line.trim()
        if (trimmed.isEmpty()) return null

        // "Sender @ Group: text"
        Regex("""^(.+?)\s*@\s*(.+?):\s*(.+)$""").find(trimmed)?.let { m ->
            return Triple(m.groupValues[1].trim(), m.groupValues[2].trim(), m.groupValues[3].trim())
        }

        // "Sender: text" — sender is a person name (no group counter), group = notification title.
        Regex("""^([^:]+):\s*(.+)$""").find(trimmed)?.let { m ->
            val head = m.groupValues[1].trim()
            val body = m.groupValues[2].trim()
            // Distinguish "Person: text" from "Group: text": the notification
            // title already identifies the group for single-group summaries;
            // a head equal to the notification title means it IS the group.
            val titleKey = GroupTitleNormalizer.matchKey(fallbackGroup)
            val headKey = GroupTitleNormalizer.matchKey(head)
            return if (headKey != null && headKey == titleKey) {
                Triple(null, head, body)
            } else {
                Triple(head, null, body)
            }
        }

        // Plain line — belongs to the notification's group, sender unknown.
        return Triple(null, fallbackGroup, trimmed)
    }

    private fun splitSenderPrefix(text: String): Pair<String?, String>? {
        val idx = text.indexOf(':')
        if (idx <= 0 || idx == text.length - 1) return null
        return Pair(text.substring(0, idx).trim(), text.substring(idx + 1).trim())
    }
}
