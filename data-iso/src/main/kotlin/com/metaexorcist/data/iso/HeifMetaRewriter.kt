package com.metaexorcist.data.iso

import okio.Buffer

/** Rebuilds a HEIC `meta` box after metadata entries were removed, padded to its original size. */
internal object HeifMetaRewriter {
    private const val TYPE_FREE = "free"
    private const val FULL_BOX_BYTES = 4
    private const val ILOC_COUNT_OFFSET = 6
    private const val ILOC_VERSION_V2 = 2
    private const val MIN_FREE_BOX_SIZE = 8L
    private const val LARGESIZE_MARKER = 1L

    fun rewrite(
        meta: IsoBmffBox,
        parsed: ParsedHeifMeta,
        metadataIds: Set<Long>,
        zeroedIdat: ByteArray?,
        idatChanged: Boolean,
    ): IsoBmffBox {
        val rebuiltIinf = rewriteIinf(parsed, metadataIds)
        val rebuiltIloc = rewriteIloc(parsed, metadataIds)
        val rebuiltIref = rewriteIref(parsed.iref, metadataIds)
        val rebuiltIdat =
            if (parsed.idatBox != null && idatChanged) {
                rebuildBox(parsed.idatBox, checkNotNull(zeroedIdat))
            } else {
                parsed.idatBox
            }
        val children = composeChildren(parsed, rebuiltIinf, rebuiltIloc, rebuiltIref, rebuiltIdat)
        val childrenBytes = Buffer().apply { IsoBmffBoxSequence.writeAll(children, this) }.readByteArray()
        val padded = padChildren(meta, parsed.versionFlags, childrenBytes)
        val payload =
            Buffer()
                .apply {
                    write(parsed.versionFlags)
                    write(padded)
                }.readByteArray()
        return rebuildBox(meta, payload)
    }

    private fun rewriteIinf(
        parsed: ParsedHeifMeta,
        metadataIds: Set<Long>,
    ): IsoBmffBox {
        val kept = parsed.iinfEntries.filter { it.second.itemId !in metadataIds }.map { it.first }
        if (kept.size == parsed.iinfEntries.size) return parsed.iinfBox
        val original = parsed.iinfBox.payload
        val payload =
            Buffer()
                .apply {
                    write(original, 0, FULL_BOX_BYTES)
                    if (original[0].toInt() == 0) writeShort(kept.size) else writeInt(kept.size)
                    IsoBmffBoxSequence.writeAll(kept, this)
                }.readByteArray()
        return rebuildBox(parsed.iinfBox, payload)
    }

    private fun rewriteIloc(
        parsed: ParsedHeifMeta,
        metadataIds: Set<Long>,
    ): IsoBmffBox {
        val kept = parsed.iloc.items.filter { it.item.itemId !in metadataIds }
        if (kept.size == parsed.iloc.items.size) return parsed.ilocBox
        val payload =
            Buffer()
                .apply {
                    write(parsed.ilocBox.payload, 0, ILOC_COUNT_OFFSET)
                    if (parsed.iloc.version == ILOC_VERSION_V2) writeInt(kept.size) else writeShort(kept.size)
                    kept.forEach { write(it.raw) }
                }.readByteArray()
        return rebuildBox(parsed.ilocBox, payload)
    }

    private fun rewriteIref(
        iref: ParsedIref?,
        metadataIds: Set<Long>,
    ): IsoBmffBox? {
        if (iref == null) return null
        val updated = mutableListOf<HeifReference>()
        var changed = false
        for (ref in iref.refs) {
            if (ref.fromItemId in metadataIds) {
                changed = true
            } else {
                val keptTo = ref.toItemIds.filter { it !in metadataIds }
                when {
                    keptTo.isEmpty() -> changed = true
                    keptTo.size == ref.toItemIds.size -> updated += ref
                    else -> {
                        changed = true
                        val box = rebuildBox(ref.box, referencePayload(iref.version, ref.fromItemId, keptTo))
                        updated += ref.copy(box = box, toItemIds = keptTo)
                    }
                }
            }
        }
        return when {
            !changed -> iref.box
            updated.isEmpty() -> null
            else -> {
                val payload =
                    Buffer()
                        .apply {
                            write(iref.box.payload, 0, FULL_BOX_BYTES)
                            IsoBmffBoxSequence.writeAll(updated.map { it.box }, this)
                        }.readByteArray()
                rebuildBox(iref.box, payload)
            }
        }
    }

    private fun referencePayload(
        version: Int,
        from: Long,
        to: List<Long>,
    ): ByteArray =
        Buffer()
            .apply {
                if (version == 0) {
                    writeShort(from.toInt())
                    writeShort(to.size)
                    to.forEach { writeShort(it.toInt()) }
                } else {
                    writeInt(from.toInt())
                    writeShort(to.size)
                    to.forEach { writeInt(it.toInt()) }
                }
            }.readByteArray()

    private fun composeChildren(
        parsed: ParsedHeifMeta,
        rebuiltIinf: IsoBmffBox,
        rebuiltIloc: IsoBmffBox,
        rebuiltIref: IsoBmffBox?,
        rebuiltIdat: IsoBmffBox?,
    ): List<IsoBmffBox> {
        val result = mutableListOf<IsoBmffBox>()
        for (child in parsed.children) {
            when {
                child === parsed.iinfBox -> result += rebuiltIinf
                child === parsed.ilocBox -> result += rebuiltIloc
                child === parsed.irefBox -> rebuiltIref?.let { result += it }
                child === parsed.idatBox -> rebuiltIdat?.let { result += it }
                else -> result += child
            }
        }
        return result
    }

    private fun padChildren(
        meta: IsoBmffBox,
        versionFlags: ByteArray,
        childrenBytes: ByteArray,
    ): ByteArray {
        val originalTotal = meta.headerSize.toLong() + meta.payload.size
        val rebuiltTotal = meta.headerSize.toLong() + versionFlags.size + childrenBytes.size
        val deficit = originalTotal - rebuiltTotal
        if (deficit < 0) heifParseFail("Sanitized 'meta' is longer than the original by ${-deficit} bytes")
        if (deficit == 0L) return childrenBytes
        if (deficit < MIN_FREE_BOX_SIZE) {
            heifParseFail(
                "Sanitizing removed $deficit bytes of 'meta', too few for the " +
                    "$MIN_FREE_BOX_SIZE-byte header a '$TYPE_FREE' box needs to fill the gap",
            )
        }
        if (deficit > Int.MAX_VALUE) {
            heifParseFail("Sanitizing removed $deficit bytes of 'meta', more than a reader can hold")
        }
        val padding =
            IsoBmffBox(
                size = deficit,
                type = TYPE_FREE,
                payload = ByteArray((deficit - MIN_FREE_BOX_SIZE).toInt()),
            )
        return Buffer()
            .apply {
                write(childrenBytes)
                IsoBmffBox.write(padding, this)
            }.readByteArray()
    }

    private fun rebuildBox(
        original: IsoBmffBox,
        payload: ByteArray,
    ): IsoBmffBox {
        val totalSize = original.headerSize.toLong() + payload.size
        return if (original.largesize != null) {
            IsoBmffBox(
                size = LARGESIZE_MARKER,
                type = original.type,
                largesize = totalSize,
                extendedType = original.extendedType,
                payload = payload,
            )
        } else {
            IsoBmffBox(
                size = totalSize,
                type = original.type,
                extendedType = original.extendedType,
                payload = payload,
            )
        }
    }
}
