package com.metaexorcist.data.iso

import okio.BufferedSink
import okio.BufferedSource
import java.io.EOFException

/** What an `mdat` copy must zero: telemetry ranges and the SEI-bearing video samples. */
internal data class MdatCopyPlan(
    val zeroRanges: List<SampleRange>,
    val seiSamples: List<SeiSample>,
    val signature: ByteArray,
)

/**
 * Copies an `mdat` box while zeroing telemetry ranges and GPS-bearing SEI messages in place.
 *
 * SEI zeroing is same-length: every sample is walked as AVCC/HEVC length-prefixed NAL units, a
 * matching SEI NAL is rewritten in place with zeros, and everything else is copied byte for byte.
 * Only SEI NALs are buffered (with a bounded cap); a large video NAL streams straight through.
 */
internal object IsoBmffSeiMdatCopy {
    private const val NAL_TYPE_H264_SEI = 6
    private const val NAL_TYPE_HEVC_PREFIX_SEI = 39
    private const val NAL_TYPE_HEVC_SUFFIX_SEI = 40
    private const val H264_MASK = 0x1F
    private const val HEVC_MASK = 0x3F
    private const val H264_HEADER_BYTES = 1
    private const val HEVC_HEADER_BYTES = 2
    private const val MAX_SEI_NAL_BYTES = MAX_IN_MEMORY_BOX_BYTES

    private class Cursor(
        var position: Long,
        var remaining: Long,
        var copied: Long = 0L,
    )

    fun copy(
        source: BufferedSource,
        sink: BufferedSink,
        byteCount: Long,
        absoluteStart: Long,
        plan: MdatCopyPlan,
    ): Long {
        val endExclusive = if (byteCount == SampleRanges.UNBOUNDED) null else absoluteStart + byteCount
        val sorted =
            plan.seiSamples
                .filter { sample ->
                    sample.range.start >= absoluteStart &&
                        (endExclusive == null || sample.range.endExclusive <= endExclusive)
                }
                .sortedWith(compareBy({ it.range.start }, { it.range.endExclusive }))
        val targets = mutableListOf<SeiSample>()
        for (sample in sorted) {
            val previous = targets.lastOrNull()
            if (previous != null && previous.range == sample.range) {
                if (previous.nalLengthSize != sample.nalLengthSize || previous.hevc != sample.hevc) {
                    fail(
                        "Video sample range ${sample.range.start}..${sample.range.endExclusive} " +
                            "has conflicting SEI layouts",
                    )
                }
            } else {
                targets.add(sample)
            }
        }
        if (targets.isEmpty()) {
            return SampleRanges.copy(source, sink, byteCount, absoluteStart, plan.zeroRanges)
        }
        val cursor = Cursor(absoluteStart, byteCount)
        for (sample in targets) {
            copyGap(source, sink, sample, plan.zeroRanges, cursor)
            copySample(source, sink, sample, plan.signature, cursor)
        }
        copyTail(source, sink, plan.zeroRanges, cursor)
        return cursor.copied
    }

    private fun copyGap(
        source: BufferedSource,
        sink: BufferedSink,
        sample: SeiSample,
        zeroRanges: List<SampleRange>,
        cursor: Cursor,
    ) {
        if (sample.range.start < cursor.position) {
            fail("Video sample ranges overlap at ${sample.range.start}; refusing ambiguous SEI zeroing")
        }
        val gap = sample.range.start - cursor.position
        if (gap <= 0) return
        if (cursor.remaining != SampleRanges.UNBOUNDED && gap > cursor.remaining) {
            fail("Video sample range lies outside the 'mdat' box being copied")
        }
        val wrote = SampleRanges.copy(source, sink, gap, cursor.position, zeroRanges)
        cursor.copied += wrote
        cursor.position += wrote
        if (cursor.remaining != SampleRanges.UNBOUNDED) cursor.remaining -= wrote
    }

