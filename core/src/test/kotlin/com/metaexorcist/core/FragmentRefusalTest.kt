package com.metaexorcist.core

import com.metaexorcist.testing.SyntheticFixtures
import okio.Buffer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path

/**
 * A file the engine copied unchanged must never be reported as cleaned (the CodeRabbit finding on
 * PR #80). Fragmented MP4 (`moof`) and files with no `moov` are not cleaned by this engine, so the
 * facade refuses them with the named not-yet-supported failure instead of saying "clean".
 */
class FragmentRefusalTest {
    private fun box(
        type: String,
        payload: ByteArray,
    ): ByteArray =
        Buffer()
            .writeInt(8 + payload.size)
            .write(type.toByteArray(Charsets.ISO_8859_1))
            .write(payload)
            .readByteArray()

    private fun ftyp(): ByteArray =
        Buffer()
            .writeInt(20)
            .write("ftyp".toByteArray(Charsets.ISO_8859_1))
            .write("isom".toByteArray(Charsets.ISO_8859_1))
            .writeInt(0)
            .write("isom".toByteArray(Charsets.ISO_8859_1))
            .readByteArray()

    @Test
    fun `refuses an ISO-BMFF with no moov instead of reporting it clean`() {
        val noMoov = ftyp() + box("mdat", ByteArray(4))

        val failure =
            assertThrows(SanitizationException::class.java) {
                Sanitizer.sanitize(Buffer().write(noMoov), Buffer())
            }

        assertTrue(
            failure is SanitizationException.FormatNotYetSupported,
            "un fichero sin moov no se limpia: se rechaza nombrando el formato, no se copia como limpio",
        )
        assertEquals(FileFormat.ISO_BMFF, (failure as SanitizationException.FormatNotYetSupported).format)
    }

    @Test
    fun `refuses a fragmented file with a top-level moof instead of reporting it clean`() {
        val fragmented = SyntheticFixtures.bytes("moov-metadata.mp4") + box("moof", ByteArray(0))

        val failure =
            assertThrows(SanitizationException::class.java) {
                Sanitizer.sanitize(Buffer().write(fragmented), Buffer())
            }

        assertTrue(failure is SanitizationException.FormatNotYetSupported, failure.toString())
    }

    @Test
    fun `the seekable route refuses a fragmented file and leaves no destination`() {
        val dir: Path = Files.createTempDirectory("fragment-refusal")
        val input = dir.resolve("fragmentado.mp4")
        val destination = dir.resolve("salida.mp4")
        try {
            Files.write(input, SyntheticFixtures.bytes("moov-metadata.mp4") + box("moof", ByteArray(0)))

            val failure =
                assertThrows(SanitizationException::class.java) {
                    Sanitizer.sanitizeFile(input, destination)
                }

            assertTrue(failure is SanitizationException.FormatNotYetSupported, failure.toString())
            assertFalse(Files.exists(destination), "un rechazo no deja fichero de salida")
        } finally {
            Files.deleteIfExists(input)
            Files.deleteIfExists(destination)
            Files.deleteIfExists(dir)
        }
    }
}
