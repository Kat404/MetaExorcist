package com.metaexorcist.data.iso

import okio.Buffer
import okio.BufferedSink
import okio.BufferedSource
import okio.buffer
import okio.sink
import okio.source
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
    ): Boolean = StreamingHeifPass(source, sink).run()

    /** Reads a file by offset, sanitizing and zeroing its HEIC metadata before copying the media. */
    fun sanitizeSeekableReporting(
        input: IsoBmffSeekableInput,
        sink: BufferedSink,
    ): Boolean {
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
        val ranges = SampleRanges.merge(sanitized.mdatRanges)
        val mdatSpans =
            boxes
                .filter { it.type == TYPE_MDAT }
                .map { SampleRange(it.offset + it.headerSize, it.offset + it.totalSize) }
        HeifMetadataRanges.validateMdatRanges(ranges, mdatSpans)
        for (box in boxes) {
            when {
                box.type == TYPE_META -> IsoBmffBox.write(sanitized.meta, sink)
                box.type in TOP_LEVEL_METADATA_TYPES ->
                    writeTopLevelMetadataBox(box, input.size - box.offset, sink)
                else -> copyRange(input, box, sink, if (box.type == TYPE_MDAT) ranges else emptyList())
            }
        }
        verifyMetaSnapshot(input, snapshot)
        return true
    }

    private fun writeTopLevelMetadataBox(
        box: LocatedBox,
        available: Long,
        sink: BufferedSink,
    ) {
        if (!box.extendsToEnd && box.totalSize > available) {
            heifParseFail(
                "Truncated box '${box.type}' at offset ${box.offset}: " +
                    "declares ${box.totalSize} bytes, $available available",
            )
        }
        if (box.extendsToEnd) {
            writeZeroedFreeToEnd(box.totalSize, sink)
        } else {
            writeZeroedFree(box.totalSize, sink)
        }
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
        private var sourceOffset = 0L
        private var metaCount = 0
        private var processedMeta = false
        private val mdatSpans = mutableListOf<SampleRange>()
        private var ranges: List<SampleRange> = emptyList()
        private var spool: Spool? = null

        fun run(): Boolean {
            try {
                while (!source.exhausted()) processNextBox()
                if (metaCount == 0) {
                    heifParseFail("HEIC has no top-level '$TYPE_META' box; metadata cannot be located")
                }
                HeifMetadataRanges.validateMdatRanges(ranges, mdatSpans)
                return true
            } finally {
                closeSpool()
            }
        }

        private fun processNextBox() {
            val boxStart = sourceOffset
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
            sourceOffset += header.declaredSize
            metaCount++
            if (metaCount > 1) {
                heifParseFail("HEIC has more than one top-level '$TYPE_META' box; ambiguous which to clean")
            }
            val sanitized = HeifMetaSanitizer.sanitize(original)
            ranges = SampleRanges.merge(sanitized.mdatRanges)
            processedMeta = true
            if (spool != null) drainSpool(ranges)
            IsoBmffBox.write(sanitized.meta, sink)
        }

        private fun copyNonMeta(
            header: IsoBmffHeader,
            boxStart: Long,
        ) {
            if (header.type in TOP_LEVEL_METADATA_TYPES) {
                replaceTopLevelMetadata(header)
                return
            }
            val totalBytes = if (header.extendsToEnd) UNBOUNDED else header.declaredSize
            if (header.type == TYPE_MDAT && !header.extendsToEnd) {
                mdatSpans.add(SampleRange(boxStart + header.headerSize, boxStart + header.declaredSize))
            }
            val active = spool
            when {
                active != null -> copyToSpool(active, header, boxStart, totalBytes)
                header.type == TYPE_MDAT && !processedMeta -> startSpool(header, boxStart, totalBytes)
                else -> copyToSink(header, boxStart, totalBytes)
            }
        }

        private fun replaceTopLevelMetadata(header: IsoBmffHeader) {
            val active = spool
            val out = active?.sink ?: sink
            val written =
                if (header.extendsToEnd) {
                    copyUnboundedMetadataAsZeroedFree(source, out, header)
                } else {
                    discardSource(source, header.declaredSize, header.type)
                    writeZeroedFree(header.declaredSize, out)
                    header.declaredSize
                }
            if (active != null) active.writtenBytes += written
            sourceOffset += written
        }

        private fun copyToSpool(
            active: Spool,
            header: IsoBmffHeader,
            boxStart: Long,
            totalBytes: Long,
        ) {
            try {
                val copied = SampleRanges.copy(source, active.sink, totalBytes, boxStart, emptyList())
                sourceOffset += copied
                recordUnboundedMdat(header, boxStart)
            } catch (failure: IOException) {
                throw spoolFailure(failure)
            }
        }

        private fun startSpool(
            header: IsoBmffHeader,
            boxStart: Long,
            totalBytes: Long,
        ) {
            val file =
                try {
                    createSpoolFile(HEIF_SPOOL_PREFIX)
                } catch (failure: IOException) {
                    throw spoolFailure(failure)
                }
            val active =
                try {
                    Spool(file, file.sink().buffer(), boxStart)
                } catch (failure: IOException) {
                    deleteSpoolFile(file)
                    throw spoolFailure(failure)
                }
            spool = active
            copyToSpool(active, header, boxStart, totalBytes)
        }

        private fun copyToSink(
            header: IsoBmffHeader,
            boxStart: Long,
            totalBytes: Long,
        ) {
            val zeroRanges = if (header.type == TYPE_MDAT && processedMeta) ranges else emptyList()
            val copied = SampleRanges.copy(source, sink, totalBytes, boxStart, zeroRanges)
            sourceOffset += copied
            recordUnboundedMdat(header, boxStart)
        }

        private fun recordUnboundedMdat(
            header: IsoBmffHeader,
            boxStart: Long,
        ) {
            if (header.type == TYPE_MDAT && header.extendsToEnd) {
                mdatSpans.add(SampleRange(boxStart + header.headerSize, sourceOffset))
            }
        }

        private fun drainSpool(zeroRanges: List<SampleRange>) {
            val active = spool ?: return
            try {
                active.sink.close()
                active.file.source().buffer().use { spooled ->
                    SampleRanges.copy(spooled, sink, active.file.length(), active.startOffset, zeroRanges)
                }
                deleteSpoolFile(active.file)
                spool = null
            } catch (failure: IOException) {
                throw spoolFailure(failure)
            }
        }

        private fun closeSpool() {
            val active = spool ?: return
            runCatching { active.sink.close() }
            deleteSpoolFile(active.file)
            spool = null
        }
    }
}

private data class HeifMetaSnapshot(
    val offset: Long,
    val totalSize: Long,
    val originalBytes: ByteArray,
)
