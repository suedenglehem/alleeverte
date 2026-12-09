package dev.rallypulse.capture.domain

import dev.rallypulse.capture.capture.CaptureRecord
import dev.rallypulse.capture.capture.CapturedMessage
import dev.rallypulse.capture.capture.ContentCompleteness
import dev.rallypulse.capture.capture.PayloadKind
import dev.rallypulse.capture.data.db.SourceGroupEntity
import dev.rallypulse.capture.domain.dedupe.MessageDedupe
import dev.rallypulse.capture.domain.ingest.IngestLogic
import dev.rallypulse.capture.domain.normalize.GroupTitleNormalizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Ingest logic tests driven by real Phase 0 payload shapes
 * (anonymized fixtures, docs/FEASIBILITY_REPORT.md evidence).
 */
class IngestLogicTest {

    private fun rec(
        title: String? = null,
        conv: String? = null,
        text: String? = null,
        messages: List<CapturedMessage>? = null,
        textLines: List<String>? = null,
        postTime: Long? = 1_796_532_504_546,
        summary: Boolean = false,
    ) = CaptureRecord(
        kind = PayloadKind.POSTED,
        receivedAtEpochMs = 1_796_532_504_547,
        packageName = "com.whatsapp",
        title = title,
        text = text,
        textLines = textLines,
        messages = messages,
        isGroupSummary = summary,
        postTimeEpochMs = postTime,
        conversationTitle = conv,
        contentCompleteness = ContentCompleteness.FULL_SUSPECTED,
    )

    @Test
    fun messagingStyleYieldsMessagesWithRealTimestamps() {
        val record = rec(
            title = "ping : M. Dupont",
            conv = "ping",
            text = "je viens ce soir vers 19h",
            messages = listOf(CapturedMessage("M. Dupont", "je viens ce soir vers 19h", 1_796_532_504_000)),
        )
        val out = IngestLogic.fromMessagesPayload(record)
        assertEquals(1, out.size)
        assertEquals("M. Dupont", out[0].senderName)
        assertEquals(1_796_532_504_000, out[0].messageTimestampMs)
        assertTrue(!out[0].summaryOnly)
    }

    @Test
    fun burstWindowRepostsDedupeToOneSetPlusOneNew() {
        // Fixture pair: rec 72 (window ends at "Done") then rec 74 (oldest
        // slid out, "Bye" appended). Union across both re-posts must yield
        // exactly ONE new logical message vs the first rec: "Bye".
        val recA = rec(
            conv = "​ping (7 messages)",
            messages = listOf(
                CapturedMessage("M. Dupont", "Michel vient aussi", 1_796_529_291_000),
                CapturedMessage("M. Dupont", "et Pascal", 1_796_529_297_000),
                CapturedMessage("M. Dupont", "Marie ne vient pas", 1_796_529_306_000),
                CapturedMessage("M. Dupont", "📷 Photo", 1_796_529_313_000),
                CapturedMessage("M. Dupont", "hope it works", 1_796_529_324_000),
                CapturedMessage("M. Dupont", "Done", 1_796_529_328_000),
            ),
        )
        val recB = rec(
            conv = "​ping (8 messages)",
            postTime = 1_796_529_331_276,
            messages = listOf(
                CapturedMessage("M. Dupont", "Michel vient aussi", 1_796_529_291_000),
                CapturedMessage("M. Dupont", "et Pascal", 1_796_529_297_000),
                CapturedMessage("M. Dupont", "Marie ne vient pas", 1_796_529_306_000),
                CapturedMessage("M. Dupont", "📷 Photo", 1_796_529_313_000),
                CapturedMessage("M. Dupont", "hope it works", 1_796_529_324_000),
                CapturedMessage("M. Dupont", "Done", 1_796_529_328_000),
                CapturedMessage("M. Dupont", "Bye", 1_796_529_330_000),
            ),
        )
        val keysA = IngestLogic.fromMessagesPayload(recA).map { MessageDedupe.dedupeKey(it) }.toSet()
        val newInB = IngestLogic.fromMessagesPayload(recB).filter { MessageDedupe.dedupeKey(it) !in keysA }
        assertEquals(1, newInB.size)
        assertEquals("Bye", newInB.single().text)
    }

