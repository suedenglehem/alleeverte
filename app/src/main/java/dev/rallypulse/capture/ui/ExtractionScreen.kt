package dev.rallypulse.capture.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.rallypulse.capture.R
import dev.rallypulse.capture.data.db.EventWithSource
import dev.rallypulse.capture.data.extract.ExtractionConfig
import dev.rallypulse.capture.domain.extraction.EventGroup
import dev.rallypulse.capture.domain.extraction.EventGroups
import dev.rallypulse.capture.domain.extraction.IntentType

/**
 * Phase 2 extraction screen — "Configuration LLM".
 *
 * Two backends, selected by tab: LiteRT-LM on-device (PRIMARY per plan,
 * model not installed on this phone yet) and DeepSeek via API (the working
 * backend). Privacy (PRD §11): the API path is the app's ONLY network path and
 * runs only from an explicit tap. The API key lives in app-private prefs only
 * (never Room/exports/logcat). Every event card shows its exact source message
 * + confidence (PRD §7.5); low-confidence/ambiguous events carry a review flag.
 *
 * Layout is deliberately compact (P30 portrait): smaller type scale, key's
 * show/hide moved into the field, everything below the tabs scrolls.
 */
@Composable
fun ExtractionScreen(vm: AppViewModel, nav: NavTo, onBack: () -> Unit) {
    val busy by vm.extractionBusy.collectAsState()
    val status by vm.extractionStatus.collectAsState()
    val events by vm.extractedEvents.collectAsState()
    val review by vm.eventsNeedingReview.collectAsState()
    val pending by vm.unextractedCount.collectAsState()
    val litertModels by vm.litertModels.collectAsState()
    val litertLoaded by vm.litertLoadedModel.collectAsState()
    val download by vm.litertDownload.collectAsState()

    val savedLabel = stringResource(R.string.extract_save_config)
    val engagedLabel = stringResource(R.string.extract_group_engaged)
    val playingLabel = stringResource(R.string.extract_group_playing)
    val closedLabel = stringResource(R.string.extract_group_closed)
    val otherLabel = stringResource(R.string.extract_group_other)

    LaunchedEffect(Unit) { vm.refreshExtractionQueue() }

    // Config field state lives at screen level so switching tabs keeps edits.
    val showKey = remember { mutableStateOf(false) }
    val baseUrl = remember { mutableStateOf(vm.extractionConfig.baseUrl) }
    val apiKey = remember { mutableStateOf(vm.extractionConfig.apiKey) }
    val model = remember { mutableStateOf(vm.extractionConfig.model) }
    val modelUrl = remember { mutableStateOf(vm.extractionConfig.modelUrl) }
    val advanced = remember { mutableStateOf(false) }
    // busy is shared with extraction runs; this distinguishes the test call's label.
    var testing by remember { mutableStateOf(false) }
    LaunchedEffect(busy) { if (!busy) testing = false }

    // Backend choice lives in the ViewModel (survives leaving the screen).
    // BUG FIX 2026-12-08: this used to be screen-local remember(DEEPSEEK), so
    // leaving via "Retour" and coming back re-initialized it to API externe and
    // the LaunchedEffect below pushed that default over the user's LiteRT pick.
    var backend by remember {
        mutableStateOf(
            if (vm.extractBackend.value == AppViewModel.ExtractBackend.LITERT) Backend.LITERT
            else Backend.DEEPSEEK,
        )
    }
    // Keep the VM's active backend (drives runExtraction's provider) in sync.
    LaunchedEffect(backend) {
        vm.setExtractBackend(
            if (backend == Backend.LITERT) AppViewModel.ExtractBackend.LITERT
            else AppViewModel.ExtractBackend.DEEPSEEK,
        )
        if (backend == Backend.LITERT) {
            vm.refreshLitertModels()
            // Auto-load on the LiteRT tab (user 2026-12-08: "why one has to
            // manually load the model" — it loads by itself).
            vm.ensureLitertReady()
        }
        vm.refreshExtractionQueue()
    }

    MaterialTheme(typography = compactTypography()) {
        Surface(Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                // Header: title + the ⋮ nav menu, "Retour" as a menu entry
                // (user 2026-12-08: the "Retour" button is gone from the header).
                NavHeader(stringResource(R.string.extract_title), nav, onBack = onBack)

                // Backend tabs — LiteRT-LM first (primary), DeepSeek is the
                // backend actually usable on this device today.
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val litertSelected = backend == Backend.LITERT
                    if (litertSelected) {
                        Button(
                            onClick = { backend = Backend.LITERT },
                            contentPadding = smallButtonPadding(),
                            modifier = Modifier.weight(1f),
                        ) { Text(stringResource(R.string.extract_litert)) }
                    } else {
                        OutlinedButton(
                            onClick = { backend = Backend.LITERT },
                            contentPadding = smallButtonPadding(),
                            modifier = Modifier.weight(1f),
                        ) { Text(stringResource(R.string.extract_litert)) }
                    }
                    if (!litertSelected) {
                        Button(
                            onClick = { backend = Backend.DEEPSEEK },
                            contentPadding = smallButtonPadding(),
                            modifier = Modifier.weight(1f),
                        ) { Text(stringResource(R.string.extract_backend_api)) }
                    } else {
                        OutlinedButton(
                            onClick = { backend = Backend.DEEPSEEK },
                            contentPadding = smallButtonPadding(),
                            modifier = Modifier.weight(1f),
                        ) { Text(stringResource(R.string.extract_backend_api)) }
                    }
                }

                // Everything below scrolls — nothing can get clipped off-screen.
                LazyColumn(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (backend == Backend.LITERT) {
                        item {
                            Card(Modifier.fillMaxWidth()) {
                                Column(
                                    Modifier.padding(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Text(
                                        stringResource(R.string.extract_litert_local_note),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    if (litertModels.isEmpty()) {
                                        // No manual "load" step (user 2026-12-08):
                                        // the model comes by download (or is baked
                                        // in the "AVTT complet" APK) and loads itself.
                                        Text(
                                            stringResource(R.string.extract_litert_no_model),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.error,
                                        )
                                        OutlinedTextField(
                                            value = modelUrl.value,
                                            onValueChange = { modelUrl.value = it },
                                            label = { Text(stringResource(R.string.extract_litert_url), style = MaterialTheme.typography.bodySmall) },
                                            textStyle = MaterialTheme.typography.bodySmall,
                                            singleLine = true,
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                        download?.let {
                                            Text(
                                                it,
                                                style = MaterialTheme.typography.bodySmall,
                                                fontWeight = FontWeight.Bold,
                                            )
                                        }
                                        Button(
                                            onClick = {
                                                vm.extractionConfig.modelUrl = modelUrl.value.trim()
                                                vm.downloadLitertModel(modelUrl.value.trim())
                                            },
                                            enabled = !busy && modelUrl.value.isNotBlank(),
                                            contentPadding = smallButtonPadding(),
                                        ) { Text(stringResource(R.string.extract_litert_download)) }
                                    } else {
                                        litertModels.forEach { f ->
                                            Text(
                                                f.name + " · " + (f.length() / 1048576) + " Mo" +
                                                    (if (litertLoaded == f.name) "  ✓" else ""),
                                                style = MaterialTheme.typography.bodySmall,
                                                maxLines = 1,
                                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                            )
                                        }
                                        if (busy && litertLoaded == null) {
                                            Text(
                                                stringResource(R.string.extract_litert_loading_auto),
                                                style = MaterialTheme.typography.bodySmall,
                                                fontWeight = FontWeight.Bold,
                                            )
                                        }
                                        litertLoaded?.let {
                                            Text(
                                                stringResource(R.string.extract_litert_loaded, it),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.primary,
                                            )
                                        }
                                        OutlinedButton(
                                            onClick = { vm.refreshLitertModels() },
                                            contentPadding = smallButtonPadding(),
                                        ) { Text("Refresh") }
                                    }
                                }
                            }
                        }
                        item {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Button(
                                    onClick = { vm.runExtraction() },
                                    enabled = !busy && litertLoaded != null,
                                    contentPadding = smallButtonPadding(),
                                ) {
                                    Text(
                                        if (busy) stringResource(R.string.extract_litert_running)
                                        else stringResource(R.string.extract_run, pending),
                                    )
                                }
                                OutlinedButton(
                                    onClick = { vm.rerunExtraction() },
                                    enabled = !busy && litertLoaded != null,
                                    contentPadding = smallButtonPadding(),
                                ) { Text(stringResource(R.string.extract_rerun)) }
                                status?.let {
                                    Text(
                                        it,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            }
                        }
                    } else {
                        item {
                            ConfigCard(
                                vm = vm,
                                busy = busy,
                                testing = testing,
                                showKey = showKey,
                                apiKey = apiKey,
                                baseUrl = baseUrl,
                                model = model,
                                advanced = advanced,
                                savedLabel = savedLabel,
                                onTested = { testing = true },
                            )
                        }
                        item {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Button(
                                    onClick = { vm.runExtraction() },
                                    enabled = !busy && vm.extractionConfig.isConfigured,
                                    contentPadding = smallButtonPadding(),
                                ) {
                                    Text(
                                        if (busy) stringResource(R.string.extract_running)
                                        else stringResource(R.string.extract_run, pending),
                                    )
                                }
                                // Re-run everything with the current prompt (used after
                                // a taxonomy change, e.g. the WANT_TO_PLAY addition).
                                OutlinedButton(
                                    onClick = { vm.rerunExtraction() },
                                    enabled = !busy && vm.extractionConfig.isConfigured,
                                    contentPadding = smallButtonPadding(),
                                ) { Text(stringResource(R.string.extract_rerun)) }
                                status?.let {
                                    Text(
                                        it,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            }
                        }
                    }

                    if (review.isNotEmpty()) {
                        item {
                            Text(
                                stringResource(R.string.extract_review_header, review.size),
                                fontWeight = FontWeight.Bold,
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }

                    // The two rosters the admin manages (user decision 2026-12-08).
                    val groupOf: (EventWithSource) -> EventGroup = { e ->
                        val intent = IntentType.entries.firstOrNull { t -> t.name == e.event.intent }
                            ?: IntentType.AMBIGUOUS
                        EventGroups.of(intent)
                    }
                    val engaged = events.filter { groupOf(it) == EventGroup.ENGAGED }
                    val playing = events.filter { groupOf(it) == EventGroup.PLAYING }
                    val closed = events.filter { groupOf(it) == EventGroup.CLOSED }
                    val other = events.filter { groupOf(it) == EventGroup.OTHER }
                    for ((title, group) in listOf(
                        engagedLabel to engaged,
                        playingLabel to playing,
                        closedLabel to closed,
                        otherLabel to other,
                    )) {
                        if (group.isEmpty()) continue
                        item {
                            Text(
                                "$title (${group.size})",
                                fontWeight = FontWeight.Bold,
                                style = MaterialTheme.typography.titleSmall,
                            )
                        }
                        items(group, key = { it.event.id }) { e ->
                            EventCard(
                                e,
                                flagged = e.event.requiresReview && e.event.humanStatus == "UNREVIEWED",
                                onAccept = { vm.reviewEvent(e.event.id, accepted = true) },
                                onReject = { vm.reviewEvent(e.event.id, accepted = false) },
                                formatStamp = vm::formatStamp,
                            )
                        }
                    }
                }
            }
        }
    }
}

private enum class Backend { LITERT, DEEPSEEK }


@Composable
private fun ConfigCard(
    vm: AppViewModel,
    busy: Boolean,
    testing: Boolean,
    showKey: androidx.compose.runtime.MutableState<Boolean>,
    apiKey: androidx.compose.runtime.MutableState<String>,
    baseUrl: androidx.compose.runtime.MutableState<String>,
    model: androidx.compose.runtime.MutableState<String>,
    advanced: androidx.compose.runtime.MutableState<Boolean>,
    savedLabel: String,
    onTested: () -> Unit,
) {
    val save = {
        vm.extractionConfig.apiKey = apiKey.value.trim()
        vm.extractionConfig.baseUrl = baseUrl.value.trim()
        vm.extractionConfig.model =
            model.value.trim().ifBlank { ExtractionConfig.DEFAULT_MODEL }
    }
    Card(Modifier.fillMaxWidth()) {
        Column(
            Modifier.padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            // Show/hide lives inside the field — saves a whole row.
            OutlinedTextField(
                value = apiKey.value,
                onValueChange = { apiKey.value = it },
                label = { Text(stringResource(R.string.extract_api_key)) },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodySmall,
                visualTransformation = if (showKey.value) {
                    VisualTransformation.None
                } else {
                    PasswordVisualTransformation()
                },
                trailingIcon = {
                    // Text toggle (the extended eye icon isn't in the icon set
                    // shipped here) — saves the whole "Afficher la clé" row.
                    TextButton(
                        onClick = { showKey.value = !showKey.value },
                        contentPadding = smallButtonPadding(),
                    ) {
                        Text(
                            stringResource(
                                if (showKey.value) R.string.extract_hide_key else R.string.extract_show_key,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = model.value,
                onValueChange = { model.value = it },
                label = { Text("Modèle (ex. deepseek-flash)") },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodySmall,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedButton(
                onClick = { advanced.value = !advanced.value },
                contentPadding = smallButtonPadding(),
            ) { Text(stringResource(R.string.extract_advanced)) }
            if (advanced.value) {
                OutlinedTextField(
                    value = baseUrl.value,
                    onValueChange = { baseUrl.value = it },
                    label = { Text("URL de base (API)") },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            // Test sits first: probe before/while configuring, never a stale key.
            OutlinedButton(
                onClick = {
                    save()
                    onTested()
                    vm.testApi()
                },
                enabled = !busy && apiKey.value.isNotBlank(),
                contentPadding = smallButtonPadding(),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    if (busy && testing) stringResource(R.string.extract_testing)
                    else stringResource(R.string.extract_test),
                )
            }
            // LAN debug API (user 2026-12-11, moved here 2026-12-12 from
            // Paramètres at the user's request: "ça peut effrayer les
            // paranoïaques — planque-le un peu"). Sits on the EXTERNAL-API
            // configuration tab, directly under "Tester l'API": same family of
            // network-exposed switches. No auth, wifi-LAN only, off by default.
            val lanOn by vm.lanApiEnabled.collectAsState()
            OutlinedButton(
                onClick = { vm.setLanApiEnabled(!lanOn) },
                contentPadding = smallButtonPadding(),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    if (lanOn) stringResource(R.string.extract_lan_api_on)
                    else stringResource(R.string.extract_lan_api),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Text(
                if (lanOn) {
                    vm.lanApiUrl()?.let { stringResource(R.string.settings_lan_api_url, it) }
                        ?: stringResource(R.string.settings_lan_api_nowifi)
                } else {
                    stringResource(R.string.settings_lan_api_off)
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(
                onClick = {
                    save()
                    vm.notice(savedLabel + " ✓")
                },
                contentPadding = smallButtonPadding(),
                modifier = Modifier.fillMaxWidth(),
            ) { Text(savedLabel) }
        }
    }
}

@Composable
private fun EventCard(
    e: EventWithSource,
    flagged: Boolean,
    onAccept: () -> Unit,
    onReject: () -> Unit,
    formatStamp: (Long) -> String,
) {
    val ev = e.event
    val container = when {
        ev.humanStatus == "ACCEPTED" -> MaterialTheme.colorScheme.primaryContainer
        ev.humanStatus == "REJECTED" -> MaterialTheme.colorScheme.surfaceVariant
        flagged -> MaterialTheme.colorScheme.errorContainer
        else -> MaterialTheme.colorScheme.secondaryContainer
    }
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = androidx.compose.material3.CardDefaults.cardColors(container),
    ) {
        Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            // PRD §7.5: the admin must always see the exact source message.
            Text(
                "« ${e.messageText?.replace("\n", " ")?.take(140) ?: "—"} »",
                style = MaterialTheme.typography.bodySmall,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    (e.messageSender ?: "—") +
                        (e.messageTs?.let { " · ${formatStamp(it)}" } ?: ""),
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    "confiance ${(ev.confidence * 100).toInt()} %",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Bold,
                )
            }
            Text(
                buildString {
                    append(ev.intent)
                    ev.person?.let { append(" · $it") }
                    ev.dateStart?.let { append(" · $it") }
                    ev.timeStart?.let { append(" ${it}${ev.timeEnd?.let { t -> "–$t" } ?: ""}") }
                },
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Bold,
            )
            ev.reason?.let {
                Text(it, style = MaterialTheme.typography.bodySmall)
            }
            when {
                flagged -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = onAccept,
                        contentPadding = smallButtonPadding(),
                    ) { Text(stringResource(R.string.extract_accept)) }
                    OutlinedButton(
                        onClick = onReject,
                        contentPadding = smallButtonPadding(),
                    ) { Text(stringResource(R.string.extract_reject)) }
                }
                ev.humanStatus != "UNREVIEWED" -> Text(
                    ev.humanStatus,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}
