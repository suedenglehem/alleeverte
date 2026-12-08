package dev.rallypulse.capture.domain

import dev.rallypulse.capture.domain.normalize.GroupTitleNormalizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Normalization rules from Phase 0 field evidence (FEASIBILITY_REPORT §1). */
class GroupTitleNormalizerTest {

    private fun cp(vararg codes: Int) = codes.map { it.toChar() }.joinToString("")

    @Test
    fun stripsMessageCounterSuffix() {
        assertEquals("ping", GroupTitleNormalizer.normalize("ping (7 messages)"))
        assertEquals("ping", GroupTitleNormalizer.normalize("ping (1 message)"))
    }

    @Test
    fun stripsZeroWidthAndDirectionMarks() {
        val zeroWidthSpace = cp(0x200B)
        val lrm = cp(0x200E)
        assertEquals("ping", GroupTitleNormalizer.normalize("$zeroWidthSpace ping"))
        assertEquals("ping administratif", GroupTitleNormalizer.normalize("$lrm$zeroWidthSpace ping administratif"))
        assertEquals("ping", GroupTitleNormalizer.normalize(cp(0xFEFF) + "ping"))
    }

    @Test
    fun convertsNonBreakingSpaceToSpace() {
        val nbsp = cp(0x00A0)
        assertEquals("ping : M. Dupont", GroupTitleNormalizer.normalize("ping$nbsp: M. Dupont"))
    }

    @Test
    fun matchKeyIsCaseAndAccentInsensitive() {
        assertEquals(
            GroupTitleNormalizer.matchKey("Ping Administratif"),
            GroupTitleNormalizer.matchKey("ping administratif"),
        )
        assertEquals(
            GroupTitleNormalizer.matchKey("Club Ping été"),
            GroupTitleNormalizer.matchKey("club ping ete"),
        )
    }

    @Test
    fun matchKeyStripsCounterAndZeroWidthForMatching() {
        val decorated = cp(0x200B) + "ping (8 messages)"
        assertEquals(GroupTitleNormalizer.matchKey("ping"), GroupTitleNormalizer.matchKey(decorated))
    }

    @Test
    fun emptyAfterNormalizationMapsToNull() {
        assertNull(GroupTitleNormalizer.normalize(cp(0x200B, 0x200B)))
        assertNull(GroupTitleNormalizer.normalize(""))
        assertNull(GroupTitleNormalizer.normalize(null))
    }

    @Test
    fun sanitizeSenderNameStripsInvisibleAndNullsOutEmpty() {
        // 2026-12-08 incident: hidden zero-width chars rendered a member as an
        // empty button and made sender matching impossible.
        assertEquals("Pa Whatsup", GroupTitleNormalizer.sanitizeSenderName("Pa ${cp(0x200B)}Whatsup"))
        assertNull(GroupTitleNormalizer.sanitizeSenderName(cp(0x200B, 0x200E)))
        // Cyrillic "Лeнка" (mixed scripts) must pass through untouched.
        assertEquals("Лeнка", GroupTitleNormalizer.sanitizeSenderName("Лeнка"))
    }
}
