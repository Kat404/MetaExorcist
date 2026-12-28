package com.metaexorcist.data.iso

import okio.Buffer

/** A half-open byte range `[start, endExclusive)` in the original file. */
internal data class SampleRange(
    val start: Long,
    val endExclusive: Long,
)

/** One `stsd` sample entry: its type and the data reference it points at (1-based). */
private data class SampleEntry(
    val type: String,
    val dataReferenceIndex: Int,
)

/** One `dref` entry: whether its media data lives in this same file. */
private data class DataReference(
    val selfContained: Boolean,
    val emptyLocation: Boolean,
)

/**
 * Recognises telemetry tracks and locates the bytes of their samples in `mdat`.
 *
 * ## What counts as telemetry
 *
 * The plan's `T1` names `gpmd`, `djmd`, `mett` and `subt`. The first three are sample entry types
 * (GoPro GPMF, DJI telemetry, Parrot Anafi timed metadata); `subt` is the ISO handler type for
 * subtitles, and drones such as DJI also write GPS into subtitle tracks. A track is therefore
 * telemetry when its `mdia/hdlr` handler is `meta` or `subt`, **or** when the sample descriptions
 * its chunks actually select (via `stsc`) are `gpmd`, `djmd` or `mett`. An unused telemetry entry
 * declared in `stsd` does not erase a track whose active description is video or audio.
 *
 * ## Why the sample tables are read
 *
 * Renaming the `trak` only hides the track from players; the telemetry payload would still sit in
 * `mdat` and could be recovered from the raw bytes. The sample tables (`stsz`/`stz2`, `stsc`,
 * `stco`/`co64`) are the map from sample number to absolute file offset, so they are what lets the
 * file sanitizer overwrite exactly those bytes with zeros. Before that mask is authorised, the
 * active descriptions' `dinf/dref` entries must prove the samples are local to this file.
 */
internal object IsoBmffTelemetry {
    private const val TYPE_TRAK = "trak"
    private const val TYPE_MDIA = "mdia"
    private const val TYPE_HDLR = "hdlr"
    private const val TYPE_MINF = "minf"
    private const val TYPE_STBL = "stbl"
    private const val TYPE_STSD = "stsd"
    private const val TYPE_DINF = "dinf"
    private const val TYPE_DREF = "dref"
    private const val TYPE_URL = "url "
    private const val TYPE_URN = "urn "

    private const val FOURCC_LENGTH = 4
    private const val HANDLER_OFFSET = 8
    private const val STSD_ENTRIES_OFFSET = 8
    private const val DATA_REFERENCE_INDEX_OFFSET = 6
    private const val SAMPLE_ENTRY_MIN_PAYLOAD = 8
    private const val DREF_HEADER_BYTES = 8
    private const val FULLBOX_LENGTH = 4
    private const val UINT16_BYTES = 2
    private const val UINT32_BYTES = 4
    private const val SELF_CONTAINED_FLAG = 1L

    private val TELEMETRY_HANDLER_TYPES = setOf("meta", "subt")
    private val TELEMETRY_SAMPLE_ENTRY_TYPES = setOf("gpmd", "djmd", "mett")

    /** Sample entry types that carry video or audio and must never be erased as telemetry. */
    private val PRESERVED_MEDIA_SAMPLE_ENTRY_TYPES =
        IsoBmffMoovSanitizer.VISUAL_SAMPLE_ENTRY_TYPES +
            setOf(
                "mp4a", "ac-3", "ec-3", "Opus", "fLaC", "alac", "lpcm", "sowt", "twos",
                "in24", "in32", "fl32", "fl64", "ulaw", "alaw", "samr", "sawb", "enca",
                "mha1", "mhm1", "dtsc", "dtsh", "dtsl", "dtse",
            )

