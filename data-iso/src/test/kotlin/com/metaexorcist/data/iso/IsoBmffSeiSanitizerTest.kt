package com.metaexorcist.data.iso

import com.metaexorcist.testing.SyntheticFixtures
import okio.Buffer
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Tests for [IsoBmffSeiSanitizer], the pass that strips GPS-bearing SEI messages out of a single NAL
 * unit without touching the ones that have to stay.
 *
 * ## Why the message level and not the NAL level
 *
 * Dropping every `nal_unit_type == 6` unit also drops the `pic_timing` message, which carries
 * `pic_struct`, `cpb_removal_delay` and `dpb_removal_delay`. FFmpeg's decoder keeps state across those
 * messages, so removing one is not free. `sei-mixed-sei.mp4` exists so that a sanitizer working at the
 * NAL level fails visibly instead of quietly losing timing.
 *
 * ## Why these tests are written against real bytes as well as hand-built ones
 *
 * x264 writes a `payloadSize` that does not decode as ff-coded — measured, it claims 18 755 906 655
 * bytes in a 746-byte NAL — and it does so on every file it writes, injected SEI or not. An H.264
 * decoder never parses SEI payloads, so nothing else in the world notices. A parser that trusts the
 * size field therefore fails on virtually every real x264 file, which is why [IsoBmffSeiSanitizer]
 * has to resynchronize instead of trusting the chain.
 */
class IsoBmffSeiSanitizerTest {
    /** The bit that says an ff-coded field carries on in the next byte. */
    private companion object {
        const val CONTINUATION = 0x80
    }

    private val signature = "METAGHOSTFIXTURE".toByteArray(Charsets.US_ASCII)

    private val gpsPayload =
        Buffer()
            .write(signature)
            .write("GPGGA,190760.00,N,09941.722,W,1,08,0.9,1200.0,M".toByteArray(Charsets.US_ASCII))
            .readByteArray()

    /** One SEI message: `payloadType`, an ff-coded `payloadSize`, then the payload. */
    private fun message(
        payloadType: Int,
        payload: ByteArray,
    ): ByteArray =
        Buffer()
            .writeByte(payloadType)
            .apply { writeFfCoded(payload.size) }
            .write(payload)
            .readByteArray()

    private fun Buffer.writeFfCoded(value: Int) {
        var remaining = value
        val groups = mutableListOf<Byte>()
        while (true) {
            groups.add((remaining and 0x7F).toByte())
            remaining = remaining shr 7
            if (remaining == 0) break
        }
        groups.forEachIndexed { index, group ->
            // The first byte carries the lowest seven bits and every byte but the last sets the
            // continuation bit; the last one terminates the field.
            val continuation = if (index == groups.lastIndex) 0 else 0x80
            writeByte((group.toInt() and 0x7F) or continuation)
        }
    }

    /** A HEVC NAL unit, whose two-byte header shifts `nal_unit_type` one bit to the left. */
    private fun hevcNal(
        nalType: Int,
        vararg body: ByteArray,
    ): ByteArray =
        Buffer()
            .writeByte(nalType shl 1)
            .writeByte(0x01)
            .apply { body.forEach(::write) }
            .writeByte(0x80)
            .readByteArray()

    /** A NAL unit of [nalType] carrying [body], with the `rbsp_trailing_bits` a real stream ends on. */
    private fun nal(
        nalType: Int,
        vararg body: ByteArray,
    ): ByteArray =
        Buffer()
            .writeByte(nalType)
            .apply { body.forEach(::write) }
            .writeByte(0x80)
            .readByteArray()

    private fun concat(vararg parts: ByteArray): ByteArray =
        Buffer().apply { parts.forEach(::write) }.readByteArray()

    /** The first length-prefixed NAL unit inside the fixture's `mdat`, header byte included. */
    private fun firstNal(bytes: ByteArray): ByteArray {
        val mdat = bytes.indexOf("mdat".toByteArray(Charsets.ISO_8859_1))
        val start = mdat + 4
        val length = bytes.copyOfRange(start, start + 4).fold(0) { acc, b -> (acc shl 8) or (b.toInt() and 0xFF) }
        return bytes.copyOfRange(start + 4, start + 4 + length)
    }

    @Test
    fun `removes the message carrying the signature and keeps the rest byte for byte`() {
        val kept = message(1, byteArrayOf(0x01, 0x02, 0x03))
        val input = nal(0x06, kept, message(5, gpsPayload))

        val output = IsoBmffSeiSanitizer.removeUserData(input, signature)

        assertArrayEquals(nal(0x06, kept), output)
    }

    @Test
    fun `keeps pic_timing alive when the GPS shares its NAL`() {
        val picTiming = message(1, byteArrayOf(0x01, 0x01, 0x00))
        val input = nal(0x06, picTiming, message(5, gpsPayload))

        val output = IsoBmffSeiSanitizer.removeUserData(input, signature)

        assertTrue(output.containsSubsequence(picTiming), "the pic_timing message must survive verbatim")
        assertArrayEquals(nal(0x06, picTiming), output)
    }

