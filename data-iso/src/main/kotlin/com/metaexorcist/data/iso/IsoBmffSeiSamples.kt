package com.metaexorcist.data.iso

import okio.Buffer

/** One retained video sample chunk that may carry SEI NAL units, with its NAL prefix width. */
internal data class SeiSample(
    val range: SampleRange,
    val nalLengthSize: Int,
    val hevc: Boolean,
)

private data class VideoNalLayout(
    val nalLengthSize: Int,
    val hevc: Boolean,
)

/** Locates the samples of retained H.264/HEVC video tracks so their SEI messages can be zeroed. */
internal object IsoBmffSeiSamples {
    private const val TYPE_MDIA = "mdia"
    private const val TYPE_HDLR = "hdlr"
    private const val TYPE_MINF = "minf"
    private const val TYPE_STBL = "stbl"
    private const val TYPE_STSD = "stsd"
    private const val HANDLER_OFFSET = 8
    private const val FOURCC_LENGTH = 4
    private const val STSD_HEADER_BYTES = 8
    private const val VISUAL_SAMPLE_ENTRY_FIXED_FIELDS = 78
    private const val AVC_CONFIG_LENGTH_OFFSET = 4
    private const val HEVC_CONFIG_LENGTH_OFFSET = 21
    private const val LENGTH_MASK = 0x03
    private const val MAX_LENGTH_SIZE = 4

    private val AVC_ENTRY_TYPES = setOf("avc1", "avc2", "avc3", "avc4", "dvav", "dva1")
    private val HEVC_ENTRY_TYPES = setOf("hvc1", "hev1", "hvm1", "dvh1", "dvhe")

    fun samples(trak: IsoBmffBox): List<SeiSample> {
        val mdia = child(trak, TYPE_MDIA)
        return when {
            mdia == null -> emptyList()
            else -> {
                val hdlr = child(mdia, TYPE_HDLR)
                if (hdlr != null && fourcc(hdlr) == "vide") videoSamples(trak, mdia) else emptyList()
            }
        }
    }

    private fun videoSamples(
        trak: IsoBmffBox,
        mdia: IsoBmffBox,
    ): List<SeiSample> {
        val minf = child(mdia, TYPE_MINF)
        val stbl = minf?.let { child(it, TYPE_STBL) }
        val stsd =
            stbl?.let { child(it, TYPE_STSD) }
                ?: fail("Video track has samples but no 'stsd' sample description")
        val map = IsoBmffTelemetry.sampleMap(trak, requireLocal = true, allowEmptyLocation = true)
        if (map.rangeDescriptions.size != map.ranges.size) {
            fail("Video sample map has no description index for every range")
        }
        return mapSamples(map, stsd)
    }

    private fun mapSamples(
        map: SampleTableMap,
        stsd: IsoBmffBox,
    ): List<SeiSample> {
        val layouts = entryLayouts(stsd)
        return map.ranges.mapIndexedNotNull { index, range ->
            val description = map.rangeDescriptions[index]
            if (description < 1 || description > layouts.size) {
                fail("Video sample description index $description is outside the ${layouts.size} stsd entries")
            }
            layouts[description - 1]?.let { layout -> SeiSample(range, layout.nalLengthSize, layout.hevc) }
        }
    }

    private fun fail(message: String): Nothing = throw IsoBmffParseException(message)

    private fun child(
        box: IsoBmffBox,
        type: String,
    ): IsoBmffBox? =
        try {
            IsoBmffBoxSequence.readAll(
                Buffer().write(box.payload),
                boundedBy = box.payload.size.toLong(),
            ).firstOrNull { it.type == type }
        } catch (_: IsoBmffParseException) {
            null
        }

    private fun fourcc(hdlr: IsoBmffBox): String? =
        if (hdlr.payload.size < HANDLER_OFFSET + FOURCC_LENGTH) {
            null
        } else {
            hdlr.payload
                .copyOfRange(HANDLER_OFFSET, HANDLER_OFFSET + FOURCC_LENGTH)
                .toString(Charsets.ISO_8859_1)
        }

    private fun entryLayouts(stsd: IsoBmffBox): List<VideoNalLayout?> {
        val source = Buffer().write(stsd.payload)
        if (source.size < STSD_HEADER_BYTES) {
            fail("Box 'stsd' carries ${stsd.payload.size} payload bytes, too short for its header")
        }
        source.skip(STSD_HEADER_BYTES.toLong())
        val layouts = mutableListOf<VideoNalLayout?>()
        while (!source.exhausted()) {
            if (source.size < IsoBmffBox.HEADER_SIZE) fail("Sample entry inside 'stsd' is truncated")
            val header = IsoBmffHeader.read(source)
            if (header.extendsToEnd || header.declaredSize < header.headerSize || header.payloadSize > source.size) {
                fail("Malformed sample entry '${header.type}' inside 'stsd'")
            }
            val entryPayload = source.readByteArray(header.payloadSize)
            layouts.add(layoutForEntry(header.type, entryPayload))
        }
        return layouts
    }

    private fun layoutForEntry(
        type: String,
        entryPayload: ByteArray,
    ): VideoNalLayout? {
        val hevc = type in HEVC_ENTRY_TYPES
        val avc = type in AVC_ENTRY_TYPES
        // Minimal synthetic entries used by non-SEI unit tests are not full VisualSampleEntry
        // boxes; only a real entry with fixed fields is expected to carry its configuration.
        if ((!avc && !hevc) || entryPayload.size < VISUAL_SAMPLE_ENTRY_FIXED_FIELDS) return null
        val configName = if (hevc) "hvcC" else "avcC"
        val config =
            sampleEntryChild(entryPayload, configName)
                ?: fail(
                    "Video sample entry '$type' has no '$configName' configuration; " +
                        "cannot determine SEI NAL framing",
                )
        val lengthSize =
            nalLengthSize(config, hevc)
                ?: fail(
                    "Video sample entry '$type' has a '$configName' configuration " +
                        "that declares no usable NAL length size",
                )
        return VideoNalLayout(lengthSize, hevc)
    }

    private fun sampleEntryChild(
        entryPayload: ByteArray,
        type: String,
    ): IsoBmffBox? {
        val start = VISUAL_SAMPLE_ENTRY_FIXED_FIELDS
        val childBytes =
            if (entryPayload.size <= start) {
                null
            } else {
                entryPayload.copyOfRange(start, entryPayload.size)
            }
        val children =
            childBytes?.let {
                try {
                    IsoBmffBoxSequence.readAll(Buffer().write(it), boundedBy = it.size.toLong())
                } catch (_: IsoBmffParseException) {
                    emptyList()
                }
            }.orEmpty()
        return children.firstOrNull { it.type == type }
    }

    private fun nalLengthSize(
        config: IsoBmffBox,
        hevc: Boolean,
    ): Int? {
        val offset = if (hevc) HEVC_CONFIG_LENGTH_OFFSET else AVC_CONFIG_LENGTH_OFFSET
        if (config.payload.size <= offset) return null
        val lengthSize = (config.payload[offset].toInt() and LENGTH_MASK) + 1
        return lengthSize.takeIf { it in 1..MAX_LENGTH_SIZE }
    }
}
