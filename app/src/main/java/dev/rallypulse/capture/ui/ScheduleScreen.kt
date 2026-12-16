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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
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
import dev.rallypulse.capture.data.db.EventWithSource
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
                    // (user 2026-12-11: "Pascal à 80 % de confiance — pas sur le
                    // Planning") — when the model states no person (Pascal wrote
                    // "je viens ce soir"), the sender IS the person: an event
                    // with confidence ≥ 0.7 counts as positive, never dropped.
                    person = e.event.person?.trim()?.takeIf { it.isNotEmpty() }
                        ?: e.messageSender?.trim()?.takeIf { it.isNotEmpty() },
                    intentRaw = e.event.intent,
                    dateStart = e.event.dateStart,
                    timeStart = e.event.timeStart,
                    timeEnd = e.event.timeEnd,
                    status = e.event.humanStatus,
                    stampMs = e.event.extractedAtMs,
                    id = e.event.id,
                    // Non-admin closure gate (user 2026-12-11): the Planning
                    // shows a players-group closure only at ≥ 0.95.
                    confidence = e.event.confidence,
                    groupRole = e.messageGroup,
                ),
            )
        }
    }
    // Source lookup for the band popup (user 2026-12-10: tap a band → the exact
    // WhatsApp message(s) behind each roster line).
    val eventById = remember(extracted) { extracted.associateBy { it.event.id } }
    var tapped by remember { mutableStateOf<DayBandTap?>(null) }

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
                SchedulePages(
                    schedule, vm.timezoneId, slotEvents,
                    onBandTap = { evs, dayName, slot -> tapped = DayBandTap(evs, dayName, slot) },
                )
            }
        }
    }

    tapped?.let { tap ->
        BandSourceDialog(tap, eventById, onDismiss = { tapped = null })
    }
}

/** What a band tap carries: the events on the tapped band + where it was tapped. */
private data class DayBandTap(val events: List<SlotRoster.SlotEvent>, val dayName: String, val slot: ScheduleSlot)

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SchedulePages(
    schedule: ClubSchedule,
    timezoneId: String,
    events: List<SlotRoster.SlotEvent>,
    onBandTap: (List<SlotRoster.SlotEvent>, String, ScheduleSlot) -> Unit,
) {
    val zone = ZoneId.of(timezoneId)
    val today = java.time.LocalDate.now(zone)
    val week = schedule.days.size  // 7: LUNDI→DIMANCHE
    val todayPage = schedule.todayIndex(zone)
    val startPage =
        // Sunday opens on MONDAY (user 2026-12-11: "when we open avtt on sunday,
        // monday of the next week should be shown") — upcomingDateIso maps page 0
        // on a Sunday to tomorrow = next week's Monday, so the landing page
        // carries next week's real dates.
        if (today.dayOfWeek == java.time.DayOfWeek.SUNDAY) 0 else todayPage
    // TWO weeks of pages (user 2026-12-11: "extend planning to the next week"):
    // 0..6 = the coming occurrence of each weekday (today's week), 7..13 = the
    // same weekdays +7. Announcements dated beyond this week (the Sunday
    // "je viens mardi prochain") become reachable by swiping.
    val pagerState = rememberPagerState(initialPage = startPage) { week * 2 }
    val scope = rememberCoroutineScope()

    fun dateFor(page: Int): String {
        val base = SlotRoster.upcomingDateIso(today, page % week)
        return if (page < week) base else java.time.LocalDate.parse(base).plusDays(7L).toString()
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        DayPagerIndicator(
            days = schedule.days.map { it.day },
            current = pagerState.currentPage,
            today = todayPage,  // the real today, not the landing page
            label = schedule.days[pagerState.currentPage % week].day +
                " · " + runCatching {
                    java.time.LocalDate.parse(dateFor(pagerState.currentPage))
                        .format(java.time.format.DateTimeFormatter.ofPattern("dd/MM"))
                }.getOrDefault(""),
            onSelect = { page -> scope.launch { pagerState.animateScrollToPage(page) } },
        )
        HorizontalPager(state = pagerState, modifier = Modifier.fillMaxWidth()) { page ->
            DayPage(
                schedule.days[page % week],
                isToday = page == todayPage,
                zone = zone,
                dateIso = dateFor(page),
                events = events,
                onBandTap = onBandTap,
            )
        }
    }
}

