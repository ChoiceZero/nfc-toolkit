package dev.nfctoolkit

import android.nfc.cardemulation.HostApduService
import android.os.Bundle
import dev.nfctoolkit.nfc.Type4TagEmulator

/**
 * Serves the emulated tag to readers. Android routes APDUs here once a reader selects the NDEF
 * application (see res/xml/apduservice.xml). It answers only while the app is in front and
 * emulating, so the phone never acts as a tag in the background.
 */
class NdefHostApduService : HostApduService() {
    override fun processCommandApdu(commandApdu: ByteArray, extras: Bundle?): ByteArray =
        HceBridge.active()?.process(commandApdu) ?: Type4TagEmulator.SW_NOT_FOUND

    override fun onDeactivated(reason: Int) {
        HceBridge.emulator?.deselect()
    }
}

/** Shared between the activity's controller and [NdefHostApduService], which Android starts on its own. */
internal object HceBridge {
    @Volatile
    var emulator: Type4TagEmulator? = null

    @Volatile
    var foreground = false

    fun active(): Type4TagEmulator? = emulator?.takeIf { foreground }
}
