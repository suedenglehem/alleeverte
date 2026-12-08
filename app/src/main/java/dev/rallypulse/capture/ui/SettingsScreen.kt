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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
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
    onBack: () -> Unit,
    onOpenDiagnostics: () -> Unit = {},
    onOpenExtraction: () -> Unit = {},
    onOpenMembers: () -> Unit = {},
) {
    val state by vm.state.collectAsState()
    var newGroup by remember { mutableStateOf("") }

    Surface(Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(stringResource(R.string.settings_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(stringResource(R.string.settings_groups_intro), style = MaterialTheme.typography.bodySmall)

            state.groups.forEach { group ->
                GroupCard(group, vm)
            }

            OutlinedTextField(
                value = newGroup,
                onValueChange = { newGroup = it },
                label = { Text(stringResource(R.string.settings_add_group_hint)) },
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { vm.addGroup(newGroup.trim(), "ATTENDANCE").also { newGroup = "" } },
                    enabled = newGroup.isNotBlank(),
                ) { Text(stringResource(R.string.settings_add_group_role_attendance)) }
                Button(
                    onClick = { vm.addGroup(newGroup.trim(), "ANNOUNCEMENTS").also { newGroup = "" } },
                    enabled = newGroup.isNotBlank(),
                ) { Text(stringResource(R.string.settings_add_group_role_announcements)) }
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
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = onOpenExtraction,
                    modifier = Modifier.weight(1f),
                ) { Text(stringResource(R.string.extract_title)) }
                OutlinedButton(
                    onClick = onOpenMembers,
                    modifier = Modifier.weight(1f),
                ) { Text("Membres") }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = onOpenDiagnostics,
                    modifier = Modifier.weight(1f),
                ) { Text(stringResource(R.string.diag_title)) }
                OutlinedButton(
                    onClick = onBack,
                    modifier = Modifier.weight(1f),
                ) { Text(stringResource(R.string.onboarding_back)) }
            }
        }
    }
}

@Composable
private fun GroupCard(group: SourceGroupEntity, vm: AppViewModel) {
    var name by remember(group.id, group.displayName) { mutableStateOf(group.displayName) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text(stringResource(R.string.settings_group_name)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    if (group.role == "ATTENDANCE")
                        stringResource(R.string.onboarding_groups_role_attendance)
                    else
                        stringResource(R.string.onboarding_groups_role_announcements),
                    style = MaterialTheme.typography.bodySmall,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            vm.toggleGroupRole(group.id, group.role)
                        },
                    ) { Text(stringResource(R.string.settings_switch_role)) }
                    Switch(
                        checked = group.enabled,
                        onCheckedChange = { vm.setGroupEnabled(group.id, it) },
                    )
                }
            }
            if (name.trim() != group.displayName && name.isNotBlank()) {
                OutlinedButton(
                    onClick = { vm.renameGroup(group.id, name.trim()) },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(R.string.settings_save_name)) }
            }
        }
    }
}
