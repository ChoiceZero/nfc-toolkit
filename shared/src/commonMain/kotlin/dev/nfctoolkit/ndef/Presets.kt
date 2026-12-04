package dev.nfctoolkit.ndef

/**
 * Ready-made records for common uses (search, navigation, Bitcoin, Bluetooth pairing…). Each builder
 * returns an ordinary [RecordDraft], so the result can be edited and saved like any other record.
 * Builders throw [IllegalArgumentException] with a user-presentable message on invalid input.
 */
object Presets {

    enum class SearchEngine(val label: String, val prefix: String) {
        Google("Google", "https://www.google.com/search?q="),
        DuckDuckGo("DuckDuckGo", "https://duckduckgo.com/?q="),
        Bing("Bing", "https://www.bing.com/search?q="),
        YouTube("YouTube", "https://www.youtube.com/results?search_query="),
    }

    enum class SocialNetwork(val label: String, val prefix: String) {
        Instagram("Instagram", "https://www.instagram.com/"),
        X("X", "https://x.com/"),
        TikTok("TikTok", "https://www.tiktok.com/@"),
        YouTube("YouTube", "https://www.youtube.com/@"),
        Facebook("Facebook", "https://www.facebook.com/"),
        LinkedIn("LinkedIn", "https://www.linkedin.com/in/"),
        GitHub("GitHub", "https://github.com/"),
        Threads("Threads", "https://www.threads.net/@"),
    }

    enum class TravelMode(val label: String, val value: String) {
        Driving("Driving", "driving"),
        Walking("Walking", "walking"),
        Transit("Transit", "transit"),
        Cycling("Cycling", "bicycling"),
    }

    const val MIME_BLUETOOTH_OOB = "application/vnd.bluetooth.ep.oob"

    private fun required(value: String, message: String): String = value.trim().also { require(it.isNotEmpty()) { message } }

    fun search(query: String, engine: SearchEngine = SearchEngine.Google): RecordDraft.Url =
        RecordDraft.Url(engine.prefix + percentEncode(required(query, "Enter what to search for")))

    /** Starts turn-by-turn navigation (Google Maps universal link: opens the app on Android and iPhone). */
    fun navigation(destination: String, mode: TravelMode = TravelMode.Driving): RecordDraft.Url {
        val d = percentEncode(required(destination, "Enter a destination"))
        return RecordDraft.Url("https://www.google.com/maps/dir/?api=1&destination=$d&travelmode=${mode.value}")
    }

    fun address(address: String): RecordDraft.Url =
        RecordDraft.Url("https://www.google.com/maps/search/?api=1&query=" + percentEncode(required(address, "Enter an address")))

    /** Points of interest around a place, e.g. "restaurants" near "Madrid". */
    fun nearby(what: String, near: String): RecordDraft.Url {
        val q = required(what, "Enter what to look for") + (near.trim().takeIf { it.isNotEmpty() }?.let { " near $it" } ?: "")
        return RecordDraft.Url("https://www.google.com/maps/search/?api=1&query=" + percentEncode(q))
    }

    fun streetView(latitude: String, longitude: String): RecordDraft.Url {
        val lat = latitude.trim().toDoubleOrNull()
        val lon = longitude.trim().toDoubleOrNull()
        require(lat != null && lat in -90.0..90.0) { "Latitude must be between -90 and 90" }
        require(lon != null && lon in -180.0..180.0) { "Longitude must be between -180 and 180" }
        return RecordDraft.Url("https://www.google.com/maps/@?api=1&map_action=pano&viewpoint=${latitude.trim()},${longitude.trim()}")
    }

    fun social(network: SocialNetwork, username: String): RecordDraft.Url {
        val user = required(username, "Enter a username").removePrefix("@")
        require(user.none { it.isWhitespace() || it == '/' }) { "Usernames can't contain spaces or slashes" }
        return RecordDraft.Url(network.prefix + percentEncode(user))
    }

    /** BIP 21 payment URI. */
    fun bitcoin(address: String, amount: String = "", label: String = "", message: String = ""): RecordDraft.Url {
        val addr = required(address, "Enter a Bitcoin address")
        require(addr.length in 26..90 && addr.all { it.isLetterOrDigit() && it.code < 0x80 }) { "That doesn't look like a Bitcoin address" }
        val params = buildList {
            if (amount.isNotBlank()) {
                val a = amount.trim()
                require(a.toDoubleOrNull()?.let { it > 0 } == true && !a.contains('e', ignoreCase = true)) { "Amount must be a positive number of BTC" }
                add("amount=$a")
            }
            if (label.isNotBlank()) add("label=" + percentEncode(label.trim()))
            if (message.isNotBlank()) add("message=" + percentEncode(message.trim()))
        }
        return RecordDraft.Url("bitcoin:$addr" + if (params.isEmpty()) "" else "?" + params.joinToString("&"))
    }

    /** Parses `AA:BB:CC:DD:EE:FF` (also with `-` or no separators) into its 6 bytes, most significant first. */
    fun parseMac(mac: String): ByteArray? {
        val hex = mac.trim().filterNot { it == ':' || it == '-' || it == ' ' }
        if (hex.length != 12) return null
        return hex.hexToBytesOrNull()
    }

    /**
     * Bluetooth "easy pairing" record (Bluetooth Secure Simple Pairing OOB, MIME application/vnd.bluetooth.ep.oob).
     * Payload: total OOB length (2 bytes, little-endian), device address (6 bytes, little-endian),
     * then an optional EIR "complete local name" entry.
     */
    fun bluetoothPayload(mac: String, name: String = ""): ByteArray {
        val addr = parseMac(mac) ?: throw IllegalArgumentException("Enter the device address as AA:BB:CC:DD:EE:FF")
        val eir = ByteWriter(64)
        val nameBytes = name.trim().encodeToByteArray()
        if (nameBytes.isNotEmpty()) {
            require(nameBytes.size <= 248) { "Device name is too long" }
            eir.byte(nameBytes.size + 1).byte(0x09).bytes(nameBytes)
        }
        val eirBytes = eir.toByteArray()
        val total = 2 + 6 + eirBytes.size
        return ByteWriter(total)
            .byte(total and 0xFF).byte(total ushr 8)
            .bytes(addr.reversedArray())
            .bytes(eirBytes)
            .toByteArray()
    }

    fun bluetooth(mac: String, name: String = ""): RecordDraft.Raw =
        RecordDraft.Raw(tnf = Tnf.MIME_MEDIA, type = MIME_BLUETOOTH_OOB, payloadHex = bluetoothPayload(mac, name).toHex(), typeIsText = true)

    /** Plain-text medical / contact card that any phone can display without an app. */
    fun emergency(
        name: String,
        bloodType: String = "",
        allergies: String = "",
        medication: String = "",
        contactName: String = "",
        contactPhone: String = "",
        notes: String = "",
    ): RecordDraft.Text {
        val lines = buildList {
            add("EMERGENCY INFORMATION")
            add("Name: " + required(name, "Enter a name"))
            if (bloodType.isNotBlank()) add("Blood type: ${bloodType.trim()}")
            if (allergies.isNotBlank()) add("Allergies: ${allergies.trim()}")
            if (medication.isNotBlank()) add("Medication: ${medication.trim()}")
            val contact = listOf(contactName.trim(), contactPhone.trim()).filter { it.isNotEmpty() }.joinToString(" · ")
            if (contact.isNotEmpty()) add("Emergency contact: $contact")
            if (notes.isNotBlank()) add("Notes: ${notes.trim()}")
        }
        return RecordDraft.Text(lines.joinToString("\n"))
    }
}
