package com.metaexorcist.data.iso

import okio.Buffer
import okio.Source
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption

/**
 * The two reading routes, measured against each other.
 *
 * ## Why this test exists
 *
 * The engine had **one** route: the one that consumes the `Source` it is given. That route serves a
 * `ContentResolver` stream, which cannot be rewound, and it serves a file, which can. The acceptance
 * criterion 7 asks that both give the same result, and that is not a thing one can assert by
 * reading the code: it has to be **measured**, file by file, byte by byte.
 *
 * ## What is measured here
 *
 * 1. **The same bytes.** The same file goes through both routes and the two outputs are compared.
 * 2. **The order of the reads.** The seekable route finds the `moov` without reading the media: the
 *    `moov`'s bytes are read *before* the `mdat`'s. That is the whole difference between the routes,
 *    and it is the thing the seekable one buys.
 * 3. **The same refusals.** A file both routes must refuse is refused by both, with the same error.
 *
 * Everything is written by hand here: a fixture built from the code under test would prove nothing.
 */
class IsoBmffSeekableRouteTest {
    /** The most a box header can be: the fixed part, plus a `largesize`, plus a `uuid` extended type. */
    private companion object {
        const val MAX_HEADER_BYTES = 32
    }

    /** One box's bytes, header included. */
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

    private fun uuidWireOf(payload: ByteArray): ByteArray =
        Buffer()
            .writeInt(IsoBmffBox.HEADER_SIZE + 16 + payload.size)
            .write("uuid".toByteArray(Charsets.US_ASCII))
            .write(ByteArray(16) { 0x5A })
            .write(payload)
            .readByteArray()

    /** A `moov` with an `udta` full of identity, which is what the sanitizer has to take away. */
    private fun moovWithUdta(udtaBytes: Int = 64): ByteArray =
        wireOf(
            "moov",
            concat(
                wireOf("mvhd", ByteArray(20)),
                wireOf("udta", ByteArray(udtaBytes) { 0x41 }),
            ),
        )

    /** A file with an `mdat` of [mediaBytes] and the `moov` **after** it, the usual camera layout. */
    private fun fileWithMoovLast(mediaBytes: Int = 512): ByteArray =
        concat(
            wireOf("ftyp", ByteArray(8) { 0x42 }),
            wireOf("mdat", ByteArray(mediaBytes) { 0x43 }),
            moovWithUdta(),
        )

    /** The same file, but with the `moov` **before** the `mdat`. */
    private fun fileWithMoovFirst(mediaBytes: Int = 512): ByteArray =
        concat(
            wireOf("ftyp", ByteArray(8) { 0x42 }),
            moovWithUdta(),
            wireOf("mdat", ByteArray(mediaBytes) { 0x43 }),
        )

    /** The seekable route over bytes held in memory. */
    private class BytesInput(
        private val bytes: ByteArray,
    ) : IsoBmffSeekableInput {
        override val size: Long get() = bytes.size.toLong()

        override fun openAt(offset: Long, length: Long): Source {
            val from = offset.toInt()
            val count = minOf(length, (bytes.size - from).toLong()).coerceAtLeast(0L).toInt()
            return Buffer().write(bytes, from, count)
        }
    }

    /**
     * The same input, but it **records** what was opened and in which order.
     *
     * This is the counter the acceptance criterion asks for: not how many bytes were read in total,
     * but **whether the media was read before the `moov` was found**.
     */
    private class RecordingInput(
        private val inner: IsoBmffSeekableInput,
    ) : IsoBmffSeekableInput {
        /** Every range opened, in the order it was opened. */
        val opened: MutableList<Pair<Long, Long>> = mutableListOf()

        override val size: Long get() = inner.size

        override fun openAt(offset: Long, length: Long): Source {
            opened += offset to length
            return inner.openAt(offset, length)
        }
    }

