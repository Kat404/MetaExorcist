package com.metaexorcist.data.iso

import okio.Buffer
import okio.Source
import okio.Timeout
import java.io.IOException

internal fun be32(value: Long): ByteArray =
    byteArrayOf(
        (value ushr 24).toByte(),
        (value ushr 16).toByte(),
        (value ushr 8).toByte(),
        value.toByte(),
    )

internal fun be16(value: Int): ByteArray = byteArrayOf((value ushr 8).toByte(), value.toByte())

internal fun be64(value: Long): ByteArray = ByteArray(8) { (value ushr ((7 - it) * 8)).toByte() }

internal fun box(
    type: String,
    payload: ByteArray = ByteArray(0),
): ByteArray =
    Buffer()
        .writeInt(IsoBmffBox.HEADER_SIZE + payload.size)
        .write(type.toByteArray(Charsets.ISO_8859_1))
        .write(payload)
        .readByteArray()

internal fun concat(vararg parts: ByteArray): ByteArray =
    Buffer().apply { parts.forEach(::write) }.readByteArray()

internal fun hdlr(handler: String): ByteArray =
    box(
        "hdlr",
        concat(
            byteArrayOf(0, 0, 0, 0),
            ByteArray(4),
            handler.toByteArray(Charsets.ISO_8859_1),
            ByteArray(12),
            "Name".toByteArray(Charsets.ISO_8859_1),
        ),
    )

internal fun sampleEntryPayload(dataReferenceIndex: Int = 1): ByteArray =
    concat(ByteArray(6), be16(dataReferenceIndex))

/** A complete VisualSampleEntry payload with an `avcC` or `hvcC` declaring 4-byte NAL lengths. */
internal fun visualSampleEntryPayload(configType: String = "avcC"): ByteArray {
    val config =
        if (configType == "hvcC") {
            box("hvcC", ByteArray(23).also { it[21] = 3 })
        } else {
            box("avcC", ByteArray(5).also { it[4] = 3 })
        }
    return concat(
        ByteArray(6),
        be16(1),
        ByteArray(16),
        be16(160),
        be16(120),
        ByteArray(8),
        ByteArray(4),
        be16(1),
        ByteArray(32),
        be16(24),
        be16(0xFFFF),
        config,
    )
}

/** A valid 4-byte-prefixed AVC sample of [size] bytes whose NAL is not an SEI unit. */
internal fun avcSample(size: Int): ByteArray {
    require(size >= 5) { "an AVCC sample needs a 4-byte prefix and a NAL header" }
    val bytes = ByteArray(size) { 0x41 }
    val length = size - 4
    bytes[0] = ((length ushr 24) and 0xFF).toByte()
    bytes[1] = ((length ushr 16) and 0xFF).toByte()
    bytes[2] = ((length ushr 8) and 0xFF).toByte()
    bytes[3] = (length and 0xFF).toByte()
    bytes[4] = 0x41
    return bytes
}

internal fun defaultSampleEntryPayload(entryType: String): ByteArray =
    when (entryType) {
        "avc1", "avc2", "avc3", "avc4", "dvav", "dva1" -> visualSampleEntryPayload("avcC")
        "hvc1", "hev1", "hvm1", "dvh1", "dvhe" -> visualSampleEntryPayload("hvcC")
        else -> sampleEntryPayload()
    }

internal fun stsd(
    entryType: String,
    entryPayload: ByteArray = defaultSampleEntryPayload(entryType),
): ByteArray = stsdEntries(box(entryType, entryPayload))

internal fun stsdEntries(vararg entries: ByteArray): ByteArray =
    box(
        "stsd",
        concat(byteArrayOf(0, 0, 0, 0), be32(entries.size.toLong()), *entries),
    )

/** An `stsd` whose single sample entry uses the `size == 1` + `largesize` header form. */
internal fun stsdExtended(
    entryType: String,
    entryPayload: ByteArray = defaultSampleEntryPayload(entryType),
): ByteArray {
    val entry =
        IsoBmffBox(
            size = 1,
            type = entryType,
            largesize = 16L + entryPayload.size,
            payload = entryPayload,
        )
    val raw = Buffer().apply { IsoBmffBox.write(entry, this) }.readByteArray()
    return box(
        "stsd",
        concat(byteArrayOf(0, 0, 0, 0), be32(1), raw),
    )
}

/** A `dinf/dref` with one self-contained `url ` entry: media data lives in this file. */
internal fun localDref(): ByteArray =
    box(
        "dinf",
        box(
            "dref",
            concat(byteArrayOf(0, 0, 0, 0), be32(1), box("url ", be32(1))),
        ),
    )

internal fun stsc(entries: List<Triple<Int, Int, Int>>): ByteArray =
    box(
        "stsc",
        concat(
            byteArrayOf(0, 0, 0, 0),
            be32(entries.size.toLong()),
            *entries.map { (firstChunk, samplesPerChunk, desc) ->
                concat(be32(firstChunk.toLong()), be32(samplesPerChunk.toLong()), be32(desc.toLong()))
            }.toTypedArray(),
        ),
    )

internal fun stsz(sizes: List<Int>): ByteArray =
    box(
        "stsz",
        concat(
            byteArrayOf(0, 0, 0, 0),
            be32(0),
            be32(sizes.size.toLong()),
            *sizes.map { be32(it.toLong()) }.toTypedArray(),
        ),
    )

