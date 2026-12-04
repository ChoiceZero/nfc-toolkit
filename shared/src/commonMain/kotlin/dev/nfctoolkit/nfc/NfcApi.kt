package dev.nfctoolkit.nfc

import dev.nfctoolkit.ndef.NdefMessage
import kotlinx.coroutines.flow.StateFlow

enum class NfcAvailability { Available, Disabled, Unsupported }

data class SessionRequest(
    /** Shown while waiting for a tag (system sheet on iOS, in-app sheet on Android). */
    val prompt: String,
    /** Shown when the block completes successfully. */
    val successMessage: String,
)

/**
 * Platform entry point. A session waits for one tag, hands it to [block] while it is connected,
 * and tears everything down afterwards.
 */
interface NfcController {
    val availability: StateFlow<NfcAvailability>

    /** True when the OS shows its own scanning UI (iOS). When false, the app shows one. */
    val providesScanUi: Boolean

    /** True when the platform has an NFC settings screen the app can open. */
    val canOpenSettings: Boolean

    fun openSettings()

    /** Tag emulation, or null when the platform or device can't emulate a tag. */
    val emulation: TagEmulation? get() = null

    suspend fun <T> session(request: SessionRequest, block: suspend (NfcTag) -> T): T
}

data class NdefStatus(
    val supported: Boolean,
    val writable: Boolean = false,
    /** Maximum NDEF message size in bytes, 0 when unknown. */
    val capacity: Int = 0,
    val canMakeReadOnly: Boolean = false,
    val typeLabel: String? = null,
)

/** Sends one raw ISO 14443-3A frame to a Type 2 tag (NTAG / MIFARE Ultralight) and returns the response. */
fun interface Type2Transceiver {
    suspend fun transceive(command: ByteArray): ByteArray
}

/** A connected tag. Every method is only valid while its session is active. */
interface NfcTag {
    val uid: ByteArray
    val technologies: List<String>

    /** Best generic name for the tag before chip-level identification, e.g. "ISO 14443-4 (ISO-DEP)". */
    val typeHint: String

    /** Platform-specific details (ATQA, SAK, historical bytes…). */
    val details: List<Pair<String, String>>

    /** Raw access, non-null only for Type 2 tags (NTAG, Ultralight). */
    val type2: Type2Transceiver?

    /** Raw ISO 14443-4 (ISO-DEP) APDU exchange, where the platform exposes it. */
    val isoDep: Type2Transceiver? get() = null

    /** Android `NdefFormatable` support. */
    val canFormat: Boolean

    suspend fun ndefStatus(): NdefStatus
    suspend fun readNdef(): NdefMessage?
    suspend fun writeNdef(message: NdefMessage)
    suspend fun makeReadOnly()
    suspend fun formatNdef(message: NdefMessage)
}

/** Errors surfaced to the user. [message] is always user-presentable. */
sealed class NfcException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    class Cancelled : NfcException("Cancelled")
    class TagLost(cause: Throwable? = null) : NfcException("Tag moved away. Hold it still against the phone and try again.", cause)
    class NotSupported(message: String) : NfcException(message)
    class ReadOnly : NfcException("This tag is read-only.")
    class TooLarge(needed: Int, capacity: Int) : NfcException("Message is $needed bytes but the tag only holds $capacity bytes.")
    class AuthFailed : NfcException("Wrong password, or the tag is not password-protected.")
    class NotFormatted : NfcException("This tag is not NDEF formatted. Use Tools → Format first.")
    class Unavailable(message: String) : NfcException(message)
    class Io(message: String, cause: Throwable? = null) : NfcException(message, cause)
}
