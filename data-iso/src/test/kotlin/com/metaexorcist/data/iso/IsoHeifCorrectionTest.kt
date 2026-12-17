package com.metaexorcist.data.iso

import okio.Buffer
import okio.Source
import okio.buffer
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/** Regression tests for the CodeRabbit correction batch on ISO-1.7. */
class IsoHeifCorrectionTest {
    @Test
    fun `an IO failure while replacing top-level HEIC metadata stays in the parse vocabulary`() {
        val valid = HeifTestSupport.validHeic()
        val input = HeicTestData.concat(valid, HeicTestData.box("udta", ByteArray(200) { 0x41 }))
        val failing = FailingSource(Buffer().write(input), valid.size + 8L + 32L).buffer()

        val failure =
            assertThrows<IsoBmffParseException> {
                IsoHeifFileSanitizer.sanitizeReporting(failing, Buffer())
            }

        assertTrue(failure.message!!.contains("metadata"), failure.message)
    }

    @Test
    fun `a seekable HEIC that shrinks its trailing metadata is refused`() {
        val valid = HeifTestSupport.validHeic()
        val metaAt = rawBoxes(valid).first { it.type == "meta" }.offset
        val file =
            HeicTestData.concat(
                valid,
                byteArrayOf(0, 0, 0, 0),
                "udta".toByteArray(Charsets.US_ASCII),
                "SHRUNK-UDTA-SECRET".toByteArray(Charsets.US_ASCII),
            )
        val inner = HeicBytesInput(file)
        val shrinking =
            object : IsoBmffSeekableInput {
                var shrunk = false

                override val size: Long
                    get() = if (shrunk) inner.size - 1 else inner.size

                override fun openAt(offset: Long, length: Long): Source {
                    if (offset == metaAt.toLong() && length > 32) shrunk = true
                    return inner.openAt(offset, length)
                }
            }

        assertThrows<IsoBmffParseException> {
            IsoHeifFileSanitizer.sanitizeSeekableReporting(shrinking, Buffer())
        }
        assertTrue(shrinking.shrunk, "the input shrink must have been triggered")
    }

    @Test
    fun `iref version 1 keeps a 16-bit reference_count with 32-bit item IDs`() {
        val input =
            HeifTestSupport.metaThenMdat(mdatPayload = ByteArray(32) { it.toByte() }) { offset ->
                listOf(
                    HeicTestData.hdlr(),
                    HeicTestData.iloc(
                        layout = TestIlocLayout(version = 2),
                        entries =
                            listOf(
                                TestIlocItem(70000, 0, extents = listOf(TestExtent(offset = offset, length = 16))),
                                TestIlocItem(
                                    70001,
                                    0,
                                    extents = listOf(TestExtent(offset = offset + 16, length = 16)),
                                ),
                            ),
                    ),
                    HeicTestData.iinf(
                        version = 1,
                        entries =
                            listOf(
                                HeicTestData.infe(70000, "hvc1", hidden = true, version = 3),
                                HeicTestData.infe(70001, "hvc1", hidden = true, version = 3),
                            ),
                    ),
                    HeicTestData.iref(version = 1, refs = listOf(TestRef("thmb", 70000, listOf(70001)))),
                )
            }

        val output = HeifTestSupport.sanitizeBothRoutes(input)

        val outMeta = rawBoxes(output).single { it.type == "meta" }
        val outIref = outMeta.metaChildren(output).single { it.type == "iref" }
        assertEquals(listOf(TestRef("thmb", 70000, listOf(70001))), parseIrefRefs(outIref.payload(output)))
    }

