package dev.rallypulse.capture.domain.schedule

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Club hall planning (source: "Planning Ouverture de la Salle 2026-2027",
 * Rev 2026.09) as a machine-readable fixture shipped in assets.
 * Times are minutes from midnight; "00H00" in the PDF = 1440 (midnight end).
 * Slot kinds:
 *  - LIBRE          — créneau libre pour les adhérents (the slots of interest)
 *  - RESERVED_VILLE — créneau réservé par la Ville de Paris (indisponible)
 *  - ACTIVITY       — activité encadrée du club (salle occupée)
 */
@Serializable
data class ScheduleSlot(
    val start: Int,
    val end: Int,
    val kind: String,
    val label: String? = null,
    val responsibles: List<String>? = null,
) {
    val kindParsed: SlotKind get() = SlotKind.parse(kind)

    /** A LIBRE slot with a designated responsible is usable; without one it is
     * hall-open-but-nobody-to-open → shown as unavailability in the UI. */
    val availability: SlotAvailability
        get() = when (kindParsed) {
            SlotKind.LIBRE ->
                if (!responsibles.isNullOrEmpty()) SlotAvailability.OPEN_SUPERVISED
                else SlotAvailability.OPEN_UNSUPERVISED
            else -> SlotAvailability.UNAVAILABLE
        }

    val peopleCount: Int get() = responsibles?.size ?: 0

    /** Card family — single source of truth for BOTH card color and chips. */
    val family: SlotFamily
        get() = when (kindParsed) {
            SlotKind.RESERVED_VILLE -> SlotFamily.VILLE
            SlotKind.LIBRE -> SlotFamily.FREE
            SlotKind.ACTIVITY -> when {
                label?.startsWith("Cours") == true -> SlotFamily.COURS
                label?.startsWith("Atelier") == true -> SlotFamily.ATELIER
                else -> SlotFamily.SPORT_SANTE
            }
        }
}

enum class SlotKind {
    LIBRE, RESERVED_VILLE, ACTIVITY;

    companion object {
        fun parse(s: String): SlotKind =
            entries.firstOrNull { s.equals(it.name, ignoreCase = true) } ?: ACTIVITY
    }
}

enum class SlotAvailability { OPEN_SUPERVISED, OPEN_UNSUPERVISED, UNAVAILABLE }

/** Card family (2026-12-08 UI decision): drives BOTH the card color and the
 *  summary chips, so chips can never contradict the visible cards. */
enum class SlotFamily { FREE, SPORT_SANTE, COURS, ATELIER, VILLE }

@Serializable
data class ScheduleDay(
    val day: String,
    val openStartMin: Int,
    val openEndMin: Int,
    val slots: List<ScheduleSlot>,
) {
    data class Summary(val libreMin: Int, val encadreMin: Int, val indispoMin: Int)

    /** Chip semantics (2026-12-08): chips are derived from the SAME card
     *  families the UI colors by — Libre = green cards (créneaux libres +
     *  Sport Santé), Encadré = cours + ateliers, Indisponible = Ville.
     *  Disjoint, and they always match what is visible on the day page. */
    fun summary(): Summary {
        var libre = 0
        var encadre = 0
        var indispo = 0
        for (s in slots) {
            val dur = (s.end - s.start).coerceAtLeast(0)
            when (s.family) {
                SlotFamily.FREE, SlotFamily.SPORT_SANTE -> libre += dur
                SlotFamily.COURS, SlotFamily.ATELIER -> encadre += dur
                SlotFamily.VILLE -> indispo += dur
            }
        }
        return Summary(libre, encadre, indispo)
    }
}

@Serializable
data class ClubSchedule(
    val season: String = "",
    val source: String = "",
    val slotMinutes: Int = 30,
    val days: List<ScheduleDay> = emptyList(),
) {
    /** days[] is ordered LUNDI→DIMANCHE, same as java.time DayOfWeek ordinals. */
    fun todayIndex(zoneId: java.time.ZoneId): Int =
        java.time.LocalDate.now(zoneId).dayOfWeek.ordinal.coerceIn(0, (days.size - 1).coerceAtLeast(0))
}

object ScheduleLoader {
    const val ASSET = "schedule_2026_2027.json"

    private val json = Json { ignoreUnknownKeys = true }

    /** Pure parse (JVM-testable). */
    fun loadJson(text: String): ClubSchedule = json.decodeFromString(ClubSchedule.serializer(), text)

    fun load(context: android.content.Context): ClubSchedule =
        context.assets.open(ASSET).bufferedReader().use { it.readText() }.let(::loadJson)
}

/** "09:30", "24:00" (PDF "00H00" = end-of-day). */
fun minutesLabel(min: Int): String = "%02d:%02d".format(min / 60, min % 60)

/** Compact — "7h", "3h30", "30min" (no spaces: they overflow the P30 width,
 *  user 2026-12-08: "remove spaces in '7 h' like strings"). */
fun durationLabel(min: Int): String {
    val h = min / 60
    val m = min % 60
    return when {
        h == 0 -> "${m}min"
        m == 0 -> "${h}h"
        else -> "${h}h${m.toString().padStart(2, '0')}"
    }
}
