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
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Contactless
import androidx.compose.material.icons.outlined.DeveloperBoard
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Nfc
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

private const val SOURCE_URL = "https://github.com/ChoiceZero/nfc-toolkit"

private class Feature(val icon: ImageVector, val title: String, val detail: String)

private val features = listOf(
    Feature(Icons.Outlined.Contactless, "Read", "UID, chip, NDEF records, password status, counter, signature and raw memory"),
    Feature(Icons.Outlined.EditNote, "Write", "Links, text, Wi-Fi, contacts, Bluetooth, Bitcoin and more, several records per message"),
    Feature(Icons.Outlined.Build, "Manage", "Erase, format, lock, passwords, cloning and a hex memory inspector"),
    Feature(Icons.Outlined.DeveloperBoard, "Advanced", "Tag emulation, batch writing, importing from tags and a raw command console"),
    Feature(Icons.Outlined.History, "Library", "Scan history and reusable templates, kept on this device"),
)

@Composable
fun AboutScreen(state: AppState, version: String) {
    val uriHandler = LocalUriHandler.current
    DetailScaffold("About", onBack = { state.pop() }) {
        Column(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            IconBadge(Icons.Outlined.Nfc, size = 72.dp)
            Spacer(Modifier.height(12.dp))
            Text("NFC Toolkit", style = MaterialTheme.typography.headlineSmall)
            if (version.isNotBlank()) {
                Text("Version $version", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "Read, write and manage NFC tags on Android and iOS.",
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
            )
        }

        SectionCard(title = "Features") {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                features.forEach { f ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconBadge(f.icon, size = 36.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(f.title, style = MaterialTheme.typography.titleSmall)
                            Text(f.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }

        SectionCard(title = "Project") {
            Text(
                "One Kotlin Multiplatform codebase with a Compose Multiplatform UI. NTAG and Ultralight commands are " +
                    "shared, on top of native NFC layers (NfcAdapter on Android, CoreNFC on iOS). Everything stays on " +
                    "this device; the app has no account and sends nothing anywhere.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Spacer(Modifier.height(14.dp))
            OutlinedButton(onClick = { uriHandler.openUri(SOURCE_URL) }, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.AutoMirrored.Outlined.OpenInNew, null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Source code on GitHub")
            }
        }
    }
}
