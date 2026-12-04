package dev.nfctoolkit.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bluetooth
import androidx.compose.material.icons.outlined.CurrencyBitcoin
import androidx.compose.material.icons.outlined.Directions
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.LocalHospital
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Streetview
import androidx.compose.material.icons.outlined.TravelExplore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.nfctoolkit.ndef.Presets
import dev.nfctoolkit.ndef.RecordDraft

internal class PresetField(val label: String, val keyboard: KeyboardType = KeyboardType.Text, val hint: String? = null)

/** Ready-made record types offered on the Write tab; each produces an ordinary, editable record. */
internal enum class RecordPreset(
    val title: String,
    val subtitle: String,
    val icon: ImageVector,
    val fields: List<PresetField>,
    val options: List<String> = emptyList(),
) {
    Search("Search", "Link to a web or YouTube search", Icons.Outlined.Search,
        listOf(PresetField("Search for")), Presets.SearchEngine.entries.map { it.label }),
    Social("Social network", "Link to a profile", Icons.Outlined.Groups,
        listOf(PresetField("Username", hint = "without the @")), Presets.SocialNetwork.entries.map { it.label }),
    Navigation("Navigation", "Start directions to a place in Google Maps", Icons.Outlined.Directions,
        listOf(PresetField("Destination", hint = "Address or place name")), Presets.TravelMode.entries.map { it.label }),
    Address("Address", "Show an address on the map", Icons.Outlined.Flag,
        listOf(PresetField("Address"))),
    Nearby("Nearby search", "Points of interest around a place", Icons.Outlined.TravelExplore,
        listOf(PresetField("Look for", hint = "e.g. pharmacies"), PresetField("Near (optional)", hint = "e.g. Bilbao"))),
    StreetView("Street View", "Open Street View at coordinates", Icons.Outlined.Streetview,
        listOf(PresetField("Latitude", KeyboardType.Decimal), PresetField("Longitude", KeyboardType.Decimal))),
    Bitcoin("Bitcoin", "Payment request (BIP 21)", Icons.Outlined.CurrencyBitcoin,
        listOf(PresetField("Address"), PresetField("Amount in BTC (optional)", KeyboardType.Decimal), PresetField("Label (optional)"))),
    Bluetooth("Bluetooth", "Tap-to-pair with a Bluetooth device", Icons.Outlined.Bluetooth,
        listOf(PresetField("Device address", hint = "AA:BB:CC:DD:EE:FF"), PresetField("Device name (optional)"))),
    Emergency("Emergency", "Medical and contact information", Icons.Outlined.LocalHospital,
        listOf(
            PresetField("Name"),
            PresetField("Blood type (optional)"),
            PresetField("Allergies (optional)"),
            PresetField("Medication (optional)"),
            PresetField("Contact name (optional)"),
            PresetField("Contact phone (optional)", KeyboardType.Phone),
        )),
    ;

    fun build(v: List<String>, option: Int): RecordDraft = when (this) {
        Search -> Presets.search(v[0], Presets.SearchEngine.entries[option])
        Social -> Presets.social(Presets.SocialNetwork.entries[option], v[0])
        Navigation -> Presets.navigation(v[0], Presets.TravelMode.entries[option])
        Address -> Presets.address(v[0])
        Nearby -> Presets.nearby(v[0], v[1])
        StreetView -> Presets.streetView(v[0], v[1])
        Bitcoin -> Presets.bitcoin(v[0], v[1], v[2])
        Bluetooth -> Presets.bluetooth(v[0], v[1])
        Emergency -> Presets.emergency(v[0], v[1], v[2], v[3], v[4], v[5])
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PresetDialog(preset: RecordPreset, onDismiss: () -> Unit, onAdd: (RecordDraft) -> Unit) {
    val values = remember(preset) { mutableStateListOf(*Array(preset.fields.size) { "" }) }
    var option by remember(preset) { mutableIntStateOf(0) }
    var error by remember(preset) { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(preset.icon, null) },
        title = { Text(preset.title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (preset.options.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        preset.options.forEachIndexed { i, label ->
                            FilterChip(selected = option == i, onClick = { option = i }, label = { Text(label) })
                        }
                    }
                }
                preset.fields.forEachIndexed { i, f ->
                    OutlinedTextField(
                        value = values[i],
                        onValueChange = { values[i] = it; error = null },
                        label = { Text(f.label) },
                        placeholder = f.hint?.let { h -> { Text(h) } },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = f.keyboard),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                runCatching { preset.build(values.toList(), option) }
                    .onSuccess(onAdd)
                    .onFailure { error = it.message ?: "Invalid input" }
            }) { Text("Add to draft") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
