package dev.rallypulse.capture.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.rallypulse.capture.BuildConfig
import dev.rallypulse.capture.R
import dev.rallypulse.capture.data.db.SourceGroupEntity
import kotlinx.coroutines.delay

/** "il y a N min" (user 2026-12-09): last LLM run age; 0 = jamais. */
private fun lastRunLabel(lastRunMs: Long, nowMs: Long): String {
    if (lastRunMs <= 0L) return "Dernier run LLM : jamais"
    val mins = ((nowMs - lastRunMs) / 60_000L).coerceAtLeast(0L)
    return if (mins < 1) "Dernier run LLM : à l'instant"
    else "Dernier run LLM : il y a $mins min"
}

private fun clockLabel(atMs: Long, nowMs: Long): String {
    val deltaMin = ((atMs - nowMs) / 60_000L).coerceAtLeast(0L)
    val hm = java.time.LocalDateTime.ofInstant(
        java.time.Instant.ofEpochMilli(atMs), java.time.ZoneId.systemDefault(),
    ).format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))
    return "$hm (dans ${deltaMin} min)"
}

/**
 * Settings (user requirement 2026-12-07): the two club group presets are
 * fully redefinable — rename, role, enable/disable — plus manual group entry.
 * Nothing hard-coded: presets are seeds, not constants.
 */
@Composable
fun SettingsScreen(
    vm: AppViewModel,
    nav: NavTo,
    onOpenDiagnostics: () -> Unit = {},
    onOpenExtraction: () -> Unit = {},
    onOpenMembers: () -> Unit = {},
) {
    val state by vm.state.collectAsState()
    var newGroup by remember { mutableStateOf("") }
    var confirmStopApp by remember { mutableStateOf(false) }

    // Compact P30 scale (user 2026-12-08: content didn't fit the screen width).
    MaterialTheme(typography = compactTypography()) {
        Surface(Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // Header: title + the ⋮ nav menu (the "Retour" button at the
                // bottom of the page is gone — navigation lives in the menu).
                NavHeader(stringResource(R.string.settings_title), nav, AppPage.SETTINGS)
                Text(stringResource(R.string.settings_groups_intro), style = MaterialTheme.typography.bodySmall)

                state.groups.forEach { group ->
                    GroupCard(group, vm)
                }

                OutlinedTextField(
                    value = newGroup,
                    onValueChange = { newGroup = it },
                    label = { Text(stringResource(R.string.settings_add_group_hint), style = MaterialTheme.typography.bodySmall) },
                    textStyle = MaterialTheme.typography.bodyMedium,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                // Weighted so the two buttons split the width instead of
                // overflowing the P30 screen.
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Button(
                        onClick = { vm.addGroup(newGroup.trim(), "ATTENDANCE").also { newGroup = "" } },
                        enabled = newGroup.isNotBlank(),
                        contentPadding = smallButtonPadding(),
                        modifier = Modifier.weight(1f),
                    ) { Text(stringResource(R.string.settings_add_group_role_attendance), style = MaterialTheme.typography.labelMedium) }
                    Button(
                        onClick = { vm.addGroup(newGroup.trim(), "ANNOUNCEMENTS").also { newGroup = "" } },
                        enabled = newGroup.isNotBlank(),
                        contentPadding = smallButtonPadding(),
                        modifier = Modifier.weight(1f),
                    ) { Text(stringResource(R.string.settings_add_group_role_announcements), style = MaterialTheme.typography.labelMedium) }
                }

                Text(
                    stringResource(R.string.settings_timezone, vm.timezoneId),
                    style = MaterialTheme.typography.bodySmall,
                )

                // LAN debug API moved (user 2026-12-12) to the external-API
                // configuration tab, under "Tester l'API" — "ça peut effrayer
                // les paranoïaques, planque-le un peu".

                // "Créneau : N minutes" removed (user 2026-12-09): prefs.slotMinutes
                // was displayed here but consumed by nothing — the Planning grid
                // uses the schedule's own slotMinutes (schedule_2026_2027.json).
                // Dead display, dead string.

                // Periodic auto-extraction (user 2026-12-09): every N minutes
                // (5..60, default 15) the app compares the message count with the
                // previous tick and runs the LLM only if it changed. The last-run
                // line updates live while this page is open.
                val period by vm.llmPeriodMinutes.collectAsState()
                val lastRun by vm.lastLlmRunMs.collectAsState()
                var nowTick by remember { mutableStateOf(System.currentTimeMillis()) }
                LaunchedEffect(Unit) {
                    while (true) {
                        nowTick = System.currentTimeMillis()
                        delay(30_000)
                    }
                }
                Text(
                    stringResource(R.string.settings_llm_period, period),
                    style = MaterialTheme.typography.bodySmall,
                )
                Slider(
                    value = period.toFloat(),
                    onValueChange = { vm.setLlmPeriodMinutes(it.toInt()) },
                    valueRange = 5f..60f,
                    steps = 10,
                )
                // ONE Text, not two adjacent ones: this toolchain's Compose merges
                // adjacent text composables into a single semantics node, the
                // merged one is never drawn, and its layout space stays as a huge
                // blank band above the buttons (user 2026-12-09 — the "20 empty
                // lines" in Parameters). Single Text = no adjacency = no ghost gap.
                Text(
                    stringResource(R.string.settings_llm_period_range) + " · " +
                        lastRunLabel(lastRun, nowTick),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                // Watchdog (user 2026-12-15: "capture of messages stops without
                // any reason! is there any way to restart app periodically?"):
                // an alarm every N minutes re-arms capture (keep-alive service +
                // listener rebind) and raises the UI when allowed. Same slider
                // period as the analysis — one heartbeat for both.
                val watchdogOn by vm.watchdogEnabled.collectAsState()
                val watchdogNext by vm.watchdogNextMs.collectAsState()
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        stringResource(R.string.settings_watchdog),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f),
                    )
                    Switch(
                        checked = watchdogOn,
                        onCheckedChange = { vm.setWatchdogEnabled(it) },
                        modifier = Modifier.scale(0.9f),
                    )
                }
                Text(
                    stringResource(R.string.settings_watchdog_note, period) + " · " +
                        if (watchdogNext > 0) stringResource(R.string.settings_watchdog_next, clockLabel(watchdogNext, nowTick))
                        else stringResource(R.string.settings_watchdog_next_none) +
                            if (watchdogOn && vm.watchdogExactBlocked()) " · " +
                                stringResource(R.string.settings_watchdog_exact_blocked) else "",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                // Two rows of two: four buttons in one Row overflowed the P30 width
                // and crushed "Diagnostic"/"Retour" into empty slivers (2026-12-08).
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    OutlinedButton(
                        onClick = onOpenExtraction,
                        contentPadding = smallButtonPadding(),
                        modifier = Modifier.weight(1f),
                    ) { Text(stringResource(R.string.extract_title), style = MaterialTheme.typography.labelMedium, maxLines = 1) }
                    OutlinedButton(
                        onClick = onOpenMembers,
                        contentPadding = smallButtonPadding(),
                        modifier = Modifier.weight(1f),
                    ) { Text("Membres", style = MaterialTheme.typography.labelMedium, maxLines = 1) }
                }
                OutlinedButton(
                    onClick = onOpenDiagnostics,
                    contentPadding = smallButtonPadding(),
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(R.string.diag_title), style = MaterialTheme.typography.labelMedium, maxLines = 1) }

                // Stop the app entirely (user 2027-01-01): cancel the watchdog
                // alarm chain + keeper job and kill the process; an explicit
                // reopen revives it. Confirmed — an accidental tap would
                // silently kill capture.
                OutlinedButton(
                    onClick = { confirmStopApp = true },
                    contentPadding = smallButtonPadding(),
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(R.string.settings_stop_app), style = MaterialTheme.typography.labelMedium, maxLines = 1) }

                if (confirmStopApp) {
                    androidx.compose.material3.AlertDialog(
                        onDismissRequest = { confirmStopApp = false },
                        title = { Text(stringResource(R.string.settings_stop_app_confirm_title)) },
                        text = { Text(stringResource(R.string.settings_stop_app_confirm_text), style = MaterialTheme.typography.bodyMedium) },
                        confirmButton = {
                            androidx.compose.material3.TextButton(onClick = { vm.stopApp() }) {
                                Text(stringResource(R.string.settings_stop_app))
                            }
                        },
                        dismissButton = {
                            androidx.compose.material3.TextButton(onClick = { confirmStopApp = false }) {
                                Text(stringResource(R.string.settings_stop_app_cancel))
                            }
                        },
                    )
                }

                // Version stamp under the diagnostic button too, on the user's
                // explicit ask (2026-12-09): "avtt b 112233" = variant + commit.
                Text(
                    "avtt ${BuildConfig.BUILD_VARIANT.lowercase()} ${BuildConfig.GIT_COMMIT}",
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = TextAlign.Center,
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                // Version stamp moved to the "À propos" page (user 2026-12-09).
            }
        }
    }
}

