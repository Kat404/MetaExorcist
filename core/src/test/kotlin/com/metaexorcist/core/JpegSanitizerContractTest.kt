package com.metaexorcist.core

import com.metaexorcist.testing.SyntheticFixtures
import okio.Buffer
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The output contract of the JPEG engine: what comes out, byte for byte.
 *
 * A file that comes out decodable is not enough. It has to come out with the same picture, with the
 * orientation it came in with, and with nothing but that orientation where the identity used to be.
 */
class JpegSanitizerContractTest {
    @Test
    fun `the re-injected APP1 is byte-exact`() {
        val clean = sanitized(jpegWithExif(bigEndian = true, orientation = 6))
        val app1 = JpegSegments.walk(clean).first { it.marker == JpegSegments.APP1 }

        assertArrayEquals(
            EXPECTED_ORIENTATION_APP1,
            clean.copyOfRange(app1.offset, app1.payloadEnd),
            "the Exif that comes back is the orientation and nothing else, in one known shape",
        )
    }

    @Test
    fun `a little-endian Exif keeps its orientation`() {
        val clean = sanitized(jpegWithExif(bigEndian = false, orientation = 6))

        assertEquals(6, orientationOf(clean), "the orientation survives whichever byte order it came in")
        assertEquals(listOf(JpegTestData.ORIENTATION_TAG), tagsOf(clean), "and nothing but the orientation comes back")
    }

    @Test
    fun `a SHORT that lives outside the entry reads as its value`() {
        val payload = JpegTestData.exifWords() + OUT_OF_LINE_SHORT_TIFF
        val clean = sanitized(JpegTestData.jpeg(JpegTestData.segment(APP1, payload)))

        assertEquals(6, orientationOf(clean), "a value that does not fit in the entry lives at an offset")
    }

    @Test
    fun `the scan follows the header and the picture is the same bytes`() {
        val app0 = JpegTestData.segment(APP0, "JFIF".toByteArray() + ByteArray(11))
        val jpeg =
            JpegTestData.jpeg(
                app0,
                JpegTestData.segment(
                    APP1,
                    JpegTestData.exifPayload(JpegTestData.tiff(bigEndian = true, orientation = 6)),
                ),
            )

        val clean = sanitized(jpeg)

        assertEquals(
            2 + app0.size + EXPECTED_ORIENTATION_APP1.size,
            scanOffset(clean),
            "the scan follows the header with no orphan byte in between",
        )
        assertArrayEquals(
            jpeg.copyOfRange(scanOffset(jpeg), jpeg.size),
            clean.copyOfRange(scanOffset(clean), clean.size),
            "the entropy-coded picture is not touched",
        )
    }

    @Test
    fun `a JPEG with no Exif comes out byte for byte`() {
        val jpeg = JpegTestData.jpeg(JpegTestData.segment(APP0, "JFIF".toByteArray() + ByteArray(11)))

        assertArrayEquals(jpeg, sanitized(jpeg), "nothing to remove means nothing changes")
    }

    @Test
    fun `an Exif with no orientation leaves no Exif behind`() {
        val clean = sanitized(jpegWithExif(bigEndian = true, orientation = null))

        assertFalse(
            JpegSegments.walk(clean).any { it.marker == APP1 },
            "a block with no orientation leaves nothing behind",
        )
    }

    @Test
    fun `a corrupt Exif is dropped and the picture survives`() {
        val payload = JpegTestData.exifPayload(JpegTestData.tiff(bigEndian = true, orientation = 6)).copyOf()
        // The TIFF magic lives two bytes into the block; zeroing it makes the block unreadable.
        payload[8] = 0
        payload[9] = 0
        val jpeg = JpegTestData.jpeg(JpegTestData.segment(APP1, payload))

        val clean = sanitized(jpeg)

        assertFalse(JpegSegments.walk(clean).any { it.marker == APP1 }, "a block that does not parse goes")
        assertArrayEquals(
            jpeg.copyOfRange(scanOffset(jpeg), jpeg.size),
            clean.copyOfRange(scanOffset(clean), clean.size),
            "and the picture is still there",
        )
    }

