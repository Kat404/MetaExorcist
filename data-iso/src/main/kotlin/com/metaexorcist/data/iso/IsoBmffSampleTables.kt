package com.metaexorcist.data.iso

import okio.Buffer

/** The sample map of one `stbl`: its byte ranges and the sample descriptions its chunks select. */
internal data class SampleTableMap(
    val ranges: List<SampleRange>,
    val descriptionIndices: Set<Int>,
    /** Sample-description index (1-based) selected by each range in [ranges], in the same order. */
    val rangeDescriptions: List<Int> = emptyList(),
)

/** Per-chunk sample count and the sample-description index the `stsc` entry selects for it. */
private data class ChunkMap(
    val samplesPerChunk: IntArray,
    val descriptionsByChunk: IntArray,
    val descriptionIndices: Set<Int>,
)

/** Sample sizes of one telemetry track, either constant or listed one per sample. */
private sealed interface SampleSizes {
    val count: Int

    /** Total bytes of the [sampleCount] samples starting at [startIndex], rejecting overflow. */
    fun chunkBytes(
        startIndex: Int,
        sampleCount: Int,
    ): Long
}

private fun sampleOverflow(sampleIndex: Int): Nothing =
    throw IsoBmffParseException("Telemetry track sample offset overflows 64 bits at sample $sampleIndex")

private fun sampleTablesFail(message: String): Nothing = throw IsoBmffParseException(message)

private const val TYPE_STSZ = "stsz"
private const val TYPE_STZ2 = "stz2"
private const val TYPE_STSC = "stsc"
private const val TYPE_STCO = "stco"
private const val TYPE_CO64 = "co64"

private val TABLE_TYPES = setOf(TYPE_STSZ, TYPE_STZ2, TYPE_STSC, TYPE_STCO, TYPE_CO64)

/**
 * The sample tables of one `stbl`, refusing duplicate or conflicting maps: keeping only one
 * would let an ignored table describe media bytes that survive a reported clean.
 */
private fun uniqueTables(boxes: List<IsoBmffBox>): Map<String, IsoBmffBox> {
    val tables = mutableMapOf<String, IsoBmffBox>()
    for (box in boxes) {
        if (box.type !in TABLE_TYPES) continue
        if (tables.put(box.type, box) != null) {
            sampleTablesFail(
                "Track has more than one '${box.type}' sample table; " +
                    "ambiguous sample map cannot be rewritten safely",
            )
        }
    }
    if (tables.containsKey(TYPE_STSZ) && tables.containsKey(TYPE_STZ2)) {
        sampleTablesFail(
            "Track carries both '$TYPE_STSZ' and '$TYPE_STZ2' sample tables; " +
                "ambiguous sample map cannot be rewritten safely",
        )
    }
    if (tables.containsKey(TYPE_STCO) && tables.containsKey(TYPE_CO64)) {
        sampleTablesFail(
            "Track carries both '$TYPE_STCO' and '$TYPE_CO64' chunk offset tables; " +
                "ambiguous sample map cannot be rewritten safely",
        )
    }
    return tables
}

private class ConstantSampleSizes(
    override val count: Int,
    private val constant: Long,
) : SampleSizes {
    override fun chunkBytes(
        startIndex: Int,
        sampleCount: Int,
    ): Long =
        if (sampleCount == 0) {
            0L
        } else if (sampleCount.toLong() > Long.MAX_VALUE / constant) {
            sampleOverflow(startIndex)
        } else {
            sampleCount.toLong() * constant
        }
}

private class ListedSampleSizes(
    private val values: LongArray,
) : SampleSizes {
    override val count: Int get() = values.size

    override fun chunkBytes(
        startIndex: Int,
        sampleCount: Int,
    ): Long {
        var total = 0L
        for (index in startIndex until startIndex + sampleCount) {
            val size = values[index]
            if (size > Long.MAX_VALUE - total) sampleOverflow(index)
            total += size
        }
        return total
    }
}

/**
 * Turns a telemetry track's sample tables (`stsz`/`stz2`, `stsc`, `stco`/`co64`) into absolute byte
 * ranges in the original file.
 *
 * Every malformed or inconsistent table is refused with [IsoBmffParseException]: a telemetry track
 * whose samples cannot be located must not be reported as cleaned.
 */
