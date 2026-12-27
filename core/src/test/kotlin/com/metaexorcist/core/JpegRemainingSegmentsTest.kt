package com.metaexorcist.core

import com.metaexorcist.testing.SyntheticFixtures
import okio.Buffer
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** APP5 Samsung, APP2 ICC, APP12 Ducky, APP0 JFXX and COM are removed; APP14 and JFIF APP0 stay. */
class JpegRemainingSegmentsTest {
    private fun sanitized(bytes: ByteArray): ByteArray {
        val out = Buffer()
        Sanitizer.sanitize(Buffer().write(bytes), out)
        return out.readByteArray()
    }

    private fun ByteArray.containsText(text: String): Boolean =
        String(this, Charsets.ISO_8859_1).contains(text)

    @Test
    fun `APP5 APP2 APP12 JFXX COM and APP13 go while APP14 and JFIF APP0 stay`() {
        val jfif = JpegTestData.segment(0xE0, "JFIF\u0000".toByteArray() + ByteArray(11))
        val jfxx = JpegTestData.segment(0xE0, "JFXX\u0000".toByteArray() + "JFXX-THUMB-SECRET".toByteArray())
        val app5 = JpegTestData.segment(0xE5, "ssuniqueid\u0000SAMSUNG-UID-SECRET".toByteArray())
        val app2 = JpegTestData.segment(0xE2, "ICC_PROFILE\u0000ICC-DESC-SECRET".toByteArray())
        val app12 = JpegTestData.segment(0xEC, "Ducky\u0000SN=DUCKY-SERIAL".toByteArray())
        val app13 = JpegTestData.segment(0xED, "Photoshop 3.0\u0000IPTC".toByteArray())
        val com = JpegTestData.segment(0xFE, "fixture comment".toByteArray())
        val app14 = JpegTestData.segment(0xEE, "Adobe\u0000d\u0000\u0000\u0000\u0000\u0001".toByteArray())
        val jpeg = JpegTestData.jpeg(jfif, jfxx, app5, app2, app12, app13, com, app14)

        val clean = sanitized(jpeg)

        listOf(
            "JFXX",
            "JFXX-THUMB-SECRET",
            "ssuniqueid",
            "SAMSUNG-UID-SECRET",
            "ICC_PROFILE",
            "ICC-DESC-SECRET",
            "Ducky",
            "DUCKY-SERIAL",
            "Photoshop 3.0",
            "fixture comment",
        ).forEach { removed ->
            assertFalse(clean.containsText(removed), "$removed must be gone")
        }
        assertTrue(clean.containsText("JFIF"), "JFIF APP0 stays")
        assertTrue(clean.containsText("Adobe"), "APP14 Adobe colour transform stays")
        val originalSos = JpegSegments.walk(jpeg).first { it.marker == JpegSegments.SOS }
        val cleanSos = JpegSegments.walk(clean).first { it.marker == JpegSegments.SOS }
        assertArrayEquals(
            jpeg.copyOfRange(originalSos.offset, jpeg.size),
            clean.copyOfRange(cleanSos.offset, clean.size),
            "the scan is untouched",
        )
    }

    @Test
    fun `the jpeg-segments fixture comes out without those segments but with APP14`() {
        val input = SyntheticFixtures.bytes("jpeg-segments.jpg")

        val clean = sanitized(input)

        listOf("ssuniqueid", "ICC_PROFILE", "Ducky", "JFXX", "fixture comment").forEach {
            assertFalse(clean.containsText(it), "$it must be gone")
        }
        assertTrue(clean.containsText("Adobe"), "APP14 stays")
    }
}
