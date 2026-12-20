package com.metaexorcist.core

import com.metaexorcist.data.iso.FileSeekableInput
import com.metaexorcist.data.iso.IsoBmffFileSanitizer
import com.metaexorcist.testing.SyntheticFixtures
import okio.Buffer
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption

/** Independent verifier probes for the fMP4/no-moov refusal fix. */
class FragmentRefusalProbesTest {
    private fun box(
        type: String,
        payload: ByteArray,
    ): ByteArray =
        Buffer()
            .writeInt(8 + payload.size)
            .write(type.toByteArray(Charsets.ISO_8859_1))
            .write(payload)
            .readByteArray()

    private fun ftyp(brand: String = "isom"): ByteArray =
        Buffer()
            .writeInt(20)
            .write("ftyp".toByteArray())
            .write(brand.toByteArray())
            .writeInt(0)
            .write(brand.toByteArray())
            .readByteArray()

    private fun assertNoTemporary(directory: Path) {
        Files.list(directory).use { files ->
            assertFalse(
                files.anyMatch { it.fileName.toString().contains(".metaexorcist-") },
                "a staging file survived in $directory",
            )
        }
    }

    @Test
    fun `no moov is refused by both facade routes and old engine routes still copy byte for byte`() {
        val noMoov = ftyp() + box("mdat", ByteArray(4))
        val report = Buffer()
        assertFalse(IsoBmffFileSanitizer.sanitizeReporting(Buffer().write(noMoov), report))
        assertArrayEquals(noMoov, report.readByteArray())
        val old = Buffer()
        IsoBmffFileSanitizer.sanitize(Buffer().write(noMoov), old)
        assertArrayEquals(noMoov, old.readByteArray())

        val failure =
            assertThrows(SanitizationException::class.java) {
                Sanitizer.sanitize(Buffer().write(noMoov), Buffer())
            }
        assertTrue(failure is SanitizationException.FormatNotYetSupported)
        assertEquals(FileFormat.ISO_BMFF, (failure as SanitizationException.FormatNotYetSupported).format)

        val dir = Files.createTempDirectory("probe-no-moov")
        val input = dir.resolve("no-moov.mp4")
        val dest = dir.resolve("out.mp4")
        try {
            Files.write(input, noMoov)
            val failure2 =
                assertThrows(SanitizationException::class.java) {
                    Sanitizer.sanitizeFile(input, dest)
                }
            assertTrue(failure2 is SanitizationException.FormatNotYetSupported)
            assertFalse(Files.exists(dest))
            assertNoTemporary(dir)
            assertArrayEquals(noMoov, Files.readAllBytes(input))
        } finally {
            dir.toFile().deleteRecursively()
        }

        val seekOut = Buffer()
        val dir2 = Files.createTempDirectory("probe-seek-no-moov")
        val file = dir2.resolve("in.mp4")
        Files.write(file, noMoov)
        try {
            FileChannel.open(file, StandardOpenOption.READ).use { ch ->
                assertFalse(IsoBmffFileSanitizer.sanitizeSeekableReporting(FileSeekableInput(ch), seekOut))
            }
            assertArrayEquals(noMoov, seekOut.readByteArray())
        } finally {
            dir2.toFile().deleteRecursively()
        }
    }

    @Test
    fun `top-level moof is refused in either order on both routes and leaves no destination`() {
        val mp4 = SyntheticFixtures.bytes("moov-metadata.mp4")
        val cases =
            listOf(
                "moov+moof" to mp4 + box("moof", ByteArray(0)),
                "moof+moov" to box("moof", ByteArray(0)) + mp4,
            )
        for ((label, bytes) in cases) {
            assertFalse(IsoBmffFileSanitizer.sanitizeReporting(Buffer().write(bytes), Buffer()), label)
            val failure =
                assertThrows(SanitizationException::class.java) {
                    Sanitizer.sanitize(Buffer().write(bytes), Buffer())
                }
            assertTrue(
                failure is SanitizationException.FormatNotYetSupported && failure.format == FileFormat.ISO_BMFF,
                label,
            )
            val dir = Files.createTempDirectory("probe-moof")
            val input = dir.resolve("in.mp4")
            val dest = dir.resolve("out.mp4")
            try {
                Files.write(input, bytes)
                val failure2 =
                    assertThrows(SanitizationException::class.java) {
                        Sanitizer.sanitizeFile(input, dest)
                    }
                assertTrue(failure2 is SanitizationException.FormatNotYetSupported, label)
                assertFalse(Files.exists(dest), label)
                assertNoTemporary(dir)
                assertArrayEquals(bytes, Files.readAllBytes(input), label)
            } finally {
                dir.toFile().deleteRecursively()
            }
        }
    }

    @Test
    fun `normal MP4 JPEG and HEIF keep baseline behavior`() {
        val mp4 = SyntheticFixtures.bytes("moov-metadata.mp4")
        assertTrue(IsoBmffFileSanitizer.sanitizeReporting(Buffer().write(mp4), Buffer()))
        val stream = Buffer()
        assertEquals(FileFormat.ISO_BMFF, Sanitizer.sanitize(Buffer().write(mp4), stream))
        val jpgOut = Buffer()
        val jpgIn = Buffer().write(SyntheticFixtures.bytes("gps-ifd0.jpg"))
        assertEquals(FileFormat.JPEG, Sanitizer.sanitize(jpgIn, jpgOut))
        assertTrue(jpgOut.size > 0)

        val heif = SyntheticFixtures.bytes("heic-metadata.heic")
        val heifOut = Buffer()
        assertEquals(FileFormat.HEIF, Sanitizer.sanitize(Buffer().write(heif), heifOut))
        assertTrue(heifOut.size > 0)

        val malformedHeif = ftyp("heic")
        val failure =
            assertThrows(SanitizationException::class.java) {
                Sanitizer.sanitize(Buffer().write(malformedHeif), Buffer())
            }
        assertTrue(failure is SanitizationException.MalformedFile, failure.toString())
    }
}