internal object IsoBmffSampleTables {
    private const val STSZ_PAYLOAD_MIN = 12
    private const val STSZ_TABLE_OFFSET = 12
    private const val STZ2_PAYLOAD_MIN = 12
    private const val STZ2_FIELD_SIZE_OFFSET = 7
    private const val STZ2_ENTRIES_OFFSET = 12
    private const val OFFSETS_PAYLOAD_MIN = 8
    private const val OFFSETS_START = 8
    private const val STSC_PAYLOAD_MIN = 8
    private const val STSC_ENTRIES_OFFSET = 8
    private const val STSC_ENTRY_BYTES = 12
    private const val STSC_DESCRIPTION_OFFSET = 8
    private const val COUNT_OFFSET = 4
    private const val UINT32_BYTES = 4
    private const val UINT64_BYTES = 8
    private const val BYTE_MASK = 0xFF
    private const val BYTE_MASK_LONG = 0xFFL
    private const val SHIFT_4_BYTES = 32
    private const val SHIFT_3_BYTES = 24
    private const val SHIFT_2_BYTES = 16
    private const val SHIFT_1_BYTE = 8
    private const val NIBBLE_MASK = 0x0F
    private const val SHIFT_8 = 8
    private const val FIRST_BYTE_OFFSET = 1
    private const val SECOND_BYTE_OFFSET = 2
    private const val THIRD_BYTE_OFFSET = 3
    private const val NIBBLE_SHIFT = 4
    private const val PAIRS_PER_BYTE = 2
    private const val FIELD_4 = 4
    private const val FIELD_8 = 8
    private const val FIELD_16 = 16
    private const val BITS_PER_BYTE = 8L
    private const val MAX_INT = Int.MAX_VALUE.toLong()
    private const val MIN_CHUNK = 1

    /** Ranges of every sample of [stbl] plus the sample-description indices its chunks use. */
    fun map(stbl: IsoBmffBox): SampleTableMap {
        val tables =
            uniqueTables(
                IsoBmffBoxSequence.readAll(Buffer().write(stbl.payload), boundedBy = stbl.payload.size.toLong()),
            )
        val sampleSizes =
            sizes(tables)
                ?: sampleTablesFail(
                    "Telemetry track has no '$TYPE_STSZ' or '$TYPE_STZ2' box, so its samples cannot be located",
                )
        if (sampleSizes.count == 0) {
            val chunkBox = tables[TYPE_STCO] ?: tables[TYPE_CO64]
            if (chunkBox != null) {
                val reader = TableReader(chunkBox.payload)
                reader.require(OFFSETS_PAYLOAD_MIN.toLong(), chunkBox.type)
                val chunkCount = reader.count(COUNT_OFFSET, chunkBox.type)
                if (chunkCount > 0) {
                    sampleTablesFail(
                        "Telemetry track declares 0 samples but '${chunkBox.type}' describes $chunkCount chunk(s)",
                    )
                }
            }
            val stscBox = tables[TYPE_STSC]
            if (stscBox != null) {
                val reader = TableReader(stscBox.payload)
                reader.require(STSC_PAYLOAD_MIN.toLong(), TYPE_STSC)
                val entries = reader.count(COUNT_OFFSET, TYPE_STSC)
                if (entries > 0) {
                    sampleTablesFail(
                        "Telemetry track declares 0 samples but '$TYPE_STSC' has $entries entries",
                    )
                }
            }
            return SampleTableMap(emptyList(), emptySet(), emptyList())
        }
        val chunkOffsets =
            tables[TYPE_STCO]?.let { chunkOffsets(it, TYPE_STCO) }
                ?: tables[TYPE_CO64]?.let { chunkOffsets(it, TYPE_CO64) }
                ?: sampleTablesFail(
                    "Telemetry track has ${sampleSizes.count} sample(s) but no '$TYPE_STCO' or '$TYPE_CO64' box",
                )
        val stsc =
            tables[TYPE_STSC]
                ?: sampleTablesFail(
                    "Telemetry track has ${sampleSizes.count} sample(s) but no '$TYPE_STSC' box",
                )
        val chunkMap = samplesPerChunk(stsc, chunkOffsets.size)
        val walked = walk(sampleSizes, chunkOffsets, chunkMap.samplesPerChunk, chunkMap.descriptionsByChunk)
        return SampleTableMap(
            walked.first,
            chunkMap.descriptionIndices,
            walked.second,
        )
    }

    private fun sizes(tables: Map<String, IsoBmffBox>): SampleSizes? =
        tables[TYPE_STSZ]?.let(::sampleSizes)
            ?: tables[TYPE_STZ2]?.let(::compactSampleSizes)

    private fun sampleSizes(box: IsoBmffBox): SampleSizes {
        val reader = TableReader(box.payload)
        reader.require(STSZ_PAYLOAD_MIN.toLong(), TYPE_STSZ)
        val sampleSize = reader.u32(COUNT_OFFSET)
        val count = reader.count(8, TYPE_STSZ)
        if (sampleSize != 0L) return ConstantSampleSizes(count, sampleSize)
        reader.require(STSZ_TABLE_OFFSET + count.toLong() * UINT32_BYTES, TYPE_STSZ)
        val values = LongArray(count) { index -> reader.u32(STSZ_TABLE_OFFSET + index * UINT32_BYTES) }
        return ListedSampleSizes(values)
    }

