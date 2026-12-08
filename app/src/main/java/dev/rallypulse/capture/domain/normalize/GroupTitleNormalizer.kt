package dev.rallypulse.capture.domain.normalize

/**
 * Group-title normalization — settled by Phase 0 field evidence
 * (docs/FEASIBILITY_REPORT.md §1): WhatsApp delivers `conversationTitle`
 * with a ` (N messages)` counter on bursts, leading zero-width characters
 * and non-breaking-space separators. Group matching compares normalized
 * values; the original display value is preserved for the UI.
 *
 * The characters stripped are invisible, so they are constructed from
 * integer code points: no invisible literals in source, and the code point
 * is the documented evidence of what is being removed.
 */
object GroupTitleNormalizer {

    private val counterSuffix = Regex("""\s*\(\d+\s+messages?\)\s*$""")

    private val invisibleChars = intArrayOf(
        0x200B, // zero-width space
        0x200D, // zero-width joiner
        0x200E, // left-to-right mark
        0x200F, // right-to-left mark
        0xFEFF, // byte-order mark
        0x202A, // left-to-right embedding
        0x202B, // right-to-left embedding
        0x202D, // left-to-right override
        0x202E, // right-to-left override
    ).map { it.toChar() }.toSet()

    private val nonBreakingSpace = 0x00A0.toChar()

    fun normalize(raw: String?): String? {
        if (raw == null) return null
        val stripped = raw.filterNot { it in invisibleChars }
            .replace(nonBreakingSpace, ' ')
            .replace(counterSuffix, "")
            .trim()
        return stripped.ifEmpty { null }
    }

    /** Case/accent-insensitive comparison key for group matching. */
    fun matchKey(raw: String?): String? =
        normalize(raw)
            ?.lowercase()
            ?.let { java.text.Normalizer.normalize(it, java.text.Normalizer.Form.NFD) }
            ?.replace(Regex("\\p{M}+"), "")

    /**
     * Sender-name sanitizer (2026-12-08 incident): WhatsApp display names can
     * consist of, or hide behind, zero-width/invisible marks. Such a name
     * renders as an empty button in the UI and breaks matching. Returns null
     * when nothing visible remains — caller must NOT store it as an identity.
     */
    fun sanitizeSenderName(raw: String?): String? {
        if (raw == null) return null
        val cleaned = raw
            .replace(nonBreakingSpace, ' ')
            .filterNot { it in invisibleChars }
            .replace(Regex("\\s+"), " ")
            .trim()
        return cleaned.ifEmpty { null }
    }
}
