package com.metaexorcist.data.iso

/** RBSP bytes and the original EBSP offset of each one, for same-length zeroing. */
internal data class UnescapedSei(
    val bytes: ByteArray,
    val positions: IntArray,
)

/** GPS-side helpers for [IsoBmffSeiSanitizer]: NMEA matching and EBSP-to-RBSP with offsets. */
internal object IsoBmffSeiGps {
    private const val EMULATION_PREVENTION: Byte = 0x03
    private const val NMEA_LENGTH = 6
    private const val NMEA_FIRST_LETTER = 0
    private const val NMEA_SECOND_LETTER = 1
    private const val NMEA_THIRD_LETTER = 2
    private const val NMEA_FOURTH_LETTER = 3
    private const val NMEA_FIFTH_LETTER = 4
    private const val NMEA_COMMA_INDEX = 5
    private const val LETTER_A = 0x41
    private const val LETTER_G = 0x47
    private const val LETTER_N = 0x4E
    private const val LETTER_P = 0x50
    private const val LETTER_Z = 0x5A
    private const val COMMA = 0x2C

    fun unescapeWithPositions(
        source: ByteArray,
        from: Int,
        to: Int,
    ): UnescapedSei {
        val out = ByteArray(to - from)
        val positions = IntArray(to - from)
        var written = 0
        var zeros = 0
        for (at in from until to) {
            val byte = source[at]
            if (zeros == 2 && byte == EMULATION_PREVENTION) {
                zeros = 0
                continue
            }
            if (byte.toInt() == 0) zeros++ else zeros = 0
            out[written] = byte
            positions[written] = at
            written++
        }
        return UnescapedSei(
            if (written == out.size) out else out.copyOfRange(0, written),
            if (written == positions.size) positions else positions.copyOfRange(0, written),
        )
    }

    /** Whether [data][from until to] carries an NMEA sentence: `G[PN][A-Z]{3},`. */
    fun containsNmea(
        data: ByteArray,
        from: Int,
        to: Int,
    ): Boolean = hasNmeaIn(nmeaPositions(data), from, to)

    /** Every starting offset of an NMEA sentence in [data], sorted ascending; one scan per RBSP. */
    fun nmeaPositions(data: ByteArray): IntArray {
        val positions = ArrayList<Int>()
        var at = 0
        while (at <= data.size - NMEA_LENGTH) {
            if (isNmeaAt(data, at)) positions.add(at)
            at++
        }
        return positions.toIntArray()
    }

    /** Whether any position in sorted [positions] fits completely inside `[from, to)`. */
    fun hasNmeaIn(
        positions: IntArray,
        from: Int,
        to: Int,
    ): Boolean {
        var low = 0
        var high = positions.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (positions[mid] < from) low = mid + 1 else high = mid
        }
        return low < positions.size && positions[low] + NMEA_LENGTH <= to
    }

    private fun isNmeaAt(
        data: ByteArray,
        at: Int,
    ): Boolean {
        val first = data[at + NMEA_FIRST_LETTER].toInt() and 0xFF
        val second = data[at + NMEA_SECOND_LETTER].toInt() and 0xFF
        val uppercase =
            isUpper(data[at + NMEA_THIRD_LETTER]) &&
                isUpper(data[at + NMEA_FOURTH_LETTER]) &&
                isUpper(data[at + NMEA_FIFTH_LETTER])
        val comma = (data[at + NMEA_COMMA_INDEX].toInt() and 0xFF) == COMMA
        return first == LETTER_G && (second == LETTER_P || second == LETTER_N) && uppercase && comma
    }

    private fun isUpper(byte: Byte): Boolean = (byte.toInt() and 0xFF) in LETTER_A..LETTER_Z
}
