package com.metaexorcist.data.iso

import com.metaexorcist.testing.SyntheticFixtures
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * ISO-1.7: HEIC/HEIF metadata removal, measured through the public file sanitizer.
 *
 * The real fixture is generated with `heif-enc` and `exiftool` (see `tools/heic-fixtures.py`);
 * every other layout is written by hand in [HeicTestData] so the parser is never tested against
 * bytes it produced itself.
 */
class IsoHeifSanitizerTest {
    private val mdatFirstImage = ByteArray(128) { ((it * 7) + 3).toByte() }
    private val mdatFirstMetadata = "MDAT-FIRST-EXIF-SECRET-BYTES".toByteArray()

    private fun idatHeic(): ByteArray {
        val idatPayload = ByteArray(96)
        val exifMarker = "IDAT-EXIF-SECRET".toByteArray()
        val xmpMarker = "IDAT-XMP-SECRET".toByteArray()
        "KEEP-IDAT-IMAGE".toByteArray().copyInto(idatPayload, 64)
        exifMarker.copyInto(idatPayload, 0)
        xmpMarker.copyInto(idatPayload, 32)

        fun children(imageOffset: Long): List<ByteArray> =
            listOf(
                HeicTestData.hdlr(),
                HeicTestData.iloc(
                    layout = TestIlocLayout(version = 1, indexSize = 4),
                    entries =
                        listOf(
                            TestIlocItem(
                                1,
                                0,
                                extents =
                                    listOf(
                                        TestExtent(
                                            offset = imageOffset,
                                            length = HeifTestSupport.imageBytes.size.toLong(),
                                        ),
                                    ),
                            ),
                            TestIlocItem(
                                2,
                                1,
                                extents = listOf(TestExtent(offset = 0, length = exifMarker.size.toLong())),
                            ),
                            TestIlocItem(
                                3,
                                1,
                                extents = listOf(TestExtent(offset = 32, length = xmpMarker.size.toLong())),
                            ),
                        ),
                ),
                HeicTestData.iinf(
                    listOf(
                        HeicTestData.infe(1, "hvc1", hidden = true),
                        HeicTestData.infe(2, "Exif", hidden = true),
                        HeicTestData.infe(
                            3,
                            "mime",
                            hidden = true,
                            mime = TestMime("application/rdf+xml", "gzip"),
                        ),
                    ),
                ),
                HeicTestData.iref(
                    0,
                    listOf(TestRef("cdsc", 2, listOf(1)), TestRef("cdsc", 3, listOf(1))),
                ),
                HeicTestData.idat(idatPayload),
            )
        return HeifTestSupport.metaThenMdat(
            mdatPayload = HeifTestSupport.imageBytes,
            buildChildren = { offset -> children(offset) },
        )
    }

    private fun mdatFirstHeic(): ByteArray {
        val mdatPayload = HeicTestData.concat(mdatFirstImage, mdatFirstMetadata)
        val mdatPayloadStart = HeicTestData.ftyp().size.toLong() + 8
        val metadataOffset = mdatPayloadStart + mdatFirstImage.size
        val children =
            listOf(
                HeicTestData.hdlr(),
                HeicTestData.iloc(
                    layout = TestIlocLayout(version = 2, offsetSize = 8, lengthSize = 8),
                    entries =
                        listOf(
                            TestIlocItem(
                                1,
                                0,
                                extents =
                                    listOf(
                                        TestExtent(
                                            offset = mdatPayloadStart,
                                            length = mdatFirstImage.size.toLong(),
                                        ),
                                    ),
                            ),
                            TestIlocItem(
                                2,
                                0,
                                extents =
                                    listOf(
                                        TestExtent(
                                            offset = metadataOffset,
                                            length = mdatFirstMetadata.size.toLong(),
                                        ),
                                    ),
                            ),
                        ),
                ),
                HeicTestData.iinf(
                    version = 1,
                    entries =
                        listOf(
                            HeicTestData.infe(1, "hvc1", hidden = true, version = 3),
                            HeicTestData.infe(2, "Exif", hidden = true, version = 3),
                        ),
                ),
                HeicTestData.iref(version = 1, refs = listOf(TestRef("cdsc", 2, listOf(1)))),
            )
        return HeicTestData.concat(
            HeicTestData.ftyp(),
            HeicTestData.mdat(mdatPayload),
            HeicTestData.meta(children),
        )
    }

