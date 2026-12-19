package com.metaexorcist.data.iso

import com.metaexorcist.testing.SyntheticFixtures
import okio.Buffer
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

/**
 * Wire-format tests for [IsoBmffBoxSequence], the flat run of boxes that fills a file or a
 * container payload.
 *
 * Two things are proven here. The first is byte-exact round-trip over a sequence: what the writer
 * emits for N boxes in a row is what the reader gives back, headers included. The second is the
 * cross-verification against the generated fixtures in `src/test/resources/generated/`, which until
 * now had only ever been checked with `exiftool` and `ffprobe` — never with this parser.
 */
class IsoBmffBoxSequenceTest {
    /** The bytes of one box, header included, written by hand so the input never comes from the code under test. */
    private fun wireOf(
        type: String,
        payload: ByteArray = ByteArray(0),
    ): ByteArray =
        Buffer()
            .writeInt(IsoBmffBox.HEADER_SIZE + payload.size)
            .write(type.toByteArray(Charsets.US_ASCII))
            .write(payload)
            .readByteArray()

    /**
     * The top-level boxes of the generated fixtures, at the offsets the files really have.
     *
     * Measured with `grep -abo` on the generated files and not with the parser under test: an
     * expectation that comes out of the code under test cannot catch that code being wrong.
     */
    private val topLevel =
        mapOf(
            "moov-after-mdat.mp4" to listOf("ftyp" to 0, "free" to 32, "mdat" to 40, "moov" to 3145),
            "moov-metadata.mp4" to listOf("ftyp" to 0, "free" to 32, "mdat" to 40, "moov" to 3145),
            "sei-h264-gps.mp4" to listOf("ftyp" to 0, "free" to 32, "mdat" to 40, "moov" to 3211),
            "sei-mixed-sei.mp4" to listOf("ftyp" to 0, "free" to 32, "mdat" to 40, "moov" to 3214),
            "sei-multichunk.mp4" to listOf("ftyp" to 0, "free" to 32, "mdat" to 40, "moov" to 3211),
            "sei-stz2.mp4" to listOf("ftyp" to 0, "free" to 32, "mdat" to 40, "moov" to 3211),
        )

    /** The 32-bit size a box header declares at [at], read by hand from the raw bytes. */
    private fun sizeAt(
        bytes: ByteArray,
        at: Int,
    ): Long = bytes.copyOfRange(at, at + 4).fold(0L) { acc, byte -> (acc shl 8) or (byte.toLong() and 0xFF) }

    @Nested
    inner class RoundTrip {
        @Test
        fun `round trips a flat run of boxes byte for byte`() {
            val original =
                Buffer()
                    .write(wireOf("ftyp", byteArrayOf(0x66, 0x74, 0x79, 0x70)))
                    .write(wireOf("free"))
                    .write(wireOf("mdat", ByteArray(24) { it.toByte() }))
                    .write(wireOf("moov", ByteArray(40) { (it * 2).toByte() }))
                    .readByteArray()

            val boxes = IsoBmffBoxSequence.readAll(Buffer().write(original))

            val written = Buffer().apply { IsoBmffBoxSequence.writeAll(boxes, this) }.readByteArray()

            assertArrayEquals(original, written)
            assertEquals(listOf("ftyp", "free", "mdat", "moov"), boxes.map { it.type })
        }

        @Test
        fun `reads nothing from an empty source and writes nothing for an empty list`() {
            val boxes = IsoBmffBoxSequence.readAll(Buffer())

            assertEquals(emptyList<IsoBmffBox>(), boxes)

            val written = Buffer().apply { IsoBmffBoxSequence.writeAll(boxes, this) }.readByteArray()

            assertEquals(0, written.size)
        }

        @Test
        fun `round trips a run ending in a size zero box`() {
            val tail = ByteArray(12) { (it and 0xFF).toByte() }
            val original =
                Buffer()
                    .write(wireOf("ftyp", byteArrayOf(0x66, 0x74, 0x79, 0x70)))
                    .writeInt(0)
                    .write("mdat".toByteArray(Charsets.US_ASCII))
                    .write(tail)
                    .readByteArray()

            val boxes = IsoBmffBoxSequence.readAll(Buffer().write(original))

            assertEquals(0L, boxes.last().size)
            assertArrayEquals(tail, boxes.last().payload)

            val written = Buffer().apply { IsoBmffBoxSequence.writeAll(boxes, this) }.readByteArray()

            assertArrayEquals(original, written)
        }

        @Test
        fun `propagates the parse error of a truncated trailing header`() {
            val truncated = Buffer().write(wireOf("free")).write(ByteArray(3)).readByteArray()

            val failure = assertThrows<IsoBmffParseException> { IsoBmffBoxSequence.readAll(Buffer().write(truncated)) }

            assertTrue(failure.message.orEmpty().isNotBlank(), "exception must explain what went wrong")
        }
    }

