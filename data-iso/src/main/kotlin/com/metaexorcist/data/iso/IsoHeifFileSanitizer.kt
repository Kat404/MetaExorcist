package com.metaexorcist.data.iso

import okio.Buffer
import okio.BufferedSink
import okio.BufferedSource
import okio.buffer
import java.io.IOException

/**
 * Rewrites a HEIC/HEIF file by removing its `Exif` and XMP (`mime` `application/rdf+xml`) items
 * without touching the image items or moving any byte.
 *
 * Both reading routes produce the same bytes: the streaming one spools `mdat` when it precedes
 * `meta` (so the metadata ranges are only known after the `meta` arrives), and the seekable one
 * reads the top-level headers and the `meta` before copying the media.
 */
object IsoHeifFileSanitizer {
    private const val TYPE_META = "meta"
    private const val TYPE_MDAT = "mdat"
    private val TOP_LEVEL_METADATA_TYPES = setOf("udta", "uuid")
    private const val UNBOUNDED = Long.MAX_VALUE
    private const val HEIF_SPOOL_PREFIX = "metaexorcist-heif-"

    /** Streams a HEIC from [source] to [sink], zeroing the metadata item bytes as they are copied. */
    fun sanitizeReporting(
        source: BufferedSource,
        sink: BufferedSink,
    ): Boolean = sanitizeReportingWithRecord(source, sink).clean

    /** The streaming pass plus what it removed and what it did not examine. */
    fun sanitizeReportingWithRecord(
        source: BufferedSource,
        sink: BufferedSink,
    ): SanitizationRecord = StreamingHeifPass(source, sink).runWithRecord()

    /** Reads a file by offset, sanitizing and zeroing its HEIC metadata before copying the media. */
    fun sanitizeSeekableReporting(
        input: IsoBmffSeekableInput,
        sink: BufferedSink,
    ): Boolean = sanitizeSeekableReportingWithRecord(input, sink).clean

    /** The seekable pass plus what it removed and what it did not examine. */
    fun sanitizeSeekableReportingWithRecord(
        input: IsoBmffSeekableInput,
        sink: BufferedSink,
    ): SanitizationRecord {
        val boxes = locateTopLevel(input)
        val metas = boxes.filter { it.type == TYPE_META }
        if (metas.isEmpty()) {
            heifParseFail("HEIC has no top-level '$TYPE_META' box; metadata cannot be located")
        }
        if (metas.size > 1) {
            heifParseFail("HEIC has more than one top-level '$TYPE_META' box; ambiguous which to clean")
        }
        val metaBox = metas.single()
        if (metaBox.extendsToEnd) {
            heifParseFail("HEIC '$TYPE_META' declares size 0; its original length cannot be preserved")
        }
        val metaPayload = metaBox.totalSize - metaBox.headerSize
        if (metaPayload > MAX_IN_MEMORY_BOX_BYTES) {
            heifParseFail(
                "Malformed box: box '$TYPE_META' declares $metaPayload bytes of payload, " +
                    "more than any reader holds in memory (limit $MAX_IN_MEMORY_BOX_BYTES bytes)",
            )
        }
        val originalBytes =
            try {
                input.openAt(metaBox.offset, metaBox.totalSize).buffer().use { it.readByteArray() }
            } catch (failure: IOException) {
                heifParseFail(
                    "Could not read '$TYPE_META' at offset ${metaBox.offset}: " +
                        (failure.message ?: failure::class.java.simpleName),
                )
            }
        val original = IsoBmffBox.read(Buffer().write(originalBytes))
        val snapshot = HeifMetaSnapshot(metaBox.offset, metaBox.totalSize, originalBytes)
        val sanitized = HeifMetaSanitizer.sanitize(original)
        val removed = sanitized.removed.toMutableSet()
        val ranges = SampleRanges.merge(sanitized.mdatRanges)
        val mdatSpans =
            boxes
                .filter { it.type == TYPE_MDAT }
                .map { SampleRange(it.offset + it.headerSize, it.offset + it.totalSize) }
        HeifMetadataRanges.validateMdatRanges(ranges, mdatSpans)
        for (box in boxes) {
            when {
                box.type == TYPE_META -> IsoBmffBox.write(sanitized.meta, sink)
                box.type in TOP_LEVEL_METADATA_TYPES -> {
                    removed += "heic.top_level_metadata"
                    writeReplacedMetadataBox(box, input.size - box.offset, sink)
                }
                else -> copyRange(input, box, sink, if (box.type == TYPE_MDAT) ranges else emptyList())
            }
        }
        verifyMetaSnapshot(input, snapshot)
        return SanitizationRecord(true, removed.sorted(), HEIF_NOT_EXAMINED)
    }

