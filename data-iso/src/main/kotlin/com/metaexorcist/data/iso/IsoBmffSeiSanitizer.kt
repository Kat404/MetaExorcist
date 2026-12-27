package com.metaexorcist.data.iso

import okio.Buffer

/**
 * Removes the SEI messages that carry a chosen signature from one NAL unit, leaving every other
 * message in it byte for byte.
 *
 * ## Message level, not NAL level
 *
 * FFmpeg's own `filter_units=remove_types=6` drops every SEI NAL, and with it the `pic_timing`
 * message that lives beside the GPS. `pic_timing` carries `pic_struct`, `cpb_removal_delay` and
 * `dpb_removal_delay`, and FFmpeg's decoder keeps state across those messages — it has to reference
 * the previous timecode — so dropping one is not free. Removing the single offending message is what
 * this object does instead.
 *
 * ## Why the message chain cannot be trusted
 *
 * x264 writes a `payloadSize` that does not decode as ff-coded. Measured over a 746-byte NAL it
 * claims 18 755 906 655 bytes, and it does so on every file x264 writes, with or without an injected
 * SEI: a plain `libx264` encode shows the same broken field. Nothing notices because an H.264 decoder
 * never parses SEI payloads — it only walks the length-prefixed NAL boundaries — so the chain is never
 * read by anything that would object.
 *
 * A parser that advances by the declared size therefore stops dead on essentially every real x264
 * file. This one resynchronizes instead: a message whose size does not fit what is left is skipped by
 * a single byte and the walk continues, and once the chain is known to be broken nothing is ever
 * skipped wholesale again, so a bogus size can never step over the real message.
 *
 * ## What it does not decide
 *
 * Whether the NAL has to go away entirely is answered here too — an SEI NAL left with no messages
 * carries no timing information and is returned empty so the caller drops it along with its
 * four-byte length prefix. What a removed message does to the sample table around it is the caller's
 * business.
 */
internal object IsoBmffSeiSanitizer {
    private const val H264_SEI_UNIT = 6

    /** HEVC `PREFIX_SEI` and `SUFFIX_SEI`, the same idea in two bytes instead of one. */
    private const val HEVC_PREFIX_SEI_UNIT = 39

    private const val HEVC_SUFFIX_SEI_UNIT = 40

    private val SEI_UNIT_TYPES = setOf(H264_SEI_UNIT, HEVC_PREFIX_SEI_UNIT, HEVC_SUFFIX_SEI_UNIT)

    /** H.264 puts `nal_unit_type` in the low five bits of a single header byte. */
    private const val H264_UNIT_TYPE_MASK = 0x1F

    /** HEVC shifts `nal_unit_type` one bit left inside six bits, so its header is two bytes wide. */
    private const val HEVC_UNIT_TYPE_MASK = 0x3F

    private const val HEVC_HEADER_SIZE = 2

    /** H.264's `user_data_unregistered`, whose payload is a 16-byte UUID followed by opaque bytes. */
    private const val USER_DATA_UNREGISTERED = 5

    /** A byte-counts-as-a-string field never needs more than eight 7-bit groups. */
    private const val MAX_FF_GROUPS = 8

    /** One ff-coded group carries seven value bits. */
    private const val FF_VALUE_MASK = 0x7F

    /** The `rbsp_trailing_bits` stop bit, and the only non-zero a stripped NAL can be left holding. */
    private const val RBSP_STOP_BIT: Byte = 0x80.toByte()

    /** The byte that keeps `00 00 01` from reading as a start code. */
    private const val EMULATION_PREVENTION: Byte = 0x03

    /** Top bit set on every ff-coded byte but the last. */
    private const val CONTINUATION_BIT = 0x80

    /** The three payload values a decoder would otherwise mistake for a start code prefix. */
    private const val MAX_ESCAPED_VALUE = 0x03

    /** The GPS SEI signature the fixtures inject; NMEA-bearing messages are matched too. */
    internal val GPS_SIGNATURE: ByteArray = "METAGHOSTFIXTURE".toByteArray(Charsets.US_ASCII)

