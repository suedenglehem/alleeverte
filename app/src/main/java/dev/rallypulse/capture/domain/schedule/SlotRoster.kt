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
 *      · no stated time, intent ABOUT PEOPLE → exactly ONE band: the first
 *        open slot of the day ([DayPage] passes the day's slots). The old
 *        day-wide attach (2026-12-09) showed one message's person on EVERY
 *        band — user 2026-12-16: "you've put Jonathan Raga into EACH time
 *        slot just because he made ONE message! ALWAYS fill ONLY ONE time
 *        slot per message";
 *      · no stated time, closure → the whole day (the hall is taken);
 *      · no stated end   → 1 h by default (a play/attendance session);
 *      · end <= start    → treated as ending at midnight (overnight ranges).
 *  - ATTENDANCE_CANCELLATION removes the person from Engaged when it is their
 *    latest event for that slot (ordered by extraction time, then id).
 *  - Names are de-duplicated case-insensitively (first spelling wins) and shown
 *    alphabetically.
 *  - Closures (user 2026-12-09): CLUB_CLOSURE / PARTIAL_CLOSURE — "la salle est
 *    prise jeudi soir par Enzo" — carry NO person requirement (the hall itself
 *    is taken, not a person attending); they fill Roster.closed and show on
 *    EVERY overlapping band, including activity cards and Ville stripes.
 *  - Roster lines render on ALL bands (user 2026-12-09: "Francis à 10h30 tombe
 *    sous Sport Santé Seniors → invisible"). An intention that overlaps a busy
 *    band is still information the admin needs — compute() no longer gates on
 *    slot availability.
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
        /** Verdict confidence — drives the non-admin closure gate ([NON_ADMIN_CLOSURE_MIN]). */
        val confidence: Double = 1.0,
        /** Source group role of the source message; null = unknown (detached). */
        val groupRole: String? = null,
    ) {
        /** A closure whose source group is KNOWN to be the players group — the
         *  only case the non-admin gate applies to (user 2026-12-11). */
        val isNonAdminClosure: Boolean
            get() = EventGroups.of(intent) == EventGroup.CLOSED &&
                groupRole == "ATTENDANCE"
    }

    data class Roster(
        val engaged: List<String>,
        val playing: List<String>,
        /** Announced unavailability on this band — "Salle prise (Enzo)" (user 2026-12-09). */
        val closed: List<String> = emptyList(),
    ) {
        val isEmpty: Boolean get() = engaged.isEmpty() && playing.isEmpty() && closed.isEmpty()
    }

    private val TIME = Regex("^([01]?\\d|2[0-4]):([0-5]\\d)$")

    /** "HH:MM" → minutes from midnight (24:00 = 1440). Null when unparseable. */
    fun minutes(label: String?): Int? {
        val m = label?.trim()?.let { TIME.matchEntire(it) } ?: return null
        val h = m.groupValues[1].toInt()
        val mi = m.groupValues[2].toInt()
        return h * 60 + mi
    }

    /**
     * Build an event from raw extracted-event fields; null when unusable for a
     * slot join. A person is required for intents ABOUT PEOPLE; closures talk
     * about the hall itself and may carry none (user 2026-12-09).
     */
    fun event(v: SlotEventView): SlotEvent? {
        val who = v.person?.trim()?.takeIf { it.isNotEmpty() }.orEmpty()
        val intent = v.intentRaw?.let { raw -> IntentType.entries.firstOrNull { it.name == raw } } ?: return null
        if (who.isEmpty() && EventGroups.of(intent) != EventGroup.CLOSED) return null
        val date = v.dateStart?.trim()?.takeIf { it.length == 10 } ?: return null
        val start = minutes(v.timeStart)
        val rawEnd = minutes(v.timeEnd)
        val end = when {
            start == null -> null
            // "Salle occupée entièrement vendredi 20h" (Enzo, 2026-12-09): a
            // closure stated from an hour with no end means the REST OF THE DAY.
            rawEnd == null -> if (EventGroups.of(intent) == EventGroup.CLOSED) 1440 else start + 60
            rawEnd <= start -> 1440
            else -> rawEnd
        }
        return SlotEvent(who, intent, date, start, end, v.status, v.stampMs, v.id, v.confidence, v.groupRole)
    }

    /** Events overlapping one band (the same join rule as [compute]) — exposed
     *  for the source-message popup (user 2026-12-10: tap a band with a roster
     *  line → see the WhatsApp message(s) that produced it).
     *  [daySlots] = the day's bands, needed for the one-band rule ([DAY_SLOTS]). */
    fun bandEvents(
        dateIso: String,
        events: List<SlotEvent>,
        slot: ScheduleSlot,
        daySlots: List<ScheduleSlot> = listOf(slot),
    ): List<SlotEvent> {
        val first = daySlots.minByOrNull { it.start } ?: slot
        val isFirstBand = slot.start == first.start && slot.end == first.end
        return events.filter { e ->
            if (e.status == STATUS_REJECTED) return@filter false
            if (e.dateIso != dateIso) return@filter false
            if (e.startMin == null) {
                // No stated time. A PERSON intent fills exactly ONE band — the
                // first open slot of the day (user 2026-12-16: "you've put
                // Jonathan Raga into EACH time slot just because he made ONE
                // message! ALWAYS fill ONLY ONE time slot per message"). A
                // closure with no time states the hall is taken all day.
                return@filter if (EventGroups.of(e.intent) == EventGroup.CLOSED) true else isFirstBand
            }
            val en = e.endMin ?: return@filter isFirstBand
            e.startMin < slot.end && en > slot.start
        }
    }

    /** The roster for one band. Every intent overlapping the band shows — busy
     *  bands included (user 2026-12-09: activity cards must show their roster too).
     *  A person intent with no stated time shows on ONE band only (see
     *  [bandEvents], user 2026-12-16). */
    fun compute(
        dateIso: String,
        events: List<SlotEvent>,
        slot: ScheduleSlot,
        daySlots: List<ScheduleSlot> = listOf(slot),
    ): Roster {
        val inSlot = bandEvents(dateIso, events, slot, daySlots)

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

        // "Salle prise" — who/what takes the hall (Enzo, Ville, maintenance…).
        // Unnamed closures render as a bare "Salle prise". salle occupée =
        // indisponibilité, shown on EVERY overlapping band, no exceptions —
        // the messages are the authority for the day's real state, above the
        // weekly planning (user 2026-12-09: "non non, une salle occupée c'est
        // une indisponibilité, et je ne la vois pas dans planning").
        // Non-admin gate (user 2026-12-11): a closure from the PLAYERS group
        // shows only at ≥ NON_ADMIN_CLOSURE_MIN — Pierre's question
        // « C est ouvert et dispo la salle entre midi et 14h? » painted Friday
        // closed at 0.7. Official closures come from the announcements group;
        // a detached verdict (group unknown) is shown — the gate needs proof.
        val closed = inSlot
            .filter { EventGroups.of(it.intent) == EventGroup.CLOSED }
            .filter { !it.isNonAdminClosure || it.confidence >= NON_ADMIN_CLOSURE_MIN }
            .map { e -> if (e.person.isEmpty()) "salle prise" else e.person }
            .distinctBy { it.lowercase() }
            .sortedBy { it.lowercase() }

        return Roster(engaged, playing, closed)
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

    /** Confidence a closure from the PLAYERS group needs to be shown on the
     *  Planning (user 2026-12-11: official closures come from the announcements
     *  group; Pierre's 0.7 question painted Friday closed). */
    const val NON_ADMIN_CLOSURE_MIN = 0.95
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
    val confidence: Double = 1.0,
    /** Source message's group role; null = unknown (detached verdict). */
    val groupRole: String? = null,
)
