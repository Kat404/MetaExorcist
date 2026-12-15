package com.metaexorcist.data.iso

import okio.BufferedSink
import okio.BufferedSource
import okio.buffer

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

    /** A top-level `moof` marks a fragmented file this pass does not clean. */
    private const val TYPE_MOOF = "moof"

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
     * This is the route for a source that cannot be rewound: a `ContentResolver` stream, for one. It
     * never goes back, so it never has to: it copies the media as it walks, and it finds the `moov`
     * on the way. [sanitizeSeekable] is the other route, for a source that can.
     *
     * @throws IsoBmffParseException if a top-level header or payload is truncated, or if `moov`
     *   cannot be sanitized and padded.
     */
    fun sanitize(
        source: BufferedSource,
        sink: BufferedSink,
    ) {
        sanitizeReporting(source, sink)
    }

    /**
     * The same pass as [sanitize], and says whether the output is really a cleaned file: a top-level
     * `moov` was sanitized **and** no top-level `moof` was seen.
     *
     * A file with no `moov`, or a fragmented one whose metadata lives in `moof`, is still copied
     * byte for byte by this walk — that is the engine's documented behavior — but it is **not**
     * cleaned, and the facade uses `false` to refuse to report it as clean.
     */
    fun sanitizeReporting(
        source: BufferedSource,
        sink: BufferedSink,
    ): Boolean {
        var sanitizedMoov = false
        var fragmented = false
        while (!source.exhausted()) {
            val box = peekShape(source)
            if (box.type == TYPE_MOOF) fragmented = true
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

                box.type == TYPE_MOOV -> {
                    IsoBmffBox.write(sanitizedMoov(IsoBmffBox.read(source)), sink)
                    sanitizedMoov = true
                }

                // A `size == 0` box at the top level runs to the end of the file, so it consumes the
                // rest of the stream and there is nothing left to walk.
                box.declaredSize == IsoBmffHeader.SIZE_TO_END -> {
                    copyPayload(source, sink, UNBOUNDED)
                    return sanitizedMoov && !fragmented
                }

                else -> copyPayload(source, sink, box.declaredSize)
            }
        }
        return sanitizedMoov && !fragmented
    }

    /**
     * Runs the two `moov` passes in the order that matters: sanitize first, because only a sanitized
     * `moov` is short, and pad against the original, because the original's length is the only thing
     * worth preserving.
     */
    private fun sanitizedMoov(moov: IsoBmffBox): IsoBmffBox =
        IsoBmffMoovPadder.pad(moov, IsoBmffMoovSanitizer.sanitize(moov))

    /**
     * Reads one MP4 from [input] and writes the sanitized one to [sink].
     *
     * ## What this route buys
     *
     * The route runs in three steps, and the order is the whole point:
     *
     * 1. **Locate.** The top-level headers are read at their offsets, and the payloads are stepped
     *    over rather than read. Nothing of the media is touched.
     * 2. **Read the `moov`.** It is opened where it was located and sanitized — so the answer comes
     *    *before* the bill.
     * 3. **Write.** The boxes are copied in the order they came in, with the sanitized `moov` in
     *    place of the original one.
     *
     * The other route, [sanitize], finds the same `moov` by walking the stream, which means the
     * media is copied on the way to it. Both routes produce the **same bytes**; that they do is not
     * an assumption, it is what the test in `IsoBmffSeekableRouteTest` measures.
     *
     * The one difference between the routes is what a **failed** run leaves behind: this route reads
     * the `moov` before it copies anything, so a file whose `moov` is malformed fails with nothing
     * written, while the streaming route fails after having copied the boxes before it. A failed run
     * leaves a partial file that the caller deletes —the atomic write in `:core` does exactly that—
     * so the difference is in garbage, not in the result.
     *
     * @throws IsoBmffParseException if a top-level header or payload is truncated, or if `moov`
     *   cannot be sanitized and padded.
     */
    fun sanitizeSeekable(
        input: IsoBmffSeekableInput,
        sink: BufferedSink,
    ) {
        sanitizeSeekableReporting(input, sink)
    }

    /**
     * The same pass as [sanitizeSeekable], returning whether the file is really clean: a top-level
     * `moov` was sanitized and there was no top-level `moof`. The facade refuses the others instead
     * of reporting an unchanged copy as cleaned.
     */
    fun sanitizeSeekableReporting(
        input: IsoBmffSeekableInput,
        sink: BufferedSink,
    ): Boolean {
        val boxes = locateTopLevel(input)
        // Every `moov` is read and sanitized **before** anything is copied, which is the difference
        // this route exists for. A file with no `moov` has nothing to sanitize, and it is copied as
        // it comes — see the same rule in [sanitize].
        val rewritten =
            boxes.map { box ->
                if (box.type != TYPE_MOOV) {
                    null
                } else {
                    if (box.extendsToEnd) {
                        throw IsoBmffParseException(
                            "The '$TYPE_MOOV' at the top level declares size 0, which means it runs to the " +
                                "end of the file; that length cannot be kept when sanitizing shrinks it, so " +
                                "the file is refused",
                        )
                    }
                    sanitizedMoov(IsoBmffBox.read(input.openAt(box.offset, box.totalSize).buffer()))
                }
            }
        boxes.forEachIndexed { index, box ->
            val moov = rewritten[index]
            if (moov == null) {
                copyRange(input, box.offset, box.totalSize, sink)
            } else {
                IsoBmffBox.write(moov, sink)
            }
        }
        return boxes.any { it.type == TYPE_MOOV } && boxes.none { it.type == TYPE_MOOF }
    }

    /**
     * Every top-level box of [input], located by reading **only** their headers.
     *
     * A box that declares `size == 0` runs to the end of the file, and the file is the scope that
     * resolves it, so its length is the rest of the file.
     */
    private fun locateTopLevel(input: IsoBmffSeekableInput): List<LocatedBox> {
        val boxes = mutableListOf<LocatedBox>()
        var offset = 0L
        while (offset < input.size) {
            val header = readHeaderAt(input, offset)
            val total =
                when {
                    header.extendsToEnd -> input.size - offset
                    // The streaming route reads this size as "until the source is spent" — it is its
                    // own sentinel — so the two routes have to agree on what it means.
                    header.declaredSize == UNBOUNDED -> input.size - offset
                    else -> header.declaredSize
                }
            boxes.add(LocatedBox(offset, total, header.type, header.extendsToEnd))
            // The offset of the next box, **without overflowing**. A box that declares more bytes than
            // the file holds is refused when it is copied —that is where the streaming route refuses
            // it too— and the arithmetic here must not wrap around before that.
            offset = if (total > input.size - offset) input.size else offset + total
        }
        return boxes
    }

    /**
     * The header of the box at [offset], read without touching anything else.
     *
     * The same reader every other path uses, and for the same reason: a path that parses the size
     * and the type on its own reads neither the `largesize` form nor the `uuid` form correctly.
     */
    private fun readHeaderAt(input: IsoBmffSeekableInput, offset: Long): IsoBmffHeader =
        IsoBmffHeader.read(input.openAt(offset, MAX_HEADER_BYTES.toLong()).buffer())

    /**
     * Copies the [length] bytes at [offset] to [sink] through a fixed-size buffer.
     *
     * The window is the same 64 KiB the streaming route uses, so the peak memory of this route is the
     * same: one chunk plus the whole of `moov`, never the file.
     */
    private fun copyRange(
        input: IsoBmffSeekableInput,
        offset: Long,
        length: Long,
        sink: BufferedSink,
    ) {
        val chunk = ByteArray(COPY_CHUNK_BYTES)
        val source = input.openAt(offset, length).buffer()
        var remaining = length
        while (remaining > 0L) {
            val wanted = minOf(remaining, COPY_CHUNK_BYTES.toLong()).toInt()
            val read = source.read(chunk, 0, wanted)
            if (read == -1) {
                throw IsoBmffParseException("Truncated file: $remaining more bytes were promised but the source ended")
            }
            sink.write(chunk, 0, read)
            remaining -= read
        }
    }

    /** A top-level box: where it starts, how long it is, and what it is. */
    private data class LocatedBox(
        val offset: Long,
        val totalSize: Long,
        val type: String,
        val extendsToEnd: Boolean,
    )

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
