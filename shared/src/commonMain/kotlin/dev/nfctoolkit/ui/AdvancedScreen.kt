@file:Suppress("DEPRECATION")

package dev.nfctoolkit.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Contactless
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Input
import androidx.compose.material.icons.outlined.Nfc
import androidx.compose.material.icons.outlined.Repeat
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.Upload
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.unit.dp
import dev.nfctoolkit.nfc.RawCommands
import dev.nfctoolkit.nfc.RawTransport

@Composable
fun AdvancedScreen(state: AppState) {
    var showImport by remember { mutableStateOf(false) }
    val copy = rememberCopy(state)
    val rows = PaddingValues(vertical = 8.dp)

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        ScreenTitle("Advanced", "Batch writing, raw commands and more")
        AvailabilityBanner(state)

        BatchCard(state)
        EmulateCard(state)

        SectionCard(title = "Records", contentPadding = rows, titleInset = 16.dp) {
            ToolRow(Icons.Outlined.Input, "Import from a tag", "Load a tag's records into the editor to change them") { state.importFromTag() }
        }

        SectionCard(title = "Templates", contentPadding = rows, titleInset = 16.dp) {
            ToolRow(Icons.Outlined.Upload, "Export templates", "Copy your templates as text to move them to another phone") {
                val json = state.exportTemplates()
                if (json == null) state.toast("No templates to export yet") else copy("Templates", json)
            }
            ToolRow(Icons.Outlined.Download, "Import templates", "Add templates from an export") { showImport = true }
        }

        SectionCard(title = "Low level", contentPadding = rows, titleInset = 16.dp) {
            ToolRow(Icons.Outlined.Terminal, "Advanced NFC commands", "Send raw NFC-A or ISO-DEP commands and see the responses") {
                state.push(Screen.RawCommands)
            }
        }
        Spacer(Modifier.height(8.dp))
    }

    if (showImport) ImportTemplatesDialog(onDismiss = { showImport = false }) { if (state.importTemplates(it)) showImport = false }
}

@Composable
private fun BatchCard(state: AppState) {
    val cs = MaterialTheme.colorScheme
    val buffer = state.copyBuffer
    val running = state.repeatCount
    SectionCard(title = "Write to many tags") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(Icons.Outlined.Repeat)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                if (running != null) {
                    Text("$running written", style = MaterialTheme.typography.titleMedium)
                    Text("Tap the next tag, or stop when you're done", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                } else {
                    Text("Copy or write repeatedly", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Writes the same content to every tag you tap until you stop",
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                    )
                }
            }
            if (running != null) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp)
        }
        Spacer(Modifier.height(12.dp))
        if (running != null) {
            OutlinedButton(onClick = state::cancelScan, modifier = Modifier.fillMaxWidth()) { Text("Stop") }
            return@SectionCard
        }
        if (buffer == null) {
            FilledTonalButton(onClick = state::copySource, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Outlined.ContentCopy, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Read a tag to copy")
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = { state.copyRepeatedly() }, enabled = !state.busy, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Outlined.Contactless, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp))
                    Text("Write copies · ${buffer.byteSize} B")
                }
                IconButton(onClick = state::clearCopy) { Icon(Icons.Outlined.Delete, "Discard copy") }
            }
        }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(onClick = state::writeDraftRepeatedly, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) {
            Text(if (state.draft.isEmpty()) "Write the Write-tab draft" else "Write the draft · ${state.draft.size} record${if (state.draft.size == 1) "" else "s"}")
        }
    }
}

