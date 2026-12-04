package dev.nfctoolkit.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.Bookmarks
import androidx.compose.material.icons.outlined.ClearAll
import androidx.compose.material.icons.outlined.Contactless
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.nfctoolkit.ndef.RecordDraft
import dev.nfctoolkit.ndef.RecordKind
import dev.nfctoolkit.ndef.toMessage

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WriteScreen(state: AppState) {
    var password by rememberSaveable { mutableStateOf("") }
    var lock by rememberSaveable { mutableStateOf(false) }
    var showPicker by remember { mutableStateOf(false) }
    var preset by remember { mutableStateOf<RecordPreset?>(null) }
    var showSave by remember { mutableStateOf(false) }
    var confirmLock by remember { mutableStateOf(false) }
    val drafts = state.draft
    val size = remember(drafts.toList()) { runCatching { drafts.toList().toMessage().byteSize }.getOrNull() }
    val cs = MaterialTheme.colorScheme

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        ScreenTitle(
            "Write",
            if (drafts.isEmpty()) "Compose an NDEF message" else "${drafts.size} record${if (drafts.size == 1) "" else "s"} · ${size ?: "?"} bytes",
        ) {
            IconButton(onClick = { state.push(Screen.Templates) }) { Icon(Icons.Outlined.Bookmarks, "Templates") }
            if (drafts.isNotEmpty()) {
                IconButton(onClick = { showSave = true }) { Icon(Icons.Outlined.Save, "Save as template") }
                IconButton(onClick = state::clearDraft) { Icon(Icons.Outlined.ClearAll, "Clear") }
            }
        }
        AvailabilityBanner(state)

        if (drafts.isEmpty()) {
            SectionCard(title = "Start with") {
                RecordTypePicker(
                    onKind = { kind -> state.push(Screen.EditRecord(null, RecordDraft.blank(kind))) },
                    onPreset = { preset = it },
                )
            }
        } else {
            drafts.forEachIndexed { index, d ->
                DraftRow(
                    draft = d,
                    canUp = index > 0,
                    canDown = index < drafts.lastIndex,
                    onClick = { state.push(Screen.EditRecord(index, d)) },
                    onUp = { state.moveRecord(index, index - 1) },
                    onDown = { state.moveRecord(index, index + 1) },
                    onDelete = { state.removeRecord(index) },
                )
            }
            OutlinedButton(onClick = { showPicker = true }, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Filled.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Add record")
            }

            SectionCard(title = "Options") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Lock after writing", style = MaterialTheme.typography.bodyLarge)
                        Text("Makes the tag permanently read-only", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                    }
                    Switch(checked = lock, onCheckedChange = { if (it) confirmLock = true else lock = false })
                }
                Spacer(Modifier.height(12.dp))
                PasswordField(password, { password = it })
            }

            Button(
                onClick = { state.writeDraft(password, lock) },
                enabled = !state.busy,
                modifier = Modifier.fillMaxWidth().height(54.dp),
            ) {
                Icon(Icons.Outlined.Contactless, null); Spacer(Modifier.width(8.dp))
                Text(if (lock) "Write & lock tag" else "Write to tag")
            }
            Spacer(Modifier.height(8.dp))
        }
    }

    if (showPicker) {
        AlertDialog(
            onDismissRequest = { showPicker = false },
            title = { Text("Add record") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    RecordTypePicker(
                        onKind = { kind ->
                            showPicker = false
                            state.push(Screen.EditRecord(null, RecordDraft.blank(kind)))
                        },
                        onPreset = { showPicker = false; preset = it },
                    )
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { showPicker = false }) { Text("Cancel") } },
        )
    }

    preset?.let { p -> PresetDialog(p, onDismiss = { preset = null }) { state.addRecord(it); preset = null } }

    if (showSave) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showSave = false },
            title = { Text("Save as template") },
            text = { OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true) },
            confirmButton = { TextButton(onClick = { state.saveTemplate(name); showSave = false }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { showSave = false }) { Text("Cancel") } },
        )
    }

    if (confirmLock) {
        AlertDialog(
            onDismissRequest = { confirmLock = false },
            icon = { Icon(Icons.Outlined.Warning, null, tint = cs.error) },
            title = { Text("Lock permanently?") },
            text = { Text("After writing, the tag will be made read-only. This cannot be undone — the tag can never be changed or erased again.") },
            confirmButton = { TextButton(onClick = { lock = true; confirmLock = false }) { Text("Lock after writing") } },
            dismissButton = { TextButton(onClick = { confirmLock = false }) { Text("Cancel") } },
        )
    }
}

/** Basic record kinds (opened in the full editor) followed by the ready-made record types (a short form). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RecordTypePicker(onKind: (RecordKind) -> Unit, onPreset: (RecordPreset) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        RecordDraft.editorKinds.forEach { kind -> TypeTile(kind.icon(), kind.label) { onKind(kind) } }
    }
    Text(
        "MORE",
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 16.dp, bottom = 10.dp),
    )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        RecordPreset.entries.forEach { p -> TypeTile(p.icon, p.title) { onPreset(p) } }
    }
}

@Composable
private fun TypeTile(icon: ImageVector, label: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = MaterialTheme.shapes.medium,
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(8.dp))
            Text(label, style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun DraftRow(
    draft: RecordDraft,
    canUp: Boolean,
    canDown: Boolean,
    onClick: () -> Unit,
    onUp: () -> Unit,
    onDown: () -> Unit,
    onDelete: () -> Unit,
) {
    val error = draft.validate()
    val cs = MaterialTheme.colorScheme
    Surface(color = cs.surfaceContainerLow, shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.clickable(onClick = onClick).padding(start = 14.dp, end = 4.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            IconBadge(draft.kind.icon(), size = 40.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(draft.kind.label, style = MaterialTheme.typography.labelMedium, color = cs.primary)
                Text(draft.summary.ifBlank { "—" }, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (error != null) Text(error, style = MaterialTheme.typography.bodySmall, color = cs.error)
                else Text("${runCatching { draft.toRecord().payload.size }.getOrDefault(0)} B payload", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            }
            Column {
                IconButton(onClick = onUp, enabled = canUp, modifier = Modifier.size(36.dp)) { Icon(Icons.Outlined.KeyboardArrowUp, "Move up") }
                IconButton(onClick = onDown, enabled = canDown, modifier = Modifier.size(36.dp)) { Icon(Icons.Outlined.KeyboardArrowDown, "Move down") }
            }
            IconButton(onClick = onDelete) { Icon(Icons.Outlined.Delete, "Remove") }
        }
    }
}

@Composable
fun TemplatesScreen(state: AppState) {
    DetailScaffold("Templates", onBack = { state.pop() }) {
        if (state.templates.isEmpty()) {
            EmptyState(Icons.Outlined.Bookmarks, "No templates yet", "Compose a message on the Write tab and tap the save icon to reuse it later.")
        }
        state.templates.toList().forEach { t ->
            Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth()) {
                Row(
                    Modifier.clickable { state.loadTemplate(t); state.pop() }.padding(start = 16.dp, end = 4.dp, top = 12.dp, bottom = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconBadge(t.records.firstOrNull()?.kind?.icon() ?: Icons.Outlined.EditNote)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(t.name, style = MaterialTheme.typography.titleMedium)
                        Text(
                            t.records.joinToString(" · ") { it.kind.label },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = { state.deleteTemplate(t) }) { Icon(Icons.Outlined.Delete, "Delete") }
                }
            }
        }
    }
}