@Composable
private fun DayPagerIndicator(
    days: List<String>,
    current: Int,
    today: Int,
    label: String,
    onSelect: (Int) -> Unit,
) {
    val week = days.size
    // 14 dots: this week, a wider gap, next week. Same size/look as before;
    // the week gap + the dated label make the second week obvious.
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        (0 until week * 2).forEach { i ->
            if (i == week) Spacer(Modifier.width(9.dp))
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
                    .clickable(
                        onClickLabel = days[i % week] +
                            if (i < week) " (cette semaine)" else " (semaine prochaine)",
                    ) { onSelect(i) },
            )
        }
    }
    Text(
        label,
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
    onBandTap: (List<SlotRoster.SlotEvent>, String, ScheduleSlot) -> Unit,
) {
    val nowMin = java.time.LocalTime.now(zone).let { it.hour * 60 + it.minute }
    val s = day.summary()

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        // "Aujourd'hui — salle ouverte de …" header removed (user 2026-12-10:
        // "we don't need it" — the day + hour bands below already say it).
        // Plain Column, not LazyColumn: short fixed lists, and nested
        // scrollables inside the pager crash Compose (see file KDoc).
        day.slots.forEach { slot ->
            // day.slots is passed so a time-less person intent lands on exactly
            // ONE band (SlotRoster, user 2026-12-16).
            val bandEvents = SlotRoster.bandEvents(dateIso, events, slot, day.slots)
            SlotCard(
                slot,
                nowMin = if (isToday) nowMin else null,
                roster = SlotRoster.compute(dateIso, events, slot, day.slots),
                // Tapping a band that shows roster lines opens the source
                // messages (user 2026-12-10: closures, Engagés, Envie de jouer).
                onOpenSource = if (bandEvents.isEmpty()) null else {
                    { onBandTap(bandEvents, day.day, slot) }
                },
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
private val RosterViolet = Color(0xFF4A148C) // dark violet 900 — roster lines about PEOPLE (user 2026-12-09)
private val ClosureRed = Color(0xFFE57373)   // Material red 300 — the "indispo + reason" closure line (user 2026-12-10: dark red → light red)
private val OrangeCard = Color(0xFFFFCC80)  // Material orange 200 — band hit by an announced closure (user 2026-12-09: "switch color of days of closure to orange")

/**
 * Card family decides the card color (shared with the chips — see domain SlotFamily).
 * A closure on the band overrides everything: orange = the hall is taken, whatever
 * the weekly planning said about this band (user 2026-12-09, verbatim).
 */
private fun activityColor(family: SlotFamily, closed: Boolean = false): Color = when {
    closed -> OrangeCard
    family == SlotFamily.FREE || family == SlotFamily.SPORT_SANTE -> GreenCard
    family == SlotFamily.COURS -> BlueCard
    family == SlotFamily.ATELIER -> PinkCard
    else -> GrayStripe
}

private const val SLOT_CARD_MIN_HEIGHT = 56    // dp as int for heightIn — compact band, nothing to print
private const val SLOT_CARD_ROSTER_MIN_HEIGHT = 92  // only bands WITH a roster line grow (user 2026-12-09: "higher hour band where roster stuff shows")

@Composable
private fun SlotCard(
    slot: ScheduleSlot,
    nowMin: Int?,
    roster: SlotRoster.Roster = SlotRoster.Roster(emptyList(), emptyList()),
    onOpenSource: (() -> Unit)? = null,
) {
    // Tapping a band with roster lines opens the source messages (user
    // 2026-12-10: closures, Engagés, Envie de jouer). Null on empty bands —
    // a band with nothing to explain is not clickable.
    fun Modifier.bandTap(): Modifier = if (onOpenSource == null) this else clickable(onClick = onOpenSource)
    val range = "${minutesLabel(slot.start)} – ${minutesLabel(slot.end)}"
    val duration = durationLabel(slot.end - slot.start)
    val live = nowMin != null && nowMin >= slot.start && nowMin < slot.end
    // Bands grow ONLY where a roster line actually prints — a day of empty
    // bands stays compact (user 2026-12-09: "all bands higher is plain stupid").
    val cardMin = (if (roster.isEmpty) SLOT_CARD_MIN_HEIGHT else SLOT_CARD_ROSTER_MIN_HEIGHT).dp
    // An announced closure turns every band it touches ORANGE (user 2026-12-10:
    // "switch color of days of closure to orange") — overrides family colors.
    val closed = roster.closed.isNotEmpty()

    when {
        slot.kindParsed == SlotKind.RESERVED_VILLE -> Surface(
            modifier = Modifier
                .fillMaxWidth()
                .bandTap(),
            shape = RoundedCornerShape(6.dp),
            color = if (closed) OrangeCard else GrayStripe,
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
            modifier = Modifier.fillMaxWidth().heightIn(min = cardMin).bandTap(),
            colors = CardDefaults.cardColors(if (closed) OrangeCard else GreenCard),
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
            modifier = Modifier.fillMaxWidth().heightIn(min = cardMin).bandTap(),
            colors = CardDefaults.cardColors(if (closed) OrangeCard else GreenCard),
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
            modifier = Modifier.fillMaxWidth().heightIn(min = cardMin).bandTap(),
            colors = CardDefaults.cardColors(activityColor(slot.family, closed)),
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
 * Popup behind a tapped band (user 2026-12-10): the exact WhatsApp message(s)
 * that produced the roster lines, plus the event each one produced. Events
 * sharing a source message are grouped so a multi-intention message (Enzo's
 * closure list) prints its text once. PRD §7.5: the admin must always see the
 * exact source — nothing here is a paraphrase.
 */
@Composable
private fun BandSourceDialog(
    tap: DayBandTap,
    eventById: Map<Long, EventWithSource>,
    onDismiss: () -> Unit,
) {
    val zone = ZoneId.of("Europe/Paris")
    val byMessage = LinkedHashMap<Long, MutableList<SlotRoster.SlotEvent>>()
    for (e in tap.events) byMessage.getOrPut(e.id) { mutableListOf() }.add(e)
    val hourFmt = java.time.format.DateTimeFormatter.ofPattern("dd/MM HH:mm")
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                stringResource(
                    R.string.band_source_title,
                    tap.dayName,
                    "${minutesLabel(tap.slot.start)} – ${minutesLabel(tap.slot.end)}",
                ),
                style = MaterialTheme.typography.titleMedium,
            )
        },
        text = {
            Column(
                Modifier
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                byMessage.forEach { (_, evs) ->
                    val src = evs.firstNotNullOfOrNull { eventById[it.id] }
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            "« ${src?.messageText?.replace("\n", " ")?.take(300) ?: "—"} »",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Text(
                            (src?.messageSender ?: "—") +
                                (src?.messageTs?.let { " · " + java.time.Instant.ofEpochMilli(it).atZone(zone).format(hourFmt) } ?: ""),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        evs.forEach { e ->
                            Text(
                                buildString {
                                    append(e.intent.name)
                                    if (e.person.isNotEmpty()) append(" · ${e.person}")
                                    append(" · ${e.dateIso}")
                                    e.startMin?.let { append(" ${minutesLabel(it)}") }
                                    e.endMin?.let { append("–${minutesLabel(it)}") }
                                },
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Bold,
                                color = RosterViolet,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.band_source_footer)) } },
    )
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
            color = ClosureRed,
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
