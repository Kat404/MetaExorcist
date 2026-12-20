package com.metaexorcist.data.iso

import com.metaexorcist.testing.SyntheticFixtures
import okio.Buffer
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

/**
 * Tests for [IsoBmffMoovPadder], the pass that puts the bytes `IsoBmffMoovSanitizer` removed back as
 * a `free` box so the file keeps its geometry.
 *
 * Removing boxes from `moov` makes it smaller, and a smaller `moov` slides every byte after it. The
 * `stco` table inside `moov` holds absolute file offsets, so those slides would point the samples at
 * the wrong bytes, silently. Restoring the original size is what keeps the output playable, and it is
 * the whole subject here: the sanitizer decides *what* to change, the padder makes that change
 * affordable.
 */
class IsoBmffMoovPadderTest {
    /** One box's bytes, header included, written by hand so the input never comes from the code under test. */
    private fun wireOf(
        type: String,
        payload: ByteArray = ByteArray(0),
    ): ByteArray =
        Buffer()
            .writeInt(IsoBmffBox.HEADER_SIZE + payload.size)
            .write(type.toByteArray(Charsets.US_ASCII))
            .write(payload)
            .readByteArray()

    private fun concat(vararg parts: ByteArray): ByteArray =
        Buffer().apply { parts.forEach(::write) }.readByteArray()

    private fun moovOf(vararg children: ByteArray): IsoBmffBox {
        val payload = concat(*children)
        return IsoBmffBox(size = (IsoBmffBox.HEADER_SIZE + payload.size).toLong(), type = "moov", payload = payload)
    }

    private fun childrenOf(box: IsoBmffBox): List<IsoBmffBox> = IsoBmffBoxSequence.readAll(Buffer().write(box.payload))

    private fun containsType(
        box: IsoBmffBox,
        type: String,
    ): Boolean =
        childrenOf(box).any {
            it.type == type || (it.type in IsoBmffTreeReader.CONTAINER_TYPES && containsType(it, type))
        }

    /** The first box of [type] at any depth, which is how a chunk offset table is reached in a real file. */
    private fun find(
        box: IsoBmffBox,
        type: String,
    ): IsoBmffBox? {
        val children = childrenOf(box)
        children.firstOrNull { it.type == type }?.let { return it }
        return children.firstNotNullOfOrNull { child ->
            if (child.type in IsoBmffTreeReader.CONTAINER_TYPES) find(child, type) else null
        }
    }

    private fun moovOfFixture(name: String): Pair<IsoBmffBox, IsoBmffBox> {
        val file = SyntheticFixtures.path(name)
        assertTrue(file.isFile) { "Missing fixture ${file.path}. Generate it with ./tools/generate-fixtures.sh" }
        val moov = IsoBmffBoxSequence.readAll(Buffer().write(file.readBytes())).single { it.type == "moov" }
        return moov to IsoBmffMoovSanitizer.sanitize(moov)
    }

