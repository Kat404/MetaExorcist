package com.metaexorcist.data.iso

internal data class HeifRangeResult(
    val mdatRanges: List<SampleRange>,
    val idatChanged: Boolean,
)

/** Locates the metadata item bytes in `mdat` and zeroes the ones stored in `idat`. */
internal object HeifMetadataRanges {
    private const val TYPE_IDAT = "idat"
    private const val CONSTRUCTION_FILE = 0
    private const val CONSTRUCTION_IDAT = 1

    fun collect(
        parsed: ParsedHeifMeta,
        metadataIds: Set<Long>,
        zeroedIdat: ByteArray?,
    ): HeifRangeResult {
        val metadataMdatRanges = mutableListOf<SampleRange>()
        val metadataIdatRanges = mutableListOf<SampleRange>()
        val retainedMdatRanges = mutableListOf<SampleRange>()
        val retainedIdatRanges = mutableListOf<SampleRange>()
        for (entry in parsed.iloc.items) {
            val item = entry.item
            if (item.itemId in metadataIds) {
                val (mdatPart, idatPart) = metadataRanges(item, parsed.iloc.lengthSize, parsed.idatBox?.payload)
                metadataMdatRanges += mdatPart
                metadataIdatRanges += idatPart
            } else if (item.constructionMethod == CONSTRUCTION_FILE || item.constructionMethod == CONSTRUCTION_IDAT) {
                val (mdatPart, idatPart) = retainedRanges(item)
                retainedMdatRanges += mdatPart
                retainedIdatRanges += idatPart
            }
        }
        refuseOverlap(metadataMdatRanges, retainedMdatRanges, "mdat")
        refuseOverlap(metadataIdatRanges, retainedIdatRanges, TYPE_IDAT)
        val mergedIdat = SampleRanges.merge(metadataIdatRanges)
        if (mergedIdat.isNotEmpty()) {
            val target = zeroedIdat ?: heifParseFail("HEIC metadata item bytes need an 'idat' payload to zero")
            for (range in mergedIdat) {
                if (range.start < range.endExclusive) {
                    target.fill(0, range.start.toInt(), range.endExclusive.toInt())
                }
            }
        }
        return HeifRangeResult(SampleRanges.merge(metadataMdatRanges), mergedIdat.isNotEmpty())
    }

    fun validateMdatRanges(
        ranges: List<SampleRange>,
        mdatSpans: List<SampleRange>,
    ) {
        val spans = mdatSpans.sortedBy { it.start }
        var spanIndex = 0
        for (range in ranges.sortedBy { it.start }) {
            while (spanIndex < spans.size && spans[spanIndex].endExclusive <= range.start) spanIndex++
            val span = spans.getOrNull(spanIndex)
            if (span == null || range.start < span.start || range.endExclusive > span.endExclusive) {
                heifParseFail(
                    "HEIC metadata item extent ${range.start}..${range.endExclusive} lies outside every 'mdat' payload",
                )
            }
        }
    }

    private fun metadataRanges(
        item: HeifItemLocation,
        lengthSize: Int,
        idatPayload: ByteArray?,
    ): Pair<List<SampleRange>, List<SampleRange>> {
        if (item.dataReferenceIndex != 0) {
            heifParseFail(
                "HEIC metadata item ${item.itemId} uses data_reference_index " +
                    "${item.dataReferenceIndex}; external item data is not supported",
            )
        }
        if (item.extents.isEmpty()) {
            heifParseFail("HEIC metadata item ${item.itemId} has no extents; its data cannot be located")
        }
        if (lengthSize == 0) {
            heifParseFail("HEIC metadata item ${item.itemId} has no extent length; its data cannot be located")
        }
        return when (item.constructionMethod) {
            CONSTRUCTION_FILE -> item.extents.map { extentRange(item, it) } to emptyList()
            CONSTRUCTION_IDAT -> {
                val idat =
                    idatPayload
                        ?: heifParseFail(
                            "HEIC metadata item ${item.itemId} uses construction method 1 but " +
                                "'meta' has no '$TYPE_IDAT'",
                        )
                val ranges =
                    item.extents.map { extent ->
                        val start = checkedAdd(item.baseOffset, extent.offset, item.itemId)
                        val end = checkedAdd(start, extent.length, item.itemId)
                        if (end > idat.size.toLong()) {
                            heifParseFail(
                                "HEIC metadata item ${item.itemId} extent $start..$end lies outside " +
                                    "'$TYPE_IDAT' payload of ${idat.size} bytes",
                            )
                        }
                        SampleRange(start, end)
                    }
                emptyList<SampleRange>() to ranges
            }
            else ->
                heifParseFail(
                    "HEIC metadata item ${item.itemId} uses unsupported construction method ${item.constructionMethod}",
                )
        }
    }

    private fun retainedRanges(item: HeifItemLocation): Pair<List<SampleRange>, List<SampleRange>> {
        val ranges = item.extents.map { extentRange(item, it) }
        return if (item.constructionMethod == CONSTRUCTION_FILE) {
            ranges to emptyList()
        } else {
            emptyList<SampleRange>() to ranges
        }
    }

    private fun extentRange(
        item: HeifItemLocation,
        extent: HeifExtent,
    ): SampleRange {
        val start = checkedAdd(item.baseOffset, extent.offset, item.itemId)
        val end = checkedAdd(start, extent.length, item.itemId)
        return SampleRange(start, end)
    }

    private fun checkedAdd(
        left: Long,
        right: Long,
        itemId: Long,
    ): Long {
        if (right > 0 && left > Long.MAX_VALUE - right) {
            heifParseFail("HEIC item $itemId extent offset overflows 64 bits")
        }
        return left + right
    }

    private fun refuseOverlap(
        metadata: List<SampleRange>,
        retained: List<SampleRange>,
        space: String,
    ) {
        val metadataNonEmpty = metadata.filter { it.start < it.endExclusive }.sortedBy { it.start }
        val retainedSorted = retained.filter { it.start < it.endExclusive }.sortedBy { it.start }
        if (metadataNonEmpty.isEmpty() || retainedSorted.isEmpty()) return
        var cursor = 0
        for (range in metadataNonEmpty) {
            while (cursor < retainedSorted.size && retainedSorted[cursor].endExclusive <= range.start) cursor++
            val overlap = retainedSorted.getOrNull(cursor)
            if (overlap != null && overlap.start < range.endExclusive && range.start < overlap.endExclusive) {
                heifParseFail(
                    "HEIC metadata item extent ${range.start}..${range.endExclusive} overlaps " +
                        "retained item extent ${overlap.start}..${overlap.endExclusive} in '$space'",
                )
            }
        }
    }
}
