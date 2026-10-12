package com.metaexorcist.data.iso

import okio.Buffer

/**
 * Strips the metadata out of a `moov` box and zeroes the timestamps that say when and where a video
 * was recorded.
 *
 * Two passes, both recursive, both driven by box type rather than by path:
 *
 * - **Removal.** Every `meta` and every `udta` is dropped wherever it appears — directly under `moov`,
 *   under a `trak`, at any depth. These are the boxes that carry the GPS trail, the device name and
 *   the authoring tool. This is the whole reason the product exists, so the rule is by depth and not
 *   by a list of known locations.
 * - **Zeroing.** Every `mvhd`, `tkhd` and `mdhd` gets its `creation_time` and `modification_time`
 *   overwritten with zeros, and nothing else. `timescale`, `duration`, `track_ID` and `language` sit
 *   right next to those fields and must survive, because rewriting them is what turns a playable file
 *   into a broken one.
 *
 * ## Timestamp layout, and how much of it is verified
 *
 * All three header boxes start their payload with a one-byte version followed by three flag bytes,
 * then the two timestamps:
 *
 * | version | `creation_time` | `modification_time` | width of each |
 * |---|---|---|---|
 * | 0 | payload offset 4 | payload offset 8 | 4 bytes |
 * | 1 | payload offset 4 | payload offset 12 | 8 bytes |
 *
 * The version 0 row was **verified against a real file**: the generated `moov-metadata.mp4` fixture
 * reads `00 00 00 00 00 00 00 00 00 00 03 e8` across payload bytes 4 to 16, which is two zeroed
 * timestamps followed by a timescale of 1000 — and 1000 is what the fixture's own duration confirms.
 * The version 1 row follows the same rule with a width of 8; it comes from the specification and is
 * **not verified against any file in this repository**, because the fixture generator runs with
 * `-bitexact` and no fixture here carries version 1 headers.
 *
 * A version above 1 is rejected rather than guessed at. Rewriting a box whose layout is unknown
 * would corrupt the very fields this tool exists to protect.
 *
 * ## The result is deliberately smaller — read this before using it
 *
 * Removing boxes can only shrink `moov`. On `moov-metadata.mp4` that is 346 bytes of `meta` plus 354
 * bytes of `udta`, so the returned box is 700 bytes shorter than the one handed in.
 *
 * That is safe to put back **only** when `mdat` precedes `moov`. When `moov` comes first, shrinking
 * it slides every later byte backwards and the `stco`/`co64` chunk offsets inside it no longer point
 * at the samples they name — the file corrupts silently, with no error from any decoder that trusts
 * its index. Restoring the original size with a `free` box is therefore not an optimization but the
 * thing that makes the output sound, and it belongs to `ISO-1.5`, not here. Nothing in this object
 * assembles a file; it returns one box.
 *
 * ## Bound
 *
 * The whole `moov` payload is held in memory, which is exactly the bounded region constraint D6 and
 * acceptance criterion 8 allow: `moov` is small next to the media, while `mdat` is the box that can
 * run to gigabytes. This object never touches `mdat` — it is not in
 * [IsoBmffTreeReader.CONTAINER_TYPES], so the recursion cannot descend into it.
 *
 * ## Rejections
 *
 * Malformed structures raise [IsoBmffParseException], the module's technical failure. Mapping that
 * onto a user-facing `SanitizationError` is the use case's job, never this layer's.
 */
object IsoBmffMoovSanitizer {
    /** The one box this object accepts. */
    private const val TYPE_MOOV = "moov"

    /** `size == 1` defers the real length to the 64-bit `largesize` field. Mirrors `IsoBmffHeader`, which is internal. */
    private const val LARGESIZE_MARKER = 1L

    /** `size == 0` means "runs to the end of the enclosing scope", which inside `moov` means absorbing its siblings. */
    private const val SIZE_TO_END = 0L

    /** Where the version byte sits in an `mvhd`, `tkhd` or `mdhd` payload. */
    private const val VERSION_OFFSET = 0

    /** Where both timestamps start, in every version. */
    private const val TIMESTAMP_OFFSET = 4

    private const val VERSION_0_WIDTH = 4
    private const val VERSION_1_WIDTH = 8

    /** Boxes that only ever carry metadata about the file or the device that made it. */
    private val REMOVED_TYPES = setOf("meta", "udta")

