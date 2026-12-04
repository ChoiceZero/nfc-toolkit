package dev.nfctoolkit

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.nfc.FormatException
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.nfc.TagLostException
import android.nfc.cardemulation.CardEmulation
import android.nfc.tech.IsoDep
import android.nfc.tech.MifareClassic
import android.nfc.tech.MifareUltralight
import android.nfc.tech.Ndef
import android.nfc.tech.NdefFormatable
import android.nfc.tech.NfcA
import android.nfc.tech.NfcB
import android.nfc.tech.NfcF
import android.nfc.tech.NfcV
import android.nfc.tech.TagTechnology
import android.os.Bundle
import android.provider.Settings
import dev.nfctoolkit.data.KeyValueStore
import dev.nfctoolkit.ndef.NdefCodec
import dev.nfctoolkit.ndef.NdefMessage
import dev.nfctoolkit.ndef.toHex
import dev.nfctoolkit.nfc.NdefStatus
import dev.nfctoolkit.nfc.NfcAvailability
import dev.nfctoolkit.nfc.NfcController
import dev.nfctoolkit.nfc.NfcException
import dev.nfctoolkit.nfc.NfcTag
import dev.nfctoolkit.nfc.SessionRequest
import dev.nfctoolkit.nfc.TagEmulation
import dev.nfctoolkit.nfc.Type2Transceiver
import dev.nfctoolkit.nfc.Type4TagEmulator
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.io.IOException

/**
 * Android implementation. Reader mode stays enabled while the activity is resumed so the system
 * never dispatches tags to other apps while this one is in front; tags are only acted on while a
 * [session] is waiting for one. While a tag is emulated, reader mode is off: it would stop the
 * phone from acting as a card.
 */
class AndroidNfcController(private val activity: Activity) : NfcController {
    private val adapter: NfcAdapter? = NfcAdapter.getDefaultAdapter(activity)
    private val _availability = MutableStateFlow(currentAvailability())
    override val availability: StateFlow<NfcAvailability> = _availability
    override val providesScanUi = false
    override val canOpenSettings = true

    @Volatile
    private var pending: CompletableDeferred<Tag>? = null
    private var resumed = false

    override val emulation: TagEmulation? =
        if (adapter != null && activity.packageManager.hasSystemFeature(PackageManager.FEATURE_NFC_HOST_CARD_EMULATION)) {
            HostCardEmulation()
        } else {
            null
        }

    init {
        // A new activity starts with a fresh UI state that isn't emulating anything.
        HceBridge.emulator = null
    }

    private fun currentAvailability() = when {
        adapter == null -> NfcAvailability.Unsupported
        !adapter.isEnabled -> NfcAvailability.Disabled
        else -> NfcAvailability.Available
    }

    /** Call from Activity.onResume. */
    fun onResume() {
        resumed = true
        _availability.value = currentAvailability()
        HceBridge.foreground = true
        if (HceBridge.emulator != null) preferOurService(true) else enableReaderMode()
    }

    /** Call from Activity.onPause. */
    fun onPause() {
        resumed = false
        HceBridge.foreground = false
        if (HceBridge.emulator != null) preferOurService(false)
        runCatching { adapter?.disableReaderMode(activity) }
    }

    private fun enableReaderMode() {
        val flags = NfcAdapter.FLAG_READER_NFC_A or NfcAdapter.FLAG_READER_NFC_B or
            NfcAdapter.FLAG_READER_NFC_F or NfcAdapter.FLAG_READER_NFC_V or NfcAdapter.FLAG_READER_NFC_BARCODE
        val extras = Bundle().apply { putInt(NfcAdapter.EXTRA_READER_PRESENCE_CHECK_DELAY, 250) }
        runCatching { adapter?.enableReaderMode(activity, { tag -> pending?.complete(tag) }, flags, extras) }
    }

    /** Routes the NDEF application to this app even when another installed app also claims it. */
    private fun preferOurService(prefer: Boolean) {
        val cardEmulation = adapter?.let { runCatching { CardEmulation.getInstance(it) }.getOrNull() } ?: return
        runCatching {
            if (prefer) cardEmulation.setPreferredService(activity, ComponentName(activity, NdefHostApduService::class.java))
            else cardEmulation.unsetPreferredService(activity)
        }
    }