    @Nested
    inner class Padding {
        @Test
        fun `leaves the box alone when nothing was removed`() {
            val original = moovOf(wireOf("mvhd", ByteArray(20)), wireOf("trak", ByteArray(40)))
            val untouched = moovOf(wireOf("mvhd", ByteArray(20)), wireOf("trak", ByteArray(40)))

            val result = IsoBmffMoovPadder.pad(original, untouched)

            assertEquals(original.size, result.size)
            assertEquals(listOf("mvhd", "trak"), childrenOf(result).map { it.type })
        }

        @Test
        fun `restores the original size with a single free box at the end`() {
            val keep = wireOf("mvhd", ByteArray(20))
            val removed = ByteArray(160) { (it and 0xFF).toByte() }
            val original = moovOf(keep, wireOf("udta", removed))
            val sanitized = moovOf(keep)

            val result = IsoBmffMoovPadder.pad(original, sanitized)

            assertEquals(original.size, result.size, "moov must end up exactly as long as it started")
            val children = childrenOf(result)
            assertEquals(listOf("mvhd", "free"), children.map { it.type })
            assertEquals(168L, children.last().size, "168 bytes went missing, so the free box must carry all 168")
            assertEquals(160, children.last().payload.size, "8 of those bytes are the free box's own header")
        }

        @Test
        fun `preserves a legal 64-bit largesize moov while padding`() {
            val keep = wireOf("mvhd", ByteArray(20))
            val originalPayload = concat(keep, wireOf("udta", ByteArray(40)))
            val original =
                IsoBmffBox(size = 1, type = "moov", largesize = 16L + originalPayload.size, payload = originalPayload)
            val sanitizedPayload = keep
            val sanitized =
                IsoBmffBox(size = 1, type = "moov", largesize = 16L + sanitizedPayload.size, payload = sanitizedPayload)

            val result = IsoBmffMoovPadder.pad(original, sanitized)

            assertEquals(1L, result.size, "the largesize marker form must survive")
            assertEquals(original.largesize, result.largesize)
            assertEquals(listOf("mvhd", "free"), childrenOf(result).map { it.type })
        }

        @Test
        fun `emits an empty free box when the deficit is exactly its own header`() {
            val keep = wireOf("mvhd", ByteArray(20))
            val original = moovOf(keep, wireOf("udta", ByteArray(0)))
            val sanitized = moovOf(keep)

            val result = IsoBmffMoovPadder.pad(original, sanitized)

            assertEquals(original.size, result.size)
            val free = childrenOf(result).last()
            assertEquals("free", free.type)
            assertEquals(IsoBmffBox.HEADER_SIZE.toLong(), free.size)
            assertEquals(0, free.payload.size)
        }

        @ParameterizedTest(name = "deficit of {0} bytes")
        @ValueSource(ints = [1, 2, 5, 7])
        fun `refuses a deficit too small to hold a free box header`(deficit: Int) {
            val keep = wireOf("mvhd", ByteArray(20))
            val sanitized = moovOf(keep)
            val original =
                IsoBmffBox(
                    size = sanitized.size + deficit,
                    type = "moov",
                    payload = concat(keep, ByteArray(deficit)),
                )

            val failure = assertThrows<IsoBmffParseException> { IsoBmffMoovPadder.pad(original, sanitized) }

            assertTrue(failure.message.orEmpty().isNotBlank(), "the message must explain the refusal")
        }

        @Test
        fun `refuses a sanitized box that ended up longer than the original`() {
            val original = moovOf(wireOf("mvhd", ByteArray(20)))
            val grew = moovOf(wireOf("mvhd", ByteArray(60)))

            assertThrows<IsoBmffParseException> { IsoBmffMoovPadder.pad(original, grew) }
        }

        @Test
        fun `rejects a box that is not moov`() {
            val ftyp = IsoBmffBox(size = 16L, type = "ftyp", payload = ByteArray(8))

            assertThrows<IllegalArgumentException> { IsoBmffMoovPadder.pad(ftyp, ftyp) }
            assertThrows<IllegalArgumentException> {
                IsoBmffMoovPadder.pad(moovOf(wireOf("mvhd")), ftyp)
            }
        }
    }

    @Nested
    inner class ChunkOffsets {
        @Test
        fun `keeps the stco payload byte identical on the real fixture`() {
            val (original, sanitized) = moovOfFixture("moov-after-mdat.mp4")

            val padded = IsoBmffMoovPadder.pad(original, sanitized)

            val before = requireNotNull(find(original, "stco")) { "the fixture must carry a chunk offset table" }
            val after = requireNotNull(find(padded, "stco")) { "padding must not lose the chunk offset table" }
            assertArrayEquals(
                before.payload,
                after.payload,
                "stco changed, so every sample would be read from the wrong byte",
            )
            assertEquals(before.size, after.size)
        }

        @Test
        fun `restores the byte count moov had before sanitizing`() {
            val (original, sanitized) = moovOfFixture("moov-after-mdat.mp4")

            val padded = IsoBmffMoovPadder.pad(original, sanitized)

            assertEquals(original.size, padded.size)
            assertEquals(original.payload.size, padded.payload.size)
            assertTrue(sanitized.size < original.size, "the fixture must actually lose bytes to be worth padding")
        }

        @Test
        fun `still strips udta and its nested meta after padding`() {
            val (original, sanitized) = moovOfFixture("moov-after-mdat.mp4")
            assertTrue(containsType(original, "udta"), "the fixture must contain moov/udta before sanitizing")
            assertTrue(containsType(original, "meta"), "the fixture nests a meta inside udta")

            val padded = IsoBmffMoovPadder.pad(original, sanitized)

            assertFalse(containsType(padded, "udta"), "padding must not put the removed boxes back")
            assertFalse(containsType(padded, "meta"), "padding must not resurrect the nested meta either")
        }

        @Test
        fun `survives a full read of the padded moov`() {
            val (original, sanitized) = moovOfFixture("moov-after-mdat.mp4")

            val padded = IsoBmffMoovPadder.pad(original, sanitized)

            // A padded moov has to parse as an ordinary box sequence, header and all.
            val reparsed = IsoBmffBoxSequence.readAll(Buffer().write(padded.payload))
            assertTrue(reparsed.isNotEmpty())
            assertEquals(reparsed.size, childrenOf(padded).size)
            assertEquals(original.headerSize, padded.headerSize)
        }
    }
}
