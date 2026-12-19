package com.metaexorcist.data.iso

import okio.Buffer

internal data class HeifItemInfo(
    val itemId: Long,
    val itemType: String,
    val contentType: String?,
) {
    private val mediaType: String?
        get() = contentType?.substringBefore(';')?.trim()?.lowercase()

    val isMetadata: Boolean
        get() =
            itemType == "Exif" ||
                (itemType == "mime" && mediaType in XMP_MEDIA_TYPES)

    /** A `mime` item whose content type this sanitizer does not recognize: refuse rather than leak it. */
    val isUnrecognizedMime: Boolean
        get() = itemType == "mime" && !isMetadata

    private companion object {
        /** XMP MIME spellings seen in the wild; parameters such as `; charset=utf-8` are stripped. */
        val XMP_MEDIA_TYPES = setOf("application/rdf+xml", "application/xmp+xml")
    }
}

internal data class HeifExtent(
    val offset: Long,
    val length: Long,
)

internal data class HeifItemLocation(
    val itemId: Long,
    val constructionMethod: Int,
    val dataReferenceIndex: Int,
    val baseOffset: Long,
    val extents: List<HeifExtent>,
)

internal data class ParsedIlocItem(
    val item: HeifItemLocation,
    val raw: ByteArray,
)

internal data class ParsedIloc(
    val box: IsoBmffBox,
    val version: Int,
    val lengthSize: Int,
    val items: List<ParsedIlocItem>,
)

internal data class HeifReference(
    val box: IsoBmffBox,
    val type: String,
    val fromItemId: Long,
    val toItemIds: List<Long>,
)

internal data class ParsedIref(
    val box: IsoBmffBox,
    val version: Int,
    val refs: List<HeifReference>,
)

internal data class ParsedHeifMeta(
    val versionFlags: ByteArray,
    val children: List<IsoBmffBox>,
    val iinfBox: IsoBmffBox,
    val ilocBox: IsoBmffBox,
    val irefBox: IsoBmffBox?,
    val idatBox: IsoBmffBox?,
    val iinfEntries: List<Pair<IsoBmffBox, HeifItemInfo>>,
    val iloc: ParsedIloc,
    val iref: ParsedIref?,
)

private fun validateExtentLength(
    itemId: Long,
    length: Long,
) {
    if (length == 0L) {
        heifParseFail(
            "Box 'iloc' item $itemId has a zero-length extent; implied source lengths are not supported",
        )
    }
}

private fun validateConstructionMethod(
    itemId: Long,
    method: Int,
) {
    if (method != 0 && method != 1) {
        heifParseFail(
            "Box 'iloc' item $itemId uses unsupported construction method $method; only 0 and 1 are supported",
        )
    }
}

private fun validateExtentBudget(
    itemId: Long,
    bytesPerExtent: Int,
    extentCount: Int,
    remaining: Int,
) {
    if (extentCount > 0 && bytesPerExtent == 0) {
        heifParseFail(
            "Box 'iloc' item $itemId declares $extentCount extents with zero-sized extent fields",
        )
    }
    if (bytesPerExtent > 0 && extentCount.toLong() * bytesPerExtent > remaining.toLong()) {
        heifParseFail(
            "Box 'iloc' item $itemId declares $extentCount extents but only $remaining bytes remain",
        )
    }
}

/** Parses the ISO/IEC 14496-12 and 23008-12 structures inside a HEIC `meta` full box. */
internal object HeifMetaParser {
    private const val TYPE_META = "meta"
    private const val TYPE_HDLR = "hdlr"
    private const val TYPE_IINF = "iinf"
    private const val TYPE_INFE = "infe"
    private const val TYPE_ILOC = "iloc"
    private const val TYPE_IREF = "iref"
    private const val TYPE_IDAT = "idat"
    private const val TYPE_MIME = "mime"
    private const val TYPE_URI = "uri "
    private const val HANDLER_PICT = "pict"

