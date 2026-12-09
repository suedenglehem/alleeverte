package dev.rallypulse.capture

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.rallypulse.capture.ui.ActivityScreen
import dev.rallypulse.capture.ui.AppViewModel
import dev.rallypulse.capture.ui.DiagnosticsScreen
import dev.rallypulse.capture.ui.ExtractionScreen
import dev.rallypulse.capture.ui.MembersScreen
import dev.rallypulse.capture.ui.ScheduleScreen
import dev.rallypulse.capture.ui.SettingsScreen
import dev.rallypulse.capture.ui.onboarding.OnboardingScreen
import dev.rallypulse.capture.util.LocalNotifier

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleTrigger(intent)
        setContent {
            MaterialTheme {
                RootScreen()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleTrigger(intent)
    }

    override fun onResume() {
        super.onResume()
        // Live grant re-check (PRD 5.2: verify, don't assume).
        runCatching { CaptureHealthMonitorRefresh.refresh(this) }
    }

    /**
     * Automation hook (kept from Phase 0): fires a synthetic notification so
     * capture runs stay reproducible from adb without touching the phone.
     * `adb shell am start -n dev.rallypulse.capture/.MainActivity --es trigger plain|messaging|bundle|long`
     */
    private fun handleTrigger(intent: Intent?) {
        val trigger = intent?.getStringExtra("trigger") ?: return
        when (trigger) {
            "plain" -> LocalNotifier.postPlain(
                this, "Club Ping (test)", "Pierre: je viens ce soir vers 19h.",
            )
            "messaging" -> LocalNotifier.postMessagingStyle(
                this, "Club Ping — test",
                listOf(
                    Triple("Pierre", "je serai là demain à 18h", System.currentTimeMillis()),
                    Triple("Marie", "moi pas avant 20h", System.currentTimeMillis()),
                ),
            )
            "bundle" -> LocalNotifier.postBundle(this)
            "long" -> LocalNotifier.postLongMessage(this)
        }
        intent.removeExtra("trigger")
    }
}

/** Routes: onboarding until finished, then feed; diagnostics and settings are sub-routes. */
@Composable
fun RootScreen(vm: AppViewModel = viewModel()) {
    val state by vm.state.collectAsState()
    var showDiagnostics by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var showExtraction by remember { mutableStateOf(false) }
    var showMembers by remember { mutableStateOf(false) }
    // Planning is the home screen (user decision 2026-12-08): open at launch,
    // the feed stays reachable via "Retour au flux" / "Planning" buttons.
    var showSchedule by remember { mutableStateOf(true) }

    when {
        showDiagnostics -> DiagnosticsScreen(vm, onBack = { showDiagnostics = false })
        showExtraction -> ExtractionScreen(vm, onBack = { showExtraction = false })
        showMembers -> MembersScreen(vm, onBack = { showMembers = false })
        showSettings -> SettingsScreen(
            vm,
            onBack = { showSettings = false },
            onOpenDiagnostics = { showDiagnostics = true },
            onOpenExtraction = { showExtraction = true },
            onOpenMembers = { showMembers = true },
        )
        showSchedule -> ScheduleScreen(vm, onBack = { showSchedule = false })
        !state.onboarded -> OnboardingScreen(vm)
        else -> ActivityScreen(
            vm,
            onOpenSettings = { showSettings = true },
            onOpenSchedule = { showSchedule = true },
        )
    }
}

private object CaptureHealthMonitorRefresh {
    fun refresh(context: android.content.Context) {
        dev.rallypulse.capture.capture.CaptureHealthMonitor.get(context).refreshPermission()
    }
}
