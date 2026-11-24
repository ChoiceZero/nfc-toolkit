package dev.nfctoolkit.ndef

/** Builders and decoders for the standard NDEF record types. */
object Records {

    /** URI identifier codes from the NFC Forum URI RTD. Index = code. */
    val URI_PREFIXES = listOf(
        "", "http://www.", "https://www.", "http://", "https://", "tel:", "mailto:",
        "ftp://anonymous:anonymous@", "ftp://ftp.", "ftps://", "sftp://", "smb://", "nfs://", "ftp://",
        "dav://", "news:", "telnet://", "imap:", "rtsp://", "urn:", "pop:", "sip:", "sips:", "tftp:",
        "btspp://", "btl2cap://", "btgoep://", "tcpobex://", "irdaobex://", "file://", "urn:epc:id:",
        "urn:epc:tag:", "urn:epc:pat:", "urn:epc:raw:", "urn:epc:", "urn:nfc:",
    )

    const val MIME_WIFI = "application/vnd.wfa.wsc"
    const val MIME_VCARD = "text/vcard"
    const val AAR_TYPE = "android.com:pkg"

    // ---- URI ---------------------------------------------------------------------------------

    fun uri(uri: String): NdefRecord {
        var code = 0
        var best = 0
        URI_PREFIXES.forEachIndexed { i, prefix ->
            if (i > 0 && prefix.length > best && uri.startsWith(prefix, ignoreCase = false)) {
                code = i
                best = prefix.length
            }
        }
        val rest = uri.substring(best).encodeToByteArray()
        val payload = ByteArray(rest.size + 1)
        payload[0] = code.toByte()
        rest.copyInto(payload, 1)
        return NdefRecord(Tnf.WELL_KNOWN, NdefRecord.RTD_URI, payload = payload)
    }

    fun decodeUri(record: NdefRecord): String? = when {
        record.tnf == Tnf.WELL_KNOWN && record.type.contentEquals(NdefRecord.RTD_URI) -> {
            if (record.payload.isEmpty()) null
            else {
                val prefix = URI_PREFIXES.getOrElse(record.payload[0].u()) { "" }
                prefix + record.payload.copyOfRange(1, record.payload.size).decodeToString()
            }
        }
        record.tnf == Tnf.ABSOLUTE_URI -> record.type.decodeToString()
        record.tnf == Tnf.WELL_KNOWN && record.type.contentEquals(NdefRecord.RTD_SMART_POSTER) ->
            decodeSmartPoster(record)?.uri
        else -> null
    }

    // ---- Text --------------------------------------------------------------------------------

    fun text(text: String, languageCode: String = "en"): NdefRecord {
        val lang = languageCode.encodeToByteArray()
        require(lang.size < 64) { "Language code too long" }
        val body = text.encodeToByteArray()
        val payload = ByteWriter(1 + lang.size + body.size).byte(lang.size).bytes(lang).bytes(body).toByteArray()
        return NdefRecord(Tnf.WELL_KNOWN, NdefRecord.RTD_TEXT, payload = payload)
    }

    data class Text(val text: String, val languageCode: String, val utf16: Boolean)

    fun decodeText(record: NdefRecord): Text? {
        if (record.tnf != Tnf.WELL_KNOWN || !record.type.contentEquals(NdefRecord.RTD_TEXT)) return null
        val p = record.payload
        if (p.isEmpty()) return Text("", "", false)
        val status = p[0].u()
        val utf16 = status and 0x80 != 0
        val langLen = status and 0x3F
        if (1 + langLen > p.size) return null
        val lang = p.copyOfRange(1, 1 + langLen).decodeToString()
        val body = p.copyOfRange(1 + langLen, p.size)
        return Text(if (utf16) decodeUtf16(body) else body.decodeToString(), lang, utf16)
    }

    // ---- MIME / external / AAR ---------------------------------------------------------------

    fun mime(mimeType: String, payload: ByteArray): NdefRecord =
        NdefRecord(Tnf.MIME_MEDIA, mimeType.trim().lowercase().encodeToByteArray(), payload = payload)

    fun external(domainAndType: String, payload: ByteArray): NdefRecord =
        NdefRecord(Tnf.EXTERNAL, domainAndType.trim().lowercase().encodeToByteArray(), payload = payload)

    /** Android Application Record: makes Android open (or install) the given package. */
    fun androidApp(packageName: String): NdefRecord = external(AAR_TYPE, packageName.trim().encodeToByteArray())

