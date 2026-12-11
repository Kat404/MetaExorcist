package com.metaexorcist.data.iso

import okio.Buffer
import okio.Source
import okio.Timeout
import java.nio.channels.FileChannel

/**
 * A [IsoBmffSeekableInput] over a file on disk.
 *
 * ## Why a channel and not a stream
 *
 * The point of a seekable input is that the ranges do not have to be read **in order**, and a
 * `FileChannel` reads **positionally**: each range is read at its own offset without moving the
 * channel's position, so two open ranges never get in each other's way.
 *
 * The channel belongs to whoever opened it. Closing a range does not close the file, because the
 * engine opens several ranges over the same file and the last one closed is not the last one used.
 */
class FileSeekableInput(
    private val channel: FileChannel,
) : IsoBmffSeekableInput {
    override val size: Long get() = channel.size()

    override fun openAt(offset: Long, length: Long): Source = ChannelRangeSource(channel, offset, length)
}

/**
 * A stream over one range of a [FileChannel], read positionally.
 *
 * The bytes land in the sink's buffer as they are read, so a range of any size costs one buffer and
 * not one copy of the range.
 */
private class ChannelRangeSource(
    private val channel: FileChannel,
    start: Long,
    length: Long,
) : Source {
    private var position = start
    private var remaining = length

    /** The window every read goes through, so a range of any size costs one buffer. */
    private val chunk = java.nio.ByteBuffer.allocate(CHUNK_BYTES)

    override fun read(
        sink: Buffer,
        byteCount: Long,
    ): Long {
        val wanted = minOf(byteCount, remaining, chunk.capacity().toLong()).toInt()
        val read = if (wanted <= 0) 0 else readChunk(wanted)
        if (read <= 0) return -1
        chunk.flip()
        sink.write(chunk)
        position += read
        remaining -= read
        return read.toLong()
    }

    /** Reads up to [wanted] bytes into the chunk. The chunk is flipped by the caller. */
    private fun readChunk(wanted: Int): Int {
        chunk.clear()
        chunk.limit(wanted)
        return channel.read(chunk, position)
    }

    override fun timeout(): Timeout = Timeout.NONE

    /** The channel belongs to whoever opened it: closing a range must not close the file. */
    override fun close() = Unit

    private companion object {
        /** The window every read goes through. */
        const val CHUNK_BYTES = 64 * 1024
    }
}
