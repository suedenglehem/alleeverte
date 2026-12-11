package dev.rallypulse.capture.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import dev.rallypulse.capture.R

/**
 * First-run model delivery (user 2026-12-08):
 *  - LiteRT-LM is the default backend; on first launch with no model on the
 *    device the app ASKS before downloading the 1.7 Go bundle ("is it ok to
 *    download the model?"). OK = download, progress in this dialog, then the
 *    app fires (dialog closes once the model is loaded — user: "you will
 *    download it and next fire the app").
 *  - Decline = app fires, asked once, never nagged.
 *  - Download failure: app fires anyway, the dialog text points to
 *    Paramètres → Configuration LLM.
 *  - The "AVTT complet" APK ships Qwen3 baked in the assets: no network, the
 *    dialog just installs it (user: "use that prebaked qwen without any
 *    downloads on first use").
 */
@Composable
fun ModelDeliveryDialog(vm: AppViewModel, onDismiss: () -> Unit) {
    val baked = vm.hasBakedModel
    val progress by vm.litertDownload.collectAsState()
    val status by vm.extractionStatus.collectAsState()
    val busy by vm.extractionBusy.collectAsState()
    val loaded by vm.litertLoadedModel.collectAsState()
    var started by remember { mutableStateOf(false) }
    // Install guards (user 2026-12-11): < 4 Go free disk or < 6 Go RAM → the
    // app shows the error and does NOT install/download the model.
    val blocked = vm.modelBlockedMsg()

    // "next fire the app": once the model is loaded the dialog closes itself.
    LaunchedEffect(loaded) { if (loaded != null) onDismiss() }

    Dialog(onDismissRequest = { if (!busy) onDismiss() }) {
        Surface(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    stringResource(R.string.model_ask_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                if (blocked != null) {
                    Text(
                        blocked,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                } else {
                    Text(
                        stringResource(if (baked) R.string.model_ask_body_baked else R.string.model_ask_body),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                progress?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
                }
                status?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                if (blocked != null) {
                    OutlinedButton(
                        onClick = onDismiss,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(stringResource(R.string.model_action_close)) }
                } else if (!started) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                started = true
                                vm.beginModelSetup()
                                vm.ensureLitertReady()
                            },
                            modifier = Modifier.weight(1f),
                        ) { Text(stringResource(if (baked) R.string.model_action_install else R.string.model_action_ok)) }
                        OutlinedButton(
                            onClick = { vm.markModelAsked(); onDismiss() },
                            modifier = Modifier.weight(1f),
                        ) { Text(stringResource(R.string.model_action_later)) }
                    }
                } else if (!busy) {
                    OutlinedButton(
                        onClick = { vm.markModelAsked(); onDismiss() },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(stringResource(R.string.model_action_close)) }
                }
            }
        }
    }
}
