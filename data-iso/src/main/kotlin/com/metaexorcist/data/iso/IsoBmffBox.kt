package com.metaexorcist.data.iso

import okio.Buffer
import okio.BufferedSink
import okio.BufferedSource

/**
 * An ISO Base Media File Format box header and its payload, per ISO/IEC 14496-12 section 4.2.
 *
 * Every box on the wire starts with the same 8-byte header, all integers big-endian:
 *
 * ```
 *  0        4        8                         16            8 + headerSize
 *  +--------+--------+-------------------------+-------------+
 *  |  size  |  type  | largesize (size == 1)   | usertype    |  payload  |
 *  +--------+--------+-------------------------+-------------+
 * ```
 *
 * - `size` — unsigned 32-bit total box size **including** this header. `1` means "the real size is
 *   in the 64-bit `largesize` field that follows `type`", `0` means "this box runs to the end of the
 *   enclosing container or file". Every other value is the real size.
 * - `type` — four characters. Parsed as ISO-8859-1 rather than US-ASCII on purpose: iTunes `ilst`
 *   metadata keys are copyright-prefixed (`0xA9` + `nam`), and US-ASCII would silently corrupt them.
 * - `largesize` — present exactly when `size == 1`. Legal even for tiny payloads, and this class
 *   preserves the form it was parsed with instead of re-deriving it.
 * - `extendedType` — 16-byte user type, present exactly when `type == "uuid"`, before the payload.
 * - `payload` — every remaining byte of the box.
 *
 * The class keeps the *declared* wire fields rather than a normalized size, so a read/write cycle
 * reproduces the input byte for byte. Instances are immutable and validated on construction: a box
 * whose declared size disagrees with its own header plus payload cannot be built or written.
 *
 * Byte-valued properties are compared by reference by the generated `equals`; compare `payload` and
 * `extendedType` with `contentEquals`.
 */
internal data class IsoBmffBox(
    val size: Long,
    val type: String,
    val largesize: Long? = null,
    val extendedType: ByteArray? = null,
    val payload: ByteArray = ByteArray(0),
) {
    init {
        require(type.length == TYPE_LENGTH && type.all { it.code <= 0xFF }) {
            "Box type must be $TYPE_LENGTH characters encodable in ISO-8859-1, got '$type'"
        }
        require(size in 0..UINT32_MAX) { "Box size field must fit in 32 unsigned bits, got $size" }
        require((largesize == null) == (size != LARGESIZE_MARKER)) {
            "Box size field must be $LARGESIZE_MARKER exactly when largesize is present, " +
                "got size=$size largesize=$largesize"
        }
        require(extendedType == null || type == TYPE_UUID) {
            "Only '$TYPE_UUID' boxes carry an extended type, got '$type'"
        }
        require(extendedType == null || extendedType.size == EXTENDED_TYPE_LENGTH) {
            "Extended type must be $EXTENDED_TYPE_LENGTH bytes, got ${extendedType?.size}"
        }
        val declaredSize = largesize ?: size
        require(declaredSize == SIZE_TO_END || declaredSize == headerSize.toLong() + payload.size) {
            "Box '$type' declares $declaredSize bytes but carries ${headerSize + payload.size}"
        }
    }

    /** Bytes this box spends on its header, which the payload size is measured against. */
    val headerSize: Int
        get() = computeHeaderSize(largesize != null, extendedType != null)

    companion object {
        /** The one box type that carries a 16-byte extended user type. */
        const val TYPE_UUID: String = "uuid"

        /** `size` + `type`: the fixed part of every header. */
        const val HEADER_SIZE: Int = 8

        private const val TYPE_LENGTH = 4
        private const val LARGESIZE_LENGTH = 8
        private const val EXTENDED_TYPE_LENGTH = 16
        private const val LARGESIZE_MARKER = 1L
        private const val SIZE_TO_END = 0L
        private const val UINT32_MAX = 0xFFFFFFFFL

        /**
         * Reads one box from [source].
         *
         * @throws IsoBmffParseException if the header is truncated, if the declared size is smaller
         *   than the header it describes, or if fewer payload bytes are available than declared.
         */
        fun read(source: BufferedSource): IsoBmffBox {
            val header = IsoBmffHeader.read(source)
            // A payload is materialized in memory, so callers walking a real file must skip the
            // large boxes (`mdat`) instead of reading them.
            val payload =
                if (header.extendsToEnd) {
                    readToEndCapped(source, header.type)
                } else {
                    source.readRequiredBytes(
                        header.payloadSize.inMemory("box '${header.type}'"),
                        "payload of box '${header.type}'",
                    )
                }
            return IsoBmffBox(header.size, header.type, header.largesize, header.extendedType, payload)
        }

        /** Writes [box] to [sink] in the exact form its declared fields describe. */
        fun write(box: IsoBmffBox, sink: BufferedSink) {
            sink.writeInt(box.size.toInt())
            sink.write(box.type.toByteArray(Charsets.ISO_8859_1))
            box.largesize?.let(sink::writeLong)
            box.extendedType?.let(sink::write)
            sink.write(box.payload)
        }

        private fun computeHeaderSize(hasLargesize: Boolean, hasExtendedType: Boolean): Int =
            HEADER_SIZE +
                (if (hasLargesize) LARGESIZE_LENGTH else 0) +
                if (hasExtendedType) EXTENDED_TYPE_LENGTH else 0
    }
}

/**
 * This payload's length as an [Int], or a tagged failure when it is past what a reader can hold.
 *
 * A `size` between 2^31 and 2^32 — or a 64-bit `largesize` — casts to a **negative** Int, and okio's
 * `readByteArray` rejects a negative count with `IllegalArgumentException`, not `EOFException`. That
 * exception is not caught by the truncation path, so a malformed header used to leave the parser with
 * an opaque `byteCount: -1294967304` instead of the failure this package names everywhere else.
 */
private fun Long.inMemory(what: String): Int {
    if (this <= MAX_IN_MEMORY_BOX_BYTES) return toInt()
    throw IsoBmffParseException(
        "Malformed box: $what declares $this bytes of payload, more than any reader holds in memory " +
            "(limit $MAX_IN_MEMORY_BOX_BYTES bytes)",
    )
}

private fun readToEndCapped(
    source: BufferedSource,
    type: String,
): ByteArray {
    val payload = Buffer()
    val chunk = ByteArray(64 * 1024)
    var total = 0L
    while (true) {
        val read = source.read(chunk, 0, chunk.size)
        if (read < 0) break
        total += read
        if (total > MAX_IN_MEMORY_BOX_BYTES) {
            throw IsoBmffParseException(
                "Malformed box: box '$type' runs to the end of its scope and declares more than " +
                    "any reader holds in memory (limit $MAX_IN_MEMORY_BOX_BYTES bytes)",
            )
        }
        payload.write(chunk, 0, read)
    }
    return payload.readByteArray()
}

/**
 * Largest box payload materialized in memory. A long video's `moov` is far smaller; a hostile box
 * claiming gigabytes must be refused with the domain error before the app tries to allocate it.
 */
internal const val MAX_IN_MEMORY_BOX_BYTES: Long = 16L * 1024 * 1024
