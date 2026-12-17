package com.metaexorcist.data.iso

import okio.Buffer

/** A half-open byte range `[start, endExclusive)` in the original file. */
internal data class SampleRange(
    val start: Long,
    val endExclusive: Long,
)

/**
 * Recognises telemetry tracks and locates the bytes of their samples in `mdat`.
 *
 * ## What counts as telemetry
 *
 * The plan's `T1` names `gpmd`, `djmd`, `mett` and `subt`. The first three are sample entry types
 * (GoPro GPMF, DJI telemetry, Parrot Anafi timed metadata); `subt` is the ISO handler type for
 * subtitles, and drones such as DJI also write GPS into subtitle tracks. A track is therefore
 * telemetry when its `mdia/hdlr` handler is `meta` or `subt`, **or** when any `stsd` sample entry is
 * `gpmd`, `djmd` or `mett`.
 *
 * ## Why the sample tables are read
 *
 * Renaming the `trak` only hides the track from players; the telemetry payload would still sit in
 * `mdat` and could be recovered from the raw bytes. The sample tables (`stsz`/`stz2`, `stsc`,
 * `stco`/`co64`) are the map from sample number to absolute file offset, so they are what lets the
 * file sanitizer overwrite exactly those bytes with zeros.
 */
internal object IsoBmffTelemetry {
    private const val TYPE_TRAK = "trak"
    private const val TYPE_MDIA = "mdia"
    private const val TYPE_HDLR = "hdlr"
    private const val TYPE_MINF = "minf"
    private const val TYPE_STBL = "stbl"
    private const val TYPE_STSD = "stsd"

    private const val FOURCC_LENGTH = 4
    private const val HANDLER_OFFSET = 8
    private const val STSD_ENTRIES_OFFSET = 8

    private val TELEMETRY_HANDLER_TYPES = setOf("meta", "subt")
    private val TELEMETRY_SAMPLE_ENTRY_TYPES = setOf("gpmd", "djmd", "mett")

    /** Whether [trak] is a telemetry/metadata track that TELEM removes. */
    fun isTelemetryTrack(trak: IsoBmffBox): Boolean =
        if (trak.type != TYPE_TRAK) {
            false
        } else {
            val mdia = singleChild(trak, TYPE_MDIA)
            val handler = mdia?.let { singleChild(it, TYPE_HDLR) }?.let(::handlerType)
            val stsd =
                mdia
                    ?.let { singleChild(it, TYPE_MINF) }
                    ?.let { singleChild(it, TYPE_STBL) }
                    ?.let { singleChild(it, TYPE_STSD) }
            val entryIsTelemetry = stsd?.let(::sampleEntryTypes)?.any { it in TELEMETRY_SAMPLE_ENTRY_TYPES } == true
            handler in TELEMETRY_HANDLER_TYPES || entryIsTelemetry
        }

    /**
     * The byte ranges of every sample in [trak]; empty only when the track explicitly declares zero
     * samples. A telemetry track without its sample-location table is refused instead of assumed
     * empty, so no sample bytes can survive a reported clean.
     */
    fun sampleRanges(trak: IsoBmffBox): List<SampleRange> =
        stblOf(trak)?.let(IsoBmffSampleTables::ranges)
            ?: throw IsoBmffParseException(
                "Track has no 'mdia/minf/stbl' box, so its samples cannot be located",
            )

    private fun stblOf(trak: IsoBmffBox): IsoBmffBox? =
        if (trak.type != TYPE_TRAK) {
            null
        } else {
            singleChild(trak, TYPE_MDIA)
                ?.let { singleChild(it, TYPE_MINF) }
                ?.let { singleChild(it, TYPE_STBL) }
        }

    private fun childrenOf(box: IsoBmffBox): List<IsoBmffBox> =
        IsoBmffBoxSequence.readAll(Buffer().write(box.payload), boundedBy = box.payload.size.toLong())

    /**
     * The one child of [type] inside [box], or `null`. More than one is refused: picking the first
     * would leave an ignored sibling's structure describing bytes that survive a reported clean.
     */
    private fun singleChild(
        box: IsoBmffBox,
        type: String,
    ): IsoBmffBox? {
        val matches = childrenOf(box).filter { it.type == type }
        if (matches.size > 1) {
            telemetryFail(
                "Box '${box.type}' contains ${matches.size} '$type' children; " +
                    "ambiguous track hierarchy cannot be rewritten safely",
            )
        }
        return matches.firstOrNull()
    }

    private fun handlerType(hdlr: IsoBmffBox): String? =
        if (hdlr.payload.size < HANDLER_OFFSET + FOURCC_LENGTH) {
            null
        } else {
            hdlr.payload.copyOfRange(HANDLER_OFFSET, HANDLER_OFFSET + FOURCC_LENGTH)
                .toString(Charsets.ISO_8859_1)
        }

    /**
     * Every sample entry type in [stsd], decoded with [IsoBmffHeader] so an entry that declares
     * `size == 1` plus `largesize` is classified like an ordinary-size one. Malformed entries are
     * refused rather than treated as non-telemetry, which would let a telemetry track survive clean.
     */
    private fun sampleEntryTypes(stsd: IsoBmffBox): List<String> {
        val payload = stsd.payload
        if (payload.size < STSD_ENTRIES_OFFSET) {
            telemetryFail(
                "Box 'stsd' carries ${payload.size} payload bytes, too short for its version and entry count",
            )
        }
        val source = Buffer().write(payload)
        source.skip(STSD_ENTRIES_OFFSET.toLong())
        val types = mutableListOf<String>()
        while (!source.exhausted()) {
            if (source.size < IsoBmffBox.HEADER_SIZE) {
                telemetryFail(
                    "Sample entry inside 'stsd' is truncated: ${source.size} byte(s) left for a box header",
                )
            }
            val header = IsoBmffHeader.read(source)
            val available = source.size
            if (header.extendsToEnd || header.declaredSize < header.headerSize || header.payloadSize > available) {
                telemetryFail(
                    "Malformed sample entry '${header.type}' inside 'stsd': declares ${header.declaredSize} " +
                        "bytes with a ${header.headerSize}-byte header and $available payload bytes available",
                )
            }
            types.add(header.type)
            source.skip(header.payloadSize)
        }
        return types
    }
}

private fun telemetryFail(message: String): Nothing = throw IsoBmffParseException(message)
