package com.metaexorcist.data.iso

import okio.Buffer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/**
 * The tree reader and the `moov` sanitizer share one depth limit, so they must refuse exactly the
 * same files.
 *
 * A limit that only one of the two applies is a limit that does not exist: one pass says the file
 * is fine and the other says it is broken, and the answer the user gets depends on which pass ran
 * first.
 */
class IsoBmffDepthAgreementTest {
    /** A chain of [levels] nested `trak` containers, innermost last. */
    private fun chain(levels: Int): ByteArray {
        val bytes = ByteArray(IsoBmffBox.HEADER_SIZE * levels)
        var inner = 0
        var at = bytes.size - IsoBmffBox.HEADER_SIZE
        while (at >= 0) {
            val size = IsoBmffBox.HEADER_SIZE + inner
            bytes[at] = (size ushr 24).toByte()
            bytes[at + 1] = (size ushr 16).toByte()
            bytes[at + 2] = (size ushr 8).toByte()
            bytes[at + 3] = size.toByte()
            "trak".toByteArray(Charsets.US_ASCII).copyInto(bytes, at + 4)
            inner = size
            at -= IsoBmffBox.HEADER_SIZE
        }
        return bytes
    }

    /** A whole file: a top level `moov` whose payload is [payload]. */
    private fun fileWithMoov(payload: ByteArray): ByteArray {
        val size = IsoBmffBox.HEADER_SIZE + payload.size
        return Buffer().writeInt(size).write("moov".toByteArray(Charsets.US_ASCII)).write(payload).readByteArray()
    }

    private fun moovOf(bytes: ByteArray): IsoBmffBox =
        IsoBmffBoxSequence.readAll(Buffer().write(bytes)).single { it.type == "moov" }

    private fun readerRefuses(file: ByteArray): Boolean =
        try {
            val walk = IsoBmffTreeReader(Buffer().write(file)).walk()
            while (walk.hasNext()) walk.next()
            false
        } catch (_: IsoBmffParseException) {
            true
        }

    private fun sanitizerRefuses(file: ByteArray): Boolean =
        try {
            IsoBmffMoovSanitizer.sanitize(moovOf(file))
            false
        } catch (_: IsoBmffParseException) {
            true
        }

    /**
     * The reader counts the depth of the box it has just read; the sanitizer counts the depth of
     * the children it is about to read. The two must land on the same level.
     *
     * Mutant: checking the limit before descending into a container instead of before reading a
     * box. A container that sits exactly at the limit and has no children was refused by the
     * sanitizer and accepted by the reader.
     */
    @Test
    fun `the reader and the sanitizer refuse exactly the same depth`() {
        for (levels in 28..36) {
            val file = fileWithMoov(chain(levels))

            assertEquals(
                readerRefuses(file),
                sanitizerRefuses(file),
                "at $levels levels the reader and the sanitizer must agree",
            )
        }
    }

    /** A file that nests ten thousand levels deep is refused, and nothing reaches the sink. */
    @Test
    fun `refuses a file nested ten thousand levels deep and writes nothing`() {
        val file = fileWithMoov(chain(10_000))
        val output = Buffer()

        val failure =
            assertThrows<IsoBmffParseException> {
                IsoBmffFileSanitizer.sanitize(Buffer().write(file), output)
            }

        assertTrue(
            failure.message!!.contains(IsoBmffTreeReader.DEFAULT_MAX_DEPTH.toString()),
            "the message has to name the depth limit: ${failure.message}",
        )
        assertEquals(0, output.size, "nothing may reach the sink when the file is refused")
    }

    /** Real files nest around half a dozen levels; that has to keep working. */
    @Test
    fun `keeps a legitimate nesting of eight levels with the same size`() {
        val file = fileWithMoov(chain(8))

        val output = Buffer()
        IsoBmffFileSanitizer.sanitize(Buffer().write(file), output)

        assertEquals(file.size.toLong(), output.size, "a legitimate nesting must keep its size")
    }
}
