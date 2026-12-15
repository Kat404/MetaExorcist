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
    private const val SIZE_FIELD_LENGTH = 4
    private const val ENTRY_TYPE_OFFSET = SIZE_FIELD_LENGTH
    private const val BYTE_MASK = 0xFF
    private const val SHIFT_24 = 24
    private const val SHIFT_16 = 16
    private const val SHIFT_8 = 8
    private const val THIRD_BYTE_OFFSET = 3
    private const val SECOND_BYTE_OFFSET = 2
    private const val FIRST_BYTE_OFFSET = 1

    private val TELEMETRY_HANDLER_TYPES = setOf("meta", "subt")
    private val TELEMETRY_SAMPLE_ENTRY_TYPES = setOf("gpmd", "djmd", "mett")

    /** Whether [trak] is a telemetry/metadata track that TELEM removes. */
    fun isTelemetryTrack(trak: IsoBmffBox): Boolean =
        if (trak.type != TYPE_TRAK) {
            false
        } else {
            childOf(trak, TYPE_MDIA)?.let(::isTelemetryMedia) ?: false
        }

    /** The byte ranges of every sample in [trak], in sample order; empty when it has no samples. */
    fun sampleRanges(trak: IsoBmffBox): List<SampleRange> =
        stblOf(trak)?.let(IsoBmffSampleTables::ranges).orEmpty()

    private fun isTelemetryMedia(mdia: IsoBmffBox): Boolean {
        val children = childrenOf(mdia)
        val handler = children.firstOrNull { it.type == TYPE_HDLR }?.let(::handlerType)
        return handler in TELEMETRY_HANDLER_TYPES || hasTelemetryEntry(children)
    }

    private fun hasTelemetryEntry(mdiaChildren: List<IsoBmffBox>): Boolean =
        mdiaChildren
            .firstOrNull { it.type == TYPE_MINF }
            ?.let { childOf(it, TYPE_STBL) }
            ?.let { childOf(it, TYPE_STSD) }
            ?.let { sampleEntryTypes(it).any { type -> type in TELEMETRY_SAMPLE_ENTRY_TYPES } } == true

    private fun stblOf(trak: IsoBmffBox): IsoBmffBox? =
        if (trak.type != TYPE_TRAK) {
            null
        } else {
            childOf(trak, TYPE_MDIA)
                ?.let { childOf(it, TYPE_MINF) }
                ?.let { childOf(it, TYPE_STBL) }
        }

    private fun childrenOf(box: IsoBmffBox): List<IsoBmffBox> =
        IsoBmffBoxSequence.readAll(Buffer().write(box.payload), boundedBy = box.payload.size.toLong())

    private fun childOf(
        box: IsoBmffBox,
        type: String,
    ): IsoBmffBox? = childrenOf(box).firstOrNull { it.type == type }

    private fun handlerType(hdlr: IsoBmffBox): String? =
        if (hdlr.payload.size < HANDLER_OFFSET + FOURCC_LENGTH) {
            null
        } else {
            hdlr.payload.copyOfRange(HANDLER_OFFSET, HANDLER_OFFSET + FOURCC_LENGTH)
                .toString(Charsets.ISO_8859_1)
        }

    private fun sampleEntryTypes(stsd: IsoBmffBox): List<String> {
        val payload = stsd.payload
        val types = mutableListOf<String>()
        var offset = STSD_ENTRIES_OFFSET
        while (offset + IsoBmffBox.HEADER_SIZE <= payload.size) {
            val size = u32(payload, offset)
            if (size < IsoBmffBox.HEADER_SIZE || size > payload.size - offset) break
            val typeAt = offset + ENTRY_TYPE_OFFSET
            types.add(payload.copyOfRange(typeAt, typeAt + FOURCC_LENGTH).toString(Charsets.ISO_8859_1))
            offset += size.toInt()
        }
        return types
    }

    private fun u32(
        payload: ByteArray,
        offset: Int,
    ): Long =
        ((payload[offset].toLong() and BYTE_MASK.toLong()) shl SHIFT_24) or
            ((payload[offset + FIRST_BYTE_OFFSET].toLong() and BYTE_MASK.toLong()) shl SHIFT_16) or
            ((payload[offset + SECOND_BYTE_OFFSET].toLong() and BYTE_MASK.toLong()) shl SHIFT_8) or
            (payload[offset + THIRD_BYTE_OFFSET].toLong() and BYTE_MASK.toLong())
}
