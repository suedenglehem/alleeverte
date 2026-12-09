package dev.rallypulse.capture.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.rallypulse.capture.R
import dev.rallypulse.capture.domain.schedule.ClubSchedule
import dev.rallypulse.capture.domain.schedule.ScheduleDay
import dev.rallypulse.capture.domain.schedule.ScheduleSlot
import dev.rallypulse.capture.domain.schedule.SlotAvailability
import dev.rallypulse.capture.domain.schedule.SlotFamily
import dev.rallypulse.capture.domain.schedule.SlotKind
import dev.rallypulse.capture.domain.schedule.SlotEventView
import dev.rallypulse.capture.domain.schedule.SlotRoster
import dev.rallypulse.capture.domain.schedule.durationLabel
import dev.rallypulse.capture.domain.schedule.minutesLabel
import kotlinx.coroutines.launch
import java.time.ZoneId

/**
 * Planning de la salle — the app's landing screen (user decision 2026-12-08).
 * One sliding page per day (swipe, starts on today in Europe/Paris).
 * Focus = créneaux LIBRE (the slots of interest): big cards with the number of
 * people (responsables) per créneau. Unavailable hours (réserve Ville, activités
 * encadrées) get a special color and a compact bar — visible, never competing.
 *
 * Structure rule (crash found on P30 2026-12-08): no early return out of a
 * content lambda and no nested scrollables inside the pager — both unbalance
 * the Compose slot table on EMUI/Compose 1.6 (SlotTable AIOOBE at launch).
 * Pages use plain Columns (a day has ≤8 slots, nothing to virtualize).
 */