    private fun compactSampleSizes(box: IsoBmffBox): SampleSizes {
        val reader = TableReader(box.payload)
        reader.require(STZ2_PAYLOAD_MIN.toLong(), TYPE_STZ2)
        val fieldSize = box.payload[STZ2_FIELD_SIZE_OFFSET].toInt() and BYTE_MASK
        if (fieldSize != FIELD_4 && fieldSize != FIELD_8 && fieldSize != FIELD_16) {
            reader.fail("Box '$TYPE_STZ2' declares unsupported field_size $fieldSize")
        }
        val count = reader.count(8, TYPE_STZ2)
        val entryBytes = (count.toLong() * fieldSize.toLong() + (BITS_PER_BYTE - 1)) / BITS_PER_BYTE
        reader.require(STZ2_ENTRIES_OFFSET + entryBytes, TYPE_STZ2)
        val values = LongArray(count) { index -> compactSize(box.payload, index, fieldSize) }
        return ListedSampleSizes(values)
    }

    private fun compactSize(
        payload: ByteArray,
        index: Int,
        fieldSize: Int,
    ): Long =
        when (fieldSize) {
            FIELD_16 -> {
                val at = STZ2_ENTRIES_OFFSET + index * PAIRS_PER_BYTE
                val high = (payload[at].toInt() and BYTE_MASK) shl SHIFT_8
                (high or (payload[at + FIRST_BYTE_OFFSET].toInt() and BYTE_MASK)).toLong()
            }
            FIELD_8 -> (payload[STZ2_ENTRIES_OFFSET + index].toInt() and BYTE_MASK).toLong()
            else -> {
                val byte = payload[STZ2_ENTRIES_OFFSET + index / PAIRS_PER_BYTE].toInt() and BYTE_MASK
                (if (index % PAIRS_PER_BYTE == 0) byte ushr NIBBLE_SHIFT else byte and NIBBLE_MASK).toLong()
            }
        }

    private fun chunkOffsets(
        box: IsoBmffBox,
        type: String,
    ): LongArray {
        val reader = TableReader(box.payload)
        reader.require(OFFSETS_PAYLOAD_MIN.toLong(), type)
        val count = reader.count(COUNT_OFFSET, type)
        val width = if (type == TYPE_CO64) UINT64_BYTES else UINT32_BYTES
        reader.require(OFFSETS_START + count.toLong() * width, type)
        return LongArray(count) { index ->
            val at = OFFSETS_START + index * width
            if (type == TYPE_CO64) {
                val value = reader.u64(at)
                if (value < 0) reader.fail("Box '$TYPE_CO64' declares a chunk offset above 2^63-1")
                value
            } else {
                reader.u32(at)
            }
        }
    }

    private fun samplesPerChunk(
        box: IsoBmffBox,
        chunkCount: Int,
    ): ChunkMap {
        val reader = TableReader(box.payload)
        reader.require(STSC_PAYLOAD_MIN.toLong(), TYPE_STSC)
        val entryCount = reader.count(COUNT_OFFSET, TYPE_STSC)
        if (entryCount == 0) reader.fail("Box '$TYPE_STSC' has no entries for a track with samples")
        reader.require(STSC_ENTRIES_OFFSET + entryCount.toLong() * STSC_ENTRY_BYTES, TYPE_STSC)
        if (chunkCount == 0) reader.fail("Telemetry track has samples but its chunk table is empty")
        val entries = mutableListOf<ChunkEntry>()
        val descriptionIndices = mutableSetOf<Int>()
        var previousFirst = 0
        for (index in 0 until entryCount) {
            val at = STSC_ENTRIES_OFFSET + index * STSC_ENTRY_BYTES
            val firstChunk = reader.count(at, TYPE_STSC)
            val perChunk = reader.count(at + COUNT_OFFSET, TYPE_STSC)
            val descriptionIndex = reader.count(at + STSC_DESCRIPTION_OFFSET, TYPE_STSC)
            if (descriptionIndex < MIN_CHUNK) {
                reader.fail("Box '$TYPE_STSC' entry $index names sample description $descriptionIndex")
            }
            validateStscEntry(reader, index, firstChunk, chunkCount, previousFirst)
            descriptionIndices.add(descriptionIndex)
            entries.add(ChunkEntry(firstChunk, perChunk, descriptionIndex))
            previousFirst = firstChunk
        }
        val filled = fillChunks(entries, chunkCount, reader)
        return ChunkMap(filled.first, filled.second, descriptionIndices)
    }

