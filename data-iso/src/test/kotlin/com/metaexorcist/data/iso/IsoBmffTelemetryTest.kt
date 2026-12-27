package com.metaexorcist.data.iso

import com.metaexorcist.testing.SyntheticFixtures
import okio.Buffer
import okio.buffer
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/**
 * TELEM: telemetry tracks are identified, their `trak` is replaced by zeroed `free` of the same
 * size, and the bytes their samples occupy in `mdat` are zeroed while video and audio stay intact.
 */
class IsoBmffTelemetryTest {
    @Test
    fun `replaces a telemetry trak with a zeroed free box of the same size and reports sample ranges`() {
        val sourceEntry = "gpmd"
        val telemetry =
            trak(
                handler = "meta",
                stbl =
                    stbl(
                        entryType = sourceEntry,
                        sizes = listOf(16, 16),
                        stscBox = stsc(listOf(Triple(1, 2, 1))),
                        offsetsBox = stco(listOf(1000L)),
                    ),
            )
        val video =
            trak(
                handler = "vide",
                stbl =
                    stbl(
                        entryType = "avc1",
                        sizes = listOf(64),
                        stscBox = stsc(listOf(Triple(1, 1, 1))),
                        offsetsBox = stco(listOf(100L)),
                    ),
            )
        val originalMoov = moov(box("moov", concat(box("mvhd", ByteArray(20)), telemetry, video)))

        val result = IsoBmffMoovSanitizer.sanitizeWithTelemetry(originalMoov)
        val children = IsoBmffBoxSequence.readAll(Buffer().write(result.moov.payload))

        assertEquals(3, children.size, "el moov conserva mvhd + telemetría reemplazada + vídeo")
        val replaced = children[1]
        assertEquals("free", replaced.type)
        assertEquals(telemetry.size.toLong(), replaced.size, "el free ocupa el mismo tamaño que el trak")
        assertTrue(replaced.payload.all { it == 0.toByte() }, "el payload del trak antiguo queda a ceros")
        assertEquals("trak", children[2].type, "la pista de vídeo sigue siendo trak")
        assertEquals(
            listOf(SampleRange(1000, 1032)),
            result.telemetryRanges,
            "las dos muestras contiguas de 16 bytes se localizan con stsc/stco/stsz",
        )
        assertTrue(containsBytes(telemetry, "gpmd".toByteArray()), "prueba de control: el trak original lo tiene")
        val standalone = IsoBmffBoxSequence.readAll(Buffer().write(IsoBmffMoovSanitizer.sanitize(originalMoov).payload))
        assertEquals(
            "trak",
            standalone[1].type,
            "el sanitize público de un moov suelto no oculta la pista sin poder vaciar sus muestras",
        )
    }

    @Test
    fun `detects telemetry by handler meta or subt and by sample entry gpmd djmd or mett`() {
        assertTrue(IsoBmffTelemetry.isTelemetryTrack(sampleTrak("meta", "fdsc")))
        assertTrue(IsoBmffTelemetry.isTelemetryTrack(sampleTrak("subt", "tx3g")))
        assertTrue(IsoBmffTelemetry.isTelemetryTrack(sampleTrak("vide", "djmd")))
        assertTrue(IsoBmffTelemetry.isTelemetryTrack(sampleTrak("soun", "mett")))
        assertTrue(IsoBmffTelemetry.isTelemetryTrack(sampleTrak("vide", "gpmd")))
        assertFalse(IsoBmffTelemetry.isTelemetryTrack(sampleTrak("vide", "avc1")))
        assertFalse(IsoBmffTelemetry.isTelemetryTrack(sampleTrak("soun", "mp4a")))
    }

    @Test
    fun `detects rtmd and camm by handler and by sample entry, and refuses an unknown handler`() {
        assertTrue(IsoBmffTelemetry.isTelemetryTrack(sampleTrak("rtmd", "rtmd")))
        assertTrue(IsoBmffTelemetry.isTelemetryTrack(sampleTrak("camm", "camm")))
        assertTrue(IsoBmffTelemetry.isTelemetryTrack(sampleTrak("vide", "rtmd")))
        assertTrue(IsoBmffTelemetry.isTelemetryTrack(sampleTrak("vide", "camm")))
        assertThrows<IsoBmffParseException> {
            IsoBmffTelemetry.isTelemetryTrack(sampleTrak("unkn", "unkn"))
        }
        listOf(
            "vide" to "avc1",
            "soun" to "mp4a",
            "text" to "tx3g",
            "sbtl" to "tx3g",
            "clcp" to "c608",
            "pict" to "pict",
        ).forEach { (handler, entry) ->
            assertFalse(
                IsoBmffTelemetry.isTelemetryTrack(sampleTrak(handler, entry)),
                "$handler/$entry must stay a retained track",
            )
        }
    }

