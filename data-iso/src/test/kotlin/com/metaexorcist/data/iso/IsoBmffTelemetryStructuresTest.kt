package com.metaexorcist.data.iso

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/**
 * TELEM hardening from the CodeRabbit review: extended-size (`size == 1` + `largesize`) sample
 * entries are classified like ordinary ones, and an ambiguous track hierarchy is refused before
 * authorising excision.
 */
class IsoBmffTelemetryStructuresTest {
    private fun stblWithStsd(
        stsdBox: ByteArray,
        sizes: List<Int>,
        stscBox: ByteArray,
        offsetsBox: ByteArray,
    ): ByteArray = box("stbl", concat(stsdBox, stts(sizes.size), stscBox, stsz(sizes), offsetsBox))

    private fun mdiaWith(
        handler: String,
        vararg minfs: ByteArray,
    ): ByteArray = box("mdia", concat(hdlr(handler), *minfs))

    private fun minfWith(vararg stbls: ByteArray): ByteArray =
        box("minf", concat(box("nmhd", ByteArray(4)), localDref(), *stbls))

    private fun trakWith(vararg children: ByteArray): ByteArray =
        box("trak", concat(box("tkhd", ByteArray(20)), *children))

    private fun fileWithTrack(track: ByteArray): ByteArray =
        concat(ftyp(), box("mdat", ByteArray(64)), box("moov", concat(box("mvhd", ByteArray(20)), track)))

    private fun trakWithMinf(
        handler: String,
        minf: ByteArray,
    ): ByteArray = trakWith(box("mdia", concat(hdlr(handler), minf)))

    private fun assertRefused(
        input: ByteArray,
        expected: String,
    ) {
        val byStream = assertThrows<IsoBmffParseException> { sanitizeStreaming(input) }
        val bySeekable = assertThrows<IsoBmffParseException> { sanitizeSeekable(input) }
        assertEquals(byStream.message, bySeekable.message)
        assertTrue(byStream.message!!.contains(expected), byStream.message)
    }

    @Test
    fun `an stsd sample entry declaring largesize is excised like an ordinary-size one on both routes`() {
        val video = avcSample(32)
        val sample = "GPMF-EXT-SECRET!".toByteArray(Charsets.ISO_8859_1)
        val ftypBytes = ftyp()
        val payloadStart = ftypBytes.size + 8
        val videoOffset = payloadStart.toLong()
        val telemetryOffset = (payloadStart + video.size).toLong()
        for (stsdBox in listOf(stsd("gpmd"), stsdExtended("gpmd"))) {
            val videoTrak =
                trak(
                    "vide",
                    stbl("avc1", listOf(video.size), stsc(listOf(Triple(1, 1, 1))), stco(listOf(videoOffset))),
                )
            val telemetryTrak =
                trak(
                    "vide",
                    stblWithStsd(
                        stsdBox,
                        listOf(sample.size),
                        stsc(listOf(Triple(1, 1, 1))),
                        stco(listOf(telemetryOffset)),
                    ),
                )
            val moov = box("moov", concat(box("mvhd", ByteArray(20)), videoTrak, telemetryTrak))
            val input = concat(ftypBytes, box("mdat", concat(video, sample)), moov)

            val streamed = sanitizeStreaming(input)
            val seekable = sanitizeSeekable(input)

            assertArrayEquals(seekable, streamed, "las dos rutas coinciden para stsd de ${stsdBox.size} bytes")
            assertEquals(input.size, streamed.size, "el fichero conserva su longitud")
            assertArrayEquals(
                video,
                streamed.copyOfRange(videoOffset.toInt(), videoOffset.toInt() + video.size),
                "el vídeo queda intacto",
            )
            val at = telemetryOffset.toInt()
            assertTrue(
                streamed.copyOfRange(at, at + sample.size).all { it == 0.toByte() },
                "la muestra de la pista con entrada gpmd queda a ceros",
            )
            assertFalse(containsBytes(streamed, sample), "no queda el marcador de la muestra")
            assertFalse(containsBytes(streamed, "gpmd".toByteArray()), "la entrada gpmd desaparece del moov")
        }
    }

    @Test
    fun `a track with two mdia children is refused by both routes`() {
        val telemetryStbl = stbl("gpmd", listOf(8), stsc(listOf(Triple(1, 1, 1))), stco(listOf(0L)))
        val videoStbl = stbl("avc1", listOf(8), stsc(listOf(Triple(1, 1, 1))), stco(listOf(8L)))
        val track =
            trakWith(
                mdiaWith("meta", minfWith(telemetryStbl)),
                mdiaWith("vide", minfWith(videoStbl)),
            )

        assertRefused(fileWithTrack(track), "ambiguous")
    }

    @Test
    fun `duplicate minf stbl or stsd children are refused by both routes`() {
        val telemetryStbl = stbl("gpmd", listOf(8), stsc(listOf(Triple(1, 1, 1))), stco(listOf(0L)))
        val videoStbl = stbl("avc1", listOf(8), stsc(listOf(Triple(1, 1, 1))), stco(listOf(8L)))
        val twoStsdStbl =
            box(
                "stbl",
                concat(
                    stsd("gpmd"),
                    stsd("avc1"),
                    stts(1),
                    stsc(listOf(Triple(1, 1, 1))),
                    stsz(listOf(8)),
                    stco(listOf(0L)),
                ),
            )
        val tracks =
            listOf(
                trakWith(mdiaWith("meta", minfWith(telemetryStbl), minfWith(videoStbl))),
                trakWith(mdiaWith("meta", minfWith(telemetryStbl, videoStbl))),
                trakWith(mdiaWith("vide", minfWith(twoStsdStbl))),
            )

        for (track in tracks) assertRefused(fileWithTrack(track), "ambiguous")
    }

