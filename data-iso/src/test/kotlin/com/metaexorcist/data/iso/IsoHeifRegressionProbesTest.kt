package com.metaexorcist.data.iso

import okio.Buffer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/** Regression probes from the independent verification of ISO-1.7 (S4/S6/Risk 6). */
class IsoHeifRegressionProbesTest {
    @Test
    fun `zero-length metadata extent inside a retained idat range is refused`() {
        val ftyp = HeicTestData.ftyp()

        fun children(imageOffset: Long) =
            listOf(
                HeicTestData.hdlr(),
                HeicTestData.iloc(
                    version = 1,
                    entries =
                        listOf(
                            TestIlocItem(1, 0, extents = listOf(TestExtent(offset = imageOffset, length = 16))),
                            TestIlocItem(2, 1, extents = listOf(TestExtent(offset = 4, length = 0))),
                            TestIlocItem(3, 1, extents = listOf(TestExtent(offset = 0, length = 8))),
                        ),
                ),
                HeicTestData.iinf(
                    listOf(
                        HeicTestData.infe(1, "hvc1", hidden = true),
                        HeicTestData.infe(2, "Exif", hidden = true),
                        HeicTestData.infe(3, "hvc1", hidden = true),
                    ),
                ),
                HeicTestData.idat(ByteArray(16) { it.toByte() }),
            )
        val placeholder = HeicTestData.meta(children(0))
        val imageOffset = ftyp.size + placeholder.size + 8L
        val input =
            HeicTestData.concat(ftyp, HeicTestData.meta(children(imageOffset)), HeicTestData.mdat(ByteArray(16)))

        HeifTestSupport.assertRejectedBothRoutes(input, "zero-length")
    }

    @Test
    fun `zero-length Exif extent in idat cannot be reported clean`() {
        val marker = "EXIF-ZERO-LENGTH".toByteArray()
        val idat = ByteArray(32).apply { marker.copyInto(this, 0) }

        fun children(imageOffset: Long) =
            listOf(
                HeicTestData.hdlr(),
                HeicTestData.iloc(
                    version = 1,
                    entries =
                        listOf(
                            TestIlocItem(1, 0, extents = listOf(TestExtent(offset = imageOffset, length = 16))),
                            TestIlocItem(2, 1, extents = listOf(TestExtent(offset = 0, length = 0))),
                        ),
                ),
                HeicTestData.iinf(
                    listOf(
                        HeicTestData.infe(1, "hvc1", hidden = true),
                        HeicTestData.infe(2, "Exif", hidden = true),
                    ),
                ),
                HeicTestData.idat(idat),
            )
        val placeholder = HeicTestData.meta(children(0))
        val imageOffset = HeicTestData.ftyp().size + placeholder.size + 8L
        val input =
            HeicTestData.concat(
                HeicTestData.ftyp(),
                HeicTestData.meta(children(imageOffset)),
                HeicTestData.mdat(ByteArray(16)),
            )
        val streamingOut = Buffer()
        val streaming =
            assertThrows<IsoBmffParseException> {
                IsoHeifFileSanitizer.sanitizeReporting(Buffer().write(input), streamingOut)
            }
        val seekableOut = Buffer()
        val seekable =
            assertThrows<IsoBmffParseException> {
                IsoHeifFileSanitizer.sanitizeSeekableReporting(HeicBytesInput(input), seekableOut)
            }
        assertTrue(streaming.message!!.contains("zero-length"), streaming.message)
        assertEquals(streaming.message, seekable.message)
        assertFalse(streamingOut.readByteArray().containsBytes(marker))
        assertEquals(0L, seekableOut.size)
    }

    @Test
    fun `iloc with zero-sized extent fields cannot amplify extents`() {
        val items = 2
        val extentCount = 65535
        val ilocBody =
            Buffer()
                .apply {
                    writeByte(0) // offset_size=0, length_size=0
                    writeByte(0) // base_offset_size=0
                    writeShort(items)
                    for (id in 1..items) {
                        writeShort(id)
                        writeShort(0) // data_reference_index
                        writeShort(extentCount) // consumes no bytes with sizes 0
                    }
                }.readByteArray()
        val meta =
            HeicTestData.meta(
                listOf(
                    HeicTestData.hdlr(),
                    HeicTestData.fullBox("iloc", 0, 0, ilocBody),
                    HeicTestData.iinf((1..items).map { HeicTestData.infe(it.toLong(), "hvc1", hidden = true) }),
                ),
            )
        val file = HeicTestData.concat(HeicTestData.ftyp(), meta)

        HeifTestSupport.assertRejectedBothRoutes(file, "iloc")
    }
}
