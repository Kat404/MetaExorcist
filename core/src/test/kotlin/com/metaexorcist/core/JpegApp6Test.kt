package com.metaexorcist.core

import com.metaexorcist.testing.SyntheticFixtures
import okio.Buffer
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** GoPro GPMF lives in a JPEG APP6 segment whose payload starts with `GoPro\0`. */
class JpegApp6Test {
    private fun sanitized(bytes: ByteArray): ByteArray {
        val out = Buffer()
        Sanitizer.sanitize(Buffer().write(bytes), out)
        return out.readByteArray()
    }

    private fun ByteArray.containsText(text: String): Boolean =
        String(this, Charsets.ISO_8859_1).contains(text)

    @Test
    fun `a GoPro APP6 segment is stripped and another APP6 segment stays`() {
        val app0 = JpegTestData.segment(0xE0, "JFIF".toByteArray() + ByteArray(11))
        val gopro = JpegTestData.segment(0xE6, "GoPro\u0000".toByteArray() + "GOPRO-GPS-SECRET".toByteArray())
        val otherApp6 = JpegTestData.segment(0xE6, "OTHER-APP6".toByteArray())
        val jpeg = JpegTestData.jpeg(app0, gopro, otherApp6)

        val clean = sanitized(jpeg)

        assertFalse(clean.containsText("GoPro"), "the GoPro APP6 segment must be gone")
        assertFalse(clean.containsText("GOPRO-GPS-SECRET"), "and so must its GPS payload")
        assertTrue(clean.containsText("OTHER-APP6"), "an unrelated APP6 segment stays")
        val originalSos = JpegSegments.walk(jpeg).first { it.marker == JpegSegments.SOS }
        val cleanSos = JpegSegments.walk(clean).first { it.marker == JpegSegments.SOS }
        assertArrayEquals(
            jpeg.copyOfRange(originalSos.offset, jpeg.size),
            clean.copyOfRange(cleanSos.offset, clean.size),
            "the scan is untouched",
        )
    }

    @Test
    fun `the gopro-app6 fixture comes out without the GoPro segment`() {
        val input = SyntheticFixtures.bytes("gopro-app6.jpg")

        val clean = sanitized(input)

        assertFalse(clean.containsText("GoPro"), "GoPro header gone")
        assertFalse(clean.containsText("GOPRO-GPS-SECRET"), "GPMF secret gone")
        assertTrue(clean.size < input.size, "the segment was removed")
    }
}
