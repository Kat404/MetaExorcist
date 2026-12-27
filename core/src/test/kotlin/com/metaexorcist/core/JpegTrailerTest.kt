package com.metaexorcist.core

import okio.Buffer
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Trailer carriers after EOI and the MPF APP2 index: strip known ones, refuse unknown ones. */
class JpegTrailerTest {
    private val scanHeader = JpegTestData.segment(0xDA, ByteArray(10))
    private val scanData = byteArrayOf(0x11, 0x22, 0xFF.toByte(), 0x00, 0x33, 0x44)
    private val eoi = byteArrayOf(0xFF.toByte(), 0xD9.toByte())
    private val app0 = JpegTestData.segment(0xE0, "JFIF".toByteArray() + ByteArray(11))
    private val mpf = JpegTestData.segment(0xE2, "MPF\u0000".toByteArray() + ByteArray(20))

    private fun concat(vararg parts: ByteArray): ByteArray =
        Buffer().apply { parts.forEach(::write) }.readByteArray()

    private fun jpeg(
        vararg segments: ByteArray,
        trailer: ByteArray = ByteArray(0),
    ): ByteArray =
        concat(
            byteArrayOf(0xFF.toByte(), 0xD8.toByte()),
            *segments,
            scanHeader,
            scanData,
            eoi,
            trailer,
        )

    private fun sanitized(input: ByteArray): ByteArray {
        val out = Buffer()
        Sanitizer.sanitize(Buffer().write(input), out)
        return out.readByteArray()
    }

    private fun scanToEoi(image: ByteArray): ByteArray {
        val sos = JpegSegments.walk(image).first { it.marker == JpegSegments.SOS }
        return image.copyOfRange(sos.offset, image.size)
    }

    private fun ByteArray.containsBytes(needle: ByteArray): Boolean =
        String(this, Charsets.ISO_8859_1).contains(String(needle, Charsets.ISO_8859_1))

    @Test
    fun `a JPEG with no trailer is unchanged from SOS through EOI`() {
        val input = jpeg(app0)

        val output = sanitized(input)

        assertArrayEquals(input, output)
        assertArrayEquals(scanToEoi(input), scanToEoi(output))
    }

    @Test
    fun `an appended MP4 after EOI is stripped and the picture is untouched`() {
        val mp4 =
            concat(
                byteArrayOf(0, 0, 0, 0x18, 'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte()),
                ByteArray(32) { 0x5A },
            )
        val input = jpeg(app0, trailer = mp4)

        val output = sanitized(input)

        assertArrayEquals(scanToEoi(input).copyOfRange(0, scanToEoi(input).size - mp4.size), scanToEoi(output))
        assertFalse(output.containsBytes(mp4))
        assertFalse(output.containsBytes("ftyp".toByteArray()), "the appended MP4 must be gone")
        assertEquals(input.size - mp4.size, output.size)
    }

    @Test
    fun `the MPF index in APP2 is stripped and ICC APP2 stays`() {
        val icc = JpegTestData.segment(0xE2, "ICC_PROFILE".toByteArray() + ByteArray(10))
        val input = jpeg(app0, mpf, icc)

        val output = sanitized(input)

        assertFalse(output.containsBytes("MPF".toByteArray()), "the MPF index must be gone")
        assertTrue(output.containsBytes("ICC_PROFILE".toByteArray()), "ICC APP2 is not MPF")
        assertArrayEquals(scanToEoi(input), scanToEoi(output))
    }

    @Test
    fun `an Ultra HDR gain map JPEG after EOI and its MPF index are both stripped`() {
        val gainMap =
            concat(
                byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xDB.toByte()),
                ByteArray(24) { 0x61 },
            )
        val input = jpeg(app0, mpf, trailer = gainMap)

        val output = sanitized(input)

        assertFalse(output.containsBytes("MPF".toByteArray()))
        assertFalse(output.containsBytes("aaa".toByteArray()), "the gain map bytes must be gone")
        assertArrayEquals(scanToEoi(input).copyOfRange(0, scanToEoi(input).size - gainMap.size), scanToEoi(output))
        assertTrue(output.last() == 0xD9.toByte(), "the output ends at the primary EOI")
    }

    @Test
    fun `an unknown trailer is refused instead of reported clean`() {
        val input = jpeg(app0, trailer = "JUNK-TRAILER".toByteArray())

        val failure =
            assertThrows(SanitizationException::class.java) {
                Sanitizer.sanitize(Buffer().write(input), Buffer())
            }

        assertTrue(failure is SanitizationException.MalformedFile, "unknown carrier must be refused: $failure")
        assertTrue(failure.message.orEmpty().isNotBlank())
    }

    @Test
    fun `a truncated SOS payload is refused as malformed, not ReadFailed or clean`() {
        val truncated =
            concat(
                byteArrayOf(0xFF.toByte(), 0xD8.toByte()),
                app0,
                byteArrayOf(0xFF.toByte(), 0xDA.toByte(), 0x00, 0x40, 1, 2, 3, 4, 5),
            )

        val failure =
            assertThrows(SanitizationException::class.java) {
                Sanitizer.sanitize(Buffer().write(truncated), Buffer())
            }

        assertTrue(failure is SanitizationException.MalformedFile, "truncated SOS must be MalformedFile: $failure")
    }

    @Test
    fun `EOI split across the 64 KiB header boundary still strips the trailer`() {
        val prefix = concat(byteArrayOf(0xFF.toByte(), 0xD8.toByte()), app0, scanHeader)
        val scan = ByteArray(65_535 - prefix.size) { 0x42 }
        val mp4 = concat(byteArrayOf(0, 0, 0, 0x18), "ftyp".toByteArray(), ByteArray(16))
        val input = concat(prefix, scan, eoi, mp4)

        val output = sanitized(input)

        assertFalse(output.containsBytes("ftyp".toByteArray()))
        assertEquals(input.size - mp4.size, output.size)
        assertEquals(0xD9.toByte(), output.last())
    }

    @Test
    fun `a one-byte trailer is refused and a near-MPF APP2 is kept`() {
        val nearMpf = JpegTestData.segment(0xE2, "MPFx".toByteArray())
        val input = jpeg(app0, nearMpf, trailer = byteArrayOf(0))

        val failure =
            assertThrows(SanitizationException::class.java) {
                Sanitizer.sanitize(Buffer().write(input), Buffer())
            }

        assertTrue(failure is SanitizationException.MalformedFile)
        val kept = sanitized(jpeg(app0, nearMpf))
        assertTrue(kept.containsBytes("MPFx".toByteArray()))
    }

    @Test
    fun `EOI detection survives a stuffed 0xFF inside the entropy-coded scan`() {
        val stuffedScan = byteArrayOf(0x11, 0xFF.toByte(), 0x00, 0x22, 0xFF.toByte(), 0xD0.toByte(), 0x33)
        val input =
            concat(
                byteArrayOf(0xFF.toByte(), 0xD8.toByte()),
                app0,
                scanHeader,
                stuffedScan,
                eoi,
                byteArrayOf(0, 0, 0, 0x18, 'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte()),
            )

        val output = sanitized(input)

        assertFalse(output.containsBytes("ftyp".toByteArray()))
        val expectedEnd = 2 + app0.size + scanHeader.size + stuffedScan.size + eoi.size
        assertEquals(expectedEnd, output.size)
    }
}