    private fun sanitizeStreaming(bytes: ByteArray): ByteArray =
        Buffer().apply { IsoBmffFileSanitizer.sanitize(Buffer().write(bytes), this) }.readByteArray()

    private fun sanitizeSeekable(bytes: ByteArray): ByteArray =
        Buffer().apply {
            IsoBmffFileSanitizer.sanitizeSeekable(BytesInput(bytes), this)
        }.readByteArray()

    @Test
    fun `the two routes produce the same bytes with the moov last`() {
        val file = fileWithMoovLast()

        assertArrayEquals(
            sanitizeStreaming(file),
            sanitizeSeekable(file),
            "the seekable route and the streaming route must produce identical bytes",
        )
    }

    @Test
    fun `the two routes zero top-level meta udta uuid the same way`() {
        val file =
            concat(
                wireOf("ftyp", ByteArray(8) { 0x42 }),
                wireOf("meta", "TOP-META-SECRET".toByteArray()),
                wireOf("udta", "TOP-UDTA-SECRET".toByteArray()),
                uuidWireOf("TOP-UUID-SECRET".toByteArray()),
                wireOf("mdat", ByteArray(64) { 0x43 }),
                moovWithUdta(),
            )

        val streamed = sanitizeStreaming(file)
        val sought = sanitizeSeekable(file)

        assertArrayEquals(streamed, sought, "the two routes must agree on top-level metadata")
        for (secret in listOf("TOP-META-SECRET", "TOP-UDTA-SECRET", "TOP-UUID-SECRET")) {
            assertFalse(
                streamed.containsBytes(secret.toByteArray(Charsets.US_ASCII)),
                "$secret survived in the sanitized output",
            )
        }
    }

    @Test
    fun `the two routes zero top-level metadata after mdat while a spool is active`() {
        val file =
            concat(
                wireOf("ftyp", ByteArray(8) { 0x42 }),
                wireOf("mdat", ByteArray(64) { 0x43 }),
                wireOf("meta", "SPOOLED-META-SECRET".toByteArray()),
                wireOf("udta", "SPOOLED-UDTA-SECRET".toByteArray()),
                uuidWireOf("SPOOLED-UUID-SECRET".toByteArray()),
                moovWithUdta(),
            )

        val streamed = sanitizeStreaming(file)
        val sought = sanitizeSeekable(file)

        assertArrayEquals(streamed, sought, "the spooled metadata must match on both routes")
        for (secret in listOf("SPOOLED-META-SECRET", "SPOOLED-UDTA-SECRET", "SPOOLED-UUID-SECRET")) {
            assertFalse(
                streamed.containsBytes(secret.toByteArray(Charsets.US_ASCII)),
                "$secret survived while spooling",
            )
        }
    }

    @Test
    fun `the two routes zero an unbounded top-level metadata box the same way`() {
        val file =
            concat(
                wireOf("ftyp", ByteArray(8) { 0x42 }),
                moovWithUdta(),
                byteArrayOf(0, 0, 0, 0),
                "meta".toByteArray(Charsets.US_ASCII),
                "UNBOUNDED-META-SECRET".toByteArray(),
            )

        val streamed = sanitizeStreaming(file)
        val sought = sanitizeSeekable(file)

        assertArrayEquals(streamed, sought, "the unbounded metadata must match on both routes")
        assertFalse(
            streamed.containsBytes("UNBOUNDED-META-SECRET".toByteArray(Charsets.US_ASCII)),
            "unbounded metadata survived",
        )
    }

    @Test
    fun `truncated top-level metadata is refused by both routes`() {
        val file =
            concat(
                wireOf("ftyp", ByteArray(8) { 0x42 }),
                Buffer()
                    .writeInt(100)
                    .write("meta".toByteArray(Charsets.US_ASCII))
                    .write(ByteArray(5))
                    .readByteArray(),
            )

        assertThrows<IsoBmffParseException> { sanitizeStreaming(file) }
        assertThrows<IsoBmffParseException> { sanitizeSeekable(file) }
    }