    @Test
    fun `iloc version 2 reads and rewrites a 32-bit item_count`() {
        val input =
            HeifTestSupport.metaThenMdat { offset ->
                listOf(
                    HeicTestData.hdlr(),
                    HeicTestData.iloc(
                        layout = TestIlocLayout(version = 2),
                        entries =
                            listOf(
                                TestIlocItem(
                                    1,
                                    0,
                                    extents =
                                        listOf(
                                            TestExtent(
                                                offset = offset,
                                                length = HeifTestSupport.imageBytes.size.toLong(),
                                            ),
                                        ),
                                ),
                                TestIlocItem(
                                    2,
                                    0,
                                    extents =
                                        listOf(
                                            TestExtent(
                                                offset = offset + HeifTestSupport.imageBytes.size,
                                                length = HeifTestSupport.exifBytes.size.toLong(),
                                            ),
                                        ),
                                ),
                            ),
                    ),
                    HeicTestData.iinf(
                        listOf(
                            HeicTestData.infe(1, "hvc1", hidden = true),
                            HeicTestData.infe(2, "Exif", hidden = true),
                        ),
                    ),
                )
            }

        val output = HeifTestSupport.sanitizeBothRoutes(input)

        val outChildren = rawBoxes(output).single { it.type == "meta" }.metaChildren(output)
        val outIloc = outChildren.single { it.type == "iloc" }.payload(output)
        assertEquals(2, outIloc[0].toInt() and 0xFF)
        assertEquals(1L, u32(outIloc, 6), "version 2 item_count is a 32-bit field")
        assertEquals(listOf(1L), parseIlocItems(outIloc).map { it.itemId })
    }

    @Test
    fun `XMP mime content type is matched ignoring case and whitespace`() {
        val xmp = "XMP-PAYLOAD-SECRET".toByteArray()
        val input =
            HeifTestSupport.metaThenMdat(mdatPayload = HeicTestData.concat(HeifTestSupport.imageBytes, xmp)) { offset ->
                listOf(
                    HeicTestData.hdlr(),
                    HeicTestData.iloc(
                        version = 0,
                        entries =
                            listOf(
                                TestIlocItem(
                                    1,
                                    0,
                                    extents =
                                        listOf(
                                            TestExtent(
                                                offset = offset,
                                                length = HeifTestSupport.imageBytes.size.toLong(),
                                            ),
                                        ),
                                ),
                                TestIlocItem(
                                    2,
                                    0,
                                    extents =
                                        listOf(
                                            TestExtent(
                                                offset = offset + HeifTestSupport.imageBytes.size,
                                                length = xmp.size.toLong(),
                                            ),
                                        ),
                                ),
                            ),
                    ),
                    HeicTestData.iinf(
                        listOf(
                            HeicTestData.infe(1, "hvc1", hidden = true),
                            HeicTestData.infe(
                                2,
                                "mime",
                                hidden = true,
                                mime = TestMime(" Application/RDF+XML ", "gzip"),
                            ),
                        ),
                    ),
                )
            }

        val output = HeifTestSupport.sanitizeBothRoutes(input)
        val outTop = rawBoxes(output)
        val outMdat = outTop.single { it.type == "mdat" }.payload(output)
        assertArrayEquals(HeifTestSupport.imageBytes, outMdat.copyOfRange(0, HeifTestSupport.imageBytes.size))
        assertTrue(
            outMdat.copyOfRange(HeifTestSupport.imageBytes.size, outMdat.size).all { it == 0.toByte() },
            "the XMP item bytes must be zeroed",
        )
        val outMeta = outTop.single { it.type == "meta" }
        val outIloc = outMeta.metaChildren(output).single { it.type == "iloc" }.payload(output)
        assertEquals(listOf(1L), parseIlocItems(outIloc).map { it.itemId })
        assertFalse(output.containsBytes("Application/RDF+XML".toByteArray()))
    }

    private fun heifWithXmp(
        contentType: String,
        xmp: ByteArray,
    ): ByteArray =
        HeifTestSupport.metaThenMdat(mdatPayload = HeicTestData.concat(HeifTestSupport.imageBytes, xmp)) { offset ->
            listOf(
                HeicTestData.hdlr(),
                HeicTestData.iloc(
                    version = 0,
                    entries =
                        listOf(
                            TestIlocItem(
                                1,
                                0,
                                extents =
                                    listOf(
                                        TestExtent(
                                            offset = offset,
                                            length = HeifTestSupport.imageBytes.size.toLong(),
                                        ),
                                    ),
                            ),
                            TestIlocItem(
                                2,
                                0,
                                extents =
                                    listOf(
                                        TestExtent(
                                            offset = offset + HeifTestSupport.imageBytes.size,
                                            length = xmp.size.toLong(),
                                        ),
                                    ),
                            ),
                        ),
                ),
                HeicTestData.iinf(
                    listOf(
                        HeicTestData.infe(1, "hvc1", hidden = true),
                        HeicTestData.infe(2, "mime", hidden = true, mime = TestMime(contentType, "gzip")),
                    ),
                ),
            )
        }