    private fun verifyMetaSnapshot(
        input: IsoBmffSeekableInput,
        snapshot: HeifMetaSnapshot,
    ) {
        val current =
            try {
                input.openAt(snapshot.offset, snapshot.totalSize).buffer().use { it.readByteArray() }
            } catch (failure: IOException) {
                heifParseFail(
                    "Could not re-read '$TYPE_META' at offset ${snapshot.offset}: " +
                        (failure.message ?: failure::class.java.simpleName),
                )
            }
        if (!current.contentEquals(snapshot.originalBytes)) {
            heifParseFail(
                "Seekable input changed its '$TYPE_META' at offset ${snapshot.offset} while sanitizing; " +
                    "refusing stale metadata ranges",
            )
        }
    }

    private class StreamingHeifPass(
        private val source: BufferedSource,
        private val sink: BufferedSink,
    ) {
        private val copier = StreamingCopyState(source, sink, HEIF_SPOOL_PREFIX, TOP_LEVEL_METADATA_TYPES)
        private var metaCount = 0
        private var processedMeta = false
        private var ranges: List<SampleRange> = emptyList()
        private val removed = mutableSetOf<String>()

        fun runWithRecord(): SanitizationRecord {
            try {
                while (!source.exhausted()) processNextBox()
                if (metaCount == 0) {
                    heifParseFail("HEIC has no top-level '$TYPE_META' box; metadata cannot be located")
                }
                HeifMetadataRanges.validateMdatRanges(ranges, copier.mdatSpans)
                return SanitizationRecord(true, removed.sorted(), HEIF_NOT_EXAMINED)
            } finally {
                copier.closeSpool()
            }
        }

        private fun processNextBox() {
            val boxStart = copier.sourceOffset
            val header = peekHeader(source)
            if (header.type == TYPE_META) {
                readAndWriteMeta(header)
            } else {
                copyNonMeta(header, boxStart)
            }
        }

        private fun readAndWriteMeta(header: IsoBmffHeader) {
            if (header.extendsToEnd) {
                heifParseFail("HEIC '$TYPE_META' declares size 0; its original length cannot be preserved")
            }
            val original = IsoBmffBox.read(source)
            copier.sourceOffset += header.declaredSize
            metaCount++
            if (metaCount > 1) {
                heifParseFail("HEIC has more than one top-level '$TYPE_META' box; ambiguous which to clean")
            }
            val sanitized = HeifMetaSanitizer.sanitize(original)
            removed += sanitized.removed
            ranges = SampleRanges.merge(sanitized.mdatRanges)
            processedMeta = true
            copier.drainSpool(ranges)
            IsoBmffBox.write(sanitized.meta, sink)
        }

        private fun copyNonMeta(
            header: IsoBmffHeader,
            boxStart: Long,
        ) {
            val totalBytes = if (header.extendsToEnd) UNBOUNDED else header.declaredSize
            val zeroRanges = if (header.type == TYPE_MDAT && processedMeta) ranges else emptyList()
            if (header.type in TOP_LEVEL_METADATA_TYPES) removed += "heic.top_level_metadata"
            copier.copyNonTarget(header, boxStart, totalBytes, zeroRanges, processedMeta)
        }
    }
}

/** What a HEIC pass leaves in place; the report must not imply the image was inspected. */
private val HEIF_NOT_EXAMINED = listOf("heic.image_items")

private data class HeifMetaSnapshot(
    val offset: Long,
    val totalSize: Long,
    val originalBytes: ByteArray,
)