@Composable
fun ScheduleScreen(vm: AppViewModel, nav: NavTo) {
    val schedule = vm.schedule.collectAsState().value
    // Intentions extracted from the messages, projected onto the slots
    // (user 2026-12-08: the Planning cards are the "who's coming tonight" board).
    val extracted = vm.extractedEvents.collectAsState().value
    val slotEvents = remember(extracted) {
        extracted.mapNotNull { e ->
            SlotRoster.event(
                SlotEventView(
                    person = e.event.person,
                    intentRaw = e.event.intent,
                    dateStart = e.event.dateStart,
                    timeStart = e.event.timeStart,
                    timeEnd = e.event.timeEnd,
                    status = e.event.humanStatus,
                    stampMs = e.event.extractedAtMs,
                    id = e.event.id,
                ),
            )
        }
    }

    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // Header: title + the ⋮ nav menu (user 2026-12-08: the big
            // "Messages" button is gone — the menu does all navigation).
            NavHeader(stringResource(R.string.schedule_title), nav, AppPage.PLANNING)
            if (schedule == null || schedule.days.isEmpty()) {
                Text(
                    stringResource(R.string.schedule_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                // Source caption line removed (user 2026-12-08: the planning
                // is obviously about the hall — the label is noise).
                SchedulePages(schedule, vm.timezoneId, slotEvents)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SchedulePages(schedule: ClubSchedule, timezoneId: String, events: List<SlotRoster.SlotEvent>) {
    val zone = ZoneId.of(timezoneId)
    val today = java.time.LocalDate.now(zone)
    val startPage = schedule.todayIndex(zone)
    val pagerState = rememberPagerState(initialPage = startPage) { schedule.days.size }
    val scope = rememberCoroutineScope()

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        DayPagerIndicator(
            days = schedule.days.map { it.day },
            current = pagerState.currentPage,
            today = startPage,
            onSelect = { page -> scope.launch { pagerState.animateScrollToPage(page) } },
        )
        HorizontalPager(state = pagerState, modifier = Modifier.fillMaxWidth()) { page ->
            DayPage(
                schedule.days[page],
                isToday = page == startPage,
                zone = zone,
                dateIso = SlotRoster.upcomingDateIso(today, page),
                events = events,
            )
        }
    }
}

@Composable
private fun DayPagerIndicator(days: List<String>, current: Int, today: Int, onSelect: (Int) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
    ) {
        days.forEachIndexed { i, name ->
            val color = when {
                i == current -> MaterialTheme.colorScheme.primary
                i == today -> MaterialTheme.colorScheme.tertiary
                else -> MaterialTheme.colorScheme.surfaceVariant
            }
            Box(
                Modifier
                    .size(if (i == current) 10.dp else 7.dp)
                    .clip(CircleShape)
                    .background(color)
                    .clickable(onClickLabel = name) { onSelect(i) },
            )
        }
    }
    Text(
        days[current],
        style = MaterialTheme.typography.titleSmall,
        modifier = Modifier.fillMaxWidth(),
        textAlign = TextAlign.Center,
    )
}

@Composable
private fun DayPage(
    day: ScheduleDay,
    isToday: Boolean,
    zone: ZoneId,
    dateIso: String,
    events: List<SlotRoster.SlotEvent>,
) {
    val nowMin = java.time.LocalTime.now(zone).let { it.hour * 60 + it.minute }
    val s = day.summary()

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (isToday) {
            Text(
                stringResource(R.string.schedule_today, minutesLabel(day.openStartMin), minutesLabel(day.openEndMin)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        // Plain Column, not LazyColumn: short fixed lists, and nested
        // scrollables inside the pager crash Compose (see file KDoc).
        day.slots.forEach { slot ->
            SlotCard(
                slot,
                nowMin = if (isToday) nowMin else null,
                roster = SlotRoster.compute(dateIso, events, slot),
            )
        }
        // Summary chips live at the BOTTOM of the day (user 2026-12-08),
        // colors = green / blue / gray to match the card language.
        // Centered on the tab (user 2026-12-08: left-flushed looked off).
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        ) {
            SummaryChip(
                stringResource(R.string.schedule_summary_libre, durationLabel(s.libreMin)),
                GreenCard,
                Color.Black,
            )
            SummaryChip(
                stringResource(R.string.schedule_summary_encadre, durationLabel(s.encadreMin)),
                BlueCard,
                Color.Black,
            )
            SummaryChip(
                stringResource(R.string.schedule_summary_indispo, durationLabel(s.indispoMin)),
                MaterialTheme.colorScheme.surfaceVariant,
                Color.Black,
            )
        }
    }
}

@Composable
private fun SummaryChip(text: String, container: Color, on: Color) {
    Surface(shape = RoundedCornerShape(8.dp), color = container) {
        Text(
            text,
            style = MaterialTheme.typography.labelSmall,
            color = on,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

/**
 * Card semantics (user 2026-12-08, final form):
 *  - créneaux libres (avec/sans responsable) + "Sport Santé Seniors" = GREENISH;
 *  - "Cours …" activities = light BLUE; "Atelier …" = PINKISH;
 *  - "Ville de Paris" = thin light-gray stripe.
 *  - ALL text in the time bands = black. Names of responsables stay as text;
 *    the rounded people-count badge is gone. Cards share one uniform height.
 */
private val GreenCard = Color(0xFFC8E6C9)   // Material green 100
private val BlueCard = Color(0xFFBBDEFB)    // Material blue 100
private val PinkCard = Color(0xFFFFCDD2)    // Material red 100
private val GrayStripe = Color(0xFFE0E0E0)  // Ville de Paris stripe (light gray)
private val RosterViolet = Color(0xFF4A148C) // dark violet 900 — all roster lines (user 2026-12-09)

/** Card family decides the card color (shared with the chips — see domain SlotFamily). */
private fun activityColor(family: SlotFamily): Color = when (family) {
    SlotFamily.FREE, SlotFamily.SPORT_SANTE -> GreenCard
    SlotFamily.COURS -> BlueCard
    SlotFamily.ATELIER -> PinkCard
    SlotFamily.VILLE -> GrayStripe
}

private const val SLOT_CARD_MIN_HEIGHT = 56    // dp as int for heightIn — compact band, nothing to print
private const val SLOT_CARD_ROSTER_MIN_HEIGHT = 92  // only bands WITH a roster line grow (user 2026-12-09: "higher hour band where roster stuff shows")

@Composable
private fun SlotCard(slot: ScheduleSlot, nowMin: Int?, roster: SlotRoster.Roster = SlotRoster.Roster(emptyList(), emptyList())) {
    val range = "${minutesLabel(slot.start)} – ${minutesLabel(slot.end)}"
    val duration = durationLabel(slot.end - slot.start)
    val live = nowMin != null && nowMin >= slot.start && nowMin < slot.end
    // Bands grow ONLY where a roster line actually prints — a day of empty
    // bands stays compact (user 2026-12-09: "all bands higher is plain stupid").
    val cardMin = (if (roster.isEmpty) SLOT_CARD_MIN_HEIGHT else SLOT_CARD_ROSTER_MIN_HEIGHT).dp

    when {
        slot.kindParsed == SlotKind.RESERVED_VILLE -> Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(6.dp),
            color = GrayStripe,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        "$range  ·  ${slot.label ?: stringResource(R.string.schedule_indisponible)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.Black,
                    )
                    Text(
                        duration,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.Black,
                    )
                }
                // Intentions overlapping a Ville band still matter to the admin
                // (user 2026-12-09) — compact, above the stripe color.
                RosterLines(roster)
            }
        }

        slot.availability == SlotAvailability.OPEN_SUPERVISED -> Card(
            modifier = Modifier.fillMaxWidth().heightIn(min = cardMin),
            colors = CardDefaults.cardColors(GreenCard),
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                // First line: hours span left, EN COURS right (user 2026-12-09:
                // "on the right side of time band, on the first line").
                TimeBandLine("$range · $duration", live, FontWeight.Bold)
                slot.responsibles?.let { r ->
                    Text(
                        stringResource(R.string.schedule_responsables, r.joinToString(", ")),
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.Black,
                    )
                }
                RosterLines(roster)
            }
        }

        slot.availability == SlotAvailability.OPEN_UNSUPERVISED -> Card(
            modifier = Modifier.fillMaxWidth().heightIn(min = cardMin),
            colors = CardDefaults.cardColors(GreenCard),
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                TimeBandLine("$range · $duration", live, FontWeight.SemiBold)
                Text(
                    stringResource(R.string.schedule_unsupervised),
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    color = Color.Black,
                )
                RosterLines(roster)
            }
        }

        else -> Card(
            // Encadrée activity: color by label family (Cours=blue, Atelier=pink,
            // Sport Santé=green). Roster lines show here too — an intention
            // overlapping an activity band is exactly what the admin needs to
            // see (user 2026-12-09); the band grows only then (cardMin).
            modifier = Modifier.fillMaxWidth().heightIn(min = cardMin),
            colors = CardDefaults.cardColors(activityColor(slot.family)),
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                TimeBandLine("$range · $duration", live, FontWeight.SemiBold)
                Text(
                    slot.label ?: stringResource(R.string.schedule_indisponible),
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    color = Color.Black,
                )
                RosterLines(roster)
            }
        }
    }
}

