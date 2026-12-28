package com.metaexorcist.data.iso

import okio.Buffer
import okio.Source
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/** Coverage and guard rails for the SEI wiring: layouts, dref, duplicates and fragmentation. */
class IsoBmffSeiCoverageTest {
    private val signature = "METAGHOSTFIXTURE".toByteArray(Charsets.US_ASCII)
    private val nmea = "GPGGA,190760.00,N,09941.722,W,1,08,0.9,1200.0,M".toByteArray(Charsets.US_ASCII)

    private class BytesInput(
        private val bytes: ByteArray,
    ) : IsoBmffSeekableInput {
        override val size: Long get() = bytes.size.toLong()

        override fun openAt(
            offset: Long,
            length: Long,
        ): Source {
            val from = offset.toInt()
            val count = minOf(length, (bytes.size - from).toLong()).coerceAtLeast(0L).toInt()
            return Buffer().write(bytes, from, count)
        }
    }

    private fun sanitizeStreaming(bytes: ByteArray): ByteArray =
        Buffer().apply { IsoBmffFileSanitizer.sanitize(Buffer().write(bytes), this) }.readByteArray()

    private fun sanitizeSeekable(bytes: ByteArray): ByteArray =
        Buffer().apply {
            IsoBmffFileSanitizer.sanitizeSeekable(BytesInput(bytes), this)
        }.readByteArray()

    private fun streamingCleaned(bytes: ByteArray): Boolean =
        IsoBmffFileSanitizer.sanitizeReporting(Buffer().write(bytes), Buffer())

    private fun seekableCleaned(bytes: ByteArray): Boolean =
        IsoBmffFileSanitizer.sanitizeSeekableReporting(BytesInput(bytes), Buffer())

    private fun seiPayload(): ByteArray = concat(signature, nmea)

    private fun seiMessage(): ByteArray {
        val payload = seiPayload()
        return concat(byteArrayOf(5), byteArrayOf(payload.size.toByte()), payload)
    }

    private fun nal(hevc: Boolean): ByteArray =
        if (hevc) {
            concat(byteArrayOf((39 shl 1).toByte(), 0x01), seiMessage())
        } else {
            concat(byteArrayOf(0x06), seiMessage())
        }

    private fun sample(hevc: Boolean): ByteArray {
        val nal = nal(hevc)
        return concat(be32(nal.size.toLong()), nal)
    }

    private fun avcCPayload(): ByteArray = ByteArray(5).also { it[4] = 3 }

    private fun hvcCPayload(): ByteArray = ByteArray(23).also { it[21] = 3 }

    private fun visualEntry(
        type: String,
        configType: String? = null,
        config: ByteArray = ByteArray(0),
    ): ByteArray {
        val fixed =
            concat(
                ByteArray(6),
                be16(1),
                ByteArray(16),
                be16(160),
                be16(120),
                ByteArray(8),
                ByteArray(4),
                be16(1),
                ByteArray(32),
                be16(24),
                be16(0xFFFF),
            )
        val child = if (configType == null) ByteArray(0) else box(configType, config)
        return box(type, fixed + child)
    }

    private fun externalDinf(): ByteArray =
        box(
            "dinf",
            box(
                "dref",
                concat(
                    byteArrayOf(0, 0, 0, 0),
                    be32(1),
                    box("url ", concat(be32(0), "http://example.com\u0000".toByteArray(Charsets.US_ASCII))),
                ),
            ),
        )

    private fun videoTrack(
        entries: List<ByteArray>,
        descriptionIndex: Int,
        sampleOffset: Long,
        sampleSize: Int,
        dinf: ByteArray = localDref(),
    ): ByteArray {
        val stbl =
            box(
                "stbl",
                concat(
                    stsdEntries(*entries.toTypedArray()),
                    stts(1),
                    stsc(listOf(Triple(1, 1, descriptionIndex))),
                    stsz(listOf(sampleSize)),
                    stco(listOf(sampleOffset)),
                ),
            )
        return box(
            "trak",
            concat(
                box("tkhd", ByteArray(20)),
                box(
                    "mdia",
                    concat(
                        hdlr("vide"),
                        box(
                            "minf",
                            concat(
                                box("nmhd", ByteArray(4)),
                                dinf,
                                stbl,
                            ),
                        ),
                    ),
                ),
            ),
        )
    }

