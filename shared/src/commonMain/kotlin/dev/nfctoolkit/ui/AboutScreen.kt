package dev.nfctoolkit.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Nfc
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

private const val SOURCE_URL = "https://github.com/ChoiceZero/nfc-toolkit"

/** One tab of the app, with what it's for and how to use each of its functions. */
private class GuideTopic(val icon: ImageVector, val title: String, val summary: String, val steps: List<String>)

private val guide = listOf(
    GuideTopic(
        Icons.Outlined.Contactless, "Read", "See everything stored on a tag",
        listOf(
            "Tap Scan, then hold the tag against the back of the phone, near the camera, until it vibrates.",
            "You get the tag's UID, chip type, storage use and every NDEF record. Tap a record's Copy or Open to use its value.",
            "Edit & rewrite loads the records into the Write tab; Write to another tag copies them as they are.",
            "Memory shows a hex dump of every page on NTAG and Ultralight tags. Technical details lists the counter, signature and password status.",
        ),
    ),
    GuideTopic(
        Icons.Outlined.EditNote, "Write", "Compose a message and write it to a tag",
        listOf(
            "Pick a record type (link, text, Wi-Fi, contact, Bluetooth and more) or a ready-made one, fill it in and add it to the draft.",
            "Add record puts several records in one message. Use the arrows to reorder them and tap a record to change it.",
            "Turn on Lock after writing to make the tag read-only for good. This cannot be undone.",
            "The save icon keeps the draft as a template; the bookmarks icon opens your templates.",
        ),
    ),
    GuideTopic(
        Icons.Outlined.Build, "Tools", "Erase, protect and clone tags",
        listOf(
            "Copy tag: read a source tag, then write its content to as many target tags as you like.",
            "Erase leaves an empty message; Format prepares a factory-blank tag for NDEF.",
            "Inspect memory reads every page. A password unlocks read-protected pages.",
            "Set password protects writes (and optionally reads) on NTAG21x and Ultralight EV1. A lost password can't be recovered.",
            "Make read-only locks the tag forever.",
        ),
    ),
    GuideTopic(
        Icons.Outlined.DeveloperBoard, "Advanced", "Batch writing, emulation and raw commands",
        listOf(
            "Write to many tags: read a tag once, then tap tag after tag to write copies until you press Stop.",
            "Emulate a tag (Android only): this phone acts as a tag holding your draft or a copied tag while the screen stays open.",
            "Import from a tag loads a tag's records into the editor to change them.",
            "Export templates copies them as text; Import templates adds them on another phone.",
            "Advanced NFC commands sends raw NFC-A or ISO-DEP commands in hex and shows each response.",
        ),
    ),
    GuideTopic(
        Icons.Outlined.History, "History", "Every tag you have read",
        listOf(
            "Each scan is saved on this device. Tap one to see its full details again or write its content to another tag.",
            "The clear button at the top deletes all saved scans.",
        ),
    ),
)

@Composable
fun AboutScreen(state: AppState, version: String) {
    val uriHandler = LocalUriHandler.current
    DetailScaffold("About & help", onBack = { state.pop() }) {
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

        SectionCard(title = "Getting started") {
            Text(
                "Turn on NFC in the phone's settings. To scan, hold the tag flat against the back of the phone, near " +
                    "the camera, and keep it still until the phone vibrates. On iPhone, the system scanning sheet " +
                    "tells you when to hold the tag.",
                style = MaterialTheme.typography.bodyMedium,
            )
        }

        SectionCard(title = "How to use", contentPadding = PaddingValues(vertical = 8.dp), titleInset = 16.dp) {
            guide.forEach { GuideRow(it) }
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

/** A tab's row in the guide: tap it to show or hide the steps. */
@Composable
private fun GuideRow(topic: GuideTopic) {
    var expanded by rememberSaveable(topic.title) { mutableStateOf(false) }
    val rotation by animateFloatAsState(if (expanded) 180f else 0f, label = "chevron")
    val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth()
                .clickable(role = Role.Button, onClickLabel = if (expanded) "Hide steps" else "Show steps") { expanded = !expanded }
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconBadge(topic.icon, size = 36.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(topic.title, style = MaterialTheme.typography.titleSmall)
                Text(topic.summary, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            }
            Icon(Icons.Outlined.ExpandMore, null, Modifier.rotate(rotation), tint = cs.onSurfaceVariant)
        }
        AnimatedVisibility(expanded) {
            Column(
                Modifier.fillMaxWidth().padding(start = 64.dp, end = 16.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                topic.steps.forEach { step ->
                    Row {
                        Text("•", style = MaterialTheme.typography.bodyMedium, color = cs.primary)
                        Spacer(Modifier.width(8.dp))
                        Text(step, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
}
