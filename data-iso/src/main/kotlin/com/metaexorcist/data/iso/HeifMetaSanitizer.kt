package com.metaexorcist.data.iso

/** Result of sanitizing one HEIC `meta` box: the rebuilt box and the `mdat` bytes it zeroes. */
internal data class HeifMetaSanitization(
    val meta: IsoBmffBox,
    val mdatRanges: List<SampleRange>,
    val removed: Set<String> = emptySet(),
)

/**
 * Removes the `Exif` and XMP (`mime` + `application/rdf+xml`) items from a HEIC `meta` box.
 *
 * The entries are removed from `iinf`, `iloc` and `iref`; the `meta` box is padded back to its
 * original total size with a trailing `free` box, and the metadata item bytes are zeroed — inside
 * `idat` directly, and as absolute `mdat` ranges returned to the file pass.
 */
internal object HeifMetaSanitizer {
    fun sanitize(meta: IsoBmffBox): HeifMetaSanitization {
        val parsed = HeifMetaParser.parse(meta)
        val unrecognized = parsed.iinfEntries.map { it.second }.firstOrNull { it.isUnrecognizedMime }
        if (unrecognized != null) {
            heifParseFail(
                "HEIC carries an unrecognized 'mime' item (content_type '${unrecognized.contentType}'); " +
                    "refusing to report the file as clean",
            )
        }
        val entries = parsed.iinfEntries.map { it.second }
        val metadataIds = entries.filter { it.isMetadata }.map { it.itemId }.toSet()
        val removed =
            buildSet {
                if (entries.any { it.itemType == "Exif" }) add("heic.exif")
                if (entries.any { it.itemType == "mime" }) add("heic.xmp")
            }
        val zeroedIdat = parsed.idatBox?.payload?.copyOf()
        val ranges = HeifMetadataRanges.collect(parsed, metadataIds, zeroedIdat)
        val newMeta = HeifMetaRewriter.rewrite(meta, parsed, metadataIds, zeroedIdat, ranges.idatChanged)
        return HeifMetaSanitization(newMeta, ranges.mdatRanges, removed)
    }
}
