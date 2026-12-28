package com.metaexorcist.data.iso

import com.metaexorcist.testing.SyntheticFixtures
import okio.Buffer
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * #111: residual MP4 structures — `hdlr.name`, `free`/`skip`, top-level `ID3`, ICC `colr` in a
 * sample entry, and `text`/`sbtl`/`clcp` tracks.
 */
class IsoBmffResidualStructureTest {
    private fun moovOf(vararg children: ByteArray): IsoBmffBox =
        IsoBmffBox.read(Buffer().write(box("moov", concat(*children))))

    private fun childrenOf(box: IsoBmffBox): List<IsoBmffBox> =
        IsoBmffBoxSequence.readAll(Buffer().write(box.payload))

    private fun findDeep(
        box: IsoBmffBox,
        type: String,
    ): IsoBmffBox? =
        childrenOf(box).firstNotNullOfOrNull { child ->
            when {
                child.type == type -> child
                child.type in IsoBmffTreeReader.CONTAINER_TYPES -> findDeep(child, type)
                else -> null
            }
        }

    private fun visualEntry(
        type: String,
        compressorName: String,
        vararg children: ByteArray,
    ): ByteArray {
        val name = ByteArray(32)
        val text = compressorName.toByteArray(Charsets.ISO_8859_1)
        name[0] = text.size.toByte()
        text.copyInto(name, 1)
        val payload =
            concat(
                ByteArray(6),
                be16(1),
                ByteArray(16),
                be16(160),
                be16(120),
                ByteArray(8),
                ByteArray(4),
                be16(1),
                name,
                be16(24),
                be16(0xFFFF),
                *children,
            )
        return concat(be32((8 + payload.size).toLong()), type.toByteArray(Charsets.ISO_8859_1), payload)
    }

    @Test
    fun `hdlr name is zeroed in place while handler type and payload size survive`() {
        val payload =
            concat(
                byteArrayOf(0, 0, 0, 0, 0, 0, 0, 0),
                "vide".toByteArray(Charsets.ISO_8859_1),
                ByteArray(12),
                "SM-G991B-DEV".toByteArray(Charsets.ISO_8859_1),
                byteArrayOf(0),
            )
        val moov = moovOf(box("mvhd", ByteArray(20)), box("hdlr", payload))

        val result = IsoBmffMoovSanitizer.sanitize(moov)

        val hdlr = requireNotNull(childrenOf(result).singleOrNull { it.type == "hdlr" })
        assertEquals(payload.size, hdlr.payload.size, "hdlr payload length must not change")
        assertArrayEquals(
            "vide".toByteArray(Charsets.ISO_8859_1),
            hdlr.payload.copyOfRange(8, 12),
            "the handler type survives",
        )
        assertTrue(
            hdlr.payload.copyOfRange(24, hdlr.payload.size).all { it == 0.toByte() },
            "the name from offset 24 onward must be zeroed",
        )
        assertFalse(containsBytes(result.payload, "SM-G991B-DEV".toByteArray(Charsets.ISO_8859_1)))
    }

    @Test
    fun `free and skip boxes inside moov keep their type and size with zeroed payload`() {
        val free = box("free", "FREE-SECRET".toByteArray(Charsets.ISO_8859_1))
        val skip = box("skip", "SKIP-SECRET".toByteArray(Charsets.ISO_8859_1))
        val moov = moovOf(box("mvhd", ByteArray(20)), free, skip)

        val result = IsoBmffMoovSanitizer.sanitize(moov)

        val children = childrenOf(result)
        val outFree = children.single { it.type == "free" }
        val outSkip = children.single { it.type == "skip" }
        assertEquals(free.size.toLong(), outFree.size)
        assertEquals(skip.size.toLong(), outSkip.size)
        assertTrue(outFree.payload.all { it == 0.toByte() })
        assertTrue(outSkip.payload.all { it == 0.toByte() })
        assertFalse(containsBytes(result.payload, "FREE-SECRET".toByteArray()))
        assertFalse(containsBytes(result.payload, "SKIP-SECRET".toByteArray()))
    }

