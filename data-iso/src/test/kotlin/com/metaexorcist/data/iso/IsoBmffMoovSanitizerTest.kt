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

    private fun be32(value: Int): ByteArray =
        byteArrayOf(
            (value ushr 24).toByte(),
            (value ushr 16).toByte(),
            (value ushr 8).toByte(),
            value.toByte(),
        )

    /** Where the sample entries start inside an `stsd` payload: version/flags(4) + entry_count(4). */
    private fun be16(value: Int): ByteArray = byteArrayOf((value ushr 8).toByte(), value.toByte())

    /** The `compressorname` of the sample entry stored at [entryOffset] inside an `stsd` payload. */
    private fun compressorNameOf(
        stsd: IsoBmffBox,
        entryOffset: Int,
    ): ByteArray {
        val start = STSD_ENTRIES_OFFSET + entryOffset + 8 + COMPRESSOR_NAME_OFFSET
        return stsd.payload.copyOfRange(start, start + COMPRESSOR_NAME_LENGTH)
    }

    private fun findDeep(
        box: IsoBmffBox,
        type: String,
    ): IsoBmffBox? {
        val children = childrenOf(box)
        children.firstOrNull { it.type == type }?.let { return it }
        return children.firstNotNullOfOrNull {
            if (it.type in IsoBmffTreeReader.CONTAINER_TYPES) findDeep(it, type) else null
        }
    }

    /**
     * One ISO/IEC 14496-12 VisualSampleEntry, whose `compressorname` sits at payload offset 42 as a
     * fixed 32-byte Pascal string. That offset is verified against a real file, not assumed: the same
     * layout predicts width 160 and height 120 for the generated fixture, which `ffprobe` reports.
     */
    private fun visualSampleEntry(
        type: String,
        compressorName: String,
    ): ByteArray {
        val name = ByteArray(COMPRESSOR_NAME_LENGTH)
        val text = compressorName.toByteArray(Charsets.ISO_8859_1)
        name[0] = text.size.toByte()
        text.copyInto(name, 1)
        val payload =
            concat(
                ByteArray(6), // reserved[6]                     payload 0..5
                be16(1), // data_reference_index            payload 6..7
                ByteArray(16), // pre_defined, reserved, pre_defined[3]  payload 8..23
                be16(160),
                be16(120), // width, height                 payload 24..27
                ByteArray(8), // horiz, vert resolution     payload 28..35
                ByteArray(4), // reserved                   payload 36..39
                be16(1), // frame_count                    payload 40..41
                name, // compressorname[32]             payload 42..73
            )
        return concat(be32(8 + payload.size), type.toByteArray(Charsets.US_ASCII), payload)
    }

    /** An audio sample entry, whose payload has NO compressorname: blanking bytes 42..73 would corrupt it. */
    private fun audioSampleEntry(type: String): ByteArray {
        val payload =
            concat(
                ByteArray(8), // reserved[6] + data_reference_index(2)  payload 0..7
                be16(2), // channel count              payload 8..9
                be16(16), // sample size               payload 10..11
                be16(0),
                be16(0), // pre_defined, reserved      payload 12..15
                be32(0xAC440000.toInt()), // sample rate          payload 16..19
                ByteArray(64), // stands in for whatever extension boxes follow
            )
        return concat(be32(8 + payload.size), type.toByteArray(Charsets.US_ASCII), payload)
    }

    private fun moovWithStsd(vararg entries: ByteArray): IsoBmffBox {
        val stsd = wireOf("stsd", concat(byteArrayOf(0, 0, 0, 0), be32(entries.size), concat(*entries)))
        val trak = wireOf("trak", wireOf("mdia", wireOf("minf", wireOf("stbl", stsd))))
        return moovOf(wireOf("mvhd", ByteArray(20)), trak)
    }

    @Nested
    inner class EncoderNames {
        @Test
        fun `blanks the compressor name of a visual sample entry`() {
            val entry = visualSampleEntry("avc1", "Lavc libx264")

            val result = IsoBmffMoovSanitizer.sanitize(moovWithStsd(entry))

            val stsd = requireNotNull(findDeep(result, "stsd"))
            assertArrayEquals(
                ByteArray(COMPRESSOR_NAME_LENGTH),
                compressorNameOf(stsd, 0),
                "compressorname must be blanked to 32 zero bytes",
            )
        }

        @Test
        fun `leaves the rest of a visual sample entry byte identical`() {
            val entry = visualSampleEntry("hev1", "Lavc hevc")

            val result = IsoBmffMoovSanitizer.sanitize(moovWithStsd(entry))

            val stsd = requireNotNull(findDeep(result, "stsd"))
            assertArrayEquals(
                entry.copyOfRange(0, 8 + COMPRESSOR_NAME_OFFSET),
                stsd.payload.copyOfRange(STSD_ENTRIES_OFFSET, STSD_ENTRIES_OFFSET + 8 + COMPRESSOR_NAME_OFFSET),
                "the entry header and every field before compressorname must survive untouched",
            )
        }

        @Test
        fun `never touches an audio sample entry`() {
            val audio = audioSampleEntry("mp4a")

            val result = IsoBmffMoovSanitizer.sanitize(moovWithStsd(audio))

            val stsd = requireNotNull(findDeep(result, "stsd"))
            assertArrayEquals(audio, stsd.payload.copyOfRange(8, 8 + audio.size))
        }

        @Test
        fun `never touches a sample entry type it does not recognise`() {
            val unknown = visualSampleEntry("zzzz", "SomeVendorEncoder 2.1")

            val result = IsoBmffMoovSanitizer.sanitize(moovWithStsd(unknown))

            val stsd = requireNotNull(findDeep(result, "stsd"))
            assertArrayEquals(unknown, stsd.payload.copyOfRange(8, 8 + unknown.size))
        }

        @Test
        fun `blanks only the visual entry when a track carries several`() {
            val video = visualSampleEntry("avc1", "Lavc libx264")
            val audio = audioSampleEntry("mp4a")

            val result = IsoBmffMoovSanitizer.sanitize(moovWithStsd(video, audio))

            val stsd = requireNotNull(findDeep(result, "stsd"))
            val typeAt = STSD_ENTRIES_OFFSET + 4
            assertEquals("avc1", stsd.payload.copyOfRange(typeAt, typeAt + 4).toString(Charsets.ISO_8859_1))
            assertArrayEquals(ByteArray(COMPRESSOR_NAME_LENGTH), compressorNameOf(stsd, 0))
            val audioAt = STSD_ENTRIES_OFFSET + video.size
            assertArrayEquals(audio, stsd.payload.copyOfRange(audioAt, audioAt + audio.size))
        }

        @Test
        fun `survives a stsd whose entries do not add up`() {
            val stsd =
                wireOf("stsd", concat(byteArrayOf(0, 0, 0, 0), be32(2), visualSampleEntry("avc1", "Lavc libx264")))
            val trak = wireOf("trak", wireOf("mdia", wireOf("minf", wireOf("stbl", stsd))))

            val result = IsoBmffMoovSanitizer.sanitize(moovOf(wireOf("mvhd", ByteArray(20)), trak))

            val found = requireNotNull(findDeep(result, "stsd"))
            assertArrayEquals(
                ByteArray(COMPRESSOR_NAME_LENGTH),
                compressorNameOf(found, 0),
                "a truncated entry list must still blank the entry that is there",
            )
        }
    }

    private fun moovOfFixture(name: String): Pair<IsoBmffBox, IsoBmffBox> {
        val file = SyntheticFixtures.path(name)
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

            val result =
                IsoBmffMoovSanitizer.sanitize(moovOf(wireOf("mdat", payload), wireOf("udta", byteArrayOf(0x44))))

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
            val tooShort =
                IsoBmffBox(size = IsoBmffBox.HEADER_SIZE + 6L, type = "tkhd", payload = byteArrayOf(0, 0, 0, 0, 0, 0))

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
    inner class Depth {
        /**
         * A file that nests ten thousand containers deep.
         *
         * The tree reader has a depth cap and the sanitizer did not: it recursed on its own, with its
         * own `when` over the container types, and nothing stopped it. What escaped was a
         * `StackOverflowError` — an `Error`, not an exception — which the facade catches as
         * `Throwable` and reports as a *read* failure. A corrupt file that comes out as "I could not
         * read it" is the wrong answer twice over: it is not a read failure, and it is not something
         * the app can show a person.
         *
         * The bytes are built from the inside out, so the file is assembled in one pass instead of
         * ten thousand nested copies of everything below it.
         */
        private fun deeplyNested(
            levels: Int,
            type: String = "trak",
        ): ByteArray {
            val bytes = ByteArray(IsoBmffBox.HEADER_SIZE * levels)
            var inner = 0
            var at = bytes.size - IsoBmffBox.HEADER_SIZE
            while (at >= 0) {
                val size = IsoBmffBox.HEADER_SIZE + inner
                bytes[at] = (size ushr 24).toByte()
                bytes[at + 1] = (size ushr 16).toByte()
                bytes[at + 2] = (size ushr 8).toByte()
                bytes[at + 3] = size.toByte()
                type.toByteArray(Charsets.US_ASCII).copyInto(bytes, at + 4)
                inner = size
                at -= IsoBmffBox.HEADER_SIZE
            }
            return bytes
        }

        @Test
        fun `rejects a file nested ten thousand levels deep instead of taking the stack with it`() {
            val moov = moovOf(deeplyNested(10_000))

            val failure = assertThrows<IsoBmffParseException> { IsoBmffMoovSanitizer.sanitize(moov) }

            assertTrue(
                failure.message!!.contains(IsoBmffTreeReader.DEFAULT_MAX_DEPTH.toString()),
                "the message has to name the depth limit: ${failure.message}",
            )
        }

        /** The boundary case, which is legal: real files nest around half a dozen levels. */
        @Test
        fun `keeps accepting a file nested a handful of levels deep`() {
            val nested = deeplyNested(8)
            val moov = moovOf(nested)

            val sanitized = IsoBmffMoovSanitizer.sanitize(moov)

            assertEquals(moov.size, sanitized.size, "a legitimate nesting must survive untouched")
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

        /** Where the sample entries start inside an `stsd` payload: version/flags(4) + entry_count(4). */
        const val STSD_ENTRIES_OFFSET = 8

        /** `compressorname` sits at this offset in a VisualSampleEntry payload, verified against a real file. */
        const val COMPRESSOR_NAME_OFFSET = 42

        const val COMPRESSOR_NAME_LENGTH = 32

        fun indexOf(
            haystack: ByteArray,
            needle: ByteArray,
        ): Int =
            (0..haystack.size - needle.size).firstOrNull { start ->
                needle.indices.all { haystack[start + it] == needle[it] }
            } ?: -1
    }
}
