package dev.nfctoolkit.nfc

import dev.nfctoolkit.ndef.NdefMessage
import dev.nfctoolkit.ndef.hexToBytesOrNull
import dev.nfctoolkit.ndef.toHex
import dev.nfctoolkit.ndef.u
import kotlinx.serialization.Serializable

@Serializable
data class InfoRow(val label: String, val value: String)

@Serializable
data class NdefInfo(
    val typeLabel: String? = null,
    val capacity: Int,
    val usedBytes: Int,
    val writable: Boolean,
    val canMakeReadOnly: Boolean,
)

@Serializable
data class MemoryDump(
    /** Each entry is one 4-byte page in hex. */
    val pages: List<String>,
    /** Pages the chip has in total (0 when unknown). */
    val totalPages: Int,
)

/** Everything learned about a tag in one scan. Serializable so it can live in the history. */
@Serializable
data class TagSnapshot(
    val uidHex: String,
    val typeLabel: String,
    val manufacturer: String? = null,
    val technologies: List<String> = emptyList(),
    val details: List<InfoRow> = emptyList(),
    val ndef: NdefInfo? = null,
    /** Raw NDEF message bytes in hex; null when the tag has no NDEF message. */
    val messageHex: String? = null,
    val memory: MemoryDump? = null,
    val passwordProtected: Boolean = false,
) {
    val message: NdefMessage?
        get() = messageHex?.hexToBytesOrNull()?.let { runCatching { NdefMessage.parse(it) }.getOrNull() }
}

/** High-level tag operations, shared by both platforms. */
object TagOperations {

    private fun manufacturer(uid: ByteArray): String? = if (uid.size != 7) null else when (uid[0].u()) {
        0x02 -> "STMicroelectronics"
        0x04 -> "NXP Semiconductors"
        0x05 -> "Infineon"
        0x07 -> "Texas Instruments"
        0x16 -> "EM Microelectronic"
        0x39 -> "Silicon Craft"
        0x88 -> "Fudan Microelectronics"
        else -> null
    }

    private suspend fun identify(t: Type2Transceiver): Pair<Type2Chip?, ByteArray?> {
        val version = runCatching { Type2.getVersion(t) }.getOrNull() ?: return null to null
        return Type2.chipFromVersion(version) to version
    }

    private suspend fun authenticateIfNeeded(tag: NfcTag, password: ByteArray?): Type2Transceiver? {
        if (password == null) return tag.type2
        val t = tag.type2 ?: throw NfcException.NotSupported("Passwords are only supported on NTAG / MIFARE Ultralight EV1 tags")
        Type2.authenticate(t, password)
        return t
    }

    /**
     * Reads everything the tag exposes. NDEF is read first: some older chips stop responding after
     * an unsupported command, so the raw probing (GET_VERSION, memory dump) comes last.
     */
    suspend fun read(tag: NfcTag, password: ByteArray? = null, includeMemory: Boolean = true): TagSnapshot {
        val details = tag.details.map { InfoRow(it.first, it.second) }.toMutableList()
        var message: NdefMessage? = null
        var ndef: NdefInfo? = null
        var typeLabel = tag.typeHint
        var memory: MemoryDump? = null
        var protected = false

        if (password != null) {
            // Protected tag: authenticate and read the NDEF area directly over raw commands.
            val t = authenticateIfNeeded(tag, password)!!
            val (chip, _) = identify(t)
            Type2.authenticate(t, password) // GET_VERSION may have reset the auth state on some chips
            message = runCatching { Type2.readNdef(t) }.getOrNull()
            val cc = runCatching { Type2.readCc(t) }.getOrNull()
            if (cc != null && cc.isNdef) {
                ndef = NdefInfo("NFC Forum Type 2", Type2.maxMessageSize(cc.dataAreaBytes), message?.byteSize ?: 0, cc.writable, cc.writable)
            }
            if (chip != null) typeLabel = chip.name
            protected = true
        } else {
            val status = tag.ndefStatus()
            if (status.supported) {
                message = runCatching { tag.readNdef() }.getOrElse { if (it is NfcException.TagLost) throw it else null }
                ndef = NdefInfo(status.typeLabel, status.capacity, message?.byteSize ?: 0, status.writable, status.canMakeReadOnly)
            }
        }

        val t2 = tag.type2
        if (t2 != null) {
            val (chip, version) = identify(t2)
            if (version != null) details += InfoRow("Version", version.toHex(" "))
            if (chip != null) {
                typeLabel = chip.name
                if (chip.totalPages > 0) {
                    details += InfoRow("Memory", "${chip.totalPages} pages · ${chip.dataAreaBytes} B for NDEF")
                }
                val protection = Type2.readProtection(t2, chip)
                if (protection != null) {
                    protected = protected || protection.fromPage != null
                    details += InfoRow(
                        "Password",
                        when {
                            protection.fromPage == null -> "Off"
                            protection.readProtected -> "Reads & writes from page ${protection.fromPage}"
                            else -> "Writes from page ${protection.fromPage}"
                        },
                    )
                }
                if (chip.supportsCounter) Type2.readCounter(t2)?.let { details += InfoRow("NFC counter", it.toString()) }
                if (chip.supportsSignature) Type2.readSignature(t2)?.let { details += InfoRow("Signature", it.toHex()) }
            } else if (version == null && typeLabel == tag.typeHint) {
                typeLabel = "MIFARE Ultralight / Type 2"
            }
            if (includeMemory) {
                val pages = runCatching { Type2.dump(t2, chip?.totalPages?.takeIf { it > 0 }) }.getOrDefault(emptyList())
                if (pages.isNotEmpty()) memory = MemoryDump(pages.map { it.toHex() }, chip?.totalPages ?: 0)
            }
        }

        ndef?.typeLabel?.let { if (details.none { d -> d.label == "NDEF type" }) details.add(0, InfoRow("NDEF type", it)) }

        return TagSnapshot(
            uidHex = tag.uid.toHex(),
            typeLabel = typeLabel,
            manufacturer = manufacturer(tag.uid),
            technologies = tag.technologies,
            details = details,
            ndef = ndef,
            messageHex = message?.takeIf { it.records.isNotEmpty() }?.toByteArray()?.toHex(),
            memory = memory,
            passwordProtected = protected,
        )
    }

