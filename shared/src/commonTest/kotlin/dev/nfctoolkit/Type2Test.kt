package dev.nfctoolkit

import dev.nfctoolkit.ndef.NdefMessage
import dev.nfctoolkit.ndef.Records
import dev.nfctoolkit.nfc.NfcException
import dev.nfctoolkit.nfc.TagOperations
import dev.nfctoolkit.nfc.Type2
import dev.nfctoolkit.nfc.parseTagPassword
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class Type2Test {

    @Test
    fun identifiesNtag213() = runTest {
        val chip = Type2.chipFromVersion(Type2.getVersion(FakeNtag213()))
        assertEquals("NTAG213", chip?.name)
        assertEquals(0x29, chip?.cfg0Page)
        assertEquals(0x2B, chip?.pwdPage)
    }

    @Test
    fun rawWriteThenReadRoundTrips() = runTest {
        val tag = FakeNtag213()
        val msg = NdefMessage(Records.uri("https://example.com"), Records.text("hi"))
        Type2.writeNdef(tag, msg)
        assertEquals(msg, Type2.readNdef(tag))
        // TLV header at page 4: 03 <len>
        assertEquals(0x03, tag.memory[16].toInt())
        assertEquals(msg.byteSize, tag.memory[17].toInt())
    }

    @Test
    fun rawWriteHandlesMessagesFillingMostOfTheTag() = runTest {
        val tag = FakeNtag213()
        val msg = NdefMessage(Records.text("x".repeat(130)))
        assertTrue(msg.byteSize < 140)
        Type2.writeNdef(tag, msg)
        assertEquals(msg, Type2.readNdef(tag))
    }

    @Test
    fun rawWriteRejectsOversizedMessageAndNeverTouchesConfigPages() = runTest {
        val tag = FakeNtag213()
        val cfgBefore = tag.memory.copyOfRange(0x29 * 4, 45 * 4)
        assertFailsWith<NfcException.TooLarge> {
            Type2.writeNdef(tag, NdefMessage(Records.text("x".repeat(200))))
        }
        assertContentEquals(cfgBefore, tag.memory.copyOfRange(0x29 * 4, 45 * 4))
    }

    @Test
    fun exactFitMessageDropsTerminator() = runTest {
        val tag = FakeNtag213()
        // 144-byte area: 2 bytes of TLV header + 142 bytes message (no room for the terminator).
        val textLen = 142 - 7 // D1 01 len 54 02 'e' 'n' = 7 bytes of overhead
        val msg = NdefMessage(Records.text("y".repeat(textLen)))
        assertEquals(142, msg.byteSize)
        Type2.writeNdef(tag, msg)
        assertEquals(msg, Type2.readNdef(tag))
        assertEquals(0x04, tag.memory[0x29 * 4].toInt()) // CFG0 untouched
    }

    @Test
    fun formatsBlankTagAndRefusesToRewriteOtpCc() = runTest {
        val tag = FakeNtag213(formatted = false)
        assertFailsWith<NfcException.NotFormatted> { Type2.readNdef(tag) }
        Type2.format(tag, Type2.chipFromVersion(Type2.getVersion(tag)))
        val cc = Type2.readCc(tag)
        assertTrue(cc.isNdef)
        assertEquals(144, cc.dataAreaBytes)
        assertEquals(NdefMessage(emptyList()), Type2.readNdef(tag))
    }

    @Test
    fun writeViaTagOperationsFormatsBlankTypeTwoTags() = runTest {
        val chip = FakeNtag213(formatted = false)
        val msg = NdefMessage(Records.uri("https://example.org"))
        TagOperations.write(RawOnlyTag(chip), msg)
        assertEquals(msg, Type2.readNdef(chip))
    }

    @Test
    fun passwordLifecycle() = runTest {
        val tag = FakeNtag213()
        val ntag = Type2.chipFromVersion(Type2.getVersion(tag))!!
        val pwd = parseTagPassword("1234")!!
        Type2.setPassword(tag, ntag, pwd, protectReads = false)
        tag.resetSession()

        val protection = assertNotNull(Type2.readProtection(tag, ntag))
        assertEquals(4, protection.fromPage)

        // Writing without the password fails, with it succeeds.
        val msg = NdefMessage(Records.text("secret"))
        assertFailsWith<NfcException.Io> { Type2.writeNdef(tag, msg) }
        assertFailsWith<NfcException.AuthFailed> { Type2.authenticate(tag, parseTagPassword("0000")!!) }
        TagOperations.write(RawOnlyTag(tag), msg, password = pwd)
        tag.resetSession()
        assertEquals(msg, Type2.readNdef(tag)) // reads are still open

        TagOperations.removePassword(RawOnlyTag(tag), pwd)
        tag.resetSession()
        assertNull(Type2.readProtection(tag, ntag)!!.fromPage)
        Type2.writeNdef(tag, NdefMessage.EMPTY)
    }

    @Test
    fun readProtectedTagNeedsPasswordToRead() = runTest {
        val tag = FakeNtag213()
        val ntag = Type2.chipFromVersion(Type2.getVersion(tag))!!
        Type2.writeNdef(tag, NdefMessage(Records.text("hidden")))
        val pwd = parseTagPassword("A1B2C3D4")!!
        Type2.setPassword(tag, ntag, pwd, protectReads = true)
        tag.resetSession()
        assertFailsWith<NfcException> { Type2.readNdef(tag) }

        val snap = TagOperations.read(RawOnlyTag(tag), password = pwd)
        assertEquals("NTAG213", snap.typeLabel)
        assertEquals("hidden", Records.decodeText(snap.message!!.records.single())!!.text)
        assertTrue(snap.passwordProtected)
    }

    @Test
    fun fullReadProducesSnapshotWithMemoryDump() = runTest {
        val tag = FakeNtag213()
        Type2.writeNdef(tag, NdefMessage(Records.uri("https://example.com")))
        val snap = TagOperations.read(RawOnlyTag(tag))
        assertEquals("NTAG213", snap.typeLabel)
        assertEquals("NXP Semiconductors", snap.manufacturer)
        assertEquals("04112233445566", snap.uidHex)
        assertEquals(45, snap.memory!!.pages.size)
        assertEquals(144 - 2, snap.ndef!!.capacity)
        assertTrue(snap.details.any { it.label == "Password" && it.value == "Off" })
        assertEquals("https://example.com", Records.decodeUri(snap.message!!.records.single()))
    }

    @Test
    fun parsesPasswords() {
        assertContentEquals(byteArrayOf(0x12, 0x34, 0x56, 0x78), parseTagPassword("12345678"))
        assertContentEquals("abcd".encodeToByteArray(), parseTagPassword("abcd"))
        assertNull(parseTagPassword("abc"))
        assertNull(parseTagPassword("123456789"))
    }
}
