package com.metaexorcist.data.iso

import okio.BufferedSource
import java.io.EOFException

/**
 * The decoded fixed part of an ISO/IEC 14496-12 box header: everything the wire declares about a box
 * *before* its payload, with no payload attached.
 *
 * ```
 *  0        4        8                         16            8 + headerSize
 *  +--------+--------+-------------------------+-------------+
 *  |  size  |  type  | largesize (size == 1)   | usertype    |  payload  |
 *  +--------+--------+-------------------------+-------------+
 * ```
 *
 * - `size` — the raw 32-bit wire field, kept unnormalized so the form the box was read with survives
 *   (`1` is still `1` even when [largesize] carries the real value, `0` is still `0`).
 * - `type` — four characters decoded as ISO-8859-1, because iTunes `ilst` keys are
 *   copyright-prefixed (`0xA9` + `nam`) and US-ASCII would corrupt them.
 * - `largesize` — present exactly when `size == 1`.
 * - `extendedType` — the 16-byte user type, present exactly when `type == "uuid"`.
 *
 * Both readers in this package split on the same seam: this class owns everything up to the payload,
 * and each caller decides what to do with the payload — [IsoBmffBox] materializes it in memory,
 * [IsoBmffTreeReader] discards it. Keeping the header decode in one place is what stops the two
 * paths from disagreeing about where a box starts.
 */
internal data class IsoBmffHeader(
    val size: Long,
    val type: String,
    val largesize: Long? = null,
    val extendedType: ByteArray? = null,
) {
    /** Bytes this header spends on the wire, which the payload size is measured against. */
    val headerSize: Int
        get() = computeHeaderSize(largesize != null, extendedType != null)

    /** Size the box declares in total, header included: [largesize] when present, else [size]. */
    val declaredSize: Long
        get() = largesize ?: size

    /**
     * True when the box declares `size == 0`, the ISO/IEC 14496-12 form that means "runs to the end
     * of the enclosing scope". The scope is *not* the stream at every level: inside a container it
     * is that container, so the payload length can only be resolved by whoever knows the boundary.
     *
     * The **32-bit** field is what carries that form. A `largesize` of zero is not the same thing:
     * `size == 1` defers the length to the 64-bit field, and a `largesize` below the header it
     * follows is a malformed box, not a box that runs to the end. Reading it as "to the end" made a
     * file that declared `size == 1` and `largesize == 0` get copied **verbatim, metadata and all**,
     * and the tool reported it as sanitized.
     */
    val extendsToEnd: Boolean
        get() = size == SIZE_TO_END

    /**
     * Payload bytes for a box with a concrete [declaredSize]. Meaningless when [extendsToEnd], which
     * is precisely the case the streaming reader resolves against its container boundary.
     */
    val payloadSize: Long
        get() = declaredSize - headerSize

    companion object {
        /** `size` + `type`: the fixed part of every header. */
        const val HEADER_SIZE: Int = 8

        /** The `size` value that defers the real length to the enclosing scope. */
        const val SIZE_TO_END: Long = 0L

        /** The `size` value that defers the real length to the 64-bit `largesize` field. */
        const val LARGESIZE_MARKER: Long = 1L

        private const val TYPE_LENGTH = 4
        private const val LARGESIZE_LENGTH = 8
        private const val EXTENDED_TYPE_LENGTH = 16

        /**
         * Reads one header from [source], consuming nothing beyond it.
         *
         * @throws IsoBmffParseException if the header is truncated, or if the declared size is
         *   smaller than the header it describes — such a box could never contain its own header.
         */
        fun read(source: BufferedSource): IsoBmffHeader {
            val size = source.readRequiredBytes(TYPE_LENGTH, "size field").toBigEndianLong()
            val type = source.readRequiredBytes(TYPE_LENGTH, "type field").toString(Charsets.ISO_8859_1)
            val largesize =
                if (size == LARGESIZE_MARKER) {
                    source.readRequiredBytes(LARGESIZE_LENGTH, "largesize field").toBigEndianLong()
                } else {
                    null
                }
            if (largesize == Long.MAX_VALUE) {
                throw IsoBmffParseException(
                    "Box '$type' declares a 64-bit largesize of Long.MAX_VALUE, which cannot fit in any file",
                )
            }
            val extendedType =
                if (type == IsoBmffBox.TYPE_UUID) {
                    source.readRequiredBytes(EXTENDED_TYPE_LENGTH, "uuid extended type")
                } else {
                    null
                }

            val header = IsoBmffHeader(size, type, largesize, extendedType)
            if (!header.extendsToEnd && header.declaredSize < header.headerSize) {
                throw IsoBmffParseException(
                    "Box '$type' declares ${header.declaredSize} bytes but its header alone needs ${header.headerSize}",
                )
            }
            return header
        }

        private fun computeHeaderSize(hasLargesize: Boolean, hasExtendedType: Boolean): Int =
            HEADER_SIZE +
                (if (hasLargesize) LARGESIZE_LENGTH else 0) +
                if (hasExtendedType) EXTENDED_TYPE_LENGTH else 0
    }
}

/**
 * Reads exactly [byteCount] bytes or fails with a parse error.
 *
 * okio signals a short read by throwing [EOFException], which is the only `java.io` type this module
 * is allowed to see; converting it here keeps every caller from having to catch it, and keeps an
 * out-of-range read from ever escaping as a raw okio or index exception.
 */
internal fun BufferedSource.readRequiredBytes(
    byteCount: Int,
    what: String,
): ByteArray =
    try {
        readByteArray(byteCount.toLong())
    } catch (_: EOFException) {
        throw IsoBmffParseException(
            "Truncated box: $what needs $byteCount bytes, ${buffer.size} available",
        )
    }

/** Decodes a big-endian unsigned byte sequence, the byte order every ISO base media field uses. */
internal fun ByteArray.toBigEndianLong(): Long =
    fold(0L) { acc, byte -> (acc shl BITS_PER_BYTE) or (byte.toLong() and BYTE_MASK) }

/** How far each byte shifts the accumulator left when assembling a big-endian integer. */
private const val BITS_PER_BYTE = 8

/** Keeps only the low byte of a value, turning a signed Kotlin byte into its unsigned one. */
private const val BYTE_MASK = 0xFFL
