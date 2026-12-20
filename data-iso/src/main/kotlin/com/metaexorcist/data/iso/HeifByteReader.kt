package com.metaexorcist.data.iso

internal fun heifParseFail(message: String): Nothing = throw IsoBmffParseException(message)

private const val BYTE_MASK = 0xFF
private const val BYTE_MASK_LONG = 0xFFL
private const val BYTE_BITS = 8
private const val FIELD_2 = 2
private const val FIELD_4 = 4
private const val FIELD_8 = 8

/** Bounds-checked big-endian reader over one in-memory HEIF box payload. */
internal class HeifByteReader(
    private val bytes: ByteArray,
    private val box: String,
) {
    var position: Int = 0

    fun remaining(): Int = bytes.size - position

    fun ensure(count: Int) {
        if (count < 0 || count > remaining()) {
            heifParseFail("Box '$box' is truncated: needs $count bytes at offset $position, ${remaining()} available")
        }
    }

    fun skip(count: Int) {
        ensure(count)
        position += count
    }

    fun u8(): Int {
        ensure(1)
        return bytes[position++].toInt() and BYTE_MASK
    }

    fun u16(): Int {
        ensure(FIELD_2)
        val value =
            ((bytes[position].toInt() and BYTE_MASK) shl BYTE_BITS) or
                (bytes[position + 1].toInt() and BYTE_MASK)
        position += FIELD_2
        return value
    }

    fun u32(): Long {
        ensure(FIELD_4)
        var value = 0L
        repeat(FIELD_4) {
            value = (value shl BYTE_BITS) or (bytes[position++].toLong() and BYTE_MASK_LONG)
        }
        return value
    }

    fun u32Count(what: String): Int {
        val value = u32()
        if (value > Int.MAX_VALUE) {
            heifParseFail("Box '$box' declares $value $what, more than a reader can index")
        }
        return value.toInt()
    }

    fun bytes(count: Int): ByteArray {
        ensure(count)
        val result = bytes.copyOfRange(position, position + count)
        position += count
        return result
    }

    fun readSized(
        size: Int,
        label: String,
    ): Long =
        when (size) {
            0 -> 0L
            FIELD_4 -> u32()
            FIELD_8 -> u64()
            else -> heifParseFail("Box '$box' uses unsupported $label size $size")
        }

    fun u64(): Long {
        ensure(FIELD_8)
        var value = 0L
        repeat(FIELD_8) {
            value = (value shl BYTE_BITS) or (bytes[position++].toLong() and BYTE_MASK_LONG)
        }
        if (value < 0) heifParseFail("Box '$box' declares a 64-bit field above 2^63-1")
        return value
    }

    fun string(
        label: String,
        requireTerminator: Boolean = true,
    ): String {
        val start = position
        while (position < bytes.size && bytes[position] != 0.toByte()) position++
        if (position >= bytes.size) {
            if (requireTerminator) heifParseFail("Box '$box' $label is not NUL-terminated")
            return bytes.copyOfRange(start, position).toString(Charsets.ISO_8859_1)
        }
        val end = position
        position++
        return bytes.copyOfRange(start, end).toString(Charsets.ISO_8859_1)
    }
}