    /** Whether [trak] is a telemetry/metadata track that TELEM removes. */
    fun isTelemetryTrack(trak: IsoBmffBox): Boolean =
        if (trak.type != TYPE_TRAK) {
            false
        } else {
            val mdia = singleChild(trak, TYPE_MDIA)
            val handler = mdia?.let { singleChild(it, TYPE_HDLR) }?.let(::handlerType)
            val handlerIsTelemetry = handler in TELEMETRY_HANDLER_TYPES
            val minf = mdia?.let { singleChild(it, TYPE_MINF) }
            val stbl = minf?.let { singleChild(it, TYPE_STBL) }
            val entries = stbl?.let { singleChild(it, TYPE_STSD) }?.let(::sampleEntries)
            val declaresTelemetry = entries?.any { it.type in TELEMETRY_SAMPLE_ENTRY_TYPES } == true
            val active = activeDescriptions(stbl, entries, handlerIsTelemetry || declaresTelemetry)
            if (handlerIsTelemetry) {
                if (active.any { it.type in PRESERVED_MEDIA_SAMPLE_ENTRY_TYPES }) {
                    telemetryFail(
                        "Telemetry handler track uses an active audiovisual sample description; " +
                            "refusing to erase video or audio",
                    )
                }
                true
            } else {
                classifyByActiveDescriptions(active, declaresTelemetry)
            }
        }

    /**
     * The byte ranges of every sample in [trak]; empty only when the track explicitly declares zero
     * samples. A telemetry track without its sample-location table is refused instead of assumed
     * empty, so no sample bytes can survive a reported clean.
     */
    fun sampleRanges(
        trak: IsoBmffBox,
        requireLocal: Boolean = true,
    ): List<SampleRange> = sampleMap(trak, requireLocal).ranges

