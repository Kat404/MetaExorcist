package com.metaexorcist.data.iso

import okio.BufferedSink
import okio.BufferedSource

/**
 * Copies an `mdat` box while zeroing Novatek `freeGPS` blocks in place.
 *
 * A block is its 4-byte big-endian size followed by the literal `freeGPS ` (as ExifTool's
 * `QuickTimeStream.pl` reads them). Zeroing the whole block keeps every length and offset where it
 * was, so the media samples and `stco`/`co64` stay valid. A malformed or out-of-box block is
 * refused instead of being reported clean.
 */
internal object MdatFreeGps {
    private const val CHUNK = 64 * 1024
    private const val CARRY = 11
    private const val SIZE_BYTES = 4
    private const val MIN_BLOCK_SIZE = 12
    private val MARKER = "freeGPS ".toByteArray(Charsets.US_ASCII)

    private class State(
        var carry: ByteArray = ByteArray(0),
        var zeroUntil: Long = -1L,
    )

    fun copy(
        source: BufferedSource,
        sink: BufferedSink,
        byteCount: Long,
        absoluteStart: Long,
        zeroRanges: List<SampleRange>,
    ): Long {
        val chunk = ByteArray(CHUNK)
        val state = State()
        val finiteEnd = if (byteCount == SampleRanges.UNBOUNDED) null else absoluteStart + byteCount
        var remaining = byteCount
        var position = absoluteStart
        var written = 0L
        while (remaining > 0L) {
            val wanted = if (remaining == SampleRanges.UNBOUNDED) CHUNK else minOf(remaining, CHUNK.toLong()).toInt()
            val read = source.read(chunk, 0, wanted)
            if (read == -1) {
                if (remaining == SampleRanges.UNBOUNDED) break
                fail("Truncated file: $remaining more bytes were promised but the source ended")
            }
            val combined = ByteArray(state.carry.size + read)
            state.carry.copyInto(combined, 0)
            chunk.copyInto(combined, state.carry.size, 0, read)
            val absStart = position - state.carry.size
            processBuffer(combined, absStart, finiteEnd, zeroRanges, state)
            val writable = maxOf(0, combined.size - CARRY)
            sink.write(combined, 0, writable)
            written += writable
            state.carry = combined.copyOfRange(writable, combined.size)
            position += read
            if (remaining != SampleRanges.UNBOUNDED) remaining -= read
        }
        if (state.carry.isNotEmpty()) {
            sink.write(state.carry)
            written += state.carry.size
        }
        if (state.zeroUntil > position) {
            fail("Truncated freeGPS block: it declares bytes past the end of its 'mdat'")
        }
        return written
    }

    private fun processBuffer(
        buffer: ByteArray,
        bufferAbsStart: Long,
        finiteEnd: Long?,
        zeroRanges: List<SampleRange>,
        state: State,
    ) {
        if (state.zeroUntil > bufferAbsStart) {
            val prefix = minOf(buffer.size.toLong(), state.zeroUntil - bufferAbsStart).coerceAtLeast(0L).toInt()
            if (prefix > 0) buffer.fill(0, 0, prefix)
        }
        var searchFrom = 0
        while (searchFrom <= buffer.size - MARKER.size) {
            val p = indexOfMarker(buffer, searchFrom)
            if (p < 0) break
            if (p < SIZE_BYTES) {
                searchFrom = p + 1
            } else {
                val size = readSize(buffer, p - SIZE_BYTES)
                if (size < MIN_BLOCK_SIZE) fail("Malformed freeGPS block: size $size is below $MIN_BLOCK_SIZE")
                val blockStartAbs = bufferAbsStart + p - SIZE_BYTES
                val blockEndAbs = blockStartAbs + size
                if (finiteEnd != null && blockEndAbs > finiteEnd) {
                    fail("Malformed freeGPS block: it ends past the 'mdat' box")
                }
                val start = p - SIZE_BYTES
                val end = minOf(buffer.size.toLong(), blockEndAbs - bufferAbsStart).coerceAtLeast(0L).toInt()
                if (end > start) buffer.fill(0, start, end)
                state.zeroUntil = maxOf(state.zeroUntil, blockEndAbs)
                searchFrom = if (end >= buffer.size) buffer.size else maxOf(p + MARKER.size, end)
            }
        }
        val rangeIndex = SampleRanges.nextRangeAtOrAfter(zeroRanges, bufferAbsStart)
        SampleRanges.zeroOverlaps(buffer, bufferAbsStart, buffer.size, zeroRanges, rangeIndex)
    }

    private fun indexOfMarker(
        buffer: ByteArray,
        from: Int,
    ): Int {
        val limit = buffer.size - MARKER.size
        var index = from
        while (index <= limit) {
            if (matchesAt(buffer, index)) return index
            index++
        }
        return -1
    }

    private fun matchesAt(
        buffer: ByteArray,
        at: Int,
    ): Boolean {
        for (offset in MARKER.indices) {
            if (buffer[at + offset] != MARKER[offset]) return false
        }
        return true
    }

    private fun readSize(
        buffer: ByteArray,
        at: Int,
    ): Long =
        ((buffer[at].toLong() and BYTE_MASK) shl SHIFT_3) or
            ((buffer[at + 1].toLong() and BYTE_MASK) shl SHIFT_2) or
            ((buffer[at + 2].toLong() and BYTE_MASK) shl SHIFT_1) or
            (buffer[at + THIRD_BYTE].toLong() and BYTE_MASK)

    private fun fail(message: String): Nothing = throw IsoBmffParseException(message)

    private const val BYTE_MASK = 0xFFL
    private const val THIRD_BYTE = 3
    private const val SHIFT_3 = 24
    private const val SHIFT_2 = 16
    private const val SHIFT_1 = 8
}
