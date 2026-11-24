package dev.nfctoolkit.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Contactless
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.FileCopy
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Nfc
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.nfctoolkit.ndef.ParsedRecord
import dev.nfctoolkit.ndef.RecordParser
import dev.nfctoolkit.nfc.NfcAvailability
import dev.nfctoolkit.nfc.TagSnapshot

@Composable
fun ReadScreen(state: AppState) {
    val snapshot = state.lastRead
    var password by rememberSaveable { mutableStateOf("") }
    var showOptions by rememberSaveable { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        ScreenTitle("Read", if (snapshot == null) "Scan a tag to see everything on it" else "Last scanned tag") {
            if (snapshot != null) {
                FilledTonalButton(onClick = { state.scan(password) }, enabled = !state.busy) {
                    Icon(Icons.Outlined.Contactless, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Scan")
                }
            }
        }
        AvailabilityBanner(state)

        if (snapshot == null) {
            SectionCard {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    PulseRings(Icons.Outlined.Nfc, animate = state.busy)
                    Text("Ready to read", style = MaterialTheme.typography.titleLarge)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Reads the UID, chip, NDEF records, protection status and raw memory.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(18.dp))
                    Button(onClick = { state.scan(password) }, enabled = !state.busy, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                        Icon(Icons.Outlined.Contactless, null)
                        Spacer(Modifier.width(8.dp))
                        Text("Scan tag")
                    }
                }
            }
        }

        TextButton(onClick = { showOptions = !showOptions }) {
            Icon(Icons.Outlined.Lock, null, Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(if (showOptions) "Hide password option" else "Reading a password-protected tag?")
        }
        AnimatedVisibility(showOptions) {
            PasswordField(password, { password = it }, label = "Tag password")
        }

        if (snapshot != null) TagDetails(state, snapshot)
    }
}

@Composable
fun AvailabilityBanner(state: AppState) {
    val availability by state.availability.collectAsState()
    if (availability == NfcAvailability.Available) return
    Surface(color = MaterialTheme.colorScheme.errorContainer, contentColor = MaterialTheme.colorScheme.onErrorContainer, shape = MaterialTheme.shapes.large) {
        Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Warning, null)
            Spacer(Modifier.width(12.dp))
            Text(
                if (availability == NfcAvailability.Disabled) "NFC is turned off." else "This device does not support NFC tag reading.",
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
            )
            if (availability == NfcAvailability.Disabled && state.canOpenSettings) {
                TextButton(onClick = state::openSettings) { Text("Turn on") }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TagDetails(state: AppState, snapshot: TagSnapshot) {
    val copy = rememberCopy(state)
    val message = remember(snapshot) { snapshot.message }
    val parsed = remember(message) { message?.let { RecordParser.parse(it) }.orEmpty() }
    val cs = MaterialTheme.colorScheme

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        // Identity
        SectionCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBadge(Icons.Outlined.Nfc, size = 52.dp)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(snapshot.typeLabel, style = MaterialTheme.typography.titleLarge)
                    snapshot.manufacturer?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant) }
                }
            }
            Spacer(Modifier.height(12.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val ndef = snapshot.ndef
                when {
                    ndef == null -> Pill("No NDEF", cs.surfaceContainerHighest, cs.onSurfaceVariant)
                    ndef.writable -> Pill("Writable", cs.primaryContainer, cs.onPrimaryContainer, Icons.Outlined.LockOpen)
                    else -> Pill("Read-only", cs.tertiaryContainer, cs.onTertiaryContainer, Icons.Outlined.Lock)
                }
                if (snapshot.passwordProtected) Pill("Password protected", cs.tertiaryContainer, cs.onTertiaryContainer, Icons.Outlined.Shield)
                snapshot.technologies.forEach { Pill(it, cs.surfaceContainerHighest, cs.onSurfaceVariant) }
            }
            Spacer(Modifier.height(8.dp))
            InfoLine("UID", prettyHex(snapshot.uidHex), mono = true, onCopy = { copy("UID", prettyHex(snapshot.uidHex)) })
        }

        // NDEF storage
        snapshot.ndef?.let { ndef ->
            SectionCard(title = "Storage") {
                if (ndef.capacity > 0) {
                    val fraction = (ndef.usedBytes.toFloat() / ndef.capacity).coerceIn(0f, 1f)
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text("${ndef.usedBytes}", style = MaterialTheme.typography.headlineSmall)
                        Text(" / ${ndef.capacity} bytes used", style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant, modifier = Modifier.padding(bottom = 3.dp))
                    }
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth().height(8.dp), trackColor = cs.surfaceContainerHighest)
                    Spacer(Modifier.height(8.dp))
                }
                ndef.typeLabel?.let { InfoLine("NDEF type", it) }
                InfoLine("Writable", if (ndef.writable) "Yes" else "No")
                InfoLine("Can be locked", if (ndef.canMakeReadOnly) "Yes" else "No")
            }
        }

        // Records
        SectionCard(title = if (parsed.isEmpty()) "Content" else "Records (${parsed.size})") {
            if (parsed.isEmpty() || message?.isEffectivelyEmpty == true) {
                Text(
                    if (snapshot.ndef == null) "This tag has no NDEF data. Format it from Tools to start using it." else "The tag is empty.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurfaceVariant,
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    parsed.forEach { RecordCard(it, onCopy = copy) }
                }
            }
        }

        // Actions
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (message != null && !message.isEffectivelyEmpty) {
                OutlinedButton(onClick = { state.editMessage(message) }) {
                    Icon(Icons.Outlined.EditNote, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Edit & rewrite")
                }
                OutlinedButton(onClick = { state.writeMessage(message) }, enabled = !state.busy) {
                    Icon(Icons.Outlined.FileCopy, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Write to another tag")
                }
            }
            if (snapshot.memory != null) {
                OutlinedButton(onClick = { state.push(Screen.Memory(snapshot)) }) {
                    Icon(Icons.Outlined.Memory, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Memory (${snapshot.memory.pages.size} pages)")
                }
            }
        }

        // Technical
        if (snapshot.details.isNotEmpty()) {
            SectionCard(title = "Technical details") {
                snapshot.details.forEach { row ->
                    val long = row.value.length > 24 && row.value.none { it == ' ' }
                    InfoLine(row.label, row.value, mono = long || row.label in setOf("ATQA", "SAK", "Version"), onCopy = if (long) ({ copy(row.label, row.value) }) else null)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
fun RecordCard(record: ParsedRecord, onCopy: (String, String) -> Unit) {
    val uri = LocalUriHandler.current
    val cs = MaterialTheme.colorScheme
    Surface(color = cs.surfaceContainerLowest, shape = MaterialTheme.shapes.medium) {
        Column(Modifier.fillMaxWidth().padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBadge(record.kind.icon(), size = 36.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(record.kind.label, style = MaterialTheme.typography.labelMedium, color = cs.primary)
                    Text(record.title, style = MaterialTheme.typography.titleSmall)
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(record.value, style = MaterialTheme.typography.bodyLarge)
            if (record.details.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                record.details.forEach { (k, v) -> InfoLine(k, v) }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = { onCopy(record.kind.label, record.openUri ?: record.value) }) {
                    Icon(Icons.Outlined.ContentCopy, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Copy")
                }
                record.openUri?.let { link ->
                    TextButton(onClick = { runCatching { uri.openUri(link) } }) {
                        Icon(Icons.AutoMirrored.Outlined.OpenInNew, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Open")
                    }
                }
            }
        }
    }
}