internal fun stz2(
    fieldSize: Int,
    sizes: List<Int>,
): ByteArray {
    val packed = Buffer()
    if (fieldSize == 16) {
        sizes.forEach { packed.writeShort(it) }
    } else if (fieldSize == 8) {
        sizes.forEach { packed.writeByte(it) }
    } else {
        sizes.forEach { packed.writeByte(it shr 4) }
        if (sizes.size % 2 == 1) packed.writeByte(0)
    }
    return box(
        "stz2",
        concat(
            byteArrayOf(0, 0, 0, 0),
            byteArrayOf(0, 0, 0, fieldSize.toByte()),
            be32(sizes.size.toLong()),
            packed.readByteArray(),
        ),
    )
}

internal fun stco(offsets: List<Long>): ByteArray =
    box(
        "stco",
        concat(
            byteArrayOf(0, 0, 0, 0),
            be32(offsets.size.toLong()),
            *offsets.map(::be32).toTypedArray(),
        ),
    )

internal fun co64(offsets: List<Long>): ByteArray =
    box(
        "co64",
        concat(
            byteArrayOf(0, 0, 0, 0),
            be32(offsets.size.toLong()),
            *offsets.map(::be64).toTypedArray(),
        ),
    )

internal fun stts(sampleCount: Int): ByteArray =
    box(
        "stts",
        concat(
            byteArrayOf(0, 0, 0, 0),
            be32(1),
            be32(sampleCount.toLong()),
            be32(1),
        ),
    )

internal fun stbl(
    entryType: String,
    sizes: List<Int>,
    stscBox: ByteArray,
    offsetsBox: ByteArray,
    compact: Boolean = false,
): ByteArray {
    val sizesBox = if (compact) stz2(16, sizes) else stsz(sizes)
    return box(
        "stbl",
        concat(
            stsd(entryType),
            stts(sizes.size),
            stscBox,
            sizesBox,
            offsetsBox,
        ),
    )
}

internal fun trak(
    handler: String,
    stbl: ByteArray,
): ByteArray =
    box(
        "trak",
        concat(
            box("tkhd", ByteArray(20)),
            box(
                "mdia",
                concat(
                    hdlr(handler),
                    box(
                        "minf",
                        concat(box("nmhd", ByteArray(4)), localDref(), stbl),
                    ),
                ),
            ),
        ),
    )

internal fun moov(bytes: ByteArray): IsoBmffBox = IsoBmffBox.read(Buffer().write(bytes))

internal fun ftyp(): ByteArray =
    Buffer()
        .writeInt(20)
        .write("ftyp".toByteArray(Charsets.ISO_8859_1))
        .write("isom".toByteArray(Charsets.ISO_8859_1))
        .writeInt(0)
        .write("isom".toByteArray(Charsets.ISO_8859_1))
        .readByteArray()

internal class BytesInput(
    private val bytes: ByteArray,
) : IsoBmffSeekableInput {
    override val size: Long get() = bytes.size.toLong()

    override fun openAt(
        offset: Long,
        length: Long,
    ): Source {
        val from = offset.toInt()
        val count = minOf(length, (bytes.size - from).toLong()).coerceAtLeast(0L).toInt()
        return Buffer().write(bytes, from, count)
    }
}

internal class MutatingInput(
    private val bytes: ByteArray,
    private val triggerOffset: Long,
    private val mutateIndex: Int,
) : IsoBmffSeekableInput {
    var mutated: Boolean = false

    override val size: Long get() = bytes.size.toLong()

    override fun openAt(
        offset: Long,
        length: Long,
    ): Source {
        if (!mutated && offset == triggerOffset && length > 32) {
            mutated = true
            bytes[mutateIndex] = (bytes[mutateIndex].toInt() xor 0x01).toByte()
        }
        val from = offset.toInt()
        val count = minOf(length, (bytes.size - from).toLong()).coerceAtLeast(0L).toInt()
        return Buffer().write(bytes, from, count)
    }
}

internal class FailingSource(
    private val delegate: Source,
    private val failAfter: Long,
) : Source {
    private var read = 0L

    override fun read(
        sink: Buffer,
        byteCount: Long,
    ): Long {
        if (read >= failAfter) throw IOException("simulated spool read failure")
        val wanted = minOf(byteCount, failAfter - read)
        val count = delegate.read(sink, wanted)
        if (count > 0) read += count
        return count
    }

    override fun timeout(): Timeout = delegate.timeout()

    override fun close() = delegate.close()
}

internal fun sanitizeStreaming(bytes: ByteArray): ByteArray =
    Buffer().apply { IsoBmffFileSanitizer.sanitize(Buffer().write(bytes), this) }.readByteArray()

internal fun sanitizeSeekable(bytes: ByteArray): ByteArray =
    Buffer().apply { IsoBmffFileSanitizer.sanitizeSeekable(BytesInput(bytes), this) }.readByteArray()

internal fun containsBytes(
    haystack: ByteArray,
    needle: ByteArray,
): Boolean = indexOf(haystack, needle) >= 0

internal fun indexOf(
    haystack: ByteArray,
    needle: ByteArray,
): Int {
    var found = -1
    if (needle.isEmpty()) {
        found = 0
    } else {
        for (i in 0..haystack.size - needle.size) {
            if (needle.indices.all { j -> haystack[i + j] == needle[j] }) {
                found = i
                break
            }
        }
    }
    return found
}
