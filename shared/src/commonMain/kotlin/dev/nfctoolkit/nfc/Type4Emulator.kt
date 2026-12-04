package dev.nfctoolkit.nfc

import dev.nfctoolkit.ndef.NdefMessage
import dev.nfctoolkit.ndef.u

/**
 * Lets the phone act as an NFC tag (Android host card emulation). Readers see a read-only
 * NFC Forum Type 4 tag holding the message.
 */
interface TagEmulation {
    /** Starts serving [message], replacing any message already served. [onRead] runs, on any thread, each time a reader reads it in full. */
    fun start(message: NdefMessage, onRead: () -> Unit)

    fun stop()
}

/**
 * Answers the ISO 7816-4 APDUs a reader sends to an NFC Forum Type 4 Tag (T4T 2.0) holding [message].
 * The tag is read-only: UPDATE BINARY is refused. Not thread-safe; one reader talks to it at a time.
 */
class Type4TagEmulator(message: NdefMessage, private val onRead: () -> Unit = {}) {
    private enum class File { CapabilityContainer, Ndef }

    /** NLEN (2 bytes) followed by the message. */
    private val ndefFile: ByteArray
    private val capabilityContainer: ByteArray

    private var appSelected = false
    private var selected: File? = null
    private var reported = false

    init {
        val bytes = message.toByteArray()
        require(bytes.size <= MAX_MESSAGE_SIZE) { "Message is ${bytes.size} bytes; an emulated tag holds at most $MAX_MESSAGE_SIZE" }
        ndefFile = byteArrayOf((bytes.size ushr 8).toByte(), bytes.size.toByte()) + bytes
        val fileSize = ndefFile.size
        capabilityContainer = byteArrayOf(
            0x00, 0x0F, // CCLEN
            0x20, // mapping version 2.0
            0x00, MAX_LE.toByte(), // MLe: most bytes per READ BINARY
            0x00, 0xFF.toByte(), // MLc: most bytes per UPDATE BINARY
            0x04, 0x06, // NDEF File Control TLV
            0xE1.toByte(), 0x04, // NDEF file id
            (fileSize ushr 8).toByte(), fileSize.toByte(), // maximum NDEF file size
            0x00, // read access: granted
            0xFF.toByte(), // write access: denied
        )
    }

    /** Returns the response APDU (data + status word) for [apdu]. */
    fun process(apdu: ByteArray): ByteArray {
        if (apdu.size < 4) return SW_WRONG_LENGTH
        if (apdu[0].u() != 0x00) return SW_CLA_NOT_SUPPORTED
        val p1 = apdu[2].u()
        val p2 = apdu[3].u()
        return when (apdu[1].u()) {
            INS_SELECT -> select(apdu, p1)
            INS_READ_BINARY -> readBinary(apdu, (p1 shl 8) or p2)
            INS_UPDATE_BINARY -> SW_SECURITY_NOT_SATISFIED
            else -> SW_INS_NOT_SUPPORTED
        }
    }

    /** The reader went away (field lost or another application selected). */
    fun deselect() {
        appSelected = false
        selected = null
        reported = false
    }

    private fun select(apdu: ByteArray, p1: Int): ByteArray {
        if (apdu.size < 5) return SW_WRONG_LENGTH
        val lc = apdu[4].u()
        if (apdu.size < 5 + lc) return SW_WRONG_LENGTH
        val data = apdu.copyOfRange(5, 5 + lc)
        return when (p1) {
            0x04 -> if (data.contentEquals(NDEF_APP_AID)) {
                appSelected = true
                selected = null
                reported = false
                SW_OK
            } else {
                SW_NOT_FOUND
            }
            0x00 -> {
                val file = when {
                    !appSelected -> null
                    data.contentEquals(CC_FILE_ID) -> File.CapabilityContainer
                    data.contentEquals(NDEF_FILE_ID) -> File.Ndef
                    else -> null
                }
                selected = file
                if (file == null) SW_NOT_FOUND else SW_OK
            }
            else -> SW_WRONG_P1P2
        }
    }

    private fun readBinary(apdu: ByteArray, offset: Int): ByteArray {
        val file = when (selected) {
            File.CapabilityContainer -> capabilityContainer
            File.Ndef -> ndefFile
            null -> return SW_NO_FILE_SELECTED
        }
        if (offset > file.size) return SW_WRONG_P1P2
        // Le = 0x00 means 256; without Le, send as much as fits.
        val le = if (apdu.size >= 5) apdu[4].u().let { if (it == 0) 256 else it } else 256
        val end = minOf(offset + minOf(le, MAX_LE), file.size)
        if (selected == File.Ndef && end == file.size && file.size > 2 && !reported) {
            reported = true
            onRead()
        }
        return file.copyOfRange(offset, end) + SW_OK
    }

    companion object {
        /** NDEF Tag Application, version 2. */
        val NDEF_APP_AID = byteArrayOf(0xD2.toByte(), 0x76, 0x00, 0x00, 0x85.toByte(), 0x01, 0x01)
        val CC_FILE_ID = byteArrayOf(0xE1.toByte(), 0x03)
        val NDEF_FILE_ID = byteArrayOf(0xE1.toByte(), 0x04)

        /** NLEN is two bytes and the file size field can't be 0xFFFF. */
        const val MAX_MESSAGE_SIZE = 0xFFFD
        private const val MAX_LE = 0xF6

        private const val INS_SELECT = 0xA4
        private const val INS_READ_BINARY = 0xB0
        private const val INS_UPDATE_BINARY = 0xD6

        val SW_OK = byteArrayOf(0x90.toByte(), 0x00)
        val SW_NOT_FOUND = byteArrayOf(0x6A, 0x82.toByte())
        private val SW_WRONG_LENGTH = byteArrayOf(0x67, 0x00)
        private val SW_CLA_NOT_SUPPORTED = byteArrayOf(0x6E, 0x00)
        private val SW_INS_NOT_SUPPORTED = byteArrayOf(0x6D, 0x00)
        private val SW_WRONG_P1P2 = byteArrayOf(0x6B, 0x00)
        private val SW_SECURITY_NOT_SATISFIED = byteArrayOf(0x69, 0x82.toByte())
        private val SW_NO_FILE_SELECTED = byteArrayOf(0x69, 0x86.toByte())
    }
}
