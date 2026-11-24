package dev.nfctoolkit.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Nfc
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.nfctoolkit.ndef.RecordParser

@Composable
fun HistoryScreen(state: AppState) {
    var confirmClear by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ScreenTitle("History", if (state.history.isEmpty()) null else "${state.history.size} scans saved on this device") {
            if (state.history.isNotEmpty()) IconButton(onClick = { confirmClear = true }) { Icon(Icons.Outlined.DeleteSweep, "Clear history") }
        }
        if (state.history.isEmpty()) {
            EmptyState(Icons.Outlined.History, "No scans yet", "Every tag you read is kept here so you can review it or write its content to another tag.")
        }
        state.history.forEach { entry ->
            val snap = entry.snapshot
            val first = remember(snap) { snap.message?.records?.firstOrNull()?.let { RecordParser.parse(it) } }
            Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth()) {
                Row(
                    Modifier.clickable { state.push(Screen.TagDetail(snap, entry.timestamp)) }.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconBadge(first?.kind?.icon() ?: Icons.Outlined.Nfc)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(snap.typeLabel, style = MaterialTheme.typography.titleSmall)
                        Text(
                            first?.value ?: if (snap.ndef == null) "No NDEF" else "Empty",
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            "${formatTimestamp(entry.timestamp)} · ${prettyHex(snap.uidHex)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
        Spacer(Modifier.size(8.dp))
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Clear history?") },
            text = { Text("All ${state.history.size} saved scans will be deleted from this device.") },
            confirmButton = { TextButton(onClick = { state.clearHistory(); confirmClear = false }) { Text("Clear") } },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } },
        )
    }
}

@Composable
fun TagDetailScreen(state: AppState, screen: Screen.TagDetail) {
    val entry = state.history.firstOrNull { it.timestamp == screen.timestamp }
    DetailScaffold(
        title = screen.timestamp?.let { formatTimestamp(it) } ?: "Tag",
        onBack = { state.pop() },
        actions = {
            if (entry != null) IconButton(onClick = { state.deleteHistory(entry); state.pop() }) { Icon(Icons.Outlined.Delete, "Delete") }
        },
    ) {
        TagDetails(state, screen.snapshot)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MemoryScreen(state: AppState, screen: Screen.Memory) {
    val snap = screen.snapshot
    val dump = snap.memory ?: return
    val copy = rememberCopy(state)
    val cs = MaterialTheme.colorScheme
    val total = dump.totalPages

    fun region(page: Int): Pair<String, Color> = when {
        page <= 1 -> "UID" to cs.secondaryContainer
        page == 2 -> "UID / lock" to cs.secondaryContainer
        page == 3 -> "CC" to cs.tertiaryContainer
        total > 0 && page >= total - 4 -> "Config" to cs.errorContainer
        total > 0 && page == total - 5 -> "Lock" to cs.secondaryContainer
        else -> "User" to Color.Transparent
    }

    DetailScaffold(
        title = "Memory",
        onBack = { state.pop() },
        actions = {
            IconButton(onClick = {
                copy("Memory dump", dump.pages.mapIndexed { i, p -> "${i.toString(16).uppercase().padStart(2, '0')}: ${p.chunked(2).joinToString(" ")}" }.joinToString("\n"))
            }) { Icon(Icons.Outlined.ContentCopy, "Copy dump") }
        },
    ) {
        SectionCard {
            Text(snap.typeLabel, style = MaterialTheme.typography.titleLarge)
            Text(
                "${dump.pages.size}${if (total > 0) " of $total" else ""} pages read · ${prettyHex(snap.uidHex)}",
                style = MaterialTheme.typography.bodyMedium,
                color = cs.onSurfaceVariant,
            )
            if (total > 0 && dump.pages.size < total) {
                Text("Pages after ${dump.pages.size - 1} are read-protected.", style = MaterialTheme.typography.bodySmall, color = cs.error)
            }
            Spacer(Modifier.size(10.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Pill("UID / lock", cs.secondaryContainer, cs.onSecondaryContainer)
                Pill("Capability container", cs.tertiaryContainer, cs.onTertiaryContainer)
                Pill("Configuration", cs.errorContainer, cs.onErrorContainer)
                Pill("User data", cs.surfaceContainerHighest, cs.onSurface)
            }
        }
        SectionCard(contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 8.dp, horizontal = 8.dp)) {
            Column(Modifier.horizontalScroll(rememberScrollState())) {
                dump.pages.forEachIndexed { i, hex ->
                    val (_, bg) = region(i)
                    val bytes = hex.chunked(2)
                    val ascii = bytes.joinToString("") { b -> b.toInt(16).let { if (it in 0x20..0x7E) it.toChar().toString() else "·" } }
                    Row(
                        Modifier.background(bg, MaterialTheme.shapes.extraSmall).padding(horizontal = 8.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(i.toString(16).uppercase().padStart(2, '0'), style = MonoSmall, modifier = Modifier.width(30.dp))
                        Text(i.toString().padStart(3, ' '), style = MonoSmall, modifier = Modifier.width(38.dp))
                        Text(bytes.joinToString(" "), style = Mono, modifier = Modifier.width(110.dp))
                        Text(ascii, style = MonoSmall)
                    }
                }
            }
        }
    }
}