    suspend fun write(tag: NfcTag, message: NdefMessage, password: ByteArray? = null, makeReadOnly: Boolean = false) {
        val bytes = message.toByteArray().size
        if (password != null) {
            val t = authenticateIfNeeded(tag, password)!!
            Type2.writeNdef(t, message)
            if (makeReadOnly) tag.makeReadOnly()
            return
        }
        val status = tag.ndefStatus()
        when {
            status.supported -> {
                if (!status.writable) throw NfcException.ReadOnly()
                if (status.capacity in 1 until bytes) throw NfcException.TooLarge(bytes, status.capacity)
                tag.writeNdef(message)
            }
            tag.canFormat -> tag.formatNdef(message)
            tag.type2 != null -> {
                val t = tag.type2!!
                val cc = Type2.readCc(t)
                if (!cc.isNdef) {
                    val (chip, _) = identify(t)
                    Type2.format(t, chip)
                }
                Type2.writeNdef(t, message)
            }
            else -> throw NfcException.NotSupported("This tag does not support NDEF")
        }
        if (makeReadOnly) tag.makeReadOnly()
    }

    suspend fun erase(tag: NfcTag, password: ByteArray? = null) = write(tag, NdefMessage.EMPTY, password)

    suspend fun format(tag: NfcTag) {
        val status = tag.ndefStatus()
        when {
            tag.canFormat -> tag.formatNdef(NdefMessage.EMPTY)
            tag.type2 != null -> {
                val t = tag.type2!!
                val (chip, _) = identify(t)
                Type2.format(t, chip)
            }
            status.supported -> {
                if (!status.writable) throw NfcException.ReadOnly()
                tag.writeNdef(NdefMessage.EMPTY)
            }
            else -> throw NfcException.NotSupported("This tag can't be formatted for NDEF on this device")
        }
    }

    suspend fun makeReadOnly(tag: NfcTag) {
        val status = tag.ndefStatus()
        if (!status.supported) throw NfcException.NotFormatted()
        if (!status.writable) throw NfcException.ReadOnly()
        tag.makeReadOnly()
    }

    private suspend fun requireChip(t: Type2Transceiver): Type2Chip {
        val (chip, _) = identify(t)
        if (chip == null || !chip.supportsPassword || chip.totalPages == 0) {
            throw NfcException.NotSupported("Password protection needs an NTAG21x or MIFARE Ultralight EV1 tag")
        }
        return chip
    }

    suspend fun setPassword(tag: NfcTag, newPassword: ByteArray, protectReads: Boolean, currentPassword: ByteArray? = null) {
        val t = tag.type2 ?: throw NfcException.NotSupported("Password protection needs an NTAG21x or MIFARE Ultralight EV1 tag")
        val chip = requireChip(t)
        if (currentPassword != null) Type2.authenticate(t, currentPassword)
        Type2.setPassword(t, chip, newPassword, protectReads = protectReads)
    }

    suspend fun removePassword(tag: NfcTag, password: ByteArray) {
        val t = tag.type2 ?: throw NfcException.NotSupported("Password protection needs an NTAG21x or MIFARE Ultralight EV1 tag")
        val chip = requireChip(t)
        Type2.authenticate(t, password)
        Type2.removePassword(t, chip)
    }
}