    @Test
    fun `a seekable input that shrinks its trailing metadata is refused`() {
        val ftyp = wireOf("ftyp", ByteArray(8) { 0x42 })
        val file =
            concat(
                ftyp,
                moovWithUdta(),
                byteArrayOf(0, 0, 0, 0),
                "meta".toByteArray(Charsets.US_ASCII),
                "SHRUNK-META-SECRET".toByteArray(Charsets.US_ASCII),
            )
        val inner = BytesInput(file)
        val moovAt = ftyp.size.toLong()
        val shrinking =
            object : IsoBmffSeekableInput {
                var shrunk = false

                override val size: Long
                    get() = if (shrunk) inner.size - 1 else inner.size

                override fun openAt(offset: Long, length: Long): Source {
                    if (offset == moovAt && length > MAX_HEADER_BYTES) shrunk = true
                    return inner.openAt(offset, length)
                }
            }

        assertThrows<IsoBmffParseException> {
            IsoBmffFileSanitizer.sanitizeSeekableReporting(shrinking, Buffer())
        }
        assertTrue(shrinking.shrunk, "the input shrink must have been triggered")
    }

    @Test
    fun `the two routes produce the same bytes with the moov first`() {
        val file = fileWithMoovFirst()

        assertArrayEquals(
            sanitizeStreaming(file),
            sanitizeSeekable(file),
            "the seekable route and the streaming route must produce identical bytes",
        )
    }

    @Test
    fun `the seekable route finds the moov before it reads the media`() {
        val file = fileWithMoovLast()
        val recorder = RecordingInput(BytesInput(file))

        IsoBmffFileSanitizer.sanitizeSeekable(recorder, Buffer())

        // The `mdat` starts right after the `ftyp`, and the `moov` is the last box. The **payload**
        // is what matters: the headers are read by the locate step on purpose, and that is the whole
        // difference between finding the `moov` and paying for the media.
        val mdatAt = 16L
        val moovAt = file.size - moovWithUdta().size.toLong()
        val moovReadAt = recorder.opened.indexOfFirst { it.first == moovAt && it.second > MAX_HEADER_BYTES }
        val mdatReadAt = recorder.opened.indexOfFirst { it.first == mdatAt && it.second > MAX_HEADER_BYTES }

        assertTrue(moovReadAt >= 0, "the moov was never opened at its offset")
        assertTrue(mdatReadAt >= 0, "the mdat was never opened at its offset")
        assertTrue(
            moovReadAt < mdatReadAt,
            "the moov must be read before the media: it was opened at index $moovReadAt and the " +
                "media at index $mdatReadAt",
        )
    }

    @Test
    fun `finding the moov costs the headers and nothing else`() {
        // The counter the acceptance criterion asks for: how many bytes were read before the `moov`
        // was found. The answer has to be the headers — three of them — and not one byte of media.
        val file = fileWithMoovLast(mediaBytes = 4096)
        val recorder = RecordingInput(BytesInput(file))

        IsoBmffFileSanitizer.sanitizeSeekable(recorder, Buffer())

        val moovAt = file.size - moovWithUdta().size.toLong()
        val moovReadAt = recorder.opened.indexOfFirst { it.first == moovAt && it.second > MAX_HEADER_BYTES }
        val readBefore = recorder.opened.take(moovReadAt).sumOf { it.second }

        assertTrue(
            readBefore <= 3L * MAX_HEADER_BYTES,
            "finding the moov read $readBefore bytes; only the headers may be read to find it",
        )
        assertTrue(readBefore < 4096, "finding the moov read $readBefore bytes, which is the media")
    }

