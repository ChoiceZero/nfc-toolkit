package dev.nfctoolkit.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.nfctoolkit.ndef.RecordDraft
import dev.nfctoolkit.ndef.Tnf
import dev.nfctoolkit.ndef.WifiSecurity

@Composable
fun RecordEditorScreen(state: AppState, screen: Screen.EditRecord) {
    var draft by remember(screen) { mutableStateOf(screen.draft) }
    var showErrors by remember(screen) { mutableStateOf(false) }
    val error = draft.validate()
    val size = if (error == null) runCatching { draft.toRecord().payload.size }.getOrNull() else null

    DetailScaffold(
        title = (if (screen.index == null) "Add " else "Edit ") + draft.kind.label,
        onBack = { state.pop() },
        actions = {
            TextButton(onClick = {
                if (error != null) showErrors = true
                else {
                    state.upsertRecord(screen.index, draft)
                    state.pop()
                }
            }) { Text("Save") }
        },
    ) {
        RecordForm(draft) { draft = it }
        if (showErrors && error != null) {
            Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
        } else if (size != null) {
            Text("Payload: $size bytes", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun Field(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    keyboard: KeyboardType = KeyboardType.Text,
    singleLine: Boolean = true,
    capitalization: KeyboardCapitalization = KeyboardCapitalization.None,
    supporting: String? = null,
    mono: Boolean = false,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = singleLine,
        minLines = if (singleLine) 1 else 3,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard, capitalization = capitalization),
        supportingText = supporting?.let { { Text(it) } },
        textStyle = if (mono) Mono else MaterialTheme.typography.bodyLarge,
        modifier = Modifier.fillMaxWidth().then(if (singleLine) Modifier else Modifier.heightIn(min = 110.dp)),
    )
}

@Composable
private fun Note(text: String) {
    Row(verticalAlignment = Alignment.Top) {
        Icon(Icons.Outlined.Info, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(8.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Switch(checked, onChange)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RecordForm(draft: RecordDraft, onChange: (RecordDraft) -> Unit) {
    when (draft) {
        is RecordDraft.Text -> {
            Field(draft.text, { onChange(draft.copy(text = it)) }, "Text", singleLine = false, capitalization = KeyboardCapitalization.Sentences)
            Field(draft.language, { onChange(draft.copy(language = it.take(8))) }, "Language code", supporting = "IANA language tag, e.g. en, es, de-CH")
        }
        is RecordDraft.Url -> {
            Field(draft.url, { onChange(draft.copy(url = it)) }, "Link", KeyboardType.Uri)
            val current = listOf("https://www.", "https://", "http://").firstOrNull { draft.url.startsWith(it) }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("https://", "http://", "https://www.").forEach { p ->
                    FilterChip(selected = current == p, onClick = {
                        val rest = draft.url.removePrefix("https://www.").removePrefix("https://").removePrefix("http://")
                        onChange(draft.copy(url = p + rest))
                    }, label = { Text(p) })
                }
            }
            Note("Links open on both iPhone and Android when the tag is tapped.")
        }
        is RecordDraft.Phone -> Field(draft.number, { onChange(draft.copy(number = it)) }, "Phone number", KeyboardType.Phone, supporting = "Include the country code, e.g. +34 600 000 000")
        is RecordDraft.Email -> {
            Field(draft.address, { onChange(draft.copy(address = it)) }, "To", KeyboardType.Email)
            Field(draft.subject, { onChange(draft.copy(subject = it)) }, "Subject", capitalization = KeyboardCapitalization.Sentences)
            Field(draft.body, { onChange(draft.copy(body = it)) }, "Message", singleLine = false, capitalization = KeyboardCapitalization.Sentences)
        }
        is RecordDraft.Sms -> {
            Field(draft.number, { onChange(draft.copy(number = it)) }, "Phone number", KeyboardType.Phone)
            Field(draft.body, { onChange(draft.copy(body = it)) }, "Message", singleLine = false, capitalization = KeyboardCapitalization.Sentences)
        }
        is RecordDraft.Location -> {
            Field(draft.latitude, { onChange(draft.copy(latitude = it)) }, "Latitude", KeyboardType.Decimal, supporting = "e.g. 40.4168")
            Field(draft.longitude, { onChange(draft.copy(longitude = it)) }, "Longitude", KeyboardType.Decimal, supporting = "e.g. -3.7038")
            SwitchRow("Use a web map link", draft.webLink) { onChange(draft.copy(webLink = it)) }
            Note(if (draft.webLink) "Writes a maps link that opens on iPhone and Android." else "Writes a geo: URI. Android opens it in a maps app; iPhone ignores it.")
        }
        is RecordDraft.Wifi -> {
            Field(draft.ssid, { onChange(draft.copy(ssid = it)) }, "Network name (SSID)")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                WifiSecurity.entries.forEach { s ->
                    FilterChip(selected = draft.security == s, onClick = { onChange(draft.copy(security = s)) }, label = { Text(s.label) })
                }
            }
            if (draft.security != WifiSecurity.OPEN) {
                Field(draft.password, { onChange(draft.copy(password = it)) }, "Password", KeyboardType.Password)
            }
            Note("Android offers to join the network when it reads this tag. iPhone shows the record but cannot join automatically.")
        }
        is RecordDraft.ContactCard -> {
            Field(draft.name, { onChange(draft.copy(name = it)) }, "Full name", capitalization = KeyboardCapitalization.Words)
            Field(draft.phone, { onChange(draft.copy(phone = it)) }, "Phone", KeyboardType.Phone)
            Field(draft.email, { onChange(draft.copy(email = it)) }, "Email", KeyboardType.Email)
            Field(draft.organization, { onChange(draft.copy(organization = it)) }, "Company", capitalization = KeyboardCapitalization.Words)
            Field(draft.title, { onChange(draft.copy(title = it)) }, "Job title", capitalization = KeyboardCapitalization.Words)
            Field(draft.url, { onChange(draft.copy(url = it)) }, "Website", KeyboardType.Uri)
            Field(draft.address, { onChange(draft.copy(address = it)) }, "Address", capitalization = KeyboardCapitalization.Words)
            Note("Saved as a vCard 3.0. Contacts can use a lot of space — check the size against your tag.")
        }
        is RecordDraft.AndroidApp -> {
            Field(draft.packageName, { onChange(draft.copy(packageName = it.trim())) }, "Package name", KeyboardType.Uri, supporting = "e.g. com.spotify.music")
            Note("Android Application Record: Android opens this app (or its Play Store page). iPhone ignores it — add a link record too if needed.")
        }
        is RecordDraft.Mime -> {
            Field(draft.mimeType, { onChange(draft.copy(mimeType = it.trim())) }, "MIME type", KeyboardType.Uri)
            Field(draft.content, { onChange(draft.copy(content = it)) }, "Content (UTF-8)", singleLine = false)
        }
        is RecordDraft.Raw -> {
            Text("Type Name Format", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                (0..5).forEach { tnf ->
                    FilterChip(selected = draft.tnf == tnf, onClick = { onChange(draft.copy(tnf = tnf)) }, label = { Text("$tnf · ${Tnf.name(tnf)}") })
                }
            }
            SwitchRow("Type is text", draft.typeIsText) { onChange(draft.copy(typeIsText = it)) }
            Field(draft.type, { onChange(draft.copy(type = it)) }, if (draft.typeIsText) "Type (e.g. example.com:thing)" else "Type (hex)", mono = !draft.typeIsText)
            Field(draft.idHex, { onChange(draft.copy(idHex = it)) }, "ID (hex, optional)", mono = true)
            Field(draft.payloadHex, { onChange(draft.copy(payloadHex = it)) }, "Payload (hex)", singleLine = false, mono = true)
        }
    }
}