    private fun irefHeic(): ByteArray {
        val mainImage = "MAIN-IMAGE-BYTES".toByteArray()
        val thumbImage = "THUMB-IMAGE-BYTES".toByteArray()
        val xmp = "XMP-SECRET-BYTES".toByteArray()
        val mdatPayload = HeicTestData.concat(mainImage, HeifTestSupport.exifBytes, thumbImage, xmp)

        fun children(imageOffset: Long): List<ByteArray> {
            val exifOffset = imageOffset + mainImage.size
            val thumbOffset = exifOffset + HeifTestSupport.exifBytes.size
            val xmpOffset = thumbOffset + thumbImage.size
            val extents =
                listOf(
                    imageOffset to mainImage.size.toLong(),
                    exifOffset to HeifTestSupport.exifBytes.size.toLong(),
                    thumbOffset to thumbImage.size.toLong(),
                    xmpOffset to xmp.size.toLong(),
                )
            val entries =
                extents.mapIndexed { index, (offset, length) ->
                    TestIlocItem(
                        index + 1L,
                        0,
                        extents = listOf(TestExtent(offset = offset, length = length)),
                    )
                }
            return listOf(
                HeicTestData.hdlr(),
                HeicTestData.iloc(version = 0, entries = entries),
                HeicTestData.iinf(
                    listOf(
                        HeicTestData.infe(1, "hvc1", hidden = true),
                        HeicTestData.infe(2, "Exif", hidden = true),
                        HeicTestData.infe(3, "hvc1", hidden = true),
                        HeicTestData.infe(
                            4,
                            "mime",
                            hidden = true,
                            mime = TestMime("application/rdf+xml"),
                        ),
                    ),
                ),
                HeicTestData.iref(
                    0,
                    listOf(
                        TestRef("cdsc", 2, listOf(1)),
                        TestRef("cdsc", 4, listOf(1)),
                        TestRef("thmb", 3, listOf(1)),
                        TestRef("auxl", 3, listOf(1)),
                    ),
                ),
            )
        }
        return HeifTestSupport.metaThenMdat(
            mdatPayload = mdatPayload,
            buildChildren = { offset -> children(offset) },
        )
    }

    @Test
    fun `real HEIC fixture loses Exif and XMP and zeroes the metadata item bytes`() {
        val input = SyntheticFixtures.bytes("heic-metadata.heic")
        val markers =
            listOf(
                "MetaExorcist",
                "FixtureCam X1",
                "Fixture XMP description",
                "application/rdf+xml",
                "Exif",
                "WGS-84",
                "2024:01:02 03:04:05",
            )
        markers.forEach { marker ->
            assertTrue(input.containsBytes(marker.toByteArray()), "fixture must carry '$marker' before cleaning")
        }

        val output = HeifTestSupport.sanitizeBothRoutes(input)

        assertEquals(input.size, output.size, "the HEIC file size must not change")
        markers.forEach { marker ->
            assertFalse(output.containsBytes(marker.toByteArray()), "cleaned output still carries '$marker'")
        }
        val inputMeta = rawBoxes(input).single { it.type == "meta" }
        val inputItems = parseIlocItems(inputMeta.metaChildren(input).single { it.type == "iloc" }.payload(input))
        inputItems.filter { it.itemId != 1L }.forEach { item ->
            val extent = item.extents.single()
            val start = (item.baseOffset + extent.offset).toInt()
            val end = start + extent.length.toInt()
            assertTrue(output.allZero(start, end), "metadata item ${item.itemId} bytes were not zeroed at $start..$end")
        }
        val image = inputItems.first()
        val imageExtent = image.extents.single()
        val imageStart = (image.baseOffset + imageExtent.offset).toInt()
        val imageEnd = imageStart + imageExtent.length.toInt()
        assertArrayEquals(
            input.copyOfRange(imageStart, imageEnd),
            output.copyOfRange(imageStart, imageEnd),
            "the image item bytes must be copied byte for byte",
        )
    }

