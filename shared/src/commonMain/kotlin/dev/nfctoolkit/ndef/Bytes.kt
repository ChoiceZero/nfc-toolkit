package dev.nfctoolkit.ndef

private const val HEX = "0123456789ABCDEF"

/** Upper-case hex, optionally separated (e.g. `04:A2:3B`). */
fun ByteArray.toHex(separator: String = ""): String = buildString(size * (2 + separator.length)) {
    this@toHex.forEachIndexed { i, b ->
        if (i > 0) append(separator)
        val v = b.toInt() and 0xFF
        append(HEX[v ushr 4])
        append(HEX[v and 0x0F])
    }
}

/** Parses hex, ignoring whitespace, `:` and `-` separators. Returns null when the input is not valid hex. */
fun String.hexToBytesOrNull(): ByteArray? {
    val clean = filterNot { it.isWhitespace() || it == ':' || it == '-' }
    if (clean.length % 2 != 0) return null
    val out = ByteArray(clean.length / 2)
    for (i in out.indices) {
        val hi = clean[i * 2].digitToIntOrNull(16) ?: return null
        val lo = clean[i * 2 + 1].digitToIntOrNull(16) ?: return null
        out[i] = ((hi shl 4) or lo).toByte()
    }
    return out
}

fun String.hexToBytes(): ByteArray = requireNotNull(hexToBytesOrNull()) { "Invalid hex: $this" }

internal fun Byte.u(): Int = toInt() and 0xFF

/** Minimal growable byte buffer usable from common code. */
internal class ByteWriter(initialCapacity: Int = 64) {
    private var buf = ByteArray(initialCapacity)
    var size = 0
        private set

    private fun ensure(extra: Int) {
        if (size + extra <= buf.size) return
        var n = buf.size * 2
        while (n < size + extra) n *= 2
        buf = buf.copyOf(n)
    }

    fun byte(v: Int) = apply { ensure(1); buf[size++] = v.toByte() }

    fun short(v: Int) = apply { byte(v ushr 8); byte(v) }

    fun int(v: Int) = apply { byte(v ushr 24); byte(v ushr 16); byte(v ushr 8); byte(v) }

    fun bytes(b: ByteArray) = apply {
        ensure(b.size)
        b.copyInto(buf, size)
        size += b.size
    }

    fun toByteArray(): ByteArray = buf.copyOf(size)
}

/** Percent-encodes a URI component (RFC 3986 unreserved characters are kept). */
fun percentEncode(value: String): String = buildString {
    for (b in value.encodeToByteArray()) {
        val c = b.u()
        val ch = c.toChar()
        if (ch.isLetterOrDigit() && c < 0x80 || ch in "-._~") append(ch)
        else {
            append('%')
            append(HEX[c ushr 4])
            append(HEX[c and 0x0F])
        }
    }
}

fun percentDecode(value: String): String {
    val out = ByteWriter(value.length)
    var i = 0
    while (i < value.length) {
        val ch = value[i]
        if (ch == '%' && i + 2 < value.length) {
            val hi = value[i + 1].digitToIntOrNull(16)
            val lo = value[i + 2].digitToIntOrNull(16)
            if (hi != null && lo != null) {
                out.byte((hi shl 4) or lo)
                i += 3
                continue
            }
        }
        if (ch == '+') out.byte(' '.code) else out.bytes(ch.toString().encodeToByteArray())
        i++
    }
    return out.toByteArray().decodeToString()
}

/** Decodes UTF-16 (big-endian unless a little-endian BOM is present). */
internal fun decodeUtf16(bytes: ByteArray): String {
    var bigEndian = true
    var start = 0
    if (bytes.size >= 2) {
        val b0 = bytes[0].u()
        val b1 = bytes[1].u()
        if (b0 == 0xFE && b1 == 0xFF) start = 2
        else if (b0 == 0xFF && b1 == 0xFE) { bigEndian = false; start = 2 }
    }
    val chars = CharArray((bytes.size - start) / 2)
    for (i in chars.indices) {
        val a = bytes[start + i * 2].u()
        val b = bytes[start + i * 2 + 1].u()
        chars[i] = (if (bigEndian) (a shl 8) or b else (b shl 8) or a).toChar()
    }
    return chars.concatToString()
}
