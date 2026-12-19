package com.metaexorcist.data.iso

import okio.Buffer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** Boundary tests for the unsigned 32-bit fields of the sample tables. */
class IsoBmffSampleTablesTest {
    @Test
    fun `stco chunk offset with the high bit set is read as an unsigned 32-bit value`() {
        val stbl =
            IsoBmffBox.read(
                Buffer().write(
                    stbl(
                        entryType = "gpmd",
                        sizes = listOf(4),
                        stscBox = stsc(listOf(Triple(1, 1, 1))),
                        offsetsBox = stco(listOf(0xFFFF_FFFFL)),
                    ),
                ),
            )

        val map = IsoBmffSampleTables.map(stbl)

        assertEquals(listOf(SampleRange(0xFFFF_FFFFL, 0xFFFF_FFFFL + 4)), map.ranges)
        assertEquals(setOf(1), map.descriptionIndices)
    }
}
