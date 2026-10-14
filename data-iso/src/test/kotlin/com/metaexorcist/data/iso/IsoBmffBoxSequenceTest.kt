package com.metaexorcist.data.iso

import okio.Buffer
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.io.File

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

    private fun fixture(name: String): File = File("src/test/resources/generated", name)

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
        @ValueSource(strings = ["moov-after-mdat.mp4", "moov-metadata.mp4", "sei-h264-gps.mp4"])
        fun `round trips a real fixture byte for byte`(name: String) {
            val file = fixture(name)
            assertTrue(file.isFile) { "Missing fixture ${file.path}. Generate it with ./tools/generate-fixtures.sh" }

            val original = file.readBytes()

            val boxes = IsoBmffBoxSequence.readAll(Buffer().write(original))

            val written = Buffer().apply { IsoBmffBoxSequence.writeAll(boxes, this) }.readByteArray()

            assertArrayEquals(original, written, "${file.name} did not survive the round trip")
        }

        @ParameterizedTest(name = "{0}")
        @ValueSource(strings = ["moov-after-mdat.mp4", "moov-metadata.mp4", "sei-h264-gps.mp4"])
        fun `parses the top level box order of a real fixture`(name: String) {
            val file = fixture(name)
            assertTrue(file.isFile) { "Missing fixture ${file.path}. Generate it with ./tools/generate-fixtures.sh" }
            val original = file.readBytes()

            val boxes = IsoBmffBoxSequence.readAll(Buffer().write(original))

            assertEquals("ftyp", boxes.first().type)
            assertTrue(
                boxes.indexOfFirst { it.type == "mdat" } < boxes.indexOfFirst { it.type == "moov" },
                "${file.name} should carry mdat before moov, got ${boxes.map { it.type }}",
            )

            // The type field of every box sits four bytes into it, so the parsed run must land on
            // the same offsets as the raw bytes do. In the generated fixtures that is 44 for `mdat`
            // and 3149 (or 3215) for `moov`.
            var offset = 0
            boxes.forEach { box ->
                val declared = box.largesize ?: box.size
                assertEquals(
                    box.type,
                    original.copyOfRange(offset + 4, offset + 8).toString(Charsets.ISO_8859_1),
                    "${file.name}: box at byte offset $offset is not where the raw bytes put it",
                )
                offset += declared.toInt()
            }
            assertEquals(original.size, offset, "${file.name} was not consumed entirely")
        }
    }
}
