package com.metaexorcist.core

import okio.Buffer
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The geometry of the JPEG header: the padding, the markers that carry nothing, and the offsets a
 * corrupt Exif block may claim.
 *
 * These are the shapes a reader that only knows about the textbook JPEG gets wrong: a run of `0xFF`
 * between two markers, a marker with no length field, and a block whose own offsets point nowhere.
 * Each of them used to make the engine refuse a perfectly good photograph.
 */
class JpegSanitizerGeometryTest {
    @Test
    fun `an APP14 that only looks like Exif is left alone`() {
        val payload = JpegTestData.exifWords() + "app14".toByteArray()
        val jpeg = JpegTestData.jpeg(JpegTestData.segment(APP14, payload))

        val clean = sanitized(jpeg)

        assertTrue(
            clean.containsBytes(payload),
            "an APP14 is not an Exif block, and it does not go",
        )
    }

    @Test
    fun `a Photoshop block goes even when it looks like Exif`() {
        val photoshop = JpegTestData.exifWords() + "photoshop".toByteArray()
        val jpeg = JpegTestData.jpeg(JpegTestData.segment(APP13, photoshop))

        val clean = sanitized(jpeg)

        assertFalse(
            clean.containsBytes(photoshop),
            "the whole APP13 Photoshop block goes, whatever its payload looks like",
        )
    }

    @Test
    fun `an Exif whose IFD0 offset overflows is dropped and the picture survives`() {
        val payload = JpegTestData.exifPayload(JpegTestData.tiff(bigEndian = true, orientation = 6)).copyOf()
        // The IFD0 offset sits four bytes into the TIFF block, which is ten bytes into the payload.
        // `0x7FFFFFFF` is the one value that overflows `offset + 2` and slips through a range check.
        payload[10] = 0x7F
        payload[11] = 0xFF.toByte()
        payload[12] = 0xFF.toByte()
        payload[13] = 0xFF.toByte()
        val jpeg = JpegTestData.jpeg(JpegTestData.segment(APP1, payload))

        val clean = sanitized(jpeg)

        assertFalse(
            JpegSegments.walk(clean).any { it.marker == APP1 },
            "a block whose own offsets point nowhere is a block that goes",
        )
        assertArrayEquals(
            jpeg.copyOfRange(scanOffset(jpeg), jpeg.size),
            clean.copyOfRange(scanOffset(clean), clean.size),
            "and the picture is still there",
        )
    }

    @Test
    fun `a standalone marker in the header does not lose the scan`() {
        val jpeg = jpegWithStandaloneMarker()

        val clean = sanitized(jpeg)

        assertEquals(
            6,
            orientationOf(clean),
            "the marker that carries no length field does not hide the scan",
        )
        assertArrayEquals(
            jpeg.copyOfRange(scanOffset(jpeg), jpeg.size),
            clean.copyOfRange(scanOffset(clean), clean.size),
            "and the picture is still there",
        )
    }

    @Test
    fun `the segment geometry counts the padding bytes`() {
        val exif = JpegTestData.exifPayload(JpegTestData.tiff(bigEndian = true, orientation = 6))
        val jpeg =
            Buffer()
                .write(byteArrayOf(0xFF.toByte(), 0xD8.toByte()))
                .write(byteArrayOf(0xFF.toByte(), 0xFF.toByte(), 0xE1.toByte()))
                .write(byteArrayOf(((exif.size + 2) ushr 8).toByte(), ((exif.size + 2) and 0xFF).toByte()))
                .write(exif)
                .write(byteArrayOf(0xFF.toByte(), 0xDA.toByte(), 0x00, 0x02))
                .write(ByteArray(20))
                .readByteArray()

        val app1 = JpegSegments.walk(jpeg).first { it.marker == APP1 }

        assertEquals(7, app1.payloadStart, "the payload starts after the padding and the marker")
        assertEquals(
            exif.size,
            app1.payloadEnd - app1.payloadStart,
            "and it is as long as the Exif block, padding included in neither side",
        )
    }

    private fun jpegWithStandaloneMarker(): ByteArray {
        val exif = JpegTestData.exifPayload(JpegTestData.tiff(bigEndian = true, orientation = 6))
        return Buffer()
            .write(byteArrayOf(0xFF.toByte(), 0xD8.toByte()))
            .write(byteArrayOf(0xFF.toByte(), 0x01.toByte()))
            .write(byteArrayOf(0xFF.toByte(), 0xE1.toByte()))
            .write(byteArrayOf(((exif.size + 2) ushr 8).toByte(), ((exif.size + 2) and 0xFF).toByte()))
            .write(exif)
            .write(byteArrayOf(0xFF.toByte(), 0xDA.toByte(), 0x00, 0x02))
            .write(ByteArray(20))
            .readByteArray()
    }

    private fun sanitized(jpeg: ByteArray): ByteArray {
        val out = Buffer()
        Sanitizer.sanitize(Buffer().write(jpeg), out)
        return out.readByteArray()
    }

    private fun scanOffset(jpeg: ByteArray): Int =
        JpegSegments.walk(jpeg).first { it.marker == JpegSegments.SOS }.offset

    private fun orientationOf(clean: ByteArray): Int? {
        val app1 = JpegSegments.walk(clean).firstOrNull { it.marker == APP1 }
        val exif = app1?.let { ExifTiff.read(clean.copyOfRange(it.payloadStart, it.payloadEnd)) }
        val entry = exif?.ifd0?.entries?.firstOrNull { it.tag == JpegTestData.ORIENTATION_TAG }
        return entry?.let { exif.valueOf(it) }
    }

    /** Whether [needle] appears anywhere in this byte array. */
    private fun ByteArray.containsBytes(needle: ByteArray): Boolean =
        toString(Charsets.ISO_8859_1).contains(String(needle, Charsets.ISO_8859_1))

    private companion object {
        /** The `APP1` marker, where Exif and XMP live. */
        const val APP1: Int = 0xE1

        /** The `APP13` marker, where the Photoshop block lives. */
        const val APP13: Int = 0xED

        /** The `APP14` marker, Adobe's colour transform, which is kept. */
        const val APP14: Int = 0xEE
    }
}
