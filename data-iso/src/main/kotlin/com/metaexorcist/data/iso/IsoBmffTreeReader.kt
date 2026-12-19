package com.metaexorcist.data.iso

import okio.BufferedSource
import java.io.EOFException

/**
 * Walks the box tree of an ISO Base Media File Format stream without materializing any payload.
 *
 * A file's shape — which tracks, which sample tables, how deeply they nest — lives entirely in the
 * box headers, and the one box that dwarfs everything else is `mdat`, whose payload is opaque media
 * data that can run to several gigabytes. So the reader never allocates a payload: it reads each
 * 8-or-more-byte header, emits an [IsoBmffBoxNode], and *skips* the body with
 * [BufferedSource.skip]. `mdat` is not a container type, so it is never descended into either.
 *
 * **Streaming.** [walk] returns an [Iterator]: a box is emitted as soon as its header is read, and
 * nothing after it is touched until the caller asks for the next one. The walk keeps its position in
 * an explicit stack of open containers rather than recursing, so depth costs heap and not call frames.
 *
 * **`size == 0`.** ISO/IEC 14496-12 lets a box declare a size of `0` to mean "this box runs to the end
 * of its enclosing scope". The scope is the trap: at the top level it is the stream, but inside a
 * container it is that container's declared payload, so a reader that resolves `0` against the stream
 * will happily swallow the container's siblings and desynchronize from the rest of the file. Each
 * open container therefore remembers exactly how many bytes are left inside it, and a `size == 0`
 * child consumes precisely that remainder.
 *
 * **Depth.** Malformed or hostile files can nest containers arbitrarily deep. [DEFAULT_MAX_DEPTH]
 * caps the walk and is reported as an [IsoBmffParseException] rather than left to chance; the
 * explicit stack means the cap is a contract on the input, not a guard against JVM stack overflow.
 *
 * **Errors.** Every malformed condition — a truncated header, a box that declares more bytes than its
 * container or the stream holds — surfaces as [IsoBmffParseException]. The reader never lets a
 * negative length or an out-of-range index escape as a runtime exception; mapping that technical
 * failure onto the domain's `SanitizationError` is the use case's job, not this layer's.
 */
