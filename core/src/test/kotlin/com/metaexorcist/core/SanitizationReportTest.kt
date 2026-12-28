package com.metaexorcist.core

import com.metaexorcist.testing.SyntheticFixtures
import okio.Buffer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path

/**
 * #116: the report comes from what the engine actually removed in this run, per format, and names
 * what it did not examine so a clean file never looks completely cleansed.
 */
class SanitizationReportTest {
    private fun stream(bytes: ByteArray): SanitizationReport =
        Sanitizer.sanitizeWithReport(Buffer().write(bytes), Buffer())

    private fun fileReport(
        name: String,
        bytes: ByteArray,
    ): SanitizationReport {
        val dir = Files.createTempDirectory("metaexorcist-report-")
        val input = dir.resolve(name)
        val output = dir.resolve("clean-$name")
        return try {
            Files.write(input, bytes)
            Sanitizer.sanitizeFileWithReport(input, output)
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun `a JPEG reports the Exif it removed and names the scan it did not examine`() {
        val bytes = SyntheticFixtures.bytes("gps-ifd0.jpg")

        val report = stream(bytes)

        assertEquals(FileFormat.JPEG, report.format)
        assertTrue(report.removed.contains("jpeg.exif"), "the fixture carries Exif: ${report.removed}")
        assertFalse(report.removed.contains("jpeg.xmp"), "the fixture has no XMP: ${report.removed}")
        assertTrue(report.surviving.contains("jpeg.scan_payload"))
        assertTrue(report.surviving.contains("jpeg.other_segments"))
    }

    @Test
    fun `a second JPEG pass reports only the orientation Exif block it rewrote`() {
        val bytes = SyntheticFixtures.bytes("gps-ifd0.jpg")
        val clean =
            Buffer()
                .apply { Sanitizer.sanitize(Buffer().write(bytes), this) }
                .readByteArray()

        val report = stream(clean)

        assertEquals(listOf("jpeg.exif"), report.removed)
        assertFalse(report.removed.contains("jpeg.xmp"))
        assertTrue(report.surviving.contains("jpeg.scan_payload"))
    }

    @Test
    fun `an MP4 report matches both routes and only names structures that were present`() {
        val bytes = SyntheticFixtures.bytes("moov-metadata.mp4")

        val reported = stream(bytes)
        val fromFile = fileReport("moov-metadata.mp4", bytes)

        assertEquals(FileFormat.ISO_BMFF, reported.format)
        assertEquals(reported.removed, fromFile.removed, "streaming and seekable routes must agree")
        assertTrue(reported.removed.contains("mp4.meta"), reported.removed.toString())
        assertTrue(reported.removed.contains("mp4.udta"), reported.removed.toString())
        assertTrue(reported.removed.contains("mp4.encoder_name"), reported.removed.toString())
        assertFalse(reported.removed.contains("mp4.top_level_metadata"), reported.removed.toString())
        assertTrue(reported.surviving.contains("mp4.media_payload"))
        assertTrue(reported.surviving.contains("mp4.sei_gps"))
    }

    @Test
    fun `a top-level metadata MP4 reports that code from both routes`() {
        val bytes = SyntheticFixtures.bytes("top-level-metadata.mp4")

        val reported = stream(bytes)
        val fromFile = fileReport("top-level-metadata.mp4", bytes)

        assertTrue(reported.removed.contains("mp4.top_level_metadata"), reported.removed.toString())
        assertEquals(reported.removed, fromFile.removed)
    }

    @Test
    fun `a telemetry MP4 reports the excised telemetry track from both routes`() {
        val bytes = SyntheticFixtures.bytes("telemetry-gpmd.mp4")

        val reported = stream(bytes)
        val fromFile = fileReport("telemetry-gpmd.mp4", bytes)

        assertTrue(reported.removed.contains("mp4.telemetry_track"), reported.removed.toString())
        assertEquals(reported.removed, fromFile.removed)
    }

    @Test
    fun `a non-zero timestamp MP4 reports mp4 timestamps and a second pass is empty`() {
        val bytes = SyntheticFixtures.bytes("moov-after-mdat.mp4")
        val at = String(bytes, Charsets.ISO_8859_1).indexOf("mvhd")
        assertTrue(at >= 0)
        bytes[at + 8] = 1

        val reported = stream(bytes)
        val fromFile = fileReport("mvhd-nonzero.mp4", bytes)

        assertTrue(reported.removed.contains("mp4.timestamps"), reported.removed.toString())
        assertEquals(reported.removed, fromFile.removed)
        val clean = Buffer().apply { Sanitizer.sanitize(Buffer().write(bytes), this) }.readByteArray()
        assertEquals(emptyList<String>(), stream(clean).removed)
    }

    @Test
    fun `a HEIC reports Exif and XMP and states the image items were not examined`() {
        val bytes = SyntheticFixtures.bytes("heic-metadata.heic")

        val reported = stream(bytes)
        val fromFile = fileReport("heic-metadata.heic", bytes)

        assertEquals(FileFormat.HEIF, reported.format)
        assertTrue(reported.removed.contains("heic.exif"), reported.removed.toString())
        assertTrue(reported.removed.contains("heic.xmp"), reported.removed.toString())
        assertEquals(reported.removed, fromFile.removed)
        assertTrue(reported.surviving.contains("heic.image_items"))
    }

    @Test
    fun `the file route refuses a malformed file without leaving a destination`() {
        val dir = Files.createTempDirectory("metaexorcist-report-bad-")
        val input: Path = dir.resolve("broken.jpg")
        val output = dir.resolve("out.jpg")
        try {
            Files.write(input, byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()))
            val failure =
                org.junit.jupiter.api.assertThrows<SanitizationException> {
                    Sanitizer.sanitizeFileWithReport(input, output)
                }
            assertTrue(failure is SanitizationException.MalformedFile, failure.toString())
            assertFalse(Files.exists(output))
        } finally {
            dir.toFile().deleteRecursively()
        }
    }
}
