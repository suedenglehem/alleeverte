package dev.rallypulse.capture

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.rallypulse.capture.ui.ActivityScreen
import dev.rallypulse.capture.ui.AppPage
import dev.rallypulse.capture.ui.AppViewModel
import dev.rallypulse.capture.ui.NavTo
import dev.rallypulse.capture.ui.DiagnosticsScreen
import dev.rallypulse.capture.ui.AboutScreen
import dev.rallypulse.capture.ui.ExtractionScreen
import dev.rallypulse.capture.ui.MembersScreen
import dev.rallypulse.capture.ui.ModelDeliveryDialog
import dev.rallypulse.capture.ui.ScheduleScreen
import dev.rallypulse.capture.ui.SettingsScreen
import dev.rallypulse.capture.ui.onboarding.OnboardingScreen
import dev.rallypulse.capture.util.LocalNotifier

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Explicit reopen = the user wants the app again: clear the stop
        // flag, then the re-arm happens in AppViewModel.init. (Process
        // restarts wake RallyPulseApp instead and see the flag.)
        runCatching { dev.rallypulse.capture.data.prefs.OnboardingStore(this).appStopped = false }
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

/**
 * Routes (user decision 2026-12-08, menu redesign): one page enum driven by
 * the top-right ⋮ menu (Planning / Messages / Paramètres, + "Retour" on
 * sub-pages). Onboarding runs until finished; diagnostics, Configuration LLM
 * and Membres are sub-pages reached from Paramètres.
 */
@Composable
fun RootScreen(vm: AppViewModel = viewModel()) {
    // UI heartbeat for the background extraction engine (2026-12-13): stamped
    // on every composition, so the engine knows a UI is alive and leaves the
    // periodic cycle to the ViewModel ticker.
    AppRuntime.touchUi()
    val state by vm.state.collectAsState()
    // Dialog dismissal must recompose RootScreen: prefs (litertAsked) are not
    // observable, so the VM mirrors "dialog done this session" in a StateFlow
    // (fix 2026-12-09: "Fermer" did nothing, dialog stayed open forever).
    val modelDialogDone by vm.modelDialogDone.collectAsState()
    val captureSuspended by vm.captureSuspended.collectAsState()
    var page by remember { mutableStateOf(AppPage.PLANNING) }
    var showDiagnostics by remember { mutableStateOf(false) }
    var showExtraction by remember { mutableStateOf(false) }
    var showMembers by remember { mutableStateOf(false) }
    // "suspendre" (user 2026-12-11): while capture is suspended, LAUNCHING the
    // app first shows the "capture des messages est arrêtée" warning — with a
    // button to resume capture and one to ignore and go on to the Planning.
    var pausedAck by remember { mutableStateOf(false) }
    val showPausedWarning = captureSuspended && !pausedAck && state.onboarded
    // Menu navigation leaves any sub-page (Diagnostic/LLM/Membres) too.
    val nav: NavTo = { p ->
        showDiagnostics = false
        showExtraction = false
        showMembers = false
        page = p
    }

    Box(Modifier.fillMaxSize()) {
        when {
            showDiagnostics -> DiagnosticsScreen(vm, nav, onBack = { showDiagnostics = false })
            showExtraction -> ExtractionScreen(vm, nav, onBack = { showExtraction = false })
            showMembers -> MembersScreen(vm, nav, onBack = { showMembers = false })
            // Onboarding first (fix 2026-12-08): it sat after the Planning branch,
            // so a fresh unonboarded install landed on empty Planning and the
            // OnboardingScreen was unreachable.
            !state.onboarded -> OnboardingScreen(vm)
            // First launch with LiteRT default and no model on device → ask about
            // the model (download / baked install), per the user's 2026-12-08 spec.
            vm.shouldAskModelSetup() && !modelDialogDone -> Box(Modifier.fillMaxSize()) {
                when (page) {
                    AppPage.SETTINGS -> SettingsScreen(
                        vm,
                        nav,
                        onOpenDiagnostics = { showDiagnostics = true },
                        onOpenExtraction = { showExtraction = true },
                        onOpenMembers = { showMembers = true },
                    )
                    AppPage.PLANNING -> ScheduleScreen(vm, nav)
                    AppPage.ABOUT -> AboutScreen(nav)
                    else -> ActivityScreen(vm, nav)
                }
                ModelDeliveryDialog(vm, onDismiss = { vm.markModelAsked() })
            }
            page == AppPage.SETTINGS -> SettingsScreen(
                vm,
                nav,
                onOpenDiagnostics = { showDiagnostics = true },
                onOpenExtraction = { showExtraction = true },
                onOpenMembers = { showMembers = true },
            )
            page == AppPage.PLANNING -> ScheduleScreen(vm, nav)
            page == AppPage.ABOUT -> AboutScreen(nav)
            else -> ActivityScreen(vm, nav)
        }

        if (showPausedWarning) {
            AlertDialog(
                onDismissRequest = { pausedAck = true },
                title = { Text(stringResource(R.string.capture_paused_title)) },
                text = { Text(stringResource(R.string.capture_paused_text), style = MaterialTheme.typography.bodyMedium) },
                confirmButton = {
                    TextButton(onClick = { vm.setCaptureSuspended(false); pausedAck = true }) {
                        Text(stringResource(R.string.capture_paused_resume))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { pausedAck = true }) {
                        Text(stringResource(R.string.capture_paused_ignore))
                    }
                },
            )
        }
    }
}

private object CaptureHealthMonitorRefresh {
    fun refresh(context: android.content.Context) {
        dev.rallypulse.capture.capture.CaptureHealthMonitor.get(context).refreshPermission()
    }
}