    private fun trackWithoutSizes(sampleOffset: Long): ByteArray {
        val stbl =
            box(
                "stbl",
                concat(
                    stsdEntries(visualEntry("avc1", "avcC", avcCPayload())),
                    stts(1),
                    stsc(listOf(Triple(1, 1, 1))),
                    stco(listOf(sampleOffset)),
                ),
            )
        return box(
            "trak",
            concat(
                box("tkhd", ByteArray(20)),
                box(
                    "mdia",
                    concat(
                        hdlr("vide"),
                        box("minf", concat(box("nmhd", ByteArray(4)), localDref(), stbl)),
                    ),
                ),
            ),
        )
    }

    private fun file(
        mdat: ByteArray,
        tracks: (Long) -> List<ByteArray>,
    ): ByteArray {
        val ftypBytes = ftyp()
        val placeholder = box("moov", concat(box("mvhd", ByteArray(20)), *tracks(0L).toTypedArray()))
        val offset = (ftypBytes.size + placeholder.size + box("mdat", ByteArray(0)).size).toLong()
        val moov = box("moov", concat(box("mvhd", ByteArray(20)), *tracks(offset).toTypedArray()))
        check(placeholder.size == moov.size) { "the test tracks must not change moov length" }
        return concat(ftypBytes, moov, box("mdat", mdat))
    }

    @Test
    fun `avc2 avc4 dva1 dvh1 dvhe entries are recognized and zero the SEI payload on both routes`() {
        val cases =
            listOf(
                Triple("avc2", "avcC", avcCPayload()),
                Triple("avc4", "avcC", avcCPayload()),
                Triple("dva1", "avcC", avcCPayload()),
                Triple("dvh1", "hvcC", hvcCPayload()),
                Triple("dvhe", "hvcC", hvcCPayload()),
            )
        for ((type, configType, config) in cases) {
            val hevc = type.startsWith("dv") && configType == "hvcC"
            val mdat = sample(hevc)
            val input =
                file(mdat) { offset ->
                    listOf(
                        videoTrack(
                            listOf(visualEntry(type, configType, config)),
                            1,
                            offset,
                            mdat.size,
                        ),
                    )
                }

            val streamed = sanitizeStreaming(input)
            val seekable = sanitizeSeekable(input)

            assertArrayEquals(seekable, streamed, "$type: both routes must agree")
            assertEquals(input.size, streamed.size, "$type: same length")
            assertFalse(
                String(streamed, Charsets.ISO_8859_1).contains("GPGGA"),
                "$type: the GPS payload must be gone",
            )
        }
    }

    @Test
    fun `the per-chunk active description selects the HEVC layout when AVC is first in stsd`() {
        val mdat = sample(hevc = true)
        val input =
            file(mdat) { offset ->
                listOf(
                    videoTrack(
                        listOf(
                            visualEntry("avc1", "avcC", avcCPayload()),
                            visualEntry("hvc1", "hvcC", hvcCPayload()),
                        ),
                        descriptionIndex = 2,
                        sampleOffset = offset,
                        sampleSize = mdat.size,
                    ),
                )
            }

        val streamed = sanitizeStreaming(input)
        val seekable = sanitizeSeekable(input)

        assertArrayEquals(seekable, streamed)
        assertEquals(input.size, streamed.size)
        assertFalse(String(streamed, Charsets.ISO_8859_1).contains("GPGGA"))
    }

    @Test
    fun `an actual external data reference is refused instead of trusting mdat containment`() {
        val mdat = sample(hevc = false)
        val input =
            file(mdat) { offset ->
                listOf(
                    videoTrack(
                        listOf(visualEntry("avc1", "avcC", avcCPayload())),
                        1,
                        offset,
                        mdat.size,
                        externalDinf(),
                    ),
                )
            }

        assertThrows<IsoBmffParseException> { sanitizeStreaming(input) }
        assertThrows<IsoBmffParseException> { sanitizeSeekable(input) }
    }

