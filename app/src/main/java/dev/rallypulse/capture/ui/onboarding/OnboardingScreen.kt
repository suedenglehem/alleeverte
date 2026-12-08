package dev.rallypulse.capture.ui.onboarding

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
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.rallypulse.capture.R
import dev.rallypulse.capture.data.db.ObservedTitle
import dev.rallypulse.capture.data.db.SourceGroupEntity
import dev.rallypulse.capture.ui.AppViewModel

/**
 * Onboarding (PRD 5.1/5.2/5.3): welcome with the honest capture disclosure →
 * notification-access authorization with live verification → group
 * identification from observed notification titles → EMUI launch-exemption
 * guidance. "Terminer" is gated on: permission granted AND ≥1 configured group.
 */
@Composable
fun OnboardingScreen(vm: AppViewModel) {
    val state by vm.state.collectAsState()
    var step by remember { mutableIntStateOf(0) }
    val canFinish = state.permissionGranted && state.groups.isNotEmpty()

    Surface(Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (step) {
                0 -> WelcomeStep(onContinue = { step = 1 })
                1 -> PermissionStep(vm, permissionGranted = state.permissionGranted, onContinue = { step = 2 })
                2 -> GroupDiscoveryStep(
                    vm = vm,
                    titles = state.observedTitles,
                    groups = state.groups,
                    onBack = { step = 1 },
                    onDone = { step = 3 },
                )
                3 -> EmuiGuidanceStep(
                    canFinish = canFinish,
                    onBack = { step = 2 },
                    onFinish = { vm.finishOnboarding() },
                )
            }
        }
    }
}

@Composable
private fun StepTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
}

@Composable
private fun StepBody(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium)
}

@Composable
private fun WelcomeStep(onContinue: () -> Unit) {
    StepTitle(stringResource(R.string.onboarding_welcome_title))
    StepBody(stringResource(R.string.onboarding_welcome_body))
    Button(onClick = onContinue, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.onboarding_continue))
    }
}

@Composable
private fun PermissionStep(vm: AppViewModel, permissionGranted: Boolean, onContinue: () -> Unit) {
    StepTitle(stringResource(R.string.onboarding_perm_title))
    StepBody(stringResource(R.string.onboarding_perm_body))
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (permissionGranted)
                MaterialTheme.colorScheme.secondaryContainer
            else MaterialTheme.colorScheme.errorContainer,
        ),
    ) {
        Text(
            text = stringResource(
                if (permissionGranted) R.string.onboarding_perm_verified
                else R.string.onboarding_perm_missing,
            ),
            modifier = Modifier.padding(10.dp),
            fontWeight = FontWeight.Bold,
        )
    }
    Button(
        onClick = { vm.openNotificationAccessSettings() },
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(stringResource(R.string.onboarding_perm_button))
    }
    Spacer(Modifier.height(4.dp))
    OutlinedButton(
        onClick = { vm.refreshPermission() },
        modifier = Modifier.fillMaxWidth(),
    ) { Text(stringResource(R.string.onboarding_perm_recheck)) }
    Button(
        onClick = onContinue,
        enabled = permissionGranted,
        modifier = Modifier.fillMaxWidth(),
    ) { Text(stringResource(R.string.onboarding_continue)) }
}

@Composable
private fun GroupDiscoveryStep(
    vm: AppViewModel,
    titles: List<ObservedTitle>,
    groups: List<SourceGroupEntity>,
    onBack: () -> Unit,
    onDone: () -> Unit,
) {
    StepTitle(stringResource(R.string.onboarding_groups_title))
    StepBody(stringResource(R.string.onboarding_groups_body))
    if (titles.isEmpty()) {
        Text(
            stringResource(R.string.onboarding_groups_empty),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    titles.filter { t -> groups.none { it.matchKey == t.titleKey } }.forEach { title ->
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(10.dp)) {
                Text(title.titleRaw, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { vm.addGroup(title.titleRaw, "ATTENDANCE") }) {
                        Text(stringResource(R.string.onboarding_groups_role_attendance))
                    }
                    OutlinedButton(onClick = { vm.addGroup(title.titleRaw, "ANNOUNCEMENTS") }) {
                        Text(stringResource(R.string.onboarding_groups_role_announcements))
                    }
                }
            }
        }
    }
    if (groups.isNotEmpty()) {
        Text(
            "Groupes configurés : ${groups.joinToString { it.displayName }}",
            style = MaterialTheme.typography.bodySmall,
        )
        Button(onClick = onDone, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.onboarding_continue))
        }
    }
    OutlinedButton(onClick = onBack, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.onboarding_back))
    }
}

@Composable
private fun EmuiGuidanceStep(
    canFinish: Boolean,
    onBack: () -> Unit,
    onFinish: () -> Unit,
) {
    StepTitle(stringResource(R.string.onboarding_emui_title))
    StepBody(stringResource(R.string.onboarding_emui_body))
    Button(
        onClick = onFinish,
        enabled = canFinish,
        modifier = Modifier.fillMaxWidth(),
    ) { Text(stringResource(R.string.onboarding_finish)) }
    OutlinedButton(onClick = onBack, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.onboarding_back))
    }
}
