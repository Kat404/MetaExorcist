package com.metaexorcist.core

import okio.Buffer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

/**
 * The file door of `:core`: the atomic write, the input left alone, and **the exact type of the
 * error**.
 *
 * ## Why the error type is a test and not a comment
 *
 * A file that lies about its size is a **bad file**, not a broken pipe, and the user reads the two
 * very differently: `MalformedFile` says "this file is broken", `ReadFailed` says "we could not read
 * or write it". The second one sends the user looking for a permissions problem that does not exist.
 *
 * The seekable route found the file and threw the engine's own exception; the door translated it.
 * That translation has to happen in **both** routes, and the only way to know is to run both.
 */
class SanitizeFileRouteTest {
    /** One box's bytes, header included, written by hand so the input never comes from the code under test. */
    private fun wireOf(
        type: String,
        payload: ByteArray = ByteArray(0),
    ): ByteArray =
        Buffer()
            .writeInt(8 + payload.size)
            .write(type.toByteArray(Charsets.US_ASCII))
            .write(payload)
            .readByteArray()

    private fun concat(vararg parts: ByteArray): ByteArray =
        Buffer().apply { parts.forEach(::write) }.readByteArray()

    private fun moovWithUdta(): ByteArray =
        wireOf(
            "moov",
            concat(
                wireOf("mvhd", ByteArray(20)),
                wireOf("udta", ByteArray(64) { 0x41 }),
            ),
        )

    /** A well-formed file: the `moov` after the media, the usual camera layout. */
    private fun validMp4(): ByteArray =
        concat(
            wireOf("ftyp", ByteArray(8) { 0x42 }),
            wireOf("mdat", ByteArray(512) { 0x43 }),
            moovWithUdta(),
        )

    /** A file whose `mdat` promises four times what the file holds. */
    private fun truncatedMp4(): ByteArray =
        concat(
            wireOf("ftyp", ByteArray(8) { 0x42 }),
            Buffer().writeInt(4096).write("mdat".toByteArray(Charsets.US_ASCII)).readByteArray(),
            ByteArray(16),
        )

    /** Every staging file [Sanitizer.sanitizeFile] may leave in the destination directory. */
    private fun temporaryFiles(directory: Path): List<String> {
        val oldFixed = "out.mp4.metaexorcist-tmp"
        return Files.list(directory).use { files ->
            files
                .map { it.fileName.toString() }
                .filter { it.contains(".metaexorcist-") && it != oldFixed }
                .toList()
        }
    }

    @Test
    fun `a malformed file is reported as a malformed file, not as a failed read`(
        @TempDir dir: Path,
    ) {
        val input = dir.resolve("in.mp4")
        val destination = dir.resolve("out.mp4")
        Files.write(input, truncatedMp4())

        val failure = assertThrows<SanitizationException> { Sanitizer.sanitizeFile(input, destination) }

        assertTrue(
            failure is SanitizationException.MalformedFile,
            "a file that lies about its size is a bad file: ${failure::class.java.simpleName} :: ${failure.message}",
        )
        assertTrue(
            failure.message!!.contains("Truncated"),
            "the message must say what is wrong with the file: ${failure.message}",
        )
    }

    @Test
    fun `a broken moov is reported as a malformed file, not as a failed read`(
        @TempDir dir: Path,
    ) {
        val input = dir.resolve("in.mp4")
        val destination = dir.resolve("out.mp4")
        Files.write(
            input,
            concat(
                wireOf("ftyp", ByteArray(8) { 0x42 }),
                Buffer().writeInt(4096).write("moov".toByteArray(Charsets.US_ASCII)).readByteArray(),
                ByteArray(16),
            ),
        )

        val failure = assertThrows<SanitizationException> { Sanitizer.sanitizeFile(input, destination) }

        assertTrue(
            failure is SanitizationException.MalformedFile,
            "a broken moov is a bad file: ${failure::class.java.simpleName} :: ${failure.message}",
        )
    }