    @Test
    fun `XMP mime content type with parameters is still metadata`() {
        val contentTypes =
            listOf(
                "application/rdf+xml; charset=utf-8",
                " Application/XMP+XML ",
                "APPLICATION/RDF+XML ; CHARSET=UTF-8",
            )
        for (contentType in contentTypes) {
            val xmp = "XMP-PARAM-SECRET".toByteArray()
            val output = HeifTestSupport.sanitizeBothRoutes(heifWithXmp(contentType, xmp))
            val outMdat = rawBoxes(output).single { it.type == "mdat" }.payload(output)
            assertTrue(
                outMdat.copyOfRange(HeifTestSupport.imageBytes.size, outMdat.size).all { it == 0.toByte() },
                "$contentType: the XMP item bytes must be zeroed",
            )
            val outMeta = rawBoxes(output).single { it.type == "meta" }
            val outIloc = outMeta.metaChildren(output).single { it.type == "iloc" }.payload(output)
            assertEquals(listOf(1L), parseIlocItems(outIloc).map { it.itemId }, contentType)
        }
    }

    @Test
    fun `an unrecognized mime item is refused instead of reported clean`() {
        val extra = "TEXT-METADATA-SECRET".toByteArray()
        val payload = HeicTestData.concat(HeifTestSupport.imageBytes, extra)
        val input =
            HeifTestSupport.metaThenMdat(mdatPayload = payload) { offset ->
                listOf(
                    HeicTestData.hdlr(),
                    HeicTestData.iloc(
                        version = 0,
                        entries =
                            listOf(
                                TestIlocItem(
                                    1,
                                    0,
                                    extents =
                                        listOf(
                                            TestExtent(
                                                offset = offset,
                                                length = HeifTestSupport.imageBytes.size.toLong(),
                                            ),
                                        ),
                                ),
                                TestIlocItem(
                                    2,
                                    0,
                                    extents =
                                        listOf(
                                            TestExtent(
                                                offset = offset + HeifTestSupport.imageBytes.size,
                                                length = extra.size.toLong(),
                                            ),
                                        ),
                                ),
                            ),
                    ),
                    HeicTestData.iinf(
                        listOf(
                            HeicTestData.infe(1, "hvc1", hidden = true),
                            HeicTestData.infe(
                                2,
                                "mime",
                                hidden = true,
                                mime = TestMime("text/plain", null),
                            ),
                        ),
                    ),
                )
            }

        HeifTestSupport.assertRejectedBothRoutes(input, "mime")
    }

    @Test
    fun `top-level udta and uuid boxes in a HEIC are zeroed in both routes`() {
        val udtaSecret = "HEIC-TOP-UDTA-SECRET".toByteArray()
        val uuidSecret = "HEIC-TOP-UUID-SECRET".toByteArray()
        val input =
            HeicTestData.concat(
                HeifTestSupport.validHeic(),
                HeicTestData.box("udta", udtaSecret),
                HeicTestData.box("uuid", ByteArray(16) { 0x5A } + uuidSecret),
            )

        val output = HeifTestSupport.sanitizeBothRoutes(input)

        assertEquals(input.size, output.size, "top-level metadata replacement must keep the length")
        assertFalse(output.containsBytes(udtaSecret), "top-level udta survived")
        assertFalse(output.containsBytes(uuidSecret), "top-level uuid survived")
        assertFalse(
            rawBoxes(output).any { it.type == "udta" || it.type == "uuid" },
            "top-level metadata types survived: ${rawBoxes(output).map { it.type }}",
        )
    }

    @Test
    fun `retained item with a zero-length extent is refused`() {
        val input =
            HeifTestSupport.mutatedHeic { children, offset ->
                val entries =
                    listOf(
                        TestIlocItem(1, 0, extents = listOf(TestExtent(offset = offset, length = 0))),
                        TestIlocItem(
                            2,
                            0,
                            extents =
                                listOf(
                                    TestExtent(
                                        offset = offset + HeifTestSupport.imageBytes.size,
                                        length = HeifTestSupport.exifBytes.size.toLong(),
                                    ),
                                ),
                        ),
                    )
                children.withReplaced(1, HeicTestData.iloc(version = 0, entries = entries))
            }

        HeifTestSupport.assertRejectedBothRoutes(input, "zero-length")
    }