    fun decodeAndroidApp(record: NdefRecord): String? =
        if (record.tnf == Tnf.EXTERNAL && record.typeString == AAR_TYPE) record.payload.decodeToString() else null

    // ---- Smart poster ------------------------------------------------------------------------

    data class SmartPoster(val uri: String?, val title: String?, val action: Int?)

    fun smartPoster(uri: String, title: String?): NdefRecord {
        val inner = buildList {
            add(uri(uri))
            if (!title.isNullOrBlank()) add(text(title))
        }
        return NdefRecord(Tnf.WELL_KNOWN, NdefRecord.RTD_SMART_POSTER, payload = NdefMessage(inner).toByteArray())
    }

    fun decodeSmartPoster(record: NdefRecord): SmartPoster? {
        if (record.tnf != Tnf.WELL_KNOWN || !record.type.contentEquals(NdefRecord.RTD_SMART_POSTER)) return null
        val inner = runCatching { NdefCodec.decode(record.payload) }.getOrNull() ?: return SmartPoster(null, null, null)
        var uri: String? = null
        var title: String? = null
        var action: Int? = null
        for (r in inner.records) {
            when {
                r.tnf == Tnf.WELL_KNOWN && r.type.contentEquals(NdefRecord.RTD_URI) -> uri = decodeUri(r)
                r.tnf == Tnf.WELL_KNOWN && r.type.contentEquals(NdefRecord.RTD_TEXT) -> if (title == null) title = decodeText(r)?.text
                r.tnf == Tnf.WELL_KNOWN && r.type.contentEquals(NdefRecord.RTD_ACTION) -> action = r.payload.firstOrNull()?.u()
            }
        }
        return SmartPoster(uri, title, action)
    }
}

// ---- Wi-Fi Simple Configuration (WSC) ------------------------------------------------------------

enum class WifiSecurity(val label: String, val authType: Int, val encryptionType: Int) {
    WPA2_PERSONAL("WPA2 Personal", 0x0020, 0x0008),
    WPA_WPA2_PERSONAL("WPA/WPA2 Personal", 0x0022, 0x000C),
    OPEN("Open (no password)", 0x0001, 0x0001);

    companion object {
        fun fromAuthType(auth: Int): WifiSecurity = when {
            auth == 0x0001 -> OPEN
            auth and 0x0020 != 0 && auth and 0x0002 != 0 -> WPA_WPA2_PERSONAL
            auth and 0x0020 != 0 -> WPA2_PERSONAL
            auth and 0x0002 != 0 -> WPA_WPA2_PERSONAL
            else -> WPA2_PERSONAL
        }
    }
}

data class WifiCredential(val ssid: String, val password: String, val security: WifiSecurity)

/** Encoder/decoder for the `application/vnd.wfa.wsc` payload used by Wi-Fi provisioning tags. */
object WifiWsc {
    private const val VERSION = 0x104A
    private const val CREDENTIAL = 0x100E
    private const val NETWORK_INDEX = 0x1026
    private const val SSID = 0x1045
    private const val AUTH_TYPE = 0x1003
    private const val ENCRYPTION_TYPE = 0x100F
    private const val NETWORK_KEY = 0x1027
    private const val MAC_ADDRESS = 0x1020

    private fun ByteWriter.attr(id: Int, value: ByteArray) = short(id).short(value.size).bytes(value)

    fun encode(credential: WifiCredential): ByteArray {
        val key = if (credential.security == WifiSecurity.OPEN) ByteArray(0) else credential.password.encodeToByteArray()
        val inner = ByteWriter()
            .attr(NETWORK_INDEX, byteArrayOf(1))
            .attr(SSID, credential.ssid.encodeToByteArray())
            .attr(AUTH_TYPE, ByteWriter().short(credential.security.authType).toByteArray())
            .attr(ENCRYPTION_TYPE, ByteWriter().short(credential.security.encryptionType).toByteArray())
            .attr(NETWORK_KEY, key)
            .attr(MAC_ADDRESS, ByteArray(6) { 0xFF.toByte() })
            .toByteArray()
        return ByteWriter()
            .attr(VERSION, byteArrayOf(0x10))
            .attr(CREDENTIAL, inner)
            .toByteArray()
    }

    fun record(credential: WifiCredential): NdefRecord = Records.mime(Records.MIME_WIFI, encode(credential))

