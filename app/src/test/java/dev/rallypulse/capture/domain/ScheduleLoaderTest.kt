package dev.rallypulse.capture.domain

import dev.rallypulse.capture.domain.schedule.ClubSchedule
import dev.rallypulse.capture.domain.schedule.ScheduleLoader
import dev.rallypulse.capture.domain.schedule.SlotAvailability
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The shipped planning fixture must be self-consistent with the PDF:
 * slots contiguous, covering exactly the opening window, kinds parseable,
 * LIBRE slots of interest carry responsibles where the PDF lists them.
 */
class ScheduleLoaderTest {

    private fun fixture(): ClubSchedule =
        ScheduleLoader.loadJson(File("src/main/assets/schedule_2026_2027.json").readText())

    @Test fun `season fixture has seven ordered days`() {
        val s = fixture()
        assertEquals(7, s.days.size)
        assertEquals(
            listOf("LUNDI", "MARDI", "MERCREDI", "JEUDI", "VENDREDI", "SAMEDI", "DIMANCHE"),
            s.days.map { it.day },
        )
    }

    @Test fun `slots are contiguous and cover the opening window exactly`() {
        for (d in fixture().days) {
            assertTrue("${d.day}: no slots", d.slots.isNotEmpty())
            assertEquals("${d.day}: first slot starts at opening", d.openStartMin, d.slots.first().start)
            assertEquals("${d.day}: last slot ends at closing", d.openEndMin, d.slots.last().end)
            for (i in 1 until d.slots.size) {
                assertEquals(
                    "${d.day}: gap between ${d.slots[i - 1].end} and ${d.slots[i].start}",
                    d.slots[i - 1].end,
                    d.slots[i].start,
                )
            }
        }
    }

    @Test fun `slot minutes never exceed slot bounds`() {
        for (d in fixture().days) {
            for (s in d.slots) {
                assertTrue("${d.day} ${s.start}-${s.end}: inverted", s.end > s.start)
            }
        }
    }

    @Test fun `day summaries add up to opening hours`() {
        // Semantics (2026-12-08): the three chips are DISJOINT — Libre = all
        // créneaux libres, Encadré = encadrée activities, Indisponible = Ville
        // reserves — so the three durations sum to the opening window.
        for (d in fixture().days) {
            val s = d.summary()
            assertEquals(
                "${d.day}: libre+encadré+indispo = opening window",
                d.openEndMin - d.openStartMin,
                s.libreMin + s.encadreMin + s.indispoMin,
            )
            assertTrue("${d.day}: non-negative chips", s.libreMin >= 0 && s.encadreMin >= 0 && s.indispoMin >= 0)
        }
    }

    @Test fun `pdf midnight end is 1440 on late days`() {
        val days = fixture().days.associateBy { it.day }
        assertEquals(1440, days.getValue("JEUDI").openEndMin)
        assertEquals(1440, days.getValue("VENDREDI").openEndMin)
    }

    @Test fun `libre slots of interest expose people counts`() {
        val jeudi = fixture().days.first { it.day == "JEUDI" }
        val libre = jeudi.slots.filter { it.availability == SlotAvailability.OPEN_SUPERVISED }
        // PDF: Jeudi 15:00–17:00 Eric, 17:00–00:00 Serge+Pascal.
        assertEquals(listOf(1, 2), libre.map { it.peopleCount })
        assertEquals(900, libre.first().start)
        assertEquals(1440, libre.last().end)
    }

    @Test fun `open slots without listed responsible read as unsupervised`() {
        val lundi = fixture().days.first { it.day == "LUNDI" }
        val unsupervised = lundi.slots.filter { it.availability == SlotAvailability.OPEN_UNSUPERVISED }
        assertEquals(listOf(1230), unsupervised.map { it.start })
        assertEquals(0, unsupervised.first().peopleCount)
    }
}
