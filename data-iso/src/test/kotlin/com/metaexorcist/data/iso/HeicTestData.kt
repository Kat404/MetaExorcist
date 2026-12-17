package com.metaexorcist.data.iso

import okio.Buffer
import okio.Source

internal data class RawBox(
    val offset: Int,
    val size: Int,
    val type: String,
    val headerSize: Int,
) {
    val payloadStart: Int get() = offset + headerSize
    val payloadEnd: Int get() = offset + size

    fun payload(bytes: ByteArray): ByteArray = bytes.copyOfRange(payloadStart, payloadEnd)

    fun children(bytes: ByteArray): List<RawBox> = rawBoxes(bytes, payloadStart, payloadEnd)

    /** Children of a `meta` FullBox: the 4-byte version/flags field comes first. */
    fun metaChildren(bytes: ByteArray): List<RawBox> = rawBoxes(bytes, payloadStart + 4, payloadEnd)
}

internal fun rawBoxes(
    bytes: ByteArray,
    start: Int = 0,
    end: Int = bytes.size,
): List<RawBox> {
    val result = mutableListOf<RawBox>()
    var offset = start
    while (offset + 8 <= end) {
        val declared = u32(bytes, offset).toInt()
        val type = bytes.copyOfRange(offset + 4, offset + 8).toString(Charsets.ISO_8859_1)
        var header = 8
        val size =
            when (declared) {
                1 -> {
                    header = 16
                    u64(bytes, offset + 8).toInt()
                }
                0 -> end - offset
                else -> declared
            }
        if (size < header || offset + size > end) break
        result += RawBox(offset, size, type, header)
        offset += size
    }
    return result
}

internal fun u16(
    bytes: ByteArray,
    offset: Int,
): Int = ((bytes[offset].toInt() and 0xFF) shl 8) or (bytes[offset + 1].toInt() and 0xFF)

internal fun u32(
    bytes: ByteArray,
    offset: Int,
): Long =
    (0 until 4).fold(0L) { acc, index ->
        (acc shl 8) or (bytes[offset + index].toLong() and 0xFF)
    }

internal fun u64(
    bytes: ByteArray,
    offset: Int,
): Long =
    (0 until 8).fold(0L) { acc, index ->
        (acc shl 8) or (bytes[offset + index].toLong() and 0xFF)
    }

internal data class TestExtent(
    val index: Long = 0,
    val offset: Long,
    val length: Long,
)

internal data class TestIlocItem(
    val itemId: Long,
    val method: Int,
    val dataReferenceIndex: Int = 0,
    val baseOffset: Long = 0,
    val extents: List<TestExtent>,
)

internal data class TestRef(
    val type: String,
    val from: Long,
    val to: List<Long>,
)

internal data class TestMime(
    val contentType: String,
    val contentEncoding: String? = null,
)

internal data class TestIlocLayout(
    val version: Int,
    val offsetSize: Int = 4,
    val lengthSize: Int = 4,
    val baseOffsetSize: Int = 0,
    val indexSize: Int = 0,
)

internal fun parseIlocItems(payload: ByteArray): List<TestIlocItem> {
    val version = payload[0].toInt() and 0xFF
    val offsetSize = (payload[4].toInt() and 0xFF) ushr 4
    val lengthSize = payload[4].toInt() and 0x0F
    val baseOffsetSize = (payload[5].toInt() and 0xFF) ushr 4
    val indexSize = if (version in 1..2) payload[5].toInt() and 0x0F else 0
    val count = if (version == 2) u32(payload, 6).toInt() else u16(payload, 6)
    var at = if (version == 2) 10 else 8
    val items = mutableListOf<TestIlocItem>()
    repeat(count) {
        val itemId =
            if (version == 2) {
                u32(payload, at).also { at += 4 }
            } else {
                u16(payload, at).toLong().also { at += 2 }
            }
        val method =
            if (version in 1..2) {
                (u16(payload, at) and 0x0F).also { at += 2 }
            } else {
                0
            }
        val dataReferenceIndex = u16(payload, at).also { at += 2 }
        val (baseOffset, nextBase) = readSized(payload, at, baseOffsetSize)
        at = nextBase
        val extentCount = u16(payload, at).also { at += 2 }
        val extents = mutableListOf<TestExtent>()
        repeat(extentCount) {
            val extentIndex =
                if (version in 1..2 && indexSize > 0) {
                    val (value, afterIndex) = readSized(payload, at, indexSize)
                    at = afterIndex
                    value
                } else {
                    0L
                }
            val (extentOffset, afterOffset) = readSized(payload, at, offsetSize)
            at = afterOffset
            val (extentLength, afterLength) = readSized(payload, at, lengthSize)
            at = afterLength
            extents += TestExtent(extentIndex, extentOffset, extentLength)
        }
        items += TestIlocItem(itemId, method, dataReferenceIndex, baseOffset, extents)
    }
    return items
}

