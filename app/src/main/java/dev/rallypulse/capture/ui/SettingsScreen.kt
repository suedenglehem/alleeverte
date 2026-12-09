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
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.rallypulse.capture.BuildConfig
import dev.rallypulse.capture.R
import dev.rallypulse.capture.data.db.SourceGroupEntity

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
                Text(
                    stringResource(R.string.settings_slot, vm.slotMinutes),
                    style = MaterialTheme.typography.bodySmall,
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

                // Version stamp (user 2026-12-09): centered small caps under the
                // diagnostic button. "AVTT B <commit>" for the baked-model APK,
                // "AVTT D <commit>" for the download variant. True TextCase.SmallCaps
                // needs Compose UI 1.7 (BOM pinned at 2024.02 — AGP 8.2.2 ceiling),
                // so the look is rendered uppercase at small size.
                Text(
                    "AVTT ${BuildConfig.BUILD_VARIANT} ${BuildConfig.GIT_COMMIT}".uppercase(),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = FontFamily.Monospace,
                        letterSpacing = 1.sp,
                    ),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun GroupCard(group: SourceGroupEntity, vm: AppViewModel) {
    var name by remember(group.id, group.displayName) { mutableStateOf(group.displayName) }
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