    @Test
    fun `COM, APP2 and APP13 go together`() {
        val jpeg =
            JpegTestData.jpeg(
                JpegTestData.segment(COM, "a plain comment".toByteArray()),
                JpegTestData.segment(APP13, "Photoshop 3.0 data".toByteArray()),
                JpegTestData.segment(APP2, "ICC_PROFILE".toByteArray()),
                JpegTestData.segment(
                    APP1,
                    JpegTestData.exifPayload(JpegTestData.tiff(bigEndian = true, orientation = 6)),
                ),
            )

        val clean = sanitized(jpeg)

        assertFalse(clean.containsBytes("a plain comment".toByteArray()), "COM goes")
        assertFalse(clean.containsBytes("Photoshop 3.0 data".toByteArray()), "the Photoshop block goes")
        assertFalse(clean.containsBytes("ICC_PROFILE".toByteArray()), "the ICC profile goes")
        assertFalse(clean.containsBytes("MetaExorcist".toByteArray()), "but the camera's name is")
        assertEquals(6, orientationOf(clean))
    }

    @Test
    fun `the fixture comes out with the GPS gone and the orientation kept`() {
        val clean = sanitized(SyntheticFixtures.bytes("gps-ifd0.jpg"))

        assertEquals(6, orientationOf(clean), "gps-ifd0.jpg is rotated 90 degrees")
        assertEquals(listOf(JpegTestData.ORIENTATION_TAG), tagsOf(clean), "and only the orientation comes back")
        assertFalse(clean.containsBytes("MetaExorcist".toByteArray()), "the camera's name is gone")
        assertFalse(clean.containsBytes("FixtureCam".toByteArray()), "and so is its model")
    }

    @Test
    fun `an APP14 that only looks like Exif is left alone`() {
        // An `APP14` that happens to begin with the Exif words is not an `APP1`; `APP14` is kept.
        val jpeg =
            JpegTestData.jpeg(
                JpegTestData.segment(APP14, JpegTestData.exifWords() + ByteArray(8)),
            )

        val clean = sanitized(jpeg)

        assertTrue(
            clean.containsBytes(JpegTestData.exifWords()),
            "an APP14 is not an Exif block, and it does not go",
        )
    }

    @Test
    fun `fill bytes before a marker do not lose the scan`() {
        // `FF FF E1`: the second `FF` is padding between the SOI and the segment, and the segment
        // starts after it. A reader that counts the padding as part of the segment looks for the
        // next marker in the wrong place, never finds the scan, and refuses a perfectly good photo.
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

        val clean = sanitized(jpeg)

        assertEquals(6, orientationOf(clean), "the orientation survives the padding bytes")
    }

    @Test
    fun `an extended XMP packet goes with the standard one`() {
        // The extended XMP has its own namespace and its own `APP1`, and it carries the same GPS:
        // when the metadata does not fit in the standard packet, the rest goes there.
        val extended =
            "http://ns.adobe.com/xmp/extension/".toByteArray() +
                byteArrayOf(0) +
                "GPGGA,19.07,N".toByteArray()
        val jpeg =
            JpegTestData.jpeg(
                JpegTestData.segment(
                    APP1,
                    JpegTestData.exifPayload(JpegTestData.tiff(bigEndian = true, orientation = 6)),
                ),
                JpegTestData.segment(APP1, extended),
            )

        val clean = sanitized(jpeg)

        assertFalse(clean.containsBytes("xmp/extension".toByteArray()), "the extended XMP must go too")
        assertFalse(clean.containsBytes("GPGGA".toByteArray()), "and so must the GPS inside it")
    }

    @Test
    fun `a corrupt orientation entry leaves the picture clean instead of failing the file`() {
        // The orientation is declared as a SHORT of three, which does not fit in the entry, and its
        // offset points outside the payload. Reading it throws; the file must still be sanitized.
        val tiff = JpegTestData.tiff(bigEndian = true, orientation = 6).copyOf()
        tiff[14] = 0
        tiff[15] = 0
        tiff[16] = 0
        tiff[17] = 3
        tiff[18] = 0x7F.toByte()
        tiff[19] = 0xFF.toByte()
        tiff[20] = 0xFF.toByte()
        tiff[21] = 0xF0.toByte()
        val jpeg =
            JpegTestData.jpeg(
                JpegTestData.segment(APP1, JpegTestData.exifPayload(tiff)),
            )

        val clean = sanitized(jpeg)

        assertFalse(
            JpegSegments.walk(clean).any { it.marker == APP1 },
            "a block whose own offsets point nowhere is a block that goes",
        )
        assertArrayEquals(
            jpeg.copyOfRange(scanOffset(jpeg), jpeg.size),
            clean.copyOfRange(scanOffset(clean), clean.size),
            "and the picture behind the scan is still there, byte for byte",
        )
    }