    /**
     * Returns [nal] with every `user_data_unregistered` message whose payload starts with [signature]
     * removed, or an **empty array** when that leaves the NAL carrying no messages at all.
     *
     * A NAL that is not an SEI unit, or that carries no matching message, comes back as the very same
     * array it went in as.
     */
    fun removeUserData(
        nal: ByteArray,
        signature: ByteArray,
    ): ByteArray {
        val body = seiBody(nal, signature)
        val doomed = if (body == null) emptyList() else findMessages(body, signature)
        val kept = if (doomed.isEmpty() || body == null) null else removeRanges(body, doomed)
        return when {
            kept == null -> nal
            kept.none { it != 0.toByte() && it != RBSP_STOP_BIT } -> ByteArray(0)
            else -> withHeader(nal[0], escape(kept))
        }
    }

    /**
     * Same-length mode: returns [nal] with the GPS-bearing `user_data_unregistered` messages
     * overwritten with zeros **in place**, keeping every byte count, sample size and chunk offset
     * exactly where it was.
     *
     * A message is GPS-bearing when its payload starts with [signature] or carries an NMEA-style
     * sentence (`G[PN][A-Z]{3},`). `pic_timing`, the encoder's own message and any other SEI message
     * are left byte for byte.
     */
    fun zeroUserData(
        nal: ByteArray,
        signature: ByteArray,
    ): ByteArray {
        val header = nal.firstOrNull()?.toInt()?.and(0xFF)
        val h264 = header != null && (header and H264_UNIT_TYPE_MASK) == H264_SEI_UNIT
        val unitType =
            when {
                header == null -> -1
                h264 -> header and H264_UNIT_TYPE_MASK
                else -> (header shr 1) and HEVC_UNIT_TYPE_MASK
            }
        val bodyWidth = if (h264) 1 else HEVC_HEADER_SIZE
        val valid = signature.isNotEmpty() && unitType in SEI_UNIT_TYPES && nal.size > bodyWidth
        val zeroed =
            if (!valid) {
                null
            } else {
                val unescaped = IsoBmffSeiGps.unescapeWithPositions(nal, bodyWidth, nal.size)
                val doomed = findMessages(unescaped.bytes, signature, matchNmea = true)
                if (doomed.isEmpty()) {
                    null
                } else {
                    nal.copyOf().apply {
                        for (range in doomed) {
                            fill(0, unescaped.positions[range.first], unescaped.positions[range.last] + 1)
                        }
                    }
                }
            }
        return zeroed ?: nal
    }

    private fun withHeader(
        header: Byte,
        body: ByteArray,
    ): ByteArray {
        val rebuilt = ByteArray(1 + body.size)
        rebuilt[0] = header
        body.copyInto(rebuilt, 1)
        return rebuilt
    }

    /**
     * The RBSP the messages live in, or `null` when [nal] is not an SEI unit at all.
     *
     * H.264 packs `nal_unit_type` into the low five bits of one byte. HEVC shifts it left by one and
     * follows it with a second byte. Checking H.264 first is also the only order that is unambiguous:
     * an H.264 SEI NAL and a HEVC `nal_unit_type` 3 NAL start with the same byte.
     */
    private fun seiBody(
        nal: ByteArray,
        signature: ByteArray,
    ): ByteArray? {
        val header = nal.firstOrNull()?.toInt()?.and(0xFF)
        val h264 = header != null && (header and H264_UNIT_TYPE_MASK) == H264_SEI_UNIT
        val unitType =
            when {
                header == null -> -1
                h264 -> header and H264_UNIT_TYPE_MASK
                else -> (header shr 1) and HEVC_UNIT_TYPE_MASK
            }
        val bodyWidth = if (h264) 1 else HEVC_HEADER_SIZE
        return if (signature.isEmpty() || unitType !in SEI_UNIT_TYPES) {
            null
        } else {
            unescape(nal, bodyWidth, nal.size)
        }
    }

