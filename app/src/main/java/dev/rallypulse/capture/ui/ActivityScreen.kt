package dev.rallypulse.capture.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.rallypulse.capture.R
import dev.rallypulse.capture.capture.CaptureHealth
import dev.rallypulse.capture.capture.CaptureState
import dev.rallypulse.capture.data.db.EventWithSource
import dev.rallypulse.capture.data.db.MessageEntity
import dev.rallypulse.capture.data.db.SourceGroupEntity
import dev.rallypulse.capture.domain.extraction.EventGroup
import dev.rallypulse.capture.domain.extraction.EventGroups
import dev.rallypulse.capture.domain.extraction.IntentType
import dev.rallypulse.capture.domain.schedule.SlotRoster

/** Feed filter pills (mock 2026-12-08 "Vos messages"). */
private enum class FeedFilter { ALL, NON_EXTRACTED, ENGAGED, PLAYING, OTHER }

/** Per-message event tallies for the feed (mock: "1 events" badge + filters). */
data class MessageEvents(
    val total: Int,
    val engaged: Int,
    val playing: Int,
    val other: Int,
)

/**
 * Join extracted events onto messages (pure, testable). REJECTED events never
 * count (PRD §7.5 — same rule as SlotRoster).
 */
fun countEventsPerMessage(events: List<EventWithSource>): Map<Long, MessageEvents> {
    val map = HashMap<Long, MessageEvents>()
    for (e in events) {
        if (e.event.humanStatus == SlotRoster.STATUS_REJECTED) continue // PRD §7.5
        val intent = IntentType.entries.firstOrNull { it.name == e.event.intent }
        val group = if (intent != null) EventGroups.of(intent) else EventGroup.OTHER
        // Plain accumulation, no groupingBy: its inlined lambda crashes this
        // toolchain's Kotlin incremental compiler ("Couldn't load KotlinClass"
        // on the generated class, 2026-12-08 — hit twice).
        val prev = map[e.event.messageId] ?: MessageEvents(0, 0, 0, 0)
        map[e.event.messageId] = when (group) {
            EventGroup.ENGAGED -> prev.copy(total = prev.total + 1, engaged = prev.engaged + 1)
            EventGroup.PLAYING -> prev.copy(total = prev.total + 1, playing = prev.playing + 1)
            EventGroup.CLOSED -> prev.copy(total = prev.total + 1, other = prev.other + 1)
            EventGroup.OTHER -> prev.copy(total = prev.total + 1, other = prev.other + 1)
        }
    }
    return map
}

/**
 * Activity feed, mock design (2026-12-08): header + gear nav, health banner,
 * stats chips ("N événements · M messages"), search field, filter pills
 * (Tous / Événements non extraits / Engagés / Envie de jouer / Autres),
 * message cards each carrying an "N évt." badge.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ActivityScreen(
    vm: AppViewModel,
    nav: NavTo,
) {
    val state by vm.state.collectAsState()
    val health by vm.health.collectAsState()
    val events by vm.extractedEvents.collectAsState()
    val perMessage = remember(events) { countEventsPerMessage(events) }

    var query by remember { mutableStateOf("") }
    var filters by remember { mutableStateOf(setOf(FeedFilter.ALL)) }

    MaterialTheme(typography = compactTypography()) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                NavHeader(stringResource(R.string.feed_title), nav, AppPage.FEED)
                HealthBanner(health)

                // Stats chips (mock: "127 events  12 messages")
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    StatChip(stringResource(R.string.feed_stat_events, perMessage.values.sumOf { it.total }))
                    StatChip(stringResource(R.string.feed_stat_messages, state.messages.size))
                }

                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text(stringResource(R.string.feed_search), style = MaterialTheme.typography.bodySmall) },
                    leadingIcon = { Icon(Icons.Filled.Search, null, modifier = Modifier.size(18.dp)) },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.fillMaxWidth(),
                )

                // Filter pills (mock: wrap to a second line — FlowRow, 2026-12-08)
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    FeedFilter.entries.forEach { f ->
                        val sel = filters.contains(f)
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = if (sel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier.clickable {
                                filters = when (f) {
                                    // "Tous" is exclusive; any other pill is multi-select.
                                    FeedFilter.ALL -> setOf(FeedFilter.ALL)
                                    else -> {
                                        val base = if (filters == setOf(FeedFilter.ALL)) emptySet() else filters
                                        (if (sel) base - f else base + f).ifEmpty { setOf(FeedFilter.ALL) }
                                    }
                                }
                            },
                        ) {
                            Text(
                                stringResource(f.labelRes()),
                                style = MaterialTheme.typography.labelSmall,
                                color = if (sel) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                maxLines = 1,
                            )
                        }
                    }
                }

                FeedList(
                    messages = state.messages.filter { m ->
                        val q = query.trim().lowercase()
                        (q.isEmpty() ||
                            m.text.lowercase().contains(q) ||
                            (m.senderDisplayName?.lowercase()?.contains(q) == true)) &&
                            matches(filters, perMessage[m.id])
                    },
                    counts = perMessage,
                    groups = state.groups,
                    formatStamp = vm::formatStamp,
                )
            }
        }
    }
}

private fun FeedFilter.labelRes(): Int = when (this) {
    FeedFilter.ALL -> R.string.feed_pill_all
    FeedFilter.NON_EXTRACTED -> R.string.feed_pill_non_extracted
    FeedFilter.ENGAGED -> R.string.feed_pill_engaged
    FeedFilter.PLAYING -> R.string.feed_pill_playing
    FeedFilter.OTHER -> R.string.feed_pill_other
}

/** Pill filter semantics: ALL passes everything; selected groups are an OR. */
private fun matches(filters: Set<FeedFilter>, ev: MessageEvents?): Boolean = when {
    filters.contains(FeedFilter.ALL) -> true
    ev == null || ev.total == 0 -> filters.contains(FeedFilter.NON_EXTRACTED)
    else -> (ev.engaged > 0 && filters.contains(FeedFilter.ENGAGED)) ||
        (ev.playing > 0 && filters.contains(FeedFilter.PLAYING)) ||
        (ev.other > 0 && filters.contains(FeedFilter.OTHER))
}

