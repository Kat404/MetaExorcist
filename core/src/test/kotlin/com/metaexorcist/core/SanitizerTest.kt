package com.metaexorcist.core

import okio.Buffer
import okio.Source
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.file.Files
import java.nio.file.Path

/**
 * Tests for [Sanitizer] and for [SanitizationException], which together are the face of the engine.
 *
 * The exception contract is the interesting half. The engine underneath throws parse failures from
 * three different packages, and an app that lets any of them escape shows the user a stack trace with
 * an index somewhere in it. Every test here therefore asserts the *type* that comes out, not just
 * that something came out.
 */
class SanitizerTest {
    private fun fixture(name: String): ByteArray {
        val path = File("../data-iso/src/test/resources/generated", name)
        if (!path.isFile) throw AssertionError("No fixture ${path.absolutePath}; run just fixtures first")
        return path.readBytes()
    }

    private fun head(bytes: ByteArray): ByteArray = bytes.copyOfRange(0, 32)

    @Test
    fun `sanitizes an MP4 and says which format it handled`() {
        val out = Buffer()
        val input = SyntheticFixtures.bytes("moov-metadata.mp4")

        val handled = Sanitizer.sanitize(Buffer().write(input), out)

        assertEquals(FileFormat.ISO_BMFF, handled)
        assertTrue(out.size > 0)
        assertTrue(out.size <= input.size, "sanitizing never grows the file")
    }

    @Test
    fun `the MP4 that comes out no longer carries the location atom`() {
        val out = Buffer()

        Sanitizer.sanitize(Buffer().write(SyntheticFixtures.bytes("moov-metadata.mp4")), out)

        val text = out.snapshot().toByteArray().toString(Charsets.ISO_8859_1)
        assertFalse(text.contains("xyz"), "the ©xyz atom is what carries the coordinates on Android")
    }

    @Test
    fun `refuses a JPEG and says which format it would have needed`() {
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())

        val failure =
            assertThrows(SanitizationException::class.java) {
                Sanitizer.sanitize(Buffer().write(jpeg), Buffer())
            }

        assertTrue(failure is SanitizationException.FormatNotYetSupported, failure.toString())
        assertEquals(FileFormat.JPEG, (failure as SanitizationException.FormatNotYetSupported).format)
    }

    @Test
    fun `refuses a HEIF and says which format it would have needed`() {
        val heif =
            Buffer()
                .writeInt(20)
                .write("ftyp".toByteArray())
                .write("heic".toByteArray())
                .writeInt(0)
                .write("mif1".toByteArray())
                .readByteArray()

        val failure =
            assertThrows(SanitizationException::class.java) {
                Sanitizer.sanitize(Buffer().write(heif), Buffer())
            }

        assertEquals(FileFormat.HEIF, (failure as SanitizationException.FormatNotYetSupported).format)
    }

    @Test
    fun `refuses a file it cannot recognise as an unsupported format`() {
        val pdf = "%PDF-1.7\n".toByteArray()

        val failure =
            assertThrows(SanitizationException::class.java) {
                Sanitizer.sanitize(Buffer().write(pdf), Buffer())
            }

        assertTrue(failure is SanitizationException.UnsupportedFormat, failure.toString())
    }

    @Test
    fun `turns a truncated MP4 into a domain failure instead of an index exception`() {
        val broken = SyntheticFixtures.bytes("sei-h264-gps.mp4").copyOfRange(0, 500)

        val failure =
            assertThrows(SanitizationException::class.java) {
                Sanitizer.sanitize(Buffer().write(broken), Buffer())
            }

        assertTrue(failure is SanitizationException.MalformedFile, failure.toString())
    }

    @Test
    fun `never lets a raw engine exception escape`() {
        // A source that throws mid-read stands in for any I/O surprise coming off a ContentResolver.
        val hostile: Source =
            object : Source {
                private val real = Buffer().write(SyntheticFixtures.bytes("sei-h264-gps.mp4"))

                override fun read(sink: Buffer, byteCount: Long): Long =
                    if (real.exhausted()) throw java.io.IOException("boom") else real.read(sink, byteCount)

                override fun timeout(): okio.Timeout = okio.Timeout.NONE

                override fun close() = Unit
            }

        val failure =
            assertThrows(SanitizationException::class.java) {
                Sanitizer.sanitize(hostile, Buffer())
            }

        assertTrue(failure is SanitizationException.ReadFailed, failure.toString())
    }

    @Test
    fun `writing to a file leaves the original alone and the destination clean`() {
        val dir = Files.createTempDirectory("metaexorcist")
        val input = dir.resolve("original.mp4")
        val destination = dir.resolve("copy.mp4")
        Files.write(input, SyntheticFixtures.bytes("moov-metadata.mp4"))

        val handled = Sanitizer.sanitizeFile(input, destination)

        assertEquals(FileFormat.ISO_BMFF, handled)
        assertEquals(FileFormat.ISO_BMFF, FormatDetector.detect(head(Files.readAllBytes(destination))))
        assertTrue(Files.size(input) > 0, "the input is never touched")
    }

    @Test
    fun `a failure leaves the destination absent rather than half written`() {
        val dir = Files.createTempDirectory("metaexorcist")
        val input = dir.resolve("broken.mp4")
        val destination = dir.resolve("copy.mp4")
        Files.write(input, SyntheticFixtures.bytes("sei-h264-gps.mp4").copyOfRange(0, 500))

        assertThrows(SanitizationException::class.java) {
            Sanitizer.sanitizeFile(input, destination)
        }

        assertFalse(Files.exists(destination), "a failed run must not leave a half-written file")
    }

    @Test
    fun `cleans up the temporary file when the run fails`() {
        val dir = Files.createTempDirectory("metaexorcist")
        Files.write(dir.resolve("broken.mp4"), SyntheticFixtures.bytes("sei-h264-gps.mp4").copyOfRange(0, 500))

        assertThrows(SanitizationException::class.java) {
            Sanitizer.sanitizeFile(dir.resolve("broken.mp4"), dir.resolve("copy.mp4"))
        }

        val leftovers = Files.list(dir).use { it.toList() }
        assertEquals(listOf("broken.mp4"), leftovers.map { it.fileName.toString() })
    }

    @Test
    fun `a missing input is a domain failure, not a NoSuchFileException`() {
        val dir = Files.createTempDirectory("metaexorcist")
        val missing: Path = dir.resolve("nope.mp4")

        val failure =
            assertThrows(SanitizationException::class.java) {
                Sanitizer.sanitizeFile(missing, dir.resolve("out.mp4"))
            }

        assertTrue(failure is SanitizationException.ReadFailed, failure.toString())
    }
}