    @Test
    fun `top-level free skip and ID3 boxes become same-length zeroed free boxes in both routes`() {
        val input =
            concat(
                ftyp(),
                box("mdat", ByteArray(16) { 0x33 }),
                box("moov", concat(box("mvhd", ByteArray(20)), box("hdlr", ByteArray(24)))),
                box("free", "TOP-FREE-SECRET".toByteArray(Charsets.ISO_8859_1)),
                box("skip", "TOP-SKIP-SECRET".toByteArray(Charsets.ISO_8859_1)),
                box("ID3 ", "TOP-ID3-SECRET".toByteArray(Charsets.ISO_8859_1)),
            )

        val streamed = sanitizeStreaming(input)
        val seekable = sanitizeSeekable(input)

        assertArrayEquals(seekable, streamed, "both routes produce the same bytes")
        assertEquals(input.size, streamed.size, "the file length must not change")
        assertFalse(containsBytes(streamed, "TOP-FREE-SECRET".toByteArray()))
        assertFalse(containsBytes(streamed, "TOP-SKIP-SECRET".toByteArray()))
        assertFalse(containsBytes(streamed, "TOP-ID3-SECRET".toByteArray()))
        val types = rawBoxes(streamed).map { it.type }
        assertEquals(6, types.size, "no box may be dropped or added")
        assertEquals(listOf("ftyp", "mdat", "moov", "free", "free", "free"), types)
    }

    @Test
    fun `ICC colr in a visual sample entry becomes a same-size zeroed free while nclx stays`() {
        val iccPayload =
            concat(
                "prof".toByteArray(Charsets.ISO_8859_1),
                "ICC-PROFILE-SECRET".toByteArray(Charsets.ISO_8859_1),
                ByteArray(16),
            )
        val iccColr = box("colr", iccPayload)
        val encoder = box("avcC", ByteArray(8) { 0x1F })
        val entryIcc = visualEntry("avc1", "Lavc libx264", iccColr, encoder)
        val nclxPayload =
            concat(
                "nclx".toByteArray(Charsets.ISO_8859_1),
                byteArrayOf(0, 1, 0, 1, 0, 1, 0),
            )
        val nclxColr = box("colr", nclxPayload)
        val entryNclx = visualEntry("avc1", "Lavc libx264", nclxColr)
        val stsd =
            box(
                "stsd",
                concat(
                    ByteArray(4),
                    be32(2),
                    entryIcc,
                    entryNclx,
                ),
            )
        val moov =
            moovOf(
                box("mvhd", ByteArray(20)),
                box("trak", box("mdia", box("minf", box("stbl", stsd)))),
            )

        val result = IsoBmffMoovSanitizer.sanitize(moov)

        assertEquals(moov.size, result.size, "the stsd surgery must be length-preserving")
        val outStsd = requireNotNull(findDeep(result, "stsd"))
        val entries = rawBoxes(outStsd.payload, 8, outStsd.payload.size)
        assertEquals(2, entries.size)
        assertEquals("avc1", entries[0].type)
        assertEquals(entryIcc.size, entries[0].size)
        val outEntry = entries[0].payload(outStsd.payload).copyOf()
        val children = rawBoxes(outEntry, 78, outEntry.size)
        val outColr = children.first()
        assertEquals("free", outColr.type, "the ICC colr becomes a free box")
        assertEquals(iccColr.size, outColr.size, "the ICC colr is replaced by a same-size free")
        assertTrue(
            outEntry.copyOfRange(outColr.payloadStart, outColr.payloadEnd).all { it == 0.toByte() },
            "the ICC bytes are zeroed",
        )
        assertTrue(children.any { it.type == "avcC" }, "other sample entry children stay")
        assertNclxKept(entries[1].payload(outStsd.payload), nclxPayload)
        assertFalse(containsBytes(result.payload, "ICC-PROFILE-SECRET".toByteArray()))
        assertTrue(containsBytes(result.payload, encoder), "other sample entry children stay")
        assertTrue(containsBytes(result.payload, nclxColr), "nclx colr is preserved byte for byte")
    }

    @Test
    fun `free and skip inside a visual sample entry are zeroed in place`() {
        val free = box("free", "ENTRY-FREE-SECRET".toByteArray(Charsets.ISO_8859_1))
        val skip = box("skip", "ENTRY-SKIP-SECRET".toByteArray(Charsets.ISO_8859_1))
        val stsd = box("stsd", concat(ByteArray(4), be32(1), visualEntry("avc1", "Lavc", free, skip)))
        val moov =
            moovOf(
                box("mvhd", ByteArray(20)),
                box("trak", box("mdia", box("minf", box("stbl", stsd)))),
            )

        val result = IsoBmffMoovSanitizer.sanitize(moov)

        assertEquals(moov.size, result.size)
        val outStsd = requireNotNull(findDeep(result, "stsd"))
        val outEntry = rawBoxes(outStsd.payload, 8, outStsd.payload.size).single().payload(outStsd.payload)
        val children = rawBoxes(outEntry, 78, outEntry.size)
        assertEquals(listOf("free", "skip"), children.map { it.type })
        children.forEach { child -> assertTrue(child.payload(outEntry).all { it == 0.toByte() }) }
        assertFalse(containsBytes(result.payload, "ENTRY-FREE-SECRET".toByteArray()))
        assertFalse(containsBytes(result.payload, "ENTRY-SKIP-SECRET".toByteArray()))
    }

