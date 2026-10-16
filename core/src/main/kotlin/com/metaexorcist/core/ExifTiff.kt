package com.metaexorcist.core

/**
 * One header segment of a JPEG: where it starts, which marker it carries and where its payload ends.
 *
 * A segment is `FF marker`, then two big-endian bytes holding **the length including those two
 * bytes**, then the payload. That off-by-two is the whole reason this object exists.
 */
class JpegSegment(
    val marker: Int,
    val offset: Int,
    val declaredLength: Int,
) {
    /** First payload byte: past the marker and past the length field. */
    val payloadStart: Int = offset + 4

    /** One past the last payload byte, which is where the next marker can begin. */
    val payloadEnd: Int = offset + 2 + declaredLength

    val payloadLength: Int = payloadEnd - payloadStart
}

/**
 * Walks the header segments of a JPEG, stopping at the scan.
 *
 * ## Why it stops
 *
 * Everything after `SOS` is entropy-coded picture data: arbitrary bytes that happen to look like
 * markers. Walking into it is how a parser that means well ends up rewriting the picture. The scan is
 * the boundary, and no header segment is ever found past it.
 */
object JpegSegments {
    private const val MARKER = 0xFF

    const val SOI: Int = 0xD8

    /** `APP1` is where Exif lives, and the only segment this engine rewrites. */
    const val APP1: Int = 0xE1

    /** `SOS` starts the entropy-coded data. */
    const val SOS: Int = 0xDA

    /** `EOI` ends the file. */
    const val EOI: Int = 0xD9

    /** Everything that carries no length field. */
    private val STANDALONE = setOf(SOI, EOI, 0x01) + (0xD0..0xD7)

    /** The two opening bytes when they are a `SOI`, or `null` when this is not a JPEG at all. */
    fun soiOf(bytes: ByteArray): Int? =
        if (bytes.size >= 2 &&
            (bytes[0].toInt() and 0xFF) == MARKER &&
            (bytes[1].toInt() and 0xFF) == SOI
        ) {
            SOI
        } else {
            null
        }

    /** Every header segment in order, ending with the `SOS` that stopped the walk. */
    fun walk(bytes: ByteArray): List<JpegSegment> {
        soiOf(bytes) ?: return emptyList()
        val found = mutableListOf<JpegSegment>()
        var at = 2
        while (at + 4 <= bytes.size) {
            if ((bytes[at].toInt() and 0xFF) != MARKER) break
            var cursor = at + 1
            // Fill bytes: a run of 0xFF may precede the real marker.
            while (cursor < bytes.size && (bytes[cursor].toInt() and 0xFF) == MARKER) cursor++
            if (cursor >= bytes.size) break
            val marker = bytes[cursor].toInt() and 0xFF
            val segment = JpegSegment(marker, at, if (marker in STANDALONE) 2 else readShort(bytes, cursor + 1))
            found.add(segment)
            if (marker == SOS) return found
            val next = segment.payloadEnd
            if (next <= at) break
            at = next
        }
        return found
    }

    private fun readShort(bytes: ByteArray, at: Int): Int {
        if (at + 2 > bytes.size) return 2
        val high = (bytes[at].toInt() and 0xFF).toLong() shl 8
        val low = (bytes[at + 1].toInt() and 0xFF).toLong()
        val declared = (high or low).toInt()
        // A segment shorter than its own two-byte length field is malformed, and clamping here keeps
        // one bad file from sending the walk backwards in a loop.
        return if (declared < 2) 2 else declared
    }
}

/**
 * The TIFF block inside an Exif `APP1` segment, read far enough to say what identity it carries.
 *
 * Exif is a TIFF file glued behind the six bytes `Exif\0\0`, and a TIFF opens with a byte-order mark,
 * the constant 42, and an offset to IFD0. Both byte orders exist in the wild — the fixtures in this
 * repository are big-endian, but Android has shipped both — so the order is read, never assumed.
 */