    private const val FULL_BOX_BYTES = 4
    private const val FLAG_BYTES = 3
    private const val HANDLER_TYPE_OFFSET = 8
    private const val HANDLER_TYPE_BYTES = 4
    private const val HANDLER_MIN_PAYLOAD = 12
    private const val VERSION_ILOC_MAX = 2
    private const val VERSION_INFE_V3 = 3
    private const val SIZE_FIELD_4 = 4
    private const val SIZE_FIELD_8 = 8
    private const val NIBBLE_MASK = 0x0F
    private const val SHIFT_NIBBLE = 4

    fun parse(meta: IsoBmffBox): ParsedHeifMeta {
        if (meta.type != TYPE_META) heifParseFail("Only a '$TYPE_META' box can be sanitized, got '${meta.type}'")
        if (meta.size == 0L) {
            heifParseFail("HEIC '$TYPE_META' declares size 0; its original length cannot be preserved")
        }
        val payload = meta.payload
        if (payload.size < FULL_BOX_BYTES) {
            heifParseFail("Box '$TYPE_META' payload is shorter than its $FULL_BOX_BYTES-byte FullBox header")
        }
        val versionFlags = payload.copyOfRange(0, FULL_BOX_BYTES)
        val children = readBoundedBoxes(payload.copyOfRange(FULL_BOX_BYTES, payload.size))
        validateHdlr(exactlyOne(children, TYPE_HDLR))
        val iinfBox = exactlyOne(children, TYPE_IINF)
        val ilocBox = exactlyOne(children, TYPE_ILOC)
        val irefBox = atMostOne(children, TYPE_IREF)
        val idatBox = atMostOne(children, TYPE_IDAT)
        val iinfEntries = parseIinf(iinfBox)
        val iloc = parseIloc(ilocBox)
        validateItems(iinfEntries, iloc)
        val iref = irefBox?.let(::parseIref)
        return ParsedHeifMeta(
            versionFlags,
            children,
            iinfBox,
            ilocBox,
            irefBox,
            idatBox,
            iinfEntries,
            iloc,
            iref,
        )
    }

    private fun validateHdlr(box: IsoBmffBox) {
        if (box.payload.size < HANDLER_MIN_PAYLOAD) {
            heifParseFail("Box '$TYPE_HDLR' payload is shorter than its $HANDLER_MIN_PAYLOAD-byte handler_type field")
        }
        val handler =
            box.payload
                .copyOfRange(HANDLER_TYPE_OFFSET, HANDLER_TYPE_OFFSET + HANDLER_TYPE_BYTES)
                .toString(Charsets.ISO_8859_1)
        if (handler != HANDLER_PICT) {
            heifParseFail("HEIC '$TYPE_META' hdlr handler is '$handler', not '$HANDLER_PICT'")
        }
    }

    private fun exactlyOne(
        children: List<IsoBmffBox>,
        type: String,
    ): IsoBmffBox {
        val matches = children.filter { it.type == type }
        if (matches.size != 1) {
            heifParseFail("HEIC '$TYPE_META' must contain exactly one '$type' box, found ${matches.size}")
        }
        return matches.single()
    }

    private fun atMostOne(
        children: List<IsoBmffBox>,
        type: String,
    ): IsoBmffBox? {
        val matches = children.filter { it.type == type }
        if (matches.size > 1) heifParseFail("HEIC '$TYPE_META' contains more than one '$type' box")
        return matches.firstOrNull()
    }

