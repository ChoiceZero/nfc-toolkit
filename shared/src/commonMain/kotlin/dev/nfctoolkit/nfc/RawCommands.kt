package dev.nfctoolkit.nfc

import dev.nfctoolkit.ndef.hexToBytesOrNull
import dev.nfctoolkit.ndef.toHex

/** Which low-level channel a raw command goes through. */
enum class RawTransport(val label: String) {
    Auto("Auto"),
    NfcA("NFC-A / Type 2"),
    IsoDep("ISO-DEP (APDU)"),
}

/** One command sent by the "advanced NFC commands" console and what the tag answered. */
data class RawExchange(
    val command: String,
    val response: String? = null,
    val error: String? = null,
    val transport: RawTransport? = null,
)

data class RawCommandPreset(val label: String, val script: String, val transport: RawTransport)

/** Sends user-written hex commands to a tag and reports every response. */
object RawCommands {

    val presets = listOf(
        RawCommandPreset("GET_VERSION", "60", RawTransport.NfcA),
        RawCommandPreset("READ pages 0–3", "30 00", RawTransport.NfcA),
        RawCommandPreset("READ_SIG", "3C 00", RawTransport.NfcA),
        RawCommandPreset("READ_CNT", "39 02", RawTransport.NfcA),
        RawCommandPreset("FAST_READ 0–15", "3A 00 0F", RawTransport.NfcA),
        RawCommandPreset("SELECT NDEF app", "00 A4 04 00 07 D2 76 00 00 85 01 01 00", RawTransport.IsoDep),
        RawCommandPreset("Read NDEF (Type 4)", "00 A4 04 00 07 D2 76 00 00 85 01 01 00\n00 A4 00 0C 02 E1 04\n00 B0 00 00 02", RawTransport.IsoDep),
    )

    /**
     * Parses one command per line. Bytes may be separated by spaces, `:` or `-`, and may carry a
     * `0x` prefix; text after `#` or `//` is a comment. Throws [IllegalArgumentException] naming the
     * first bad line.
     */
    fun parse(script: String): List<ByteArray> {
        val commands = mutableListOf<ByteArray>()
        script.lines().forEachIndexed { i, raw ->
            val line = raw.substringBefore('#').substringBefore("//").trim()
            if (line.isEmpty()) return@forEachIndexed
            val clean = line.split(Regex("[\\s,]+")).joinToString("") { it.removePrefix("0x").removePrefix("0X") }
            val bytes = clean.hexToBytesOrNull()
            require(bytes != null && bytes.isNotEmpty()) { "Line ${i + 1} is not valid hex: $line" }
            commands += bytes
        }
        require(commands.isNotEmpty()) { "Enter at least one command" }
        return commands
    }

    private fun channel(tag: NfcTag, transport: RawTransport): Pair<RawTransport, Type2Transceiver> = when (transport) {
        RawTransport.NfcA -> RawTransport.NfcA to (tag.type2 ?: throw NfcException.NotSupported("This tag doesn't accept raw NFC-A / Type 2 commands"))
        RawTransport.IsoDep -> RawTransport.IsoDep to (tag.isoDep ?: throw NfcException.NotSupported("This tag (or this phone) doesn't support ISO-DEP APDUs"))
        RawTransport.Auto -> tag.isoDep?.let { RawTransport.IsoDep to it }
            ?: tag.type2?.let { RawTransport.NfcA to it }
            ?: throw NfcException.NotSupported("This tag doesn't accept raw commands on this phone")
    }

    /**
     * Sends [commands] in order. A refused command is logged and the next one still runs (so a
     * failing READ doesn't hide the rest of the script); losing the tag stops the run.
     */
    suspend fun run(tag: NfcTag, commands: List<ByteArray>, transport: RawTransport = RawTransport.Auto): List<RawExchange> {
        val (used, t) = channel(tag, transport)
        val log = mutableListOf<RawExchange>()
        for (cmd in commands) {
            log += try {
                RawExchange(cmd.toHex(" "), t.transceive(cmd).toHex(" "), transport = used)
            } catch (e: NfcException.TagLost) {
                log += RawExchange(cmd.toHex(" "), error = e.message, transport = used)
                break
            } catch (e: Exception) {
                RawExchange(cmd.toHex(" "), error = e.message ?: "No response", transport = used)
            }
        }
        return log
    }
}
