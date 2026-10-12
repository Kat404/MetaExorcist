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

/**
 * Wire-format tests for [IsoBmffBox] per ISO/IEC 14496-12 section 4.2.
 *
 * The headline invariant is byte-exact round-trip (verification V3): what the writer puts on the
 * wire is what the reader reads back, header included. Everything else is a form of the same
 * invariant or a rejection of malformed input.
 */
class IsoBmffBoxTest {
    private fun wireOf(
        size: Int,
        type: String,
        payload: ByteArray = ByteArray(0),
    ): ByteArray =
        Buffer()
            .writeInt(size)
            .write(type.toByteArray(Charsets.US_ASCII))
            .write(payload)
            .readByteArray()

    private val samplePayload =
        byteArrayOf(
            0x00,
            0x17,
            0x00,
            0x00,
            0x00,
            0x01,
            0x6D,
            0x64,
            0x61,
            0x74,
            0x61,
            0x61,
            0x74,
            0x7F,
            0x80.toByte(),
            0xFF.toByte(),
        )

    private val extendedType = ByteArray(16) { it.toByte() }

    @Nested
    inner class RoundTrip {
        @Test
        fun `serializes and parses a box byte for byte`() {
            val type = "moov"
            val declaredSize = 8L + samplePayload.size
            val original = IsoBmffBox(size = declaredSize, type = type, payload = samplePayload)

            val wire = Buffer()
            IsoBmffBox.write(original, wire)
            val wireBytes = wire.readByteArray()

            assertArrayEquals(wireOf(declaredSize.toInt(), type, samplePayload), wireBytes)

            val parsed = IsoBmffBox.read(Buffer().write(wireBytes))
            assertEquals(type, parsed.type)
            assertEquals(declaredSize, parsed.size)
            assertArrayEquals(samplePayload, parsed.payload)
        }

        @Test
        fun `round trips the 64-bit largesize form`() {
            val totalSize = 16L + samplePayload.size
            val original = IsoBmffBox(size = 1L, type = "mdat", largesize = totalSize, payload = samplePayload)

            val wire = Buffer()
            IsoBmffBox.write(original, wire)

            val expected =
                Buffer()
                    .writeInt(1)
                    .write("mdat".toByteArray(Charsets.US_ASCII))
                    .writeLong(totalSize)
                    .write(samplePayload)
                    .readByteArray()
            assertArrayEquals(expected, wire.readByteArray())

            val parsed = IsoBmffBox.read(Buffer().write(expected))
            assertEquals(1L, parsed.size)
            assertEquals(totalSize, parsed.largesize)
            assertEquals("mdat", parsed.type)
            assertArrayEquals(samplePayload, parsed.payload)
        }

        @Test
        fun `round trips the size zero form that extends to the end of the container`() {
            val original = IsoBmffBox(size = 0L, type = "mdat", payload = samplePayload)

            val wire = Buffer()
            IsoBmffBox.write(original, wire)
            val wireBytes = wire.readByteArray()

            assertArrayEquals(wireOf(0, "mdat", samplePayload), wireBytes)

            val parsed = IsoBmffBox.read(Buffer().write(wireBytes))
            assertEquals(0L, parsed.size)
            assertEquals("mdat", parsed.type)
            assertArrayEquals(samplePayload, parsed.payload)
        }

        @Test
        fun `round trips the uuid variant with a 16-byte extended user type`() {
            val totalSize = 24L + samplePayload.size
            val original =
                IsoBmffBox(
                    size = totalSize,
                    type = "uuid",
                    extendedType = extendedType,
                    payload = samplePayload,
                )

            val wire = Buffer()
            IsoBmffBox.write(original, wire)

            val expected =
                Buffer()
                    .writeInt(totalSize.toInt())
                    .write("uuid".toByteArray(Charsets.US_ASCII))
                    .write(extendedType)
                    .write(samplePayload)
                    .readByteArray()
            assertArrayEquals(expected, wire.readByteArray())

            val parsed = IsoBmffBox.read(Buffer().write(expected))
            assertEquals("uuid", parsed.type)
            assertEquals(totalSize, parsed.size)
            assertArrayEquals(extendedType, parsed.extendedType)
            assertArrayEquals(samplePayload, parsed.payload)
        }

        @Test
        fun `round trips a box with an empty payload`() {
            val original = IsoBmffBox(size = 8L, type = "free")

            val wire = Buffer()
            IsoBmffBox.write(original, wire)

            assertArrayEquals(wireOf(8, "free"), wire.readByteArray())

            val parsed = IsoBmffBox.read(Buffer().write(wireOf(8, "free")))
            assertEquals("free", parsed.type)
            assertEquals(8L, parsed.size)
            assertEquals(0, parsed.payload.size)
        }

        @Test
        fun `round trips a copyright-prefixed ilst type`() {
            val ilstType = "©nam"
            val original = IsoBmffBox(size = 8L, type = ilstType)

            val wire = Buffer()
            IsoBmffBox.write(original, wire)
            val wireBytes = wire.readByteArray()

            assertArrayEquals(
                byteArrayOf(0xA9.toByte(), 0x6E, 0x61, 0x6D),
                wireBytes.copyOfRange(4, 8),
            )

            assertEquals(ilstType, IsoBmffBox.read(Buffer().write(wireBytes)).type)
        }

        @ParameterizedTest(name = "payload of {0} bytes")
        @ValueSource(ints = [0, 1, 15, 16, 255, 4096])
        fun `round trips payloads of any size`(payloadSize: Int) {
            val payload = ByteArray(payloadSize) { (it and 0xFF).toByte() }
            val original = IsoBmffBox(size = 8L + payloadSize, type = "mdat", payload = payload)

            val wire = Buffer()
            IsoBmffBox.write(original, wire)
            val parsed = IsoBmffBox.read(wire)

            assertEquals(8L + payloadSize, parsed.size)
            assertArrayEquals(payload, parsed.payload)
        }
    }

    @Nested
    inner class MalformedInput {
        @ParameterizedTest(name = "header truncated to {0} bytes")
        @ValueSource(ints = [0, 1, 3, 4, 7])
        fun `rejects a truncated header`(headerLength: Int) {
            val truncated = Buffer().write(wireOf(24, "moov", byteArrayOf(0x00)).copyOf(headerLength))

            val failure = assertThrows<IsoBmffParseException> { IsoBmffBox.read(truncated) }

            assertTrue(failure.message.orEmpty().isNotBlank(), "exception must explain what went wrong")
        }

        @Test
        fun `rejects a payload shorter than the declared size`() {
            val short =
                Buffer()
                    .writeInt(24)
                    .write("moov".toByteArray(Charsets.US_ASCII))
                    .write(byteArrayOf(0x01, 0x02, 0x03))

            val failure = assertThrows<IsoBmffParseException> { IsoBmffBox.read(short) }

            assertTrue(failure.message.orEmpty().isNotBlank(), "exception must explain what went wrong")
        }

        @ParameterizedTest(name = "declared size {0} smaller than the header")
        @ValueSource(ints = [1, 4, 7])
        fun `rejects a declared size smaller than the header`(declaredSize: Int) {
            val bogus =
                Buffer()
                    .writeInt(declaredSize)
                    .write("moov".toByteArray(Charsets.US_ASCII))

            assertThrows<IsoBmffParseException> { IsoBmffBox.read(bogus) }
        }
    }
}