class ExifTiff private constructor(
    private val bytes: ByteArray,
    /** Offset of the TIFF block within [bytes]. */
    private val base: Int,
    private val bigEndian: Boolean,
) {
    /** IFD0, the one that describes the image itself. */
    val ifd0: Ifd = readIfd(readInt(base + TIFF_IFD0_OFFSET))

    /** Whether IFD0 points at an IFD1, which is a second embedded image. */
    val hasNextIfd: Boolean = ifd0.nextOffset != 0

    /** The IFD1, or `null` when there is none. */
    val ifd1: Ifd? = if (hasNextIfd) readIfd(ifd0.nextOffset) else null

    /** One image file directory: a count, a run of 12-byte entries, and a pointer to the next. */
    inner class Ifd(
        /** Where the directory starts, within the TIFF block. */
        val offset: Int,
        val entries: List<IfdEntry>,
        val nextOffset: Int,
    )

    /** One 12-byte entry: a tag, a type, how many of them, and the value or where the value lives. */
    data class IfdEntry(
        val tag: Int,
        val type: Companion.Type,
        val count: Int,
        /** The value inline when it fits in four bytes, otherwise the offset it lives at. */
        val valueOffset: Int,
    ) {
        /** Whether the value fitted in the entry's own four bytes instead of living elsewhere. */
        val isInline: Boolean get() = type.size * count <= 4
    }

    private fun readIfd(offset: Int): Ifd {
        if (offset <= 0 || offset + 2 > bytes.size - base) return Ifd(offset, emptyList(), 0)
        val count = readShort(base + offset)
        val entries = mutableListOf<IfdEntry>()
        for (index in 0 until count) {
            val at = base + offset + 2 + index * ENTRY_SIZE
            if (at + ENTRY_SIZE > bytes.size) break
            val type = Type.of(readShort(at + 2))
            val length = readInt(at + 4)
            val inline = type.size * length <= 4
            entries.add(
                IfdEntry(
                    tag = readShort(at),
                    type = type,
                    count = length,
                    valueOffset = if (inline) at + 8 else readInt(at + 8),
                ),
            )
        }
        val nextAt = base + offset + 2 + count * ENTRY_SIZE
        val next = if (nextAt + 4 <= bytes.size) readInt(nextAt) else 0
        return Ifd(offset, entries, next)
    }

    /** Where a TIFF-relative offset lands inside the `APP1` payload. */
    fun payloadOffsetOf(tiffOffset: Int): Int = base + tiffOffset

    /** Reads the sub-directory at a TIFF-relative [offset], such as the one GPS points at. */
    fun readIfdAt(offset: Int): Ifd = readIfd(offset)

    /**
     * The 32-bit value of [entry], whatever shape it takes.
     *
     * A directory pointer is a LONG with one value, so it fits in the entry's own four bytes and is
     * therefore **inline**: `valueOffset` says where the number is, not what it is. When the value is
     * too wide to be inline, `valueOffset` is the offset it lives at, and reading there gives the same
     * answer. One read covers both, and confusing the two once zeroed the wrong region of the file.
     */
    fun valueOf(entry: IfdEntry): Int = readInt(entry.valueOffset)

    private fun at(offset: Int) = base + offset

    private fun readShort(offset: Int): Int {
        val first = (bytes[offset].toInt() and 0xFF).toLong()
        val second = (bytes[offset + 1].toInt() and 0xFF).toLong()
        return ((if (bigEndian) first shl 8 else second shl 8) or (if (bigEndian) second else first)).toInt()
    }

    private fun readInt(offset: Int): Int {
        var value = 0L
        for (step in 0 until 4) {
            val byte = (bytes[offset + step].toInt() and 0xFF).toLong()
            value = if (bigEndian) (value shl 8) or byte else (value or (byte shl (8 * step)))
        }
        return value.toInt()
    }

    /** Writes a 32-bit field back in this block's byte order. */
    fun writeInt(
        offset: Int,
        value: Int,
    ) {
        for (step in 0 until 4) {
            val shift = if (bigEndian) 8 * (3 - step) else 8 * step
            bytes[offset + step] = ((value.toLong() ushr shift) and 0xFF).toByte()
        }
    }

    /** Writes an IFD's entry count and its "next directory" pointer. */
    fun writeDirectoryHeader(
        directory: Ifd,
        count: Int,
        next: Int,
    ) {
        val at = at(directory.offset)
        if (bigEndian) {
            bytes[at] = (count ushr 8).toByte()
            bytes[at + 1] = count.toByte()
        } else {
            bytes[at] = count.toByte()
            bytes[at + 1] = (count ushr 8).toByte()
        }
        writeInt(at + 2 + count * ENTRY_SIZE, next)
    }

    companion object {
        /** An IFD entry is twelve bytes whatever the value inside it is. */
        const val ENTRY_SIZE: Int = 12

        /** The tag whose value is a pointer to the GPS image file directory. */
        const val GPS_IFD_TAG: Int = 0x8825

        /** The tag whose value is a pointer to the Exif sub-directory. */
        const val EXIF_IFD_TAG: Int = 0x8769

        private const val EXIF_HEADER = "Exif"

        private const val TIFF_MAGIC = 42

        /** The TIFF field types whose byte width matters when deciding whether a value is inline. */
        enum class Type(
            val size: Int,
        ) {
            ASCII(1),
            BYTE(1),
            SHORT(2),
            LONG(4),
            RATIONAL(8),
            UNDEFINED(1),
            SBYTE(1),
            UNKNOWN(0),
            ;

            /** The number a file stores, which is the enum's ordinal and not its byte width. */
            val id: Int get() = ordinal

            companion object {
                fun of(id: Int): Type = entries.firstOrNull { it.ordinal == id } ?: UNKNOWN
            }
        }

        /**
         * Reads the TIFF block out of an Exif `APP1` payload, or `null` when there is none to read.
         *
         * @throws IllegalArgumentException if the payload claims to be Exif and then is not.
         */
        fun read(payload: ByteArray): ExifTiff? {
            if (payload.size < EXIF_HEADER.length + 2 + TIFF_HEADER) return null
            val header = payload.copyOfRange(0, EXIF_HEADER.length).toString(Charsets.ISO_8859_1)
            if (header != EXIF_HEADER) return null
            val base = EXIF_HEADER.length + 2
            val order = payload.copyOfRange(base, base + 2).toString(Charsets.ISO_8859_1)
            val bigEndian =
                when (order) {
                    "MM" -> true
                    "II" -> false
                    else -> throw IllegalArgumentException("Exif TIFF byte order is '$order', not MM or II")
                }
            val magic = if (bigEndian) readBeShort(payload, base + 2) else readLeShort(payload, base + 2)
            if (magic != TIFF_MAGIC) {
                throw IllegalArgumentException("Exif TIFF magic is $magic, not $TIFF_MAGIC")
            }
            return ExifTiff(payload, base, bigEndian)
        }

        private const val TIFF_HEADER = 8

        /** The TIFF field holding the offset of IFD0, counting from the start of the TIFF block. */
        private const val TIFF_IFD0_OFFSET = 4

        /** Where the byte-order mark sits inside an `APP1` payload, past `Exif` and two zero bytes. */
        const val TIFF_BYTE_ORDER_OFFSET: Int = EXIF_HEADER.length + 2

        private fun readBeShort(bytes: ByteArray, at: Int): Int =
            ((bytes[at].toInt() and 0xFF) shl 8) or (bytes[at + 1].toInt() and 0xFF)

        private fun readLeShort(bytes: ByteArray, at: Int): Int =
            (bytes[at + 1].toInt() and 0xFF) shl 8 or (bytes[at].toInt() and 0xFF)
    }
}