    /** Boxes whose first fields are the recording timestamps. */
    private val TIMESTAMP_TYPES = setOf("mvhd", "tkhd", "mdhd")

    /**
     * Returns a rebuilt `moov` with every [REMOVED_TYPES] box gone from it at any depth and every
     * timestamp in it zeroed.
     *
     * The result is never larger than [moov] and is smaller whenever anything was removed. See the
     * class documentation for why placing it back in a file is `ISO-1.5`'s problem and not this one's.
     *
     * @throws IsoBmffParseException if a child declares `size == 0`, if a header box declares a
     *   version above 1, or if a header box payload is too short for the layout its version implies.
     */
    fun sanitize(moov: IsoBmffBox): IsoBmffBox {
        require(moov.type == TYPE_MOOV) { "Only a '$TYPE_MOOV' box can be sanitized, got '${moov.type}'" }
        return rebuild(moov, payloadOf(sanitizeChildren(moov.payload)))
    }

    /** Rebuilds the direct children of one container payload, recursing into anything that nests. */
    private fun sanitizeChildren(payload: ByteArray): List<IsoBmffBox> {
        val kept = mutableListOf<IsoBmffBox>()
        for (child in IsoBmffBoxSequence.readAll(Buffer().write(payload))) {
            if (child.size == SIZE_TO_END) {
                throw IsoBmffParseException(
                    "Box '${child.type}' inside '$TYPE_MOOV' declares size 0, so it would absorb every " +
                        "sibling after it; a structure that ambiguous cannot be rewritten safely",
                )
            }
            when {
                child.type in REMOVED_TYPES -> Unit
                child.type in TIMESTAMP_TYPES -> kept.add(rebuild(child, zeroTimestamps(child)))
                child.type in IsoBmffTreeReader.CONTAINER_TYPES ->
                    kept.add(rebuild(child, payloadOf(sanitizeChildren(child.payload))))
                else -> kept.add(child)
            }
        }
        return kept
    }

    /**
     * Returns a copy of [box]'s payload with both timestamps zeroed and every other byte untouched.
     *
     * The copy matters: the input box is immutable and shared, and zeroing in place would corrupt it
     * for whatever else is holding it.
     */
    private fun zeroTimestamps(box: IsoBmffBox): ByteArray {
        if (box.payload.isEmpty()) {
            throw IsoBmffParseException("Box '${box.type}' has an empty payload, so it declares no version")
        }
        val version = box.payload[VERSION_OFFSET].toInt() and 0xFF
        val width =
            when (version) {
                0 -> VERSION_0_WIDTH
                1 -> VERSION_1_WIDTH
                else ->
                    throw IsoBmffParseException(
                        "Box '${box.type}' declares version $version; only 0 and 1 have a known timestamp layout",
                    )
            }
        val timestampsEnd = TIMESTAMP_OFFSET + 2 * width
        if (box.payload.size < timestampsEnd) {
            throw IsoBmffParseException(
                "Box '${box.type}' carries ${box.payload.size} payload bytes but version $version " +
                    "needs at least $timestampsEnd to hold both timestamps",
            )
        }
        return box.payload.copyOf().apply { fill(0, TIMESTAMP_OFFSET, timestampsEnd) }
    }

    private fun payloadOf(boxes: List<IsoBmffBox>): ByteArray =
        Buffer().apply { IsoBmffBoxSequence.writeAll(boxes, this) }.readByteArray()

    /**
     * Reissues [original] around a new [payload], recomputing the declared size and keeping the header
     * form it was read with: a box that arrived with a 64-bit `largesize` must not leave as a 32-bit
     * one, or the file it goes back into changes shape in a way nobody asked for.
     */
    private fun rebuild(
        original: IsoBmffBox,
        payload: ByteArray,
    ): IsoBmffBox {
        val totalSize = original.headerSize.toLong() + payload.size
        return if (original.largesize != null) {
            IsoBmffBox(
                size = LARGESIZE_MARKER,
                type = original.type,
                largesize = totalSize,
                extendedType = original.extendedType,
                payload = payload,
            )
        } else {
            IsoBmffBox(
                size = totalSize,
                type = original.type,
                extendedType = original.extendedType,
                payload = payload,
            )
        }
    }
}