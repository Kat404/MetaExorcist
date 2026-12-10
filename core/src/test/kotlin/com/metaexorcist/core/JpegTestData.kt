package com.metaexorcist.core

import okio.Buffer

/**
 * The bytes the JPEG probes are built from: hand-made JPEGs and hand-made Exif blocks.
 *
 * They are built by hand on purpose. A probe that builds its input with the same code it is
 * testing proves nothing, and the whole point of these files is to say what the output has to look
 * like, byte for byte.
 */
internal object JpegTestData {
    /** The tag that says which way up the picture is. */
    const val ORIENTATION_TAG = 0x0112

    /** The tag that points at the GPS directory. */
    const val GPS_TAG = 0x8825

    /** The tag that carries the camera's name. */
    const val MAKE_TAG = 0x010F

    /** Where IFD0 sits in a TIFF block. */
    private const val IFD0_AT = 8

    /** The TIFF field type of a SHORT. */
    private const val TYPE_SHORT = 3

    /** The TIFF field type of an ASCII string. */
    private const val TYPE_ASCII = 2

    /** The TIFF field type of a LONG. */
    private const val TYPE_LONG = 4

    /** The TIFF field type of a RATIONAL. */
    private const val TYPE_RATIONAL = 5

    /** One IFD entry is twelve bytes whatever the value inside it is. */
    private const val ENTRY_SIZE = 12

    /** The camera's name, and the byte that ends it. */
    private const val MAKE = "MetaExorcist"

    /** A JPEG made of the given header segments and a scan. */
    fun jpeg(vararg segments: ByteArray): ByteArray {
        val out = Buffer()
        out.write(byteArrayOf(0xFF.toByte(), 0xD8.toByte()))
        segments.forEach { out.write(it) }
        out.write(segment(0xDA, ByteArray(10)))
        return out.readByteArray()
    }

    /** One header segment: the marker, its length and its payload. */
    fun segment(marker: Int, payload: ByteArray): ByteArray {
        val out = Buffer()
        out.write(byteArrayOf(0xFF.toByte(), marker.toByte()))
        out.write(byteArrayOf(((payload.size + 2) ushr 8).toByte(), ((payload.size + 2) and 0xFF).toByte()))
        out.write(payload)
        return out.readByteArray()
    }

    /** The six bytes an Exif `APP1` payload opens with. */
    fun exifWords(): ByteArray = byteArrayOf(0x45, 0x78, 0x69, 0x66, 0x00, 0x00)

    /** An Exif `APP1` payload: the six bytes and a TIFF block. */
    fun exifPayload(tiff: ByteArray): ByteArray {
        val out = Buffer()
        out.write(exifWords())
        out.write(tiff)
        return out.readByteArray()
    }

    /**
     * A TIFF block with an orientation, a camera's name and, on request, a GPS directory.
     *
     * [orientationCount] above one puts the orientation **outside** the entry, which is the third
     * shape a value can take and the one that has to be read through its offset.
     */
    fun tiff(
        bigEndian: Boolean,
        orientation: Int? = null,
        orientationCount: Int = 1,
        gps: Boolean = false,
    ): ByteArray {
        val entryCount = (if (orientation != null) 1 else 0) + 1 + (if (gps) 1 else 0)
        var valuesAt = IFD0_AT + 2 + entryCount * ENTRY_SIZE + 4

        val out = Bytes(bigEndian)
        if (bigEndian) out.ascii("MM") else out.ascii("II")
        out.u16(42)
        out.u32(IFD0_AT)
        out.u16(entryCount)

        if (orientation != null) {
            out.u16(ORIENTATION_TAG)
            out.u16(TYPE_SHORT)
            out.u32(orientationCount)
            if (orientationCount == 1) {
                out.u16(orientation)
                out.u16(0)
            } else {
                out.u32(valuesAt)
                valuesAt += 2 * orientationCount
            }
        }

        out.u16(MAKE_TAG)
        out.u16(TYPE_ASCII)
        out.u32(MAKE.length + 1)
        out.u32(valuesAt)
        valuesAt += MAKE.length + 1

        if (gps) {
            out.u16(GPS_TAG)
            out.u16(TYPE_LONG)
            out.u32(1)
            out.u32(valuesAt)
            valuesAt += 16
        }
        out.u32(0)

        if (orientation != null && orientationCount > 1) {
            repeat(orientationCount) { out.u16(orientation) }
        }
        out.ascii(MAKE)
        out.u8(0)
        if (gps) {
            // A GPS directory with one rational in it, and the rational's bytes.
            out.u16(1)
            out.u16(1)
            out.u16(TYPE_RATIONAL)
            out.u32(1)
            out.u32(valuesAt + 16)
            out.u32(0)
            out.u32(0)
            out.u32(0)
        }
        return out.toByteArray()
    }

    /** Bytes written in one byte order or the other. */
    class Bytes(
        private val bigEndian: Boolean,
    ) {
        private val written = mutableListOf<Int>()

        /** One byte. */
        fun u8(value: Int) {
            written.add(value and 0xFF)
        }

        /** Two bytes. */
        fun u16(value: Int) {
            if (bigEndian) {
                u8(value ushr 8)
                u8(value)
            } else {
                u8(value)
                u8(value ushr 8)
            }
        }

        /** Four bytes. */
        fun u32(value: Int) {
            if (bigEndian) {
                u8(value ushr 24)
                u8(value ushr 16)
                u8(value ushr 8)
                u8(value)
            } else {
                u8(value)
                u8(value ushr 8)
                u8(value ushr 16)
                u8(value ushr 24)
            }
        }

        /** The characters of a string, one byte each. */
        fun ascii(text: String) {
            text.forEach { u8(it.code) }
        }

        /** The bytes written so far. */
        fun toByteArray(): ByteArray = ByteArray(written.size) { written[it].toByte() }
    }
}