    @Test
    fun `real HEIC fixture updates iinf iloc iref and pads meta to its original size`() {
        val input = SyntheticFixtures.bytes("heic-metadata.heic")
        val output = HeifTestSupport.sanitizeBothRoutes(input)
        val inputTop = rawBoxes(input)
        val outputTop = rawBoxes(output)
        assertEquals(
            inputTop.map { Triple(it.type, it.offset, it.size) },
            outputTop.map { Triple(it.type, it.offset, it.size) },
            "top-level boxes must keep their type, offset and size",
        )
        val inputMeta = inputTop.single { it.type == "meta" }
        val outputMeta = outputTop.single { it.type == "meta" }
        assertEquals(inputMeta.size, outputMeta.size, "meta must stay exactly as long")
        assertArrayEquals(
            input.copyOfRange(inputMeta.payloadStart, inputMeta.payloadStart + 4),
            output.copyOfRange(outputMeta.payloadStart, outputMeta.payloadStart + 4),
            "meta FullBox version/flags must survive",
        )

        val inputChildren = inputMeta.metaChildren(input)
        val outputChildren = outputMeta.metaChildren(output)
        val outputIinf = outputChildren.single { it.type == "iinf" }.payload(output)
        assertEquals(1, u16(outputIinf, 4), "iinf entry_count must drop to the surviving image item")
        val remainingInfe = rawBoxes(outputIinf, 6, outputIinf.size)
        assertEquals(1, remainingInfe.size)
        val infeType =
            remainingInfe
                .single()
                .payload(outputIinf)
                .copyOfRange(8, 12)
                .toString(Charsets.ISO_8859_1)
        assertEquals("hvc1", infeType)

        val inputItems = parseIlocItems(inputChildren.single { it.type == "iloc" }.payload(input))
        val outputItems = parseIlocItems(outputChildren.single { it.type == "iloc" }.payload(output))
        assertEquals(listOf(1L, 2L, 3L), inputItems.map { it.itemId })
        assertEquals(listOf(1L), outputItems.map { it.itemId }, "iloc item_count must drop to the image item")
        assertEquals(inputItems.first(), outputItems.single(), "the image item's location must not move")
        assertTrue(inputChildren.any { it.type == "iref" }, "fixture must carry iref before cleaning")
        assertFalse(outputChildren.any { it.type == "iref" }, "an iref left with no references must be dropped")
        val free = outputChildren.last()
        assertEquals("free", free.type, "meta must be padded with a trailing free box")
        val inputChildBytes = inputChildren.sumOf { it.size }
        val outputChildBytes = outputChildren.dropLast(1).sumOf { it.size }
        assertEquals(
            inputChildBytes - outputChildBytes,
            free.size,
            "free must fill the exact number of bytes removed from meta",
        )
    }