private fun readSized(
    bytes: ByteArray,
    offset: Int,
    size: Int,
): Pair<Long, Int> =
    when (size) {
        0 -> 0L to offset
        4 -> u32(bytes, offset) to offset + 4
        8 -> u64(bytes, offset) to offset + 8
        else -> error("unsupported test field size $size")
    }

internal fun parseIrefRefs(payload: ByteArray): List<TestRef> {
    val version = payload[0].toInt() and 0xFF
    val width = if (version == 0) 2 else 4
    return rawBoxes(payload, 4, payload.size).map { box ->
        val body = box.payload(payload)
        val from = if (width == 2) u16(body, 0).toLong() else u32(body, 0)
        val countOffset = if (width == 2) 2 else 4
        val count = u16(body, countOffset)
        val idsStart = countOffset + 2
        val to =
            List(count) { index ->
                val at = idsStart + index * width
                if (width == 2) u16(body, at).toLong() else u32(body, at)
            }
        TestRef(box.type, from, to)
    }
}

internal fun ByteArray.containsBytes(needle: ByteArray): Boolean =
    needle.isNotEmpty() &&
        (0..size - needle.size).any { start ->
            needle.indices.all { this[start + it] == needle[it] }
        }

internal fun ByteArray.allZero(
    from: Int,
    until: Int,
): Boolean = (from until until).all { this[it] == 0.toByte() }

internal class HeicBytesInput(
    private val bytes: ByteArray,
) : IsoBmffSeekableInput {
    override val size: Long get() = bytes.size.toLong()

    override fun openAt(
        offset: Long,
        length: Long,
    ): Source {
        val from = offset.coerceIn(0L, bytes.size.toLong()).toInt()
        val count = minOf(length, (bytes.size - from).toLong()).coerceAtLeast(0L).toInt()
        return Buffer().write(bytes, from, count)
    }
}

/** Builds hand-written HEIC layouts so the parser is tested against bytes nobody derived from it. */
internal object HeicTestData {
    fun concat(vararg parts: ByteArray): ByteArray = Buffer().apply { parts.forEach(::write) }.readByteArray()

    fun box(
        type: String,
        payload: ByteArray = ByteArray(0),
    ): ByteArray =
        Buffer()
            .writeInt(8 + payload.size)
            .write(type.toByteArray(Charsets.ISO_8859_1))
            .write(payload)
            .readByteArray()

    fun fullBox(
        type: String,
        version: Int = 0,
        flags: Int = 0,
        body: ByteArray = ByteArray(0),
    ): ByteArray {
        val versionFlags = ((version and 0xFF) shl 24) or (flags and 0xFFFFFF)
        return box(type, Buffer().writeInt(versionFlags).write(body).readByteArray())
    }

    fun ftyp(): ByteArray =
        box(
            "ftyp",
            Buffer()
                .write("heic".toByteArray(Charsets.ISO_8859_1))
                .writeInt(0)
                .write("mif1heicmiaf".toByteArray(Charsets.ISO_8859_1))
                .readByteArray(),
        )

