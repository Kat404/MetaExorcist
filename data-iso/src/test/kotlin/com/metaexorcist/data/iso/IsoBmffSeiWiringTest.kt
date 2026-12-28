package com.metaexorcist.data.iso

import com.metaexorcist.testing.SyntheticFixtures
import okio.Buffer
import okio.Source
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test

/**
 * The SEI zeroing is measured on the real fixtures through both reading routes: same bytes, same
 * length, same sample tables, and the `pic_timing` beside the GPS untouched.
 */
class IsoBmffSeiWiringTest {
    private val signature = "METAGHOSTFIXTURE".toByteArray(Charsets.US_ASCII)

    private class BytesInput(
        private val bytes: ByteArray,
    ) : IsoBmffSeekableInput {
        override val size: Long get() = bytes.size.toLong()

        override fun openAt(offset: Long, length: Long): Source {
            val from = offset.toInt()
            val count = minOf(length, (bytes.size - from).toLong()).coerceAtLeast(0L).toInt()
            return Buffer().write(bytes, from, count)
        }
    }

    private fun sanitizeStreaming(bytes: ByteArray): ByteArray =
        Buffer().apply { IsoBmffFileSanitizer.sanitize(Buffer().write(bytes), this) }.readByteArray()

    private fun sanitizeSeekable(bytes: ByteArray): ByteArray =
        Buffer().apply {
            IsoBmffFileSanitizer.sanitizeSeekable(BytesInput(bytes), this)
        }.readByteArray()

    private fun topLevel(bytes: ByteArray): List<IsoBmffBox> =
        IsoBmffBoxSequence.readAll(Buffer().write(bytes), boundedBy = bytes.size.toLong())

    private fun mdatPayload(bytes: ByteArray): ByteArray =
        topLevel(bytes).single { it.type == "mdat" }.payload

    private fun boxPayloads(bytes: ByteArray, type: String): List<ByteArray> {
        val containers = setOf("moov", "trak", "mdia", "minf", "stbl", "dinf", "edts")
        val found = mutableListOf<ByteArray>()

        fun visit(box: IsoBmffBox) {
            if (box.type == type) found += box.payload
            if (box.type in containers) {
                IsoBmffBoxSequence.readAll(Buffer().write(box.payload), boundedBy = box.payload.size.toLong())
                    .forEach(::visit)
            }
        }
        topLevel(bytes).forEach(::visit)
        return found
    }

    private fun indexOf(data: ByteArray, needle: ByteArray): Int {
        outer@ for (start in 0..data.size - needle.size) {
            for (offset in needle.indices) {
                if (data[start + offset] != needle[offset]) continue@outer
            }
            return start
        }
        return -1
    }

    private data class MessageSpan(
        val full: IntRange,
        val payload: IntRange,
    )

    private fun gpsMessageIn(data: ByteArray): MessageSpan {
        val payloadAt = indexOf(data, signature)
        check(payloadAt > 1) { "the fixture must carry the signature" }
        var sizeStart = payloadAt - 1
        while (sizeStart > 0 && (data[sizeStart - 1].toInt() and 0xFF) == 0xFF) sizeStart--
        var payloadLength = 0
        for (index in sizeStart until payloadAt) payloadLength += data[index].toInt() and 0xFF
        val payloadEnd = payloadAt + payloadLength
        return MessageSpan((sizeStart - 1) until payloadEnd, payloadAt until payloadEnd)
    }

    @Test
    fun `both routes remove the GPS with identical bytes and untouched sample tables`() {
        listOf("sei-h264-gps.mp4", "sei-mixed-sei.mp4", "sei-multichunk.mp4", "sei-stz2.mp4").forEach { name ->
            val input = SyntheticFixtures.bytes(name)

            val streaming = sanitizeStreaming(input)
            val seekable = sanitizeSeekable(input)

            assertArrayEquals(streaming, seekable, "$name: both routes must produce identical bytes")
            assertEquals(input.size, streaming.size, "$name: same-length zeroing keeps the file size")
            assertFalse(
                String(streaming, Charsets.ISO_8859_1).contains("GPGGA"),
                "$name: the GPS must be gone from the output",
            )
            listOf("stsz", "stz2", "stco", "co64").forEach { table ->
                assertEquals(
                    boxPayloads(input, table).map { it.toList() },
                    boxPayloads(streaming, table).map { it.toList() },
                    "$name: $table must be identical to the original",
                )
            }
        }
    }

    @Test
    fun `only the GPS payload inside mdat changes and pic_timing stays byte for byte`() {
        listOf("sei-h264-gps.mp4", "sei-mixed-sei.mp4").forEach { name ->
            val input = SyntheticFixtures.bytes(name)
            val output = sanitizeStreaming(input)
            val originalMdat = mdatPayload(input)
            val cleanMdat = mdatPayload(output)
            val message = gpsMessageIn(originalMdat)
            val expected =
                originalMdat.copyOf().apply {
                    for (at in message.payload) {
                        if ((this[at].toInt() and 0xFF) > 0x03) this[at] = 0x41
                    }
                }

            assertEquals(originalMdat.size, cleanMdat.size, "$name: mdat length must not change")
            assertArrayEquals(expected, cleanMdat, "$name: only the GPS payload may change")
        }
    }

    @Test
    fun `fragmented mdat before moof agrees between both routes`() {
        val moof = byteArrayOf(0, 0, 0, 8) + "moof".toByteArray(Charsets.US_ASCII)
        val input = SyntheticFixtures.bytes("sei-h264-gps.mp4") + moof

        val streaming = sanitizeStreaming(input)
        val seekable = sanitizeSeekable(input)

        assertArrayEquals(seekable, streaming, "fragmented mdat-before-moof must agree between routes")
    }

    @Test
    fun `a local video track with dref self-contained flag clear is still sanitized`() {
        val input = SyntheticFixtures.bytes("sei-h264-gps.mp4")
        val urlAt = indexOf(input, "url ".toByteArray(Charsets.US_ASCII))
        check(urlAt > 4) { "the fixture must carry a url data reference" }
        val modified = input.copyOf().apply { this[urlAt + 7] = 0 }

        val streaming = sanitizeStreaming(modified)
        val seekable = sanitizeSeekable(modified)

        assertArrayEquals(seekable, streaming)
        assertEquals(modified.size, streaming.size)
        assertFalse(String(streaming, Charsets.ISO_8859_1).contains("GPGGA"))
    }
}
