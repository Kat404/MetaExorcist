package com.metaexorcist.core

import com.metaexorcist.testing.SyntheticFixtures
import okio.Buffer
import okio.Source
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.IOException
import java.nio.file.AccessDeniedException
import java.nio.file.Files
import java.nio.file.Path
import java.util.Comparator

// Bytes of an ISO base media box header: four of size and four of type.
//
// A local constant, because `IsoBmffBox` is `internal` to `:data-iso` and this test lives in
// `:core`. Reaching into the engine's internals from outside is exactly what that visibility exists
// to prevent.
private const val HEADER_SIZE = 8

/**
 * Tests for [Sanitizer] and for [SanitizationException], which together are the face of the engine.
 *
 * The exception contract is the interesting half. The engine underneath throws parse failures from
 * three different packages, and an app that lets any of them escape shows the user a stack trace with
 * an index somewhere in it. Every test here therefore asserts the *type* that comes out, not just
 * that something came out.
 */

class SanitizerTest {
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
    fun `refuses a JPEG it cannot read instead of passing it through`() {
        // Four bytes: the start of an image and the beginning of a marker, with nothing behind them.
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())

        val failure =
            assertThrows(SanitizationException::class.java) {
                Sanitizer.sanitize(Buffer().write(jpeg), Buffer())
            }