    private fun copySample(
        source: BufferedSource,
        sink: BufferedSink,
        sample: SeiSample,
        signature: ByteArray,
        cursor: Cursor,
    ) {
        val size = sample.range.endExclusive - sample.range.start
        if (cursor.remaining != SampleRanges.UNBOUNDED && size > cursor.remaining) {
            fail("Video sample range lies outside the 'mdat' box being copied")
        }
        zeroSeiInSample(source, sink, size, sample, signature)
        cursor.copied += size
        cursor.position += size
        if (cursor.remaining != SampleRanges.UNBOUNDED) cursor.remaining -= size
    }

    private fun copyTail(
        source: BufferedSource,
        sink: BufferedSink,
        zeroRanges: List<SampleRange>,
        cursor: Cursor,
    ) {
        val tail = SampleRanges.copy(source, sink, cursor.remaining, cursor.position, zeroRanges)
        if (cursor.remaining != SampleRanges.UNBOUNDED && tail != cursor.remaining) {
            fail("Truncated 'mdat': expected ${cursor.remaining} bytes, copied $tail")
        }
        cursor.copied += tail
    }

    private fun zeroSeiInSample(
        source: BufferedSource,
        sink: BufferedSink,
        sampleSize: Long,
        sample: SeiSample,
        signature: ByteArray,
    ) {
        var sampleRemaining = sampleSize
        while (sampleRemaining > 0) {
            if (sampleRemaining < sample.nalLengthSize) {
                val prefixBytes = sample.nalLengthSize
                fail("Video sample has $sampleRemaining byte(s) left, too few for a $prefixBytes-byte NAL prefix")
            }
            val prefix = readExact(source, sample.nalLengthSize)
            sink.write(prefix)
            sampleRemaining -= sample.nalLengthSize
            val nalLength = readNalLength(prefix)
            val headerBytes = if (sample.hevc) HEVC_HEADER_BYTES else H264_HEADER_BYTES
            if (nalLength < headerBytes || nalLength > sampleRemaining) {
                fail("Malformed NAL unit in video sample: declares $nalLength bytes with $sampleRemaining remaining")
            }
            val header = readExact(source, headerBytes)
            val restLength = nalLength - headerBytes
            if (isSei(header[0], sample.hevc)) {
                if (nalLength > MAX_SEI_NAL_BYTES) {
                    val limit = MAX_SEI_NAL_BYTES
                    fail("SEI NAL declares $nalLength bytes, above the $limit-byte memory limit")
                }
                val rest = readExact(source, restLength.toInt())
                sink.write(IsoBmffSeiSanitizer.zeroUserData(header + rest, signature))
            } else {
                sink.write(header)
                copyNalRest(source, sink, restLength)
            }
            sampleRemaining -= nalLength
        }
    }

    private fun copyNalRest(
        source: BufferedSource,
        sink: BufferedSink,
        restLength: Long,
    ) {
        if (restLength <= 0) return
        val wrote = SampleRanges.copy(source, sink, restLength, 0L, emptyList())
        if (wrote != restLength) {
            fail("Truncated NAL unit in video sample: expected $restLength bytes, copied $wrote")
        }
    }

    private fun readNalLength(prefix: ByteArray): Long {
        var nalLength = 0L
        for (byte in prefix) {
            nalLength = (nalLength shl Byte.SIZE_BITS) or (byte.toLong() and 0xFF)
        }
        return nalLength
    }

    private fun isSei(
        firstByte: Byte,
        hevc: Boolean,
    ): Boolean {
        val value = firstByte.toInt() and 0xFF
        val unitType = if (hevc) (value shr 1) and HEVC_MASK else value and H264_MASK
        return if (hevc) {
            unitType == NAL_TYPE_HEVC_PREFIX_SEI || unitType == NAL_TYPE_HEVC_SUFFIX_SEI
        } else {
            unitType == NAL_TYPE_H264_SEI
        }
    }

    private fun readExact(
        source: BufferedSource,
        count: Int,
    ): ByteArray =
        try {
            source.readByteArray(count.toLong())
        } catch (failure: EOFException) {
            val reason = failure.message ?: "source ended"
            fail("Truncated video sample: expected $count byte(s), $reason")
        }

    private fun fail(message: String): Nothing = throw IsoBmffParseException(message)
}
