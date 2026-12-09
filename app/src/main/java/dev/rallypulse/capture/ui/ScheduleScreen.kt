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
fun ScheduleScreen(vm: AppViewModel, onBack: () -> Unit) {
    val schedule = vm.schedule.collectAsState().value

    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.schedule_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                OutlinedButton(onClick = onBack) { Text(stringResource(R.string.schedule_back)) }
            }
            if (schedule == null || schedule.days.isEmpty()) {
                Text(
                    stringResource(R.string.schedule_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                schedule.source.takeIf { it.isNotBlank() }?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                SchedulePages(schedule, vm.timezoneId)
                ScheduleLegend()
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SchedulePages(schedule: ClubSchedule, timezoneId: String) {
    val zone = ZoneId.of(timezoneId)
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
            DayPage(schedule.days[page], isToday = page == startPage, zone = zone)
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
private fun DayPage(day: ScheduleDay, isToday: Boolean, zone: ZoneId) {
    val nowMin = java.time.LocalTime.now(zone).let { it.hour * 60 + it.minute }
    val s = day.summary()

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            SummaryChip(
                stringResource(R.string.schedule_summary_libre, durationLabel(s.libreMin)),
                MaterialTheme.colorScheme.primaryContainer,
                MaterialTheme.colorScheme.onPrimaryContainer,
            )
            SummaryChip(
                stringResource(R.string.schedule_summary_encadre, durationLabel(s.encadreMin)),
                MaterialTheme.colorScheme.secondaryContainer,
                MaterialTheme.colorScheme.onSecondaryContainer,
            )
            SummaryChip(
                stringResource(R.string.schedule_summary_indispo, durationLabel(s.indispoMin)),
                MaterialTheme.colorScheme.errorContainer,
                MaterialTheme.colorScheme.onErrorContainer,
            )
        }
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
            SlotCard(slot, nowMin = if (isToday) nowMin else null)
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
 * LIBRE slots = big cards (slots of interest) with people count.
 * Unavailable stretches = thin bars in the special (error) color:
 * réserve Ville / activité encadrée. Open-without-responsible = amber.
 */
@Composable
private fun SlotCard(slot: ScheduleSlot, nowMin: Int?) {
    val range = "${minutesLabel(slot.start)} – ${minutesLabel(slot.end)}"
    val duration = durationLabel(slot.end - slot.start)
    val live = nowMin != null && nowMin >= slot.start && nowMin < slot.end

    when (slot.availability) {
        SlotAvailability.OPEN_SUPERVISED -> Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(MaterialTheme.colorScheme.primaryContainer),
        ) {
            Column(Modifier.padding(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "$range  ·  $duration",
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                    PeopleBadge(slot.peopleCount)
                }
                slot.responsibles?.let { r ->
                    Text(
                        stringResource(R.string.schedule_responsables, r.joinToString(", ")),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
                if (live) NowTag()
            }
        }

        SlotAvailability.OPEN_UNSUPERVISED -> Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(MaterialTheme.colorScheme.tertiaryContainer),
        ) {
            Column(Modifier.padding(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        "$range  ·  $duration",
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                    )
                    Text(
                        stringResource(R.string.schedule_unsupervised),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                    )
                }
                if (live) NowTag()
            }
        }

        SlotAvailability.UNAVAILABLE -> Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(6.dp),
            color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    "$range  ·  ${slot.label ?: stringResource(R.string.schedule_indisponible)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
                Text(
                    duration,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
            }
        }
    }
}

@Composable
private fun PeopleBadge(count: Int) {
    Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.primary) {
        Row(
            Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("$count", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimary)
            Spacer(Modifier.width(4.dp))
            Text(
                stringResource(R.string.schedule_people, count),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onPrimary,
            )
        }
    }
}

@Composable
private fun NowTag() {
    Text(
        stringResource(R.string.schedule_now),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.Bold,
    )
}

@Composable
private fun ScheduleLegend() {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        LegendDot(MaterialTheme.colorScheme.primaryContainer, stringResource(R.string.schedule_legend_libre))
        LegendDot(MaterialTheme.colorScheme.tertiaryContainer, stringResource(R.string.schedule_legend_unsupervised))
        LegendDot(MaterialTheme.colorScheme.errorContainer, stringResource(R.string.schedule_legend_indispo))
    }
}

@Composable
private fun LegendDot(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(
            Modifier
                .size(10.dp)
                .clip(CircleShape)
                .background(color),
        )
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
