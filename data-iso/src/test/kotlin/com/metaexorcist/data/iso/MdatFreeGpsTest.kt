package com.metaexorcist.data.iso

import com.metaexorcist.testing.SyntheticFixtures
import okio.Buffer
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/** Novatek freeGPS blocks inside mdat are zeroed in place on both reading routes. */
class MdatFreeGpsTest {
    private fun sanitizeStreaming(bytes: ByteArray): ByteArray =
        Buffer().apply { IsoBmffFileSanitizer.sanitize(Buffer().write(bytes), this) }.readByteArray()

    private fun sanitizeSeekable(bytes: ByteArray): ByteArray =
        Buffer().apply { IsoBmffFileSanitizer.sanitizeSeekable(BytesInput(bytes), this) }.readByteArray()

    private fun mdatPayload(bytes: ByteArray): ByteArray =
        IsoBmffBoxSequence.readAll(Buffer().write(bytes), boundedBy = bytes.size.toLong())
            .single { it.type == "mdat" }
            .payload

    private fun ByteArray.containsText(text: String): Boolean =
        String(this, Charsets.ISO_8859_1).contains(text)

    @Test
    fun `the novatek fixture zeroes the freeGPS block in place on both routes`() {
        val input = SyntheticFixtures.bytes("novatek-freegps.mp4")

        val streaming = sanitizeStreaming(input)
        val seekable = sanitizeSeekable(input)

        assertArrayEquals(seekable, streaming, "both routes produce the same bytes")
        assertEquals(input.size, streaming.size, "same-length zeroing keeps the file size")
        assertFalse(streaming.containsText("freeGPS"), "the marker must be gone")
        assertFalse(streaming.containsText("GNRMC"), "the NMEA sentence must be gone")
        val originalMdat = mdatPayload(input)
        val cleanMdat = mdatPayload(streaming)
        val markerAt = String(originalMdat, Charsets.ISO_8859_1).indexOf("freeGPS ")
        check(markerAt >= 4) { "the fixture must carry a freeGPS block" }
        val blockStart = markerAt - 4
        val blockSize =
            ((originalMdat[blockStart].toInt() and 0xFF) shl 24) or
                ((originalMdat[blockStart + 1].toInt() and 0xFF) shl 16) or
                ((originalMdat[blockStart + 2].toInt() and 0xFF) shl 8) or
                (originalMdat[blockStart + 3].toInt() and 0xFF)
        val expected =
            originalMdat.copyOf().apply {
                fill(0, blockStart, blockStart + blockSize)
            }
        assertArrayEquals(expected, cleanMdat, "only the freeGPS block may change inside mdat")
    }

    private fun rawBox(
        type: String,
        payload: ByteArray,
    ): ByteArray =
        Buffer().apply {
            IsoBmffBox.write(IsoBmffBox(size = (payload.size + 8).toLong(), type = type, payload = payload), this)
        }.readByteArray()

    private fun fixtureBox(
        fixture: ByteArray,
        type: String,
    ): ByteArray =
        IsoBmffBoxSequence.readAll(Buffer().write(fixture), boundedBy = fixture.size.toLong())
            .single { it.type == type }
            .let { box -> Buffer().apply { IsoBmffBox.write(box, this) }.readByteArray() }

    @Test
    fun `a freeGPS block spilling out of mdat into a following box is refused on every route`() {
        val fixture = SyntheticFixtures.bytes("novatek-freegps.mp4")
        val ftyp = fixtureBox(fixture, "ftyp")
        val moov = fixtureBox(fixture, "moov")
        val payload = ByteArray(4096)
        val block =
            Buffer().apply {
                writeInt(64)
                write("freeGPS ".toByteArray(Charsets.US_ASCII))
                write(ByteArray(28))
            }.readByteArray()
        block.copyInto(payload, payload.size - 40)
        val mdat = rawBox("mdat", payload)
        val free = rawBox("free", ByteArray(64))
        assertThrows<IsoBmffParseException> { sanitizeStreaming(ftyp + mdat + free + moov) }
        assertThrows<IsoBmffParseException> { sanitizeStreaming(ftyp + moov + mdat + free) }
        assertThrows<IsoBmffParseException> { sanitizeSeekable(ftyp + mdat + free + moov) }
    }

    @Test
    fun `a freeGPS block inside a non-mdat box is left alone and both routes agree`() {
        val fixture = SyntheticFixtures.bytes("novatek-freegps.mp4")
        val ftyp = fixtureBox(fixture, "ftyp")
        val moov = fixtureBox(fixture, "moov")
        val mdat = rawBox("mdat", ByteArray(256))
        val free =
            rawBox(
                "free",
                Buffer().apply {
                    writeInt(32)
                    write("freeGPS ".toByteArray(Charsets.US_ASCII))
                    write(ByteArray(20))
                }.readByteArray(),
            )
        val input = ftyp + mdat + free + moov
        val streaming = sanitizeStreaming(input)
        val seekable = sanitizeSeekable(input)
        assertArrayEquals(seekable, streaming, "both routes produce the same bytes")
        val freeStart = ftyp.size + mdat.size
        assertArrayEquals(
            free,
            streaming.copyOfRange(freeStart, freeStart + free.size),
            "non-mdat bytes untouched",
        )
    }

    @Test
    fun `a malformed freeGPS block size is refused on both routes`() {
        val input = SyntheticFixtures.bytes("novatek-freegps.mp4")
        val markerAt = String(input, Charsets.ISO_8859_1).indexOf("freeGPS ")
        check(markerAt >= 4)
        val blockStart = markerAt - 4
        val broken =
            input.copyOf().apply {
                this[blockStart] = 0
                this[blockStart + 1] = 0
                this[blockStart + 2] = 0
                this[blockStart + 3] = 4
            }

        assertThrows<IsoBmffParseException> { sanitizeStreaming(broken) }
        assertThrows<IsoBmffParseException> { sanitizeSeekable(broken) }
    }
}