    /**
     * The byte ranges of the messages carrying [signature], as `[start, end)` pairs over [rbsp].
     *
     * The walk advances by whole messages while the chain is intact and by a single byte once it is
     * not. That asymmetry is the whole point: while the chain parses, skipping is safe and fast, and
     * once something has gone wrong the only safe move is to look at every position.
     */
    private fun findMessages(
        rbsp: ByteArray,
        signature: ByteArray,
        matchNmea: Boolean = false,
    ): List<IntRange> {
        val found = mutableListOf<IntRange>()
        var position = 0
        var chainBroken = false
        while (position < rbsp.size) {
            val declared = readFfCoded(rbsp, position + 1)
            val payloadStart = position + 1 + (declared?.width ?: 0)
            val end = payloadStart.toLong() + (declared?.value ?: 0L)
            if (declared == null || end > rbsp.size) {
                chainBroken = true
                position++
                continue
            }
            val last = end.toInt()
            val isUserData = (rbsp[position].toInt() and 0xFF) == USER_DATA_UNREGISTERED
            val bySignature =
                isUserData && declared.value >= signature.size && startsWith(rbsp, payloadStart, signature)
            val byNmea = matchNmea && isUserData && IsoBmffSeiGps.containsNmea(rbsp, payloadStart, last)
            val carries = bySignature || byNmea
            when {
                carries -> {
                    found.add(position until last)
                    position = last
                }
                chainBroken -> position++
                else -> position = last
            }
        }
        return found
    }

    /** An ff-coded value: seven bits per byte, each but the last with its top bit set. */
    private fun readFfCoded(
        data: ByteArray,
        start: Int,
    ): FfCoded? {
        var value = 0L
        var groups = 0
        var at = start
        while (at < data.size && groups < MAX_FF_GROUPS) {
            val byte = data[at].toInt() and 0xFF
            value = value or ((byte and FF_VALUE_MASK).toLong() shl (7 * groups))
            at++
            groups++
            if (byte < CONTINUATION_BIT) return FfCoded(value, groups)
        }
        return null
    }

    /** The EBSP-to-RBSP direction: a `0x03` standing in for a byte that would start a start code. */
    private fun unescape(
        source: ByteArray,
        from: Int,
        to: Int,
    ): ByteArray {
        val out = Buffer()
        var zeros = 0
        for (at in from until to) {
            val byte = source[at]
            if (zeros == 2 && byte == EMULATION_PREVENTION) {
                zeros = 0
                continue
            }
            if (byte.toInt() == 0) zeros++ else zeros = 0
            out.writeByte(byte.toInt())
        }
        return out.readByteArray()
    }

    /** The RBSP-to-EBSP direction, and the reason removal needs a writer and not just a splice. */
    private fun escape(source: ByteArray): ByteArray {
        val out = Buffer()
        var zeros = 0
        for (byte in source) {
            val value = byte.toInt() and 0xFF
            if (zeros == 2 && value <= MAX_ESCAPED_VALUE) {
                out.writeByte(EMULATION_PREVENTION.toInt())
                zeros = 0
            }
            if (value == 0) zeros++ else zeros = 0
            out.writeByte(value)
        }
        return out.readByteArray()
    }

    private fun removeRanges(
        source: ByteArray,
        doomed: List<IntRange>,
    ): ByteArray {
        val out = Buffer()
        var cursor = 0
        doomed.forEach { range ->
            out.write(source, cursor, range.first - cursor)
            cursor = range.last + 1
        }
        out.write(source, cursor, source.size - cursor)
        return out.readByteArray()
    }

    private fun startsWith(
        data: ByteArray,
        at: Int,
        needle: ByteArray,
    ): Boolean = data.copyOfRange(at, at + needle.size).contentEquals(needle)

    /** A decoded ff-coded field and how many bytes it took. */
    private data class FfCoded(
        val value: Long,
        val width: Int,
    )
}