    @Test
    fun `rtmd and camm fixtures lose their track and samples on both routes`() {
        listOf(
            Triple("telemetry-rtmd.mp4", "SONY-RTMD-GPS-SECRET!", "rtmd"),
            Triple("telemetry-camm.mp4", "INSTA360-CAMM-GPS-SECRET!", "camm"),
        ).forEach { (name, secret, fourcc) ->
            val input = SyntheticFixtures.bytes(name)
            val streaming =
                Buffer().apply { IsoBmffFileSanitizer.sanitize(Buffer().write(input), this) }.readByteArray()
            val seekable =
                Buffer().apply { IsoBmffFileSanitizer.sanitizeSeekable(BytesInput(input), this) }.readByteArray()

            assertArrayEquals(seekable, streaming, "$name: both routes agree")
            assertEquals(input.size, streaming.size, "$name: same length")
            assertFalse(containsBytes(streaming, secret.toByteArray()), "$name: telemetry samples zeroed")
            assertFalse(containsBytes(streaming, fourcc.toByteArray()), "$name: track gone from moov")
        }
    }

    private fun sampleTrak(
        handler: String,
        entryType: String,
    ): IsoBmffBox =
        IsoBmffBox.read(
            Buffer().write(
                trak(
                    handler,
                    stbl(
                        entryType,
                        listOf(8),
                        stsc(listOf(Triple(1, 1, 1))),
                        stco(listOf(100L)),
                    ),
                ),
            ),
        )

    @Test
    fun `computes ranges across co64 chunks and stz2`() {
        val first = 4_294_967_296L
        val second = 4_294_967_350L
        val telemetry =
            IsoBmffBox.read(
                Buffer().write(
                    trak(
                        handler = "meta",
                        stbl =
                            stbl(
                                entryType = "gpmd",
                                sizes = listOf(10, 20, 30),
                                stscBox = stsc(listOf(Triple(1, 2, 1), Triple(2, 1, 1))),
                                offsetsBox = co64(listOf(first, second)),
                                compact = true,
                            ),
                    ),
                ),
            )

        val ranges = IsoBmffTelemetry.sampleRanges(telemetry)

        assertEquals(
            listOf(
                SampleRange(first, first + 30),
                SampleRange(second, second + 30),
            ),
            ranges,
        )
    }

    @Test
    fun `streaming and seekable zero only the telemetry samples and keep video bytes and size`() {
        val video = ByteArray(64) { (0x40 + it).toByte() }
        val sample1 = "GPMF-GPS-SECRET!".toByteArray(Charsets.ISO_8859_1)
        val sample2 = "GPS5-LAT-SECRET!".toByteArray(Charsets.ISO_8859_1)
        assertEquals(16, sample1.size)
        assertEquals(16, sample2.size)
        val payload = concat(video, sample1, sample2)
        val ftypBytes = ftyp()
        val mdatStart = ftypBytes.size
        val payloadStart = mdatStart + 8
        val videoOffset = payloadStart.toLong()
        val telemetryOffset = (payloadStart + video.size).toLong()
        val videoTrak =
            trak(
                "vide",
                stbl("avc1", listOf(video.size), stsc(listOf(Triple(1, 1, 1))), stco(listOf(videoOffset))),
            )
        val telemetryTrak =
            trak(
                "meta",
                stbl(
                    "gpmd",
                    listOf(sample1.size, sample2.size),
                    stsc(listOf(Triple(1, 2, 1))),
                    stco(listOf(telemetryOffset)),
                ),
            )
        val moovBytes = box("moov", concat(box("mvhd", ByteArray(20)), videoTrak, telemetryTrak))
        val input = concat(ftypBytes, box("mdat", payload), moovBytes)

        val streamed = sanitizeStreaming(input)
        val seekable = sanitizeSeekable(input)

        assertArrayEquals(seekable, streamed, "las dos rutas deben dar los mismos bytes")
        assertEquals(input.size, streamed.size, "el fichero conserva su longitud")
        assertArrayEquals(video, streamed.copyOfRange(videoOffset.toInt(), videoOffset.toInt() + video.size))
        val telemetryAt = telemetryOffset.toInt()
        assertTrue(
            streamed.copyOfRange(telemetryAt, telemetryAt + 32).all { it == 0.toByte() },
            "las muestras de la pista de telemetría quedan a ceros",
        )
        assertFalse(containsBytes(streamed, "GPMF-GPS-SECRET!".toByteArray()), "no queda el marcador GPMF")
        assertFalse(containsBytes(streamed, "GPS5-LAT-SECRET!".toByteArray()), "no queda el marcador GPS5")
        assertFalse(containsBytes(streamed, "gpmd".toByteArray()), "la pista gpmd desaparece del moov")
        assertFalse(containsBytes(streamed, "GPMF".toByteArray()), "el nombre de la pista también")
    }

