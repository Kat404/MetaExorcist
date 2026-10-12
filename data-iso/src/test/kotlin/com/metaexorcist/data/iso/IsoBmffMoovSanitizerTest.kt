package com.metaexorcist.data.iso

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
import java.io.File

/**
 * Tests for [IsoBmffMoovSanitizer], the pass that strips metadata boxes out of `moov` and zeroes the
 * timestamps that leak when and where a video was recorded.
 *
 * The fixtures were generated with `-bitexact`, which already leaves `creation_time` and
 * `modification_time` at zero, so they cannot show the zeroing take effect. The zeroing is proven
 * against hand-built header boxes with known timestamps; the fixtures prove the removal, against
 * real files this parser had never read before.
 */
class IsoBmffMoovSanitizerTest {
    private fun fixture(name: String): File = File("src/test/resources/generated", name)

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

    /** A box that declares `size == 0`, which by ISO definition absorbs everything after it. */
    private fun wireOfSizeZero(
        type: String,
        payload: ByteArray,
    ): ByteArray =
        Buffer()
            .writeInt(0)
            .write(type.toByteArray(Charsets.US_ASCII))
            .write(payload)
            .readByteArray()

    private fun concat(vararg parts: ByteArray): ByteArray =
        Buffer().apply { parts.forEach(::write) }.readByteArray()

    private fun be(
        value: Long,
        width: Int,
    ): ByteArray = ByteArray(width) { (value ushr ((width - 1 - it) * 8)).toByte() }

    private fun moovOf(vararg children: ByteArray): IsoBmffBox {
        val payload = concat(*children)
        return IsoBmffBox(size = (IsoBmffBox.HEADER_SIZE + payload.size).toLong(), type = "moov", payload = payload)
    }

    private fun childrenOf(box: IsoBmffBox): List<IsoBmffBox> = IsoBmffBoxSequence.readAll(Buffer().write(box.payload))

    /**
     * A `mvhd`, `tkhd` or `mdhd` payload carrying the same two recognizable timestamps in both
     * widths, followed by [tail] which must survive untouched.
     */
    private fun headerPayload(
        version: Int,
        tail: ByteArray,
    ): ByteArray {
        val width = if (version == 0) 4 else 8
        return concat(
            byteArrayOf(version.toByte(), 0, 0, 0),
            be(CREATION, width),
            be(MODIFICATION, width),
            tail,
        )
    }

    private fun containsType(
        box: IsoBmffBox,
        type: String,
    ): Boolean =
        childrenOf(box).any {
            it.type == type ||
                (it.type in IsoBmffTreeReader.CONTAINER_TYPES && containsType(it, type))
        }

    private fun moovOfFixture(name: String): Pair<IsoBmffBox, IsoBmffBox> {
        val file = fixture(name)
        assertTrue(file.isFile) { "Missing fixture ${file.path}. Generate it with ./tools/generate-fixtures.sh" }
        val top = IsoBmffBoxSequence.readAll(Buffer().write(file.readBytes()))
        val moov = top.single { it.type == "moov" }
        return moov to IsoBmffMoovSanitizer.sanitize(moov)
    }

    @Nested
    inner class Removal {
        @Test
        fun `drops meta and udta that sit directly in moov`() {
            val keep = wireOf("free", byteArrayOf(0x0A, 0x0B, 0x0C))

            val result =
                IsoBmffMoovSanitizer.sanitize(
                    moovOf(keep, wireOf("meta", byteArrayOf(0x11)), wireOf("udta", byteArrayOf(0x22))),
                )

            assertEquals(listOf("free"), childrenOf(result).map { it.type })
        }

        @Test
        fun `drops a udta nested inside a trak`() {
            val result =
                IsoBmffMoovSanitizer.sanitize(
                    moovOf(wireOf("trak", wireOf("udta", byteArrayOf(0x33)))),
                )

            val trak = childrenOf(result).single()
            assertEquals("trak", trak.type)
            assertEquals(emptyList<IsoBmffBox>(), childrenOf(trak))
        }

        @Test
        fun `recomputes the moov size and never grows it`() {
            val original = moovOf(wireOf("meta", ByteArray(40)), wireOf("udta", ByteArray(40)))

            val result = IsoBmffMoovSanitizer.sanitize(original)

            assertEquals((IsoBmffBox.HEADER_SIZE + result.payload.size).toLong(), result.size)
            assertTrue(result.size < original.size, "sanitizing must never make moov bigger")
        }

        @Test
        fun `leaves every surviving child byte identical`() {
            val payload = ByteArray(24) { (it and 0xFF).toByte() }

            val result = IsoBmffMoovSanitizer.sanitize(moovOf(wireOf("mdat", payload), wireOf("udta", byteArrayOf(0x44))))

            val survivor = childrenOf(result).single()
            assertEquals("mdat", survivor.type)
            assertArrayEquals(payload, survivor.payload)
        }

        @Test
        fun `rejects a child that declares size zero and would swallow its siblings`() {
            val swallowing =
                moovOf(
                    wireOfSizeZero("mdat", byteArrayOf(0x55)),
                    wireOf("udta", byteArrayOf(0x66)),
                )

            val failure = assertThrows<IsoBmffParseException> { IsoBmffMoovSanitizer.sanitize(swallowing) }

            assertTrue(failure.message.orEmpty().contains("mdat"), "the message must name the box at fault")
        }
    }