    @Test
    fun `drops the whole NAL when its only message carries the signature`() {
        val input = nal(0x06, message(5, gpsPayload))

        val output = IsoBmffSeiSanitizer.removeUserData(input, signature)

        assertEquals(0, output.size, "an SEI NAL left with no messages must be removed entirely")
    }

    @Test
    fun `leaves a NAL without the signature untouched`() {
        val other = byteArrayOf(9, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9)
        val input = nal(0x06, message(5, concat(other, byteArrayOf(0x41))), message(1, byteArrayOf(0x09)))

        assertArrayEquals(input, IsoBmffSeiSanitizer.removeUserData(input, signature))
    }

    @Test
    fun `leaves a NAL that is not SEI untouched`() {
        val input = nal(0x01, message(5, gpsPayload))

        assertArrayEquals(input, IsoBmffSeiSanitizer.removeUserData(input, signature))
    }

    @Test
    fun `accepts the HEVC SEI unit types so ISO-1-7 has a place to land`() {
        listOf(39, 40).forEach { nalType ->
            val input = hevcNal(nalType, message(5, gpsPayload))

            assertEquals(0, IsoBmffSeiSanitizer.removeUserData(input, signature).size, "nal_unit_type $nalType")
        }
    }

    @Test
    fun `leaves a HEVC NAL that carries nothing untouched`() {
        val input = hevcNal(1, message(5, gpsPayload))

        assertArrayEquals(input, IsoBmffSeiSanitizer.removeUserData(input, signature))
    }

    @Test
    fun `parses a payloadSize that needs continuation bytes`() {
        val big = ByteArray(40_000) { 0x42 }
        val input = nal(0x06, message(5, concat(signature, big)))

        val output = IsoBmffSeiSanitizer.removeUserData(input, signature)

        assertEquals(0, output.size, "an SEI NAL whose only message went must go with it")
    }

    @Test
    fun `unescapes emulation prevention bytes before parsing`() {
        // 00 00 01 inside the payload must travel as 00 00 03 01, or a decoder reads a start code.
        val tricky = concat(signature, byteArrayOf(0x00, 0x00, 0x01, 0x02))
        val escaped =
            Buffer()
                .writeByte(0x06)
                .writeByte(5)
                .apply { writeFfCoded(tricky.size) }
                .write(tricky.copyOfRange(0, 16))
                .write(byteArrayOf(0x00, 0x00, 0x03, 0x01, 0x02))
                .write(message(1, byteArrayOf(0xAA.toByte())))
                .writeByte(0x80)
                .readByteArray()

        val output = IsoBmffSeiSanitizer.removeUserData(escaped, signature)

        assertArrayEquals(nal(0x06, message(1, byteArrayOf(0xAA.toByte()))), output)
    }

    @Test
    fun `re-escapes a sequence the removal would otherwise create`() {
        // The kept message ends in three zeros; with the removed one gone, the RBSP would hold a bare
        // 00 00 00 that a decoder could read as a start code. The EBSP writer is what stops it.
        val input = nal(0x06, message(1, byteArrayOf(0x01, 0x00, 0x00, 0x00)), message(5, gpsPayload))

        val output = IsoBmffSeiSanitizer.removeUserData(input, signature)

        assertArrayEquals(
            byteArrayOf(0x06, 0x01, 0x04, 0x01, 0x00, 0x00, 0x03, 0x00, 0x80.toByte()),
            output,
            "the run of zeros must be re-protected after the splice",
        )
    }

    @Test
    fun `survives a payloadSize that does not decode, the way x264 writes it`() {
        // x264's own version message: a 5-byte ff-coded size claiming 18 755 906 655 bytes.
        val brokenSize = byteArrayOf(0xFF.toByte(), 0xFF.toByte(), 0xA4.toByte(), 0xDC.toByte(), 0x45)
        val x264 = concat(byteArrayOf(0x05), brokenSize, byteArrayOf(0x42, 0x43, 0x44))
        val input = nal(0x06, x264, message(5, gpsPayload))

        val output = IsoBmffSeiSanitizer.removeUserData(input, signature)

        assertArrayEquals(nal(0x06, x264), output, "only the GPS message goes; the broken one is left alone")
    }

    @Test
    fun `removes several messages carrying the signature`() {
        val input = nal(0x06, message(5, gpsPayload), message(1, byteArrayOf(0x07)), message(5, gpsPayload))

        val output = IsoBmffSeiSanitizer.removeUserData(input, signature)

        assertArrayEquals(nal(0x06, message(1, byteArrayOf(0x07))), output)
    }

    @Test
    fun `handles the real NAL that carries the injected GPS`() {
        val nal = firstNal(SyntheticFixtures.bytes("sei-h264-gps.mp4"))

        val output = IsoBmffSeiSanitizer.removeUserData(nal, signature)

        assertArrayEquals(nalWithoutGpsMessage(nal), output, "only the GPS message may go, byte for byte")
        assertTrue(!String(output, Charsets.ISO_8859_1).contains("GPGGA"), "the GPS must be gone")
    }

