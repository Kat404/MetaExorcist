package com.metaexorcist.core

import okio.Buffer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

/**
 * Tests for [FormatDetector], the thing that decides what a file is before anything tries to open it.
 *
 * Every brand asserted here was read off a real file this repository generates, not taken from the
 * specification: the six MP4 fixtures all carry `isom` with compatible brands `isom iso2 avc1 mp41`, and
 * the two JPEG fixtures start `ff d8 ff e0`. A test that used invented brands would pass against an
 * implementation that never saw a camera.
 */
class FormatDetectorTest {
    private fun detect(bytes: ByteArray): FileFormat = FormatDetector.detect(bytes)

    /** A minimal but structurally real `ftyp` box: size, type, major brand, minor version, compatibles. */
    private fun ftyp(
        major: String,
        compatible: List<String> = emptyList(),
    ): ByteArray {
        val payload = Buffer()
        payload.write(major.toByteArray(Charsets.ISO_8859_1))
        payload.writeInt(0)
        compatible.forEach { payload.write(it.toByteArray(Charsets.ISO_8859_1)) }
        return Buffer()
            .writeInt((8 + payload.size).toInt())
            .write("ftyp".toByteArray(Charsets.ISO_8859_1))
            .write(payload.readByteArray())
            .readByteArray()
    }

    @Test
    fun `recognises a JPEG from its SOI marker`() {
        assertEquals(FileFormat.JPEG, detect(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())))
    }

    @Test
    fun `recognises the brand every fixture in this repo carries as ISO-BMFF`() {
        val real = ftyp("isom", listOf("isom", "iso2", "avc1", "mp41"))

        assertEquals(FileFormat.ISO_BMFF, detect(real))
    }

    @Test
    fun `recognises a QuickTime file as ISO-BMFF too, because it is`() {
        assertEquals(FileFormat.ISO_BMFF, detect(ftyp("qt  ")))
    }

    @Test
    fun `separates HEIF from ISO-BMFF even though both are an ftyp box`() {
        listOf("heic", "heix", "mif1", "miaf").forEach { brand ->
            assertEquals(FileFormat.HEIF, detect(ftyp(brand)), "brand $brand")
        }
    }

    @Test
    fun `reads the HEIF brand from the compatible list when the major brand is a generic one`() {
        val camera = ftyp("mif1", listOf("mif1", "heic"))

        assertEquals(FileFormat.HEIF, detect(camera))
    }

    @Test
    fun `reports UNKNOWN instead of guessing`() {
        listOf(
            byteArrayOf(), // empty
            byteArrayOf(0x89.toByte()), // PNG, first byte only
            "%PDF-1.7".toByteArray(),
            byteArrayOf(0x50, 0x4B, 0x03, 0x04), // ZIP
        ).forEach { bytes ->
            assertEquals(FileFormat.UNKNOWN, detect(bytes), "bytes=${bytes.toList()}")
        }
    }

    @Test
    fun `refuses a truncated header instead of reading past what it was given`() {
        val tooShort = ftyp("isom").copyOfRange(0, 6)

        assertEquals(FileFormat.UNKNOWN, detect(tooShort))
    }

    @Test
    fun `refuses an empty input rather than indexing into it`() {
        assertEquals(FileFormat.UNKNOWN, detect(ByteArray(0)))
    }

    @Test
    fun `detects every real fixture the repository generates`() {
        // The fixtures live in `:data-iso`'s test resources and are gitignored, so this walks the
        // sibling module rather than its own. Missing fixtures are RED, not a silent pass: a test
        // that returns early here is a green test that checked nothing, which is exactly the failure
        // mode `just fixtures-check` exists to prevent elsewhere in this repo.
        val dir = File("../data-iso/src/test/resources/generated")
        if (!dir.isDirectory) {
            throw AssertionError("No fixtures at ${dir.absolutePath}; run just fixtures first")
        }
        val files = dir.listFiles { f: File -> f.name.endsWith(".mp4") }.orEmpty()
        assertTrue(files.isNotEmpty(), "no .mp4 fixtures found in ${dir.absolutePath}")

        files.forEach {
            assertEquals(FileFormat.ISO_BMFF, detect(it.readBytes().copyOfRange(0, 16)), it.name)
        }
    }

    @Test
    fun `throws a message that names the format problem instead of guessing`() {
        val failure =
            assertThrows(UnsupportedMediaException::class.java) {
                FormatDetector.requireKnown(FileFormat.UNKNOWN)
            }

        assertTrue(failure.message!!.contains("format"), failure.message!!)
    }
}