    @Nested
    inner class Fixtures {
        @ParameterizedTest(name = "{0}")
        @ValueSource(
            strings =
                [
                    "moov-after-mdat.mp4",
                    "moov-metadata.mp4",
                    "sei-h264-gps.mp4",
                    "sei-mixed-sei.mp4",
                    "sei-multichunk.mp4",
                    "sei-stz2.mp4",
                ],
        )
        fun `round trips a real fixture byte for byte`(name: String) {
            val file = SyntheticFixtures.path(name)
            assertTrue(file.isFile) { "Missing fixture ${file.path}. Generate it with ./tools/generate-fixtures.sh" }

            val original = file.readBytes()

            val boxes = IsoBmffBoxSequence.readAll(Buffer().write(original))

            val written = Buffer().apply { IsoBmffBoxSequence.writeAll(boxes, this) }.readByteArray()

            assertArrayEquals(original, written, "${file.name} did not survive the round trip")
        }

        @ParameterizedTest(name = "{0}")
        @ValueSource(
            strings =
                [
                    "moov-after-mdat.mp4",
                    "moov-metadata.mp4",
                    "sei-h264-gps.mp4",
                    "sei-mixed-sei.mp4",
                    "sei-multichunk.mp4",
                    "sei-stz2.mp4",
                ],
        )
        fun `parses the top level box order of a real fixture`(name: String) {
            val file = SyntheticFixtures.path(name)
            assertTrue(file.isFile) { "Missing fixture ${file.path}. Generate it with ./tools/generate-fixtures.sh" }
            val original = file.readBytes()

            val boxes = IsoBmffBoxSequence.readAll(Buffer().write(original))

            // The type field of every box sits four bytes into it, so the parsed run must land on
            // the same offsets as the raw bytes do. Those offsets are the ones the file really has,
            // measured with `grep -abo`: a walk that accumulated them out of the sizes the parser
            // hands back was checking the parser with the parser.
            val expected = topLevel.getValue(name)

            assertEquals(
                expected.map { it.first },
                boxes.map { it.type },
                "${file.name} must parse into the boxes the file has",
            )
            expected.forEach { (type, at) ->
                assertEquals(
                    type,
                    original.copyOfRange(at + 4, at + 8).toString(Charsets.ISO_8859_1),
                    "${file.name}: the box at byte offset $at is not the '$type' the raw bytes put there. " +
                        "If the fixture changed, this is toolchain drift, not a parser bug: the fixtures " +
                        "were made with ${SyntheticFixtures.toolchain()}. Regenerate them with that " +
                        "toolchain, or update the offsets this test pins.",
                )
            }
            // The last box reaches the end of the file, and its own size field says so.
            val (lastType, lastAt) = expected.last()
            assertEquals(
                original.size.toLong(),
                lastAt + sizeAt(original, lastAt),
                "${file.name}: the '$lastType' box must reach the end of the file",
            )
        }
    }
}
