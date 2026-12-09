package dev.rallypulse.capture.domain.schedule

import dev.rallypulse.capture.domain.extraction.EventGroup
import dev.rallypulse.capture.domain.extraction.EventGroups
import dev.rallypulse.capture.domain.extraction.IntentType
import java.time.LocalDate

/**
 * Per-slot attendance roster (user decision 2026-12-08: intentions shown on the
 * Planning slot cards — the "who's coming tonight" board).
 *
 * Pure + JVM-testable: [SlotEvent] is a light projection of an extracted event,
 * built by the UI from the Room row — this layer never touches Room.
 *
 * Semantics:
 *  - Human verdict wins: an event the admin REJECTED is never counted
 *    (PRD §7.5); UNREVIEWED and ACCEPTED are both counted.
 *  - An event joins a slot when its date equals the slot's date AND its time
 *    range overlaps [slot.start, slot.end).
 *      · no stated time  → day-wide intent, attached to every open slot of that day;
 *      · no stated end   → 1 h by default (a play/attendance session);
 *      · end <= start    → treated as ending at midnight (overnight ranges).
 *  - ATTENDANCE_CANCELLATION removes the person from Engaged when it is their
 *    latest event for that slot (ordered by extraction time, then id).
 *  - Names are de-duplicated case-insensitively (first spelling wins) and shown
 *    alphabetically.
 */
object SlotRoster {

    data class SlotEvent(
        val person: String,
        val intent: IntentType,
        val dateIso: String,
        /** null = no stated time → day-wide. */
        val startMin: Int?,
        val endMin: Int?,
        val status: String,
        val stampMs: Long,
        val id: Long,
    )

    data class Roster(val engaged: List<String>, val playing: List<String>) {
        val isEmpty: Boolean get() = engaged.isEmpty() && playing.isEmpty()
    }

    private val TIME = Regex("^([01]?\\d|2[0-4]):([0-5]\\d)$")

    /** "HH:MM" → minutes from midnight (24:00 = 1440). Null when unparseable. */
    fun minutes(label: String?): Int? {
        val m = label?.trim()?.let { TIME.matchEntire(it) } ?: return null
        val h = m.groupValues[1].toInt()
        val mi = m.groupValues[2].toInt()
        return h * 60 + mi
    }

    /** Build an event from raw extracted-event fields; null when unusable for a slot join. */
    fun event(v: SlotEventView): SlotEvent? {
        val who = v.person?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val intent = v.intentRaw?.let { raw -> IntentType.entries.firstOrNull { it.name == raw } } ?: return null
        val date = v.dateStart?.trim()?.takeIf { it.length == 10 } ?: return null
        val start = minutes(v.timeStart)
        val rawEnd = minutes(v.timeEnd)
        val end = when {
            start == null -> null
            rawEnd == null -> start + 60
            rawEnd <= start -> 1440
            else -> rawEnd
        }
        return SlotEvent(who, intent, date, start, end, v.status, v.stampMs, v.id)
    }

    /** The roster for one slot. Call only for open (LIBRE) slots. */
    fun compute(dateIso: String, events: List<SlotEvent>, slot: ScheduleSlot): Roster {
        if (slot.availability == SlotAvailability.UNAVAILABLE) return Roster(emptyList(), emptyList())
        val inSlot = events.filter { e ->
            if (e.status == STATUS_REJECTED) return@filter false
            if (e.dateIso != dateIso) return@filter false
            // Day-wide intent (no stated time) attaches to every open slot.
            val s = e.startMin ?: return@filter true
            val en = e.endMin ?: return@filter true
            s < slot.end && en > slot.start
        }

        val engaged = inSlot
            .filter { EventGroups.of(it.intent) == EventGroup.ENGAGED }
            .groupBy { it.person.lowercase() }
            .mapNotNull { (_, evs) ->
                val latest = evs.maxWith(compareBy({ it.stampMs }, { it.id }))
                if (latest.intent == IntentType.ATTENDANCE_CANCELLATION) null
                else latest.person
            }
            .sortedBy { it.lowercase() }

        val playing = inSlot
            .filter { EventGroups.of(it.intent) == EventGroup.PLAYING }
            .map { it.person }
            .distinctBy { it.lowercase() }
            .sortedBy { it.lowercase() }

        return Roster(engaged, playing)
    }

    /** "Pierre, Marie, Serge +2" — bounded so a P30 card row never overflows. */
    fun names(list: List<String>, max: Int = 4): String {
        if (list.size <= max) return list.joinToString(", ")
        return list.take(max).joinToString(", ") + " +" + (list.size - max)
    }

    /**
     * ISO date of the slot page for [weekdayIndex] (days[] is LUNDI→DIMANCHE =
     * java.time ordinals). Today counts as today, otherwise the next occurrence.
     */
    fun upcomingDateIso(today: LocalDate, weekdayIndex: Int): String =
        today.plusDays(((weekdayIndex - today.dayOfWeek.ordinal) + 7) % 7L).toString()

    const val STATUS_REJECTED = "REJECTED"
}

/** Projection of an extracted event onto a slot roster entry (see [SlotRoster]). */
data class SlotEventView(
    val person: String?,
    val intentRaw: String?,
    val dateStart: String?,
    val timeStart: String?,
    val timeEnd: String?,
    val status: String,
    val stampMs: Long,
    val id: Long,
)