    @Test
    fun `moov before mdat gives the same bytes and zeroes telemetry samples`() {
        val video = ByteArray(48) { (0x70 + it).toByte() }
        val telemetrySample = "TELEMETRY-SECRET".toByteArray(Charsets.ISO_8859_1)
        val ftypBytes = ftyp()
        val videoTrak =
            trak(
                "vide",
                stbl("avc1", listOf(video.size), stsc(listOf(Triple(1, 1, 1))), stco(listOf(0L))),
            )
        val telemetryTrak =
            trak(
                "meta",
                stbl(
                    "gpmd",
                    listOf(telemetrySample.size),
                    stsc(listOf(Triple(1, 1, 1))),
                    stco(listOf(0L)),
                ),
            )
        val placeholderMoov = box("moov", concat(box("mvhd", ByteArray(20)), videoTrak, telemetryTrak))
        val mdatPayloadStart = ftypBytes.size + placeholderMoov.size + 8
        val videoOffset = mdatPayloadStart.toLong()
        val telemetryOffset = (mdatPayloadStart + video.size).toLong()
        val moovBytes =
            box(
                "moov",
                concat(
                    box("mvhd", ByteArray(20)),
                    trak(
                        "vide",
                        stbl("avc1", listOf(video.size), stsc(listOf(Triple(1, 1, 1))), stco(listOf(videoOffset))),
                    ),
                    trak(
                        "meta",
                        stbl(
                            "gpmd",
                            listOf(telemetrySample.size),
                            stsc(listOf(Triple(1, 1, 1))),
                            stco(listOf(telemetryOffset)),
                        ),
                    ),
                ),
            )
        assertEquals(placeholderMoov.size, moovBytes.size)
        val input = concat(ftypBytes, moovBytes, box("mdat", concat(video, telemetrySample)))

        val streamed = sanitizeStreaming(input)
        val seekable = sanitizeSeekable(input)

        assertArrayEquals(seekable, streamed)
        assertEquals(input.size, streamed.size)
        assertArrayEquals(video, streamed.copyOfRange(videoOffset.toInt(), videoOffset.toInt() + video.size))
        val at = telemetryOffset.toInt()
        assertTrue(streamed.copyOfRange(at, at + telemetrySample.size).all { it == 0.toByte() })
        assertFalse(containsBytes(streamed, "TELEMETRY-SECRET".toByteArray()))
    }

    @Test
    fun `the telemetry-gpmd fixture loses its track and zeroes its samples leaving the video untouched`() {
        val input = SyntheticFixtures.bytes("telemetry-gpmd.mp4")
        val marker1 = "GPMF-GPS-SECRET!".toByteArray(Charsets.ISO_8859_1)
        val marker2 = "GPS5-LAT-SECRET!".toByteArray(Charsets.ISO_8859_1)
        val at1 = indexOf(input, marker1)
        val at2 = indexOf(input, marker2)
        assertTrue(at1 >= 0 && at2 >= 0, "la fixture debe tener muestras de telemetría")
        assertEquals(at1 + marker1.size, at2, "las muestras de la fixture son contiguas")
        val sampleStart = minOf(at1, at2)

        val streamed = sanitizeStreaming(input)
        val seekable = sanitizeSeekable(input)

        assertArrayEquals(seekable, streamed, "las dos rutas dan los mismos bytes en un fichero real")
        assertEquals(input.size, streamed.size, "la fixture conserva su tamaño")
        assertArrayEquals(
            input.copyOfRange(0, sampleStart),
            streamed.copyOfRange(0, sampleStart),
            "el vídeo y la cabecera de mdat anteriores a la telemetría no cambian",
        )
        assertTrue(
            streamed.copyOfRange(sampleStart, sampleStart + marker1.size + marker2.size)
                .all { it == 0.toByte() },
            "las dos muestras de telemetría quedan a ceros",
        )
        assertFalse(containsBytes(streamed, marker1), "no queda la muestra GPMF")
        assertFalse(containsBytes(streamed, marker2), "no queda la muestra GPS5")
        assertFalse(containsBytes(streamed, "gpmd".toByteArray()), "la pista gpmd desaparece del moov")
        assertFalse(containsBytes(streamed, "MetaExorcist telemetry".toByteArray()), "el nombre también")
    }

