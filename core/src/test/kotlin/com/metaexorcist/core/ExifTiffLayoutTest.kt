package com.metaexorcist.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The TIFF layout, pinned by a file this test builds itself.
 *
 * The reader was refactored once already —the constants came out of it— and a refactor of a byte
 * layout is exactly the kind of change that passes a suite which reads the layout with the same
 * parser that produces it. So the file here is written by hand, with the offsets counted out, and
 * the expectations are written next to it: an ASCII value of exactly four bytes is inline, five is
 * not; a SHORT of exactly two fits, three does not.
 *
 * The offsets, counted from the start of the TIFF block:
 *
 * ```
 *  0  byte order (MM or II)      8  IFD0: count = 4
 *  2  magic 42                   10  entry 1  ASCII  count 4   value inline
 *  4  offset of IFD0 = 8         22  entry 2  ASCII  count 5   value at 62
 *  8  IFD0                       34  entry 3  SHORT  count 2   value inline
 *                                 46  entry 4  SHORT  count 3   value at 68
 *  58  next directory = 0        62  "ABCDE\0"                68  three SHORTs
 * ```
 */
class ExifTiffLayoutTest {
    private fun u16(
        value: Int,
        bigEndian: Boolean,
    ): ByteArray =
        if (bigEndian) {
            byteArrayOf((value ushr 8).toByte(), value.toByte())
        } else {
            byteArrayOf(value.toByte(), (value ushr 8).toByte())
        }

    private fun u32(
        value: Int,
        bigEndian: Boolean,
    ): ByteArray =
        ByteArray(4).also { bytes ->
            for (index in 0 until 4) {
                val shift = 8 * if (bigEndian) 3 - index else index
                bytes[index] = (value ushr shift).toByte()
            }
        }

    /** A TIFF with IFD0 only, four entries, and the two byte orders. */
    private fun tiff(bigEndian: Boolean): ByteArray {
        val bytes = ArrayList<Byte>()

        fun raw(chunk: ByteArray) = chunk.forEach { bytes.add(it) }

        raw(if (bigEndian) "MM".toByteArray() else "II".toByteArray())
        raw(u16(42, bigEndian))
        raw(u32(8, bigEndian))
        raw(u16(4, bigEndian))

        raw(u16(0x0100, bigEndian))
        raw(u16(2, bigEndian))
        raw(u32(4, bigEndian))
        raw(u16(0x4142, bigEndian))
        raw(u16(0x4344, bigEndian))

        raw(u16(0x0101, bigEndian))
        raw(u16(2, bigEndian))
        raw(u32(5, bigEndian))
        raw(u32(62, bigEndian))

        raw(u16(0x0102, bigEndian))
        raw(u16(3, bigEndian))
        raw(u32(2, bigEndian))
        raw(u16(7, bigEndian))
        raw(u16(8, bigEndian))

        raw(u16(0x0103, bigEndian))
        raw(u16(3, bigEndian))
        raw(u32(3, bigEndian))
        raw(u32(68, bigEndian))

        raw(u32(0, bigEndian))
        raw("ABCDE".toByteArray())
        bytes.add(0)
        raw(u16(1, bigEndian))
        raw(u16(2, bigEndian))
        raw(u16(3, bigEndian))
        return bytes.toByteArray()
    }

    private fun payload(block: ByteArray): ByteArray = "Exif".toByteArray() + byteArrayOf(0, 0) + block

    @Test
    fun `the four-byte boundary decides inline from outside, in both byte orders`() {
        for (bigEndian in listOf(true, false)) {
            val entries = ExifTiff.read(payload(tiff(bigEndian)))!!.ifd0.entries
            assertEquals(4, entries.size)
            assertTrue(entries[0].isInline, "four ASCII bytes fit exactly in the entry")
            assertFalse(entries[1].isInline, "five ASCII bytes do not")
            assertTrue(entries[2].isInline, "two SHORTs are exactly four bytes")
            assertFalse(entries[3].isInline, "three SHORTs are six bytes")
        }
    }

    @Test
    fun `both byte orders read the same tags, counts, types and shapes`() {
        val big = ExifTiff.read(payload(tiff(true)))!!
        val little = ExifTiff.read(payload(tiff(false)))!!
        assertEquals(big.ifd0.entries.map { it.tag }, little.ifd0.entries.map { it.tag })
        assertEquals(big.ifd0.entries.map { it.count }, little.ifd0.entries.map { it.count })
        assertEquals(big.ifd0.entries.map { it.type }, little.ifd0.entries.map { it.type })
        assertEquals(big.ifd0.entries.map { it.isInline }, little.ifd0.entries.map { it.isInline })
    }

    @Test
    fun `a value that lives outside the entry points at the offset, not at the value`() {
        val tiff = ExifTiff.read(payload(tiff(true)))!!
        val entries = tiff.ifd0.entries
        assertEquals(62, entries[1].valueOffset, "an ASCII of five bytes lives at 62, relative to the TIFF")
        assertEquals(68, entries[3].valueOffset, "three SHORTs live at 68, relative to the TIFF")
        assertEquals(68, tiff.payloadOffsetOf(entries[1].valueOffset), "and six bytes further, past the Exif header")
    }

    @Test
    fun `a wrong magic and a wrong byte order say exactly what is wrong`() {
        val badMagic = "Exif".toByteArray() + byteArrayOf(0, 0) + "MM".toByteArray() + u16(0x1234, true) + u32(8, true)
        val magicFailure = assertThrows(IllegalArgumentException::class.java) { ExifTiff.read(badMagic) }
        assertEquals("Exif TIFF magic is 4660, not 42", magicFailure.message)

        val badOrder = "Exif".toByteArray() + byteArrayOf(0, 0) + "XY".toByteArray() + u16(42, true) + u32(8, true)
        val orderFailure = assertThrows(IllegalArgumentException::class.java) { ExifTiff.read(badOrder) }
        assertEquals("Exif TIFF byte order is 'XY', not MM or II", orderFailure.message)
    }

    @Test
    fun `a payload that is not Exif is null, not an exception`() {
        assertNull(ExifTiff.read("Nope".toByteArray() + ByteArray(64)))
        assertNull(ExifTiff.read("Exif".toByteArray()))
        assertNull(ExifTiff.read(ByteArray(0)))
    }

    @Test
    fun `a JPEG segment knows where its payload starts and ends`() {
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0x00, 0x10) + ByteArray(14)
        val segment = JpegSegments.walk(jpeg).single()
        assertEquals(0xE0, segment.marker)
        assertEquals(6, segment.payloadStart)
        assertEquals(20, segment.payloadEnd)
        assertEquals(14, segment.payloadLength)
    }
}
