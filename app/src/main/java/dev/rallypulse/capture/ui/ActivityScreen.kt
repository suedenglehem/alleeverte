package dev.rallypulse.capture.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.rallypulse.capture.R
import dev.rallypulse.capture.capture.CaptureHealth
import dev.rallypulse.capture.capture.CaptureState
import dev.rallypulse.capture.data.db.MessageEntity
import dev.rallypulse.capture.data.db.SourceGroupEntity

/**
 * Activity feed (PRD 9.2/9.5): health banner on top, captured messages below.
 * The banner never reads "all good" — HEALTHY means "capture active, last
 * notification observed X ago", degraded states are explicit questions.
 * Header is minimal by user request (2026-12-08): no title label, two centered
 * buttons (Planning, Paramètres); diagnostics moved into Paramètres.
 */
@Composable
fun ActivityScreen(
    vm: AppViewModel,
    onOpenSettings: () -> Unit,
    onOpenSchedule: () -> Unit,
) {
    val state by vm.state.collectAsState()
    val health by vm.health.collectAsState()

    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            HealthBanner(health)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            ) {
                OutlinedButton(onClick = onOpenSchedule) { Text(stringResource(R.string.schedule_title)) }
                OutlinedButton(onClick = onOpenSettings) { Text(stringResource(R.string.settings_title)) }
            }
            FeedList(
                messages = state.messages,
                groups = state.groups,
                formatStamp = vm::formatStamp,
            )
        }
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
                    ) {
                        Text(
                            m.senderDisplayName ?: "—",
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                        )
                        Text(
                            groupNames[m.groupId] ?: "groupe non associé",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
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