    private fun parseIinf(box: IsoBmffBox): List<Pair<IsoBmffBox, HeifItemInfo>> {
        val reader = HeifByteReader(box.payload, TYPE_IINF)
        reader.ensure(FULL_BOX_BYTES)
        val version = reader.u8()
        reader.skip(FLAG_BYTES)
        if (version != 0 && version != 1) {
            heifParseFail("Box '$TYPE_IINF' declares unsupported version $version; only 0 and 1 are supported")
        }
        val count = if (version == 0) reader.u16() else reader.u32Count("entries")
        val children = readBoundedBoxes(box.payload, reader.position, box.payload.size)
        if (children.size != count) {
            heifParseFail("Box '$TYPE_IINF' declares $count entries but contains ${children.size} '$TYPE_INFE' boxes")
        }
        val infos =
            children.map { child ->
                if (child.type != TYPE_INFE) {
                    heifParseFail("Box '$TYPE_IINF' contains '${child.type}' where only '$TYPE_INFE' is allowed")
                }
                child to parseInfe(child)
            }
        val ids = infos.map { it.second.itemId }
        if (ids.toSet().size != ids.size) heifParseFail("Box '$TYPE_IINF' declares duplicate item IDs")
        return infos
    }

    private fun parseInfe(box: IsoBmffBox): HeifItemInfo {
        val reader = HeifByteReader(box.payload, TYPE_INFE)
        reader.ensure(FULL_BOX_BYTES)
        val version = reader.u8()
        reader.skip(FLAG_BYTES)
        if (version != 2 && version != VERSION_INFE_V3) {
            heifParseFail("Box '$TYPE_INFE' declares unsupported version $version; only 2 and 3 are supported")
        }
        val itemId = if (version == 2) reader.u16().toLong() else reader.u32()
        reader.u16()
        val itemType = reader.bytes(HANDLER_TYPE_BYTES).toString(Charsets.ISO_8859_1)
        reader.string("item_name")
        var contentType: String? = null
        if (itemType == TYPE_MIME) {
            contentType = reader.string("content_type")
            if (reader.remaining() > 0) reader.string("content_encoding", requireTerminator = false)
        } else if (itemType == TYPE_URI) {
            reader.string("item_uri_type")
        }
        if (reader.remaining() != 0) heifParseFail("Box '$TYPE_INFE' has ${reader.remaining()} trailing bytes")
        return HeifItemInfo(itemId, itemType, contentType)
    }

    private fun parseIloc(box: IsoBmffBox): ParsedIloc {
        val payload = box.payload
        val reader = HeifByteReader(payload, TYPE_ILOC)
        reader.ensure(FULL_BOX_BYTES)
        val version = reader.u8()
        reader.skip(FLAG_BYTES)
        if (version !in 0..VERSION_ILOC_MAX) {
            heifParseFail("Box '$TYPE_ILOC' declares unsupported version $version; only 0, 1 and 2 are supported")
        }
        val sizes = reader.u8()
        val offsetSize = sizes ushr SHIFT_NIBBLE
        val lengthSize = sizes and NIBBLE_MASK
        val second = reader.u8()
        val baseOffsetSize = second ushr SHIFT_NIBBLE
        val indexSize = if (version in 1..VERSION_ILOC_MAX) second and NIBBLE_MASK else 0
        validateSize(offsetSize, "offset_size")
        validateSize(lengthSize, "length_size")
        validateSize(baseOffsetSize, "base_offset_size")
        if (version in 1..VERSION_ILOC_MAX) validateSize(indexSize, "index_size")
        val itemCount = if (version == VERSION_ILOC_MAX) reader.u32Count("items") else reader.u16()
        val items = mutableListOf<ParsedIlocItem>()
        repeat(itemCount) {
            val start = reader.position
            val itemId = if (version == VERSION_ILOC_MAX) reader.u32() else reader.u16().toLong()
            val method = if (version in 1..VERSION_ILOC_MAX) reader.u16() and NIBBLE_MASK else 0
            validateConstructionMethod(itemId, method)
            val dataReferenceIndex = reader.u16()
            val baseOffset = reader.readSized(baseOffsetSize, "base_offset")
            val extentCount = reader.u16()
            val indexBytes = if (version in 1..VERSION_ILOC_MAX && indexSize > 0) indexSize else 0
            validateExtentBudget(itemId, indexBytes + offsetSize + lengthSize, extentCount, reader.remaining())
            val extents = mutableListOf<HeifExtent>()
            repeat(extentCount) {
                if (version in 1..VERSION_ILOC_MAX && indexSize > 0) reader.readSized(indexSize, "extent_index")
                val offset = reader.readSized(offsetSize, "extent_offset")
                val length = reader.readSized(lengthSize, "extent_length")
                validateExtentLength(itemId, length)
                extents += HeifExtent(offset, length)
            }
            val raw = payload.copyOfRange(start, reader.position)
            items += ParsedIlocItem(HeifItemLocation(itemId, method, dataReferenceIndex, baseOffset, extents), raw)
        }
        if (reader.remaining() != 0) {
            heifParseFail("Box '$TYPE_ILOC' has ${reader.remaining()} trailing bytes after $itemCount items")
        }
        val ids = items.map { it.item.itemId }
        if (ids.toSet().size != ids.size) heifParseFail("Box '$TYPE_ILOC' declares duplicate item IDs")
        return ParsedIloc(box, version, lengthSize, items)
    }

