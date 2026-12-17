package com.metaexorcist.data.iso

import org.junit.jupiter.api.Test

/** ISO-1.7 rejections: every malformed or ambiguous HEIC is refused by both reading routes. */
class IsoHeifMalformedTest {
    private fun assertCases(cases: List<Triple<String, ByteArray, String>>) {
        cases.forEach { (label, bytes, fragment) ->
            try {
                HeifTestSupport.assertRejectedBothRoutes(bytes, fragment)
            } catch (failure: AssertionError) {
                throw AssertionError("$label: ${failure.message}", failure)
            }
        }
    }

    private fun infes(): List<ByteArray> =
        listOf(HeicTestData.infe(1, "hvc1", hidden = true), HeicTestData.infe(2, "Exif", hidden = true))

    private fun ilocEntries(
        imageOffset: Long,
        metadataOffset: Long,
        metadataLength: Long = HeifTestSupport.exifBytes.size.toLong(),
        metadataMethod: Int = 0,
    ): List<TestIlocItem> =
        listOf(
            TestIlocItem(
                1,
                0,
                extents = listOf(TestExtent(offset = imageOffset, length = HeifTestSupport.imageBytes.size.toLong())),
            ),
            TestIlocItem(
                2,
                metadataMethod,
                extents = listOf(TestExtent(offset = metadataOffset, length = metadataLength)),
            ),
        )

    @Test
    fun `an oversized meta payload is refused by both routes before it is read`() {
        val declared = MAX_IN_MEMORY_BOX_BYTES + IsoBmffBox.HEADER_SIZE + 8
        val oversizedMeta =
            HeicTestData.concat(
                HeicTestData.ftyp(),
                okio.Buffer()
                    .writeInt(declared.toInt())
                    .write("meta".toByteArray(Charsets.ISO_8859_1))
                    .readByteArray(),
            )

        HeifTestSupport.assertRejectedBothRoutes(oversizedMeta, "more than any reader holds")
    }

    @Test
    fun `missing or duplicated meta hdlr is refused`() {
        val missingMeta =
            HeicTestData.concat(
                HeicTestData.ftyp(),
                HeicTestData.mdat(HeicTestData.concat(HeifTestSupport.imageBytes, HeifTestSupport.exifBytes)),
            )
        val shortMeta =
            HeicTestData.concat(
                HeicTestData.ftyp(),
                HeicTestData.box("meta", byteArrayOf(0, 0, 0)),
                HeicTestData.mdat(HeicTestData.concat(HeifTestSupport.imageBytes, HeifTestSupport.exifBytes)),
            )
        val cases =
            listOf(
                Triple("missing meta", missingMeta, "no top-level 'meta'"),
                Triple("meta shorter than FullBox", shortMeta, "'meta'"),
                Triple(
                    "duplicate meta",
                    HeifTestSupport.metaThenMdat(metaCount = 2) { offset -> HeifTestSupport.validChildren(offset) },
                    "more than one top-level 'meta'",
                ),
                Triple(
                    "missing hdlr",
                    HeifTestSupport.mutatedHeic { children, _ -> children.drop(1) },
                    "exactly one 'hdlr'",
                ),
                Triple(
                    "duplicate hdlr",
                    HeifTestSupport.mutatedHeic { children, _ -> children + HeicTestData.hdlr() },
                    "exactly one 'hdlr'",
                ),
                Triple(
                    "non-pict hdlr",
                    HeifTestSupport.mutatedHeic { children, _ -> children.withReplaced(0, HeicTestData.hdlr("vide")) },
                    "'pict'",
                ),
            )
        assertCases(cases)
    }

    @Test
    fun `missing or duplicated iinf iloc idat iref children are refused`() {
        val cases =
            listOf(
                Triple(
                    "missing iinf",
                    HeifTestSupport.mutatedHeic { children, _ ->
                        children.filterIndexed { index, _ -> index != 2 }
                    },
                    "exactly one 'iinf'",
                ),
                Triple(
                    "duplicate iinf",
                    HeifTestSupport.mutatedHeic { children, _ -> children + children[2] },
                    "exactly one 'iinf'",
                ),
                Triple(
                    "missing iloc",
                    HeifTestSupport.mutatedHeic { children, _ ->
                        children.filterIndexed { index, _ -> index != 1 }
                    },
                    "exactly one 'iloc'",
                ),
                Triple(
                    "duplicate iloc",
                    HeifTestSupport.mutatedHeic { children, _ -> children + children[1] },
                    "exactly one 'iloc'",
                ),
                Triple(
                    "duplicate idat",
                    HeifTestSupport.mutatedHeic { children, _ ->
                        children + HeicTestData.idat(ByteArray(4)) + HeicTestData.idat(ByteArray(4))
                    },
                    "more than one 'idat'",
                ),
                Triple(
                    "duplicate iref",
                    HeifTestSupport.mutatedHeic { children, _ -> children + children[3] },
                    "more than one 'iref'",
                ),
            )
        assertCases(cases)
    }