    @Test
    fun `metadata item stored in idat is zeroed in place and the idat box keeps its size`() {
        val input = idatHeic()
        val exifMarker = "IDAT-EXIF-SECRET".toByteArray()
        val xmpMarker = "IDAT-XMP-SECRET".toByteArray()
        val keepMarker = "KEEP-IDAT-IMAGE".toByteArray()

        val output = HeifTestSupport.sanitizeBothRoutes(input)

        assertEquals(input.size, output.size)
        val inputTop = rawBoxes(input)
        val outputTop = rawBoxes(output)
        assertEquals(
            inputTop.map { Triple(it.type, it.offset, it.size) },
            outputTop.map { Triple(it.type, it.offset, it.size) },
        )
        val inputMeta = inputTop.single { it.type == "meta" }
        val outputMeta = outputTop.single { it.type == "meta" }
        assertEquals(inputMeta.size, outputMeta.size)
        val inputChildren = inputMeta.metaChildren(input)
        val outputChildren = outputMeta.metaChildren(output)
        val inputIdat = inputChildren.single { it.type == "idat" }
        val outputIdat = outputChildren.single { it.type == "idat" }
        assertEquals(inputIdat.size, outputIdat.size, "the idat box size must not change")
        val outputIdatBytes = outputIdat.payload(output)
        assertArrayEquals(ByteArray(exifMarker.size), outputIdatBytes.copyOfRange(0, exifMarker.size))
        assertArrayEquals(ByteArray(xmpMarker.size), outputIdatBytes.copyOfRange(32, 32 + xmpMarker.size))
        assertArrayEquals(keepMarker, outputIdatBytes.copyOfRange(64, 64 + keepMarker.size))
        val outputItems = parseIlocItems(outputChildren.single { it.type == "iloc" }.payload(output))
        assertEquals(listOf(1L), outputItems.map { it.itemId })
        assertTrue(outputChildren.none { it.type == "iref" })
        assertEquals("free", outputChildren.last().type)
        assertArrayEquals(HeifTestSupport.imageBytes, outputTop.single { it.type == "mdat" }.payload(output))
        assertFalse(output.containsBytes(exifMarker))
        assertFalse(output.containsBytes(xmpMarker))
        assertFalse(output.containsBytes("application/rdf+xml".toByteArray()))
    }

    @Test
    fun `streaming spools mdat before meta and agrees with the seekable route`() {
        val input = mdatFirstHeic()
        val inputTop = rawBoxes(input)
        assertEquals(listOf("ftyp", "mdat", "meta"), inputTop.map { it.type })

        val output = HeifTestSupport.sanitizeBothRoutes(input)

        assertEquals(input.size, output.size)
        val outputTop = rawBoxes(output)
        assertEquals(
            inputTop.map { Triple(it.type, it.offset, it.size) },
            outputTop.map { Triple(it.type, it.offset, it.size) },
            "mdat and meta must keep their offsets and sizes",
        )
        val outputChildren = outputTop.single { it.type == "meta" }.metaChildren(output)
        val outputItems = parseIlocItems(outputChildren.single { it.type == "iloc" }.payload(output))
        assertEquals(listOf(1L), outputItems.map { it.itemId })
        assertTrue(outputChildren.none { it.type == "iref" })
        assertEquals("free", outputChildren.last().type)
        val mdatPayload = outputTop.single { it.type == "mdat" }.payload(output)
        assertArrayEquals(
            mdatFirstImage,
            mdatPayload.copyOfRange(0, mdatFirstImage.size),
            "the image item must survive when mdat precedes meta",
        )
        assertTrue(
            mdatPayload
                .copyOfRange(mdatFirstImage.size, mdatFirstImage.size + mdatFirstMetadata.size)
                .all { it == 0.toByte() },
            "the metadata item bytes in the spooled mdat must be zeroed",
        )
        assertFalse(output.containsBytes("MDAT-FIRST".toByteArray()))
    }

