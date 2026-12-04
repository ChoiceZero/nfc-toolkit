package dev.nfctoolkit

import dev.nfctoolkit.ndef.NdefCodec
import dev.nfctoolkit.ndef.NdefMessage
import dev.nfctoolkit.ndef.Records
import dev.nfctoolkit.ndef.hexToBytes
import dev.nfctoolkit.ndef.toHex
import dev.nfctoolkit.nfc.Type4TagEmulator
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class EmulationTest {
    private fun Type4TagEmulator.send(hex: String): String = process(hex.hexToBytes()).toHex()

    /** Reads the NDEF message the way a Type 4 reader (Android, iOS) does: select, read CC, read NLEN, read in MLe chunks. */
    private fun readLikeAPhone(tag: Type4TagEmulator): NdefMessage {
        assertEquals("9000", tag.send("00A4040007D276000085010100"))
        assertEquals("9000", tag.send("00A4000C02E103"))
        val cc = tag.process("00B000000F".hexToBytes())
        assertEquals("9000", cc.copyOfRange(cc.size - 2, cc.size).toHex())
        val mle = ((cc[3].toInt() and 0xFF) shl 8) or (cc[4].toInt() and 0xFF)
        assertEquals("E104", cc.copyOfRange(9, 11).toHex())
        assertEquals("9000", tag.send("00A4000C02E104"))
        val nlenResp = tag.process("00B0000002".hexToBytes())
        val nlen = ((nlenResp[0].toInt() and 0xFF) shl 8) or (nlenResp[1].toInt() and 0xFF)
        var data = ByteArray(0)
        while (data.size < nlen) {
            val offset = 2 + data.size
            val le = minOf(mle, nlen - data.size)
            val resp = tag.process(byteArrayOf(0x00, 0xB0.toByte(), (offset ushr 8).toByte(), offset.toByte(), le.toByte()))
            assertEquals("9000", resp.copyOfRange(resp.size - 2, resp.size).toHex())
            data += resp.copyOfRange(0, resp.size - 2)
        }
        return NdefCodec.decode(data)
    }

    @Test
    fun aReaderGetsTheMessageBack() {
        val message = NdefMessage(listOf(Records.uri("https://example.com/nfc"), Records.text("Hola")))
        assertEquals(message.records, readLikeAPhone(Type4TagEmulator(message)).records)
    }

    @Test
    fun largeMessagesAreReadInChunks() {
        val message = NdefMessage(listOf(Records.text("x".repeat(2000))))
        var reads = 0
        val tag = Type4TagEmulator(message) { reads++ }
        assertEquals(message.records, readLikeAPhone(tag).records)
        assertEquals(1, reads)
    }

    @Test
    fun capabilityContainerDescribesAReadOnlyNdefFile() {
        val message = NdefMessage(listOf(Records.text("Hi")))
        val tag = Type4TagEmulator(message)
        tag.send("00A4040007D276000085010100")
        tag.send("00A4000C02E103")
        val fileSize = message.byteSize + 2
        val expected = "000F20" + "00F6" + "00FF" + "0406E104" + fileSize.toString(16).uppercase().padStart(4, '0') + "00FF" + "9000"
        assertEquals(expected, tag.send("00B000000F"))
    }

    @Test
    fun filesNeedTheNdefApplicationFirst() {
        val tag = Type4TagEmulator(NdefMessage(listOf(Records.text("Hi"))))
        assertEquals("6A82", tag.send("00A4000C02E103"))
        assertEquals("6986", tag.send("00B0000002"))
        assertEquals("6A82", tag.send("00A4040007A000000003101000")) // a payment AID
        tag.send("00A4040007D276000085010100")
        assertEquals("6A82", tag.send("00A4000C02E105"))
        tag.send("00A4000C02E104")
        tag.deselect()
        assertEquals("6986", tag.send("00B0000002"))
    }

    @Test
    fun theTagIsReadOnlyAndRejectsBadCommands() {
        val tag = Type4TagEmulator(NdefMessage(listOf(Records.text("Hi"))))
        tag.send("00A4040007D276000085010100")
        tag.send("00A4000C02E104")
        assertEquals("6982", tag.send("00D60000020000"))
        assertEquals("6D00", tag.send("00CA000000"))
        assertEquals("6E00", tag.send("80B0000002"))
        assertEquals("6700", tag.send("00B0"))
        assertEquals("6B00", tag.send("00B0FF0002"))
    }

    @Test
    fun eachReaderSessionCountsOnce() {
        var reads = 0
        val tag = Type4TagEmulator(NdefMessage(listOf(Records.text("Hi")))) { reads++ }
        readLikeAPhone(tag)
        readLikeAPhone(tag) // same field, selected again: a new read
        tag.deselect()
        tag.send("00A4040007D276000085010100")
        tag.send("00A4000C02E104")
        tag.send("00B0000002") // only NLEN: not a full read
        assertEquals(2, reads)
    }

    @Test
    fun oversizedMessagesAreRefused() {
        assertFailsWith<IllegalArgumentException> { Type4TagEmulator(NdefMessage(listOf(Records.text("x".repeat(70_000))))) }
    }
}
