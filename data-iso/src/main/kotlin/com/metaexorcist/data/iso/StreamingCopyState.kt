package com.metaexorcist.data.iso

import okio.BufferedSink
import okio.BufferedSource
import okio.buffer
import okio.sink
import java.io.IOException

/**
 * Shared streaming state for the ISO-BMFF and HEIF passes: top-level metadata replacement, the
 * `mdat`-before-target spool, zero-range copying and spool bookkeeping.
 *
 * Both file sanitizers walk the same boxes and spool the same way. Keeping that logic in one place
 * means the HEIF pass cannot drift from the ISO one again (it used to omit `writtenBytes` and drain
 * by `file.length()`).
 */
internal class StreamingCopyState(
    private val source: BufferedSource,
    private val sink: BufferedSink,
    private val spoolPrefix: String,
    private val topLevelMetadataTypes: Set<String>,
    private val zeroFreeGps: Boolean = false,
) {
    var sourceOffset: Long = 0L

    val mdatSpans: MutableList<SampleRange> = mutableListOf()

    private var spool: Spool? = null

    fun copyNonTarget(
        header: IsoBmffHeader,
        boxStart: Long,
        totalBytes: Long,
        zeroRanges: List<SampleRange>,
        targetSeen: Boolean,
    ) {
        if (header.type in topLevelMetadataTypes) {
            replaceTopLevelMetadata(header)
            return
        }
        if (header.type == TYPE_MDAT && !header.extendsToEnd) {
            mdatSpans.add(SampleRange(boxStart + header.headerSize, boxStart + header.declaredSize))
        }
        val active = spool
        when {
            active != null -> copyToSpool(active, header, boxStart, totalBytes)
            header.type == TYPE_MDAT && !targetSeen -> startSpool(header, boxStart, totalBytes)
            else -> copyToSink(header, boxStart, totalBytes, zeroRanges)
        }
    }

    fun drainSpool(zeroRanges: List<SampleRange>) {
        val active = spool ?: return
        try {
            active.drainTo(sink, zeroRanges, zeroFreeGps)
            deleteSpoolFile(active.file)
            spool = null
        } catch (failure: IOException) {
            throw spoolFailure(failure)
        }
    }

    fun closeSpool() {
        val active = spool ?: return
        runCatching { active.sink.close() }
        deleteSpoolFile(active.file)
        spool = null
    }

    /**
     * Rewrites a top-level `meta`, `udta` or `uuid` into a same-length zeroed `free` box.
     *
     * The bytes have to leave the file, but the number of bytes must not change: every box after it
     * keeps its offset, so `stco`/`co64` keep pointing at the same samples. While a spool is active
     * the zeroed replacement is written to the spool instead of the sink.
     */
    private fun replaceTopLevelMetadata(header: IsoBmffHeader) {
        val active = spool
        val out = active?.sink ?: sink
        val written =
            try {
                if (header.extendsToEnd) {
                    copyUnboundedMetadataAsZeroedFree(source, out, header)
                } else {
                    discardSource(source, header.declaredSize, header.type)
                    writeZeroedFree(header.declaredSize, out)
                    header.declaredSize
                }
            } catch (failure: IOException) {
                throw IsoBmffParseException(
                    "Top-level metadata replacement failed: " +
                        (failure.message ?: failure::class.java.simpleName),
                )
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
            if (header.type == TYPE_MDAT && !header.extendsToEnd) {
                active.mdatRanges.add(
                    SampleRange(boxStart + header.headerSize, boxStart + header.declaredSize),
                )
            }
            val copied = SampleRanges.copy(source, active.sink, totalBytes, boxStart, emptyList())
            active.writtenBytes += copied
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
                createSpoolFile(spoolPrefix)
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
        zeroRanges: List<SampleRange>,
    ) {
        val copied =
            if (zeroFreeGps && header.type == TYPE_MDAT) {
                MdatFreeGps.copy(source, sink, totalBytes, boxStart, zeroRanges)
            } else {
                SampleRanges.copy(source, sink, totalBytes, boxStart, zeroRanges)
            }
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

    private companion object {
        const val TYPE_MDAT = "mdat"
    }
}