@Composable
private fun GroupCard(group: SourceGroupEntity, vm: AppViewModel) {    var name by remember(group.id, group.displayName) { mutableStateOf(group.displayName) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text(stringResource(R.string.settings_group_name), style = MaterialTheme.typography.bodySmall) },
                textStyle = MaterialTheme.typography.bodyMedium,
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    if (group.role == "ATTENDANCE")
                        stringResource(R.string.onboarding_groups_role_attendance)
                    else
                        stringResource(R.string.onboarding_groups_role_announcements),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedButton(
                        onClick = {
                            vm.toggleGroupRole(group.id, group.role)
                        },
                        contentPadding = smallButtonPadding(),
                    ) { Text(stringResource(R.string.settings_switch_role), style = MaterialTheme.typography.labelMedium) }
                    Switch(
                        checked = group.enabled,
                        onCheckedChange = { vm.setGroupEnabled(group.id, it) },
                        modifier = Modifier.scale(0.8f),
                    )
                }
            }
            if (name.trim() != group.displayName && name.isNotBlank()) {
                OutlinedButton(
                    onClick = { vm.renameGroup(group.id, name.trim()) },
                    contentPadding = smallButtonPadding(),
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(R.string.settings_save_name), style = MaterialTheme.typography.labelMedium) }
            }
        }
    }
}
