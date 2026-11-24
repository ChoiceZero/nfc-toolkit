@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package dev.nfctoolkit

import dev.nfctoolkit.data.KeyValueStore
import dev.nfctoolkit.ndef.NdefMessage
import dev.nfctoolkit.ndef.NdefRecord
import dev.nfctoolkit.ndef.toHex
import dev.nfctoolkit.nfc.NdefStatus
import dev.nfctoolkit.nfc.NfcAvailability
import dev.nfctoolkit.nfc.NfcController
import dev.nfctoolkit.nfc.NfcException
import dev.nfctoolkit.nfc.NfcTag
import dev.nfctoolkit.nfc.SessionRequest
import dev.nfctoolkit.nfc.Type2Transceiver
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.CEnum
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import platform.CoreNFC.NFCFeliCaTagProtocol
import platform.CoreNFC.NFCISO15693TagProtocol
import platform.CoreNFC.NFCISO7816TagProtocol
import platform.CoreNFC.NFCMiFareTagProtocol
import platform.CoreNFC.NFCNDEFMessage
import platform.CoreNFC.NFCNDEFPayload
import platform.CoreNFC.NFCNDEFTagProtocol
import platform.CoreNFC.NFCPollingISO14443
import platform.CoreNFC.NFCPollingISO15693
import platform.CoreNFC.NFCPollingISO18092
import platform.CoreNFC.NFCReaderSession
import platform.CoreNFC.NFCTagProtocol
import platform.CoreNFC.NFCTagReaderSession
import platform.CoreNFC.NFCTagReaderSessionDelegateProtocol
import platform.Foundation.NSData
import platform.Foundation.NSError
import platform.Foundation.NSUserDefaults
import platform.Foundation.create
import platform.darwin.NSObject
import platform.darwin.dispatch_get_main_queue
import platform.posix.memcpy
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

// ---- NSData <-> ByteArray ------------------------------------------------------------------------

internal fun ByteArray.toNSData(): NSData =
    if (isEmpty()) NSData() else usePinned { NSData.create(bytes = it.addressOf(0), length = size.toULong()) }

internal fun NSData.toByteArray(): ByteArray {
    val len = length.toInt()
    val out = ByteArray(len)
    if (len > 0) out.usePinned { memcpy(it.addressOf(0), bytes, length) }
    return out
}

/**
 * Numeric value of a CoreNFC enum (NFCNDEFStatus, NFCTypeNameFormat, NFCMiFareFamily…).
 * Works whether Kotlin/Native imported the enum as a Kotlin enum class (CEnum) or as plain integers.
 */
internal fun enumCode(v: Any?): Long = when (v) {
    is CEnum -> enumCode(v.value)
    is UByte -> v.toLong()
    is UShort -> v.toLong()
    is UInt -> v.toLong()
    is ULong -> v.toLong()
    is Number -> v.toLong()
    else -> -1
}

private fun NSError.toNfcException(): NfcException = when (code) {
    100L, 104L -> NfcException.TagLost()
    200L -> NfcException.Cancelled()
    201L -> NfcException.Io("Scan timed out. Try again and hold the tag near the top of the iPhone.")
    203L -> NfcException.Io("NFC is busy. Try again in a moment.")
    400L -> NfcException.ReadOnly()
    402L -> NfcException.Io("The message is too large for this tag.")
    else -> NfcException.Io(localizedDescription)
}

// ---- Controller ---------------------------------------------------------------------------------

private class TagSessionDelegate(
    private val onDetect: (NFCTagReaderSession, List<*>) -> Unit,
    private val onInvalidate: (NSError) -> Unit,
) : NSObject(), NFCTagReaderSessionDelegateProtocol {
    override fun tagReaderSessionDidBecomeActive(session: NFCTagReaderSession) {}

    override fun tagReaderSession(session: NFCTagReaderSession, didDetectTags: List<*>) = onDetect(session, didDetectTags)

    override fun tagReaderSession(session: NFCTagReaderSession, didInvalidateWithError: NSError) = onInvalidate(didInvalidateWithError)
}

/**
 * iOS implementation on NFCTagReaderSession: iOS shows its own scanning sheet with [SessionRequest.prompt],
 * and the session stays open while [session]'s block talks to the tag.
 */
class IosNfcController : NfcController {
    private val _availability = MutableStateFlow(
        if (NFCReaderSession.readingAvailable) NfcAvailability.Available else NfcAvailability.Unsupported,
    )
    override val availability: StateFlow<NfcAvailability> = _availability
    override val providesScanUi = true
    override val canOpenSettings = false
    override fun openSettings() {}