    @Test
    fun `duplicate compatible video tracks copy the shared SEI range once`() {
        val mdat = sample(hevc = false)
        val entries = listOf(visualEntry("avc1", "avcC", avcCPayload()))
        val input =
            file(mdat) { offset ->
                listOf(
                    videoTrack(entries, 1, offset, mdat.size),
                    videoTrack(entries, 1, offset, mdat.size),
                )
            }

        val streamed = sanitizeStreaming(input)
        val seekable = sanitizeSeekable(input)

        assertArrayEquals(seekable, streamed)
        assertEquals(input.size, streamed.size)
        assertFalse(String(streamed, Charsets.ISO_8859_1).contains("GPGGA"))
    }

    @Test
    fun `identical ranges with conflicting layouts are refused`() {
        val mdat = sample(hevc = false)
        val input =
            file(mdat) { offset ->
                listOf(
                    videoTrack(listOf(visualEntry("avc1", "avcC", avcCPayload())), 1, offset, mdat.size),
                    videoTrack(listOf(visualEntry("hvc1", "hvcC", hvcCPayload())), 1, offset, mdat.size),
                )
            }

        assertThrows<IsoBmffParseException> { sanitizeStreaming(input) }
        assertThrows<IsoBmffParseException> { sanitizeSeekable(input) }
    }

    @Test
    fun `a fragmented file with a missing video sample table keeps the not-clean fallback`() {
        val ftypBytes = ftyp()
        val moof = box("moof", ByteArray(0))
        val moov = box("moov", concat(box("mvhd", ByteArray(20)), trackWithoutSizes(0L)))
        val before = concat(ftypBytes, box("mdat", ByteArray(8)), moof, moov)
        val after = concat(ftypBytes, moov, box("mdat", ByteArray(8)), moof)

        assertFalse(streamingCleaned(before), "moof before moov: streaming must not throw and must say not clean")
        assertFalse(seekableCleaned(before), "moof before moov: seekable must not throw and must say not clean")
        assertFalse(streamingCleaned(after), "moof after moov: streaming defers the SEI error")
        assertFalse(seekableCleaned(after), "moof after moov: seekable defers the SEI error")

        val nonFragmented = concat(ftypBytes, moov, box("mdat", ByteArray(8)))
        assertThrows<IsoBmffParseException> { streamingCleaned(nonFragmented) }
        assertThrows<IsoBmffParseException> { seekableCleaned(nonFragmented) }
    }

    @Test
    fun `a truncated AVC or HEVC sample entry fails closed instead of reporting clean`() {
        listOf("avc1" to false, "hvc1" to true).forEach { (type, hevc) ->
            val mdat = sample(hevc)
            val shortEntry = box(type, concat(ByteArray(6), be16(1)))
            val input =
                file(mdat) { offset ->
                    listOf(videoTrack(listOf(shortEntry), 1, offset, mdat.size))
                }

            assertThrows<IsoBmffParseException>("$type short entry must not report clean") { sanitizeStreaming(input) }
            assertThrows<IsoBmffParseException>("$type short entry must not report clean") { sanitizeSeekable(input) }
        }
    }

    @Test
    fun `an unknown data reference type with an empty location is refused`() {
        val mdat = sample(hevc = false)
        val unknownDref =
            box(
                "dinf",
                box(
                    "dref",
                    concat(byteArrayOf(0, 0, 0, 0), be32(1), box("zzzz", be32(0))),
                ),
            )
        val input =
            file(mdat) { offset ->
                listOf(
                    videoTrack(
                        listOf(visualEntry("avc1", "avcC", avcCPayload())),
                        1,
                        offset,
                        mdat.size,
                        unknownDref,
                    ),
                )
            }

        assertThrows<IsoBmffParseException> { sanitizeStreaming(input) }
        assertThrows<IsoBmffParseException> { sanitizeSeekable(input) }
    }

    @Test
    fun `a full visual AVC entry without its configuration is refused instead of reporting clean`() {
        val mdat = sample(hevc = false)
        val input =
            file(mdat) { offset ->
                listOf(
                    videoTrack(
                        listOf(visualEntry("avc1")),
                        1,
                        offset,
                        mdat.size,
                    ),
                )
            }

        assertThrows<IsoBmffParseException> { sanitizeStreaming(input) }
        assertThrows<IsoBmffParseException> { sanitizeSeekable(input) }
        assertTrue(true, "the failure is the expected parse exception")
    }
}
