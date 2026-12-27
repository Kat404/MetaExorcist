package com.metaexorcist.data.iso

/** Result of sanitizing one HEIC `meta` box: the rebuilt box and the `mdat` bytes it zeroes. */
internal data class HeifMetaSanitization(
    val meta: IsoBmffBox,
    val mdatRanges: List<SampleRange>,
)

/**
 * Removes metadata and auxiliary items from a HEIC `meta` box.
 *
 * `Exif` and XMP (`mime` + `application/rdf+xml`) items go, and so do items referenced by `auxl`
 * (depth maps, HDR gain maps) or `thmb` (thumbnails). Entries leave `iinf`, `iloc` and `iref`; the
 * `meta` box is padded back to its original size with a trailing `free` box; stripped item bytes are
 * zeroed inside `idat` or as absolute `mdat` ranges. An item whose type is not classified is
 * refused instead of reported clean.
 */
internal object HeifMetaSanitizer {
    private val AUXILIARY_REFERENCE_TYPES = setOf("auxl", "thmb")
    private val KEPT_ITEM_TYPES =
        setOf("avc1", "hvc1", "hev1", "lhv1", "hvt1", "av01", "vvc1", "grid", "iovl", "iden", "tmap")

    fun sanitize(meta: IsoBmffBox): HeifMetaSanitization {
        val parsed = HeifMetaParser.parse(meta)
        val entries = parsed.iinfEntries.map { it.second }
        val unrecognized = entries.firstOrNull { it.isUnrecognizedMime }
        if (unrecognized != null) {
            heifParseFail(
                "HEIC carries an unrecognized 'mime' item (content_type '${unrecognized.contentType}'); " +
                    "refusing to report the file as clean",
            )
        }
        val metadataIds = entries.filter { it.isMetadata }.map { it.itemId }.toSet()
        // In HEIF `auxl`/`thmb` point FROM the auxiliary/thumbnail item TO the described
        // primary image (ISO/IEC 23008-12; libheif writes them that way), so the stripped item
        // is `fromItemId`, never the primary in `toItemIds`.
        val auxiliaryIds =
            parsed.iref
                ?.refs
                ?.filter { it.type in AUXILIARY_REFERENCE_TYPES }
                ?.map { it.fromItemId }
                ?.toSet()
                .orEmpty()
        val stripIds = metadataIds + auxiliaryIds
        validateClassification(entries, stripIds)
        val zeroedIdat = parsed.idatBox?.payload?.copyOf()
        val ranges = HeifMetadataRanges.collect(parsed, stripIds, zeroedIdat)
        val newMeta = HeifMetaRewriter.rewrite(meta, parsed, stripIds, zeroedIdat, ranges.idatChanged)
        return HeifMetaSanitization(newMeta, ranges.mdatRanges)
    }

    private fun validateClassification(
        entries: List<HeifItemInfo>,
        stripIds: Set<Long>,
    ) {
        val unclassified = entries.firstOrNull { it.itemId !in stripIds && it.itemType !in KEPT_ITEM_TYPES }
        if (unclassified != null) {
            heifParseFail(
                "HEIC carries an unrecognised item type '${unclassified.itemType}' " +
                    "(item ${unclassified.itemId}); refusing to report the file as clean",
            )
        }
        if (entries.none { it.itemId !in stripIds }) {
            heifParseFail(
                "HEIC has no retained image item after metadata and auxiliary removal; " +
                    "refusing to report the file as clean",
            )
        }
    }
}