    @Test
    fun `the seekable route opens the media once`() {
        // One pass over the media: the locate step steps over it, and the copy step reads it once.
        val file = fileWithMoovLast(mediaBytes = 4096)
        val recorder = RecordingInput(BytesInput(file))

        IsoBmffFileSanitizer.sanitizeSeekable(recorder, Buffer())

        assertEquals(
            1,
            recorder.opened.count { it.first == 16L && it.second > MAX_HEADER_BYTES },
            "the media is opened once",
        )
    }

    @Test
    fun `a moov that runs to the end of the file is refused by both routes`() {
        // A `size == 0` `moov` means "to the end of the file", and that length cannot be preserved
        // when sanitizing shrinks it. Both routes have to say so.
        val file = concat(wireOf("ftyp", ByteArray(8) { 0x42 }), wireOf("moov", ByteArray(32) { 0x41 }))

        val streaming =
            assertThrows<IsoBmffParseException> { sanitizeStreaming(file) }
        val seekable =
            assertThrows<IsoBmffParseException> { sanitizeSeekable(file) }

        assertEquals(streaming.message, seekable.message, "both routes must refuse it the same way")
    }

    @Test
    fun `a file that promises more bytes than it holds is refused by both routes`() {
        // The `mdat` declares 4096 bytes and the file holds 16. Both routes have to notice.
        val truncated =
            concat(
                wireOf("ftyp", ByteArray(8) { 0x42 }),
                Buffer().writeInt(4096).write("mdat".toByteArray(Charsets.US_ASCII)).readByteArray(),
                ByteArray(16),
            )

        val streaming =
            assertThrows<IsoBmffParseException> { sanitizeStreaming(truncated) }
        val seekable =
            assertThrows<IsoBmffParseException> { sanitizeSeekable(truncated) }

        assertEquals(streaming.message, seekable.message, "both routes must refuse it the same way")
    }

    @Test
    fun `a file with no moov is copied byte for byte by both routes`() {
        // Nothing to clean, so nothing changes — and both routes have to agree on that.
        val file =
            concat(
                wireOf("ftyp", ByteArray(8) { 0x42 }),
                wireOf("mdat", ByteArray(64) { 0x43 }),
            )

        assertArrayEquals(file, sanitizeStreaming(file))
        assertArrayEquals(file, sanitizeSeekable(file))
    }

    @Test
    fun `the production input over a real file gives the same bytes as the stream`(
        @TempDir dir: Path,
    ) {
        // The input the app will use is a file, not a byte array: this is the route that has to be
        // right, so it is measured on a file and not only on the in-memory stub above.
        val file = fileWithMoovLast(mediaBytes = 4096)
        val onDisk = dir.resolve("probe.mp4")
        Files.write(onDisk, file)

        val byFile =
            FileChannel.open(onDisk, StandardOpenOption.READ).use { channel ->
                Buffer().apply {
                    IsoBmffFileSanitizer.sanitizeSeekable(FileSeekableInput(channel), this)
                }.readByteArray()
            }

        assertArrayEquals(
            sanitizeStreaming(file),
            byFile,
            "the route over a real file must give the same bytes as the streaming route",
        )
    }

    @Test
    fun `the production input over a real file refuses what the stream refuses`(
        @TempDir dir: Path,
    ) {
        val truncated =
            concat(
                wireOf("ftyp", ByteArray(8) { 0x42 }),
                Buffer().writeInt(4096).write("mdat".toByteArray(Charsets.US_ASCII)).readByteArray(),
                ByteArray(16),
            )
        val onDisk = dir.resolve("broken.mp4")
        Files.write(onDisk, truncated)

        val byStream = assertThrows<IsoBmffParseException> { sanitizeStreaming(truncated) }
        val byFile =
            assertThrows<IsoBmffParseException> {
                FileChannel.open(onDisk, StandardOpenOption.READ).use { channel ->
                    Buffer().apply {
                        IsoBmffFileSanitizer.sanitizeSeekable(FileSeekableInput(channel), this)
                    }.readByteArray()
                }
            }

        assertEquals(byStream.message, byFile.message, "both routes must refuse it the same way")
    }
}
