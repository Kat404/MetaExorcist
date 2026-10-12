package com.metaexorcist.data.iso

import okio.Buffer
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.io.File

/**
 * Tests for [IsoBmffFileSanitizer], the pass that turns a whole MP4 into a new MP4 with the same
 * geometry and none of its metadata.
 *
 * Everything below rests on one invariant: because the sanitized `moov` is padded back to the length
 * it had on arrival, every byte outside `moov` must land on exactly the offset it started at. That is
 * what keeps `stco` pointing at the same samples, and it is why a `moov` sitting *before* `mdat` is
 * exactly as safe as one sitting after it.
 */
class IsoBmffFileSanitizerTest {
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

    private fun concat(vararg parts: ByteArray): ByteArray =
        Buffer().apply { parts.forEach(::write) }.readByteArray()

    private fun sanitizeBytes(input: ByteArray): ByteArray =
        Buffer().apply { IsoBmffFileSanitizer.sanitize(Buffer().write(input), this) }.readByteArray()

    /** Byte offset at which the top-level box of [type] starts, found by walking real headers. */
    private fun offsetOf(
        bytes: ByteArray,
        type: String,
    ): Int {
        var offset = 0
        while (offset + IsoBmffBox.HEADER_SIZE <= bytes.size) {
            val declared = bytes.copyOfRange(offset, offset + 4).fold(0L) { acc, b -> (acc shl 8) or (b.toLong() and 0xFF) }
            val boxType = bytes.copyOfRange(offset + 4, offset + IsoBmffBox.HEADER_SIZE).toString(Charsets.ISO_8859_1)
            if (boxType == type) return offset
            offset += if (declared == 0L) bytes.size - offset else declared.toInt()
        }
        error("no top-level '$type' box found")
    }

    private fun topLevelTypes(bytes: ByteArray): List<String> {
        val types = mutableListOf<String>()
        var offset = 0
        while (offset + IsoBmffBox.HEADER_SIZE <= bytes.size) {
            val declared = bytes.copyOfRange(offset, offset + 4).fold(0L) { acc, b -> (acc shl 8) or (b.toLong() and 0xFF) }
            types.add(bytes.copyOfRange(offset + 4, offset + IsoBmffBox.HEADER_SIZE).toString(Charsets.ISO_8859_1))
            offset += if (declared == 0L) bytes.size - offset else declared.toInt()
        }
        return types
    }

    /** A `moov` carrying a `udta` of [udtaBytes], alongside a plain leaf so `moov` is not empty. */
    private fun moovWithUdta(udtaBytes: Int): ByteArray =
        wireOf("moov", concat(wireOf("mvhd", ByteArray(20)), wireOf("udta", ByteArray(udtaBytes) { 0x41 })))

    private fun containsType(
        box: IsoBmffBox,
        type: String,
    ): Boolean {
        val children = IsoBmffBoxSequence.readAll(Buffer().write(box.payload))
        return children.any {
            it.type == type || (it.type in IsoBmffTreeReader.CONTAINER_TYPES && containsType(it, type))
        }
    }

    private fun moovOf(bytes: ByteArray): IsoBmffBox =
        IsoBmffBoxSequence.readAll(Buffer().write(bytes)).single { it.type == "moov" }

