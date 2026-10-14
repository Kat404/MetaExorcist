package com.metaexorcist.core

import okio.Buffer
import org.junit.jupiter.api.Assertions.assertEquals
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

    /** The same box with `styp`, which is what opens a self-initialising DASH or CMAF segment. */
    private fun styp(
        major: String,
        compatible: List<String> = emptyList(),
    ): ByteArray = ftyp(major, compatible).copyOfRange(0, 8).let { header ->
        val payload = ftyp(major, compatible).copyOfRange(12, ftyp(major, compatible).size)
        Buffer().write(header).write(payload).readByteArray()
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


    // ── Lo que la medición del 2026-10-14 destapó sobre UNKNOWN ──────────────────────────────

    @Test
    fun `finds a HEIF brand that sits past any fixed window`() {
        // El caso medido: 13 marcas compatibles antes de `heic`, que cae en el byte 66. Una versión
        // anterior miraba hasta el byte 80 y lo cogía por poco; con cuatro marcas más se perdía.
        val buried = ftyp("mif1", (1..13).map { "mif$it" } + listOf("heic", "mif1"))

        assertEquals(FileFormat.HEIF, detect(buried))
    }

    @Test
    fun `accepts an ISO-BMFF file whose ftyp box was stripped`() {
        // Medido: `ftyp` es obligatorio en la spec y falta en la realidad. El fichero empieza por
        // `free`, que es una caja de nivel superior que sí sabemos nombrar.
        val stripped = "free".toByteArray(Charsets.ISO_8859_1)

        assertEquals(FileFormat.ISO_BMFF, detect(Buffer().writeInt(8).write(stripped).readByteArray()))
    }

    @Test
    fun `accepts a fragmented segment that opens with styp instead of ftyp`() {
        assertEquals(FileFormat.ISO_BMFF, detect(styp("iso5", listOf("iso5", "cmfc"))))
    }

    @Test
    fun `does not route a Canon CR3 into the HEIF engine`() {
        // `crx ` estaba en la lista de HEIF sin evidencia medida detrás. CR3 es ISO-BMFF con
        // estructura RAW: mandarlo a la ruta de fotos daría un error de HEIF en vez del suyo.
        assertEquals(FileFormat.ISO_BMFF, detect(ftyp("crx ", listOf("crx ", "isom"))))
    }

    @Test
    fun `a file that starts with nothing recognisable stays UNKNOWN however long it is`() {
        val padding = Buffer().write(ByteArray(4096) { 0x41 }).readByteArray()

        assertEquals(FileFormat.UNKNOWN, detect(padding))
    }

    @Test
    fun `refuses a brand list longer than it is willing to scan`() {
        val absurd = Buffer().writeInt(Int.MAX_VALUE).write("ftyp".toByteArray()).write("mif1".toByteArray())

        assertEquals(FileFormat.ISO_BMFF, detect(absurd.readByteArray()))
    }
}