    @Test
    fun `a telemetry range outside mdat is refused by both routes with the same message`() {
        val video = ByteArray(16) { 0x11 }
        val ftypBytes = ftyp()
        val mdatStart = ftypBytes.size
        val payloadStart = (mdatStart + 8).toLong()
        val videoTrak =
            trak(
                "vide",
                stbl("avc1", listOf(video.size), stsc(listOf(Triple(1, 1, 1))), stco(listOf(payloadStart))),
            )
        val badTelemetry =
            trak(
                "meta",
                stbl(
                    "gpmd",
                    listOf(8),
                    stsc(listOf(Triple(1, 1, 1))),
                    stco(listOf(payloadStart + 10_000)),
                ),
            )
        val moovBytes = box("moov", concat(box("mvhd", ByteArray(20)), videoTrak, badTelemetry))
        val input = concat(ftypBytes, box("mdat", video), moovBytes)

        val byStream = assertThrows<IsoBmffParseException> { sanitizeStreaming(input) }
        val bySeekable = assertThrows<IsoBmffParseException> { sanitizeSeekable(input) }

        assertEquals(byStream.message, bySeekable.message)
        assertTrue(byStream.message!!.contains("mdat"), byStream.message)
    }

    @Test
    fun `a telemetry sample table that does not cover its samples is refused`() {
        val ftypBytes = ftyp()
        val mdatPayload = ByteArray(64) { 0x22 }
        val payloadStart = (ftypBytes.size + 8).toLong()
        val badTelemetry =
            trak(
                "meta",
                stbl(
                    "gpmd",
                    listOf(8, 8, 8),
                    stsc(listOf(Triple(1, 1, 1))),
                    stco(listOf(payloadStart)),
                ),
            )
        val moovBytes = box("moov", concat(box("mvhd", ByteArray(20)), badTelemetry))
        val input = concat(ftypBytes, box("mdat", mdatPayload), moovBytes)

        val byStream = assertThrows<IsoBmffParseException> { sanitizeStreaming(input) }
        val bySeekable = assertThrows<IsoBmffParseException> { sanitizeSeekable(input) }

        assertEquals(byStream.message, bySeekable.message)
    }

    @Test
    fun `a telemetry track with chunk offsets but no stsz or stz2 is refused, not declared clean`() {
        val video = ByteArray(16) { 0x5A }
        val secret = "TELEMETRY-SECRET-0123".toByteArray(Charsets.ISO_8859_1)
        val ftypBytes = ftyp()
        val payloadStart = (ftypBytes.size + 8).toLong()
        val videoTrak =
            trak("vide", stbl("avc1", listOf(16), stsc(listOf(Triple(1, 1, 1))), stco(listOf(payloadStart))))
        val telemetryStbl =
            box(
                "stbl",
                concat(
                    stsd("gpmd"),
                    stts(1),
                    stsc(listOf(Triple(1, 1, 1))),
                    stco(listOf(payloadStart + 16)),
                ),
            )
        val moovBytes = box("moov", concat(box("mvhd", ByteArray(20)), videoTrak, trak("meta", telemetryStbl)))
        val input = concat(ftypBytes, box("mdat", concat(video, secret)), moovBytes)

        val byStream = assertThrows<IsoBmffParseException> { sanitizeStreaming(input) }
        val bySeekable = assertThrows<IsoBmffParseException> { sanitizeSeekable(input) }

        assertEquals(byStream.message, bySeekable.message)
        assertTrue(byStream.message!!.contains("stsz"), byStream.message)
    }