    private inner class HostCardEmulation : TagEmulation {
        override fun start(message: NdefMessage, onRead: () -> Unit) {
            when (currentAvailability().also { _availability.value = it }) {
                NfcAvailability.Unsupported -> throw NfcException.Unavailable("This device has no NFC hardware.")
                NfcAvailability.Disabled -> throw NfcException.Unavailable("NFC is turned off. Enable it in Settings.")
                NfcAvailability.Available -> {}
            }
            HceBridge.emulator = Type4TagEmulator(message, onRead)
            if (resumed) {
                runCatching { adapter?.disableReaderMode(activity) }
                preferOurService(true)
            }
        }

        override fun stop() {
            if (HceBridge.emulator == null) return
            HceBridge.emulator = null
            if (resumed) {
                preferOurService(false)
                enableReaderMode()
            }
        }
    }

    override fun openSettings() {
        activity.startActivity(Intent(Settings.ACTION_NFC_SETTINGS))
    }

    override suspend fun <T> session(request: SessionRequest, block: suspend (NfcTag) -> T): T {
        when (currentAvailability().also { _availability.value = it }) {
            NfcAvailability.Unsupported -> throw NfcException.Unavailable("This device has no NFC hardware.")
            NfcAvailability.Disabled -> throw NfcException.Unavailable("NFC is turned off. Enable it in Settings.")
            NfcAvailability.Available -> {}
        }
        val deferred = CompletableDeferred<Tag>()
        pending = deferred
        try {
            val tag = deferred.await()
            pending = null
            val nfcTag = AndroidNfcTag(tag)
            return try {
                withContext(Dispatchers.IO) { block(nfcTag) }
            } finally {
                nfcTag.close()
            }
        } finally {
            if (pending === deferred) pending = null
        }
    }
}

/** Wraps android.nfc.Tag. Only one technology can be connected at a time, so we switch as needed. */
internal class AndroidNfcTag(private val tag: Tag) : NfcTag {
    private val ndef: Ndef? = Ndef.get(tag)
    private val formatable: NdefFormatable? = NdefFormatable.get(tag)
    private val nfcA: NfcA? = NfcA.get(tag)
    private var connected: TagTechnology? = null

    override val uid: ByteArray = tag.id ?: ByteArray(0)
    override val technologies: List<String> = tag.techList.map { it.substringAfterLast('.') }

    override val typeHint: String = when {
        MifareClassic.get(tag) != null -> MifareClassic.get(tag)!!.let { mc ->
            "MIFARE Classic " + when (mc.size) {
                MifareClassic.SIZE_MINI -> "Mini"
                MifareClassic.SIZE_1K -> "1K"
                MifareClassic.SIZE_2K -> "2K"
                MifareClassic.SIZE_4K -> "4K"
                else -> ""
            }
        }
        MifareUltralight.get(tag) != null -> when (MifareUltralight.get(tag)!!.type) {
            MifareUltralight.TYPE_ULTRALIGHT_C -> "MIFARE Ultralight C"
            else -> "MIFARE Ultralight"
        }
        IsoDep.get(tag) != null -> "ISO 14443-4 (ISO-DEP)"
        NfcV.get(tag) != null -> "ISO 15693 (NFC-V)"
        NfcF.get(tag) != null -> "FeliCa (NFC-F)"
        NfcB.get(tag) != null -> "ISO 14443-3B"
        nfcA != null -> "ISO 14443-3A"
        else -> "NFC tag"
    }

    override val details: List<Pair<String, String>> = buildList {
        nfcA?.let {
            add("ATQA" to it.atqa.toHex())
            add("SAK" to it.sak.toString(16).uppercase().padStart(2, '0'))
        }
        MifareClassic.get(tag)?.let { add("Sectors" to "${it.sectorCount} · ${it.blockCount} blocks · ${it.size} B") }
        IsoDep.get(tag)?.let { iso ->
            iso.historicalBytes?.let { add("Historical bytes" to it.toHex()) }
            iso.hiLayerResponse?.let { add("Hi-layer response" to it.toHex()) }
            add("Max transceive" to "${iso.maxTransceiveLength} B")
        }
        NfcV.get(tag)?.let {
            add("DSFID" to it.dsfId.toString(16).uppercase())
            add("Response flags" to it.responseFlags.toString(16).uppercase())
        }
        NfcF.get(tag)?.let {
            add("System code" to it.systemCode.toHex())
            add("Manufacturer" to it.manufacturer.toHex())
        }
        NfcB.get(tag)?.let {
            add("Application data" to it.applicationData.toHex())
            add("Protocol info" to it.protocolInfo.toHex())
        }
    }

