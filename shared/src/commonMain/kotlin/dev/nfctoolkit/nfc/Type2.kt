package dev.nfctoolkit.nfc

import dev.nfctoolkit.ndef.ByteWriter
import dev.nfctoolkit.ndef.NdefCodec
import dev.nfctoolkit.ndef.NdefMessage
import dev.nfctoolkit.ndef.toHex
import dev.nfctoolkit.ndef.u

/** Known NFC Forum Type 2 chips that answer GET_VERSION. */
data class Type2Chip(
    val name: String,
    val totalPages: Int,
    /** NDEF data area in bytes, as advertised by a factory capability container (CC byte 2 × 8). */
    val dataAreaBytes: Int,
    val supportsPassword: Boolean,
    val supportsCounter: Boolean,
    val supportsSignature: Boolean = true,
) {
    /** CFG0 page (holds AUTH0) — the config block occupies the last 4 pages. */
    val cfg0Page: Int get() = totalPages - 4
    val cfg1Page: Int get() = totalPages - 3
    val pwdPage: Int get() = totalPages - 2
    val packPage: Int get() = totalPages - 1
    val firstUserPage: Int get() = 4
}

data class Protection(
    /** First protected page, or null when protection is disabled (AUTH0 beyond the memory). */
    val fromPage: Int?,
    val readProtected: Boolean,
)

/**
 * Raw command set for NTAG21x / MIFARE Ultralight EV1 and generic Type 2 tags, implemented on top of
 * [Type2Transceiver] so the exact same code runs on Android (NfcA) and iOS (NFCMiFareTag).
 */
object Type2 {
    const val PAGE_SIZE = 4
    private const val CMD_GET_VERSION = 0x60
    private const val CMD_READ = 0x30
    private const val CMD_WRITE = 0xA2
    private const val CMD_PWD_AUTH = 0x1B
    private const val CMD_READ_SIG = 0x3C
    private const val CMD_READ_CNT = 0x39
    private const val ACK = 0x0A

    /** Identifies a chip from its 8-byte GET_VERSION response. */
    fun chipFromVersion(v: ByteArray): Type2Chip? {
        if (v.size < 8 || v[1].u() != 0x04) return null // NXP only
        val type = v[2].u()
        val subtype = v[3].u()
        val size = v[6].u()
        return when (type) {
            0x04 -> when {
                subtype == 0x01 && size == 0x0B -> Type2Chip("NTAG210", 20, 48, supportsPassword = true, supportsCounter = false)
                subtype == 0x01 && size == 0x0E -> Type2Chip("NTAG212", 41, 128, supportsPassword = true, supportsCounter = false)
                subtype == 0x02 && size == 0x0F -> Type2Chip("NTAG213", 45, 144, supportsPassword = true, supportsCounter = true)
                subtype == 0x02 && size == 0x11 -> Type2Chip("NTAG215", 135, 496, supportsPassword = true, supportsCounter = true)
                subtype == 0x02 && size == 0x13 -> Type2Chip("NTAG216", 231, 872, supportsPassword = true, supportsCounter = true)
                subtype == 0x05 && size == 0x13 -> Type2Chip("NTAG I2C 1k", 231, 872, supportsPassword = false, supportsCounter = false)
                subtype == 0x05 && size == 0x15 -> Type2Chip("NTAG I2C 2k", 231, 1872, supportsPassword = false, supportsCounter = false)
                else -> Type2Chip("NTAG (unknown variant)", 0, 0, supportsPassword = false, supportsCounter = false, supportsSignature = false)
            }
            0x03 -> when (size) {
                0x0B -> Type2Chip("MIFARE Ultralight EV1 (MF0UL11)", 20, 48, supportsPassword = true, supportsCounter = false)
                0x0E -> Type2Chip("MIFARE Ultralight EV1 (MF0UL21)", 41, 128, supportsPassword = true, supportsCounter = false)
                else -> Type2Chip("MIFARE Ultralight (unknown variant)", 0, 0, supportsPassword = false, supportsCounter = false, supportsSignature = false)
            }
            else -> null
        }
    }

    // ---- primitive commands --------------------------------------------------------------------

    private fun isNak(r: ByteArray) = r.size == 1 && r[0].u() != ACK

    suspend fun getVersion(t: Type2Transceiver): ByteArray {
        val r = t.transceive(byteArrayOf(CMD_GET_VERSION.toByte()))
        if (r.size < 8) throw NfcException.NotSupported("Tag does not support GET_VERSION")
        return r.copyOf(8)
    }

