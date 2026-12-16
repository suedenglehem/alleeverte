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
    private val activity = ScheduleSlot(start = 18 * 60, end = 20 * 60, kind = "ACTIVITY", label = "Cours enfants")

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

    @Test fun `wrong day does not join, busy bands show their roster too`() {
        val ev2 = ev("Pierre", "ATTENDANCE_COMMITMENT", date = "2026-12-11")
        assertTrue(SlotRoster.compute("2026-12-09", listOf(ev2), supervised).isEmpty)
        // User 2026-12-09: an intention overlapping ANY band (activity, Ville
        // stripe) must show — compute() no longer gates on availability.
        val villeEv = ev("Francis", "WANT_TO_PLAY", start = "19:30")
        assertTrue(SlotRoster.compute("2026-12-09", listOf(villeEv), ville).playing.contains("Francis"))
    }

    @Test fun `closure with no person still occupies its band`() {
        // "La salle est prise jeudi soir" — person may be null (user 2026-12-09).
        val closure = SlotRoster.event(
            SlotEventView(null, "CLUB_CLOSURE", "2026-12-10", "18:00", "22:00", "UNREVIEWED", 1, 9),
        )
        check(closure != null)
        val evening = ScheduleSlot(start = 18 * 60, end = 22 * 60, kind = "LIBRE", responsibles = listOf("Serge"))
        val roster = SlotRoster.compute("2026-12-10", listOf(closure), evening)
        assertEquals(listOf("salle prise"), roster.closed)
        assertTrue(roster.engaged.isEmpty())
    }

    @Test fun `closure names whoever takes the hall`() {
        val enzo = ev("Enzo", "PARTIAL_CLOSURE", date = "2026-12-10", start = "19:00", end = "21:00")
        val evening = ScheduleSlot(start = 18 * 60, end = 22 * 60, kind = "LIBRE", responsibles = listOf("Serge"))
        assertEquals(listOf("Enzo"), SlotRoster.compute("2026-12-10", listOf(enzo), evening).closed)
    }

    @Test fun `closure over an already-occupied band still shows`() {
        // User 2026-12-09, twice: "une salle occupée c'est une indisponibilité"
        // — an announced occupation shows on EVERY overlapping band, activity
        // and Ville included. The messages outrank the weekly planning.
        val restated = ev("Enzo", "PARTIAL_CLOSURE", date = "2026-12-10", start = "19:00", end = "21:00")
        assertEquals(listOf("Enzo"), SlotRoster.compute("2026-12-10", listOf(restated), activity).closed)
        assertEquals(listOf("Enzo"), SlotRoster.compute("2026-12-10", listOf(restated), ville).closed)
    }

    @Test fun `people intents still show on busy bands`() {
        // Only CLOSURES obey the planning; a WANT_TO_PLAY across the hall does not.
        val francis = ev("Francis", "WANT_TO_PLAY", start = "10:30", end = "11:00", date = "2026-12-09")
        val sportSante = ScheduleSlot(start = 9 * 60 + 30, end = 14 * 60, kind = "ACTIVITY", label = "Sport Santé Seniors")
        assertTrue(SlotRoster.compute("2026-12-09", listOf(francis), sportSante).playing.contains("Francis"))
    }

    // One message → ONE band (user 2026-12-16: "you've put Jonathan Raga into
    // EACH time slot just because he made ONE message! ALWAYS fill ONLY ONE
    // time slot per message"). A person intent with no stated time shows on the
    // first band of the day only; closures keep their range (no time = all day).
    private val morning = ScheduleSlot(start = 9 * 60, end = 12 * 60, kind = "LIBRE", label = "Matin")
    private val afternoon = ScheduleSlot(start = 14 * 60, end = 18 * 60, kind = "LIBRE", label = "Après-midi")
    private val daySlots = listOf(morning, supervised, afternoon)

    @Test fun `time-less person intent fills exactly one band of the day`() {
        val jonathan = ev("Jonathan Raga", "ATTENDANCE_COMMITMENT", start = null, end = null, id = 11)
        assertTrue(SlotRoster.compute("2026-12-09", listOf(jonathan), morning, daySlots).engaged.contains("Jonathan Raga"))
        assertTrue(SlotRoster.compute("2026-12-09", listOf(jonathan), supervised, daySlots).engaged.isEmpty())
        assertTrue(SlotRoster.compute("2026-12-09", listOf(jonathan), afternoon, daySlots).engaged.isEmpty())
    }

    @Test fun `two time-less messages fill two bands, not every band`() {
        val a = ev("Jonathan Raga", "ATTENDANCE_COMMITMENT", start = null, end = null, id = 11)
        val b = ev("Serge", "WANT_TO_PLAY", start = null, end = null, id = 12)
        // First band takes both (one band per message, first-fit); later bands stay empty of them.
        val r1 = SlotRoster.compute("2026-12-09", listOf(a, b), morning, daySlots)
        assertTrue(r1.engaged.contains("Jonathan Raga"))
        assertTrue(r1.playing.contains("Serge"))
        assertTrue(SlotRoster.compute("2026-12-09", listOf(a, b), supervised, daySlots).isEmpty)
        assertTrue(SlotRoster.compute("2026-12-09", listOf(a, b), afternoon, daySlots).isEmpty)
    }

    @Test fun `time-less closure covers the whole day`() {
        val c = SlotRoster.event(
            SlotEventView(null, "CLUB_CLOSURE", "2026-12-09", null, null, "UNREVIEWED", 1, 21),
        )!!
        assertTrue(SlotRoster.compute("2026-12-09", listOf(c), morning, daySlots).closed.contains("salle prise"))
        assertTrue(SlotRoster.compute("2026-12-09", listOf(c), supervised, daySlots).closed.contains("salle prise"))
        assertTrue(SlotRoster.compute("2026-12-09", listOf(c), afternoon, daySlots).closed.contains("salle prise"))
    }

    @Test fun `time-less person event appears in exactly one bandEvents result`() {
        val jonathan = ev("Jonathan Raga", "ATTENDANCE_COMMITMENT", start = null, end = null, id = 31)
        val totals = daySlots.sumOf { SlotRoster.bandEvents("2026-12-09", listOf(jonathan), it, daySlots).size }
        assertEquals(1, totals)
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

    // Non-admin closure gate (user 2026-12-11): Pierre's question
    // « C est ouvert et dispo la salle entre midi et 14h » painted Friday closed
    // at 0.7. A closure from the players group shows only at ≥ 0.95; a detached
    // verdict (group unknown) stays shown.
    @Test fun `players-group closure below 095 not shown, at 095 shown`() {
        val low = SlotRoster.event(
            SlotEventView(null, "CLUB_CLOSURE", "2026-12-09", "19:30", "21:00", "UNREVIEWED", 1, 1, confidence = 0.7, groupRole = "ATTENDANCE"),
        )!!
        val high = SlotRoster.event(
            SlotEventView(null, "CLUB_CLOSURE", "2026-12-09", "19:30", "21:00", "UNREVIEWED", 1, 2, confidence = 0.95, groupRole = "ATTENDANCE"),
        )!!
        val r = SlotRoster.compute("2026-12-09", listOf(low, high), supervised)
        assertEquals(listOf("salle prise"), r.closed)
    }

    @Test fun `announcements-group closure shows below 095`() {
        val e = SlotRoster.event(
            SlotEventView(null, "CLUB_CLOSURE", "2026-12-09", "19:30", "21:00", "UNREVIEWED", 1, 1, confidence = 0.7, groupRole = "ANNOUNCEMENTS"),
        )!!
        assertEquals(listOf("salle prise"), SlotRoster.compute("2026-12-09", listOf(e), supervised).closed)
    }

    @Test fun `detached closure group-unknown shows below 095`() {
        val e = SlotRoster.event(
            SlotEventView(null, "CLUB_CLOSURE", "2026-12-09", "19:30", "21:00", "UNREVIEWED", 1, 1, confidence = 0.7, groupRole = null),
        )!!
        assertEquals(listOf("salle prise"), SlotRoster.compute("2026-12-09", listOf(e), supervised).closed)
    }
}
