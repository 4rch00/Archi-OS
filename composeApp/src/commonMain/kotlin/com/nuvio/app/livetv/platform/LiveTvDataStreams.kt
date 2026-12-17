package com.nuvio.app.livetv.platform

/**
 * Big-endian binary writer matching `java.io.DataOutputStream` (including the modified UTF-8
 * `writeUTF` format), so caches written by Android builds stay readable.
 */
internal class LiveTvDataWriter(initialCapacity: Int = 4096) {
    private var buffer = ByteArray(initialCapacity.coerceAtLeast(16))
    private var size = 0

    private fun ensure(extra: Int) {
        val need = size + extra
        if (need <= buffer.size) return
        var capacity = buffer.size
        while (capacity < need) capacity = capacity shl 1
        buffer = buffer.copyOf(capacity)
    }

    fun writeBoolean(value: Boolean) {
        ensure(1)
        buffer[size++] = if (value) 1 else 0
    }

    fun writeInt(value: Int) {
        ensure(4)
        buffer[size++] = (value ushr 24).toByte()
        buffer[size++] = (value ushr 16).toByte()
        buffer[size++] = (value ushr 8).toByte()
        buffer[size++] = value.toByte()
    }

    fun writeLong(value: Long) {
        ensure(8)
        for (shift in 56 downTo 0 step 8) buffer[size++] = (value ushr shift).toByte()
    }

    fun writeDouble(value: Double) = writeLong(value.toRawBits())

    fun write(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size - offset) {
        if (length <= 0) return
        ensure(length)
        bytes.copyInto(buffer, size, offset, offset + length)
        size += length
    }

    fun writeUTF(value: String) {
        val bytes = encodeModifiedUtf8(value)
        if (bytes.size > 65535) throw IllegalArgumentException("encoded string too long: ${bytes.size} bytes")
        ensure(2 + bytes.size)
        buffer[size++] = (bytes.size ushr 8).toByte()
        buffer[size++] = bytes.size.toByte()
        bytes.copyInto(buffer, size)
        size += bytes.size
    }

    fun toByteArray(): ByteArray = buffer.copyOf(size)
}

/** Big-endian binary reader matching `java.io.DataInputStream`. */
internal class LiveTvDataReader(private val bytes: ByteArray, private var pos: Int = 0) {
    private fun need(count: Int) {
        if (count < 0 || pos + count > bytes.size) throw IllegalArgumentException("Unexpected end of data")
    }

    fun readBoolean(): Boolean {
        need(1)
        return bytes[pos++].toInt() != 0
    }

    fun readInt(): Int {
        need(4)
        return ((bytes[pos++].toInt() and 0xFF) shl 24) or
            ((bytes[pos++].toInt() and 0xFF) shl 16) or
            ((bytes[pos++].toInt() and 0xFF) shl 8) or
            (bytes[pos++].toInt() and 0xFF)
    }

    fun readLong(): Long {
        need(8)
        var value = 0L
        repeat(8) { value = (value shl 8) or (bytes[pos++].toLong() and 0xFF) }
        return value
    }

    fun readDouble(): Double = Double.fromBits(readLong())

    fun readUTF(): String {
        need(2)
        val length = ((bytes[pos++].toInt() and 0xFF) shl 8) or (bytes[pos++].toInt() and 0xFF)
        need(length)
        val result = decodeModifiedUtf8(bytes, pos, length)
        pos += length
        return result
    }
}

private fun encodeModifiedUtf8(value: String): ByteArray {
    var length = 0
    for (c in value) {
        val v = c.code
        length += when {
            v in 0x0001..0x007F -> 1
            v <= 0x07FF -> 2
            else -> 3
        }
    }
    val out = ByteArray(length)
    var i = 0
    for (c in value) {
        val v = c.code
        when {
            v in 0x0001..0x007F -> out[i++] = v.toByte()
            v <= 0x07FF -> {
                out[i++] = (0xC0 or (v shr 6)).toByte()
                out[i++] = (0x80 or (v and 0x3F)).toByte()
            }
            else -> {
                out[i++] = (0xE0 or (v shr 12)).toByte()
                out[i++] = (0x80 or ((v shr 6) and 0x3F)).toByte()
                out[i++] = (0x80 or (v and 0x3F)).toByte()
            }
        }
    }
    return out
}

private fun decodeModifiedUtf8(bytes: ByteArray, start: Int, length: Int): String {
    val sb = StringBuilder(length)
    var i = start
    val end = start + length
    while (i < end) {
        val a = bytes[i++].toInt() and 0xFF
        when {
            a < 0x80 -> sb.append(a.toChar())
            (a and 0xE0) == 0xC0 -> {
                if (i >= end) throw IllegalArgumentException("Malformed input")
                val b = bytes[i++].toInt() and 0xFF
                sb.append((((a and 0x1F) shl 6) or (b and 0x3F)).toChar())
            }
            (a and 0xF0) == 0xE0 -> {
                if (i + 1 >= end) throw IllegalArgumentException("Malformed input")
                val b = bytes[i++].toInt() and 0xFF
                val c = bytes[i++].toInt() and 0xFF
                sb.append((((a and 0x0F) shl 12) or ((b and 0x3F) shl 6) or (c and 0x3F)).toChar())
            }
            else -> throw IllegalArgumentException("Malformed input")
        }
    }
    return sb.toString()
}