    private fun validateSize(
        size: Int,
        label: String,
    ) {
        if (size != 0 && size != SIZE_FIELD_4 && size != SIZE_FIELD_8) {
            heifParseFail("Box '$TYPE_ILOC' uses unsupported $label size $size; only 0, 4 and 8 are supported")
        }
    }

    private fun parseIref(box: IsoBmffBox): ParsedIref {
        val payload = box.payload
        val reader = HeifByteReader(payload, TYPE_IREF)
        reader.ensure(FULL_BOX_BYTES)
        val version = reader.u8()
        reader.skip(FLAG_BYTES)
        if (version != 0 && version != 1) {
            heifParseFail("Box '$TYPE_IREF' declares unsupported version $version; only 0 and 1 are supported")
        }
        val children = readBoundedBoxes(payload, FULL_BOX_BYTES, payload.size)
        val refs =
            children.map { child ->
                val body = HeifByteReader(child.payload, "$TYPE_IREF/${child.type}")
                val from = if (version == 0) body.u16().toLong() else body.u32()
                val count = body.u16()
                val idWidth = if (version == 0) 2 else SIZE_FIELD_4
                if (count > body.remaining() / idWidth) {
                    heifParseFail(
                        "Box '$TYPE_IREF' reference '${child.type}' declares $count targets " +
                            "but its payload holds only ${body.remaining() / idWidth}",
                    )
                }
                val to = List(count) { if (version == 0) body.u16().toLong() else body.u32() }
                if (body.remaining() != 0) {
                    heifParseFail("Box '$TYPE_IREF' reference '${child.type}' has ${body.remaining()} trailing bytes")
                }
                HeifReference(child, child.type, from, to)
            }
        return ParsedIref(box, version, refs)
    }

    private fun validateItems(
        entries: List<Pair<IsoBmffBox, HeifItemInfo>>,
        iloc: ParsedIloc,
    ) {
        val infosById = entries.associate { it.second.itemId to it.second }
        val ilocIds = iloc.items.map { it.item.itemId }.toSet()
        for (itemId in ilocIds) {
            if (itemId !in infosById) heifParseFail("Box '$TYPE_ILOC' names item $itemId absent from '$TYPE_IINF'")
        }
        for (info in infosById.values) {
            if (info.isMetadata && info.itemId !in ilocIds) {
                heifParseFail("HEIC metadata item ${info.itemId} has no '$TYPE_ILOC' entry; its data cannot be located")
            }
        }
    }

    private fun readBoundedBoxes(
        bytes: ByteArray,
        start: Int = 0,
        end: Int = bytes.size,
    ): List<IsoBmffBox> {
        if (start == end) return emptyList()
        return IsoBmffBoxSequence.readAll(
            Buffer().write(bytes, start, end - start),
            boundedBy = (end - start).toLong(),
        )
    }
}
