package dev.nfctoolkit.ndef

/** NDEF Type Name Format values (NFC Forum NDEF 1.0, section 3.2.6). */
object Tnf {
    const val EMPTY = 0x00
    const val WELL_KNOWN = 0x01
    const val MIME_MEDIA = 0x02
    const val ABSOLUTE_URI = 0x03
    const val EXTERNAL = 0x04
    const val UNKNOWN = 0x05
    const val UNCHANGED = 0x06

    fun name(tnf: Int): String = when (tnf) {
        EMPTY -> "Empty"
        WELL_KNOWN -> "NFC Well Known"
        MIME_MEDIA -> "MIME media"
        ABSOLUTE_URI -> "Absolute URI"
        EXTERNAL -> "NFC External"
        UNKNOWN -> "Unknown"
        UNCHANGED -> "Unchanged"
        else -> "Reserved ($tnf)"
    }
}

class NdefFormatException(message: String) : Exception(message)

class NdefRecord(
    val tnf: Int,
    val type: ByteArray = ByteArray(0),
    val id: ByteArray = ByteArray(0),
    val payload: ByteArray = ByteArray(0),
) {
    init {
        require(tnf in 0..7) { "TNF out of range: $tnf" }
    }

    val typeString: String get() = type.decodeToString()

    override fun equals(other: Any?): Boolean = other is NdefRecord &&
        tnf == other.tnf &&
        type.contentEquals(other.type) &&
        id.contentEquals(other.id) &&
        payload.contentEquals(other.payload)

    override fun hashCode(): Int =
        ((tnf * 31 + type.contentHashCode()) * 31 + id.contentHashCode()) * 31 + payload.contentHashCode()

    override fun toString(): String =
        "NdefRecord(tnf=$tnf, type=${type.toHex()}, id=${id.toHex()}, payload=${payload.toHex()})"

    companion object {
        val EMPTY = NdefRecord(Tnf.EMPTY)

        val RTD_TEXT = byteArrayOf('T'.code.toByte())
        val RTD_URI = byteArrayOf('U'.code.toByte())
        val RTD_SMART_POSTER = "Sp".encodeToByteArray()
        val RTD_ACTION = "act".encodeToByteArray()
        val RTD_SIZE = byteArrayOf('s'.code.toByte())
        val RTD_TYPE = byteArrayOf('t'.code.toByte())
    }
}

class NdefMessage(val records: List<NdefRecord>) {
    constructor(vararg records: NdefRecord) : this(records.toList())

    fun toByteArray(): ByteArray = NdefCodec.encode(this)

    val byteSize: Int get() = toByteArray().size

    /** True when the message carries nothing meaningful (no records, or only empty records). */
    val isEffectivelyEmpty: Boolean get() = records.all { it.tnf == Tnf.EMPTY }

    override fun equals(other: Any?): Boolean = other is NdefMessage && records == other.records
    override fun hashCode(): Int = records.hashCode()
    override fun toString(): String = "NdefMessage($records)"

    companion object {
        /** The canonical "blank" message written when erasing a tag: a single empty record. */
        val EMPTY = NdefMessage(NdefRecord.EMPTY)

        fun parse(bytes: ByteArray): NdefMessage = NdefCodec.decode(bytes)
    }
}

/** Binary NDEF encoder/decoder. Handles short records, ID fields and chunked records. */
object NdefCodec {
    private const val MB = 0x80
    private const val ME = 0x40
    private const val CF = 0x20
    private const val SR = 0x10
    private const val IL = 0x08

    fun encode(message: NdefMessage): ByteArray {
        val records = message.records.ifEmpty { listOf(NdefRecord.EMPTY) }
        val out = ByteWriter()
        records.forEachIndexed { index, r ->
            val short = r.payload.size < 256
            val hasId = r.id.isNotEmpty()
            require(r.type.size < 256) { "Record type too long" }
            require(r.id.size < 256) { "Record id too long" }
            var header = r.tnf
            if (index == 0) header = header or MB
            if (index == records.lastIndex) header = header or ME
            if (short) header = header or SR
            if (hasId) header = header or IL
            out.byte(header)
            out.byte(r.type.size)
            if (short) out.byte(r.payload.size) else out.int(r.payload.size)
            if (hasId) out.byte(r.id.size)
            out.bytes(r.type)
            if (hasId) out.bytes(r.id)
            out.bytes(r.payload)
        }
        return out.toByteArray()
    }

    fun decode(bytes: ByteArray): NdefMessage {
        if (bytes.isEmpty()) return NdefMessage(emptyList())
        val records = mutableListOf<NdefRecord>()
        var pos = 0

        fun need(n: Int) {
            if (pos + n > bytes.size) throw NdefFormatException("Truncated NDEF message at byte $pos")
        }

        fun readByte(): Int { need(1); return bytes[pos++].u() }

        // State for chunked records.
        var chunkTnf = -1
        var chunkType = ByteArray(0)
        var chunkId = ByteArray(0)
        var chunkPayload: ByteWriter? = null
        var first = true

        while (true) {
            val header = readByte()
            val mb = header and MB != 0
            val me = header and ME != 0
            val cf = header and CF != 0
            val sr = header and SR != 0
            val il = header and IL != 0
            val tnf = header and 0x07

            if (first && !mb) throw NdefFormatException("First record is missing the MB flag")
            if (!first && mb) throw NdefFormatException("Unexpected MB flag in record ${records.size + 1}")
            first = false

            val typeLength = readByte()
            val payloadLength = if (sr) readByte() else {
                need(4)
                val v = (bytes[pos].u() shl 24) or (bytes[pos + 1].u() shl 16) or (bytes[pos + 2].u() shl 8) or bytes[pos + 3].u()
                pos += 4
                if (v < 0) throw NdefFormatException("Payload too large")
                v
            }
            val idLength = if (il) readByte() else 0
            need(typeLength); val type = bytes.copyOfRange(pos, pos + typeLength); pos += typeLength
            need(idLength); val id = bytes.copyOfRange(pos, pos + idLength); pos += idLength
            need(payloadLength); val payload = bytes.copyOfRange(pos, pos + payloadLength); pos += payloadLength

            val inChunk = chunkPayload != null
            when {
                !inChunk && cf -> {
                    // First chunk.
                    if (tnf == Tnf.UNCHANGED) throw NdefFormatException("First chunk cannot use TNF Unchanged")
                    chunkTnf = tnf; chunkType = type; chunkId = id
                    chunkPayload = ByteWriter(payloadLength * 2 + 16).bytes(payload)
                }
                inChunk -> {
                    if (tnf != Tnf.UNCHANGED || typeLength != 0) throw NdefFormatException("Middle/terminating chunk must use TNF Unchanged")
                    chunkPayload.bytes(payload)
                    if (!cf) {
                        records += NdefRecord(chunkTnf, chunkType, chunkId, chunkPayload.toByteArray())
                        chunkPayload = null
                    }
                }
                else -> {
                    if (tnf == Tnf.UNCHANGED) throw NdefFormatException("TNF Unchanged outside of a chunked record")
                    if (tnf == Tnf.EMPTY && (typeLength != 0 || payloadLength != 0 || idLength != 0)) {
                        throw NdefFormatException("Empty record with non-zero lengths")
                    }
                    records += NdefRecord(tnf, type, id, payload)
                }
            }

            if (me) {
                if (chunkPayload != null) throw NdefFormatException("Message ended inside a chunked record")
                break
            }
            if (pos >= bytes.size) throw NdefFormatException("Message ended without ME flag")
        }
        return NdefMessage(records)
    }
}