    /** READ: returns 16 bytes (4 pages) starting at [page]. */
    suspend fun read(t: Type2Transceiver, page: Int): ByteArray {
        val refused = "Read of page $page refused (protected or out of range)"
        val r = try {
            t.transceive(byteArrayOf(CMD_READ.toByte(), page.toByte()))
        } catch (e: NfcException.Io) {
            throw NfcException.Io(refused, e) // Android reports a NAK as a transceive failure
        }
        if (r.size < 16) throw NfcException.Io(refused)
        return r.copyOf(16)
    }

    suspend fun readPage(t: Type2Transceiver, page: Int): ByteArray = read(t, page).copyOf(PAGE_SIZE)

    suspend fun write(t: Type2Transceiver, page: Int, data: ByteArray) {
        require(data.size == PAGE_SIZE)
        val refused = "Write to page $page refused (locked or password-protected)"
        val r = try {
            t.transceive(byteArrayOf(CMD_WRITE.toByte(), page.toByte()) + data)
        } catch (e: NfcException.Io) {
            throw NfcException.Io(refused, e)
        }
        if (isNak(r)) throw NfcException.Io(refused)
    }

    /** PWD_AUTH. Returns the PACK on success. */
    suspend fun authenticate(t: Type2Transceiver, password: ByteArray): ByteArray {
        require(password.size == 4)
        val r = try {
            t.transceive(byteArrayOf(CMD_PWD_AUTH.toByte()) + password)
        } catch (e: NfcException.TagLost) {
            throw e
        } catch (e: Exception) {
            throw NfcException.AuthFailed()
        }
        if (r.size < 2) throw NfcException.AuthFailed()
        return r.copyOf(2)
    }

    suspend fun readSignature(t: Type2Transceiver): ByteArray? =
        runCatching { t.transceive(byteArrayOf(CMD_READ_SIG.toByte(), 0x00)) }.getOrNull()?.takeIf { it.size >= 32 }?.copyOf(32)

    /** NFC counter (NTAG21x); only readable when NFC_CNT_EN is set. */
    suspend fun readCounter(t: Type2Transceiver): Int? =
        runCatching { t.transceive(byteArrayOf(CMD_READ_CNT.toByte(), 0x02)) }.getOrNull()
            ?.takeIf { it.size >= 3 }
            ?.let { it[0].u() or (it[1].u() shl 8) or (it[2].u() shl 16) }

    // ---- memory --------------------------------------------------------------------------------

    /**
     * Reads pages until the end of memory or the first refused read (protected area).
     * Returns each page as a 4-byte array.
     */
    suspend fun dump(t: Type2Transceiver, totalPages: Int?): List<ByteArray> {
        val limit = totalPages?.takeIf { it > 0 } ?: 256
        val pages = mutableListOf<ByteArray>()
        var page = 0
        while (page < limit) {
            val block = try { read(t, page) } catch (e: NfcException.TagLost) { throw e } catch (e: Exception) { break }
            // When the chip is unknown, stop when READ wraps around to page 0 (it repeats the UID).
            if (totalPages == null && page > 0 && pages.size >= 4 && block.copyOf(8).contentEquals(pages[0] + pages[1])) break
            for (i in 0 until 4) {
                if (page + i >= limit) break
                pages += block.copyOfRange(i * 4, i * 4 + 4)
            }
            page += 4
        }
        return pages
    }

    fun protection(chip: Type2Chip, cfg0: ByteArray, cfg1: ByteArray): Protection {
        val auth0 = cfg0[3].u()
        val enabled = auth0 < chip.totalPages
        return Protection(if (enabled) auth0 else null, enabled && (cfg1[0].u() and 0x80 != 0))
    }

    suspend fun readProtection(t: Type2Transceiver, chip: Type2Chip): Protection? {
        if (!chip.supportsPassword || chip.totalPages == 0) return null
        val block = runCatching { read(t, chip.cfg0Page) }.getOrNull() ?: return null
        return protection(chip, block.copyOfRange(0, 4), block.copyOfRange(4, 8))
    }

    // ---- password management -------------------------------------------------------------------

