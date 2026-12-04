package dev.nfctoolkit

import dev.nfctoolkit.data.InMemoryStore
import dev.nfctoolkit.data.Repository
import dev.nfctoolkit.data.Template
import dev.nfctoolkit.data.TemplateTransfer
import dev.nfctoolkit.ndef.NdefMessage
import dev.nfctoolkit.ndef.Presets
import dev.nfctoolkit.ndef.RecordDraft
import dev.nfctoolkit.ndef.Tnf
import dev.nfctoolkit.ndef.toHex
import dev.nfctoolkit.ndef.toMessage
import dev.nfctoolkit.nfc.NfcException
import dev.nfctoolkit.nfc.RawCommands
import dev.nfctoolkit.nfc.RawTransport
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AdvancedTest {

    // ---- record presets ------------------------------------------------------------------------

    @Test
    fun searchEncodesTheQuery() {
        assertEquals("https://www.google.com/search?q=nfc%20tags%20%26%20more", Presets.search("nfc tags & more").url)
        assertEquals("https://duckduckgo.com/?q=caf%C3%A9", Presets.search("café", Presets.SearchEngine.DuckDuckGo).url)
        assertFailsWith<IllegalArgumentException> { Presets.search("  ") }
    }

    @Test
    fun navigationAndMapLinks() {
        assertEquals(
            "https://www.google.com/maps/dir/?api=1&destination=Gran%20V%C3%ADa%201%2C%20Bilbao&travelmode=walking",
            Presets.navigation("Gran Vía 1, Bilbao", Presets.TravelMode.Walking).url,
        )
        assertEquals("https://www.google.com/maps/search/?api=1&query=pharmacy%20near%20Bilbao", Presets.nearby("pharmacy", "Bilbao").url)
        assertEquals("https://www.google.com/maps/@?api=1&map_action=pano&viewpoint=43.26,-2.93", Presets.streetView("43.26", "-2.93").url)
        assertFailsWith<IllegalArgumentException> { Presets.streetView("91", "0") }
    }

    @Test
    fun socialStripsTheAtSign() {
        assertEquals("https://www.instagram.com/nfc.toolkit", Presets.social(Presets.SocialNetwork.Instagram, "@nfc.toolkit").url)
        assertEquals("https://www.tiktok.com/@someone", Presets.social(Presets.SocialNetwork.TikTok, "someone").url)
        assertFailsWith<IllegalArgumentException> { Presets.social(Presets.SocialNetwork.X, "two words") }
    }

    @Test
    fun bitcoinBuildsBip21Uri() {
        val addr = "bc1qar0srrr7xfkvy5l643lydnw9re59gtzzwf5mdq"
        assertEquals("bitcoin:$addr", Presets.bitcoin(addr).url)
        assertEquals("bitcoin:$addr?amount=0.001&label=Coffee%20shop", Presets.bitcoin(addr, "0.001", "Coffee shop").url)
        assertFailsWith<IllegalArgumentException> { Presets.bitcoin(addr, "-1") }
        assertFailsWith<IllegalArgumentException> { Presets.bitcoin("not an address") }
        assertNull(Presets.bitcoin(addr).validate())
    }

    @Test
    fun bluetoothOobPayloadIsLittleEndianWithLocalName() {
        // length 13 (LE) · address reversed · EIR: len 4, type 0x09 (complete local name), "Spk"
        assertEquals("0D00554433221100040953706B", Presets.bluetoothPayload("00:11:22:33:44:55", "Spk").toHex())
        assertEquals("0800FFEEDDCCBBAA", Presets.bluetoothPayload("aa-bb-cc-dd-ee-ff").toHex())
        assertFailsWith<IllegalArgumentException> { Presets.bluetoothPayload("00:11:22") }

        val draft = Presets.bluetooth("00:11:22:33:44:55", "Spk")
        assertNull(draft.validate())
        val record = listOf<RecordDraft>(draft).toMessage().records.single()
        assertEquals(Tnf.MIME_MEDIA, record.tnf)
        assertEquals(Presets.MIME_BLUETOOTH_OOB, record.typeString)
    }

    @Test
    fun emergencySkipsBlankFields() {
        val text = Presets.emergency("Ane", bloodType = "O+", contactPhone = "+34 600 000 000").text
        assertEquals("EMERGENCY INFORMATION\nName: Ane\nBlood type: O+\nEmergency contact: +34 600 000 000", text)
        assertFailsWith<IllegalArgumentException> { Presets.emergency("") }
    }

    // ---- raw commands --------------------------------------------------------------------------

    @Test
    fun parsesCommandScripts() {
        val cmds = RawCommands.parse("0x60\n30 00   # read pages 0-3\n\n// comment\n3A:00:0F\n0x30,0x04")
        assertEquals(listOf("60", "3000", "3A000F", "3004"), cmds.map { it.toHex() })
        val e = assertFailsWith<IllegalArgumentException> { RawCommands.parse("60\n3Z") }
        assertTrue(e.message!!.startsWith("Line 2"))
        assertFailsWith<IllegalArgumentException> { RawCommands.parse("# nothing") }
    }

    @Test
    fun sendsRawCommandsOverNfcA() = runTest {
        val tag = RawOnlyTag(FakeNtag213())
        val log = RawCommands.run(tag, RawCommands.parse("60\n30 00\n3C 00"))
        assertEquals(3, log.size)
        assertTrue(log.all { it.transport == RawTransport.NfcA && it.error == null })
        assertEquals("00 04 04 02 01 00 0F 03", log[0].response)
        assertEquals("04 11 22 BF", log[1].response!!.take(11))
        assertEquals(32, log[2].response!!.split(' ').size)
    }

    @Test
    fun isoDepIsRefusedWhenTheTagHasNoIsoDep() = runTest {
        assertFailsWith<NfcException.NotSupported> {
            RawCommands.run(RawOnlyTag(FakeNtag213()), RawCommands.parse("00 A4 04 00"), RawTransport.IsoDep)
        }
    }

    // ---- template export / import --------------------------------------------------------------

    @Test
    fun templatesRoundTripThroughExport() {
        val templates = listOf(
            Template("Shop", listOf(RecordDraft.Url("https://example.com"), RecordDraft.Text("hola", "es"))),
            Template("Wi-Fi", listOf(RecordDraft.Wifi("Home", "secret123"))),
        )
        val json = TemplateTransfer.export(templates)
        assertTrue(json.contains(TemplateTransfer.FORMAT))
        assertEquals(templates, TemplateTransfer.import(json))
        // A bare list (the storage format) is accepted too.
        assertEquals(templates.take(1), TemplateTransfer.import("""[{"name":"Shop","records":[{"type":"url","url":"https://example.com"},{"type":"text","text":"hola","language":"es"}]}]"""))
    }

    @Test
    fun rawRecordsCanBeSavedAndExported() {
        // Raw's own "type" property used to clash with the JSON class discriminator and crash on save.
        val raw = listOf<RecordDraft>(Presets.bluetooth("00:11:22:33:44:55", "Spk"), RecordDraft.Raw(type = "example.com:t", payloadHex = "01"))
        val repo = Repository(InMemoryStore())
        repo.saveDraft(raw)
        assertEquals(raw, repo.loadDraft())
        val templates = listOf(Template("BT", raw))
        assertEquals(templates, TemplateTransfer.import(TemplateTransfer.export(templates)))
    }

    @Test
    fun rejectsForeignOrBrokenImports() {
        assertFailsWith<IllegalArgumentException> { TemplateTransfer.import("hello") }
        val e = assertFailsWith<IllegalArgumentException> { TemplateTransfer.import("""{"format":"other","templates":[]}""") }
        assertEquals("Not an NFC Toolkit templates export", e.message)
        assertFailsWith<IllegalArgumentException> { TemplateTransfer.import("") }
    }

    @Test
    fun presetsProduceWritableMessages() {
        val drafts = listOf<RecordDraft>(
            Presets.search("x"),
            Presets.address("Somewhere 1"),
            Presets.bluetooth("00:11:22:33:44:55"),
            Presets.emergency("A"),
        )
        drafts.forEach { assertNull(it.validate(), it.toString()) }
        val msg = drafts.toMessage()
        assertEquals(msg, NdefMessage.parse(msg.toByteArray()))
        assertIs<RecordDraft.Url>(drafts[0])
    }
}