    @Test
    fun `a constant stsz with an absurd sample count is refused as a parse error, never OutOfMemoryError`() {
        val ftypBytes = ftyp()
        val payloadStart = (ftypBytes.size + 8).toLong()
        val hugeStsz = box("stsz", concat(byteArrayOf(0, 0, 0, 0), be32(4), be32(Int.MAX_VALUE.toLong())))
        val telemetryStbl =
            box(
                "stbl",
                concat(
                    stsd("gpmd"),
                    stts(1),
                    stsc(listOf(Triple(1, 1, 1))),
                    hugeStsz,
                    stco(listOf(payloadStart)),
                ),
            )
        val moovBytes = box("moov", concat(box("mvhd", ByteArray(20)), trak("meta", telemetryStbl)))
        val input = concat(ftypBytes, box("mdat", ByteArray(64) { 0x33 }), moovBytes)

        assertThrows<IsoBmffParseException> { sanitizeStreaming(input) }
        assertThrows<IsoBmffParseException> { sanitizeSeekable(input) }
    }

    @Test
    fun `a file with two moov boxes and a telemetry track is refused by both routes with the same message`() {
        val video = ByteArray(16) { 0x71 }
        val secret = "TELEMETRY-SECRET-0123".toByteArray(Charsets.ISO_8859_1)
        val ftypBytes = ftyp()
        val payloadStart = (ftypBytes.size + 8).toLong()
        val firstMoov =
            box(
                "moov",
                concat(
                    box("mvhd", ByteArray(20)),
                    trak("vide", stbl("avc1", listOf(16), stsc(listOf(Triple(1, 1, 1))), stco(listOf(payloadStart)))),
                ),
            )
        val secondMoov =
            box(
                "moov",
                concat(
                    box("mvhd", ByteArray(20)),
                    trak(
                        "meta",
                        stbl(
                            "gpmd",
                            listOf(secret.size),
                            stsc(listOf(Triple(1, 1, 1))),
                            stco(listOf(payloadStart + 16)),
                        ),
                    ),
                ),
            )
        val input = concat(ftypBytes, box("mdat", concat(video, secret)), firstMoov, secondMoov)

        val byStream = assertThrows<IsoBmffParseException> { sanitizeStreaming(input) }
        val bySeekable = assertThrows<IsoBmffParseException> { sanitizeSeekable(input) }

        assertEquals(byStream.message, bySeekable.message)
        assertTrue(byStream.message!!.contains("more than one"), byStream.message)
    }

    @Test
    fun `two moov boxes without telemetry still sanitize both and give the same bytes`() {
        val moovA = box("moov", concat(box("mvhd", ByteArray(20)), box("udta", ByteArray(16) { 0x41 })))
        val moovB = box("moov", concat(box("mvhd", ByteArray(20)), box("udta", ByteArray(16) { 0x42 })))
        val input = concat(ftyp(), box("mdat", ByteArray(16) { 0x55 }), moovA, moovB)

        val streamed = sanitizeStreaming(input)
        val seekable = sanitizeSeekable(input)

        assertArrayEquals(seekable, streamed)
        assertEquals(input.size, streamed.size)
        assertFalse(containsBytes(streamed, "udta".toByteArray()))
    }

    @Test
    fun `a telemetry track with no stbl is refused instead of declared clean`() {
        val telemetry =
            box(
                "trak",
                concat(
                    box("tkhd", ByteArray(20)),
                    box("mdia", concat(hdlr("meta"), box("minf", box("nmhd", ByteArray(4))))),
                ),
            )
        val moovBytes = box("moov", concat(box("mvhd", ByteArray(20)), telemetry))
        val input = concat(ftyp(), box("mdat", ByteArray(16)), moovBytes)

        val byStream = assertThrows<IsoBmffParseException> { sanitizeStreaming(input) }
        val bySeekable = assertThrows<IsoBmffParseException> { sanitizeSeekable(input) }

        assertEquals(byStream.message, bySeekable.message)
        assertTrue(byStream.message!!.contains("stbl"), byStream.message)
    }

    @Test
    fun `a telemetry range overlapping a retained track is refused by both routes`() {
        val video = ByteArray(16) { 0x44 }
        val ftypBytes = ftyp()
        val payloadStart = (ftypBytes.size + 8).toLong()
        val videoTrak =
            trak("vide", stbl("avc1", listOf(16), stsc(listOf(Triple(1, 1, 1))), stco(listOf(payloadStart))))
        val telemetryTrak =
            trak("meta", stbl("gpmd", listOf(8), stsc(listOf(Triple(1, 1, 1))), stco(listOf(payloadStart))))
        val moovBytes = box("moov", concat(box("mvhd", ByteArray(20)), videoTrak, telemetryTrak))
        val input = concat(ftypBytes, box("mdat", video), moovBytes)

        val byStream = assertThrows<IsoBmffParseException> { sanitizeStreaming(input) }
        val bySeekable = assertThrows<IsoBmffParseException> { sanitizeSeekable(input) }

        assertEquals(byStream.message, bySeekable.message)
        assertTrue(byStream.message!!.contains("overlaps"), byStream.message)
    }

