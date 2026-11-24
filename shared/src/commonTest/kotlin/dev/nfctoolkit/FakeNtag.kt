package dev.nfctoolkit

import dev.nfctoolkit.ndef.NdefMessage
import dev.nfctoolkit.nfc.NdefStatus
import dev.nfctoolkit.nfc.NfcTag
import dev.nfctoolkit.nfc.Type2
import dev.nfctoolkit.nfc.Type2Transceiver

/**
 * Behavioural model of an NXP NTAG213 good enough to exercise the raw command paths:
 * READ (with wrap-around), WRITE, GET_VERSION, PWD_AUTH with AUTH0/PROT enforcement, READ_SIG.
 */
class FakeNtag213(formatted: Boolean = true) : Type2Transceiver {
    val totalPages = 45
    val memory = ByteArray(totalPages * 4)
    private var authenticated = false
    val log = mutableListOf<String>()

    init {
        // UID 04:11:22:33:44:55:66 with BCC bytes, static lock bytes zero.
        byteArrayOf(0x04, 0x11, 0x22, 0xBF.toByte(), 0x33, 0x44, 0x55, 0x66).copyInto(memory, 0)
        if (formatted) {
            byteArrayOf(0xE1.toByte(), 0x10, 0x12, 0x00).copyInto(memory, 12)
            byteArrayOf(0x03, 0x00, 0xFE.toByte(), 0x00).copyInto(memory, 16)
        }
        // CFG0: MIRROR=04, RFUI, MIRROR_PAGE=0, AUTH0=FF ; CFG1: ACCESS=00
        byteArrayOf(0x04, 0x00, 0x00, 0xFF.toByte()).copyInto(memory, 0x29 * 4)
        byteArrayOf(0x00, 0x05, 0x00, 0x00).copyInto(memory, 0x2A * 4)
        byteArrayOf(-1, -1, -1, -1).copyInto(memory, 0x2B * 4)
    }

    private val auth0 get() = memory[0x29 * 4 + 3].toInt() and 0xFF
    private val prot get() = memory[0x2A * 4].toInt() and 0x80 != 0
    private fun page(p: Int) = memory.copyOfRange(p * 4, p * 4 + 4)

    private val nak = byteArrayOf(0x00)
    private val ack = byteArrayOf(0x0A)

    override suspend fun transceive(command: ByteArray): ByteArray {
        val cmd = command[0].toInt() and 0xFF
        log += cmd.toString(16)
        return when (cmd) {
            0x60 -> byteArrayOf(0x00, 0x04, 0x04, 0x02, 0x01, 0x00, 0x0F, 0x03)
            0x30 -> {
                val start = command[1].toInt() and 0xFF
                if (start >= totalPages) return nak
                if (prot && !authenticated && start >= auth0) return nak
                val out = ByteArray(16)
                for (i in 0 until 4) {
                    val p = (start + i) % totalPages
                    val data = if (p == 0x2B || p == 0x2C) ByteArray(4) else page(p) // PWD/PACK read as zero
                    data.copyInto(out, i * 4)
                }
                out
            }
            0xA2 -> {
                val p = command[1].toInt() and 0xFF
                if (p < 2 || p >= totalPages) return nak
                if (!authenticated && p >= auth0) return nak
                val data = command.copyOfRange(2, 6)
                if (p == 3) {
                    // CC is OTP: bits can only be set.
                    for (i in 0 until 4) memory[12 + i] = (memory[12 + i].toInt() or data[i].toInt()).toByte()
                } else {
                    data.copyInto(memory, p * 4)
                }
                ack
            }
            0x1B -> {
                val pwd = command.copyOfRange(1, 5)
                if (pwd.contentEquals(page(0x2B))) { authenticated = true; page(0x2C).copyOf(2) } else nak
            }
            0x3C -> ByteArray(32) { it.toByte() }
            0x39 -> byteArrayOf(0x05, 0x00, 0x00)
            else -> nak
        }
    }

    fun resetSession() { authenticated = false }
}

/** NfcTag backed only by raw Type 2 commands (like a blank tag on iOS). */
class RawOnlyTag(val chip: FakeNtag213) : NfcTag {
    override val uid = chip.memory.copyOfRange(0, 3) + chip.memory.copyOfRange(4, 8)
    override val technologies = listOf("NfcA")
    override val typeHint = "ISO 14443-3A"
    override val details = emptyList<Pair<String, String>>()
    override val type2: Type2Transceiver = chip
    override val canFormat = false
    override suspend fun ndefStatus(): NdefStatus {
        val cc = Type2.readCc(chip)
        return if (cc.isNdef) NdefStatus(true, cc.writable, Type2.maxMessageSize(cc.dataAreaBytes), cc.writable, "NFC Forum Type 2") else NdefStatus(false)
    }
    override suspend fun readNdef() = Type2.readNdef(chip)
    override suspend fun writeNdef(message: NdefMessage) = Type2.writeNdef(chip, message)
    override suspend fun makeReadOnly() = error("not modelled")
    override suspend fun formatNdef(message: NdefMessage) = error("not supported")
}