    @Test
    fun `keeps pic_timing in the real mixed NAL`() {
        val nal = firstNal(SyntheticFixtures.bytes("sei-mixed-sei.mp4"))

        val output = IsoBmffSeiSanitizer.removeUserData(nal, signature)

        assertArrayEquals(nalWithoutGpsMessage(nal), output, "only the GPS message may go, byte for byte")
        assertTrue(!String(output, Charsets.ISO_8859_1).contains("GPGGA"), "the GPS must be gone")
        assertTrue(String(output, Charsets.ISO_8859_1).contains("x264"), "the encoder's own message must survive")
    }

    // ── same-length zeroing ────────────────────────────────────────────────────────────────────────

    @Test
    fun `zero mode keeps the NAL length and zeros only the matching message`() {
        val picTiming = message(1, byteArrayOf(0x01, 0x01, 0x00))
        val input = nal(0x06, picTiming, message(5, gpsPayload))

        val output = IsoBmffSeiSanitizer.zeroUserData(input, signature)

        val start = 1 + picTiming.size
        val expected = input.copyOf().apply { fill(0, start, input.size - 1) }
        assertArrayEquals(expected, output, "same length, only the GPS message zeroed")
        assertTrue(!String(output, Charsets.ISO_8859_1).contains("GPGGA"), "the GPS must be gone")
    }

    @Test
    fun `zero mode leaves a NAL without GPS untouched`() {
        val other = ByteArray(20) { 0x42 }
        val input = nal(0x06, message(5, concat(other, byteArrayOf(0x41))), message(1, byteArrayOf(0x09)))

        assertArrayEquals(input, IsoBmffSeiSanitizer.zeroUserData(input, signature))
    }

    @Test
    fun `zero mode matches an NMEA sentence even without the fixture signature`() {
        val payload =
            concat(
                "0123456789abcdef".toByteArray(Charsets.US_ASCII),
                gpsPayload.drop(signature.size).toByteArray(),
            )
        val input = nal(0x06, message(5, payload))

        val output = IsoBmffSeiSanitizer.zeroUserData(input, signature)

        assertEquals(input.size, output.size)
        assertTrue(!String(output, Charsets.ISO_8859_1).contains("GPGGA"), "the NMEA sentence must be gone")
    }

    @Test
    fun `zero mode on the real NALs zeros exactly the GPS message`() {
        listOf("sei-h264-gps.mp4", "sei-mixed-sei.mp4").forEach { fixture ->
            val nal = firstNal(SyntheticFixtures.bytes(fixture))
            val message = gpsMessageIn(nal)

            val output = IsoBmffSeiSanitizer.zeroUserData(nal, signature)

            val expected = nal.copyOf().apply { fill(0, message.first, message.last + 1) }
            assertArrayEquals(expected, output, "$fixture: same length and only the GPS message zeroed")
            assertTrue(!String(output, Charsets.ISO_8859_1).contains("GPGGA"), "$fixture: the GPS must be gone")
        }
    }

    /**
     * Where the message carrying the signature sits inside a NAL, worked out by hand.
     *
     * The payload begins with the signature, so the ff-coded size field ends exactly where the
     * payload begins, and that field is found by walking back over the bytes that carry the
     * continuation bit. The payload type sits one byte in front of the field, and the payload runs
     * as far as the size the field declares. Nothing here calls the sanitizer's parser, so the
     * expectation does not come out of the code under test.
     */
    private fun gpsMessageIn(nal: ByteArray): IntRange {
        val payloadAt = nal.indexOf(signature)
        check(payloadAt > 1) { "the fixture must carry the signature" }
        var sizeStart = payloadAt - 1
        while (sizeStart >= 0 && (nal[sizeStart].toInt() and CONTINUATION) != 0) sizeStart--
        var payloadLength = 0L
        var shift = 0
        for (index in sizeStart until payloadAt) {
            payloadLength = payloadLength or ((nal[index].toLong() and 0x7F) shl shift)
            shift += 7
        }
        return (sizeStart - 1) until (payloadAt + payloadLength.toInt())
    }

    /** The NAL with the message that carries the signature taken out, byte for byte. */
    private fun nalWithoutGpsMessage(nal: ByteArray): ByteArray {
        val message = gpsMessageIn(nal)
        return nal.copyOfRange(0, message.first) + nal.copyOfRange(message.last + 1, nal.size)
    }

    private fun ByteArray.containsSubsequence(needle: ByteArray): Boolean {
        outer@ for (start in 0..size - needle.size) {
            for (offset in needle.indices) {
                if (this[start + offset] != needle[offset]) continue@outer
            }
            return true
        }
        return false
    }

    private fun ByteArray.indexOf(needle: ByteArray): Int {
        outer@ for (start in 0..size - needle.size) {
            for (offset in needle.indices) {
                if (this[start + offset] != needle[offset]) continue@outer
            }
            return start
        }
        return -1
    }
}