    fun hdlr(handler: String = "pict"): ByteArray =
        fullBox(
            "hdlr",
            body =
                Buffer()
                    .writeInt(0)
                    .write(handler.toByteArray(Charsets.ISO_8859_1))
                    .write(ByteArray(12))
                    .writeByte(0)
                    .readByteArray(),
        )

    fun infe(
        itemId: Long,
        type: String,
        hidden: Boolean = false,
        version: Int = 2,
        mime: TestMime? = null,
    ): ByteArray {
        val body = Buffer()
        if (version == 3) body.writeInt(itemId.toInt()) else body.writeShort(itemId.toInt())
        body.writeShort(0)
        body.write(type.toByteArray(Charsets.ISO_8859_1))
        body.writeByte(0)
        if (type == "mime") {
            val details = requireNotNull(mime) { "mime entry needs its content type" }
            body.write(details.contentType.toByteArray(Charsets.UTF_8))
            body.writeByte(0)
            details.contentEncoding?.let {
                body.write(it.toByteArray(Charsets.UTF_8))
                body.writeByte(0)
            }
        }
        return fullBox("infe", version, if (hidden) 1 else 0, body.readByteArray())
    }

    fun iinf(
        entries: List<ByteArray>,
        version: Int = 0,
        declaredCount: Int? = null,
    ): ByteArray {
        val body = Buffer()
        val count = declaredCount ?: entries.size
        if (version == 0) body.writeShort(count) else body.writeInt(count)
        entries.forEach { body.write(it) }
        return fullBox("iinf", version, 0, body.readByteArray())
    }

    fun iloc(
        version: Int,
        entries: List<TestIlocItem>,
    ): ByteArray = iloc(TestIlocLayout(version), entries)

    fun iloc(
        layout: TestIlocLayout,
        entries: List<TestIlocItem>,
    ): ByteArray {
        val body = Buffer()
        body.writeByte((layout.offsetSize shl 4) or layout.lengthSize)
        val indexNibble = if (layout.version in 1..2) layout.indexSize else 0
        body.writeByte((layout.baseOffsetSize shl 4) or indexNibble)
        if (layout.version == 2) body.writeInt(entries.size) else body.writeShort(entries.size)
        for (entry in entries) {
            if (layout.version == 2) body.writeInt(entry.itemId.toInt()) else body.writeShort(entry.itemId.toInt())
            if (layout.version in 1..2) body.writeShort(entry.method and 0x0F)
            body.writeShort(entry.dataReferenceIndex)
            writeSized(body, entry.baseOffset, layout.baseOffsetSize)
            body.writeShort(entry.extents.size)
            for (extent in entry.extents) {
                if (layout.version in 1..2 && layout.indexSize > 0) writeSized(body, extent.index, layout.indexSize)
                writeSized(body, extent.offset, layout.offsetSize)
                writeSized(body, extent.length, layout.lengthSize)
            }
        }
        return fullBox("iloc", layout.version, 0, body.readByteArray())
    }

    private fun writeSized(
        body: Buffer,
        value: Long,
        size: Int,
    ) {
        when (size) {
            0 -> Unit
            4 -> body.writeInt(value.toInt())
            8 -> body.writeLong(value)
            else -> error("unsupported test field size $size")
        }
    }

    fun iref(
        version: Int,
        refs: List<TestRef>,
    ): ByteArray {
        val body = Buffer()
        for (ref in refs) {
            val refBody = Buffer()
            if (version == 0) {
                refBody.writeShort(ref.from.toInt())
            } else {
                refBody.writeInt(ref.from.toInt())
            }
            refBody.writeShort(ref.to.size)
            ref.to.forEach {
                if (version == 0) refBody.writeShort(it.toInt()) else refBody.writeInt(it.toInt())
            }
            body.write(box(ref.type, refBody.readByteArray()))
        }
        return fullBox("iref", version, 0, body.readByteArray())
    }

    fun meta(children: List<ByteArray>): ByteArray = fullBox("meta", 0, 0, concat(*children.toTypedArray()))

    fun idat(bytes: ByteArray): ByteArray = box("idat", bytes)

    fun mdat(bytes: ByteArray): ByteArray = box("mdat", bytes)
}
