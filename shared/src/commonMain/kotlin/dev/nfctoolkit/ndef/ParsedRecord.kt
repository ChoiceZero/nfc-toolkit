package dev.nfctoolkit.ndef

/** A record decoded into something a person can read, plus an editable draft that reproduces it. */
data class ParsedRecord(
    val kind: RecordKind,
    val title: String,
    val value: String,
    /** Extra label/value lines (language, security, MIME type…). */
    val details: List<Pair<String, String>> = emptyList(),
    /** A URI the UI can offer to open. */
    val openUri: String? = null,
    val draft: RecordDraft,
    val raw: NdefRecord,
)

object RecordParser {

    fun parse(message: NdefMessage): List<ParsedRecord> = message.records.map(::parse)

    fun parse(r: NdefRecord): ParsedRecord {
        val raw = RecordDraft.Raw.of(r)
        val base = listOf("Type" to typeLabel(r), "Payload" to "${r.payload.size} bytes")

        fun pr(kind: RecordKind, title: String, value: String, draft: RecordDraft, details: List<Pair<String, String>> = emptyList(), open: String? = null) =
            ParsedRecord(kind, title, value, details + base, open, draft, r)

        return when (r.tnf) {
            Tnf.EMPTY -> ParsedRecord(RecordKind.Empty, "Empty record", "No content", emptyList(), null, raw, r)

            Tnf.WELL_KNOWN -> when {
                r.type.contentEquals(NdefRecord.RTD_TEXT) -> {
                    val t = Records.decodeText(r)
                    if (t == null) pr(RecordKind.Raw, "Malformed text", r.payload.toHex(" "), raw)
                    else pr(
                        RecordKind.Text, "Text", t.text, RecordDraft.Text(t.text, t.languageCode.ifBlank { "en" }),
                        listOf("Language" to t.languageCode.ifBlank { "—" }, "Encoding" to if (t.utf16) "UTF-16" else "UTF-8"),
                    )
                }
                r.type.contentEquals(NdefRecord.RTD_URI) -> {
                    val uri = Records.decodeUri(r)
                    if (uri == null) pr(RecordKind.Raw, "Malformed URI", r.payload.toHex(" "), raw) else parseUri(uri, r)
                }
                r.type.contentEquals(NdefRecord.RTD_SMART_POSTER) -> {
                    val sp = Records.decodeSmartPoster(r)
                    val uri = sp?.uri
                    pr(
                        RecordKind.SmartPoster, sp?.title ?: "Smart poster", uri ?: "—",
                        if (uri != null) RecordDraft.Url(uri) else raw,
                        listOfNotNull(sp?.title?.let { "Title" to it }),
                        uri,
                    )
                }
                else -> pr(RecordKind.Raw, "Well-known “${r.typeString}”", previewPayload(r.payload), raw)
            }

            Tnf.MIME_MEDIA -> {
                val mime = r.typeString.lowercase()
                when {
                    mime == Records.MIME_WIFI -> {
                        val w = WifiWsc.decode(r.payload)
                        if (w == null) pr(RecordKind.Mime, "Wi-Fi (unreadable)", previewPayload(r.payload), raw)
                        else pr(
                            RecordKind.Wifi, "Wi-Fi network", w.ssid, RecordDraft.Wifi(w.ssid, w.password, w.security),
                            listOf("Security" to w.security.label, "Password" to w.password.ifEmpty { "—" }),
                        )
                    }
                    mime == Records.MIME_VCARD || mime == "text/x-vcard" -> {
                        val c = VCard.decode(r.payload.decodeToString())
                        pr(
                            RecordKind.Contact, "Contact", c.name.ifBlank { "Unnamed" },
                            RecordDraft.ContactCard(c.name, c.phone, c.email, c.organization, c.title, c.url, c.address),
                            listOf("Phone" to c.phone, "Email" to c.email, "Organization" to c.organization, "Title" to c.title, "Website" to c.url, "Address" to c.address)
                                .filter { it.second.isNotBlank() },
                        )
                    }
                    else -> {
                        val textual = isTextual(r.payload)
                        pr(
                            RecordKind.Mime, mime, previewPayload(r.payload),
                            if (textual) RecordDraft.Mime(mime, r.payload.decodeToString()) else raw,
                        )
                    }
                }
            }

            Tnf.ABSOLUTE_URI -> parseUri(r.typeString, r)

            Tnf.EXTERNAL -> {
                val pkg = Records.decodeAndroidApp(r)
                if (pkg != null) pr(RecordKind.App, "Android app", pkg, RecordDraft.AndroidApp(pkg))
                else pr(RecordKind.External, r.typeString, previewPayload(r.payload), raw)
            }

            else -> pr(RecordKind.Raw, Tnf.name(r.tnf), previewPayload(r.payload), raw)
        }
    }

