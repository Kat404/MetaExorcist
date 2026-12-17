package com.metaexorcist.data.iso

import okio.Buffer
import okio.BufferedSink
import okio.BufferedSource

/** The zero chunk written in place of metadata, shared so the copy stays bounded and constant. */
private const val ZERO_CHUNK_BYTES = 64 * 1024
private val ZERO_CHUNK = ByteArray(ZERO_CHUNK_BYTES)

/** Writes a `free` box of exactly [total] bytes, header included, with a zeroed payload. */
internal fun writeZeroedFree(
    total: Long,
    sink: BufferedSink,
) {
    if (total < IsoBmffBox.HEADER_SIZE) {
        throw IsoBmffParseException("Box declares $total bytes, fewer than an 8-byte box header")
    }
    val headerSize =
        if (total <= 0xFFFFFFFFL) {
            sink.writeInt(total.toInt())
            sink.write("free".toByteArray(Charsets.ISO_8859_1))
            IsoBmffBox.HEADER_SIZE
        } else {
            if (total < IsoBmffBox.HEADER_SIZE + 8) {
                throw IsoBmffParseException("Box declares $total bytes, too few for a largesize header")
            }
            sink.writeInt(1)
            sink.write("free".toByteArray(Charsets.ISO_8859_1))
            sink.writeLong(total)
            IsoBmffBox.HEADER_SIZE + 8
        }
    writeZeros(sink, total - headerSize)
}

/** Writes a `free` box that declares size 0 (runs to the end) and zero-fills exactly [total] bytes. */
internal fun writeZeroedFreeToEnd(
    total: Long,
    sink: BufferedSink,
) {
    if (total < IsoBmffBox.HEADER_SIZE) {
        throw IsoBmffParseException("Box declares $total bytes, fewer than an 8-byte box header")
    }
    sink.writeInt(0)
    sink.write("free".toByteArray(Charsets.ISO_8859_1))
    writeZeros(sink, total - IsoBmffBox.HEADER_SIZE)
}

/**
 * Replaces a top-level metadata box located by the seekable route with a same-length zeroed `free`,
 * refusing a tail that shrank or changed length after the walk located it.
 */
internal fun writeReplacedMetadataBox(
    box: LocatedBox,
    available: Long,
    sink: BufferedSink,
) {
    if (box.totalSize > available) {
        throw IsoBmffParseException(
            "Truncated box '${box.type}' at offset ${box.offset}: " +
                "declares ${box.totalSize} bytes, $available available",
        )
    }
    if (box.extendsToEnd && box.totalSize != available) {
        throw IsoBmffParseException(
            "Box '${box.type}' at offset ${box.offset} changed length while sanitizing; " +
                "refusing a stale trailing span",
        )
    }
    if (box.extendsToEnd) {
        writeZeroedFreeToEnd(box.totalSize, sink)
    } else {
        writeZeroedFree(box.totalSize, sink)
    }
}

internal fun writeZeros(
    sink: BufferedSink,
    count: Long,
) {
    var remaining = count
    while (remaining > 0) {
        val chunk = minOf(remaining, ZERO_CHUNK_BYTES.toLong()).toInt()
        sink.write(ZERO_CHUNK, 0, chunk)
        remaining -= chunk
    }
}

internal fun discardSource(
    source: BufferedSource,
    bytes: Long,
    type: String,
) {
    var remaining = bytes
    val discard = Buffer()
    while (remaining > 0) {
        val read = source.read(discard, minOf(remaining, ZERO_CHUNK_BYTES.toLong()))
        if (read < 0) {
            throw IsoBmffParseException(
                "Truncated box: top-level '$type' declares $bytes bytes, ${bytes - remaining} available",
            )
        }
        discard.clear()
        remaining -= read
    }
}

/**
 * Rewrites a top-level box that runs to the end of the file as a `free` with size 0, zeroing every
 * byte it covered while keeping the total length identical.
 */
internal fun copyUnboundedMetadataAsZeroedFree(
    source: BufferedSource,
    out: BufferedSink,
    header: IsoBmffHeader,
): Long {
    // `free` with size 0 means "to the end of the file"; keep the form while zeroing everything.
    out.writeInt(0)
    out.write("free".toByteArray(Charsets.ISO_8859_1))
    var written = IsoBmffBox.HEADER_SIZE.toLong()
    discardSource(source, header.headerSize.toLong(), header.type)
    val extraHeader = (header.headerSize - IsoBmffBox.HEADER_SIZE).toLong()
    if (extraHeader > 0) {
        writeZeros(out, extraHeader)
        written += extraHeader
    }
    val chunk = ByteArray(ZERO_CHUNK_BYTES)
    while (true) {
        val read = source.read(chunk, 0, chunk.size)
        if (read <= 0) break
        out.write(ZERO_CHUNK, 0, read)
        written += read
    }
    return written
}