@Composable
private fun EmulateCard(state: AppState) {
    val cs = MaterialTheme.colorScheme
    val active = state.emulating
    SectionCard(title = "Emulate a tag") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(Icons.Outlined.Nfc)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                when {
                    active != null -> {
                        Text(
                            if (active.reads == 1) "Emulating · read once" else "Emulating · read ${active.reads} times",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            "${active.label} · ${active.byteSize} B. Hold another phone or reader against the back of this one and keep this screen open.",
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                        )
                    }
                    else -> {
                        Text("Act as an NFC tag", style = MaterialTheme.typography.titleMedium)
                        Text(
                            if (state.emulation == null) {
                                "This phone can't emulate tags. It needs Android with NFC card emulation (HCE); iPhone doesn't let apps do it."
                            } else {
                                "Other phones read this phone as a tag holding your content, while this screen stays open"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                        )
                    }
                }
            }
            if (active != null) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp)
        }
        if (state.emulation == null) return@SectionCard
        Spacer(Modifier.height(12.dp))
        if (active != null) {
            OutlinedButton(onClick = state::stopEmulation, modifier = Modifier.fillMaxWidth()) { Text("Stop emulating") }
            return@SectionCard
        }
        Button(onClick = state::emulateDraft, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Outlined.Nfc, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp))
            Text(if (state.draft.isEmpty()) "Emulate the Write-tab draft" else "Emulate the draft · ${state.draft.size} record${if (state.draft.size == 1) "" else "s"}")
        }
        state.copyBuffer?.let { copied ->
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = state::emulateCopy, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) {
                Text("Emulate the copied tag · ${copied.byteSize} B")
            }
        }
    }
}

@Composable
private fun ImportTemplatesDialog(onDismiss: () -> Unit, onImport: (String) -> Unit) {
    val clipboard = LocalClipboardManager.current
    var text by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Outlined.Download, null) },
        title = { Text("Import templates") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Paste the text created by “Export templates”. Templates with the same name are replaced.", style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text("Exported templates") },
                    textStyle = Mono,
                    minLines = 3,
                    maxLines = 6,
                    modifier = Modifier.fillMaxWidth(),
                )
                TextButton(onClick = { clipboard.getText()?.text?.let { text = it } }) {
                    Icon(Icons.Outlined.ContentCopy, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Paste from clipboard")
                }
            }
        },
        confirmButton = { TextButton(onClick = { onImport(text) }, enabled = text.isNotBlank()) { Text("Import") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RawCommandsScreen(state: AppState) {
    var script by rememberSaveable { mutableStateOf("60") }
    var transportName by rememberSaveable { mutableStateOf(RawTransport.Auto.name) }
    val transport = RawTransport.valueOf(transportName)
    val copy = rememberCopy(state)
    val cs = MaterialTheme.colorScheme

    DetailScaffold("Advanced NFC commands", onBack = { state.pop() }) {
        Surface(color = cs.errorContainer, contentColor = cs.onErrorContainer, shape = MaterialTheme.shapes.large) {
            Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Warning, null)
                Spacer(Modifier.width(12.dp))
                Text(
                    "Commands are sent exactly as written. Writing to lock or configuration pages can make a tag permanently unusable.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }

        SectionCard(title = "Channel") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                RawTransport.entries.forEach { t ->
                    FilterChip(selected = transport == t, onClick = { transportName = t.name }, label = { Text(t.label) })
                }
            }
            Text(
                "Auto uses ISO-DEP when the tag supports it, otherwise NFC-A (NTAG / Ultralight).",
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )
        }

        OutlinedTextField(
            value = script,
            onValueChange = { script = it },
            label = { Text("Commands (hex, one per line)") },
            supportingText = { Text("Spaces and 0x are optional · # starts a comment") },
            textStyle = Mono,
            minLines = 4,
            modifier = Modifier.fillMaxWidth(),
        )

        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            RawCommands.presets.forEach { p ->
                SuggestionChip(onClick = { script = p.script; transportName = p.transport.name }, label = { Text(p.label) })
            }
        }

        Button(
            onClick = { state.runRawCommands(script, transport) },
            enabled = !state.busy && script.isNotBlank(),
            modifier = Modifier.fillMaxWidth().height(54.dp),
        ) {
            Icon(Icons.Outlined.Contactless, null); Spacer(Modifier.width(8.dp)); Text("Send to tag")
        }

        if (state.rawLog.isNotEmpty()) {
            SectionCard(
                title = "Responses",
                trailing = {
                    TextButton(onClick = {
                        copy("Log", state.rawLog.joinToString("\n") { "> ${it.command}\n< ${it.response ?: "ERROR ${it.error}"}" })
                    }) { Text("Copy") }
                    TextButton(onClick = state::clearRawLog) { Text("Clear") }
                },
            ) {
                state.rawLog.forEach { e ->
                    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                        Text("> ${e.command}", style = MonoSmall)
                        if (e.response != null) Text("< ${e.response.ifEmpty { "(empty)" }}", style = Mono)
                        else Text("✕ ${e.error}", style = Mono, color = cs.error)
                    }
                }
            }
        }
    }
}