    private fun attributes(bytes: ByteArray): Map<Int, ByteArray> {
        val map = mutableMapOf<Int, ByteArray>()
        var pos = 0
        while (pos + 4 <= bytes.size) {
            val id = (bytes[pos].u() shl 8) or bytes[pos + 1].u()
            val len = (bytes[pos + 2].u() shl 8) or bytes[pos + 3].u()
            pos += 4
            if (pos + len > bytes.size) break
            map.getOrPut(id) { bytes.copyOfRange(pos, pos + len) }
            pos += len
        }
        return map
    }

    fun decode(payload: ByteArray): WifiCredential? {
        val top = attributes(payload)
        val cred = top[CREDENTIAL]?.let { attributes(it) } ?: top
        val ssid = cred[SSID]?.decodeToString() ?: return null
        val auth = cred[AUTH_TYPE]?.takeIf { it.size == 2 }?.let { (it[0].u() shl 8) or it[1].u() } ?: 0x0001
        val key = cred[NETWORK_KEY]?.decodeToString() ?: ""
        return WifiCredential(ssid, key, WifiSecurity.fromAuthType(auth))
    }
}

// ---- vCard -------------------------------------------------------------------------------------

data class Contact(
    val name: String = "",
    val phone: String = "",
    val email: String = "",
    val organization: String = "",
    val title: String = "",
    val url: String = "",
    val address: String = "",
)

object VCard {
    private fun esc(v: String) = v.replace("\\", "\\\\").replace("\n", "\\n").replace(",", "\\,").replace(";", "\\;")
    private fun unesc(v: String) = v.replace("\\n", "\n").replace("\\N", "\n").replace("\\,", ",").replace("\\;", ";").replace("\\\\", "\\")

    fun encode(c: Contact): String = buildString {
        append("BEGIN:VCARD\r\nVERSION:3.0\r\n")
        val parts = c.name.trim().split(Regex("\\s+"), limit = 2)
        val given = parts.getOrElse(0) { "" }
        val family = parts.getOrElse(1) { "" }
        append("N:${esc(family)};${esc(given)};;;\r\n")
        append("FN:${esc(c.name.trim())}\r\n")
        if (c.organization.isNotBlank()) append("ORG:${esc(c.organization.trim())}\r\n")
        if (c.title.isNotBlank()) append("TITLE:${esc(c.title.trim())}\r\n")
        if (c.phone.isNotBlank()) append("TEL;TYPE=CELL:${c.phone.trim()}\r\n")
        if (c.email.isNotBlank()) append("EMAIL;TYPE=INTERNET:${c.email.trim()}\r\n")
        if (c.url.isNotBlank()) append("URL:${c.url.trim()}\r\n")
        if (c.address.isNotBlank()) append("ADR;TYPE=WORK:;;${esc(c.address.trim())};;;;\r\n")
        append("END:VCARD\r\n")
    }

    fun record(c: Contact): NdefRecord = Records.mime(Records.MIME_VCARD, encode(c).encodeToByteArray())

    fun decode(text: String): Contact {
        // Unfold continuation lines (RFC 6350 3.2).
        val lines = text.replace("\r\n", "\n").replace("\n ", "").replace("\n\t", "").split("\n")
        var c = Contact()
        for (line in lines) {
            val colon = line.indexOf(':')
            if (colon <= 0) continue
            val key = line.substring(0, colon).substringBefore(';').uppercase().substringAfterLast('.')
            val value = line.substring(colon + 1)
            when (key) {
                "FN" -> c = c.copy(name = unesc(value))
                "N" -> if (c.name.isBlank()) {
                    val p = value.split(';')
                    c = c.copy(name = listOf(p.getOrElse(1) { "" }, p.getOrElse(0) { "" }).filter { it.isNotBlank() }.joinToString(" ") { unesc(it) })
                }
                "TEL" -> if (c.phone.isBlank()) c = c.copy(phone = value.removePrefix("tel:"))
                "EMAIL" -> if (c.email.isBlank()) c = c.copy(email = value)
                "ORG" -> c = c.copy(organization = unesc(value.replace(';', ' ').trim()))
                "TITLE" -> c = c.copy(title = unesc(value))
                "URL" -> if (c.url.isBlank()) c = c.copy(url = value)
                "ADR" -> if (c.address.isBlank()) c = c.copy(address = value.split(';').filter { it.isNotBlank() }.joinToString(", ") { unesc(it) })
            }
        }
        return c
    }
}