        assertTrue(failure is SanitizationException.MalformedFile, failure.toString())
    }

    @Test
    fun `sanitizes a real HEIC and says which format it handled`() {
        val input = SyntheticFixtures.bytes("heic-metadata.heic")
        val out = Buffer()

        val handled = Sanitizer.sanitize(Buffer().write(input), out)

        assertEquals(FileFormat.HEIF, handled)
        assertEquals(input.size.toLong(), out.size, "the HEIC file size must not change")
        val text = out.readByteArray().toString(Charsets.ISO_8859_1)
        assertFalse(text.contains("MetaExorcist"), "the camera identity must be gone")
        assertFalse(text.contains("Fixture XMP description"), "the XMP description must be gone")
    }

    @Test
    fun `writing a HEIC to a file returns HEIF and matches the stream route`() {
        val dir = Files.createTempDirectory("metaexorcist-heic")
        val input = dir.resolve("original.heic")
        val destination = dir.resolve("copy.heic")
        val bytes = SyntheticFixtures.bytes("heic-metadata.heic")
        Files.write(input, bytes)

        try {
            val handled = Sanitizer.sanitizeFile(input, destination)
            val streamed = Buffer().apply { Sanitizer.sanitize(Buffer().write(bytes), this) }.readByteArray()

            assertEquals(FileFormat.HEIF, handled)
            assertEquals(FileFormat.HEIF, FormatDetector.detect(head(Files.readAllBytes(destination))))
            assertTrue(
                streamed.contentEquals(Files.readAllBytes(destination)),
                "both doors must produce the same HEIC bytes",
            )
            assertTrue(bytes.contentEquals(Files.readAllBytes(input)), "the input is never touched")
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun `a HEIF without its meta box is a malformed file on both doors`() {
        val heif =
            Buffer()
                .writeInt(20)
                .write("ftyp".toByteArray())
                .write("heic".toByteArray())
                .writeInt(0)
                .write("mif1".toByteArray())
                .readByteArray()

        val streamFailure =
            assertThrows(SanitizationException::class.java) {
                Sanitizer.sanitize(Buffer().write(heif), Buffer())
            }
        assertTrue(streamFailure is SanitizationException.MalformedFile, streamFailure.toString())

        val dir = Files.createTempDirectory("metaexorcist-broken-heic")
        val input = dir.resolve("broken.heic")
        val destination = dir.resolve("copy.heic")
        Files.write(input, heif)
        try {
            val fileFailure =
                assertThrows(SanitizationException::class.java) {
                    Sanitizer.sanitizeFile(input, destination)
                }
            assertTrue(fileFailure is SanitizationException.MalformedFile, fileFailure.toString())
            assertEquals(streamFailure.message, fileFailure.message, "both doors must say the same thing")
            assertFalse(Files.exists(destination), "a failed run must not leave a half-written file")
        } finally {
            dir.toFile().deleteRecursively()
        }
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
    fun `a genuinely oversized moov is still a malformed file with a true message`() {
        val declared = 20 * 1024 * 1024 + HEADER_SIZE
        val input =
            Buffer()
                .writeInt(16)
                .write("ftyp".toByteArray(Charsets.US_ASCII))
                .write(ByteArray(8))
                .writeInt(declared)
                .write("moov".toByteArray(Charsets.US_ASCII))
                .readByteArray()

        val failure =
            assertThrows(SanitizationException.MalformedFile::class.java) {
                Sanitizer.sanitize(Buffer().write(input), Buffer())
            }

        assertTrue(
            failure.message.orEmpty().contains("more than any reader holds"),
            "the refusal must state the real reason: ${failure.message}",
        )
    }

    @Test
    fun `a legal moov with a 64-bit largesize is sanitized and keeps its form`() {
        val input =
            Buffer()
                .writeInt(16)
                .write("ftyp".toByteArray(Charsets.US_ASCII))
                .write(ByteArray(8))
                .writeInt(1)
                .write("moov".toByteArray(Charsets.US_ASCII))
                .writeLong(16L)
                .readByteArray()
        val out = Buffer()

        val format = Sanitizer.sanitize(Buffer().write(input), out)

        assertEquals(FileFormat.ISO_BMFF, format)
        assertTrue(input.contentEquals(out.readByteArray()), "the 64-bit form must round-trip")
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

    private fun cleanupAfterTest(dir: Path) {
        Files.walk(dir).use { paths ->
            paths.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
        }
    }

    @Test
    fun `a failing cleanup is suppressed on the domain failure thrown by sanitizeFile`() {
        val dir = Files.createTempDirectory("metaexorcist")
        try {
            val input = dir.resolve("bad.jpg")
            Files.write(input, byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()))
            val held = AccessDeniedException("held by provider")

            val failure =
                assertThrows(SanitizationException.MalformedFile::class.java) {
                    Sanitizer.sanitizeFile(input, dir.resolve("out.jpg")) { throw held }
                }

            assertTrue(
                failure.suppressed.contains(held),
                "the cleanup failure must be suppressed on the exception that escapes",
            )
        } finally {
            cleanupAfterTest(dir)
        }
    }

    @Test
    fun `a failing cleanup is suppressed on the ReadFailed created for a plumbing failure`() {
        val dir = Files.createTempDirectory("metaexorcist")
        try {
            val destination = Files.createDirectory(dir.resolve("destination"))
            Files.writeString(destination.resolve("keep"), "x")
            val held = AccessDeniedException("held by provider")

            val failure =
                assertThrows(SanitizationException.ReadFailed::class.java) {
                    Sanitizer.sanitizeFile(SyntheticFixtures.path("gps-ifd0.jpg").toPath(), destination) { throw held }
                }

            assertTrue(
                failure.suppressed.contains(held),
                "the cleanup failure must be suppressed on the ReadFailed that escapes",
            )
        } finally {
            cleanupAfterTest(dir)
        }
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

    /**
     * A file nested ten thousand levels deep has to come out as a malformed file.
     *
     * The sanitizer used to recurse with no cap, so the stack gave out and what escaped was a
     * `StackOverflowError`. That is an `Error`, not an exception, and the facade caught it as
     * `Throwable` and reported it as a **read** failure — the wrong kind of answer for a file that was
     * perfectly readable and structurally impossible.
     */
    @Test
    fun `a deeply nested file is a malformed file, not a read failure`() {
        val bytes = ByteArray(HEADER_SIZE * 10_000)
        var inner = 0
        var at = bytes.size - HEADER_SIZE
        while (at >= 0) {
            val size = HEADER_SIZE + inner
            bytes[at] = (size ushr 24).toByte()
            bytes[at + 1] = (size ushr 16).toByte()
            bytes[at + 2] = (size ushr 8).toByte()
            bytes[at + 3] = size.toByte()
            "trak".toByteArray(Charsets.US_ASCII).copyInto(bytes, at + 4)
            inner = size
            at -= HEADER_SIZE
        }
        val size = HEADER_SIZE + bytes.size
        val input =
            byteArrayOf(
                (size ushr 24).toByte(),
                (size ushr 16).toByte(),
                (size ushr 8).toByte(),
                size.toByte(),
            ) + "moov".toByteArray(Charsets.US_ASCII) + bytes

        val failure =
            assertThrows(SanitizationException::class.java) {
                Sanitizer.sanitize(Buffer().write(input), Buffer())
            }

        assertTrue(
            failure is SanitizationException.MalformedFile,
            "a structurally impossible file is malformed, not unreadable: ${failure::class.simpleName}",
        )
    }
}
