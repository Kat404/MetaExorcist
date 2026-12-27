package com.metaexorcist.core

/** Bits in a byte. Every shift in this file moves whole bytes. */
private const val BYTE_BITS = 8

/**
 * One header segment of a JPEG: where it starts, which marker it carries and where its payload ends.
 *
 * A segment is `FF marker`, then two big-endian bytes holding **the length including those two
 * bytes**, then the payload. That off-by-two is the whole reason this object exists.
 *
 * Two shapes need saying out loud. A marker may be preceded by a run of `0xFF` fill bytes, which
 * belong to nobody but sit between the segments; and some markers — `SOI`, `EOI`, `TEM` — carry no
 * length field and no payload at all.
 */
internal class JpegSegment(
    val marker: Int,
    val offset: Int,
    val declaredLength: Int,
    /** How many `0xFF` fill bytes sit between the first one and the marker. */
    val fillBytes: Int = 0,
    /** True for the markers that carry neither a length field nor a payload. */
    val standalone: Boolean = false,
) {
    /** First payload byte: past the marker and past the length field. */
    val payloadStart: Int =
        if (standalone) offset + MARKER_SIZE + fillBytes else offset + HEADER_SIZE + fillBytes

    /** One past the last payload byte, which is where the next marker can begin. */
    val payloadEnd: Int = offset + MARKER_SIZE + declaredLength + fillBytes

    val payloadLength: Int = payloadEnd - payloadStart

    companion object {
        /** The `0xFF` prefix and the marker byte: the two bytes before the length field. */
        const val MARKER_SIZE: Int = 2

        /** Marker byte and the two-byte length field: where the payload starts. */
        const val HEADER_SIZE: Int = MARKER_SIZE + 2
    }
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
internal object JpegSegments {
    private const val MARKER = 0xFF

    const val SOI: Int = 0xD8

    /** `APP1` is where Exif lives; the sanitizer rewrites its Exif/XMP blocks and drops `APP13`. */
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
        while (at + JpegSegment.HEADER_SIZE <= bytes.size) {
            if ((bytes[at].toInt() and 0xFF) != MARKER) break
            var cursor = at + 1
            // Fill bytes: a run of 0xFF may precede the real marker.
            while (cursor < bytes.size && (bytes[cursor].toInt() and 0xFF) == MARKER) cursor++
            if (cursor >= bytes.size) break
            val marker = bytes[cursor].toInt() and 0xFF
            // The fill bytes between the first `0xFF` and the marker belong to the segment's
            // geometry: without them the payload would start two bytes early and the next marker
            // would be looked for in the wrong place.
            val fill = cursor - at - 1
            val standalone = marker in STANDALONE
            val segment =
                JpegSegment(
                    marker = marker,
                    offset = at,
                    declaredLength = if (standalone) 0 else readShort(bytes, cursor + 1),
                    fillBytes = fill,
                    standalone = standalone,
                )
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
        val high = (bytes[at].toInt() and 0xFF).toLong() shl BYTE_BITS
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
internal class ExifTiff private constructor(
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
        val isInline: Boolean get() = type.size * count <= LONG_SIZE
    }

    private fun readIfd(offset: Int): Ifd {
        // The bound is written the other way round on purpose: `offset + 2` overflows for an offset
        // near `Int.MAX_VALUE`, and an overflowed sum passes a `>` check it should fail.
        if (offset <= 0 || offset > bytes.size - base - 2) return Ifd(offset, emptyList(), 0)
        val count = readShort(base + offset)
        val entries = mutableListOf<IfdEntry>()
        for (index in 0 until count) {
            val at = base + offset + 2 + index * ENTRY_SIZE
            if (at + ENTRY_SIZE > bytes.size) break
            val type = Type.of(readShort(at + 2))
            val length = readInt(at + COUNT_FIELD_OFFSET)
            val inline = type.size * length <= LONG_SIZE
            entries.add(
                IfdEntry(
                    tag = readShort(at),
                    type = type,
                    count = length,
                    valueOffset = if (inline) at + VALUE_FIELD_OFFSET else readInt(at + VALUE_FIELD_OFFSET),
                ),
            )
        }
        val nextAt = base + offset + 2 + count * ENTRY_SIZE
        val next = if (nextAt + LONG_SIZE <= bytes.size) readInt(nextAt) else 0
        return Ifd(offset, entries, next)
    }

    /** Where a TIFF-relative offset lands inside the `APP1` payload. */
    fun payloadOffsetOf(tiffOffset: Int): Int = base + tiffOffset

    /** Reads the sub-directory at a TIFF-relative [offset], such as the one GPS points at. */
    fun readIfdAt(offset: Int): Ifd = readIfd(offset)

    /**
     * The value of [entry], whatever shape it takes.
     *
     * A directory pointer is a LONG with one value, so it fits in the entry's own four bytes and is
     * therefore **inline**: `valueOffset` says where the number is, not what it is. When the value is
     * too wide to be inline, `valueOffset` is the offset it lives at, and reading there gives the same
     * answer. One read covers both, and confusing the two once zeroed the wrong region of the file.
     *
     * A SHORT is the third shape, and the one that bites: it lives in the **first two bytes** of the
     * four-byte field, so reading four bytes hands back the value shifted sixteen bits to the left in
     * a big-endian block — a number that looks plausible and is not.
     */
    fun valueOf(entry: IfdEntry): Int {
        val at = if (entry.isInline) entry.valueOffset else base + entry.valueOffset
        return if (entry.type == Type.SHORT) readShort(at) else readInt(at)
    }

    /**
     * The payload byte range [entry]'s value occupies, or `null` when it lies outside the payload.
     *
     * This is the one place that knows the asymmetry between the two shapes, and it exists because
     * getting it wrong is silent. An entry whose value fits in four bytes stores the value **inside**
     * the entry, so [IfdEntry.valueOffset] says where the bytes are. An entry whose value does not fit
     * stores an offset there, so the same field says where the bytes are. Reading it is identical;
     * interpreting it is not, and confusing the two once wrote zeroes across a whole Exif header.
     *
     * @return the range inside the payload, or `null` when the value lies outside it.
     */
    fun footprint(entry: IfdEntry): IntRange? {
        val from = if (entry.isInline) entry.valueOffset else base + entry.valueOffset
        val length = entry.count * entry.type.size
        if (length <= 0 || from < 0 || from + length > bytes.size) return null
        return from until (from + length)
    }

    /** The payload byte range the directory at [offset] occupies, entries and next pointer included. */
    fun directoryFootprint(offset: Int): IntRange? {
        val from = base + offset
        if (from < 0 || from + 2 > bytes.size) return null
        val size = 2 + readShort(from) * ENTRY_SIZE + LONG_SIZE
        if (from + size > bytes.size) return null
        return from until (from + size)
    }

    private fun readShort(offset: Int): Int {
        val first = (bytes[offset].toInt() and 0xFF).toLong()
        val second = (bytes[offset + 1].toInt() and 0xFF).toLong()
        val high = if (bigEndian) first shl BYTE_BITS else second shl BYTE_BITS
        val low = if (bigEndian) second else first
        return (high or low).toInt()
    }

    private fun readInt(offset: Int): Int {
        var value = 0L
        for (step in 0 until LONG_SIZE) {
            val byte = (bytes[offset + step].toInt() and 0xFF).toLong()
            value = if (bigEndian) (value shl BYTE_BITS) or byte else (value or (byte shl (BYTE_BITS * step)))
        }
        return value.toInt()
    }

    /** Writes a 32-bit field back in this block's byte order. */
    fun writeInt(
        offset: Int,
        value: Int,
    ) {
        for (step in 0 until LONG_SIZE) {
            val shift = if (bigEndian) BYTE_BITS * (LONG_SIZE - 1 - step) else BYTE_BITS * step
            bytes[offset + step] = ((value.toLong() ushr shift) and 0xFF).toByte()
        }
    }

    /** Writes an IFD's entry count and its "next directory" pointer. */
    fun writeDirectoryHeader(
        directory: Ifd,
        count: Int,
        next: Int,
    ) {
        val at = base + directory.offset
        if (bigEndian) {
            bytes[at] = (count ushr BYTE_BITS).toByte()
            bytes[at + 1] = count.toByte()
        } else {
            bytes[at] = count.toByte()
            bytes[at + 1] = (count ushr BYTE_BITS).toByte()
        }
        writeInt(at + 2 + count * ENTRY_SIZE, next)
    }

    companion object {
        /** An IFD entry is twelve bytes whatever the value inside it is. */
        const val ENTRY_SIZE: Int = 12

        /**
         * A TIFF LONG is four bytes wide.
         *
         * Three different things in this format are four bytes: the value field of an entry, the
         * "next directory" pointer, and the width of a 32-bit integer. They are the same width by
         * coincidence of the format, not by design of this code, so they share one constant and not
         * three.
         */
        const val LONG_SIZE: Int = 4

        /** Inside an entry: the tag field (2 bytes) and the type field (2), so the count starts here. */
        private const val COUNT_FIELD_OFFSET: Int = 4

        /** Inside an entry: tag (2) + type (2) + count (4), so the value field starts here. */
        private const val VALUE_FIELD_OFFSET: Int = 8

        /** The tag whose value is a pointer to the GPS image file directory. */
        const val GPS_IFD_TAG: Int = 0x8825

        /** The tag whose value is a pointer to the Exif sub-directory. */
        const val EXIF_IFD_TAG: Int = 0x8769

        private const val EXIF_HEADER = "Exif"

        private const val TIFF_MAGIC = 42

        /**
         * A TIFF field type. The number a file stores and the number of bytes each value takes are
         * **different facts**, and conflating them is not a detail: `type × count` decides how many
         * bytes a value occupies, so reading ASCII (`2`, one byte) as SHORT (`3`, two bytes) doubles
         * every string and every footprint computed from it walks off into the next field.
         */
        enum class Type(
            val id: Int,
            val size: Int,
        ) {
            BYTE(1, 1),
            ASCII(2, 1),
            SHORT(3, 2),
            LONG(4, 4),
            RATIONAL(5, 8),
            SBYTE(6, 1),
            UNDEFINED(7, 1),
            SSHORT(8, 2),
            SLONG(9, 4),
            SRATIONAL(10, 8),
            FLOAT(11, 4),
            DOUBLE(12, 8),
            UNKNOWN(0, 1),
            ;

            companion object {
                fun of(id: Int): Type = entries.firstOrNull { it.id == id } ?: UNKNOWN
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
            require(magic == TIFF_MAGIC) { "Exif TIFF magic is $magic, not $TIFF_MAGIC" }
            return ExifTiff(payload, base, bigEndian)
        }

        private const val TIFF_HEADER = 8

        /** The TIFF field holding the offset of IFD0, counting from the start of the TIFF block. */
        private const val TIFF_IFD0_OFFSET = 4

        /** Where the byte-order mark sits inside an `APP1` payload, past `Exif` and two zero bytes. */
        const val TIFF_BYTE_ORDER_OFFSET: Int = EXIF_HEADER.length + 2

        private fun readBeShort(bytes: ByteArray, at: Int): Int =
            ((bytes[at].toInt() and 0xFF) shl BYTE_BITS) or (bytes[at + 1].toInt() and 0xFF)

        private fun readLeShort(bytes: ByteArray, at: Int): Int =
            (bytes[at + 1].toInt() and 0xFF) shl BYTE_BITS or (bytes[at].toInt() and 0xFF)
    }
}