    private fun assertNclxKept(
        secondEntry: ByteArray,
        nclxPayload: ByteArray,
    ) {
        val secondChildren = rawBoxes(secondEntry, 78, secondEntry.size)
        assertEquals("colr", secondChildren.single().type)
        assertArrayEquals(
            nclxPayload,
            secondChildren.single().payload(secondEntry),
            "nclx colr is preserved byte for byte",
        )
    }

    @Test
    fun `text sbtl and clcp tracks are kept with their samples untouched`() {
        val subtitle = "SUBTITLE-CONTENT".toByteArray(Charsets.ISO_8859_1)
        val ftypBytes = ftyp()
        val payloadStart = (ftypBytes.size + 8).toLong()
        val subtitleTrak =
            trak(
                "sbtl",
                stbl("tx3g", listOf(subtitle.size), stsc(listOf(Triple(1, 1, 1))), stco(listOf(payloadStart))),
            )
        val moovBytes = box("moov", concat(box("mvhd", ByteArray(20)), subtitleTrak))
        val input = concat(ftypBytes, box("mdat", subtitle), moovBytes)

        for (handler in listOf("text", "sbtl", "clcp")) {
            val track =
                IsoBmffBox.read(
                    Buffer().write(
                        trak(
                            handler,
                            stbl(
                                "tx3g",
                                listOf(subtitle.size),
                                stsc(listOf(Triple(1, 1, 1))),
                                stco(listOf(payloadStart)),
                            ),
                        ),
                    ),
                )
            assertFalse(IsoBmffTelemetry.isTelemetryTrack(track), "$handler is user-facing subtitle content")
        }

        val streamed = sanitizeStreaming(input)
        val seekable = sanitizeSeekable(input)

        assertArrayEquals(seekable, streamed)
        assertEquals(input.size, streamed.size)
        assertTrue(containsBytes(streamed, subtitle), "subtitle sample bytes must survive")
        assertTrue(containsBytes(streamed, "sbtl".toByteArray()), "the sbtl handler must stay")
    }

    @Test
    fun `the residual-structure fixture loses every secret while the mdat payload stays identical`() {
        val input = SyntheticFixtures.bytes("residual-structure.mp4")
        val inMdat = rawBoxes(input).single { it.type == "mdat" }
        val inPayload = inMdat.payload(input)
        val markers =
            listOf(
                "SM-G991B-DEV",
                "ICC-PROFILE-SECRET",
                "DASH-FREE-SECRET",
                "DASH-SKIP-SECRET",
                "TOP-FREE-SECRET",
                "TOP-SKIP-SECRET",
                "TOP-ID3-SECRET",
            )
        markers.forEach { marker ->
            assertTrue(containsBytes(input, marker.toByteArray()), "$marker must be in the fixture")
        }

        val streamed = sanitizeStreaming(input)
        val seekable = sanitizeSeekable(input)

        assertArrayEquals(seekable, streamed)
        assertEquals(input.size, streamed.size)
        markers.forEach { marker -> assertFalse(containsBytes(streamed, marker.toByteArray()), "$marker survived") }
        val outMdat = rawBoxes(streamed).single { it.type == "mdat" }
        assertArrayEquals(inPayload, outMdat.payload(streamed), "the encoded media must be byte-identical")
    }

    @Test
    fun `subtitle fixtures keep the subtitle track and blank the handler description`() {
        for ((name, marker) in subtitleFixtures()) {
            val input = SyntheticFixtures.bytes(name)
            assertTrue(containsBytes(input, "SubtitleHandler".toByteArray()), "$name must carry the handler name")

            val streamed = sanitizeStreaming(input)
            val seekable = sanitizeSeekable(input)

            assertArrayEquals(seekable, streamed, "$name: both routes agree")
            assertEquals(input.size, streamed.size, "$name: size preserved")
            assertFalse(containsBytes(streamed, "SubtitleHandler".toByteArray()), "$name: handler name removed")
            assertTrue(containsBytes(streamed, marker.toByteArray()), "$name: handler type preserved")
            assertTrue(containsBytes(streamed, "Fixture subtitle".toByteArray()), "$name: subtitle text preserved")
        }
    }

    private fun subtitleFixtures(): List<Pair<String, String>> =
        listOf(
            "subtitle-sbtl.mp4" to "sbtl",
            "subtitle-text.mp4" to "text",
            "subtitle-clcp.mp4" to "clcp",
        )
}
