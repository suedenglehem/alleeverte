package dev.rallypulse.capture.ui

import dev.rallypulse.capture.data.db.EventWithSource
import dev.rallypulse.capture.data.db.ExtractedEventEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** countEventsPerMessage — the feed join behind the mock's badges/pills (2026-12-08). */
class ActivityScreenFeedTest {

    private fun ev(
        messageId: Long,
        intent: String,
        status: String = "UNREVIEWED",
    ) = EventWithSource(
        event = ExtractedEventEntity(
            id = messageId * 100 + intent.hashCode().toLong(),
            messageId = messageId,
            intent = intent,
            intentRaw = intent,
            person = "Pierre",
            dateStart = "2026-12-08",
            timeStart = "21:00",
            timeEnd = "22:00",
            confidence = 0.9,
            requiresReview = false,
            reason = null,
            provider = "test",
            modelId = null,
            extractedAtMs = 1L,
            humanStatus = status,
        ),
        messageText = "test",
        messageSender = "Pierre",
        messageTs = 1L,
    )

    @Test
    fun countsGroupsPerMessage() {
        val m = countEventsPerMessage(
            listOf(
                ev(1, "ATTENDANCE_COMMITMENT"),
                ev(1, "WANT_TO_PLAY"),
                ev(1, "GENERAL_ANNOUNCEMENT"),
                ev(2, "WANT_TO_PLAY"),
            ),
        )
        assertEquals(3, m[1]?.total)
        assertEquals(1, m[1]?.engaged)
        assertEquals(1, m[1]?.playing)
        assertEquals(1, m[1]?.other)
        assertEquals(1, m[2]?.playing)
        assertEquals(0, m[2]?.engaged)
    }

    @Test
    fun rejectedEventsNeverCount() {
        val m = countEventsPerMessage(
            listOf(
                ev(1, "ATTENDANCE_COMMITMENT", "REJECTED"),
                ev(1, "WANT_TO_PLAY", "REJECTED"),
            ),
        )
        // All events rejected → message drops out of the map entirely,
        // so the feed treats it like "non extrait" (pill matches, badge hidden).
        assertFalse(m.containsKey(1))
    }

    @Test
    fun unreviewedAndAcceptedBothCount() {
        val m = countEventsPerMessage(
            listOf(
                ev(1, "ATTENDANCE_COMMITMENT", "UNREVIEWED"),
                ev(1, "ATTENDANCE_TENTATIVE", "ACCEPTED"),
            ),
        )
        assertEquals(2, m[1]?.engaged)
    }

    @Test
    fun unknownIntentStringGoesToOther() {
        val m = countEventsPerMessage(listOf(ev(1, "NOT_A_REAL_INTENT")))
        assertEquals(1, m[1]?.other)
        assertEquals(0, m[1]?.engaged)
        assertEquals(0, m[1]?.playing)
    }
}
