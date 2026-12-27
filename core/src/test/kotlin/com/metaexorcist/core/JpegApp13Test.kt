package com.metaexorcist.core

import com.metaexorcist.testing.SyntheticFixtures
import okio.Buffer
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test

/** APP13 carries Photoshop IRB / IPTC (byline, city, thumbnail); the whole segment goes. */
class JpegApp13Test {
    private fun sanitized(bytes: ByteArray): ByteArray {
        val out = Buffer()
        Sanitizer.sanitize(Buffer().write(bytes), out)
        return out.readByteArray()
    }

    private fun ByteArray.containsText(text: String): Boolean =
        String(this, Charsets.ISO_8859_1).contains(text)

    @Test
    fun `an APP13 Photoshop block is removed and the scan is untouched`() {
        val app0 = JpegTestData.segment(0xE0, "JFIF".toByteArray() + ByteArray(11))
        val app13 =
            JpegTestData.segment(
                0xED,
                "Photoshop 3.0\u0000".toByteArray() + "8BIM\u0004\u0004MetaExorcist Byline".toByteArray(),
            )
        val jpeg = JpegTestData.jpeg(app0, app13)

        val clean = sanitized(jpeg)

        assertFalse(clean.containsText("Photoshop 3.0"), "the APP13 segment must be gone")
        assertFalse(clean.containsText("MetaExorcist Byline"), "IPTC byline must be gone")
        val originalSos = JpegSegments.walk(jpeg).first { it.marker == JpegSegments.SOS }
        val cleanSos = JpegSegments.walk(clean).first { it.marker == JpegSegments.SOS }
        assertArrayEquals(
            jpeg.copyOfRange(originalSos.offset, jpeg.size),
            clean.copyOfRange(cleanSos.offset, clean.size),
            "the scan is untouched",
        )
    }

    @Test
    fun `the app13-iptc fixture comes out without IPTC or Photoshop data`() {
        val input = SyntheticFixtures.bytes("app13-iptc.jpg")

        val clean = sanitized(input)

        assertFalse(clean.containsText("Photoshop 3.0"), "APP13 gone")
        assertFalse(clean.containsText("MetaExorcist Byline"), "IPTC byline gone")
        assertFalse(clean.containsText("Fixture City"), "IPTC city gone")
    }
}