@Composable
private fun StatChip(text: String) {
    Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.secondaryContainer) {
        Text(
            text,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
        )
    }
}

@Composable
fun HealthBanner(health: CaptureHealth) {
    val (label, container, content) = when (health.state) {
        CaptureState.HEALTHY -> Triple(
            stringResource(R.string.health_healthy) +
                (health.minutesSinceLastNotification?.let { "  ·  dernier flux il y a ${it} min" } ?: ""),
            MaterialTheme.colorScheme.secondaryContainer,
            MaterialTheme.colorScheme.onSecondaryContainer,
        )
        CaptureState.STALLED -> Triple(
            stringResource(R.string.health_stalled),
            MaterialTheme.colorScheme.tertiaryContainer,
            MaterialTheme.colorScheme.onTertiaryContainer,
        )
        CaptureState.SILENT -> Triple(
            stringResource(R.string.health_silent),
            MaterialTheme.colorScheme.tertiaryContainer,
            MaterialTheme.colorScheme.onTertiaryContainer,
        )
        CaptureState.LISTENER_UNBOUND -> Triple(
            stringResource(R.string.health_unbound),
            MaterialTheme.colorScheme.errorContainer,
            MaterialTheme.colorScheme.onErrorContainer,
        )
        CaptureState.NO_PERMISSION -> Triple(
            stringResource(R.string.health_no_permission),
            MaterialTheme.colorScheme.errorContainer,
            MaterialTheme.colorScheme.onErrorContainer,
        )
    }
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = container),
    ) {
        Column(Modifier.padding(10.dp)) {
            Text(label, fontWeight = FontWeight.Bold, color = content)
            Text(
                "${health.messageCount} message(s) capturé(s)  ·  capture à meilleure effort — une absence observée ne prouve rien",
                style = MaterialTheme.typography.bodySmall,
                color = content,
            )
        }
    }
}

@Composable
private fun FeedList(
    messages: List<MessageEntity>,
    counts: Map<Long, MessageEvents>,
    groups: List<SourceGroupEntity>,
    formatStamp: (Long) -> String,
) {
    if (messages.isEmpty()) {
        Text(
            stringResource(R.string.feed_empty),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    val groupNames = groups.associate { it.id to it.displayName }
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        items(messages, key = { it.id }) { m ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            m.senderDisplayName ?: "—",
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                        )
                        // Mock: green "N évt." badge on the right of the card head.
                        val n = counts[m.id]?.total ?: 0
                        Text(
                            groupNames[m.groupId] ?: "groupe non associé",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (n > 0) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = FeedBadgeGreen,
                                modifier = Modifier.padding(start = 6.dp),
                            ) {
                                Text(
                                    stringResource(R.string.feed_badge_events, n),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.Black,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                )
                            }
                        }
                    }
                    Text(m.text, style = MaterialTheme.typography.bodyMedium, maxLines = 3)
                    m.messageTimestampMs?.let { ts ->
                        Text(
                            formatStamp(ts) + if (m.timestampIsFallback) "  ·  date ≈ (résumé)" else "",
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

private val FeedBadgeGreen = Color(0xFFA5D6A7)  // mock's badge green (light)
