package dev.rallypulse.capture.capture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Deterministic capture logic tests (PRD 17.6: unit-test the core logic
 * before complex UI). Runs on the JVM — no Robolectric needed.
 */
class PureCaptureTest {

    @Test
    fun dedupeKeyIsStableForSameContent() {
        val a = PureCapture.dedupeKey("com.whatsapp", "com.whatsapp|101|null", "Je viens à 19h", 1_700_000_000_000)
        val b = PureCapture.dedupeKey("com.whatsapp", "com.whatsapp|101|null", "Je viens à 19h", 1_700_000_000_000)
        assertEquals(a, b)
    }

    @Test
    fun dedupeKeyDiffersOnContentChange() {
        val a = PureCapture.dedupeKey("com.whatsapp", "key1", "Je viens à 19h", 1_700_000_000_000)
        val b = PureCapture.dedupeKey("com.whatsapp", "key1", "Finalement à 20h", 1_700_000_000_000)
        assertNotEquals(a, b)
    }

    @Test
    fun dedupeKeyDiffersOnTimeChange() {
        val a = PureCapture.dedupeKey("com.whatsapp", "key1", "Je viens", 1_700_000_000_000)
        val b = PureCapture.dedupeKey("com.whatsapp", "key1", "Je viens", 1_700_000_000_001)
        assertNotEquals(a, b)
    }

    @Test
    fun completenessDetectsTruncationMarkers() {
        assertEquals(
            ContentCompleteness.SUSPECTED_TRUNCATED,
            PureCapture.classifyCompleteness(
                title = "Club Ping",
                text = "Pierre: je viens ce s…",
                bigText = null,
                textLines = null,
                messages = null,
            ),
        )
        assertEquals(
            ContentCompleteness.SUSPECTED_TRUNCATED,
            PureCapture.classifyCompleteness(null, null, "bonsoir les gars...", null, null),
        )
    }

    @Test
    fun completenessMarksEmptyPayloads() {
        assertEquals(
            ContentCompleteness.EMPTY,
            PureCapture.classifyCompleteness(null, "  ", null, emptyList(), emptyList()),
        )
    }

    @Test
    fun completenessNeverClaimsProofOfFullDelivery() {
        val label = PureCapture.classifyCompleteness(
            title = "Club Ping",
            text = "Pierre: je viens ce soir vers 19h",
            bigText = null,
            textLines = null,
            messages = null,
        )
        assertEquals(ContentCompleteness.FULL_SUSPECTED, label)
    }

    @Test
    fun completenessAcceptsTextLinesAndMessagesAsReadable() {
        assertTrue(
            PureCapture.classifyCompleteness(null, null, null, listOf("Marie: à 20h"), null)
                == ContentCompleteness.FULL_SUSPECTED,
        )
        assertTrue(
            PureCapture.classifyCompleteness(
                null, null, null, null,
                listOf(CapturedMessage("Pierre", "je viens à 19h", 1_700_000_000_000)),
            ) == ContentCompleteness.FULL_SUSPECTED,
        )
    }

    @Test
    fun flagsDecodeKnownBits() {
        val flags = PureCapture.decodeFlags(
            PureCapture.FLAG_GROUP_SUMMARY or PureCapture.FLAG_AUTO_CANCEL,
        )
        assertTrue(flags.contains("GROUP_SUMMARY"))
        assertTrue(flags.contains("AUTO_CANCEL"))
        assertEquals("0x0204", PureCapture.rawFlags(PureCapture.FLAG_GROUP_SUMMARY or PureCapture.FLAG_AUTO_CANCEL))
    }

    @Test
    fun targetPackageFilterAcceptsWhatsAppFamilyOnly() {
        assertTrue(PureCapture.isTargetPackage("com.whatsapp"))
        assertTrue(PureCapture.isTargetPackage("com.whatsapp.w4b"))
        assertTrue(!PureCapture.isTargetPackage("com.android.systemui"))
        assertTrue(!PureCapture.isTargetPackage(null))
    }
}
