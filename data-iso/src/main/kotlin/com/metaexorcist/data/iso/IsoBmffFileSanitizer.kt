package com.metaexorcist.data.iso

import okio.BufferedSink
import okio.BufferedSource

/**
 * Rewrites a whole MP4 so that every byte outside its `moov` lands on exactly the offset it started
 * at, while the `moov` itself loses its metadata and its timestamps.
 *
 * ## The one invariant this class exists to hold
 *
 * `stco` and `co64` hold **absolute file offsets** into `mdat`. If sanitizing made `moov` shorter,
 * every byte after it would slide backwards and those offsets would name the wrong bytes — silently,
 * because a decoder that trusts its own index plays the wrong samples instead of failing.
 *
 * So the geometry is fixed before anything is written. [IsoBmffMoovSanitizer] shrinks `moov` and
 * [IsoBmffMoovPadder] puts the missing bytes back as a `free` box, which means `moov` leaves this
 * class at exactly the length it arrived with. Everything else is then copied verbatim: the same
 * bytes, at the same offsets, in the same order. A `moov` sitting *before* `mdat` is therefore
 * exactly as safe as one sitting after it — which is the whole reason for padding rather than for
 * adjusting chunk offsets.
 *
 * ## `mdat` is streamed, never held
 *
 * `mdat` is the media and it can be several gigabytes. Every box that is not `moov` is copied through
 * a fixed 64 KiB buffer, so peak memory is one chunk plus the whole of `moov` — never the file.
 * Constraint D6 and acceptance criterion 8 are the reason this loop is written by hand instead of
 * reading the file into a `ByteArray`: with the fixtures at 4 KB that shortcut passes, and with a
 * real 1 GB video it is an `OutOfMemoryError`.
 *
 * Copying non-`moov` boxes verbatim rather than decoding and re-encoding them also means their header
 * form survives untouched, including the 64-bit `largesize` a large `mdat` uses.
 *
 * ## What it does not do
 *
 * A file with no `moov` is copied byte for byte. That is correct rather than a shortcut: an
 * `mdat`-only file, or a fragmented one whose metadata lives in `moof`, has nothing this pass knows
 * how to clean, and inventing a policy for it here would be guessing. Fragmented MP4 is `ISO-1.6`,
 * HEIC is `ISO-1.7`, and a `moov` whose size cannot be padded is refused by [IsoBmffMoovPadder]
 * rather than worked around.
 *
 * ## Failures
 *
 * Every rejection is an [IsoBmffParseException]: a truncated header, a payload the file does not
 * actually contain, or whatever the sanitizer and the padder refuse. Mapping those onto a
 * user-facing error is the use case's job, never this layer's.
 */
object IsoBmffFileSanitizer {
    /** The one box rewritten; every other box is copied through. */
    private const val TYPE_MOOV = "moov"

    /** The window every verbatim copy runs through. */
    private const val COPY_CHUNK_BYTES = 64 * 1024

    /** Bytes an 8-byte `largesize` occupies after the fixed header. */
    private const val LARGESIZE_BYTES = 8

    /** Bytes a `uuid` box spends on its extended type, after the fixed header. */
    private const val EXTENDED_TYPE_BYTES = 16

    /**
     * The most a box header can be: the fixed part, plus a `largesize`, plus a `uuid` extended type.
     *
     * The header is asked for **in one request**. Asking twice —once for the fixed part and once
     * for the wide one— over-reads the source, and a file whose last box is a `largesize` box then
     * fails with a truncation that is not there. A large `mdat` at the end of a file is exactly
     * that shape.
     */
    private const val MAX_HEADER_BYTES =
        IsoBmffBox.HEADER_SIZE + LARGESIZE_BYTES + EXTENDED_TYPE_BYTES

    /** A byte count that means "until the source is spent", matching the tree reader's own convention. */
    private const val UNBOUNDED = Long.MAX_VALUE