    /**
     * Enables password protection on NTAG21x / Ultralight EV1.
     * Write order matters: PWD and PACK first, AUTH0 last (it switches protection on).
     */
    suspend fun setPassword(
        t: Type2Transceiver,
        chip: Type2Chip,
        password: ByteArray,
        pack: ByteArray = byteArrayOf(0, 0),
        fromPage: Int = chip.firstUserPage,
        protectReads: Boolean = false,
    ) {
        if (!chip.supportsPassword) throw NfcException.NotSupported("${chip.name} does not support password protection")
        require(password.size == 4 && pack.size == 2)
        val block = read(t, chip.cfg0Page)
        val cfg0 = block.copyOfRange(0, 4)
        val cfg1 = block.copyOfRange(4, 8)
        if (cfg1[0].u() and 0x40 != 0) throw NfcException.ReadOnly() // CFGLCK set: configuration is permanently locked
        write(t, chip.pwdPage, password)
        write(t, chip.packPage, byteArrayOf(pack[0], pack[1], 0, 0))
        val access = if (protectReads) cfg1[0].u() or 0x80 else cfg1[0].u() and 0x7F
        write(t, chip.cfg1Page, byteArrayOf(access.toByte(), cfg1[1], cfg1[2], cfg1[3]))
        write(t, chip.cfg0Page, byteArrayOf(cfg0[0], cfg0[1], cfg0[2], fromPage.toByte()))
    }

    /** Disables protection. The caller must have authenticated in this session. */
    suspend fun removePassword(t: Type2Transceiver, chip: Type2Chip) {
        if (!chip.supportsPassword) throw NfcException.NotSupported("${chip.name} does not support password protection")
        val block = read(t, chip.cfg0Page)
        val cfg0 = block.copyOfRange(0, 4)
        val cfg1 = block.copyOfRange(4, 8)
        write(t, chip.cfg0Page, byteArrayOf(cfg0[0], cfg0[1], cfg0[2], 0xFF.toByte()))
        write(t, chip.cfg1Page, byteArrayOf((cfg1[0].u() and 0x7F).toByte(), cfg1[1], cfg1[2], cfg1[3]))
        write(t, chip.pwdPage, byteArrayOf(-1, -1, -1, -1))
        write(t, chip.packPage, byteArrayOf(0, 0, 0, 0))
    }

    // ---- NDEF on raw memory (NFC Forum Type 2 Tag spec) ----------------------------------------

    private const val TLV_NULL = 0x00
    private const val TLV_LOCK_CONTROL = 0x01
    private const val TLV_MEMORY_CONTROL = 0x02
    private const val TLV_NDEF = 0x03
    private const val TLV_TERMINATOR = 0xFE

    data class CapabilityContainer(val magic: Int, val version: Int, val dataAreaBytes: Int, val access: Int) {
        val isNdef get() = magic == 0xE1
        val writable get() = access and 0x0F == 0
    }

    suspend fun readCc(t: Type2Transceiver): CapabilityContainer {
        val cc = readPage(t, 3)
        return CapabilityContainer(cc[0].u(), cc[1].u(), cc[2].u() * 8, cc[3].u())
    }

    /** Result of scanning the TLV area: where the NDEF TLV starts (offset from page 4) and its value. */
    internal data class NdefLocation(val offset: Int, val message: ByteArray?)

    internal fun locateNdef(area: ByteArray): NdefLocation {
        var pos = 0
        while (pos < area.size) {
            val tag = area[pos].u()
            when (tag) {
                TLV_NULL -> { pos++; continue }
                TLV_TERMINATOR -> return NdefLocation(pos, null)
            }
            if (pos + 1 >= area.size) break
            var len = area[pos + 1].u()
            var header = 2
            if (len == 0xFF) {
                if (pos + 3 >= area.size) break
                len = (area[pos + 2].u() shl 8) or area[pos + 3].u()
                header = 4
            }
            if (tag == TLV_NDEF) {
                val start = pos + header
                val msg = if (start + len <= area.size) area.copyOfRange(start, start + len) else null
                return NdefLocation(pos, msg)
            }
            // Lock control / memory control / proprietary: skip.
            pos += header + len
        }
        return NdefLocation(minOf(pos, area.size), null)
    }

    private suspend fun readArea(t: Type2Transceiver, bytes: Int): ByteArray {
        val out = ByteWriter(bytes + 16)
        var page = 4
        while (out.size < bytes) {
            if (page > 0xFF) throw NfcException.NotSupported("Tag memory is larger than one sector")
            out.bytes(read(t, page))
            page += 4
        }
        return out.toByteArray().copyOf(bytes)
    }

