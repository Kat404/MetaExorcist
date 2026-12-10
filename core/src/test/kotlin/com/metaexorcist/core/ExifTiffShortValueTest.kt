package com.metaexorcist.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * The value of an entry, whatever shape it takes.
 *
 * A `SHORT` lives in the **first two bytes** of the four-byte field, so reading four bytes hands
 * back the number shifted sixteen bits to the left — a number that looks plausible and is not.
 */
class ExifTiffShortValueTest {
    @Test
    fun `a SHORT reads as its value in a big-endian block`() {
        val tiff = JpegTestData.tiff(bigEndian = true, orientation = 6)

        assertEquals(6, orientationOf(tiff), "the value is the number, not the number shifted left")
    }

    @Test
    fun `a SHORT reads as its value in a little-endian block`() {
        val tiff = JpegTestData.tiff(bigEndian = false, orientation = 6)

        assertEquals(6, orientationOf(tiff), "the same number, whichever byte order it came in")
    }

    @Test
    fun `a SHORT that lives outside the entry reads as its value`() {
        val tiff = JpegTestData.tiff(bigEndian = true, orientation = 6, orientationCount = 3)

        assertEquals(6, orientationOf(tiff), "a value that does not fit in the entry lives at an offset")
    }

    @Test
    fun `a LONG still reads as its value`() {
        val payload = JpegTestData.exifPayload(JpegTestData.tiff(bigEndian = true, gps = true))
        val exif = ExifTiff.read(payload)!!
        val pointer = exif.ifd0.entries.first { it.tag == JpegTestData.GPS_TAG }

        assertEquals(
            intAt(payload, pointer.valueOffset),
            exif.valueOf(pointer),
            "a LONG is four bytes wide and its reading did not change",
        )
    }

    /** The four bytes at [offset], big-endian. */
    private fun intAt(bytes: ByteArray, offset: Int): Int {
        var value = 0
        for (step in 0 until 4) {
            value = (value shl 8) or (bytes[offset + step].toInt() and 0xFF)
        }
        return value
    }

    private fun orientationOf(tiff: ByteArray): Int? {
        val exif = ExifTiff.read(JpegTestData.exifPayload(tiff))
        val entry = exif?.ifd0?.entries?.firstOrNull { it.tag == JpegTestData.ORIENTATION_TAG }
        return entry?.let { exif.valueOf(it) }
    }
}
