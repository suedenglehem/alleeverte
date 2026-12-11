package dev.rallypulse.capture.domain

import dev.rallypulse.capture.domain.extraction.EventGroup
import dev.rallypulse.capture.domain.extraction.EventGroups
import dev.rallypulse.capture.domain.extraction.ExtractionInput
import dev.rallypulse.capture.domain.extraction.ExtractionParseException
import dev.rallypulse.capture.domain.extraction.ExtractionParser
import dev.rallypulse.capture.domain.extraction.ExtractionPrompt
import dev.rallypulse.capture.domain.extraction.IntentType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Golden tests for the extraction contract (PRD §13.2 phrases drive the shapes).
 * These validate PARSER behavior on model-like outputs — they are not an LLM
 * eval (that's the device-side harness in docs/LLM_PHASE2_PLAN.md) — but they
 * pin the schema every backend must satisfy.
 */
class ExtractionParserTest {

    private fun parseOne(raw: String) = ExtractionParser.parse(raw).single()

    @Test fun `clean array parses to validated events`() {
        val raw = """
            [
              {"message_id":1,"intent":"ATTENDANCE_COMMITMENT","person":"Pierre",
               "date_start":"2026-12-08","time_start":"19:00","time_end":null,
               "confidence":0.9,"requires_review":false,"reason":"Engagement explicite"},
              {"message_id":2,"intent":"ASKING_WHO_IS_COMING","person":null,
               "date_start":null,"time_start":null,"time_end":null,
               "confidence":0.95,"requires_review":false,"reason":"Question"}
            ]
        """.trimIndent()
        val out = ExtractionParser.parse(raw)
        assertEquals(2, out.size)
        assertEquals(1L, out[0].messageId)
        assertEquals(IntentType.ATTENDANCE_COMMITMENT, out[0].intent)
        assertEquals("Pierre", out[0].person)
        assertEquals("2026-12-08", out[0].dateStart)
        assertEquals("19:00", out[0].timeStart)
        assertNull(out[0].timeEnd)
        assertEquals(IntentType.ASKING_WHO_IS_COMING, out[1].intent)
        assertTrue(!out[0].requiresReview)
    }

    @Test fun `markdown fences are stripped`() {
        val raw = "```json\n[{\"message_id\":1,\"intent\":\"CLUB_CLOSURE\",\"confidence\":0.9}]\n```"
        val e = parseOne(raw)
        assertEquals(IntentType.CLUB_CLOSURE, e.intent)
    }

    @Test fun `bare object tolerated`() {
        val e = parseOne("""{"message_id":7,"intent":"ATTENDANCE_CANCELLATION","confidence":0.8}""")
        assertEquals(7L, e.messageId)
        assertEquals(IntentType.ATTENDANCE_CANCELLATION, e.intent)
    }

    @Test fun `foreign message_id falls back to positional, never a ghost row`() {
        // The on-device 1.7B echoes "message_id":1 whatever the batch ids are
        // (Enzo's closure, 2026-12-09). Before the fix such an event landed on
        // message 1 (or vanished) while the real message stayed pending forever.
        val raw = """[{"message_id":1,"intent":"PARTIAL_CLOSURE","person":"Enzo",
            "date_start":"2026-12-10","time_start":"20:00","time_end":null,
            "confidence":0.9,"requires_review":false,"reason":"Salle occupée"}]"""
        val e = ExtractionParser.parse(raw, expectedIds = listOf(42L)).single()
        assertEquals(42L, e.messageId)
        assertEquals(IntentType.PARTIAL_CLOSURE, e.intent)
        assertTrue("foreign id must ask for review", e.requiresReview)
    }

    @Test fun `in-batch message_id wins and needs no review`() {
        val raw = """[{"message_id":42,"intent":"CLUB_CLOSURE","confidence":0.95,
            "requires_review":false,"reason":"Fermeture"}]"""
        val e = ExtractionParser.parse(raw, expectedIds = listOf(42L)).single()
        assertEquals(42L, e.messageId)
        assertTrue(!e.requiresReview)
    }

    @Test fun `unknown intent downgraded to AMBIGUOUS with review flag`() {
        val e = parseOne("""{"message_id":1,"intent":"PROBABLY_COMING","confidence":0.99}""")
        assertEquals(IntentType.AMBIGUOUS, e.intent)
        assertEquals("PROBABLY_COMING", e.intentRaw)
        assertTrue("unknown intent must need review", e.requiresReview)
        assertEquals("unknown intent must have zeroed confidence", 0.0, e.confidence, 0.0)
    }

    @Test fun `low confidence forces review`() {
        val e = parseOne("""{"message_id":1,"intent":"ATTENDANCE_TENTATIVE","confidence":0.55}""")
        assertTrue(e.requiresReview)
    }

    @Test fun `missing confidence treated as zero and needs review`() {
        val e = parseOne("""{"message_id":1,"intent":"GENERAL_ANNOUNCEMENT"}""")
        assertEquals(0.0, e.confidence, 0.0)
        assertTrue(e.requiresReview)
    }

    @Test fun `invalid dates and times dropped to null`() {
        val e = parseOne(
            """{"message_id":1,"intent":"ATTENDANCE_COMMITMENT","person":"P",
               "date_start":"demain","time_start":"19h","time_end":"25:99","confidence":0.8}"""
                .replace("\n", ""),
        )
        assertNull(e.dateStart)
        assertNull(e.timeStart)
        assertNull(e.timeEnd)
    }

    @Test fun `24h boundary mapped to end-of-night marker`() {
        val e = parseOne(
            """{"message_id":1,"intent":"PARTIAL_CLOSURE","date_start":"2026-12-12","time_start":"22:00","time_end":"24:00","confidence":0.9}""",
        )
        assertEquals("23:59", e.timeEnd)
    }

    @Test fun `confidence clamped into range`() {
        val e = parseOne("""{"message_id":1,"intent":"ATTENDANCE_COMMITMENT","confidence":7.0}""")
        assertEquals(1.0, e.confidence, 0.0)
    }

    @Test fun `person longer than 80 chars dropped`() {
        val e = parseOne(
            """{"message_id":1,"intent":"ATTENDANCE_COMMITMENT","person":"${"x".repeat(90)}","confidence":0.9}""",
        )
        assertNull(e.person)
    }

    @Test fun `want_to_play parses and is not an attendance group`() {
        val e = parseOne(
            """{"message_id":1,"intent":"WANT_TO_PLAY","person":"Luc","date_start":"2026-12-12","time_start":"20:00","confidence":0.85}""",
        )
        assertEquals(IntentType.WANT_TO_PLAY, e.intent)
        // Two-group rule (user 2026-12-08): partner-seeking is its own roster.
        assertEquals(EventGroup.PLAYING, EventGroups.of(e.intent))
        assertEquals(EventGroup.ENGAGED, EventGroups.of(IntentType.ATTENDANCE_COMMITMENT))
    }

    @Test(expected = ExtractionParseException::class)
    fun `prose answer throws parse exception`() {
        ExtractionParser.parse("Bonjour ! Je ne peux pas aider avec ça.")
    }

    @Test fun `json embedded after leading prose is located`() {
        val e = parseOne(
            "Voici le résultat de l'extraction :\n[{\"message_id\":1,\"intent\":\"CLUB_CLOSURE\",\"confidence\":0.9}]",
        )
        assertEquals(IntentType.CLUB_CLOSURE, e.intent)
    }

    // Non-admin closure gate (user 2026-12-11): Pierre's question
    // « C est ouvert et dispo la salle entre midi et 14h » landed as a 0.7
    // CLUB_CLOSURE on Friday. Official closures come from the announcements
    // group; the parser enforces ≥ 0.95 for a closure from the players group.
    @Test fun `closure from players group below 095 demoted to AMBIGUOUS with review`() {
        val e = ExtractionParser.parse(
            """{"message_id":1,"intent":"CLUB_CLOSURE","date_start":"2026-12-11","time_start":"12:00","time_end":"14:00","confidence":0.7,"requires_review":false}""",
            expectedIds = listOf(1L),
            roles = mapOf(1L to "ATTENDANCE"),
        ).single()
        assertEquals(IntentType.AMBIGUOUS, e.intent)
        assertTrue("non-admin closure must need review", e.requiresReview)
    }

    @Test fun `closure from players group at 095 counts`() {
        val e = ExtractionParser.parse(
            """{"message_id":1,"intent":"PARTIAL_CLOSURE","person":"Enzo","date_start":"2026-12-12","time_start":"14:00","time_end":"18:00","confidence":0.95,"requires_review":false}""",
            expectedIds = listOf(1L),
            roles = mapOf(1L to "ATTENDANCE"),
        ).single()
        assertEquals(IntentType.PARTIAL_CLOSURE, e.intent)
        assertTrue(!e.requiresReview)
    }

    @Test fun `closure from announcements group keeps the normal 07 bar`() {
        val e = ExtractionParser.parse(
            """{"message_id":1,"intent":"CLUB_CLOSURE","date_start":"2026-12-12","time_start":null,"time_end":null,"confidence":0.8,"requires_review":false}""",
            expectedIds = listOf(1L),
            roles = mapOf(1L to "ANNOUNCEMENTS"),
        ).single()
        assertEquals(IntentType.CLUB_CLOSURE, e.intent)
        assertTrue(!e.requiresReview)
    }

    @Test fun `no roles map means no gate (backward compatible)`() {
        val e = parseOne(
            """{"message_id":1,"intent":"CLUB_CLOSURE","date_start":"2026-12-11","confidence":0.7,"requires_review":false}""",
        )
        assertEquals(IntentType.CLUB_CLOSURE, e.intent)
    }

    @Test fun `truncated array salvaged to last complete element with review`() {
        val raw = """
            [{"message_id":1,"intent":"ATTENDANCE_COMMITMENT","person":"Pierre","confidence":0.9},
             {"message_id":2,"intent":"CLUB_CLOSURE","confidence":0.95},{"message_id":3,"intent":"AMBIG
        """.trimIndent()
        val out = ExtractionParser.parse(raw)
        assertEquals(2, out.size)
        assertEquals(1L, out[0].messageId)
        assertTrue("salvaged events must need review", out[0].requiresReview)
        assertTrue(out[1].requiresReview)
    }

    @Test(expected = ExtractionParseException::class)
    fun `truncation inside first element still fails`() {
        ExtractionParser.parse("""[{"message_id":1,"int""")
    }

    @Test(expected = ExtractionParseException::class)
    fun `broken json throws parse exception`() {
        ExtractionParser.parse("[{\"message_id\":1,,}")
    }

    @Test fun `reason truncated to 200 chars`() {
        val e = parseOne("""{"message_id":1,"intent":"AMBIGUOUS","confidence":0.2,"requires_review":true,"reason":"${"r".repeat(300)}"}""")
        assertEquals(200, e.reason?.length)
    }
}

/** Prompt-building: the contract both backends must send identically. */
class ExtractionPromptTest {

    @Test fun `system prompt covers full intent taxonomy`() {
        val taxonomy = IntentType.entries.map { it.name }
        val missing = taxonomy.filterNot { ExtractionPrompt.EXTRACTION_SYSTEM.contains(it) }
        assertTrue("system prompt misses intents: $missing", missing.isEmpty())
    }

    @Test fun `system prompt encodes the hard rules`() {
        val s = ExtractionPrompt.EXTRACTION_SYSTEM
        assertTrue(s.contains("jamais", ignoreCase = true))       // questions never commitments
        assertTrue(s.contains("TENTATIVE") || s.contains("tentative"))
        assertTrue(s.contains("requires_review"))
        assertTrue(s.contains("Fuseau") || s.contains("fuseau"))
    }

    @Test fun `batch prompt contains each message id and escaped text`() {
        val inputs = listOf(
            ExtractionInput(1, "Pi\"erre", "ATTENDANCE", "2026-12-08T18:20:00+01:00", "Je viens ce soir\nvers 19h."),
            ExtractionInput(2, "Marie", "ANNOUNCEMENTS", "2026-12-08T18:22:00+01:00", "Qui vient ?"),
        )
        val p = ExtractionPrompt.batchUserPrompt("Europe/Paris", inputs)
        assertTrue(p.contains("id:1"))
        assertTrue(p.contains("id:2"))
        assertTrue(p.contains("\\\""))   // quote escaped
        assertTrue(p.contains("\\n"))    // newline escaped
        assertTrue(p.contains("Europe/Paris"))
        assertTrue(p.contains("annonces"))
        assertTrue(p.contains("joueurs"))
    }

    @Test fun `null sender renders as empty string not null literal`() {
        val p = ExtractionInput(3, null, "ATTENDANCE", "2026-12-08T18:22:00+01:00", "ok").asPromptJson()
        assertTrue(!p.contains("null"))
        assertTrue(p.contains("id:3"))
    }
}