    private fun parseUri(uri: String, r: NdefRecord): ParsedRecord {
        val base = listOf("Type" to typeLabel(r), "Payload" to "${r.payload.size} bytes")
        val lower = uri.lowercase()
        return when {
            lower.startsWith("tel:") -> {
                val n = uri.substring(4)
                ParsedRecord(RecordKind.Phone, "Phone number", n, base, uri, RecordDraft.Phone(n), r)
            }
            lower.startsWith("mailto:") -> {
                val rest = uri.substring(7)
                val addr = percentDecode(rest.substringBefore('?'))
                val q = query(rest)
                val subject = q["subject"] ?: ""
                val body = q["body"] ?: ""
                ParsedRecord(
                    RecordKind.Email, "Email", addr,
                    listOf("Subject" to subject, "Body" to body).filter { it.second.isNotBlank() } + base,
                    uri, RecordDraft.Email(addr, subject, body), r,
                )
            }
            lower.startsWith("sms:") || lower.startsWith("smsto:") -> {
                val rest = uri.substringAfter(':')
                val number = rest.substringBefore('?')
                val body = query(rest)["body"] ?: ""
                ParsedRecord(
                    RecordKind.Sms, "SMS", number, listOf("Message" to body).filter { it.second.isNotBlank() } + base,
                    uri, RecordDraft.Sms(number, body), r,
                )
            }
            lower.startsWith("geo:") -> {
                val coords = uri.substring(4).substringBefore('?').substringBefore(';').split(',')
                val lat = coords.getOrElse(0) { "" }
                val lon = coords.getOrElse(1) { "" }
                ParsedRecord(RecordKind.Location, "Location", "$lat, $lon", base, uri, RecordDraft.Location(lat, lon, webLink = false), r)
            }
            else -> {
                val map = Regex("^https://maps\\.google\\.com/\\?q=(-?[\\d.]+),(-?[\\d.]+)$").find(uri)
                if (map != null) {
                    val (lat, lon) = map.destructured
                    ParsedRecord(RecordKind.Location, "Location", "$lat, $lon", base, uri, RecordDraft.Location(lat, lon, webLink = true), r)
                } else {
                    ParsedRecord(RecordKind.Url, "Link", uri, base, uri, RecordDraft.Url(uri), r)
                }
            }
        }
    }

    private fun query(s: String): Map<String, String> {
        val q = s.substringAfter('?', "")
        if (q.isEmpty()) return emptyMap()
        return q.split('&').mapNotNull {
            val k = it.substringBefore('=', "")
            if (k.isEmpty()) null else k.lowercase() to percentDecode(it.substringAfter('='))
        }.toMap()
    }

    fun typeLabel(r: NdefRecord): String = when (r.tnf) {
        Tnf.EMPTY -> "Empty"
        Tnf.WELL_KNOWN -> "urn:nfc:wkt:${r.typeString}"
        Tnf.MIME_MEDIA -> r.typeString
        Tnf.ABSOLUTE_URI -> "Absolute URI"
        Tnf.EXTERNAL -> "urn:nfc:ext:${r.typeString}"
        else -> Tnf.name(r.tnf)
    }

    private fun isTextual(b: ByteArray): Boolean {
        if (b.isEmpty()) return true
        val s = b.decodeToString()
        return '�' !in s && s.all { it == '\n' || it == '\r' || it == '\t' || it >= ' ' }
    }

    private fun previewPayload(b: ByteArray): String = when {
        b.isEmpty() -> "(no payload)"
        isTextual(b) -> b.decodeToString().take(500)
        else -> b.copyOf(minOf(b.size, 64)).toHex(" ") + if (b.size > 64) " …" else ""
    }
}