    /**
     * The sample map of [trak]. With [allowEmptyLocation] a data reference whose self-contained flag
     * is clear is accepted only when it carries no location string at all (the compatibility some
     * muxers write); an actual external URL/URN is always refused.
     */
    fun sampleMap(
        trak: IsoBmffBox,
        requireLocal: Boolean = true,
        allowEmptyLocation: Boolean = false,
    ): SampleTableMap {
        val minf =
            singleChild(trak, TYPE_MDIA)?.let { singleChild(it, TYPE_MINF) }
                ?: throw IsoBmffParseException(
                    "Track has no 'mdia/minf/stbl' box, so its samples cannot be located",
                )
        val stbl =
            singleChild(minf, TYPE_STBL)
                ?: throw IsoBmffParseException(
                    "Track has no 'mdia/minf/stbl' box, so its samples cannot be located",
                )
        val map = IsoBmffSampleTables.map(stbl)
        if (map.descriptionIndices.isNotEmpty()) {
            val stsd =
                singleChild(stbl, TYPE_STSD)
                    ?: telemetryFail("Telemetry track has samples but no 'stsd' sample description")
            val entries = sampleEntries(stsd)
            if (requireLocal) requireLocalData(minf, entries, map.descriptionIndices, allowEmptyLocation)
        }
        return map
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

    /** The sample entries selected by the chunks' `stsc` description indices, in index order. */
    private fun activeDescriptions(
        stbl: IsoBmffBox?,
        entries: List<SampleEntry>?,
        needed: Boolean,
    ): List<SampleEntry> =
        if (!needed || stbl == null || entries == null) {
            emptyList()
        } else {
            IsoBmffSampleTables.map(stbl).descriptionIndices.map { index ->
                entries.getOrNull(index - 1)
                    ?: telemetryFail("Sample description index $index is outside the ${entries.size} stsd entries")
            }
        }

    private fun classifyByActiveDescriptions(
        active: List<SampleEntry>,
        declaresTelemetry: Boolean,
    ): Boolean {
        val telemetryCount = active.count { it.type in TELEMETRY_SAMPLE_ENTRY_TYPES }
        return if (!declaresTelemetry || telemetryCount == 0) {
            false
        } else if (telemetryCount != active.size) {
            telemetryFail(
                "Track mixes telemetry and non-telemetry active sample descriptions; " +
                    "ambiguous track cannot be erased safely",
            )
        } else {
            true
        }
    }

    /**
     * Refuses a track whose active descriptions use external (or unknown) data references: a chunk
     * offset only names bytes in this file when the selected description is self-contained here.
     */
    private fun requireLocalData(
        minf: IsoBmffBox,
        entries: List<SampleEntry>,
        descriptionIndices: Set<Int>,
        allowEmptyLocation: Boolean,
    ) {
        val dref =
            singleChild(minf, TYPE_DINF)?.let { singleChild(it, TYPE_DREF) }
                ?: telemetryFail(
                    "Telemetry track has samples but no 'dinf/dref' data reference; " +
                        "cannot verify its samples are in this file",
                )
        val references = parseDataReferences(dref)
        for (index in descriptionIndices) {
            val entry =
                entries.getOrNull(index - 1)
                    ?: telemetryFail("Sample description index $index is outside the ${entries.size} stsd entries")
            val reference = references.getOrNull(entry.dataReferenceIndex - 1)
            val local =
                reference != null &&
                    (reference.selfContained || (allowEmptyLocation && reference.emptyLocation))
            if (entry.dataReferenceIndex <= 0 || !local) {
                telemetryFail(
                    "Telemetry sample description '${entry.type}' uses external or invalid data " +
                        "reference ${entry.dataReferenceIndex}; refusing to zero bytes in this file",
                )
            }
        }
    }

    private fun parseDataReferences(dref: IsoBmffBox): List<DataReference> {
        val payload = dref.payload
        if (payload.size < DREF_HEADER_BYTES) {
            telemetryFail("Box 'dref' carries ${payload.size} payload bytes, too short for its entry count")
        }
        val source = Buffer().write(payload)
        source.skip(FULLBOX_LENGTH.toLong())
        val declaredCount = source.readByteArray(UINT32_BYTES.toLong()).toBigEndianLong()
        val references = mutableListOf<DataReference>()
        while (!source.exhausted()) {
            if (source.size < IsoBmffBox.HEADER_SIZE) {
                telemetryFail("Data reference entry inside 'dref' is truncated")
            }
            val header = IsoBmffHeader.read(source)
            val available = source.size
            if (header.extendsToEnd || header.declaredSize < header.headerSize || header.payloadSize > available) {
                telemetryFail("Malformed data reference '${header.type}' inside 'dref'")
            }
            if (header.payloadSize < FULLBOX_LENGTH) {
                telemetryFail("Data reference '${header.type}' has no version/flags field")
            }
            val entryPayload = source.readByteArray(header.payloadSize)
            val fullBox = entryPayload.copyOfRange(0, FULLBOX_LENGTH).toBigEndianLong()
            val supported = header.type == TYPE_URL || header.type == TYPE_URN
            val locationEmpty =
                supported &&
                    entryPayload.copyOfRange(FULLBOX_LENGTH, entryPayload.size).all { it == 0.toByte() }
            references.add(
                DataReference(
                    supported && (fullBox and SELF_CONTAINED_FLAG) != 0L,
                    locationEmpty,
                ),
            )
        }
        if (declaredCount != references.size.toLong()) {
            telemetryFail("Box 'dref' declares $declaredCount entries but carries ${references.size}")
        }
        return references
    }

    /**
     * Every sample entry in [stsd], decoded with [IsoBmffHeader] so an entry that declares
     * `size == 1` plus `largesize` is classified like an ordinary-size one. Malformed entries are
     * refused rather than treated as non-telemetry, which would let a telemetry track survive clean.
     */
    private fun sampleEntries(stsd: IsoBmffBox): List<SampleEntry> {
        val payload = stsd.payload
        if (payload.size < STSD_ENTRIES_OFFSET) {
            telemetryFail(
                "Box 'stsd' carries ${payload.size} payload bytes, too short for its version and entry count",
            )
        }
        val source = Buffer().write(payload)
        source.skip(STSD_ENTRIES_OFFSET.toLong())
        val entries = mutableListOf<SampleEntry>()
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
            if (header.payloadSize < SAMPLE_ENTRY_MIN_PAYLOAD) {
                telemetryFail(
                    "Sample entry '${header.type}' inside 'stsd' has ${header.payloadSize} payload bytes; " +
                        "needs at least $SAMPLE_ENTRY_MIN_PAYLOAD for its data reference index",
                )
            }
            val entryPayload = source.readByteArray(header.payloadSize)
            val dataReferenceIndex =
                entryPayload
                    .copyOfRange(
                        DATA_REFERENCE_INDEX_OFFSET,
                        DATA_REFERENCE_INDEX_OFFSET + UINT16_BYTES,
                    ).toBigEndianLong()
                    .toInt()
            entries.add(SampleEntry(header.type, dataReferenceIndex))
        }
        return entries
    }
}

private fun telemetryFail(message: String): Nothing = throw IsoBmffParseException(message)