    @Test
    fun rebootRepostWithOriginalMsgTsDedupes() {
        // Fixture rec 87 (post-reboot re-post) vs rec 86 (original): same
        // sender+text+msgTs, far-apart postTime → same dedupe key.
        val original = rec(
            conv = "ping administratif",
            messages = listOf(CapturedMessage("M. Dupont", "demain ma salle est fermée", 1_796_530_460_000)),
            postTime = 1_796_530_461_592,
        )
        val repost = rec(
            conv = "ping administratif",
            messages = listOf(CapturedMessage("M. Dupont", "demain ma salle est fermée", 1_796_530_460_000)),
            postTime = 1_796_531_048_350,
        )
        val k1 = MessageDedupe.dedupeKey(IngestLogic.fromMessagesPayload(original).first())
        val k2 = MessageDedupe.dedupeKey(IngestLogic.fromMessagesPayload(repost).first())
        assertEquals(k1, k2)
    }

    @Test
    fun crossChatSummaryLinesParseSenderAndGroup() {
        val record = rec(
            title = "WhatsApp",
            text = "2 messages de 2 discussions",
            textLines = listOf(
                "M. Dupont @ ping: je viens ce soir vers 19h",
                "M. Dupont @ ping administratif: demain ma salle est fermée",
            ),
            summary = true,
        )
        val out = IngestLogic.fromSummaryLines(record)
        assertEquals(2, out.size)
        assertEquals("M. Dupont", out[0].senderName)
        assertEquals("ping", out[0].groupTitleRaw)
        assertEquals("je viens ce soir vers 19h", out[0].text)
        assertEquals("ping administratif", out[1].groupTitleRaw)
        assertTrue(out.all { it.summaryOnly })
        assertTrue(out.all { it.messageTimestampMs == null })
    }

    @Test
    fun mergeCaseSummaryParsesSenderColonTextAndSystemLines() {
        val record = rec(
            title = "ping administratif",
            text = "2 nouveaux messages",
            textLines = listOf("M. Dupont vous a ajouté·e", "M. Dupont: hello there !"),
            summary = true,
        )
        val out = IngestLogic.fromSummaryLines(record)
        assertEquals(2, out.size)
        // Plain line → sender null, group = notification title.
        assertNull(out[0].senderName)
        assertEquals("ping administratif", out[0].groupTitleRaw)
        // "Sender: text" line → sender parsed, group falls back to title.
        assertEquals("M. Dupont", out[1].senderName)
        assertEquals("hello there !", out[1].text)
    }

    @Test
    fun singleGroupSummaryTextYieldsOneSummaryOnlyMessage() {
        val record = rec(
            title = "ping administratif",
            text = "M. Dupont: demain ma salle est fermée",
            summary = true,
        )
        val out = IngestLogic.fromSummaryText(record)
        assertEquals(1, out.size)
        assertEquals("M. Dupont", out[0].senderName)
        assertEquals("demain ma salle est fermée", out[0].text)
        assertTrue(out[0].summaryOnly)
    }

    @Test
    fun richPayloadSuppressesSummaryTextFallback() {
        // When messages[] exist, the text fallback must NOT re-add them.
        val record = rec(
            conv = "ping",
            text = "je viens ce soir vers 19h",
            messages = listOf(CapturedMessage("M. Dupont", "je viens ce soir vers 19h", 1_796_532_504_000)),
            summary = true,
        )
        assertTrue(IngestLogic.fromSummaryText(record).isEmpty())
    }

    @Test
    fun matchGroupResolvesNormalizedTitles() {
        val groups = listOf(
            SourceGroupEntity(
                id = 1, displayName = "ping", matchKey = GroupTitleNormalizer.matchKey("ping")!!,
                role = "ATTENDANCE", packageName = "com.whatsapp", createdAtMs = 0, updatedAtMs = 0,
            ),
            SourceGroupEntity(
                id = 2, displayName = "ping administratif",
                matchKey = GroupTitleNormalizer.matchKey("ping administratif")!!,
                role = "ANNOUNCEMENTS", packageName = "com.whatsapp", createdAtMs = 0, updatedAtMs = 0,
            ),
        )
        val burstRecord = rec(conv = "​ping (8 messages)", title = "​ping (8 messages) : M. Dupont")
        assertEquals(1L, IngestLogic.matchGroup(burstRecord, groups)?.id)
        val adminRecord = rec(conv = "ping administratif")
        assertEquals(2L, IngestLogic.matchGroup(adminRecord, groups)?.id)
        val crossChat = rec(title = "WhatsApp", text = "2 messages de 2 discussions", summary = true)
        assertNull(IngestLogic.matchGroup(crossChat, groups))
    }

    @Test
    fun disabledGroupsDoNotMatch() {
        val groups = listOf(
            SourceGroupEntity(
                id = 1, displayName = "ping", matchKey = GroupTitleNormalizer.matchKey("ping")!!,
                role = "ATTENDANCE", packageName = "com.whatsapp", enabled = false,
                createdAtMs = 0, updatedAtMs = 0,
            ),
        )
        assertNull(IngestLogic.matchGroup(rec(conv = "ping"), groups))
    }
}