    @Test
    fun `overlapping idat metadata extents are merged and zeroed`() {
        val idatPayload = ByteArray(16) { (it + 1).toByte() }
        val input =
            HeifTestSupport.metaThenMdat(mdatPayload = HeifTestSupport.imageBytes) { offset ->
                listOf(
                    HeicTestData.hdlr(),
                    HeicTestData.iloc(
                        version = 1,
                        entries =
                            listOf(
                                TestIlocItem(
                                    1,
                                    0,
                                    extents =
                                        listOf(
                                            TestExtent(
                                                offset = offset,
                                                length = HeifTestSupport.imageBytes.size.toLong(),
                                            ),
                                        ),
                                ),
                                TestIlocItem(
                                    2,
                                    1,
                                    extents =
                                        listOf(
                                            TestExtent(offset = 0, length = 8),
                                            TestExtent(offset = 4, length = 8),
                                        ),
                                ),
                            ),
                    ),
                    HeicTestData.iinf(
                        listOf(
                            HeicTestData.infe(1, "hvc1", hidden = true),
                            HeicTestData.infe(2, "Exif", hidden = true),
                        ),
                    ),
                    HeicTestData.idat(idatPayload),
                )
            }

        val output = HeifTestSupport.sanitizeBothRoutes(input)

        val outChildren = rawBoxes(output).single { it.type == "meta" }.metaChildren(output)
        val outIdat = outChildren.single { it.type == "idat" }.payload(output)
        assertEquals(16, outIdat.size)
        for (index in 0 until 12) assertEquals(0, outIdat[index].toInt(), "idat byte $index was not zeroed")
        assertArrayEquals(idatPayload.copyOfRange(12, 16), outIdat.copyOfRange(12, 16))
    }

    @Test
    fun `a refused idat overlap leaves the zeroed buffer untouched`() {
        val idatPayload = ByteArray(16) { 0x55 }
        val metaBox =
            IsoBmffBox.read(
                Buffer().write(
                    HeicTestData.meta(
                        listOf(
                            HeicTestData.hdlr(),
                            HeicTestData.iloc(
                                version = 1,
                                entries =
                                    listOf(
                                        TestIlocItem(1, 1, extents = listOf(TestExtent(offset = 4, length = 4))),
                                        TestIlocItem(2, 1, extents = listOf(TestExtent(offset = 0, length = 2))),
                                        TestIlocItem(3, 1, extents = listOf(TestExtent(offset = 5, length = 2))),
                                    ),
                            ),
                            HeicTestData.iinf(
                                listOf(
                                    HeicTestData.infe(1, "hvc1", hidden = true),
                                    HeicTestData.infe(2, "Exif", hidden = true),
                                    HeicTestData.infe(3, "Exif", hidden = true),
                                ),
                            ),
                            HeicTestData.idat(idatPayload),
                        ),
                    ),
                ),
            )
        val parsed = HeifMetaParser.parse(metaBox)
        val metadataIds =
            parsed.iinfEntries
                .map { it.second }
                .filter { it.isMetadata }
                .map { it.itemId }
                .toSet()
        val zeroed = idatPayload.copyOf()

        val failure =
            assertThrows<IsoBmffParseException> {
                HeifMetadataRanges.collect(parsed, metadataIds, zeroed)
            }

        assertTrue(failure.message!!.contains("overlaps"), failure.message)
        assertArrayEquals(idatPayload, zeroed, "no fill may happen before validation refuses the item")
    }

    @Test
    fun `retained construction method 2 is refused`() {
        val input =
            HeifTestSupport.mutatedHeic { children, offset ->
                val entries =
                    listOf(
                        TestIlocItem(
                            1,
                            2,
                            extents =
                                listOf(
                                    TestExtent(
                                        offset = offset,
                                        length = HeifTestSupport.imageBytes.size.toLong(),
                                    ),
                                ),
                        ),
                        TestIlocItem(
                            2,
                            0,
                            extents =
                                listOf(
                                    TestExtent(
                                        offset = offset + HeifTestSupport.imageBytes.size,
                                        length = HeifTestSupport.exifBytes.size.toLong(),
                                    ),
                                ),
                        ),
                    )
                children.withReplaced(1, HeicTestData.iloc(version = 1, entries = entries))
            }

        HeifTestSupport.assertRejectedBothRoutes(input, "construction method")
    }
}