/**
 * First line of a slot card: hours span left, "EN COURS" pinned right on the
 * same line (user 2026-12-09). Replaces the old NowTag row.
 */
@Composable
private fun TimeBandLine(span: String, live: Boolean, weight: FontWeight) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            span,
            fontWeight = weight,
            fontSize = 13.sp,
            maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            color = Color.Black,
        )
        if (live) {
            Text(
                stringResource(R.string.schedule_now),
                style = MaterialTheme.typography.labelSmall,
                color = Color.Black,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

/**
 * Intentions on the card (user 2026-12-08): who is engaged for this créneau and
 * who is looking for a partner. Counts in the label, names capped so the row
 * fits the P30's 1080 px. Nothing renders when no intention matches — cards for
 * slots nobody mentioned keep their current look.
 */
@Composable
private fun RosterLines(roster: SlotRoster.Roster) {
    if (roster.isEmpty) return
    // A blank line between the band's own text and the roster block — the
    // roster glued right under "09:30 – 14:00 · 4h30" read ugly (user 2026-12-09).
    Spacer(Modifier.height(12.dp))
    // Unavailability first — it outranks people on the band (user 2026-12-09).
    if (roster.closed.isNotEmpty()) {
        Text(
            stringResource(R.string.schedule_closed, roster.closed.size, SlotRoster.names(roster.closed)),
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Bold,
            color = RosterViolet,
            fontSize = 14.sp,
            maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
        )
    }
    if (roster.engaged.isNotEmpty()) {
        Text(
            stringResource(R.string.schedule_engaged, roster.engaged.size, SlotRoster.names(roster.engaged)),
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.SemiBold,
            color = RosterViolet,
            fontSize = 14.sp,
            maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
        )
    }
    if (roster.playing.isNotEmpty()) {
        Text(
            stringResource(R.string.schedule_playing, roster.playing.size, SlotRoster.names(roster.playing)),
            style = MaterialTheme.typography.bodySmall,
            color = RosterViolet,
            fontSize = 14.sp,
            maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
        )
    }
}