    private fun jpegWithExif(bigEndian: Boolean, orientation: Int?): ByteArray =
        JpegTestData.jpeg(
            JpegTestData.segment(APP1, JpegTestData.exifPayload(JpegTestData.tiff(bigEndian, orientation))),
        )

    private fun sanitized(jpeg: ByteArray): ByteArray {
        val out = Buffer()
        Sanitizer.sanitize(Buffer().write(jpeg), out)
        return out.readByteArray()
    }

    private fun scanOffset(jpeg: ByteArray): Int =
        JpegSegments.walk(jpeg).first { it.marker == JpegSegments.SOS }.offset

    private fun app1Payload(jpeg: ByteArray): ByteArray {
        val app1 = JpegSegments.walk(jpeg).first { it.marker == APP1 }
        return jpeg.copyOfRange(app1.payloadStart, app1.payloadEnd)
    }

    private fun orientationOf(clean: ByteArray): Int? {
        val exif = ExifTiff.read(app1Payload(clean)) ?: return null
        val entry = exif.ifd0.entries.firstOrNull { it.tag == JpegTestData.ORIENTATION_TAG }
        return entry?.let { exif.valueOf(it) }
    }

    private fun tagsOf(clean: ByteArray): List<Int> {
        val exif = ExifTiff.read(app1Payload(clean)) ?: return emptyList()
        return exif.ifd0.entries.map { it.tag }
    }

    /** Whether [needle] appears anywhere in this byte array. */
    private fun ByteArray.containsBytes(needle: ByteArray): Boolean =
        toString(Charsets.ISO_8859_1).contains(String(needle, Charsets.ISO_8859_1))

    private companion object {
        /** The `APP1` marker, where Exif and XMP live. */
        const val APP1: Int = 0xE1

        /** The `APP0` marker, where JFIF lives. */
        const val APP0: Int = 0xE0

        /** The `APP2` marker, where an ICC profile lives. */
        const val APP2: Int = 0xE2

        /** The `APP13` marker, where the Photoshop block lives. */
        const val APP13: Int = 0xED

        /** The `APP14` marker, Adobe's colour transform, which is kept. */
        const val APP14: Int = 0xEE

        /** The `COM` marker, where a comment lives. */
        const val COM: Int = 0xFE

        /**
         * The exact bytes the engine has to write: `FF E1`, a length of 34, `Exif\0\0`, a
         * big-endian TIFF header, one `SHORT` entry with the orientation and no next directory.
         */
        val EXPECTED_ORIENTATION_APP1 =
            byteArrayOf(
                0xFF.toByte(), 0xE1.toByte(), 0x00, 0x22,
                0x45, 0x78, 0x69, 0x66, 0x00, 0x00,
                0x4D, 0x4D, 0x00, 0x2A, 0x00, 0x00, 0x00, 0x08,
                0x00, 0x01,
                0x01, 0x12, 0x00, 0x03, 0x00, 0x00, 0x00, 0x01, 0x00, 0x06, 0x00, 0x00,
                0x00, 0x00, 0x00, 0x00,
            )

        /**
         * A TIFF whose orientation is a `SHORT` of three, which does not fit in the entry: the
         * value lives at a TIFF offset instead of inside the four-byte field.
         */
        val OUT_OF_LINE_SHORT_TIFF =
            byteArrayOf(
                0x4D, 0x4D, 0x00, 0x2A, 0x00, 0x00, 0x00, 0x08,
                0x00, 0x01,
                0x01, 0x12, 0x00, 0x03, 0x00, 0x00, 0x00, 0x03, 0x00, 0x00, 0x00, 0x1A,
                0x00, 0x00, 0x00, 0x00,
                0x00, 0x06, 0x00, 0x00, 0x00, 0x00,
            )
    }
}
