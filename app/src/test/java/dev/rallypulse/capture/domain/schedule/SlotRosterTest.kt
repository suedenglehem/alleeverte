package dev.rallypulse.capture.domain.schedule

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** Slot↔intention join — the "who's coming tonight" board (user 2026-12-08). */
class SlotRosterTest {

    private val supervised = ScheduleSlot(
        start = 19 * 60, end = 20 * 60 + 30, kind = "LIBRE",
        label = "Créneau libre", responsibles = listOf("Serge"),
    )
    private val unsupervised = ScheduleSlot(start = 18 * 60, end = 19 * 60, kind = "LIBRE")
    private val ville = ScheduleSlot(start = 19 * 60, end = 20 * 60, kind = "RESERVED_VILLE", label = "Ville de Paris")

    private fun ev(
        person: String,
        intent: String,
        date: String = "2026-12-09",
        start: String? = "19:30",
        end: String? = null,
        status: String = "UNREVIEWED",
        stamp: Long = 1L,
        id: Long = person.hashCode().toLong(),
    ) = SlotRoster.event(
        SlotEventView(person, intent, date, start, end, status, stamp, id),
    )!!

    @Test fun `time labels parse, 24h and junk included`() {
        assertEquals(19 * 60 + 30, SlotRoster.minutes("19:30"))
        assertEquals(1440, SlotRoster.minutes("24:00"))
        assertEquals(9 * 60 + 5, SlotRoster.minutes("09:05"))
        assertNull(SlotRoster.minutes("soir"))
        assertNull(SlotRoster.minutes("25:00"))
        assertNull(SlotRoster.minutes(null))
    }

    @Test fun `event inside the slot joins, outside does not`() {
        val inside = ev("Pierre", "ATTENDANCE_COMMITMENT", start = "19:30")
        val after = ev("Marie", "ATTENDANCE_COMMITMENT", start = "21:00")
        val r = SlotRoster.compute("2026-12-09", listOf(inside, after), supervised)
        assertEquals(listOf("Pierre"), r.engaged)
    }

    @Test fun `overlapping range joins even when it starts before the slot`() {
        val ev2 = ev("Serge", "ATTENDANCE_COMMITMENT", start = "18:00", end = "19:15")
        assertEquals(listOf("Serge"), SlotRoster.compute("2026-12-09", listOf(ev2), supervised).engaged)
    }

    @Test fun `no stated time is a day-wide intent`() {
        val ev2 = ev("Marco", "WANT_TO_PLAY", start = null)
        assertTrue(SlotRoster.compute("2026-12-09", listOf(ev2), supervised).playing.contains("Marco"))
        assertTrue(SlotRoster.compute("2026-12-09", listOf(ev2), unsupervised).playing.contains("Marco"))
    }

    @Test fun `missing date or person never joins a slot`() {
        val noDate = SlotRoster.event(SlotEventView("Pierre", "ATTENDANCE_COMMITMENT", null, "19:30", null, "UNREVIEWED", 1, 1))
        val noPerson = SlotRoster.event(SlotEventView(null, "ATTENDANCE_COMMITMENT", "2026-12-09", "19:30", null, "UNREVIEWED", 1, 2))
        assertNull(noDate)
        assertNull(noPerson)
    }

    @Test fun `end before start is read as ending at midnight`() {
        val night = ev("Yan", "WANT_TO_PLAY", start = "23:00", end = "00:30")
        assertEquals(1440, night.endMin)
    }

    @Test fun `cancellation is the latest word on a person`() {
        val yes = ev("Pierre", "ATTENDANCE_COMMITMENT", stamp = 10, id = 1)
        val cancel = ev("pierre", "ATTENDANCE_CANCELLATION", stamp = 20, id = 2)
        val r = SlotRoster.compute("2026-12-09", listOf(yes, cancel), supervised)
        assertTrue(r.engaged.isEmpty())
    }

    @Test fun `commitment after a cancellation counts again`() {
        val cancel = ev("Pierre", "ATTENDANCE_CANCELLATION", stamp = 10, id = 1)
        val yes = ev("Pierre", "ATTENDANCE_COMMITMENT", stamp = 20, id = 2)
        assertEquals(listOf("Pierre"), SlotRoster.compute("2026-12-09", listOf(cancel, yes), supervised).engaged)
    }

    @Test fun `rejected events never show on a card`() {
        val ev2 = ev("Pierre", "ATTENDANCE_COMMITMENT", status = SlotRoster.STATUS_REJECTED)
        assertTrue(SlotRoster.compute("2026-12-09", listOf(ev2), supervised).isEmpty)
    }

    @Test fun `wrong day does not join, unavailable slots have no roster`() {
        val ev2 = ev("Pierre", "ATTENDANCE_COMMITMENT", date = "2026-12-11")
        assertTrue(SlotRoster.compute("2026-12-09", listOf(ev2), supervised).isEmpty)
        assertTrue(SlotRoster.compute("2026-12-09", listOf(ev("Pierre", "WANT_TO_PLAY")), ville).isEmpty)
    }

    @Test fun `names de-dup case-insensitively and sort alphabetically`() {
        val evs = listOf(
            ev("marie", "WANT_TO_PLAY", id = 1),
            ev("Marie", "WANT_TO_PLAY", id = 2),
            ev("Yan", "WANT_TO_PLAY", id = 3),
            ev("Ana", "WANT_TO_PLAY", id = 4),
        )
        assertEquals(listOf("Ana", "marie", "Yan"), SlotRoster.compute("2026-12-09", evs, supervised).playing)
    }

    @Test fun `name list caps with a plus count`() {
        assertEquals("A, B, C, D +2", SlotRoster.names(listOf("A", "B", "C", "D", "E", "F")))
        assertEquals("A, B", SlotRoster.names(listOf("A", "B")))
    }

    @Test fun `page date is today, else the next occurrence`() {
        val wed = LocalDate.of(2026, 12, 9)   // Mercredi = index 2
        assertEquals("2026-12-09", SlotRoster.upcomingDateIso(wed, 2))
        assertEquals("2026-12-14", SlotRoster.upcomingDateIso(wed, 0))   // lundi prochain
        assertEquals("2026-12-13", SlotRoster.upcomingDateIso(wed, 6))   // dimanche prochain
    }

    @Test fun `unknown intent string yields no event`() {
        val junk = SlotRoster.event(SlotEventView("Pierre", "NOT_AN_INTENT", "2026-12-09", "19:30", null, "UNREVIEWED", 1, 1))
        assertNull(junk)
        assertFalse(junk != null)
    }
}
