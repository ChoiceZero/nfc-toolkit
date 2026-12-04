package dev.nfctoolkit.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.Contactless
import androidx.compose.material.icons.outlined.FileCopy
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import dev.nfctoolkit.ndef.RecordParser

private enum class Tool { Erase, Format, Memory, Lock, SetPassword, RemovePassword }

@Composable
fun ToolsScreen(state: AppState) {
    var open by remember { mutableStateOf<Tool?>(null) }
    val cs = MaterialTheme.colorScheme

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        ScreenTitle("Tools", "Manage, protect and clone tags")
        AvailabilityBanner(state)

        CopyCard(state)

        SectionCard(title = "Content", contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 8.dp), titleInset = 16.dp) {
            ToolRow(Icons.Outlined.CleaningServices, "Erase", "Replace the content with an empty NDEF message") { open = Tool.Erase }
            ToolRow(Icons.Outlined.AutoFixHigh, "Format", "Prepare a blank tag for NDEF") { open = Tool.Format }
            ToolRow(Icons.Outlined.Memory, "Inspect memory", "Hex dump of every page (NTAG / Ultralight)") { open = Tool.Memory }
        }

        SectionCard(title = "Protection", contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 8.dp), titleInset = 16.dp) {
            ToolRow(Icons.Outlined.Key, "Set password", "Require a password to write (and optionally read)") { open = Tool.SetPassword }
            ToolRow(Icons.Outlined.LockOpen, "Remove password", "Turn password protection off") { open = Tool.RemovePassword }
            ToolRow(Icons.Outlined.Lock, "Make read-only", "Lock the tag forever. Cannot be undone.", tint = cs.error) { open = Tool.Lock }
        }
        Spacer(Modifier.height(8.dp))
    }

    when (open) {
        Tool.Erase -> PasswordToolDialog(
            title = "Erase tag",
            body = "Writes an empty NDEF message. If the tag is password-protected, enter its password.",
            confirm = "Erase",
            onDismiss = { open = null },
        ) { state.erase(it); open = null }

        Tool.Memory -> PasswordToolDialog(
            title = "Inspect memory",
            body = "Reads every page of an NTAG / Ultralight tag. A password unlocks read-protected pages.",
            confirm = "Scan",
            onDismiss = { open = null },
        ) { state.inspectMemory(it); open = null }

        Tool.Format -> AlertDialog(
            onDismissRequest = { open = null },
            icon = { Icon(Icons.Outlined.AutoFixHigh, null) },
            title = { Text("Format tag") },
            text = { Text("Prepares a factory-blank tag to hold NDEF data. Tags that are already formatted are reset to an empty message.") },
            confirmButton = { TextButton(onClick = { state.format(); open = null }) { Text("Scan") } },
            dismissButton = { TextButton(onClick = { open = null }) { Text("Cancel") } },
        )

        Tool.Lock -> {
            var understood by remember { mutableStateOf(false) }
            AlertDialog(
                onDismissRequest = { open = null },
                icon = { Icon(Icons.Outlined.Warning, null, tint = cs.error) },
                title = { Text("Make read-only") },
                text = {
                    Column {
                        Text("The tag's lock bits are set permanently. Its current content stays readable, but it can never be written, erased or formatted again.")
                        Spacer(Modifier.height(12.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(understood, { understood = it })
                            Text("I understand this cannot be undone")
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { state.makeReadOnly(); open = null }, enabled = understood) { Text("Lock tag", color = if (understood) cs.error else Color.Unspecified) }
                },
                dismissButton = { TextButton(onClick = { open = null }) { Text("Cancel") } },
            )
        }

        Tool.SetPassword -> {
            var pwd by remember { mutableStateOf("") }
            var current by remember { mutableStateOf("") }
            var protectReads by remember { mutableStateOf(false) }
            AlertDialog(
                onDismissRequest = { open = null },
                icon = { Icon(Icons.Outlined.Key, null) },
                title = { Text("Set password") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Protects user memory from page 4 on NTAG21x and Ultralight EV1 tags. Keep the password safe — a lost password can't be recovered.", style = MaterialTheme.typography.bodyMedium)
                        PasswordField(pwd, { pwd = it }, label = "New password")
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Protect reads too", style = MaterialTheme.typography.bodyLarge)
                                Text("Phones won't see the content without the password", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                            }
                            Switch(protectReads, { protectReads = it })
                        }
                        PasswordField(current, { current = it }, label = "Current password (if any)")
                    }
                },
                confirmButton = { TextButton(onClick = { state.setPassword(pwd, protectReads, current); open = null }, enabled = pwd.isNotBlank()) { Text("Scan") } },
                dismissButton = { TextButton(onClick = { open = null }) { Text("Cancel") } },
            )
        }

        Tool.RemovePassword -> PasswordToolDialog(
            title = "Remove password",
            body = "Authenticates with the current password and disables protection.",
            confirm = "Scan",
            required = true,
            onDismiss = { open = null },
        ) { state.removePassword(it); open = null }

        null -> {}
    }
}

@Composable
private fun CopyCard(state: AppState) {
    val buffer = state.copyBuffer
    SectionCard(title = "Copy tag") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(Icons.Outlined.FileCopy)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                if (buffer == null) {
                    Text("Clone NDEF content", style = MaterialTheme.typography.titleMedium)
                    Text("Step 1: read the source tag", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    val parsed = remember(buffer) { RecordParser.parse(buffer) }
                    Text("Ready to write · ${buffer.byteSize} bytes", style = MaterialTheme.typography.titleMedium)
                    Text(parsed.joinToString(" · ") { it.kind.label }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        if (buffer == null) {
            Button(onClick = state::copySource, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Outlined.Contactless, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Read source tag")
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = state::clearCopy, modifier = Modifier.weight(1f)) { Text("Discard") }
                Button(onClick = { state.copyWrite() }, enabled = !state.busy, modifier = Modifier.weight(2f)) {
                    Icon(Icons.Outlined.Contactless, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Write to target")
                }
            }
            Text(
                "You can write the copy to as many tags as you like.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}

@Composable
internal fun ToolRow(icon: ImageVector, title: String, body: String, tint: Color = MaterialTheme.colorScheme.primary, onClick: () -> Unit) {
    Surface(onClick = onClick, color = Color.Transparent) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = tint)
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge)
                Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun PasswordToolDialog(
    title: String,
    body: String,
    confirm: String,
    required: Boolean = false,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var pwd by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(body, style = MaterialTheme.typography.bodyMedium)
                PasswordField(pwd, { pwd = it }, label = if (required) "Password" else "Tag password (optional)")
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(pwd) }, enabled = !required || pwd.isNotBlank()) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