    @Test
    fun `malformed iinf and infe entries are refused`() {
        val cases =
            listOf(
                Triple(
                    "iinf count mismatch",
                    HeifTestSupport.mutatedHeic { children, _ ->
                        children.withReplaced(2, HeicTestData.iinf(infes(), declaredCount = 3))
                    },
                    "infe",
                ),
                Triple(
                    "unsupported iinf version",
                    HeifTestSupport.mutatedHeic { children, _ ->
                        children.withReplaced(2, HeicTestData.fullBox("iinf", 2, 0, ByteArray(0)))
                    },
                    "iinf",
                ),
                Triple(
                    "unsupported infe version",
                    HeifTestSupport.mutatedHeic { children, _ ->
                        val entries =
                            listOf(
                                HeicTestData.infe(1, "hvc1", version = 1),
                                HeicTestData.infe(2, "Exif"),
                            )
                        children.withReplaced(2, HeicTestData.iinf(entries))
                    },
                    "infe",
                ),
                Triple(
                    "truncated infe",
                    HeifTestSupport.mutatedHeic { children, _ ->
                        val entries = listOf(HeicTestData.box("infe", byteArrayOf(2, 0, 0, 0, 0)))
                        children.withReplaced(2, HeicTestData.iinf(entries))
                    },
                    "infe",
                ),
            )
        assertCases(cases)
    }

    @Test
    fun `malformed iloc version and truncation are refused`() {
        val cases =
            listOf(
                Triple(
                    "unsupported iloc version",
                    HeifTestSupport.mutatedHeic { children, offset ->
                        val entries = ilocEntries(offset, offset + HeifTestSupport.imageBytes.size)
                        children.withReplaced(1, HeicTestData.iloc(TestIlocLayout(version = 3), entries))
                    },
                    "iloc",
                ),
                Triple(
                    "truncated iloc",
                    HeifTestSupport.mutatedHeic { children, _ ->
                        children.withReplaced(1, HeicTestData.box("iloc", byteArrayOf(0, 0, 0, 0, 0x44, 0x00, 0, 1)))
                    },
                    "iloc",
                ),
            )
        assertCases(cases)
    }

    @Test
    fun `iloc items inconsistent with iinf are refused`() {
        val cases =
            listOf(
                Triple(
                    "iloc item absent from iinf",
                    HeifTestSupport.mutatedHeic { children, offset ->
                        val entries =
                            listOf(
                                TestIlocItem(1, 0, extents = listOf(TestExtent(offset = offset, length = 4))),
                                TestIlocItem(3, 0, extents = listOf(TestExtent(offset = offset, length = 4))),
                            )
                        children
                            .withReplaced(1, HeicTestData.iloc(version = 0, entries = entries))
                            .withReplaced(2, HeicTestData.iinf(listOf(HeicTestData.infe(1, "hvc1"))))
                    },
                    "absent from 'iinf'",
                ),
                Triple(
                    "metadata item missing from iloc",
                    HeifTestSupport.mutatedHeic { children, offset ->
                        val entries =
                            listOf(
                                TestIlocItem(1, 0, extents = listOf(TestExtent(offset = offset, length = 4))),
                            )
                        children.withReplaced(1, HeicTestData.iloc(version = 0, entries = entries))
                    },
                    "has no 'iloc' entry",
                ),
            )
        assertCases(cases)
    }

    @Test
    fun `unsupported metadata construction method is refused`() {
        val cases =
            listOf(
                Triple(
                    "unsupported construction method",
                    HeifTestSupport.mutatedHeic { children, offset ->
                        val entries =
                            ilocEntries(
                                imageOffset = offset,
                                metadataOffset = offset + HeifTestSupport.imageBytes.size,
                                metadataMethod = 2,
                            )
                        children.withReplaced(1, HeicTestData.iloc(version = 1, entries = entries))
                    },
                    "construction method",
                ),
            )
        assertCases(cases)
    }

    @Test
    fun `metadata extents outside their data box are refused`() {
        val cases =
            listOf(
                Triple(
                    "metadata extent outside mdat",
                    HeifTestSupport.mutatedHeic { children, offset ->
                        val entries = ilocEntries(offset, 0)
                        children.withReplaced(1, HeicTestData.iloc(version = 0, entries = entries))
                    },
                    "outside every 'mdat'",
                ),
                Triple(
                    "metadata extent crosses mdat end",
                    HeifTestSupport.mutatedHeic { children, offset ->
                        val end = offset + HeifTestSupport.imageBytes.size + HeifTestSupport.exifBytes.size
                        val entries = ilocEntries(offset, end - 1, metadataLength = 2)
                        children.withReplaced(1, HeicTestData.iloc(version = 0, entries = entries))
                    },
                    "outside every 'mdat'",
                ),
                Triple(
                    "method 1 without idat",
                    HeifTestSupport.mutatedHeic { children, offset ->
                        val entries = ilocEntries(offset, 0, metadataMethod = 1)
                        children.withReplaced(1, HeicTestData.iloc(version = 1, entries = entries))
                    },
                    "'idat'",
                ),
                Triple(
                    "method 1 extent outside idat",
                    HeifTestSupport.mutatedHeic { children, offset ->
                        val entries = ilocEntries(offset, 0, metadataMethod = 1)
                        children
                            .withReplaced(1, HeicTestData.iloc(version = 1, entries = entries))
                            .plus(HeicTestData.idat(ByteArray(4)))
                    },
                    "'idat'",
                ),
            )
        assertCases(cases)
    }

    @Test
    fun `malformed iref references are refused`() {
        val truncatedRef = HeicTestData.box("cdsc", byteArrayOf(0, 2, 0, 2, 0, 1))
        val cases =
            listOf(
                Triple(
                    "malformed iref reference",
                    HeifTestSupport.mutatedHeic { children, _ ->
                        children.withReplaced(3, HeicTestData.fullBox("iref", 0, 0, truncatedRef))
                    },
                    "iref",
                ),
                Triple(
                    "unsupported iref version",
                    HeifTestSupport.mutatedHeic { children, _ ->
                        children.withReplaced(3, HeicTestData.fullBox("iref", 2, 0, ByteArray(0)))
                    },
                    "iref",
                ),
            )
        assertCases(cases)
    }
}
