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
        box("minf", concat(box("nmhd", ByteArray(4)), *stbls))

    private fun trakWith(vararg children: ByteArray): ByteArray =
        box("trak", concat(box("tkhd", ByteArray(20)), *children))

    private fun fileWithTrack(track: ByteArray): ByteArray =
        concat(ftyp(), box("mdat", ByteArray(64)), box("moov", concat(box("mvhd", ByteArray(20)), track)))

    private fun assertRefusedAmbiguous(input: ByteArray) {
        val byStream = assertThrows<IsoBmffParseException> { sanitizeStreaming(input) }
        val bySeekable = assertThrows<IsoBmffParseException> { sanitizeSeekable(input) }
        assertEquals(byStream.message, bySeekable.message)
        assertTrue(byStream.message!!.contains("ambiguous"), byStream.message)
    }

    @Test
    fun `an stsd sample entry declaring largesize is excised like an ordinary-size one on both routes`() {
        val video = ByteArray(32) { (0x20 + it).toByte() }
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

        assertRefusedAmbiguous(fileWithTrack(track))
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

        for (track in tracks) assertRefusedAmbiguous(fileWithTrack(track))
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
            assertRefusedAmbiguous(fileWithTrack(trakWith(mdiaWith("meta", minfWith(stblBox)))))
        }
    }
}