    suspend fun readNdef(t: Type2Transceiver): NdefMessage? {
        val cc = readCc(t)
        if (!cc.isNdef) throw NfcException.NotFormatted()
        val area = readArea(t, cc.dataAreaBytes)
        val loc = locateNdef(area)
        val bytes = loc.message ?: return null
        if (bytes.isEmpty()) return NdefMessage(emptyList())
        return NdefCodec.decode(bytes)
    }

    /** Builds the bytes of an NDEF TLV followed by a terminator TLV. */
    internal fun ndefTlv(message: ByteArray): ByteArray {
        val w = ByteWriter(message.size + 5).byte(TLV_NDEF)
        if (message.size < 0xFF) w.byte(message.size) else w.byte(0xFF).short(message.size)
        return w.bytes(message).byte(TLV_TERMINATOR).toByteArray()
    }

    /** Max NDEF message size that fits in a data area of [areaBytes] when the TLV starts at [offset]. */
    fun maxMessageSize(areaBytes: Int, offset: Int = 0): Int {
        val free = areaBytes - offset
        return if (free - 2 < 0xFF) maxOf(0, free - 2) else free - 4
    }

    suspend fun writeNdef(t: Type2Transceiver, message: NdefMessage) {
        val cc = readCc(t)
        if (!cc.isNdef) throw NfcException.NotFormatted()
        if (!cc.writable) throw NfcException.ReadOnly()
        val area = readArea(t, cc.dataAreaBytes)
        // Keep any lock/memory control TLVs that precede the NDEF TLV.
        val offset = locateNdef(area).offset.takeIf { it < cc.dataAreaBytes } ?: 0
        val msg = message.toByteArray()
        var tlv = ndefTlv(msg)
        if (offset + tlv.size > cc.dataAreaBytes) {
            // The terminator is optional when the NDEF TLV fills the area exactly.
            if (offset + tlv.size - 1 == cc.dataAreaBytes) tlv = tlv.copyOf(tlv.size - 1)
            else throw NfcException.TooLarge(msg.size, maxMessageSize(cc.dataAreaBytes, offset))
        }
        val startPage = 4 + offset / PAGE_SIZE
        val lead = offset % PAGE_SIZE
        val total = ((lead + tlv.size + PAGE_SIZE - 1) / PAGE_SIZE) * PAGE_SIZE
        val buf = ByteArray(total)
        area.copyInto(buf, 0, offset - lead, offset)
        tlv.copyInto(buf, lead)
        // Write the first page last so a half-written tag never exposes a partially written message:
        // first page goes out with length 0, data follows, then the real first page.
        val firstPage = buf.copyOfRange(0, PAGE_SIZE)
        val placeholder = firstPage.copyOf().also { p ->
            val lenIndex = lead + 1
            if (lenIndex < PAGE_SIZE) p[lenIndex] = 0
        }
        val pages = total / PAGE_SIZE
        if (pages > 1) write(t, startPage, placeholder)
        for (i in 1 until pages) write(t, startPage + i, buf.copyOfRange(i * PAGE_SIZE, i * PAGE_SIZE + PAGE_SIZE))
        write(t, startPage, firstPage)
    }

    /**
     * Formats a blank (factory-fresh, CC = 00000000) Type 2 tag for NDEF.
     * The CC page is one-time-programmable, so this refuses to touch a CC that is already set.
     */
    suspend fun format(t: Type2Transceiver, chip: Type2Chip?) {
        val cc = readPage(t, 3)
        val dataArea = chip?.dataAreaBytes?.takeIf { it > 0 }
            ?: throw NfcException.NotSupported("Unknown chip: can't determine the memory size to format it safely")
        if (cc.any { it.u() != 0 }) {
            if (cc[0].u() == 0xE1) {
                // Already formatted: just reset the NDEF area to an empty message.
                write(t, 4, byteArrayOf(TLV_NDEF.toByte(), 0, TLV_TERMINATOR.toByte(), 0))
                return
            }
            throw NfcException.NotSupported("Capability container is already set to ${cc.toHex()} and is one-time programmable")
        }
        write(t, 3, byteArrayOf(0xE1.toByte(), 0x10, (dataArea / 8).toByte(), 0x00))
        write(t, 4, byteArrayOf(TLV_NDEF.toByte(), 0, TLV_TERMINATOR.toByte(), 0))
    }
}

/** Parses a tag password: 8 hex digits (exact bytes) or 4 characters (their ASCII codes). */
fun parseTagPassword(input: String): ByteArray? {
    val s = input.trim()
    if (s.length == 8 && s.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) {
        return ByteArray(4) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }
    val b = s.encodeToByteArray()
    return if (b.size == 4) b else null
}
