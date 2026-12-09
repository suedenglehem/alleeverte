package dev.rallypulse.capture.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.rallypulse.capture.data.db.MemberEntity
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/**
 * Members (identity registry).
 *
 * The notification only ever carries the sender's DISPLAY name — two members
 * with the same nickname are indistinguishable from that alone. This screen is
 * where the admin pins identity down: declare members by real name, attach the
 * display-name aliases each one uses in WhatsApp, and link observed names to a
 * member. When WhatsApp supplies a stable Person.key we store it automatically
 * (identity confidence 0.9); otherwise identity is admin-confirmed only.
 */
@Composable
fun MembersScreen(vm: AppViewModel, onBack: () -> Unit) {
    val senders by vm.observedSenders.collectAsState()
    val members by vm.members.collectAsState()

    LaunchedEffect(Unit) { vm.refreshMembers() }

    var newName by remember { mutableStateOf("") }
    var newAliases by remember { mutableStateOf("") }

    Surface(Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Membres du club", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                OutlinedButton(onClick = onBack) { Text("Retour") }
            }
            Text(
                "WhatsApp n'envoie que le nom affiché. Deux personnes portant le même pseudo sont " +
                    "indistinguables pour l'appli : déclarez les vrais noms, ajoutez les pseudos utilisés, " +
                    "puis reliez chaque nom observé au bon membre.",
                style = MaterialTheme.typography.bodySmall,
            )

            // Add member
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Ajouter un membre", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
                    OutlinedTextField(
                        value = newName,
                        onValueChange = { newName = it },
                        label = { Text("Nom réel (ex. Julie Martin)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = newAliases,
                        onValueChange = { newAliases = it },
                        label = { Text("Pseudos WhatsApp, séparés par virgule (ex. Julie 🏓, juju)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(
                        onClick = { vm.addMember(newName, newAliases); newName = ""; newAliases = "" },
                        enabled = newName.isNotBlank(),
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Ajouter") }
                }
            }

            // Declared members (skip any blank/invisible-name leftover so it can
            // never render as an empty button — 2026-12-08 incident).
            members.filter {
                dev.rallypulse.capture.domain.normalize.GroupTitleNormalizer.sanitizeSenderName(it.canonicalName) != null
            }.forEach { m -> MemberCard(m, vm) }

            // Observed names awaiting assignment
            if (senders.isNotEmpty()) {
                Text(
                    "Noms observés sur les messages",
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.titleSmall,
                )
                senders.forEach { s ->
                    val linked = members.firstOrNull { it.id == s.memberId }
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("« ${s.displayName} » · ${s.messageCount} message(s)", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                when {
                                    linked != null && linked.personKey != null ->
                                        "→ ${linked.canonicalName} (clé stable WhatsApp ✓)"
                                    linked != null -> "→ ${linked.canonicalName}"
                                    else -> "→ non relié"
                                },
                                style = MaterialTheme.typography.bodySmall,
                            )
                            if (linked == null && members.isNotEmpty()) {
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    members.forEach { m ->
                                        if (dev.rallypulse.capture.domain.normalize.GroupTitleNormalizer
                                                .sanitizeSenderName(m.canonicalName) != null
                                        ) {
                                            OutlinedButton(onClick = { vm.linkSenderName(s.displayName, m.id) }) {
                                                Text(m.canonicalName)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MemberCard(m: MemberEntity, vm: AppViewModel) {
    val pretty: String = remember(m.id, m.aliasesJson) {
        val list = runCatching {
            Json.decodeFromString(ListSerializer(String.serializer()), m.aliasesJson)
        }.getOrDefault(emptyList())
        list.joinToString(", ")
    }
    var aliases by remember(m.id, pretty) { mutableStateOf(pretty) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(m.canonicalName, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                Text(
                    when {
                        m.personKey != null -> "clé WhatsApp ✓"
                        m.identityConfidence <= 0.0 -> "à confirmer"
                        else -> "confiance ${m.identityConfidence * 100} %"
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            OutlinedTextField(
                value = aliases,
                onValueChange = { aliases = it },
                label = { Text("Pseudos (virgule)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { vm.setMemberAliases(m.id, aliases) }) { Text("Alias") }
                OutlinedButton(onClick = { vm.deleteMember(m.id) }) { Text("Supprimer") }
            }
        }
    }
}