    // CoreNFC holds its delegate weakly: keep it alive for the duration of the session.
    private var delegate: TagSessionDelegate? = null

    override suspend fun <T> session(request: SessionRequest, block: suspend (NfcTag) -> T): T {
        if (!NFCReaderSession.readingAvailable) throw NfcException.Unavailable("This device does not support NFC tag reading.")

        val detected = CompletableDeferred<NFCTagProtocol>()
        val sessionDelegate = TagSessionDelegate(
            onDetect = { session, tags ->
                val tag = tags.singleOrNull() as? NFCTagProtocol
                if (tag == null) {
                    session.alertMessage = if (tags.size > 1) "More than one tag found. Hold just one tag near the iPhone." else request.prompt
                    session.restartPolling()
                } else {
                    session.connectToTag(tag) { error ->
                        if (error != null) detected.completeExceptionally(error.toNfcException()) else detected.complete(tag)
                    }
                }
            },
            onInvalidate = { error -> detected.completeExceptionally(error.toNfcException()) },
        )
        delegate = sessionDelegate

        val session = NFCTagReaderSession(
            NFCPollingISO14443 or NFCPollingISO15693 or NFCPollingISO18092,
            sessionDelegate,
            dispatch_get_main_queue(),
        )
        session.alertMessage = request.prompt
        session.beginSession()

        try {
            val tag = detected.await()
            val result = block(IosNfcTag(tag))
            session.alertMessage = request.successMessage
            session.invalidateSession()
            return result
        } catch (e: CancellationException) {
            session.invalidateSession()
            throw e
        } catch (e: NfcException.Cancelled) {
            throw e
        } catch (e: Throwable) {
            session.invalidateSessionWithErrorMessage(e.message ?: "Something went wrong")
            throw e
        } finally {
            delegate = null
        }
    }
}

// ---- Tag ----------------------------------------------------------------------------------------

private suspend fun <T> nfcCall(start: (resume: (T) -> Unit, fail: (NSError) -> Unit) -> Unit): T =
    suspendCancellableCoroutine { cont ->
        start({ cont.resume(it) }, { cont.resumeWithException(it.toNfcException()) })
    }

internal class IosNfcTag(tag: NFCTagProtocol) : NfcTag {
    private val mifare: NFCMiFareTagProtocol? = tag.asNFCMiFareTag()
    private val iso7816: NFCISO7816TagProtocol? = tag.asNFCISO7816Tag()
    private val iso15693: NFCISO15693TagProtocol? = tag.asNFCISO15693Tag()
    private val felica: NFCFeliCaTagProtocol? = tag.asNFCFeliCaTag()

    /** Every concrete CoreNFC tag type conforms to NFCNDEFTag. */
    private val ndef: NFCNDEFTagProtocol? = listOfNotNull<Any>(mifare, iso7816, iso15693, felica).firstOrNull() as? NFCNDEFTagProtocol

    // NFCMiFareFamily: 1 unknown, 2 Ultralight, 3 Plus, 4 DESFire
    private val mifareFamily: Long = mifare?.let { enumCode(it.mifareFamily) } ?: -1

    override val uid: ByteArray = (mifare?.identifier ?: iso7816?.identifier ?: iso15693?.identifier ?: felica?.currentIDm)
        ?.toByteArray() ?: ByteArray(0)

    override val technologies: List<String> = when {
        mifare != null -> listOf("ISO 14443-A", "MIFARE")
        iso7816 != null -> listOf("ISO 14443", "ISO 7816")
        iso15693 != null -> listOf("ISO 15693")
        felica != null -> listOf("FeliCa")
        else -> emptyList()
    }

    override val typeHint: String = when {
        mifare != null -> when (mifareFamily) {
            2L -> "MIFARE Ultralight / NTAG"
            3L -> "MIFARE Plus"
            4L -> "MIFARE DESFire"
            else -> "MIFARE"
        }
        iso7816 != null -> "ISO 7816 (ISO-DEP)"
        iso15693 != null -> "ISO 15693 (NFC-V)"
        felica != null -> "FeliCa"
        else -> "NFC tag"
    }

