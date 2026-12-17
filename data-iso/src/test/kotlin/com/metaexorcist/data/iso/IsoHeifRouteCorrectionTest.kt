package com.metaexorcist.data.iso

import okio.Buffer
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/** Route-level regressions for the ISO-1.7 correction batch: TOCTOU and top-level sizes. */
class IsoHeifRouteCorrectionTest {
    @Test
    fun `seekable HEIC refuses a meta that changes while copying`() {
        val input = HeifTestSupport.validHeic()
        val top = rawBoxes(input)
        val metaBox = top.single { it.type == "meta" }
        val mdatBox = top.single { it.type == "mdat" }
        val mutating =
            MutatingInput(
                bytes = input.copyOf(),
                triggerOffset = mdatBox.offset.toLong(),
                mutateIndex = metaBox.offset + metaBox.size - 1,
            )

        val failure =
            assertThrows<IsoBmffParseException> {
                IsoHeifFileSanitizer.sanitizeSeekableReporting(mutating, Buffer())
            }

        assertTrue(mutating.mutated, "the input change must have been triggered")
        assertTrue(failure.message!!.contains("changed"), failure.message)
    }

    @Test
    fun `size zero mdat is cleaned and preserved identically by both routes`() {
        val input = HeifTestSupport.validHeic()
        val mdat = rawBoxes(input).single { it.type == "mdat" }
        val zeroSizeMdat = input.copyOf().apply { fill(0, mdat.offset, mdat.offset + 4) }

        val output = HeifTestSupport.sanitizeBothRoutes(zeroSizeMdat)

        assertEquals(zeroSizeMdat.size, output.size)
        val outMdat = rawBoxes(output).single { it.type == "mdat" }
        assertEquals(0L, u32(output, outMdat.offset), "the genuine size-0 mdat header must be preserved")
        val mdatPayload = outMdat.payload(output)
        assertArrayEquals(
            HeifTestSupport.imageBytes,
            mdatPayload.copyOfRange(0, HeifTestSupport.imageBytes.size),
        )
        assertTrue(
            mdatPayload.copyOfRange(HeifTestSupport.imageBytes.size, mdatPayload.size).all { it == 0.toByte() },
            "metadata bytes inside the size-0 mdat must be zeroed",
        )
    }

    @Test
    fun `finite mdat that does not fit is refused by both routes`() {
        val input = HeifTestSupport.validHeic()
        val mdat = rawBoxes(input).single { it.type == "mdat" }
        val oversized =
            input.copyOf().apply {
                this[mdat.offset] = 0
                this[mdat.offset + 1] = 0
                this[mdat.offset + 2] = 0x10
                this[mdat.offset + 3] = 0
            }

        HeifTestSupport.assertRejectedBothRoutes(oversized, "Truncated")
    }

    @Test
    fun `largesize Long MAX_VALUE is refused by both routes`() {
        val badBox =
            Buffer()
                .writeInt(1)
                .write("mdat".toByteArray(Charsets.ISO_8859_1))
                .writeLong(Long.MAX_VALUE)
                .readByteArray()
        val input = HeicTestData.concat(HeifTestSupport.validHeic(), badBox)

        val streaming = assertThrows<IsoBmffParseException> { HeifTestSupport.sanitizeStreaming(input) }
        val seekable = assertThrows<IsoBmffParseException> { HeifTestSupport.sanitizeSeekable(input) }

        assertTrue(streaming.message!!.contains("Long.MAX_VALUE"), streaming.message)
        assertEquals(streaming.message, seekable.message, "both routes must refuse it the same way")
    }
}
