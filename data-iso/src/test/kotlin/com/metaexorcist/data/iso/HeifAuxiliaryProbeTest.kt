package com.metaexorcist.data.iso

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Regression probes for HEIF item-reference direction (`auxl`/`thmb` point from the auxiliary or
 * thumbnail item to the primary image, as libheif writes them), for auxiliary items in `idat`, and
 * for a HEIC that retains no image item after classification.
 */
class HeifAuxiliaryProbeTest {
    @Test
    @Suppress("LongMethod") // the hand-built layout is the contract: item ids, offsets and refs together
    fun `auxl and thmb from the auxiliary and thumbnail items strip those items and keep the primary`() {
        val primary = "PRIMARY-IMAGE-BYTES".toByteArray()
        val auxiliary = "DEPTH-GAINMAP-BYTES".toByteArray()
        val thumbnail = "THUMBNAIL-BYTES".toByteArray()
        val mdatPayload = HeicTestData.concat(primary, auxiliary, thumbnail)
        val input =
            HeifTestSupport.metaThenMdat(mdatPayload = mdatPayload) { offset ->
                val auxiliaryOffset = offset + primary.size
                val thumbnailOffset = auxiliaryOffset + auxiliary.size
                listOf(
                    HeicTestData.hdlr(),
                    HeicTestData.iloc(
                        version = 0,
                        entries =
                            listOf(
                                TestIlocItem(
                                    1,
                                    0,
                                    extents = listOf(TestExtent(offset = offset, length = primary.size.toLong())),
                                ),
                                TestIlocItem(
                                    2,
                                    0,
                                    extents =
                                        listOf(
                                            TestExtent(offset = auxiliaryOffset, length = auxiliary.size.toLong()),
                                        ),
                                ),
                                TestIlocItem(
                                    3,
                                    0,
                                    extents =
                                        listOf(
                                            TestExtent(offset = thumbnailOffset, length = thumbnail.size.toLong()),
                                        ),
                                ),
                            ),
                    ),
                    HeicTestData.iinf(
                        listOf(
                            HeicTestData.infe(1, "hvc1", hidden = true),
                            HeicTestData.infe(2, "hvc1", hidden = true),
                            HeicTestData.infe(3, "hvc1", hidden = true),
                        ),
                    ),
                    HeicTestData.iref(
                        0,
                        listOf(
                            TestRef("auxl", 2, listOf(1)),
                            TestRef("thmb", 3, listOf(1)),
                        ),
                    ),
                )
            }

        val output = HeifTestSupport.sanitizeBothRoutes(input)
        val outputTop = rawBoxes(output)
        val outputChildren = outputTop.single { it.type == "meta" }.metaChildren(output)
        val outputItems = parseIlocItems(outputChildren.single { it.type == "iloc" }.payload(output))
        assertEquals(
            listOf(1L),
            outputItems.map { it.itemId },
            "auxiliary and thumbnail items are stripped; the primary image stays",
        )
        assertTrue(outputChildren.none { it.type == "iref" }, "references to stripped items are gone")
        val outputMdat = outputTop.single { it.type == "mdat" }.payload(output)
        assertArrayEquals(
            primary,
            outputMdat.copyOfRange(0, primary.size),
            "the primary image item is byte-identical",
        )
        val strippedEnd = primary.size + auxiliary.size + thumbnail.size
        assertTrue(
            outputMdat.copyOfRange(primary.size, strippedEnd).all { it == 0.toByte() },
            "auxiliary and thumbnail item bytes are zeroed in mdat",
        )
        assertEquals(input.size, output.size, "the HEIC file size must not change")
        assertEquals("free", outputChildren.last().type, "meta is padded back to its original size")
    }

    @Test
    fun `auxl to an idat auxiliary item strips and zeroes it while the primary mdat image stays`() {
        val primary = "PRIMARY-IMAGE-BYTES".toByteArray()
        val auxiliary = "IDAT-DEPTH-GAINMAP".toByteArray()
        val idatPayload = HeicTestData.concat(ByteArray(4), auxiliary)
        val input =
            HeifTestSupport.metaThenMdat(mdatPayload = primary) { offset ->
                listOf(
                    HeicTestData.hdlr(),
                    HeicTestData.iloc(
                        version = 1,
                        entries =
                            listOf(
                                TestIlocItem(
                                    1,
                                    0,
                                    extents = listOf(TestExtent(offset = offset, length = primary.size.toLong())),
                                ),
                                TestIlocItem(
                                    2,
                                    1,
                                    extents = listOf(TestExtent(offset = 4, length = auxiliary.size.toLong())),
                                ),
                            ),
                    ),
                    HeicTestData.iinf(
                        listOf(
                            HeicTestData.infe(1, "hvc1", hidden = true),
                            HeicTestData.infe(2, "hvc1", hidden = true),
                        ),
                    ),
                    HeicTestData.iref(0, listOf(TestRef("auxl", 2, listOf(1)))),
                    HeicTestData.idat(idatPayload),
                )
            }

        val output = HeifTestSupport.sanitizeBothRoutes(input)
        val outputTop = rawBoxes(output)
        val outputChildren = outputTop.single { it.type == "meta" }.metaChildren(output)
        val outputItems = parseIlocItems(outputChildren.single { it.type == "iloc" }.payload(output))
        assertEquals(listOf(1L), outputItems.map { it.itemId }, "the auxiliary item leaves iloc")
        assertTrue(outputChildren.none { it.type == "iref" }, "the auxl reference is gone")
        val outputIdat = outputChildren.single { it.type == "idat" }.payload(output)
        assertTrue(
            outputIdat.copyOfRange(4, 4 + auxiliary.size).all { it == 0.toByte() },
            "the auxiliary item bytes inside idat are zeroed",
        )
        assertArrayEquals(
            primary,
            outputTop.single { it.type == "mdat" }.payload(output),
            "the primary image item is byte-identical",
        )
        assertEquals(input.size, output.size, "the HEIC file size must not change")
        assertEquals("free", outputChildren.last().type, "meta is padded back to its original size")
    }

    @Test
    fun `a HEIC with no retained image after classification is refused`() {
        val exif = "EXIF-ONLY-SECRET".toByteArray()
        val input =
            HeifTestSupport.metaThenMdat(mdatPayload = exif) { offset ->
                listOf(
                    HeicTestData.hdlr(),
                    HeicTestData.iloc(
                        version = 0,
                        entries =
                            listOf(
                                TestIlocItem(
                                    1,
                                    0,
                                    extents = listOf(TestExtent(offset = offset, length = exif.size.toLong())),
                                ),
                            ),
                    ),
                    HeicTestData.iinf(listOf(HeicTestData.infe(1, "Exif", hidden = true))),
                )
            }

        HeifTestSupport.assertRejectedBothRoutes(input, "no retained image item")
    }
}
