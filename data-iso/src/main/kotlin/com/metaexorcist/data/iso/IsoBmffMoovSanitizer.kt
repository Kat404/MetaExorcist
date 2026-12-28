package com.metaexorcist.data.iso

import okio.Buffer

/** Result of sanitizing one `moov`: the rewritten box and the telemetry sample ranges it pointed at. */
internal data class SanitizedMoov(
    val moov: IsoBmffBox,
    val telemetryRanges: List<SampleRange>,
    val removed: Set<String> = emptySet(),
)

/**
 * Strips the metadata out of a `moov` box and zeroes the timestamps that say when and where a video
 * was recorded.
 *
 * Three passes, all driven by box type rather than by path:
 *
 * - **Removal.** Every `meta` and every `udta` is dropped wherever it appears — directly under `moov`,
 *   under a `trak`, at any depth. These are the boxes that carry the GPS trail, the device name and
 *   the authoring tool. This is the whole reason the product exists, so the rule is by depth and not
 *   by a list of known locations.
 * - **Zeroing.** Every `mvhd`, `tkhd` and `mdhd` gets its `creation_time` and `modification_time`
 *   overwritten with zeros, and nothing else. `timescale`, `duration`, `track_ID` and `language` sit
 *   right next to those fields and must survive, because rewriting them is what turns a playable file
 *   into a broken one.
 * - **Encoder name.** Every visual sample entry in an `stsd` gets its 32-byte `compressorname` blanked.
 *   It names the encoder that produced the track — `Lavc libx264` — which is an authoring-tool
 *   fingerprint and not a metadata box, so the two passes above are structurally unable to reach it.
 *   See [blankEncoderNames] for why the type list that guards it is closed on purpose.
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
internal object IsoBmffMoovSanitizer {
    /** The one box this object accepts. */
    private const val TYPE_MOOV = "moov"

    /** The track container checked against TELEM before it is recursed into. */
    internal const val TYPE_TRAK = "trak"

    /** The box that replaces an excised telemetry track without moving any later byte. */
    private const val TYPE_FREE = "free"

    /** `size == 1` defers the real length to the 64-bit `largesize` field. Mirrors `IsoBmffHeader`. */
    private const val LARGESIZE_MARKER = 1L

    /** `size == 0` means "runs to the end of the enclosing scope", which inside `moov` means absorbing its siblings. */
    private const val SIZE_TO_END = 0L

    /** Where the version byte sits in an `mvhd`, `tkhd` or `mdhd` payload. */
    private const val VERSION_OFFSET = 0

    /** Where both timestamps start, in every version. */
    private const val TIMESTAMP_OFFSET = 4

    private const val VERSION_0_WIDTH = 4
    private const val VERSION_1_WIDTH = 8

    /** The sample description box: a version/flags header followed by the sample entries themselves. */
    internal const val TYPE_STSD = "stsd"

    /** Width of the big-endian `size` field every box header starts with. */
    private const val SIZE_FIELD_LENGTH = 4

    /** Width of the four-character type field that follows it. */
    private const val TYPE_FIELD_LENGTH = 4

    /** Keeps only the low byte, so a signed Kotlin byte reads back as its unsigned value. */
    private const val BYTE_MASK = 0xFF

    /** `version/flags`(4) + `entry_count`(4): where the sample entries start inside an `stsd` payload. */
    private const val STSD_ENTRIES_OFFSET = 8

    /** Where `compressorname` sits in a VisualSampleEntry payload, in bytes before that fixed field. */
    private const val SAMPLE_ENTRY_FIXED_FIELDS = 42

    /** `compressorname` is a fixed-width field: one Pascal length byte plus 31 bytes of string and padding. */
    private const val COMPRESSOR_NAME_LENGTH = 32

    /** The smallest a sample entry can be and still contain the whole `compressorname` field. */
    private const val MIN_SAMPLE_ENTRY_SIZE = 8 + SAMPLE_ENTRY_FIXED_FIELDS + COMPRESSOR_NAME_LENGTH

    /**
     * Sample entry types whose payload is an ISO/IEC 14496-12 VisualSampleEntry, and therefore carries
     * `compressorname` at [SAMPLE_ENTRY_FIXED_FIELDS].
     *
     * The list is closed on purpose, and **only** these types are ever blanked. An AudioSampleEntry has
     * no `compressorname`: its fixed fields end at payload byte 20 and everything after that belongs to
     * its extension boxes, so blanking bytes 42 to 73 of an `mp4a` entry would land inside `esds` and
     * destroy the audio configuration. A type nobody has classified here is left untouched, which means
     * the failure mode of an incomplete list is "we missed cleaning a field", never "we corrupted the
     * file".
     */
    internal val VISUAL_SAMPLE_ENTRY_TYPES =
        setOf(
            // ISO/IEC 14496-15 AVC and its revisions
            "avc1", "avc2", "avc3", "avc4",
            // ISO/IEC 14496-12 MPEG-4 visual
            "mp4v",
            // HEVC, per ISO/IEC 23008-2
            "hev1", "hvc1", "hvm1",
            // VP8, VP9 and AV1
            "vp08", "vp09", "av01", "av1f",
            // Dolby Vision
            "dvav", "dva1", "dvh1", "dvhe",
            // Multiview and encrypted visual entries
            "mvc1", "mvc2", "encv",
        )

    /**
     * Boxes that only ever carry metadata about the file or the device that made it.
     *
     * `uuid` is included because XMP in MP4/MOV travels in a `uuid` box (Adobe's XMP UUID); leaving
     * it inside `moov` copied the identity metadata verbatim while the facade still reported clean.
     */
    internal val REMOVED_TYPES = setOf("meta", "udta", "uuid")

    /** Boxes whose first fields are the recording timestamps. */
    internal val TIMESTAMP_TYPES = setOf("mvhd", "tkhd", "mdhd")

    /**
     * Returns a rebuilt `moov` with every [REMOVED_TYPES] box gone from it at any depth and every
     * timestamp in it zeroed. The standalone method does not hide telemetry tracks: it has no return
     * value for their sample ranges, so excising them here would leave recoverable samples behind an
     * apparently cleaned movie box. Whole-file callers use [sanitizeWithTelemetry].
     *
     * The result is never larger than [moov] and is smaller whenever anything was removed. See the
     * class documentation for why placing it back in a file is `ISO-1.5`'s problem and not this one's.
     *
     * @throws IsoBmffParseException if a child declares `size == 0`, if a header box declares a
     *   version above 1, or if a header box payload is too short for the layout its version implies.
     */
    fun sanitize(moov: IsoBmffBox): IsoBmffBox = sanitizeInternal(moov, exciseTelemetry = false).moov

    /**
     * The same pass as [sanitize], plus TELEM: every telemetry `trak` is replaced by a zeroed
     * `free` box of the same total size, and the sample ranges that track named are returned so the
     * file sanitizer can zero those bytes in `mdat`.
     */
    internal fun sanitizeWithTelemetry(moov: IsoBmffBox): SanitizedMoov =
        sanitizeInternal(moov, exciseTelemetry = true)

    private fun sanitizeInternal(
        moov: IsoBmffBox,
        exciseTelemetry: Boolean,
    ): SanitizedMoov {
        require(moov.type == TYPE_MOOV) { "Only a '$TYPE_MOOV' box can be sanitized, got '${moov.type}'" }
        // The `moov` is a top-level box, so its children sit at depth 2 — the same depth the tree
        // reader would give them.
        val context = SanitizeContext(exciseTelemetry = exciseTelemetry)
        val children = sanitizeChildren(moov.payload, depth = 2, context = context)
        val rebuilt = if (children.changed) rebuild(moov, payloadOf(children.boxes)) else moov
        if (exciseTelemetry) refuseRetainedOverlap(context.telemetryRanges, context.retainedTracks)
        return SanitizedMoov(rebuilt, context.telemetryRanges, context.removed)
    }

    /**
     * Rebuilds the direct children of one container payload, recursing into anything that nests.
     *
     * [depth] is the depth of the boxes in [payload]. The cap is [IsoBmffTreeReader.DEFAULT_MAX_DEPTH],
     * the same one the tree reader uses, and the two refuse the same depths: a limit that only one
     * of the two applies is a limit that does not exist, because then one pass says the file is fine
     * and the other says it is broken.
     *
     * Without a cap, a file nested ten thousand levels deep took the JVM stack with it, and what
     * escaped was a `StackOverflowError` — an `Error`, not an exception — which the facade caught as
     * `Throwable` and reported as a *read* failure.
     */
    internal fun sanitizeChildren(
        payload: ByteArray,
        depth: Int,
        context: SanitizeContext,
    ): SanitizedChildren {
        // Nothing to read, so there is no depth to exceed: the limit is about what gets read, and a
        // container that sits exactly at the limit with no children is a file the reader accepts too.
        if (payload.isEmpty()) return SanitizedChildren(emptyList(), changed = false)
        if (depth > IsoBmffTreeReader.DEFAULT_MAX_DEPTH) {
            throw IsoBmffParseException(
                "Boxes inside '$TYPE_MOOV' nest deeper than the " +
                    "${IsoBmffTreeReader.DEFAULT_MAX_DEPTH} level limit",
            )
        }
        val kept = mutableListOf<IsoBmffBox>()
        var changed = false
        for (child in IsoBmffBoxSequence.readAll(Buffer().write(payload), boundedBy = payload.size.toLong())) {
            if (child.size == SIZE_TO_END) {
                throw IsoBmffParseException(
                    "Box '${child.type}' inside '$TYPE_MOOV' declares size 0, so it would absorb every " +
                        "sibling after it; a structure that ambiguous cannot be rewritten safely",
                )
            }
            val result = sanitizeChild(child, depth, context)
            result.box?.let(kept::add)
            if (result.changed) changed = true
        }
        return SanitizedChildren(kept, changed)
    }

    internal fun refuseRetainedOverlap(
        telemetryRanges: List<SampleRange>,
        retainedTracks: List<IsoBmffBox>,
    ) {
        if (telemetryRanges.isEmpty()) return
        val retainedRanges = retainedTracks.flatMap(IsoBmffTelemetry::sampleRanges)
        SampleRanges.validateNoRetainedOverlap(SampleRanges.merge(telemetryRanges), retainedRanges)
    }

    /**
     * A `free` box with the exact total size of [original] and a zeroed payload.
     *
     * Replacing a telemetry `trak` in place keeps `moov`'s length and every later byte where it was;
     * zeroing the payload wipes the track name, handler and sample tables that used to live there.
     */
    internal fun zeroedFree(original: IsoBmffBox): IsoBmffBox =
        rebuild(original.copy(type = TYPE_FREE, extendedType = null), ByteArray(original.payload.size))

    /**
     * How wide both timestamps are in a header box whose payload declares [version]-byte fields.
     *
     * Rejecting an unknown version here instead of guessing is deliberate: rewriting a box whose
     * layout is unknown would corrupt the very fields this tool exists to protect.
     *
     * @throws IsoBmffParseException if the payload declares no version, or a version above 1.
     */
    private fun versionWidth(
        type: String,
        payload: ByteArray,
    ): Int {
        if (payload.isEmpty()) {
            throw IsoBmffParseException("Box '$type' has an empty payload, so it declares no version")
        }
        val version = payload[VERSION_OFFSET].toInt() and BYTE_MASK
        return when (version) {
            0 -> VERSION_0_WIDTH
            1 -> VERSION_1_WIDTH
            else ->
                throw IsoBmffParseException(
                    "Box '$type' declares version $version; only 0 and 1 have a known timestamp layout",
                )
        }
    }

    /**
     * Returns a copy of [box]'s payload with both timestamps zeroed and every other byte untouched.
     *
     * The copy matters: the input box is immutable and shared, and zeroing in place would corrupt it
     * for whatever else is holding it.
     */
    internal fun zeroTimestamps(box: IsoBmffBox): ByteArray {
        val timestampsEnd = TIMESTAMP_OFFSET + 2 * versionWidth(box.type, box.payload)
        if (box.payload.size < timestampsEnd) {
            throw IsoBmffParseException(
                "Box '${box.type}' carries ${box.payload.size} payload bytes but its version needs " +
                    "at least $timestampsEnd to hold both timestamps",
            )
        }
        val alreadyZero = (TIMESTAMP_OFFSET until timestampsEnd).all { box.payload[it] == 0.toByte() }
        if (alreadyZero) return box.payload
        return box.payload.copyOf().apply { fill(0, TIMESTAMP_OFFSET, timestampsEnd) }
    }

    /**
     * Blanks the `compressorname` field of every visual sample entry inside an [TYPE_STSD] payload.
     *
     * The field names the tool that encoded the track — `Lavc libx264` and friends — and it is the
     * authoring-tool fingerprint this product exists to remove. It is **not** in any metadata box, so
     * dropping `meta` and `udta` can never reach it; it lives in the sample description, at payload
     * offset 42 of a VisualSampleEntry, as a fixed 32-byte field whose first byte is a Pascal length.
     *
     * That offset is verified against a real file rather than taken from memory: reading the generated
     * fixture field by field, this layout predicts `width` 160 and `height` 120 for the `avc1` entry,
     * and `ffprobe` independently reports exactly 160 by 120. [VISUAL_SAMPLE_ENTRY_TYPES] is what keeps
     * the same offset safe to apply, because audio entries have no such field.
     *
     * An entry whose declared size does not fit the payload ends the walk rather than throwing: a
     * truncated `stsd` should still get the entries that are readable cleaned, not fail outright.
     */
    internal fun blankEncoderNames(stsd: IsoBmffBox): ByteArray {
        val original = stsd.payload
        val ranges = mutableListOf<IntRange>()
        var offset = STSD_ENTRIES_OFFSET
        while (offset + IsoBmffBox.HEADER_SIZE <= original.size) {
            val size = sizeAt(original, offset)
            if (size < IsoBmffBox.HEADER_SIZE || size > original.size - offset) break
            val typeAt = offset + SIZE_FIELD_LENGTH
            val type = original.copyOfRange(typeAt, typeAt + TYPE_FIELD_LENGTH).toString(Charsets.ISO_8859_1)
            if (type in VISUAL_SAMPLE_ENTRY_TYPES && size >= MIN_SAMPLE_ENTRY_SIZE) {
                val start = offset + IsoBmffBox.HEADER_SIZE + SAMPLE_ENTRY_FIXED_FIELDS
                val range = start until start + COMPRESSOR_NAME_LENGTH
                if (range.any { original[it] != 0.toByte() }) ranges += range
            }
            offset += size.toInt()
        }
        if (ranges.isEmpty()) return original
        val payload = original.copyOf()
        for (range in ranges) payload.fill(0, range.first, range.last + 1)
        return payload
    }

    internal fun payloadOf(boxes: List<IsoBmffBox>): ByteArray =
        Buffer().apply { IsoBmffBoxSequence.writeAll(boxes, this) }.readByteArray()

    /**
     * Reissues [original] around a new [payload], recomputing the declared size and keeping the header
     * form it was read with: a box that arrived with a 64-bit `largesize` must not leave as a 32-bit
     * one, or the file it goes back into changes shape in a way nobody asked for.
     */
    internal fun rebuild(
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

internal data class SanitizedChildren(
    val boxes: List<IsoBmffBox>,
    val changed: Boolean,
)

/** Mutable accumulators of one `moov` pass: sample ranges, retained tracks and the report record. */
internal class SanitizeContext(
    val exciseTelemetry: Boolean,
    val telemetryRanges: MutableList<SampleRange> = mutableListOf(),
    val retainedTracks: MutableList<IsoBmffBox> = mutableListOf(),
    val removed: MutableSet<String> = mutableSetOf(),
)

private data class ChildResult(
    val box: IsoBmffBox?,
    val changed: Boolean,
)

private fun sanitizeChild(
    child: IsoBmffBox,
    depth: Int,
    context: SanitizeContext,
): ChildResult {
    if (context.exciseTelemetry && child.type == IsoBmffMoovSanitizer.TYPE_TRAK) {
        if (IsoBmffTelemetry.isTelemetryTrack(child)) {
            context.telemetryRanges += IsoBmffTelemetry.sampleRanges(child)
            context.removed += "mp4.telemetry_track"
            return ChildResult(IsoBmffMoovSanitizer.zeroedFree(child), changed = true)
        }
        context.retainedTracks.add(child)
    }
    return when {
        child.type in IsoBmffMoovSanitizer.REMOVED_TYPES -> {
            context.removed +=
                when (child.type) {
                    "meta" -> "mp4.meta"
                    "udta" -> "mp4.udta"
                    else -> "mp4.uuid"
                }
            ChildResult(null, changed = true)
        }
        child.type in IsoBmffMoovSanitizer.TIMESTAMP_TYPES -> {
            val result = timestampResult(child)
            if (result.changed) context.removed += "mp4.timestamps"
            result
        }
        child.type == IsoBmffMoovSanitizer.TYPE_STSD -> {
            val result = stsdResult(child)
            if (result.changed) context.removed += "mp4.encoder_name"
            result
        }
        child.type in IsoBmffTreeReader.CONTAINER_TYPES -> {
            val nested =
                IsoBmffMoovSanitizer.sanitizeChildren(child.payload, depth + 1, context)
            if (nested.changed) {
                ChildResult(
                    IsoBmffMoovSanitizer.rebuild(child, IsoBmffMoovSanitizer.payloadOf(nested.boxes)),
                    changed = true,
                )
            } else {
                ChildResult(child, changed = false)
            }
        }
        else -> ChildResult(child, changed = false)
    }
}

private fun timestampResult(child: IsoBmffBox): ChildResult {
    val updated = IsoBmffMoovSanitizer.zeroTimestamps(child)
    return if (updated.contentEquals(child.payload)) {
        ChildResult(child, changed = false)
    } else {
        ChildResult(IsoBmffMoovSanitizer.rebuild(child, updated), changed = true)
    }
}

private fun stsdResult(child: IsoBmffBox): ChildResult {
    val updated = IsoBmffMoovSanitizer.blankEncoderNames(child)
    return if (updated.contentEquals(child.payload)) {
        ChildResult(child, changed = false)
    } else {
        ChildResult(IsoBmffMoovSanitizer.rebuild(child, updated), changed = true)
    }
}

private const val BYTE_MASK_LONG = 0xFFL
private const val SHIFT_3_BYTES = 24
private const val SHIFT_2_BYTES = 16
private const val SHIFT_1_BYTE = 8
private const val FIRST_BYTE_OFFSET = 1
private const val SECOND_BYTE_OFFSET = 2
private const val THIRD_BYTE_OFFSET = 3

private fun sizeAt(
    payload: ByteArray,
    offset: Int,
): Long =
    ((payload[offset].toLong() and BYTE_MASK_LONG) shl SHIFT_3_BYTES) or
        ((payload[offset + FIRST_BYTE_OFFSET].toLong() and BYTE_MASK_LONG) shl SHIFT_2_BYTES) or
        ((payload[offset + SECOND_BYTE_OFFSET].toLong() and BYTE_MASK_LONG) shl SHIFT_1_BYTE) or
        (payload[offset + THIRD_BYTE_OFFSET].toLong() and BYTE_MASK_LONG)