    /** NFC Forum Type 2: ISO 14443-3A with SAK 0x00 (NTAG, Ultralight). */
    override val type2: Type2Transceiver? =
        nfcA?.takeIf { it.sak.toInt() == 0 }?.let { a -> Type2Transceiver { cmd -> io { use(a).transceive(cmd) } } }

    override val isoDep: Type2Transceiver? =
        IsoDep.get(tag)?.let { iso -> Type2Transceiver { apdu -> io { use(iso).transceive(apdu) } } }

    override val canFormat: Boolean get() = formatable != null && ndef == null

    private fun <T : TagTechnology> use(tech: T): T {
        if (connected !== tech) {
            connected?.let { runCatching { it.close() } }
            connected = null
            tech.connect()
            connected = tech
        }
        return tech
    }

    fun close() {
        connected?.let { runCatching { it.close() } }
        connected = null
    }

    private suspend fun <T> io(block: () -> T): T = withContext(Dispatchers.IO) {
        try {
            block()
        } catch (e: TagLostException) {
            throw NfcException.TagLost(e)
        } catch (e: FormatException) {
            throw NfcException.Io("The tag contains malformed NDEF data", e)
        } catch (e: SecurityException) {
            // Thrown when the Tag object is stale (tag removed and re-presented).
            throw NfcException.TagLost(e)
        } catch (e: IOException) {
            throw NfcException.Io(e.message?.takeIf { it.isNotBlank() } ?: "Communication with the tag failed", e)
        }
    }

    private fun label(type: String?): String? = when (type) {
        Ndef.NFC_FORUM_TYPE_1 -> "NFC Forum Type 1"
        Ndef.NFC_FORUM_TYPE_2 -> "NFC Forum Type 2"
        Ndef.NFC_FORUM_TYPE_3 -> "NFC Forum Type 3"
        Ndef.NFC_FORUM_TYPE_4 -> "NFC Forum Type 4"
        Ndef.MIFARE_CLASSIC -> "MIFARE Classic"
        null -> null
        else -> type.substringAfterLast('.')
    }

    override suspend fun ndefStatus(): NdefStatus {
        val n = ndef ?: return NdefStatus(supported = false)
        return io {
            use(n)
            NdefStatus(true, n.isWritable, n.maxSize, n.canMakeReadOnly(), label(n.type))
        }
    }

    override suspend fun readNdef(): NdefMessage? {
        val n = ndef ?: return null
        return io {
            use(n)
            n.ndefMessage?.toByteArray()?.let { NdefCodec.decode(it) }
        }
    }

    override suspend fun writeNdef(message: NdefMessage) {
        val n = ndef ?: throw NfcException.NotFormatted()
        io {
            use(n)
            if (!n.isWritable) throw NfcException.ReadOnly()
            n.writeNdefMessage(android.nfc.NdefMessage(message.toByteArray()))
        }
    }

    override suspend fun makeReadOnly() {
        val n = ndef ?: throw NfcException.NotFormatted()
        io {
            use(n)
            if (!n.canMakeReadOnly()) throw NfcException.NotSupported("This tag type can't be made read-only")
            if (!n.makeReadOnly()) throw NfcException.Io("The tag refused to lock")
        }
    }

    override suspend fun formatNdef(message: NdefMessage) {
        val f = formatable ?: throw NfcException.NotSupported("This tag can't be NDEF-formatted by Android")
        io {
            use(f)
            f.format(android.nfc.NdefMessage(message.toByteArray()))
        }
    }
}

class AndroidKeyValueStore(context: Context) : KeyValueStore {
    private val prefs = context.getSharedPreferences("nfc_toolkit", Context.MODE_PRIVATE)
    override fun getString(key: String): String? = prefs.getString(key, null)
    override fun putString(key: String, value: String?) {
        prefs.edit().apply { if (value == null) remove(key) else putString(key, value) }.apply()
    }
}