    /**
     * Reads one MP4 from [source] and writes the sanitized one to [sink].
     *
     * [sink] receives bytes as they are produced, so a file that fails halfway leaves a partial file
     * behind. Write to a temporary file and move it into place only on success.
     *
     * @throws IsoBmffParseException if a top-level header or payload is truncated, or if `moov`
     *   cannot be sanitized and padded.
     */
    fun sanitize(
        source: BufferedSource,
        sink: BufferedSink,
    ) {
        while (!source.exhausted()) {
            val box = peekShape(source)
            when {
                // A `moov` is rewritten, never copied. Copying it verbatim would leave the metadata
                // exactly where it was and still report the file as sanitized, which is the one
                // outcome this whole class exists to prevent.
                //
                // The `size == 0` form of a top-level `moov` means "runs to the end of the file",
                // and that length cannot be preserved when sanitizing shrinks it: the padder exists
                // to put the missing bytes back so the bytes after the `moov` do not move, and a
                // `moov` that *is* the file has no bytes after it. Refusing the file says what is
                // wrong with it; handing back a file that looks clean and is not says nothing.
                box.type == TYPE_MOOV && box.declaredSize == IsoBmffHeader.SIZE_TO_END ->
                    throw IsoBmffParseException(
                        "The '$TYPE_MOOV' at the top level declares size 0, which means it runs to the " +
                            "end of the file; that length cannot be kept when sanitizing shrinks it, so " +
                            "the file is refused",
                    )

                box.type == TYPE_MOOV -> IsoBmffBox.write(sanitizedMoov(IsoBmffBox.read(source)), sink)

                // A `size == 0` box at the top level runs to the end of the file, so it consumes the
                // rest of the stream and there is nothing left to walk.
                box.declaredSize == IsoBmffHeader.SIZE_TO_END -> {
                    copyPayload(source, sink, UNBOUNDED)
                    return
                }

                else -> copyPayload(source, sink, box.declaredSize)
            }
        }
    }

    /**
     * Runs the two `moov` passes in the order that matters: sanitize first, because only a sanitized
     * `moov` is short, and pad against the original, because the original's length is the only thing
     * worth preserving.
     */
    private fun sanitizedMoov(moov: IsoBmffBox): IsoBmffBox =
        IsoBmffMoovPadder.pad(moov, IsoBmffMoovSanitizer.sanitize(moov))

    /**
     * What the next top-level box says about itself, read without consuming anything.
     *
     * The header goes through [IsoBmffHeader], the same reader every other path uses, and that is
     * not tidiness: this path used to parse the size and the type on its own, and it read neither
     * the `largesize` form nor the `uuid` form correctly. Worse, it never checked that the box could
     * contain the header that declares it, so a box claiming to be four bytes long was copied as
     * four bytes and **everything after it slid backwards**: the output came out shorter than the
     * input, with no error at all.
     */
    private fun peekShape(source: BufferedSource): Shape {
        val peek = source.peek()
        peek.request(MAX_HEADER_BYTES.toLong())
        val header = IsoBmffHeader.read(peek)
        return Shape(header.declaredSize, header.type)
    }

    /**
     * Copies exactly [byteCount] bytes from [source] to [sink] through a fixed-size buffer, or until
     * the source is spent when [byteCount] is [UNBOUNDED].
     */
    private fun copyPayload(
        source: BufferedSource,
        sink: BufferedSink,
        byteCount: Long,
    ) {
        val chunk = ByteArray(COPY_CHUNK_BYTES)
        var remaining = byteCount
        while (remaining > 0L) {
            val wanted =
                if (remaining == UNBOUNDED) {
                    COPY_CHUNK_BYTES
                } else {
                    minOf(remaining, COPY_CHUNK_BYTES.toLong()).toInt()
                }
            val read = source.read(chunk, 0, wanted)
            if (read == -1) {
                if (remaining == UNBOUNDED) return
                throw IsoBmffParseException("Truncated file: $remaining more bytes were promised but the source ended")
            }
            sink.write(chunk, 0, read)
            if (remaining != UNBOUNDED) remaining -= read
        }
    }

    private data class Shape(
        val declaredSize: Long,
        val type: String,
    )
}