    @Test
    fun `spool-active top-level udta and uuid are zeroed in both routes`() {
        val base = mdatFirstHeic()
        val metaAt = rawBoxes(base).first { it.type == "meta" }.offset
        val udtaSecret = "HEIC-SPOOL-UDTA-SECRET".toByteArray()
        val uuidSecret = "HEIC-SPOOL-UUID-SECRET".toByteArray()
        val input =
            concat(
                base.copyOfRange(0, metaAt),
                HeicTestData.box("udta", udtaSecret),
                HeicTestData.box("uuid", ByteArray(16) { 0x5A } + uuidSecret),
                base.copyOfRange(metaAt, base.size),
            )

        val output = HeifTestSupport.sanitizeBothRoutes(input)

        assertEquals(input.size, output.size)
        assertFalse(output.containsBytes(udtaSecret), "spool-active udta survived")
        assertFalse(output.containsBytes(uuidSecret), "spool-active uuid survived")
        assertFalse(rawBoxes(output).any { it.type == "udta" || it.type == "uuid" })
    }

    @Test
    fun `unbounded trailing top-level udta is zeroed in both routes`() {
        val secret = "HEIC-UNBOUNDED-UDTA-SECRET".toByteArray()
        val input =
            HeicTestData.concat(
                HeifTestSupport.validHeic(),
                byteArrayOf(0, 0, 0, 0),
                "udta".toByteArray(Charsets.US_ASCII),
                secret,
            )

        val output = HeifTestSupport.sanitizeBothRoutes(input)

        assertEquals(input.size, output.size)
        assertFalse(output.containsBytes(secret), "unbounded trailing udta survived")
        assertFalse(rawBoxes(output).any { it.type == "udta" })
    }

    @Test
    fun `auxiliary and thumbnail items are stripped while the primary image stays byte-identical`() {
        val input = irefHeic()
        val output = HeifTestSupport.sanitizeBothRoutes(input)
        val outputTop = rawBoxes(output)
        val outputChildren = outputTop.single { it.type == "meta" }.metaChildren(output)
        val outputItems = parseIlocItems(outputChildren.single { it.type == "iloc" }.payload(output))
        assertEquals(listOf(1L), outputItems.map { it.itemId }, "Exif, thumbnail/aux and XMP items are gone")
        assertTrue(outputChildren.none { it.type == "iref" }, "references to stripped items are gone")
        assertArrayEquals(
            "MAIN-IMAGE-BYTES".toByteArray(),
            outputTop.single { it.type == "mdat" }.payload(output).copyOfRange(0, "MAIN-IMAGE-BYTES".length),
            "the primary image item is byte-identical",
        )
        assertFalse(output.containsBytes("EXIF-GPS-SECRET".toByteArray()))
        assertFalse(output.containsBytes("XMP-SECRET-BYTES".toByteArray()))
        assertFalse(output.containsBytes("THUMB-IMAGE-BYTES".toByteArray()), "thumbnail item bytes are zeroed")
        assertEquals(input.size, output.size)
        assertEquals("free", outputChildren.last().type)
    }

    @Test
    fun `an unrecognised item type is refused instead of reported clean`() {
        val image = HeifTestSupport.imageBytes
        val unknown = "UNKNOWN-ITEM-SECRET".toByteArray()
        val input =
            HeifTestSupport.metaThenMdat(mdatPayload = HeicTestData.concat(image, unknown)) { offset ->
                listOf(
                    HeicTestData.hdlr(),
                    HeicTestData.iloc(
                        version = 0,
                        entries =
                            listOf(
                                TestIlocItem(
                                    1,
                                    0,
                                    extents = listOf(TestExtent(offset = offset, length = image.size.toLong())),
                                ),
                                TestIlocItem(
                                    2,
                                    0,
                                    extents =
                                        listOf(
                                            TestExtent(
                                                offset = offset + image.size,
                                                length = unknown.size.toLong(),
                                            ),
                                        ),
                                ),
                            ),
                    ),
                    HeicTestData.iinf(
                        listOf(
                            HeicTestData.infe(1, "hvc1", hidden = true),
                            HeicTestData.infe(2, "zzzz", hidden = true),
                        ),
                    ),
                    HeicTestData.iref(0, listOf(TestRef("cdsc", 2, listOf(1)))),
                )
            }

        HeifTestSupport.assertRejectedBothRoutes(input, "unrecognised item type")
    }
}
