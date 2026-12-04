package dev.nfctoolkit.ndef

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

enum class RecordKind(val label: String) {
    Text("Text"),
    Url("Link"),
    Phone("Phone"),
    Email("Email"),
    Sms("SMS"),
    Location("Location"),
    Wifi("Wi-Fi"),
    Contact("Contact"),
    App("Android app"),
    Mime("MIME data"),
    SmartPoster("Smart poster"),
    External("External"),
    Empty("Empty"),
    Raw("Raw record"),
}

/**
 * An editable, serializable description of one record. Drafts are what the Write screen edits and
 * what templates store; [toRecord] turns them into bytes.
 */
@Serializable
sealed interface RecordDraft {
    val kind: RecordKind

    /** Human readable one-liner shown in lists. */
    val summary: String

    /** Returns a user-facing validation error, or null if the draft can be written. */
    fun validate(): String?

    fun toRecord(): NdefRecord

    @Serializable @SerialName("text")
    data class Text(val text: String = "", val language: String = "en") : RecordDraft {
        override val kind get() = RecordKind.Text
        override val summary get() = text
        override fun validate() = when {
            text.isEmpty() -> "Enter some text"
            language.isBlank() || language.length > 63 -> "Invalid language code"
            else -> null
        }
        override fun toRecord() = Records.text(text, language.trim())
    }

    @Serializable @SerialName("url")
    data class Url(val url: String = "https://") : RecordDraft {
        override val kind get() = RecordKind.Url
        override val summary get() = url
        override fun validate() = if (url.isBlank() || url == "https://" || !url.contains(':')) "Enter a full link, e.g. https://example.com" else null
        override fun toRecord() = Records.uri(url.trim())
    }

    @Serializable @SerialName("phone")
    data class Phone(val number: String = "") : RecordDraft {
        override val kind get() = RecordKind.Phone
        override val summary get() = number
        override fun validate() = if (number.none { it.isDigit() }) "Enter a phone number" else null
        override fun toRecord() = Records.uri("tel:" + number.filter { it.isDigit() || it in "+*#" })
    }

    @Serializable @SerialName("email")
    data class Email(val address: String = "", val subject: String = "", val body: String = "") : RecordDraft {
        override val kind get() = RecordKind.Email
        override val summary get() = address
        override fun validate() = if (!address.contains('@')) "Enter an email address" else null
        override fun toRecord(): NdefRecord {
            val query = buildList {
                if (subject.isNotBlank()) add("subject=" + percentEncode(subject))
                if (body.isNotBlank()) add("body=" + percentEncode(body))
            }
            val q = if (query.isEmpty()) "" else "?" + query.joinToString("&")
            return Records.uri("mailto:" + address.trim() + q)
        }
    }

    @Serializable @SerialName("sms")
    data class Sms(val number: String = "", val body: String = "") : RecordDraft {
        override val kind get() = RecordKind.Sms
        override val summary get() = if (body.isBlank()) number else "$number · $body"
        override fun validate() = if (number.none { it.isDigit() }) "Enter a phone number" else null
        override fun toRecord(): NdefRecord {
            val clean = number.filter { it.isDigit() || it == '+' }
            val q = if (body.isBlank()) "" else "?body=" + percentEncode(body)
            return Records.uri("sms:$clean$q")
        }
    }

    @Serializable @SerialName("location")
    data class Location(
        val latitude: String = "",
        val longitude: String = "",
        /** Write a https map link (opens on iPhone and Android) instead of a `geo:` URI (Android only). */
        val webLink: Boolean = true,
    ) : RecordDraft {
        override val kind get() = RecordKind.Location
        override val summary get() = "$latitude, $longitude"
        override fun validate(): String? {
            val lat = latitude.trim().toDoubleOrNull()
            val lon = longitude.trim().toDoubleOrNull()
            return when {
                lat == null || lat !in -90.0..90.0 -> "Latitude must be between -90 and 90"
                lon == null || lon !in -180.0..180.0 -> "Longitude must be between -180 and 180"
                else -> null
            }
        }
        override fun toRecord(): NdefRecord {
            val ll = "${latitude.trim()},${longitude.trim()}"
            return Records.uri(if (webLink) "https://maps.google.com/?q=$ll" else "geo:$ll")
        }
    }

    @Serializable @SerialName("wifi")
    data class Wifi(
        val ssid: String = "",
        val password: String = "",
        val security: WifiSecurity = WifiSecurity.WPA2_PERSONAL,
    ) : RecordDraft {
        override val kind get() = RecordKind.Wifi
        override val summary get() = "$ssid · ${security.label}"
        override fun validate() = when {
            ssid.isBlank() -> "Enter the network name (SSID)"
            ssid.encodeToByteArray().size > 32 -> "SSID can be at most 32 bytes"
            security != WifiSecurity.OPEN && password.length !in 8..63 -> "WPA passwords are 8–63 characters"
            else -> null
        }
        override fun toRecord() = WifiWsc.record(WifiCredential(ssid, password, security))
    }

