package com.metaexorcist.data.iso

import okio.BufferedSink
import okio.BufferedSource

/**
 * Operations on telemetry sample ranges: merge, validate against the file's `mdat` boxes, and copy
 * a file range while zeroing the bytes that fall inside them.
 */
internal object SampleRanges {
    const val UNBOUNDED: Long = Long.MAX_VALUE
    private const val COPY_CHUNK_BYTES = 64 * 1024

    /** Sorts and joins overlapping or adjacent ranges so zeroing never revisits the same bytes. */
    fun merge(ranges: List<SampleRange>): List<SampleRange> {
        val merged = mutableListOf<SampleRange>()
        for (range in ranges.sortedBy { it.start }) {
            val last = merged.lastOrNull()
            if (last != null && range.start <= last.endExclusive) {
                merged[merged.lastIndex] = SampleRange(last.start, maxOf(last.endExclusive, range.endExclusive))
            } else {
                merged.add(range)
            }
        }
        return merged
    }

    /** Refuses a sample range that does not lie wholly inside one `mdat` payload. */
    fun validate(
        ranges: List<SampleRange>,
        mdatSpans: List<SampleRange>,
        kind: String = "Telemetry",
    ) {
        val spans = mdatSpans.sortedBy { it.start }
        var spanIndex = 0
        for (range in ranges.sortedBy { it.start }) {
            while (spanIndex < spans.size && spans[spanIndex].endExclusive <= range.start) spanIndex++
            val span = spans.getOrNull(spanIndex)
            if (span == null || range.start < span.start || range.endExclusive > span.endExclusive) {
                throw IsoBmffParseException(
                    "$kind sample range ${range.start}..${range.endExclusive} lies outside every 'mdat' payload",
                )
            }
        }
    }

    /** Refuses a telemetry range that overlaps bytes a retained track still uses. */
    fun validateNoRetainedOverlap(
        telemetry: List<SampleRange>,
        retained: List<SampleRange>,
    ) {
        val retainedSorted = retained.sortedBy { it.start }
        var cursor = 0
        for (range in telemetry.sortedBy { it.start }) {
            while (cursor < retainedSorted.size && retainedSorted[cursor].endExclusive <= range.start) {
                cursor++
            }
            val overlap = retainedSorted.getOrNull(cursor)
            if (overlap != null && overlap.start < range.endExclusive) {
                throw IsoBmffParseException(
                    "Telemetry sample range ${range.start}..${range.endExclusive} overlaps retained " +
                        "track range ${overlap.start}..${overlap.endExclusive}",
                )
            }
        }
    }

    /**
     * Copies exactly [byteCount] bytes from [source] to [sink], or until the source ends when
     * [byteCount] is [UNBOUNDED]. Bytes in [zeroRanges] are replaced with zeros on the fly.
     *
     * [absoluteStart] is the original file offset of the first byte, which keeps the ranges aligned
     * even when a spooled section is replayed later.
     */
    fun copy(
        source: BufferedSource,
        sink: BufferedSink,
        byteCount: Long,
        absoluteStart: Long,
        zeroRanges: List<SampleRange>,
    ): Long {
        val chunk = ByteArray(COPY_CHUNK_BYTES)
        var remaining = byteCount
        var position = absoluteStart
        var copied = 0L
        var rangeIndex = nextRangeAtOrAfter(zeroRanges, position)
        while (remaining > 0L) {
            val wanted =
                if (remaining == UNBOUNDED) {
                    COPY_CHUNK_BYTES
                } else {
                    minOf(remaining, COPY_CHUNK_BYTES.toLong()).toInt()
                }
            val read = source.read(chunk, 0, wanted)
            if (read == -1) {
                if (remaining == UNBOUNDED) return copied
                throw IsoBmffParseException(
                    "Truncated file: $remaining more bytes were promised but the source ended",
                )
            }
            rangeIndex = zeroOverlaps(chunk, position, read, zeroRanges, rangeIndex)
            sink.write(chunk, 0, read)
            position += read
            copied += read
            if (remaining != UNBOUNDED) remaining -= read
        }
        return copied
    }

    private fun nextRangeAtOrAfter(
        ranges: List<SampleRange>,
        position: Long,
    ): Int {
        var low = 0
        var high = ranges.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (ranges[mid].endExclusive <= position) low = mid + 1 else high = mid
        }
        return low
    }

    private fun zeroOverlaps(
        chunk: ByteArray,
        chunkStart: Long,
        length: Int,
        ranges: List<SampleRange>,
        startIndex: Int,
    ): Int {
        val chunkEnd = chunkStart + length
        var index = startIndex
        while (index < ranges.size && ranges[index].endExclusive <= chunkStart) index++
        var current = index
        while (current < ranges.size && ranges[current].start < chunkEnd) {
            val start = maxOf(ranges[current].start, chunkStart)
            val end = minOf(ranges[current].endExclusive, chunkEnd)
            if (start < end) {
                chunk.fill(0, (start - chunkStart).toInt(), (end - chunkStart).toInt())
            }
            current++
        }
        return index
    }
}
