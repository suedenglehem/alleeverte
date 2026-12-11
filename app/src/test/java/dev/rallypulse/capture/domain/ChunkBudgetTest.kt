package dev.rallypulse.capture.domain

import dev.rallypulse.capture.domain.extraction.ExtractionInput
import dev.rallypulse.capture.domain.extraction.ExtractionPrompt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Token-overflow guard (user 2026-12-11: the 8-message backlog chunk hit
 * "Input token ids are too long: 4617 >= 4096" on the P30, the whole run
 * died and the backlog stalled 18 h with "12 en attente").
 */
class ChunkBudgetTest {

    private fun msg(id: Long, chars: Int) = ExtractionInput(
        id = id,
        senderName = "Enzo Ping",
        groupRole = "ANNOUNCEMENTS",
        sentAtIso = "2026-12-11T14:00:00+01:00",
        text = "x".repeat(chars),
    )

    @Test fun `short messages stay in ONE batched chunk`() {
        // The user's speed rule (2026-12-10): short messages get ONE question.
        val batch = (1L..8L).map { msg(it, 90) }
        val chunks = ExtractionPrompt.chunksFor(batch, maxSize = 8)
        assertEquals(1, chunks.size)
        assertEquals(8, chunks[0].size)
    }

    @Test fun `several long announcements split within the budget`() {
        // With MAX_TEXT_CHARS capping each post at ~1 350 prompt chars, a
        // batch of them must split so NO chunk exceeds the token budget —
        // the exact 4617-overflow class (long posts in one 8-chunk).
        val batch = (1L..8L).map { msg(it, 1300) }
        val chunks = ExtractionPrompt.chunksFor(batch, maxSize = 8)
        assertTrue("expected split, got ${chunks.size}", chunks.size > 1)
        for (c in chunks) {
            val chars = c.sumOf { it.asPromptJson().length }
            assertTrue("chunk over budget: $chars", chars <= ExtractionPrompt.CHUNK_CHAR_BUDGET)
        }
        // Nothing lost: every id appears exactly once, order kept.
        assertEquals(batch.map { it.id }, chunks.flatten().map { it.id })
    }

    @Test fun `maxSize always respected`() {
        val batch = (1L..20L).map { msg(it, 10) }
        val chunks = ExtractionPrompt.chunksFor(batch, maxSize = 4)
        assertEquals(listOf(4, 4, 4, 4, 4), chunks.map { it.size })
    }

    @Test fun `one message longer than the budget is never dropped`() {
        // Single-message rescue chunks exist — the loop must never skip a
        // message because it alone is huge.
        val batch = listOf(msg(1, 5000))
        val chunks = ExtractionPrompt.chunksFor(batch, maxSize = 8)
        assertEquals(listOf(listOf(1L)), chunks.map { c -> c.map { it.id } })
    }

    @Test fun `text is capped with a marker`() {
        val m = msg(1, ExtractionPrompt.MAX_TEXT_CHARS + 500)
        val json = m.asPromptJson()
        assertTrue(json.contains("suite coupée"))
        assertTrue(json.length < ExtractionPrompt.MAX_TEXT_CHARS + 300)
    }
}