internal class IsoBmffTreeReader(
    private val source: BufferedSource,
    private val maxDepth: Int = DEFAULT_MAX_DEPTH,
) {
    init {
        require(maxDepth > 0) { "maxDepth must be positive, got $maxDepth" }
    }

    /**
     * Walks [source] depth-first, yielding every top-level box and, inside the container types listed
     * in [CONTAINER_TYPES], every child box as it is met.
     *
     * The iterator is single-use and consumes [source] as it goes. Malformed input surfaces as
     * [IsoBmffParseException] thrown from [Iterator.hasNext] or [Iterator.next], so a caller that
     * walks in a loop never sees a half-formed tree.
     *
     * @throws IsoBmffParseException if a header is truncated, if a box declares more bytes than its
     *   container or the stream holds, or if nesting exceeds [maxDepth].
     */
    fun walk(): Iterator<IsoBmffBoxNode> = Walk()

    /**
     * The pull-based walk itself: one [nextBox] call reads exactly one box, so the caller's `hasNext`
     * decides how far into the stream the file is ever touched.
     */
    private inner class Walk : Iterator<IsoBmffBoxNode> {
        /** Open containers, innermost last. The root frame is unbounded: only the stream ends it. */
        private val open = ArrayDeque<Frame>().apply { addLast(Frame(UNBOUNDED, 0, null)) }
        private var pending: IsoBmffBoxNode? = null

        override fun hasNext(): Boolean {
            if (pending == null) pending = nextBox()
            return pending != null
        }

        override fun next(): IsoBmffBoxNode {
            if (pending == null) pending = nextBox()
            val node = pending ?: throw NoSuchElementException("The walk already reached the end of the source")
            pending = null
            return node
        }

        /**
         * Reads ahead by exactly one box; `null` once the stream is spent.
         *
         * The walk is a state machine over [open], so this used to carry every branch at once. They
         * are now three named steps. Every rejection message is the same one it always was: in a
         * parser, the message is the product.
         */
        private fun nextBox(): IsoBmffBoxNode? {
            while (true) {
                val frame = advanceFrame() ?: return null
                val header = IsoBmffHeader.read(source)
                val depth = frame.depth + 1
                validate(header, frame, depth)
                val payloadSize = accountFor(header, frame)

                val node =
                    IsoBmffBoxNode(
                        type = header.type,
                        declaredSize = header.size,
                        extendsToEnd = header.extendsToEnd,
                        depth = depth,
                        parent = frame.owner,
                    )
                if (node.isContainer) {
                    // Pushed before the node is returned: the frame carries the container's payload
                    // boundary, and the children are read only when the caller asks for them.
                    open.addLast(Frame(childrenBytes(header, payloadSize), depth, node))
                } else {
                    discard(payloadSize, header.type)
                }
                return node
            }
        }

        /**
         * The frame the next box is read from, popping the ones already spent.
         *
         * `null` means the walk is over. That has two causes and they now share one exit: there is no
         * frame open, or the only frame open is the unbounded root and the stream ended. Asking
         * whether the walk is over is one question, so it gets one answer path.
         */
        private fun advanceFrame(): Frame? {
            while (true) {
                val frame = open.lastOrNull()
                if (frame == null || streamSpent(frame)) return null
                if (frame.remaining == 0L) {
                    open.removeLast()
                    continue
                }
                if (frame.remaining < HEADER_SIZE) {
                    // Fewer bytes left than a header needs means a child was cut short. Checking this
                    // before reading keeps a truncated container from eating its parent's next sibling.
                    throw IsoBmffParseException(
                        "Truncated box: '${frame.owner?.type}' has ${frame.remaining} bytes left, " +
                            "too few for a $HEADER_SIZE-byte header",
                    )
                }
                return frame
            }
        }

        /** The root frame is unbounded, so the stream itself ends it — a clean stop, not a fault. */
        private fun streamSpent(frame: Frame): Boolean = frame.remaining == UNBOUNDED && source.exhausted()

        /**
         * Rejects a header that nests deeper than [maxDepth], or one whose header or declared body
         * does not fit in what [frame] still holds.
         */
        private fun validate(
            header: IsoBmffHeader,
            frame: Frame,
            depth: Int,
        ) {
            if (depth > maxDepth) {
                throw IsoBmffParseException(
                    "Box '${header.type}' nests deeper than the $maxDepth level limit",
                )
            }
            if (frame.remaining == UNBOUNDED) return
            // Two booleans rather than one compound condition: the header and the body are different
            // claims on the same budget, and only the body one is exempt from `size == 0`. A `size == 0`
            // box skips ISO-1.1's "declared size >= header size" validation, so only the header half
            // is what keeps a `uuid` or `largesize` variant from resolving to a negative payload and
            // being silently swallowed instead of reported as a broken container boundary.
            val headerOverruns = header.headerSize > frame.remaining
            val bodyOverruns = !header.extendsToEnd && header.declaredSize > frame.remaining
            if (headerOverruns || bodyOverruns) {
                throw IsoBmffParseException(
                    "Box '${header.type}' declares ${header.declaredSize} bytes but only " +
                        "${frame.remaining} remain inside '${frame.owner?.type}'",
                )
            }
        }

        /**
         * How many payload bytes [header] claims inside [frame], booked against [frame] as it goes.
         *
         * A `size == 0` box resolves against the enclosing scope, not the stream, which is what makes
         * it stop at the container boundary instead of running to the end of the file.
         */
        private fun accountFor(
            header: IsoBmffHeader,
            frame: Frame,
        ): Long {
            val payloadSize =
                when {
                    !header.extendsToEnd -> header.payloadSize
                    frame.remaining != UNBOUNDED -> frame.remaining - header.headerSize
                    else -> UNBOUNDED
                }
            if (frame.remaining != UNBOUNDED && payloadSize != UNBOUNDED) {
                frame.remaining -= header.headerSize + payloadSize
            }
            return payloadSize
        }
    }

    /**
     * How many payload bytes the children of a container occupy.
     *
     * A `meta` written in ISO/IEC 14496-12 style carries four bytes of version and flags in front
     * of its children, and those bytes are not a box header: read as one they claim a size of zero
     * and swallow the rest of the `meta` as a single opaque box, children and all. They are skipped,
     * so the children are read where they really are.
     */
    private fun childrenBytes(
        header: IsoBmffHeader,
        payloadSize: Long,
    ): Long {
        if (header.type != TYPE_META || !startsWithVersionFlags(payloadSize)) return payloadSize
        discard(VERSION_FLAGS_SIZE.toLong(), header.type)
        return if (payloadSize == UNBOUNDED) UNBOUNDED else payloadSize - VERSION_FLAGS_SIZE
    }

    /**
     * Whether the payload of a `meta` starts with the version/flags field of ISO/IEC 14496-12.
     *
     * The two layouts look the same from the first four bytes, and that is the whole difficulty:
     *
     * - **ISO style**: `version/flags`(4), and then the first child, which opens with its own
     *   `size`(4).
     * - **QuickTime style**: the first child straight away, which also opens with its own `size`(4) —
     *   and a size of zero means "this box runs to the end of its scope", which this reader
     *   resolves against the container that holds it.
     *
     * A QuickTime child whose size is zero therefore opens with four zeros, exactly like a
     * version/flags field of zero, and reading it as one would swallow the rest of the `meta` as
     * an impossible box. What tells the two apart is the four bytes that follow: in the ISO layout
     * they are the **size of the first child**, a number that fits in the container, and in the
     * QuickTime layout they are the child's **type**, which is not a plausible size.
     *
     * @param payloadSize how many bytes the payload holds, to tell a truncated one from a full one.
     */
    private fun startsWithVersionFlags(payloadSize: Long): Boolean {
        val head = peekBytes(VERSION_FLAGS_SIZE)
        return when {
            payloadSize < VERSION_FLAGS_SIZE -> false
            head == null -> false
            else -> isFullBoxHeader(head) && firstChildSizeFits(payloadSize)
        }
    }

    /** Whether four bytes are the header of a FullBox: a version byte and three flag bytes. */
    private fun isFullBoxHeader(head: ByteArray): Boolean {
        val versionFits = head[0] <= MAX_FULL_BOX_VERSION
        val flagsAreZero = head.drop(1).all { it == ZERO_BYTE }
        return versionFits && flagsAreZero
    }

    /**
     * Whether the four bytes after the version/flags field are the size of the first child.
     *
     * In the ISO layout they are, and a size that fits in the container. In the QuickTime layout
     * they are the child's type, which is not a plausible size.
     */
    private fun firstChildSizeFits(payloadSize: Long): Boolean {
        val eight = peekBytes(VERSION_FLAGS_SIZE + CHILD_SIZE_FIELD)
        val childSize = eight?.let { be32(it, VERSION_FLAGS_SIZE) }
        return when {
            // Too short to hold a child header, so it cannot be the QuickTime layout.
            payloadSize < VERSION_FLAGS_SIZE + CHILD_SIZE_FIELD -> true
            childSize == null -> false
            else -> childSize in MINIMUM_BOX_SIZE..(payloadSize - VERSION_FLAGS_SIZE)
        }
    }

    /** The next [count] bytes of the source, without consuming them, or `null` if there are fewer. */
    private fun peekBytes(count: Int): ByteArray? =
        try {
            source.peek().readByteArray(count.toLong())
        } catch (_: EOFException) {
            null
        }

    /** The 32-bit big-endian number at [offset] of [bytes]. */
    private fun be32(
        bytes: ByteArray,
        offset: Int,
    ): Long =
        bytes.copyOfRange(offset, offset + LONG_SIZE).fold(0L) { acc, byte ->
            (acc shl BYTE_BITS) or (byte.toLong() and BYTE_MASK)
        }

    /**
     * Throws the payload of a leaf away, byte for byte, without ever holding it.
     *
     * [BufferedSource.skip] signals a short read by throwing [EOFException], the one `java.io` type
     * this module is allowed to see. Normalizing it here keeps okio's convention out of the walk and
     * guarantees the walk never swallows a truncation as if it were a clean end of stream — except
     * for an [UNBOUNDED] payload, where the stream ending *is* the end of the box.
     */
    private fun discard(
        byteCount: Long,
        type: String,
    ) {
        try {
            source.skip(if (byteCount == UNBOUNDED) Long.MAX_VALUE else byteCount)
        } catch (_: EOFException) {
            if (byteCount != UNBOUNDED) {
                throw IsoBmffParseException("Truncated box: payload of '$type' needs $byteCount bytes")
            }
            // A `size == 0` box at the top level ends with the stream, so this is its terminator.
        }
    }

    /**
     * An open container: how many bytes are left inside it, how deep it sits, and the node that
     * opened it. [remaining] is [UNBOUNDED] for the root frame, which the stream itself bounds.
     */
    private class Frame(
        var remaining: Long,
        val depth: Int,
        val owner: IsoBmffBoxNode?,
    )

    companion object {
        /**
         * How deep the walk will nest before it rejects the file.
         *
         * Real-world files nest around half a dozen levels — `moov > trak > mdia > minf > stbl >
         * stsd` — while a hostile or corrupt file can nest without bound. 32 leaves roughly five
         * times the headroom any legitimate file needs, far below the depth at which anything else
         * in the pipeline (JSON metadata, a UI tree) would care, and it costs one stack frame per
         * open container.
         */
        const val DEFAULT_MAX_DEPTH: Int = 32

        /**
         * The box types whose payload is a sequence of further boxes, and the only ones the walk
         * descends into.
         *
         * The set is closed on purpose. Descending into anything else would mean parsing an opaque
         * payload as box headers, so a type must be added here deliberately rather than by accident:
         *
         * - the ISO base media / fragmented-MP4 hierarchy: `moov`, `trak`, `mdia`, `minf`, `stbl`,
         *   `dinf`, `udta`, `edts`, `mvex`, `moof`, `traf`;
         * - the HEIF image structure: `meta`, `iprp`, `ipco`, `sinf`, `schi`.
         *
         * `mdat` is not here and never will be: it holds media samples, not boxes.
         *
         * `meta` is the one container whose payload does not begin with a box header in every writer:
         * QuickTime writes the children immediately, while ISO/IEC 14496-12 writes a 4-byte
         * version/flags field first. The walk tells the two apart by those four bytes — a FullBox
         * header of version 0 and flags 0 is four zero bytes, and the size of a child box is never
         * zero — and skips the field when it is there, so the children are read where they really
         * are instead of being swallowed as one opaque box.
         */
        val CONTAINER_TYPES: Set<String> =
            setOf(
                "moov",
                "trak",
                "mdia",
                "minf",
                "stbl",
                "dinf",
                "udta",
                "edts",
                "moof",
                "traf",
                "mvex",
                "meta",
                "iprp",
                "ipco",
                "sinf",
                "schi",
            )
    }
}

/** "No enclosing boundary is known yet": bounded by the stream itself, or by nothing at all. */
private const val UNBOUNDED: Long = Long.MAX_VALUE
private const val HEADER_SIZE: Int = IsoBmffHeader.HEADER_SIZE

/** The one container whose payload can start with a version/flags field instead of a box header. */
private const val TYPE_META: String = "meta"

/** How wide the version/flags field of a FullBox is. */
private const val VERSION_FLAGS_SIZE: Int = 4

/** The highest version a FullBox of this format is allowed to declare. */
private const val MAX_FULL_BOX_VERSION: Int = 1

/** How wide the `size` field of a box header is. */
private const val CHILD_SIZE_FIELD: Int = 4

/** How wide a 32-bit number is. */
private const val LONG_SIZE: Int = 4

/** Keeps only the low byte, so a signed Kotlin byte reads back as its unsigned value. */
private const val BYTE_MASK: Long = 0xFF

/** Bits in a byte. Every shift in this file moves whole bytes. */
private const val BYTE_BITS: Int = 8

/** The smallest a box can be: its own header and nothing else. */
private const val MINIMUM_BOX_SIZE: Long = 8

/** The byte every field of a version-0, flags-0 FullBox holds. */
private const val ZERO_BYTE: Byte = 0
