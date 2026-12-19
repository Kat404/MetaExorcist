package com.metaexorcist.data.iso

import okio.Buffer

/**
 * Puts back the bytes that [IsoBmffMoovSanitizer] removed, as a single `free` box, so the sanitized
 * `moov` ends up exactly as long as the one the file arrived with.
 *
 * ## Why this pass exists at all
 *
 * A `stco` or `co64` box holds **absolute file offsets**. Dropping 168 bytes of `udta` from `moov`
 * does not leave a hole for the samples to fall into — it slides every byte after `moov` 168 bytes
 * earlier, and the offsets now name the wrong bytes. Nothing complains: a decoder that trusts its
 * own index happily plays the wrong samples, or nothing at all, and the file looks fine in a
 * directory listing.
 *
 * Restoring the original length is what makes the change safe. It is deliberately **not** done by
 * adjusting each chunk offset by the size delta, which would also work but has two costs this design
 * refuses: it means rewriting the `stco` table, so a mistake there corrupts the media itself rather
 * than just its metadata, and it grows or shrinks the file, which moves everything that follows it
 * anyway. A `free` box is the format's own way of saying "these bytes are deliberately unused", and
 * it leaves every other byte in the file exactly where it was.
 *
 * ## Where the padding goes
 *
 * One `free` box, appended as the last child of `moov`. Filling the gap where the removal happened
 * would keep each surviving box at its original offset inside `moov` as well, which nothing needs:
 * no box in an MP4 refers to another box inside `moov` by absolute offset. One box at the end is the
 * smallest thing that satisfies the invariant, and it keeps the number of bytes written to a value
 * this class fully controls.
 *
 * ## What it refuses, and why
 *
 * - A deficit of 1 to 7 bytes. A `free` box needs its own 8-byte header, and a deficit smaller than
 *   that cannot be filled with one. The alternative is the delta arithmetic described above, or
 *   writing a `moov` that no longer matches its own declared size — both are worse than failing.
 * - A sanitized box **longer** than the original. Removal and zeroing can only shorten `moov`, so
 *   this means the two boxes are not a sanitize of each other, and padding cannot make that fit.
 *
 * A `moov` written in the 64-bit `largesize` form (legal even for tiny boxes) keeps that form on
 * the way out; the real length comes from [IsoBmffBox.declaredSize], never from the `size == 1`
 * marker.
 *
 * ## Bound
 *
 * Both boxes are already in memory, so this pass adds one `ByteArray` of the padding size and
 * nothing proportional to `mdat`. It never touches `mdat` and never reads the file.
 */
internal object IsoBmffMoovPadder {
    /** The one box this object accepts. */
    private const val TYPE_MOOV = "moov"

    /** The box reserved by the format for bytes that carry nothing. */
    private const val TYPE_FREE = "free"

    /** The `size` marker that defers to the 64-bit `largesize` field; local as `IsoBmffBox` keeps its private. */
    private const val LARGESIZE_MARKER = 1L

    /**
     * Returns [sanitized] restored to [original]'s declared size, with one `free` box carrying the
     * bytes that sanitizing removed.
     *
     * When sanitizing removed nothing, [sanitized] is returned as it is, untouched and unpadded.
     *
     * @throws IsoBmffParseException if [sanitized] is longer than [original], or if the missing
     *   bytes are fewer than a `free` box header.
     */
    fun pad(
        original: IsoBmffBox,
        sanitized: IsoBmffBox,
    ): IsoBmffBox {
        require(original.type == TYPE_MOOV) { "Only a '$TYPE_MOOV' box can be padded, got '${original.type}'" }
        require(sanitized.type == TYPE_MOOV) { "Only a '$TYPE_MOOV' box can be padded, got '${sanitized.type}'" }

        val originalTotal = original.largesize ?: original.size
        val sanitizedTotal = sanitized.largesize ?: sanitized.size
        val deficit = originalTotal - sanitizedTotal
        if (deficit < 0) {
            throw IsoBmffParseException(
                "Sanitized '$TYPE_MOOV' is ${-deficit} bytes longer than the original $originalTotal " +
                    "byte one, so it cannot be padded back to fit",
            )
        }
        if (deficit == 0L) return sanitized
        if (deficit < IsoBmffBox.HEADER_SIZE) {
            throw IsoBmffParseException(
                "Sanitizing removed $deficit bytes of '$TYPE_MOOV', too few to hold the " +
                    "${IsoBmffBox.HEADER_SIZE}-byte header a '$TYPE_FREE' box needs to fill the gap",
            )
        }
        val padding =
            IsoBmffBox(
                size = deficit,
                type = TYPE_FREE,
                payload = ByteArray(paddingPayloadSize(deficit)),
            )
        // Sanitizing already validated every child; appending the free box bytes avoids reparsing
        // and reserializing the whole payload just to put one box at the end.
        val paddingBytes = Buffer().apply { IsoBmffBox.write(padding, this) }.readByteArray()
        val payload = ByteArray(sanitized.payload.size + paddingBytes.size)
        System.arraycopy(sanitized.payload, 0, payload, 0, sanitized.payload.size)
        System.arraycopy(paddingBytes, 0, payload, sanitized.payload.size, paddingBytes.size)
        return if (original.largesize != null) {
            IsoBmffBox(
                size = LARGESIZE_MARKER,
                type = TYPE_MOOV,
                largesize = originalTotal,
                payload = payload,
            )
        } else {
            IsoBmffBox(size = originalTotal, type = TYPE_MOOV, payload = payload)
        }
    }

    private fun paddingPayloadSize(deficit: Long): Int {
        val paddingBytes = deficit - IsoBmffBox.HEADER_SIZE
        if (paddingBytes > Int.MAX_VALUE) {
            throw IsoBmffParseException(
                "A '$TYPE_MOOV' padding of $deficit bytes is too large to hold in memory",
            )
        }
        return paddingBytes.toInt()
    }
}