    override val details: List<Pair<String, String>> = buildList {
        mifare?.historicalBytes?.let { add("Historical bytes" to it.toByteArray().toHex()) }
        iso7816?.let { t ->
            add("Selected AID" to t.initialSelectedAID)
            t.historicalBytes?.let { add("Historical bytes" to it.toByteArray().toHex()) }
            t.applicationData?.let { add("Application data" to it.toByteArray().toHex()) }
        }
        iso15693?.let { t ->
            add("IC manufacturer" to t.icManufacturerCode.toString())
            add("IC serial" to t.icSerialNumber.toByteArray().toHex())
        }
        felica?.let { add("System code" to it.currentSystemCode.toByteArray().toHex()) }
    }

    override val type2: Type2Transceiver? = mifare?.takeIf { mifareFamily == 2L }?.let { m ->
        Type2Transceiver { command ->
            nfcCall { ok, fail ->
                m.sendMiFareCommand(command.toNSData()) { response, error ->
                    if (error != null) fail(error) else ok(response?.toByteArray() ?: ByteArray(0))
                }
            }
        }
    }

    // iOS has no NdefFormatable equivalent; Type 2 tags are formatted with raw commands instead.
    override val canFormat = false

    private fun requireNdef(): NFCNDEFTagProtocol = ndef ?: throw NfcException.NotSupported("This tag does not support NDEF")

    override suspend fun ndefStatus(): NdefStatus {
        val t = ndef ?: return NdefStatus(false)
        return nfcCall { ok, fail ->
            t.queryNDEFStatusWithCompletionHandler { status, capacity, error ->
                if (error != null) fail(error)
                else {
                    // NFCNDEFStatus: 1 not supported, 2 read/write, 3 read-only
                    val code = enumCode(status)
                    ok(
                        NdefStatus(
                            supported = code == 2L || code == 3L,
                            writable = code == 2L,
                            capacity = capacity.toInt(),
                            canMakeReadOnly = code == 2L,
                            typeLabel = when {
                                mifare != null && mifareFamily == 2L -> "NFC Forum Type 2"
                                mifare != null || iso7816 != null -> "NFC Forum Type 4"
                                felica != null -> "NFC Forum Type 3"
                                iso15693 != null -> "NFC Forum Type 5"
                                else -> null
                            },
                        ),
                    )
                }
            }
        }
    }

    override suspend fun readNdef(): NdefMessage? {
        val t = requireNdef()
        return suspendCancellableCoroutine { cont ->
            t.readNDEFWithCompletionHandler { message, error ->
                when {
                    message != null -> cont.resume(message.toCommon())
                    error == null || error.code == 403L -> cont.resume(null) // 403: tag holds no NDEF message
                    else -> cont.resumeWithException(error.toNfcException())
                }
            }
        }
    }

    override suspend fun writeNdef(message: NdefMessage) {
        val t = requireNdef()
        nfcCall<Unit> { ok, fail ->
            t.writeNDEF(message.toIos()) { error -> if (error != null) fail(error) else ok(Unit) }
        }
    }

    override suspend fun makeReadOnly() {
        val t = requireNdef()
        nfcCall<Unit> { ok, fail ->
            t.writeLockWithCompletionHandler { error -> if (error != null) fail(error) else ok(Unit) }
        }
    }

    override suspend fun formatNdef(message: NdefMessage) =
        throw NfcException.NotSupported("iOS can't format this tag type")
}

private fun NFCNDEFMessage.toCommon(): NdefMessage = NdefMessage(
    records.mapNotNull { it as? NFCNDEFPayload }.map { p ->
        NdefRecord(
            tnf = enumCode(p.typeNameFormat).toInt().coerceIn(0, 7),
            type = p.type.toByteArray(),
            id = p.identifier.toByteArray(),
            payload = p.payload.toByteArray(),
        )
    },
)

private fun NdefMessage.toIos(): NFCNDEFMessage = NFCNDEFMessage(
    records.ifEmpty { listOf(NdefRecord.EMPTY) }.map { r ->
        NFCNDEFPayload(typeNameFormat(r.tnf), r.type.toNSData(), r.id.toNSData(), r.payload.toNSData())
    },
)

// ---- Storage ------------------------------------------------------------------------------------

class IosKeyValueStore : KeyValueStore {
    private val defaults = NSUserDefaults.standardUserDefaults
    override fun getString(key: String): String? = defaults.stringForKey(key)
    override fun putString(key: String, value: String?) {
        if (value == null) defaults.removeObjectForKey(key) else defaults.setObject(value, forKey = key)
    }
}