    @Test
    fun `trailing garbage is reported as a malformed file, not as a failed read`(
        @TempDir dir: Path,
    ) {
        val input = dir.resolve("in.mp4")
        val destination = dir.resolve("out.mp4")
        Files.write(
            input,
            concat(
                wireOf("ftyp", ByteArray(8) { 0x42 }),
                wireOf("mdat", ByteArray(32) { 0x43 }),
                byteArrayOf(1, 2, 3),
            ),
        )

        val failure = assertThrows<SanitizationException> { Sanitizer.sanitizeFile(input, destination) }

        assertTrue(
            failure is SanitizationException.MalformedFile,
            "trailing garbage is a bad file: ${failure::class.java.simpleName} :: ${failure.message}",
        )
    }

    @Test
    fun `the file door and the stream door agree on the error`(
        @TempDir dir: Path,
    ) {
        val bytes = truncatedMp4()
        val input = dir.resolve("in.mp4")
        val destination = dir.resolve("out.mp4")
        Files.write(input, bytes)

        val byFile = assertThrows<SanitizationException> { Sanitizer.sanitizeFile(input, destination) }
        val byStream =
            assertThrows<SanitizationException> {
                Sanitizer.sanitize(Buffer().write(bytes), Buffer())
            }

        assertEquals(byStream::class.java, byFile::class.java, "both doors must say the same thing")
        assertEquals(byStream.message, byFile.message, "and in the same words")
    }

    @Test
    fun `the file door writes the destination and leaves no temporary behind`(
        @TempDir dir: Path,
    ) {
        val input = dir.resolve("in.mp4")
        val destination = dir.resolve("out.mp4")
        Files.write(input, validMp4())

        val handled = Sanitizer.sanitizeFile(input, destination)

        assertEquals(FileFormat.ISO_BMFF, handled)
        assertTrue(Files.exists(destination), "the destination must exist")
        assertTrue(temporaryFiles(dir).isEmpty(), "the temporary must be gone after a good run: ${temporaryFiles(dir)}")
    }

    @Test
    fun `the file door leaves the input untouched`(
        @TempDir dir: Path,
    ) {
        val input = dir.resolve("in.mp4")
        val destination = dir.resolve("out.mp4")
        val bytes = validMp4()
        Files.write(input, bytes)

        Sanitizer.sanitizeFile(input, destination)

        assertTrue(
            bytes.contentEquals(Files.readAllBytes(input)),
            "the file that was read must come out exactly as it went in",
        )
    }

    @Test
    fun `a failed run cleans the temporary and leaves the destination alone`(
        @TempDir dir: Path,
    ) {
        val input = dir.resolve("in.mp4")
        val destination = dir.resolve("out.mp4")
        Files.write(input, truncatedMp4())
        val before = "what was there before\n".toByteArray()
        Files.write(destination, before)

        assertThrows<SanitizationException> { Sanitizer.sanitizeFile(input, destination) }

        assertTrue(temporaryFiles(dir).isEmpty(), "the temporary must be gone after a failure")
        assertTrue(
            before.contentEquals(Files.readAllBytes(destination)),
            "the destination must not be touched by a failed run",
        )
    }

    @Test
    fun `the file door stages uniquely and leaves an old fixed temporary name alone`(
        @TempDir dir: Path,
    ) {
        val input = dir.resolve("in.mp4")
        val destination = dir.resolve("out.mp4")
        Files.write(input, validMp4())
        val oldFixed = dir.resolve("out.mp4.metaexorcist-tmp")
        val sentinel = "unrelated\n".toByteArray()
        Files.write(oldFixed, sentinel)

        val handled = Sanitizer.sanitizeFile(input, destination)

        assertEquals(FileFormat.ISO_BMFF, handled)
        assertTrue(sentinel.contentEquals(Files.readAllBytes(oldFixed)), "the old fixed path must not be touched")
        assertTrue(temporaryFiles(dir).isEmpty(), "no unique staging file may remain: ${temporaryFiles(dir)}")
    }

    @Test
    fun `the file door gives the same bytes as the stream door`(
        @TempDir dir: Path,
    ) {
        val bytes = validMp4()
        val input = dir.resolve("in.mp4")
        val destination = dir.resolve("out.mp4")
        Files.write(input, bytes)

        Sanitizer.sanitizeFile(input, destination)

        val streamed = Buffer().apply { Sanitizer.sanitize(Buffer().write(bytes), this) }.readByteArray()
        assertTrue(
            streamed.contentEquals(Files.readAllBytes(destination)),
            "both doors must give the same bytes",
        )
    }
}