    @Test
    fun `duplicate and conflicting sample tables are refused by both routes`() {
        val duplicateStco =
            box(
                "stbl",
                concat(
                    stsd("gpmd"),
                    stts(1),
                    stsc(listOf(Triple(1, 1, 1))),
                    stsz(listOf(8)),
                    stco(listOf(0L)),
                    stco(listOf(8L)),
                ),
            )
        val bothSizes =
            box(
                "stbl",
                concat(
                    stsd("gpmd"),
                    stts(1),
                    stsc(listOf(Triple(1, 1, 1))),
                    stsz(listOf(8)),
                    stz2(16, listOf(8)),
                    stco(listOf(0L)),
                ),
            )
        val bothOffsets =
            box(
                "stbl",
                concat(
                    stsd("gpmd"),
                    stts(1),
                    stsc(listOf(Triple(1, 1, 1))),
                    stsz(listOf(8)),
                    stco(listOf(0L)),
                    co64(listOf(8L)),
                ),
            )

        for (stblBox in listOf(duplicateStco, bothSizes, bothOffsets)) {
            assertRefused(fileWithTrack(trakWith(mdiaWith("meta", minfWith(stblBox)))), "ambiguous")
        }
    }

    @Test
    fun `an unused telemetry entry does not erase a track whose active description is video`() {
        val video = avcSample(16)
        val ftypBytes = ftyp()
        val payloadStart = ftypBytes.size + 8
        val stblBox =
            box(
                "stbl",
                concat(
                    stsdEntries(
                        box("avc1", defaultSampleEntryPayload("avc1")),
                        box("gpmd", sampleEntryPayload()),
                    ),
                    stts(1),
                    stsc(listOf(Triple(1, 1, 1))),
                    stsz(listOf(video.size)),
                    stco(listOf(payloadStart.toLong())),
                ),
            )
        val track = trak("vide", stblBox)
        val input = concat(ftypBytes, box("mdat", video), box("moov", concat(box("mvhd", ByteArray(20)), track)))

        val streamed = sanitizeStreaming(input)
        val seekable = sanitizeSeekable(input)

        assertArrayEquals(seekable, streamed)
        assertEquals(input.size, streamed.size)
        assertArrayEquals(video, streamed.copyOfRange(payloadStart, payloadStart + video.size))
        assertTrue(containsBytes(streamed, "avc1".toByteArray()), "la descripción activa de vídeo sigue ahí")
        assertTrue(containsBytes(streamed, "gpmd".toByteArray()), "la entrada no usada no autoriza borrar")
    }

    @Test
    fun `a track with mixed telemetry and non-telemetry active descriptions is refused`() {
        val stblBox =
            box(
                "stbl",
                concat(
                    stsdEntries(box("avc1", defaultSampleEntryPayload("avc1")), box("gpmd", sampleEntryPayload())),
                    stts(2),
                    stsc(listOf(Triple(1, 1, 1), Triple(2, 1, 2))),
                    stsz(listOf(8, 8)),
                    stco(listOf(0L, 8L)),
                ),
            )
        val track = trakWithMinf("vide", minfWith(stblBox))

        assertRefused(fileWithTrack(track), "ambiguous")
    }

    @Test
    fun `a telemetry handler track with an active audiovisual description is refused`() {
        for (entryType in listOf("avc1", "mp4a")) {
            val stblBox =
                box(
                    "stbl",
                    concat(
                        stsdEntries(
                            box(entryType, defaultSampleEntryPayload(entryType)),
                            box("gpmd", sampleEntryPayload()),
                        ),
                        stts(1),
                        stsc(listOf(Triple(1, 1, 1))),
                        stsz(listOf(8)),
                        stco(listOf(0L)),
                    ),
                )

            assertRefused(fileWithTrack(trakWithMinf("meta", minfWith(stblBox))), "audiovisual")
        }
    }

    @Test
    fun `a telemetry track with an external data reference is refused`() {
        val sample = ByteArray(16) { 0x44 }
        val ftypBytes = ftyp()
        val payloadStart = (ftypBytes.size + 8).toLong()
        val externalDinf =
            box(
                "dinf",
                box(
                    "dref",
                    concat(
                        byteArrayOf(0, 0, 0, 0),
                        be32(1),
                        box("url ", concat(be32(0), "https://example.invalid/x".toByteArray())),
                    ),
                ),
            )
        val stblBox = stbl("gpmd", listOf(sample.size), stsc(listOf(Triple(1, 1, 1))), stco(listOf(payloadStart)))
        val externalMinf = box("minf", concat(box("nmhd", ByteArray(4)), externalDinf, stblBox))
        val input =
            concat(
                ftypBytes,
                box("mdat", sample),
                box("moov", concat(box("mvhd", ByteArray(20)), trakWithMinf("meta", externalMinf))),
            )

        assertRefused(input, "external")
    }
}
