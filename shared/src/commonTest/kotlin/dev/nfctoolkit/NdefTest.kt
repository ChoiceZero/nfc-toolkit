package dev.nfctoolkit

import dev.nfctoolkit.ndef.NdefCodec
import dev.nfctoolkit.ndef.NdefFormatException
import dev.nfctoolkit.ndef.NdefMessage
import dev.nfctoolkit.ndef.NdefRecord
import dev.nfctoolkit.ndef.RecordDraft
import dev.nfctoolkit.ndef.RecordKind
import dev.nfctoolkit.ndef.RecordParser
import dev.nfctoolkit.ndef.Records
import dev.nfctoolkit.ndef.Tnf
import dev.nfctoolkit.ndef.VCard
import dev.nfctoolkit.ndef.WifiCredential
import dev.nfctoolkit.ndef.WifiSecurity
import dev.nfctoolkit.ndef.WifiWsc
import dev.nfctoolkit.ndef.hexToBytes
import dev.nfctoolkit.ndef.toHex
import dev.nfctoolkit.ndef.toMessage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull

class NdefTest {

    @Test
    fun encodesUriRecordWithPrefixCompression() {
        val msg = NdefMessage(Records.uri("https://example.com"))
        // D1 = MB|ME|SR|TNF=1, type length 1, payload length 12, 'U', code 0x04 ("https://")
        assertEquals("D1010C5504" + "example.com".encodeToByteArray().toHex(), msg.toByteArray().toHex())
    }

    @Test
    fun picksLongestUriPrefix() {
        val r = Records.uri("https://www.nfc.org")
        assertEquals(0x02, r.payload[0].toInt())
        assertEquals("https://www.nfc.org", Records.decodeUri(r))
    }

    @Test
    fun decodesKnownAndroidEncodedText() {
        // Text "hello" in English as produced by android.nfc.NdefRecord.createTextRecord.
        val msg = NdefCodec.decode("D101085402656E68656C6C6F".hexToBytes())
        val t = Records.decodeText(msg.records.single())!!
        assertEquals("hello", t.text)
        assertEquals("en", t.languageCode)
    }

    @Test
    fun decodesUtf16Text() {
        val payload = byteArrayOf(0x82.toByte(), 'e'.code.toByte(), 'n'.code.toByte(), 0x00, 0x48, 0x00, 0x69)
        val t = Records.decodeText(NdefRecord(Tnf.WELL_KNOWN, NdefRecord.RTD_TEXT, payload = payload))!!
        assertEquals("Hi", t.text)
        assertEquals(true, t.utf16)
    }

    @Test
    fun roundTripsMultiRecordMessageWithLongPayloadAndId() {
        val long = ByteArray(300) { it.toByte() }
        val msg = NdefMessage(
            Records.text("héllo wörld", "de"),
            NdefRecord(Tnf.MIME_MEDIA, "application/octet-stream".encodeToByteArray(), "id1".encodeToByteArray(), long),
            Records.androidApp("com.example.app"),
        )
        val bytes = msg.toByteArray()
        assertEquals(msg, NdefCodec.decode(bytes))
        // First header has MB, last has ME, long record is not SR.
        assertEquals(0x91, bytes[0].toInt() and 0xFF)
    }

    @Test
    fun decodesChunkedRecords() {
        // Two chunks: "ab" + "cd" for MIME text/plain.
        val bytes = (
            // first chunk: MB|CF|SR|TNF=2 = 0xB2, type length 10, payload length 2
            "B20A02" + "746578742F706C61696E" + "6162" +
                // terminating chunk: ME|SR|TNF=6 = 0x56, type length 0, payload length 2
                "560002" + "6364"
            ).hexToBytes()
        val msg = NdefCodec.decode(bytes)
        assertEquals("abcd", msg.records.single().payload.decodeToString())
        assertEquals("text/plain", msg.records.single().typeString)
    }

    @Test
    fun rejectsTruncatedMessage() {
        assertFailsWith<NdefFormatException> { NdefCodec.decode("D1010C5504".hexToBytes()) }
    }

    @Test
    fun emptyMessageEncodesAsSingleEmptyRecord() {
        assertEquals("D00000", NdefMessage.EMPTY.toByteArray().toHex())
        assertEquals(true, NdefCodec.decode("D00000".hexToBytes()).isEffectivelyEmpty)
    }

    @Test
    fun wifiRoundTrip() {
        val cred = WifiCredential("Home Net", "hunter22secret", WifiSecurity.WPA2_PERSONAL)
        val record = WifiWsc.record(cred)
        assertEquals(Records.MIME_WIFI, record.typeString)
        assertEquals(cred, WifiWsc.decode(record.payload))
        val parsed = RecordParser.parse(record)
        assertEquals(RecordKind.Wifi, parsed.kind)
        assertEquals("Home Net", parsed.value)
    }

    @Test
    fun vcardRoundTrip() {
        val draft = RecordDraft.ContactCard(name = "Ada Lovelace", phone = "+44 123", email = "ada@example.com", organization = "Analytical, Ltd")
        val parsed = RecordParser.parse(draft.toRecord())
        assertEquals(RecordKind.Contact, parsed.kind)
        assertEquals(draft, parsed.draft)
        assertEquals("Ada Lovelace", VCard.decode(VCard.encode(VCard.decode(draft.toRecord().payload.decodeToString()))).name)
    }

    @Test
    fun draftsRoundTripThroughParser() {
        val drafts = listOf(
            RecordDraft.Text("Hello", "en"),
            RecordDraft.Url("https://example.com/path?x=1"),
            RecordDraft.Phone("+34600111222"),
            RecordDraft.Email("a@b.co", "Hi there", "Line & more"),
            RecordDraft.Sms("+34600111222", "On my way"),
            RecordDraft.Location("40.4168", "-3.7038", webLink = true),
            RecordDraft.Location("40.4168", "-3.7038", webLink = false),
            RecordDraft.AndroidApp("com.example.app"),
            RecordDraft.Mime("text/plain", "plain"),
            RecordDraft.Wifi("Cafe", "", WifiSecurity.OPEN),
        )
        drafts.forEach { assertNull(it.validate(), "draft $it should validate") }
        val parsed = RecordParser.parse(NdefCodec.decode(drafts.toMessage().toByteArray()))
        assertEquals(drafts, parsed.map { it.draft })
    }

    @Test
    fun unknownRecordsRoundTripAsRaw() {
        val r = NdefRecord(Tnf.EXTERNAL, "example.com:thing".encodeToByteArray(), payload = byteArrayOf(1, 2, 3))
        val parsed = RecordParser.parse(r)
        val raw = assertIs<RecordDraft.Raw>(parsed.draft)
        assertEquals(r, raw.toRecord())
    }

    @Test
    fun smartPosterExposesUriAndTitle() {
        val sp = Records.smartPoster("https://nfc.org", "NFC Forum")
        val parsed = RecordParser.parse(sp)
        assertEquals(RecordKind.SmartPoster, parsed.kind)
        assertEquals("https://nfc.org", parsed.openUri)
        assertEquals("NFC Forum", parsed.title)
    }

    @Test
    fun validationCatchesBadInput() {
        assertEquals("WPA passwords are 8–63 characters", RecordDraft.Wifi("x", "short").validate())
        assertEquals("Latitude must be between -90 and 90", RecordDraft.Location("91", "0").validate())
        assertEquals("Payload is not valid hex", RecordDraft.Raw(payloadHex = "zz", type = "a:b").validate())
    }
}
