package dev.rallypulse.capture.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.rallypulse.capture.R

/**
 * Diagnostics (Phase 1 step 5): the JSON-lines feasibility log behind an
 * explicit toggle. Room is the primary storage; this screen exists for
 * feasibility reruns only (PRD 10.4 spike tooling, kept alive honestly).
 */
@Composable
fun DiagnosticsScreen(vm: AppViewModel, onBack: () -> Unit) {
    val context = LocalContext.current
    var enabled by remember { mutableIntStateOf(if (vm.diagnosticsEnabled) 1 else 0) }
    var count by remember { mutableIntStateOf(vm.diagnosticsRecordCount()) }

    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.diag_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(stringResource(R.string.diag_note), style = MaterialTheme.typography.bodySmall)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(stringResource(R.string.diag_toggle))
                Switch(
                    checked = enabled == 1,
                    onCheckedChange = { checked ->
                        enabled = if (checked) 1 else 0
                        vm.diagnosticsEnabled = checked
                    },
                )
            }
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        val uri = vm.exportDiagnosticsFile()
                        if (uri != null) {
                            val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                                type = "application/x-ndjson"
                                putExtra(android.content.Intent.EXTRA_STREAM, uri)
                                addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            runCatching {
                                context.startActivity(
                                    android.content.Intent.createChooser(send, "Export capture report"),
                                )
                            }
                        }
                        count = vm.diagnosticsRecordCount()
                    },
                ) { Text(stringResource(R.string.diag_export)) }
                OutlinedButton(
                    onClick = {
                        val uri = vm.exportCorpus()
                        if (uri != null) {
                            val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                                type = "application/x-sqlite3"
                                putExtra(android.content.Intent.EXTRA_STREAM, uri)
                                addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            runCatching {
                                context.startActivity(
                                    android.content.Intent.createChooser(send, "Corpus RallyPulse (base de données)"),
                                )
                            }
                        }
                    },
                ) { Text(stringResource(R.string.diag_export_corpus)) }
                OutlinedButton(
                    onClick = {
                        vm.clearDiagnosticsLog()
                        count = 0
                    },
                ) { Text(stringResource(R.string.diag_clear)) }
            }
            Text("journaux : $count enregistrements", style = MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick = onBack, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.diag_back))
            }
        }
    }
}
