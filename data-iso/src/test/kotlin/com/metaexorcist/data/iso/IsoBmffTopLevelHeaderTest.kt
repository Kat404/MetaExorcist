package com.metaexorcist.data.iso

import okio.Buffer
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/**
 * The header of a top-level box is read through [IsoBmffHeader], the same reader every other path
 * uses, and a box that cannot hold the header it declares is refused before a single byte reaches
 * the sink.
 *
 * Each test here names the mutant it catches.
 */
class IsoBmffTopLevelHeaderTest {
    private fun sanitizeBytes(input: ByteArray): ByteArray =
        Buffer().apply { IsoBmffFileSanitizer.sanitize(Buffer().write(input), this) }.readByteArray()

    private fun concat(vararg parts: ByteArray): ByteArray =
        Buffer().apply { parts.forEach(::write) }.readByteArray()

    /**
     * A `largesize` box at the very end of the file.
     *
     * Mutant: reading the header in two requests instead of one. The second read started eight
     * bytes late, so the `largesize` field was read from the wrong offset and the peek ran out.
     */
    @Test
    fun `keeps a largesize box that ends the file`() {
        val input =
            concat(
                byteArrayOf(0, 0, 0, 1),
                "mdat".toByteArray(Charsets.US_ASCII),
                byteArrayOf(0, 0, 0, 0, 0, 0, 0, 16),
            )

        assertArrayEquals(input, sanitizeBytes(input))
    }

    /** The same box with a body, so the copy has to move real bytes and not only a header. */
    @Test
    fun `keeps a largesize box with a body that ends the file`() {
        val input =
            concat(
                byteArrayOf(0, 0, 0, 1),
                "mdat".toByteArray(Charsets.US_ASCII),
                byteArrayOf(0, 0, 0, 0, 0, 0, 0, 24),
                ByteArray(8) { (it + 1).toByte() },
            )

        assertArrayEquals(input, sanitizeBytes(input))
    }

    /**
     * A `uuid` box spends sixteen bytes on its extended type, so its header is twenty-four bytes
     * and a declared size below that cannot hold it. Now that top-level `uuid` is metadata (XMP),
     * the sanitizer reads that header and replaces the whole box with a same-length zeroed `free`.
     *
     * Mutant: reading the size field and the type by hand instead of through [IsoBmffHeader].
     */
    @Test
    fun `rewrites a uuid box with its extended type to a same-length zeroed free`() {
        val input =
            concat(
                byteArrayOf(0, 0, 0, 24),
                "uuid".toByteArray(Charsets.US_ASCII),
                ByteArray(16) { it.toByte() },
            )
        val expected =
            concat(
                byteArrayOf(0, 0, 0, 24),
                "free".toByteArray(Charsets.US_ASCII),
                ByteArray(16),
            )

        assertArrayEquals(expected, sanitizeBytes(input))
    }

    /**
     * A box that declares less than its own header could never contain it.
     *
     * Mutant: taking the declared size at face value. The box used to be copied as four bytes and
     * everything after it slid backwards, with no error at all.
     */
    @Test
    fun `refuses a top level box smaller than its header and writes nothing`() {
        for (size in 2..7) {
            val input =
                concat(
                    byteArrayOf(0, 0, 0, size.toByte()),
                    "ftyp".toByteArray(Charsets.US_ASCII),
                    ByteArray(8),
                )
            val output = Buffer()

            val failure =
                assertThrows<IsoBmffParseException>("a box of $size bytes must be refused") {
                    IsoBmffFileSanitizer.sanitize(Buffer().write(input), output)
                }

            assertTrue(failure.message!!.contains("ftyp"), failure.message!!)
            assertEquals(0, output.size, "no byte may reach the sink when the header is impossible")
        }
    }

    /**
     * `size == 1` defers the real length to a 64-bit `largesize` eight bytes further on, so a
     * `largesize` below sixteen cannot hold the header that declares it. Zero is below sixteen:
     * the form that means "runs to the end of the file" is the 32-bit `size == 0`, not a
     * `largesize` of zero.
     *
     * Mutant: treating a declared size of zero as "runs to the end" whatever form the size field
     * took. A box like this used to be copied verbatim to the end of the file, metadata and all.
     */
    @Test
    fun `refuses a largesize below sixteen and writes nothing`() {
        for (large in 0L until 16L) {
            val input =
                concat(
                    byteArrayOf(0, 0, 0, 1),
                    "mdat".toByteArray(Charsets.US_ASCII),
                    byteArrayOf(
                        (large ushr 56).toByte(),
                        (large ushr 48).toByte(),
                        (large ushr 40).toByte(),
                        (large ushr 32).toByte(),
                        (large ushr 24).toByte(),
                        (large ushr 16).toByte(),
                        (large ushr 8).toByte(),
                        large.toByte(),
                    ),
                )
            val output = Buffer()

            val failure =
                assertThrows<IsoBmffParseException>("a largesize of $large must be refused") {
                    IsoBmffFileSanitizer.sanitize(Buffer().write(input), output)
                }

            assertTrue(failure.message!!.contains("mdat"), failure.message!!)
            assertEquals(0, output.size, "no byte may reach the sink when the header is impossible")
        }
    }

    /**
     * A top-level `moov` that declares `size == 0` runs to the end of the file, and that length
     * cannot be kept when sanitizing shrinks it.
     *
     * Mutant: copying the box verbatim instead of rewriting it. The file used to come out
     * byte-for-byte identical, metadata and all, and the tool reported it as sanitized — the one
     * outcome this whole class exists to prevent.
     */
    @Test
    fun `refuses a top level moov that runs to the end of the file`() {
        val input =
            concat(
                byteArrayOf(0, 0, 0, 0),
                "moov".toByteArray(Charsets.US_ASCII),
                ByteArray(40) { it.toByte() },
            )
        val output = Buffer()

        val failure =
            assertThrows<IsoBmffParseException> {
                IsoBmffFileSanitizer.sanitize(Buffer().write(input), output)
            }

        assertTrue(failure.message!!.contains("moov"), failure.message!!)
        assertEquals(0, output.size, "no byte may reach the sink when the file is refused")
    }

    /** The legal form that really does mean "runs to the end of the file". */
    @Test
    fun `keeps a size zero box running to the end of the file`() {
        val input =
            concat(
                byteArrayOf(0, 0, 0, 0),
                "mdat".toByteArray(Charsets.US_ASCII),
                ByteArray(40) { it.toByte() },
            )

        assertArrayEquals(input, sanitizeBytes(input))
    }
}
