package com.metaexorcist.data.iso

import okio.Buffer

private const val TYPE_COLR = "colr"
private const val HDLR_NAME_OFFSET = 24
private const val COLOR_TYPE_LENGTH = 4
private const val TYPE_FIELD_LENGTH = 4
private const val SIZE_FIELD_LENGTH = 4
private val ICC_COLOR_TYPES = setOf("prof", "rICC")

/** Result of sanitizing one `moov`: the rewritten box and the telemetry sample ranges it pointed at. */
internal data class SanitizedMoov(
    val moov: IsoBmffBox,
    val telemetryRanges: List<SampleRange>,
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
 * - **Encoder name and ICC profile.** Every visual sample entry in an `stsd` gets its 32-byte
 *   `compressorname` blanked, and any ICC `colr` (`prof`/`rICC`) is replaced in place by a same-size
 *   zeroed `free`. `compressorname` names the encoder — `Lavc libx264` — and the ICC profile can carry
 *   a description and copyright; neither lives in a metadata box. `nclc`/`nclx` colour boxes are
 *   preserved because they describe how the picture should render.
 * - **Residual structure.** `hdlr.name` is wiped from offset 24 onward (the handler type stays),
 *   `free`/`skip` payloads inside `moov` are zeroed, and top-level `free`/`skip`/`ID3 ` boxes are
 *   replaced by same-length zeroed `free` boxes.
 *   See [sanitizeStsd] for why the type list that guards it is closed on purpose.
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

    internal const val TYPE_HDLR = "hdlr"

    /** Boxes whose payload is zeroed in place inside `moov`; their type and length stay. */
    internal val ZEROED_PAYLOAD_TYPES = setOf("free", "skip")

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

    /** Full VisualSampleEntry fixed fields (`compressorname` + depth + pre_defined) before its child boxes. */
    private const val VISUAL_ENTRY_CHILDREN_OFFSET = 8 + 78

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
        val telemetryRanges = mutableListOf<SampleRange>()
        val retainedTracks = mutableListOf<IsoBmffBox>()
        val children =
            sanitizeChildren(
                moov.payload,
                depth = 2,
                telemetryRanges,
                retainedTracks,
                exciseTelemetry,
            )
        val rebuilt = if (children.changed) rebuild(moov, payloadOf(children.boxes)) else moov
        if (exciseTelemetry) refuseRetainedOverlap(telemetryRanges, retainedTracks)
        return SanitizedMoov(rebuilt, telemetryRanges)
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
        telemetryRanges: MutableList<SampleRange>,
        retainedTracks: MutableList<IsoBmffBox>,
        exciseTelemetry: Boolean,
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
            val result =
                sanitizeChild(
                    child,
                    depth,
                    telemetryRanges,
                    retainedTracks,
                    exciseTelemetry,
                )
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
     *
     * Inside a visual sample entry, any child `colr` whose colour type is `prof` or `rICC` is replaced
     * by a zeroed `free` of the same size; `nclc`/`nclx` colour descriptions stay untouched.
     */
    internal fun sanitizeStsd(stsd: IsoBmffBox): ByteArray {
        val original = stsd.payload
        val payload = original.copyOf()
        var changed = false
        var offset = STSD_ENTRIES_OFFSET
        while (offset + IsoBmffBox.HEADER_SIZE <= original.size) {
            val size = sizeAt(original, offset)
            if (size < IsoBmffBox.HEADER_SIZE || size > original.size - offset) break
            val typeAt = offset + SIZE_FIELD_LENGTH
            val type = original.copyOfRange(typeAt, typeAt + TYPE_FIELD_LENGTH).toString(Charsets.ISO_8859_1)
            if (type in VISUAL_SAMPLE_ENTRY_TYPES && size >= MIN_SAMPLE_ENTRY_SIZE) {
                val start = offset + IsoBmffBox.HEADER_SIZE + SAMPLE_ENTRY_FIXED_FIELDS
                val range = start until start + COMPRESSOR_NAME_LENGTH
                if (range.any { original[it] != 0.toByte() }) {
                    payload.fill(0, range.first, range.last + 1)
                    changed = true
                }
                val entryEnd = offset + size.toInt()
                if (size >= VISUAL_ENTRY_CHILDREN_OFFSET &&
                    sanitizeEntryChildren(original, payload, offset + VISUAL_ENTRY_CHILDREN_OFFSET, entryEnd)
                ) {
                    changed = true
                }
            }
            offset += size.toInt()
        }
        return if (changed) payload else original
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

private data class ChildResult(
    val box: IsoBmffBox?,
    val changed: Boolean,
)

private fun sanitizeChild(
    child: IsoBmffBox,
    depth: Int,
    telemetryRanges: MutableList<SampleRange>,
    retainedTracks: MutableList<IsoBmffBox>,
    exciseTelemetry: Boolean,
): ChildResult {
    if (exciseTelemetry && child.type == IsoBmffMoovSanitizer.TYPE_TRAK) {
        if (IsoBmffTelemetry.isTelemetryTrack(child)) {
            telemetryRanges += IsoBmffTelemetry.sampleRanges(child)
            return ChildResult(IsoBmffMoovSanitizer.zeroedFree(child), changed = true)
        }
        retainedTracks.add(child)
    }
    return when {
        child.type in IsoBmffMoovSanitizer.REMOVED_TYPES -> ChildResult(null, changed = true)
        child.type in IsoBmffMoovSanitizer.TIMESTAMP_TYPES -> timestampResult(child)
        child.type == IsoBmffMoovSanitizer.TYPE_HDLR -> payloadResult(child, zeroHdlrName(child))
        child.type in IsoBmffMoovSanitizer.ZEROED_PAYLOAD_TYPES -> payloadResult(child, zeroPayload(child))
        child.type == IsoBmffMoovSanitizer.TYPE_STSD -> stsdResult(child)
        child.type in IsoBmffTreeReader.CONTAINER_TYPES -> {
            val nested =
                IsoBmffMoovSanitizer.sanitizeChildren(
                    child.payload,
                    depth + 1,
                    telemetryRanges,
                    retainedTracks,
                    exciseTelemetry,
                )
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

/**
 * Sanitizes the child boxes of one visual sample entry: ICC `colr` becomes a same-size zeroed
 * `free`, and `free`/`skip` payloads are zeroed in place.
 */
private fun sanitizeEntryChildren(
    original: ByteArray,
    payload: ByteArray,
    start: Int,
    end: Int,
): Boolean {
    var changed = false
    var cursor = start
    while (cursor + IsoBmffBox.HEADER_SIZE <= end) {
        val size = sizeAt(original, cursor)
        if (size < IsoBmffBox.HEADER_SIZE || size > end - cursor) break
        val typeAt = cursor + SIZE_FIELD_LENGTH
        val childType = fourccAt(original, typeAt)
        val contentAt = cursor + IsoBmffBox.HEADER_SIZE
        val contentEnd = cursor + size.toInt()
        when {
            childType == TYPE_COLR && isIccColr(original, contentAt, size) -> {
                "free".toByteArray(Charsets.ISO_8859_1).copyInto(payload, typeAt)
                payload.fill(0, contentAt, contentEnd)
                changed = true
            }
            childType in IsoBmffMoovSanitizer.ZEROED_PAYLOAD_TYPES &&
                (contentAt until contentEnd).any { original[it] != 0.toByte() } -> {
                payload.fill(0, contentAt, contentEnd)
                changed = true
            }
        }
        cursor += size.toInt()
    }
    return changed
}

private fun isIccColr(
    bytes: ByteArray,
    colorAt: Int,
    size: Long,
): Boolean =
    size >= IsoBmffBox.HEADER_SIZE + COLOR_TYPE_LENGTH &&
        fourccAt(bytes, colorAt) in ICC_COLOR_TYPES

private fun fourccAt(
    bytes: ByteArray,
    at: Int,
): String = String(bytes, at, TYPE_FIELD_LENGTH, Charsets.ISO_8859_1)

/** Zeroes the `hdlr` name (from offset 24 onward) while keeping the handler type and payload length. */
private fun zeroHdlrName(hdlr: IsoBmffBox): ByteArray {
    val payload = hdlr.payload
    val hasName =
        payload.size > HDLR_NAME_OFFSET &&
            (HDLR_NAME_OFFSET until payload.size).any { payload[it] != 0.toByte() }
    return if (hasName) payload.copyOf().apply { fill(0, HDLR_NAME_OFFSET, payload.size) } else payload
}

private fun timestampResult(child: IsoBmffBox): ChildResult =
    payloadResult(child, IsoBmffMoovSanitizer.zeroTimestamps(child))

private fun stsdResult(child: IsoBmffBox): ChildResult =
    payloadResult(child, IsoBmffMoovSanitizer.sanitizeStsd(child))

private fun zeroPayload(child: IsoBmffBox): ByteArray =
    if (child.payload.all { it == 0.toByte() }) child.payload else ByteArray(child.payload.size)

private fun payloadResult(
    child: IsoBmffBox,
    updated: ByteArray,
): ChildResult =
    if (updated.contentEquals(child.payload)) {
        ChildResult(child, changed = false)
    } else {
        ChildResult(IsoBmffMoovSanitizer.rebuild(child, updated), changed = true)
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