    @Test
    fun `a zero-sample telemetry track whose chunk tables describe samples is refused by both routes`() {
        val ftypBytes = ftyp()
        val payloadStart = (ftypBytes.size + 8).toLong()
        val telemetry =
            trak(
                "meta",
                stbl(
                    "gpmd",
                    emptyList(),
                    stsc(listOf(Triple(1, 1, 1))),
                    stco(listOf(payloadStart)),
                ),
            )
        val moovBytes = box("moov", concat(box("mvhd", ByteArray(20)), telemetry))
        val input = concat(ftypBytes, box("mdat", ByteArray(16)), moovBytes)

        val byStream = assertThrows<IsoBmffParseException> { sanitizeStreaming(input) }
        val bySeekable = assertThrows<IsoBmffParseException> { sanitizeSeekable(input) }

        assertEquals(byStream.message, bySeekable.message)
        assertTrue(byStream.message!!.contains("declares 0 samples"), byStream.message)
    }

    @Test
    fun `an explicitly empty telemetry track with empty chunk tables is accepted`() {
        val emptyStbl =
            box(
                "stbl",
                concat(
                    stsd("gpmd"),
                    stts(0),
                    stsc(emptyList()),
                    stsz(emptyList()),
                    stco(emptyList()),
                ),
            )
        val telemetry = trak("meta", emptyStbl)
        val moovBytes = box("moov", concat(box("mvhd", ByteArray(20)), telemetry))
        val input = concat(ftyp(), box("mdat", ByteArray(16) { 0x55 }), moovBytes)

        val streamed = sanitizeStreaming(input)
        val seekable = sanitizeSeekable(input)

        assertArrayEquals(seekable, streamed)
        assertEquals(input.size, streamed.size)
    }

    @Test
    fun `a moov that changes during the seekable copy is refused instead of publishing stale ranges`() {
        val video = ByteArray(32) { 0x22 }
        val secret = "TELEMETRY-SECRET-0123".toByteArray(Charsets.ISO_8859_1)
        val ftypBytes = ftyp()
        val payloadStart = (ftypBytes.size + 8).toLong()
        val videoTrak =
            trak(
                "vide",
                stbl("avc1", listOf(video.size), stsc(listOf(Triple(1, 1, 1))), stco(listOf(payloadStart))),
            )
        val telemetryTrak =
            trak(
                "meta",
                stbl(
                    "gpmd",
                    listOf(secret.size),
                    stsc(listOf(Triple(1, 1, 1))),
                    stco(listOf(payloadStart + video.size)),
                ),
            )
        val moovBytes = box("moov", concat(box("mvhd", ByteArray(20)), videoTrak, telemetryTrak))
        val input = concat(ftypBytes, box("mdat", concat(video, secret)), moovBytes)
        val moovStart = ftypBytes.size + 8 + video.size + secret.size
        val mutating =
            MutatingInput(
                bytes = input.copyOf(),
                triggerOffset = ftypBytes.size.toLong(),
                mutateIndex = moovStart + moovBytes.size - 1,
            )

        val failure =
            assertThrows<IsoBmffParseException> {
                Buffer().apply { IsoBmffFileSanitizer.sanitizeSeekable(mutating, this) }.readByteArray()
            }

        assertTrue(mutating.mutated, "the input change must have been triggered")
        assertTrue(failure.message!!.contains("changed"), failure.message)
    }

    @Test
    fun `a spool copy I-O failure leaves the engine as a parse exception`() {
        val ftypBytes = ftyp()
        val input = concat(ftypBytes, box("mdat", ByteArray(256) { 0x33 }), box("moov", ByteArray(0)))
        val failAfter = ftypBytes.size + 8L + 64L
        val failing = FailingSource(Buffer().write(input), failAfter).buffer()

        val failure =
            assertThrows<IsoBmffParseException> {
                Buffer().apply { IsoBmffFileSanitizer.sanitizeReporting(failing, this) }.readByteArray()
            }

        assertTrue(failure.message!!.contains("spool"), failure.message)
    }

    @Test
    fun `adjacent telemetry and retained ranges do not count as overlap`() {
        SampleRanges.validateNoRetainedOverlap(
            telemetry = listOf(SampleRange(16, 32)),
            retained = listOf(SampleRange(0, 16), SampleRange(32, 48)),
        )
    }
}
