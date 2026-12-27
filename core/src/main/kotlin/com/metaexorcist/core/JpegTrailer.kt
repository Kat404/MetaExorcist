package com.metaexorcist.core

import okio.BufferedSink
import okio.BufferedSource

/**
 * Copies a JPEG scan through its `EOI` and decides what to do with the bytes behind it.
 *
 * The picture bytes from `SOS` through `EOI` are copied byte for byte. What follows `EOI` is a
 * trailer: Motion Photo puts an MP4 there, Ultra HDR puts a gain map JPEG there. A trailer that is
 * recognised is stripped; a trailer that is not recognised is refused instead of reported clean.
 */
internal object JpegTrailer {
    private const val CHUNK = 64 * 1024
    private const val TRAILER_PREFIX_BYTES = 64
    private const val EOI_LOW = 0xD9
    private const val SOI_LOW = 0xD8
    private const val MARKER = 0xFF
    private const val FTYP_OFFSET = 4
    private const val FTYP_LENGTH = 4
    private const val JPEG_MIN_TRAILER = 3

    private class ScanState(
        var pendingFF: Boolean = false,
    )

    fun copyScanAndHandleTrailer(
        sink: BufferedSink,
        initial: ByteArray,
        scanOffset: Int,
        scanHeaderEnd: Int,
        source: BufferedSource,
    ) {
        sink.write(initial, scanOffset, scanHeaderEnd - scanOffset)
        val state = ScanState()
        val tail =
            if (scanHeaderEnd < initial.size) {
                initial.copyOfRange(scanHeaderEnd, initial.size)
            } else {
                ByteArray(0)
            }
        val trailerFromTail = copyUntilEoi(sink, tail, tail.size, state)
        if (trailerFromTail >= 0) {
            handleTrailer(tail.copyOfRange(trailerFromTail, tail.size), source)
        } else {
            val chunk = ByteArray(CHUNK)
            var trailerStart = -1
            while (trailerStart < 0) {
                val read = source.read(chunk, 0, chunk.size)
                if (read < 0) {
                    trailerStart = 0
                } else {
                    trailerStart = copyUntilEoi(sink, chunk, read, state)
                    if (trailerStart >= 0) {
                        handleTrailer(chunk.copyOfRange(trailerStart, read), source)
                    }
                }
            }
        }
    }

    private fun copyUntilEoi(
        sink: BufferedSink,
        chunk: ByteArray,
        length: Int,
        state: ScanState,
    ): Int {
        for (index in 0 until length) {
            val value = chunk[index].toInt() and 0xFF
            if (state.pendingFF && value == EOI_LOW) {
                sink.write(chunk, 0, index)
                sink.writeByte(EOI_LOW)
                return index + 1
            }
            state.pendingFF = value == MARKER
        }
        sink.write(chunk, 0, length)
        return -1
    }

    private fun handleTrailer(
        initial: ByteArray,
        source: BufferedSource,
    ) {
        val prefix = trailerPrefix(initial, source)
        if (prefix.isEmpty()) return
        if (!isIsoBmff(prefix) && !isJpeg(prefix)) {
            throw SanitizationException.MalformedFile(
                IllegalStateException(
                    "carrying trailing bytes after EOI that are not a recognised JPEG carrier; " +
                        "refusing to report it clean",
                ),
            )
        }
    }

    private fun trailerPrefix(
        initial: ByteArray,
        source: BufferedSource,
    ): ByteArray {
        if (initial.size >= TRAILER_PREFIX_BYTES) return initial.copyOf(TRAILER_PREFIX_BYTES)
        val prefix = ByteArray(TRAILER_PREFIX_BYTES)
        initial.copyInto(prefix, 0)
        var filled = initial.size
        val chunk = ByteArray(CHUNK)
        while (filled < TRAILER_PREFIX_BYTES) {
            val wanted = minOf(chunk.size, TRAILER_PREFIX_BYTES - filled)
            val read = source.read(chunk, 0, wanted)
            if (read < 0) break
            chunk.copyInto(prefix, filled, 0, read)
            filled += read
        }
        return prefix.copyOf(filled)
    }

    private fun isIsoBmff(prefix: ByteArray): Boolean =
        prefix.size >= FTYP_OFFSET + FTYP_LENGTH &&
            String(prefix, FTYP_OFFSET, FTYP_LENGTH, Charsets.ISO_8859_1) == "ftyp"

    private fun isJpeg(prefix: ByteArray): Boolean =
        prefix.size >= JPEG_MIN_TRAILER &&
            (prefix[0].toInt() and 0xFF) == MARKER &&
            (prefix[1].toInt() and 0xFF) == SOI_LOW &&
            (prefix[2].toInt() and 0xFF) == MARKER
}
