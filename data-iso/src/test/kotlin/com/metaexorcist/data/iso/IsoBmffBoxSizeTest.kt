package com.metaexorcist.data.iso

import okio.Buffer
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Tests for the declared-size paths of [IsoBmffBox], closing findings R3-002 and R3-006 of the
 * native review: the KDoc promised two rejections and only one was exercised, and a `size` past the
 * end of the stream escaped as an opaque exception rather than the tagged failure the code builds
 * around it.
 */
class IsoBmffBoxSizeTest {
    /** A box header declaring [declaredSize], followed by [payload]. */
    private fun header(
        declaredSize: Long,
        type: String = "mdat",
    ): ByteArray =
        Buffer()
            .writeInt(declaredSize.toInt())
            .write(type.toByteArray(Charsets.ISO_8859_1))
            .readByteArray()

    @Test
    fun `rejects a box that declares more bytes than the stream holds`() {
        val lying = Buffer().write(header(4096)).write(ByteArray(8)).readByteArray()

        val failure = assertThrows(IsoBmffParseException::class.java) { IsoBmffBox.read(Buffer().write(lying)) }

        assertTrue(failure.message!!.contains("Truncated"), failure.message!!)
    }

    @Test
    fun `rejects a declared size whose payload does not fit in memory rather than overflowing`() {
        // R3-006. A `size` of 3 000 000 000 casts to a NEGATIVE Int, so the read is handed a negative
        // byte count and okio raises IllegalArgumentException — not EOFException — so the tagged
        // IsoBmffParseException never gets built and the caller sees an opaque failure instead.
        val oversized = Buffer().write(header(3_000_000_000L)).write(ByteArray(8)).readByteArray()

        val failure = assertThrows(IsoBmffParseException::class.java) { IsoBmffBox.read(Buffer().write(oversized)) }

        assertTrue(failure.message!!.contains("more than any reader holds"), failure.message!!)
    }

    @Test
    fun `rejects a 64-bit largesize that overflows an Int`() {
        val lying =
            Buffer()
                .writeInt(1)
                .write("mdat".toByteArray(Charsets.ISO_8859_1))
                .writeLong(Long.MAX_VALUE / 2)
                .write(ByteArray(8))
                .readByteArray()

        val failure = assertThrows(IsoBmffParseException::class.java) { IsoBmffBox.read(Buffer().write(lying)) }

        assertTrue(failure.message!!.contains("more than any reader holds"), failure.message!!)
    }

    @Test
    fun `rejects a payload larger than the in-memory limit before allocating it`() {
        val declared = MAX_IN_MEMORY_BOX_BYTES + IsoBmffBox.HEADER_SIZE + 1
        val bytes =
            Buffer()
                .writeInt(declared.toInt())
                .write("moov".toByteArray(Charsets.ISO_8859_1))
                .write(ByteArray(8))
                .readByteArray()

        val failure = assertThrows(IsoBmffParseException::class.java) { IsoBmffBox.read(Buffer().write(bytes)) }

        assertTrue(
            failure.message!!.contains("more than any reader holds"),
            "expected the in-memory cap refusal, got: ${failure.message}",
        )
    }

    @Test
    fun `rejects an unbounded box larger than the in-memory limit`() {
        val bytes =
            Buffer()
                .writeInt(0)
                .write("free".toByteArray(Charsets.ISO_8859_1))
                .write(ByteArray((MAX_IN_MEMORY_BOX_BYTES + 1).toInt()))
                .readByteArray()

        val failure = assertThrows(IsoBmffParseException::class.java) { IsoBmffBox.read(Buffer().write(bytes)) }

        assertTrue(
            failure.message!!.contains("more than any reader holds"),
            "expected the unbounded cap refusal, got: ${failure.message}",
        )
    }

    @Test
    fun `never lets an okio exception escape for a declared size it cannot honour`() {
        // The requirement is not one particular message. A size just past 2^31 still fits once the
        // header is subtracted, so that one is honestly a truncation; the ones past that are honestly
        // impossible. Both must arrive as an IsoBmffParseException naming the box, never as okio's
        // "byteCount: -1294967304".
        val sizes =
            listOf(
                2L * 1024 * 1024 * 1024, // past Int.MAX_VALUE even after the header
                0xFFFF_FFFFL, // the whole 32-bit space
                3_000_000_000L,
                2L * 1024 * 1024 * 1024 + 8L, // header-safe, payload-unsafe
            )

        sizes.forEach { declared ->
            val bytes = Buffer().write(header(declared)).write(ByteArray(8)).readByteArray()
            val failure = assertThrows(IsoBmffParseException::class.java) { IsoBmffBox.read(Buffer().write(bytes)) }
            assertTrue(failure.message!!.contains("mdat"), "declared=$declared got: ${failure.message}")
        }
    }
}