    @Nested
    inner class Timestamps {
        @ParameterizedTest(name = "{0} version 0")
        @ValueSource(strings = ["mvhd", "tkhd", "mdhd"])
        fun `zeroes both four-byte timestamps and leaves the rest alone`(type: String) {
            val tail = be(1000L, 4) + be(5000L, 4) + byteArrayOf(0x7F, 0x7E)

            val result =
                IsoBmffMoovSanitizer.sanitize(moovOf(wireOf(type, headerPayload(0, tail))))

            assertArrayEquals(
                concat(byteArrayOf(0, 0, 0, 0), ByteArray(8), tail),
                childrenOf(result).single().payload,
            )
        }

        @ParameterizedTest(name = "{0} version 1")
        @ValueSource(strings = ["mvhd", "tkhd", "mdhd"])
        fun `zeroes both eight-byte timestamps and leaves the rest alone`(type: String) {
            val tail = be(1000L, 4) + be(5000L, 8)

            val result =
                IsoBmffMoovSanitizer.sanitize(moovOf(wireOf(type, headerPayload(1, tail))))

            assertArrayEquals(
                concat(byteArrayOf(1, 0, 0, 0), ByteArray(16), tail),
                childrenOf(result).single().payload,
            )
        }

        @ParameterizedTest(name = "version {0}")
        @ValueSource(ints = [2, 3, 255])
        fun `rejects a version it cannot lay out`(version: Int) {
            val payload = byteArrayOf(version.toByte(), 0, 0, 0) + ByteArray(8)

            val failure =
                assertThrows<IsoBmffParseException> {
                    IsoBmffMoovSanitizer.sanitize(moovOf(wireOf("mvhd", payload)))
                }

            assertTrue(failure.message.orEmpty().contains("mvhd"), "the message must name the box at fault")
        }

        @Test
        fun `rejects a header payload too short for its declared version`() {
            val tooShort = IsoBmffBox(size = IsoBmffBox.HEADER_SIZE + 6L, type = "tkhd", payload = byteArrayOf(0, 0, 0, 0, 0, 0))

            val failure =
                assertThrows<IsoBmffParseException> {
                    IsoBmffMoovSanitizer.sanitize(moovOf(wireOf(tooShort.type, tooShort.payload)))
                }

            assertTrue(failure.message.orEmpty().contains("tkhd"), "the message must name the box at fault")
        }

        @Test
        fun `rejects an empty header payload`() {
            assertThrows<IsoBmffParseException> { IsoBmffMoovSanitizer.sanitize(moovOf(wireOf("mdhd"))) }
        }
    }

    @Nested
    inner class Fixtures {
        @Test
        fun `strips the metadata out of the real moov that carries GPS`() {
            val (original, result) = moovOfFixture("moov-metadata.mp4")

            assertTrue(containsType(original, "meta"), "the fixture must still contain moov/meta before sanitizing")
            assertTrue(containsType(original, "udta"), "the fixture must still contain moov/udta before sanitizing")

            assertFalse(containsType(result, "meta"), "moov/meta must be gone")
            assertFalse(containsType(result, "udta"), "moov/udta must be gone")
        }

        @Test
        fun `leaves no iTunes GPS key anywhere in the sanitized moov`() {
            val (_, result) = moovOfFixture("moov-metadata.mp4")

            val gpsKey = byteArrayOf(0xA9.toByte(), 0x78, 0x79, 0x7A) // "©xyz"

            assertFalse(
                indexOf(result.payload, gpsKey) >= 0,
                "the ©xyz GPS key is still present in the sanitized moov",
            )
        }

        @Test
        fun `keeps the movie timescale intact while removing the boxes`() {
            val (original, result) = moovOfFixture("moov-metadata.mp4")

            val before = childrenOf(original).single { it.type == "mvhd" }.payload
            val after = childrenOf(result).single { it.type == "mvhd" }.payload

            // Bytes 12..16 are the timescale of a version 0 mvhd, and this fixture measures 1000.
            assertArrayEquals(before.copyOfRange(12, 16), after.copyOfRange(12, 16))
            assertArrayEquals(byteArrayOf(0, 0, 3, 0xE8.toByte()), after.copyOfRange(12, 16))
            assertEquals(after.size, before.size, "zeroing timestamps must not resize a header box")
        }

        @Test
        fun `strips udta out of the real moov and makes the box smaller`() {
            val (original, result) = moovOfFixture("moov-after-mdat.mp4")

            assertTrue(containsType(original, "udta"))
            assertFalse(containsType(result, "udta"))
            assertEquals((IsoBmffBox.HEADER_SIZE + result.payload.size).toLong(), result.size)
            assertTrue(result.size < original.size)
        }
    }

    private companion object {
        /** Both header boxes carry these two so a zeroed field is recognizable by value, not by position. */
        const val CREATION = 0x11223344L
        const val MODIFICATION = 0x55667788L

        fun indexOf(
            haystack: ByteArray,
            needle: ByteArray,
        ): Int =
            (0..haystack.size - needle.size).firstOrNull { start ->
                needle.indices.all { haystack[start + it] == needle[it] }
            } ?: -1
    }
}