    @Nested
    inner class Geometry {
        @Test
        fun `rewrites moov and leaves every other byte at the offset it started on`() {
            val ftyp = wireOf("ftyp", byteArrayOf(0x66, 0x74, 0x79, 0x70))
            val mdat = wireOf("mdat", ByteArray(64) { it.toByte() })
            val input = concat(ftyp, mdat, moovWithUdta(160))

            val output = sanitizeBytes(input)

            assertEquals(input.size, output.size, "the output file must be exactly as long as the input")
            val moovAt = offsetOf(input, "moov")
            assertArrayEquals(input.copyOfRange(0, moovAt), output.copyOfRange(0, moovAt), "everything before moov moved")
            assertFalse(containsType(moovOf(output), "udta"))
        }

        @Test
        fun `keeps mdat at its original offset even when moov comes first`() {
            val mdatPayload = ByteArray(512) { (it and 0xFF).toByte() }
            val input = concat(wireOf("ftyp", ByteArray(12)), moovWithUdta(160), wireOf("mdat", mdatPayload))

            val output = sanitizeBytes(input)

            assertEquals(input.size, output.size)
            val mdatAt = offsetOf(input, "mdat")
            assertEquals(mdatAt, offsetOf(output, "mdat"), "mdat must not move: that is what stco depends on")
            assertArrayEquals(mdatPayload, output.copyOfRange(mdatAt + IsoBmffBox.HEADER_SIZE, mdatAt + wireOf("mdat", mdatPayload).size))
        }

        @Test
        fun `copies an mdat larger than one buffer without losing a byte`() {
            // Comfortably more than the 64 KiB copy chunk, so the copy has to run several rounds.
            val mdatPayload = ByteArray(200_000) { (it and 0xFF).toByte() }
            val input = concat(wireOf("mdat", mdatPayload), moovWithUdta(160))

            val output = sanitizeBytes(input)

            assertEquals(input.size, output.size)
            val mdatAt = offsetOf(input, "mdat")
            assertArrayEquals(mdatPayload, output.copyOfRange(mdatAt + 8, mdatAt + 8 + mdatPayload.size))
        }

        @Test
        fun `copies a file byte for byte when it carries no moov`() {
            val input = concat(
                wireOf("ftyp", byteArrayOf(1, 2, 3)),
                wireOf("free", ByteArray(0)),
                wireOf("mdat", ByteArray(40) { it.toByte() }),
            )

            assertArrayEquals(input, sanitizeBytes(input))
        }

        @Test
        fun `stops at a size zero box that runs to the end of the file`() {
            val tail = ByteArray(96) { (it and 0xFF).toByte() }
            val extendsToEnd =
                concat(
                    Buffer().writeInt(0).write("mdat".toByteArray(Charsets.US_ASCII)).write(tail).readByteArray(),
                )
            val input = concat(wireOf("ftyp", ByteArray(12)), extendsToEnd)

            val output = sanitizeBytes(input)

            assertArrayEquals(input, output)
            assertEquals(listOf("ftyp", "mdat"), topLevelTypes(output))
        }

        @Test
        fun `rejects a file whose last box is cut short`() {
            val truncated = concat(wireOf("ftyp", ByteArray(12)), byteArrayOf(0, 0, 0, 40) + "mdat".toByteArray(Charsets.US_ASCII) + ByteArray(4))

            assertThrows<IsoBmffParseException> { sanitizeBytes(truncated) }
        }
    }

    @Nested
    inner class Fixtures {
        @Test
        fun `produces a file exactly as long as the one it read`() {
            listOf("moov-after-mdat.mp4", "moov-metadata.mp4").forEach { name ->
                val file = fixture(name)
                assertTrue(file.isFile) { "Missing fixture ${file.path}. Generate it with ./tools/generate-fixtures.sh" }
                val input = file.readBytes()

                val output = sanitizeBytes(input)

                assertEquals(input.size, output.size, "$name changed length")
            }
        }

        @Test
        fun `leaves every byte outside moov untouched`() {
            val input = fixture("moov-metadata.mp4").readBytes()

            val output = sanitizeBytes(input)

            val moovAt = offsetOf(input, "moov")
            val moovSize = offsetOf(input, "moov").let { start ->
                input.copyOfRange(start, start + 4).fold(0L) { acc, b -> (acc shl 8) or (b.toLong() and 0xFF) }.toInt()
            }
            assertArrayEquals(input.copyOfRange(0, moovAt), output.copyOfRange(0, moovAt), "bytes before moov changed")
            assertArrayEquals(
                input.copyOfRange(moovAt + moovSize, input.size),
                output.copyOfRange(moovAt + moovSize, output.size),
                "bytes after moov changed, which means mdat moved and stco now lies",
            )
        }

        @Test
        fun `leaves no GPS key anywhere in the sanitized file`() {
            val input = fixture("moov-metadata.mp4").readBytes()
            val gpsKey = byteArrayOf(0xA9.toByte(), 0x78, 0x79, 0x7A) // "©xyz"
            assertTrue(containsBytes(input, gpsKey), "the fixture must actually carry the GPS key")

            val output = sanitizeBytes(input)

            assertFalse(containsBytes(output, gpsKey), "the sanitized file still carries the ©xyz GPS key")
        }

        @Test
        fun `keeps stco byte identical and drops udta and its nested meta`() {
            val input = fixture("moov-after-mdat.mp4").readBytes()

            val output = sanitizeBytes(input)

            val before = moovOf(input)
            val after = moovOf(output)
            assertArrayEquals(findDeep(before, "stco")!!.payload, findDeep(after, "stco")!!.payload, "stco changed")
            assertFalse(containsType(after, "udta"), "udta survived")
            assertFalse(containsType(after, "meta"), "the meta nested inside udta survived")
            assertTrue(containsType(before, "udta"), "the fixture must carry udta before sanitizing")
        }

        private fun findDeep(
            box: IsoBmffBox,
            type: String,
        ): IsoBmffBox? {
            val children = IsoBmffBoxSequence.readAll(Buffer().write(box.payload))
            children.firstOrNull { it.type == type }?.let { return it }
            return children.firstNotNullOfOrNull {
                if (it.type in IsoBmffTreeReader.CONTAINER_TYPES) findDeep(it, type) else null
            }
        }

        private fun containsBytes(
            haystack: ByteArray,
            needle: ByteArray,
        ): Boolean =
            (0..haystack.size - needle.size).any { start ->
                needle.indices.all { haystack[start + it] == needle[it] }
            }
    }
}