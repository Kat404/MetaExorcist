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

    /** The `rbsp_trailing_bits` stop bit, and the only non-zero a stripped NAL can be left holding. */
    private const val RBSP_STOP_BIT: Byte = 0x80.toByte()

    /** The byte that keeps `00 00 01` from reading as a start code. */
    private const val EMULATION_PREVENTION: Byte = 0x03

    /** The three payload values a decoder would otherwise mistake for a start code prefix. */
    private const val MAX_ESCAPED_VALUE = 0x03

    /** Safe non-zero payload filler: does not create emulation-prevention sequences. */
    private const val SAFE_PAYLOAD_FILL: Byte = 0x41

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
     * Same-length mode: returns [nal] with the payload of every GPS-bearing
     * `user_data_unregistered` message neutralized **in place**, keeping the message type/size
     * fields, every byte count, sample size and chunk offset exactly where it was.
     *
     * A message is GPS-bearing when its payload starts with [signature] or carries an NMEA-style
     * sentence (`G[PN][A-Z]{3},`). `pic_timing`, the encoder's own message and any other SEI message
     * are left byte for byte. The payload replacement leaves bytes `0x00..0x03` untouched so the
     * byte positions of emulation-prevention escapes do not move; every other payload byte becomes a
     * safe non-zero filler, so no forbidden start-code sequence appears at the boundaries.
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
        return if (!valid) nal else neutralizeIfMatched(nal, bodyWidth, signature) ?: nal
    }

    private fun neutralizeIfMatched(
        nal: ByteArray,
        bodyWidth: Int,
        signature: ByteArray,
    ): ByteArray? {
        val unescaped = IsoBmffSeiGps.unescapeWithPositions(nal, bodyWidth, nal.size)
        val nmea = IsoBmffSeiGps.nmeaPositions(unescaped.bytes)
        val doomed = findMessages(unescaped.bytes, signature, nmea)
        if (doomed.isEmpty()) return null
        val copy = nal.copyOf()
        for (message in doomed) {
            for (rbspAt in message.payloadStart until message.endExclusive) {
                val ebspAt = unescaped.positions[rbspAt]
                if ((copy[ebspAt].toInt() and 0xFF) > MAX_ESCAPED_VALUE) {
                    copy[ebspAt] = SAFE_PAYLOAD_FILL
                }
            }
        }
        return copy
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
     * The messages carrying [signature] (or an NMEA sentence when [nmeaPositions] is given), with
     * their full range and where their payload starts over [rbsp].
     *
     * The walk advances by whole messages while the chain is intact and by a single byte once it is
     * not. That asymmetry is the whole point: while the chain parses, skipping is safe and fast, and
     * once something has gone wrong the only safe move is to look at every position.
     */
    private fun findMessages(
        rbsp: ByteArray,
        signature: ByteArray,
        nmeaPositions: IntArray? = null,
    ): List<SeiMessage> {
        val found = mutableListOf<SeiMessage>()
        var position = 0
        var chainBroken = false
        while (position < rbsp.size) {
            val isUserData = (rbsp[position].toInt() and 0xFF) == USER_DATA_UNREGISTERED_TYPE
            val skipped = chainBroken && !isUserData
            val declared = if (skipped) null else readSeiLength(rbsp, position + 1)
            val payloadStart = position + 1 + (declared?.width ?: 0)
            val end = payloadStart.toLong() + (declared?.value ?: 0L)
            val valid = !skipped && declared != null && end <= rbsp.size
            if (valid) {
                val last = end.toInt()
                val message = SeiMessage(position, payloadStart, last)
                val matches = isSeiMatch(rbsp, message, end - payloadStart, signature, nmeaPositions)
                if (matches) found.add(message)
                position =
                    when {
                        matches -> last
                        chainBroken -> position + 1
                        else -> last
                    }
            } else {
                if (!skipped) chainBroken = true
                position++
            }
        }
        return found
    }

    /**
     * Reads a standard SEI payload length: any number of `0xFF` bytes add 255 each, and the first
     * byte that is not `0xFF` is added as the final remainder.
     */
    private fun readSeiLength(
        data: ByteArray,
        start: Int,
    ): SeiLength? {
        var value = 0L
        var at = start
        while (at < data.size) {
            val byte = data[at].toInt() and 0xFF
            value += byte
            at++
            if (byte != 0xFF || value > (data.size - start).toLong()) {
                return SeiLength(value, at - start)
            }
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
        doomed: List<SeiMessage>,
    ): ByteArray {
        val out = Buffer()
        var cursor = 0
        doomed.forEach { message ->
            out.write(source, cursor, message.start - cursor)
            cursor = message.endExclusive
        }
        out.write(source, cursor, source.size - cursor)
        return out.readByteArray()
    }

    /** A decoded SEI payload length and how many length bytes it took. */
    private data class SeiLength(
        val value: Long,
        val width: Int,
    )
}

private const val USER_DATA_UNREGISTERED_TYPE = 5

/** One SEI message: full message start and payload `[payloadStart, endExclusive)`. */
private data class SeiMessage(
    val start: Int,
    val payloadStart: Int,
    val endExclusive: Int,
)

private fun isSeiMatch(
    rbsp: ByteArray,
    message: SeiMessage,
    declaredSize: Long,
    signature: ByteArray,
    nmeaPositions: IntArray?,
): Boolean {
    if ((rbsp[message.start].toInt() and 0xFF) != USER_DATA_UNREGISTERED_TYPE) return false
    val bySignature =
        declaredSize >= signature.size &&
            rbsp.copyOfRange(message.payloadStart, message.payloadStart + signature.size)
                .contentEquals(signature)
    val byNmea =
        nmeaPositions != null &&
            IsoBmffSeiGps.hasNmeaIn(nmeaPositions, message.payloadStart, message.endExclusive)
    return bySignature || byNmea
}