    private fun validateStscEntry(
        reader: TableReader,
        index: Int,
        firstChunk: Int,
        chunkCount: Int,
        previousFirst: Int,
    ) {
        if (firstChunk < MIN_CHUNK || firstChunk > chunkCount) {
            reader.fail("Box '$TYPE_STSC' entry $index names chunk $firstChunk outside 1..$chunkCount")
        }
        if (index == 0 && firstChunk != MIN_CHUNK) {
            reader.fail("Box '$TYPE_STSC' first entry must start at chunk 1, got $firstChunk")
        }
        if (firstChunk <= previousFirst) {
            reader.fail("Box '$TYPE_STSC' entries are not strictly increasing at entry $index")
        }
    }

    private data class ChunkEntry(
        val first: Int,
        val samples: Int,
        val description: Int,
    )

    private fun fillChunks(
        entries: List<ChunkEntry>,
        chunkCount: Int,
        reader: TableReader,
    ): Pair<IntArray, IntArray> {
        val perChunk = IntArray(chunkCount) { -1 }
        val descriptions = IntArray(chunkCount) { -1 }
        entries.forEachIndexed { index, entry ->
            val start = entry.first
            val end = if (index + 1 < entries.size) entries[index + 1].first - 1 else chunkCount
            for (chunk in start..end) {
                perChunk[chunk - 1] = entry.samples
                descriptions[chunk - 1] = entry.description
            }
        }
        if (perChunk.any { it < 0 }) {
            reader.fail("Box '$TYPE_STSC' does not describe every chunk of the telemetry track")
        }
        return perChunk to descriptions
    }

    private fun walk(
        sizes: SampleSizes,
        chunkOffsets: LongArray,
        perChunk: IntArray,
        descriptionsByChunk: IntArray,
    ): Pair<List<SampleRange>, List<Int>> {
        val mappedSamples = perChunk.sumOf { it.toLong() }
        if (mappedSamples > sizes.count) {
            throw IsoBmffParseException(
                "Telemetry track sample table maps more samples than its '$TYPE_STSZ'/'$TYPE_STZ2' declares",
            )
        }
        if (mappedSamples < sizes.count) {
            throw IsoBmffParseException(
                "Telemetry track sample table covers $mappedSamples of ${sizes.count} samples",
            )
        }
        val ranges = ArrayList<SampleRange>(chunkOffsets.size)
        val rangeDescriptions = ArrayList<Int>(chunkOffsets.size)
        var sampleIndex = 0
        for (chunkIndex in chunkOffsets.indices) {
            val sampleCount = perChunk[chunkIndex]
            val bytes = sizes.chunkBytes(sampleIndex, sampleCount)
            val start = chunkOffsets[chunkIndex]
            val end = sampleEnd(start, bytes, sampleIndex)
            if (bytes > 0L) {
                ranges.add(SampleRange(start, end))
                rangeDescriptions.add(descriptionsByChunk[chunkIndex])
            }
            sampleIndex += sampleCount
        }
        return ranges to rangeDescriptions
    }

    private fun sampleEnd(
        offset: Long,
        size: Long,
        sampleIndex: Int,
    ): Long {
        if (size > Long.MAX_VALUE - offset) sampleOverflow(sampleIndex)
        return offset + size
    }

    private class TableReader(
        private val payload: ByteArray,
    ) {
        fun require(
            length: Long,
            type: String,
        ) {
            if (length > payload.size.toLong()) {
                fail("Box '$type' needs at least $length payload bytes, got ${payload.size}")
            }
        }

        fun count(
            offset: Int,
            type: String,
        ): Int {
            val value = u32(offset)
            if (value > MAX_INT) fail("Box '$type' declares $value entries, more than a reader can index")
            return value.toInt()
        }

        fun u32(offset: Int): Long {
            if (offset < 0 || offset + UINT32_BYTES > payload.size) {
                fail("Sample table payload is truncated at byte $offset")
            }
            return ((payload[offset].toLong() and BYTE_MASK_LONG) shl SHIFT_3_BYTES) or
                ((payload[offset + FIRST_BYTE_OFFSET].toLong() and BYTE_MASK_LONG) shl SHIFT_2_BYTES) or
                ((payload[offset + SECOND_BYTE_OFFSET].toLong() and BYTE_MASK_LONG) shl SHIFT_1_BYTE) or
                (payload[offset + THIRD_BYTE_OFFSET].toLong() and BYTE_MASK_LONG)
        }

        fun u64(offset: Int): Long {
            if (offset < 0 || offset + UINT64_BYTES > payload.size) {
                fail("Sample table payload is truncated at byte $offset")
            }
            val high = u32(offset)
            val low = u32(offset + UINT32_BYTES)
            return (high shl SHIFT_4_BYTES) or low
        }

        fun fail(message: String): Nothing = throw IsoBmffParseException(message)
    }
}
