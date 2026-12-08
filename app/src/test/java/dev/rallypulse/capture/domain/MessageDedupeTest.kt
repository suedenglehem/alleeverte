package dev.rallypulse.capture.domain

import dev.rallypulse.capture.domain.dedupe.MessageDedupe
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Content-identity merge rules — the field-observed case where the SAME
 * message arrives with a real msgTs (MessagingStyle) and again in a summary
 * (post-time bucket). The time-keyed dedupeKey splits them; storage merges
 * them on content identity. (docs/FEASIBILITY_REPORT.md, P30 2026-12-07.)
 */
class MessageDedupeTest {

    private fun msg(sender: String?, text: String, ts: Long?, summary: Boolean) =
        MessageDedupe.LogicalMessage(
            packageName = "com.whatsapp",
            groupTitleRaw = "ping",
            senderName = sender,
            text = text,
            messageTimestampMs = ts,
            summaryOnly = summary,
            postTimeMs = 1_796_615_120_702,
        )

    @Test
    fun sameContentFromPayloadAndSummarySharesOneIdentity() {
        val fromPayload = msg("M. Dupont", "Hello 3", 1_796_614_271_000, summary = false)
        val fromSummary = msg("M. Dupont", "Hello 3", null, summary = true)
        assertEquals(
            MessageDedupe.contentIdentity(fromPayload, groupId = 1),
            MessageDedupe.contentIdentity(fromSummary, groupId = 1),
        )
    }

    @Test
    fun timeKeyedKeysDifferAcrossPayloadAndSummary() {
        // Documents WHY storage cannot merge on dedupeKey alone.
        val fromPayload = msg("M. Dupont", "Hello 3", 1_796_614_271_000, summary = false)
        val fromSummary = msg("M. Dupont", "Hello 3", null, summary = true)
        assert(MessageDedupe.dedupeKey(fromPayload) != MessageDedupe.dedupeKey(fromSummary))
    }

    @Test
    fun textIsTrimmedForIdentity() {
        assertEquals(
            MessageDedupe.contentIdentity(msg("M. Dupont", "  Hello 3  ", null, true), groupId = 1),
            MessageDedupe.contentIdentity(msg("M. Dupont", "Hello 3", 1_796_614_271_000, false), groupId = 1),
        )
    }

    @Test
    fun differentGroupIsDifferentIdentity() {
        val a = MessageDedupe.contentIdentity(msg("M. Dupont", "Hello 3", null, true), groupId = 1)
        val b = MessageDedupe.contentIdentity(msg("M. Dupont", "Hello 3", null, true), groupId = 2)
        assert(a != b)
    }

    @Test
    fun repostWithSameContentAndTsSharesTimeKey() {
        // The original Phase 0 rule still holds for MessagingStyle re-posts.
        val a = msg("M. Dupont", "Hello 3", 1_796_614_271_000, summary = false)
        val b = msg("M. Dupont", "Hello 3", 1_796_614_271_000, summary = false)
        assertEquals(MessageDedupe.dedupeKey(a), MessageDedupe.dedupeKey(b))
    }

    private fun assert(condition: Boolean) {
        org.junit.Assert.assertTrue("expected true", condition)
    }
}