    @Serializable @SerialName("contact")
    data class ContactCard(
        val name: String = "",
        val phone: String = "",
        val email: String = "",
        val organization: String = "",
        val title: String = "",
        val url: String = "",
        val address: String = "",
    ) : RecordDraft {
        override val kind get() = RecordKind.Contact
        override val summary get() = listOf(name, phone, email).filter { it.isNotBlank() }.joinToString(" · ")
        override fun validate() = if (name.isBlank()) "Enter a name" else null
        override fun toRecord() = VCard.record(Contact(name, phone, email, organization, title, url, address))
    }

    @Serializable @SerialName("app")
    data class AndroidApp(val packageName: String = "") : RecordDraft {
        override val kind get() = RecordKind.App
        override val summary get() = packageName
        override fun validate() =
            if (!Regex("^[a-zA-Z][\\w]*(\\.[a-zA-Z][\\w]*)+$").matches(packageName.trim())) "Enter a package name like com.example.app" else null
        override fun toRecord() = Records.androidApp(packageName)
    }

    @Serializable @SerialName("mime")
    data class Mime(val mimeType: String = "text/plain", val content: String = "") : RecordDraft {
        override val kind get() = RecordKind.Mime
        override val summary get() = "$mimeType · ${content.take(40)}"
        override fun validate() = if (!Regex("^[\\w.+-]+/[\\w.+-]+$").matches(mimeType.trim())) "Enter a MIME type like text/plain" else null
        override fun toRecord() = Records.mime(mimeType, content.encodeToByteArray())
    }

    /** Arbitrary record, stored as hex. Used to round-trip records the app does not model. */
    @Serializable @SerialName("raw")
    data class Raw(
        val tnf: Int = Tnf.EXTERNAL,
        // "type" is the JSON class discriminator of RecordDraft, so this field needs another name.
        @SerialName("recordType") val type: String = "",
        val idHex: String = "",
        val payloadHex: String = "",
        /** When true [type] is plain text (e.g. `example.com:mytype`), otherwise hex. */
        val typeIsText: Boolean = true,
    ) : RecordDraft {
        override val kind get() = RecordKind.Raw
        override val summary get() = "${Tnf.name(tnf)} · ${if (typeIsText) type else "0x$type"} · ${(payloadHex.length / 2)} B"
        override fun validate(): String? = when {
            tnf !in 0..5 -> "TNF must be 0–5"
            !typeIsText && type.hexToBytesOrNull() == null -> "Type is not valid hex"
            idHex.hexToBytesOrNull() == null -> "ID is not valid hex"
            payloadHex.hexToBytesOrNull() == null -> "Payload is not valid hex"
            tnf == Tnf.EMPTY && (type.isNotEmpty() || payloadHex.isNotEmpty()) -> "Empty records cannot have a type or payload"
            tnf != Tnf.EMPTY && tnf != Tnf.UNKNOWN && type.isEmpty() -> "This TNF needs a type"
            else -> null
        }
        override fun toRecord() = NdefRecord(
            tnf,
            if (typeIsText) type.encodeToByteArray() else type.hexToBytes(),
            idHex.hexToBytes(),
            payloadHex.hexToBytes(),
        )

        companion object {
            fun of(r: NdefRecord): Raw {
                val printable = r.type.all { it.u() in 0x20..0x7E }
                return Raw(r.tnf, if (printable) r.typeString else r.type.toHex(), r.id.toHex(), r.payload.toHex(), printable)
            }
        }
    }

    companion object {
        /** Blank draft for each kind the editor offers. */
        fun blank(kind: RecordKind): RecordDraft = when (kind) {
            RecordKind.Text -> Text()
            RecordKind.Url, RecordKind.SmartPoster -> Url()
            RecordKind.Phone -> Phone()
            RecordKind.Email -> Email()
            RecordKind.Sms -> Sms()
            RecordKind.Location -> Location()
            RecordKind.Wifi -> Wifi()
            RecordKind.Contact -> ContactCard()
            RecordKind.App -> AndroidApp()
            RecordKind.Mime -> Mime()
            RecordKind.External, RecordKind.Empty, RecordKind.Raw -> Raw()
        }

        val editorKinds = listOf(
            RecordKind.Url, RecordKind.Text, RecordKind.Wifi, RecordKind.Contact, RecordKind.Phone,
            RecordKind.Email, RecordKind.Sms, RecordKind.Location, RecordKind.App, RecordKind.Mime, RecordKind.Raw,
        )
    }
}

fun List<RecordDraft>.toMessage(): NdefMessage = NdefMessage(map { it.toRecord() })
