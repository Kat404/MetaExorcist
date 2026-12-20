package com.metaexorcist.core

import com.metaexorcist.testing.SyntheticFixtures
import okio.Buffer
import okio.Source
import okio.Timeout
import okio.buffer
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertNotNull
import java.io.IOException

/**
 * Tests for the JPEG half: [JpegSegments], [ExifTiff] and [JpegSanitizer].
 *
 * ## The oracle is exiftool, and `grep -c GPS` is not
 *
 * The plan originally said acceptance criterion 2 would be `grep -c "GPS"` over the output. Measured
 * on 2026-10-16, **the literal string `GPS` does not appear in either fixture**: the GPS IFD holds
 * numeric rationals and tags, never the word. That check cannot fail on any input, including the
 * untouched original, so a green run would have meant nothing.
 *
 * `exiftool` reads 13 GPS fields out of `gps-ifd0.jpg` and 7 out of `gps-ifd1-thumbnail.jpg`, so it is
 * the real oracle, and the fixture generator's own `qa-image` layer already uses it.
 */
class JpegSanitizerTest {
    private val make = "MetaExorcist".toByteArray(Charsets.US_ASCII)
    private val model = "FixtureCam X1".toByteArray(Charsets.US_ASCII)

    // ── un escritor de TIFF que sabe ambos órdenes de bytes ──────────────────────────────────────

    private class Biff(
        private val big: Boolean,
    ) {
        private val out = Buffer()

        fun raw(bytes: ByteArray) {
            out.write(bytes)
        }

        fun u16(value: Int) {
            out.writeByte((if (big) value ushr 8 else value) and 0xFF)
            out.writeByte((if (big) value else value ushr 8) and 0xFF)
        }

        fun u32(value: Int) {
            repeat(4) { step ->
                val shift = if (big) 8 * (3 - step) else 8 * step
                out.writeByte(((value.toLong() ushr shift) and 0xFF).toInt())
            }
        }

        /** How many bytes have been written so far, without consuming them. */
        val size: Int get() = out.size.toInt()

        fun bytes(): ByteArray = out.readByteArray()
    }

    /** One 12-byte IFD entry: tag, type, count, then the value inline or its offset. */
    private fun entry(
        order: Boolean,
        tag: Int,
        type: Int,
        tail: Biff.() -> Unit,
    ): ByteArray =
        Biff(order).apply {
            u16(tag)
            u16(type)
            u32(1)
            tail()
        }.bytes()

    /**
     * A big- or little-endian TIFF with [ifd0Tags], an optional GPS directory and an optional IFD1.
     *
     * [shorts] are SHORT-typed tags with their value inline, which is how the orientation travels:
     * an ASCII value would not be the same tag at all.
     */
    private fun tiffWith(
        ifd0Tags: List<Pair<Int, ByteArray>>,
        gps: ByteArray? = null,
        ifd1: ByteArray? = null,
        big: Boolean = true,
        shorts: List<Pair<Int, Int>> = emptyList(),
    ): ByteArray {
        val ifd0At = 8
        val pointerCount = if (gps != null) 1 else 0
        val directorySize = 2 + (ifd0Tags.size + shorts.size + pointerCount) * 12 + 4
        val valuesAt = ifd0At + directorySize

        // Values longer than four bytes live after the directory; the entry carries their offset.
        val values = Biff(big)
        val asciiEntries =
            ifd0Tags.map { (tag, value) ->
                if (value.size > 4) {
                    val at = valuesAt + values.size
                    values.raw(value)
                    entry(big, tag, ASCII) { u32(at) }
                } else {
                    entry(big, tag, ASCII) { value.copyOf(4).forEach { raw(byteArrayOf(it)) } }
                }
            }
        // A SHORT lives in the first two bytes of the four-byte field, in the block's order.
        val shortEntries =
            shorts.map { (tag, value) ->
                entry(big, tag, SHORT) {
                    u16(value)
                    u16(0)
                }
            }
        val entries = asciiEntries + shortEntries
        val gpsAt = valuesAt + values.size
        val gpsEntry = gps?.let { entry(big, GPS_TAG, LONG) { u32(gpsAt) } }
        val ifd1At = if (ifd1 != null) gpsAt + (gps?.size ?: 0) else 0

        val head =
            Biff(big).apply {
                raw(if (big) "MM".toByteArray() else "II".toByteArray())
                u16(TIFF_MAGIC)
                u32(ifd0At)
                u16(ifd0Tags.size + shorts.size + pointerCount)
                entries.forEach { raw(it) }
                gpsEntry?.let { raw(it) }
                u32(ifd1At)
            }.bytes()

        return Biff(big).apply {
            raw(head)
            raw(values.bytes())
            gps?.let { raw(it) }
            ifd1?.let { raw(it) }
        }.bytes()
    }

    /** A GPS IFD with one rational tag, so there is something real to find and to remove. */
    private fun gpsIfd(big: Boolean = true): ByteArray =
        Biff(big).apply {
            u16(1)
            u16(0x0001)
            u16(RATIONAL)
            u32(1)
            u32(22)
            u32(0)
            raw(ByteArray(8) { 0x11 })
        }.bytes()

    /** An IFD1 pointing at a four-byte embedded JPEG, which is a whole second image. */
    private fun ifd1WithThumbnail(big: Boolean = true): ByteArray =
        Biff(big).apply {
            u16(2)
            u16(0x0201)
            u16(LONG)
            u32(1)
            u32(24)
            u16(0x0202)
            u16(LONG)
            u32(1)
            u32(4)
            u32(0)
            raw(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte()))
        }.bytes()

    private fun exifOf(tiff: ByteArray): ByteArray =
        Buffer().write("Exif".toByteArray()).writeByte(0).writeByte(0).write(tiff).readByteArray()

    private fun segment(
        marker: Int,
        payload: ByteArray,
    ): ByteArray =
        Buffer()
            .writeByte(0xFF)
            .writeByte(marker)
            .writeShort(payload.size + 2)
            .write(payload)
            .readByteArray()

    /** A header-only JPEG: SOI, an APP0, an APP1 carrying [exif], and a scan. */
    private fun jpegWith(exif: ByteArray): ByteArray =
        Buffer()
            .write(byteArrayOf(0xFF.toByte(), 0xD8.toByte()))
            .write(segment(0xE0, ByteArray(16)))
            .write(segment(0xE1, exif))
            .write(segment(0xDA, ByteArray(12)))
            .readByteArray()

    private fun ByteArray.contains(needle: String) = toString(Charsets.ISO_8859_1).contains(needle)

    // ── J1 · la marcha de segmentos ───────────────────────────────────────────────────────────────

    @Test
    fun `J1 walks every header segment and stops at the scan`() {
        val segments = JpegSegments.walk(jpegWith(exifOf(tiffWith(listOf(0x010F to make)))))

        assertEquals(listOf(0xE0, 0xE1, 0xDA), segments.map { it.marker })
        assertEquals(JpegSegments.SOI, JpegSegments.soiOf(jpegWith(exifOf(tiffWith(listOf(0x010F to make))))))
    }

    @Test
    fun `J1 says which bytes belong to a segment payload`() {
        val jpeg = jpegWith(exifOf(tiffWith(listOf(0x010F to make))))
        val app1 = JpegSegments.walk(jpeg).first { it.marker == 0xE1 }

        assertEquals("Exif", String(jpeg.copyOfRange(app1.payloadStart, app1.payloadStart + 4), Charsets.US_ASCII))
        assertEquals(app1.payloadEnd - app1.payloadStart, app1.payloadLength)
    }

    @Test
    fun `J1 refuses a file that is not a JPEG instead of walking noise`() {
        val zip = byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0, 0, 0, 0)

        assertTrue(JpegSegments.walk(zip).isEmpty(), "una firma ZIP no se camina como si fuera JPEG")
    }

    // ── J2 · el TIFF y sus IFD ──────────────────────────────────────────────────────────────────

    @Test
    fun `J2 reads the entries of IFD0 and finds the GPS pointer`() {
        val exif = ExifTiff.read(exifOf(tiffWith(listOf(0x010F to make, 0x0110 to model), gps = gpsIfd())))

        assertEquals(listOf(0x010F, 0x0110, 0x8825), exif!!.ifd0.entries.map { it.tag })
        assertFalse(exif.hasNextIfd, "este TIFF no lleva IFD1, y el puntero tiene que ser cero")
    }

    @Test
    fun `J2 reads a little-endian TIFF just as well`() {
        val exif = ExifTiff.read(exifOf(tiffWith(listOf(0x010F to make, 0x0110 to model), big = false)))

        assertEquals(
            listOf(0x010F, 0x0110),
            exif!!.ifd0.entries.map {
                it.tag
            },
            "el orden de bytes no puede cambiar qué etiquetas hay",
        )
    }

    @Test
    fun `J2 refuses a TIFF whose magic or byte order is wrong`() {
        val badMagic =
            Biff(true).apply {
                raw("MM".toByteArray())
                u16(TIFF_MAGIC + 1)
                u32(8)
            }.bytes()
        val badOrder =
            Biff(true).apply {
                raw("XY".toByteArray())
                u16(TIFF_MAGIC)
                u32(8)
            }.bytes()

        assertThrows(IllegalArgumentException::class.java) { ExifTiff.read(exifOf(badMagic)) }
        assertThrows(IllegalArgumentException::class.java) { ExifTiff.read(exifOf(badOrder)) }
        assertNull(ExifTiff.read(byteArrayOf(1, 2, 3)), "unos bytes que no son Exif no se parsean, no se inventan")
    }

    @Test
    fun `J2 finds IFD1 when there is one`() {
        val exif = ExifTiff.read(exifOf(tiffWith(listOf(0x0112 to byteArrayOf(1)), ifd1 = ifd1WithThumbnail())))

        assertTrue(exif!!.hasNextIfd)
        assertEquals(listOf(0x0201, 0x0202), exif.ifd1!!.entries.map { it.tag })
    }

    // ── J3 · el saneador ──────────────────────────────────────────────────────────────────────────

    /**
     * The door is what an app calls, so the door is what the first test calls.
     *
     * RED: this fails today with `FormatNotYetSupported`, because the JPEG half of the engine is
     * recognised and nothing more. A green run here would mean the tool sanitizes photographs, and
     * it does not yet.
     */
    @Test
    fun `J3 the facade sanitizes a JPEG instead of refusing it`() {
        val out = Buffer()
        val input = SyntheticFixtures.bytes("gps-ifd0.jpg")

        val handled = Sanitizer.sanitize(Buffer().write(input), out)

        assertEquals(FileFormat.JPEG, handled)
    }

    @Test
    fun `J3 the sanitized photo carries nothing but the orientation`() {
        val clean = sanitized("gps-ifd0.jpg")

        val exif = exifBlockOf(clean)
        assertNotNull(exif, "the orientation comes back in its own Exif block")
        assertEquals(
            listOf(ORIENTATION_TAG),
            exif.ifd0.entries.map { it.tag },
            "the Exif that comes back holds the orientation and nothing else",
        )
        assertFalse(
            exif.ifd0.entries.any { it.tag == GPS_TAG },
            "the GPS pointer must be gone",
        )
        assertFalse(exif.hasNextIfd, "IFD1, the thumbnail with its own GPS, must be gone")
    }

    @Test
    fun `J3 the orientation survives the removal`() {
        assertEquals(6, orientationOf(sanitized("gps-ifd0.jpg")), "gps-ifd0.jpg is rotated 90 degrees")
        assertEquals(6, orientationOf(sanitized("gps-ifd1-thumbnail.jpg")))
    }

    @Test
    fun `J3 the camera does not survive the removal`() {
        val clean = sanitized("gps-ifd0.jpg")

        assertFalse(clean.contains("MetaExorcist"), "the camera's name must be gone")
        assertFalse(clean.contains("FixtureCam"), "the camera's model must be gone")
    }

    @Test
    fun `J3 the picture behind the scan is the same bytes`() {
        val original = SyntheticFixtures.bytes("gps-ifd0.jpg")
        val clean = sanitized("gps-ifd0.jpg")

        val originalScan = JpegSegments.walk(original).first { it.marker == JpegSegments.SOS }
        val cleanScan = JpegSegments.walk(clean).first { it.marker == JpegSegments.SOS }

        assertArrayEquals(
            original.copyOfRange(originalScan.offset, original.size),
            clean.copyOfRange(cleanScan.offset, clean.size),
            "the entropy-coded picture must not be touched",
        )
    }

    @Test
    fun `J3 an XMP packet goes`() {
        val xmp = "http://ns.adobe.com/xap/1.0/".toByteArray() + byteArrayOf(0) + "junk".toByteArray()
        val jpeg = jpegOf(segment(0xE1, xmp))

        val clean = sanitized(jpeg)

        assertFalse(clean.contains("xap"), "the XMP packet must be gone")
        assertFalse(clean.contains("junk"))
    }

    @Test
    fun `J3 a JPEG without metadata comes out byte for byte`() {
        val jpeg = jpegOf(segment(0xE0, ByteArray(16)))

        assertArrayEquals(jpeg, sanitized(jpeg), "nothing to remove means nothing changes")
    }

    @Test
    fun `J3 several APP1 segments, the Exif goes and the rest stays`() {
        val jpeg =
            jpegOf(
                segment(0xE1, exifOf(tiffWith(listOf(0x010F to make), gps = gpsIfd()))),
                segment(0xE1, "another vendor's block".toByteArray()),
            )

        val clean = sanitized(jpeg)

        assertFalse(clean.contains("MetaExorcist"), "the Exif block goes")
        assertTrue(clean.contains("another vendor"), "an APP1 that is neither Exif nor XMP stays")
    }

    @Test
    fun `J3 a little-endian Exif keeps its orientation`() {
        val exif = tiffWith(listOf(0x010F to make), big = false, shorts = listOf(ORIENTATION_TAG to 6))
        val jpeg = jpegOf(segment(0xE1, exifOf(exif)))

        assertEquals(6, orientationOf(sanitized(jpeg)))
    }

    @Test
    fun `J3 a file that is not a JPEG is refused`() {
        val failure =
            assertThrows(SanitizationException.MalformedFile::class.java) {
                JpegSanitizer.sanitize(Buffer().write(byteArrayOf(0x01, 0x02, 0x03, 0x04)), Buffer())
            }

        assertTrue(failure.message.orEmpty().isNotBlank(), "the failure must say what was wrong")
    }

    @Test
    fun `J3 a JPEG with no scan is refused`() {
        assertThrows(SanitizationException.MalformedFile::class.java) {
            JpegSanitizer.sanitize(Buffer().write(byteArrayOf(0xFF.toByte(), 0xD8.toByte())), Buffer())
        }
    }

    @Test
    fun `J3 a JPEG whose source yields one byte at a time still sanitizes`() {
        val jpeg = jpegOf(segment(0xE1, exifOf(tiffWith(listOf(0x010F to make), gps = gpsIfd()))))

        val output = Buffer()
        Sanitizer.sanitize(TrickleSource(jpeg).buffer(), output)

        assertFalse(output.readByteArray().contains("MetaExorcist"), "the Exif block goes even with 1-byte reads")
    }

    @Test
    fun `J3 a header beyond the limit is refused instead of buffered`() {
        val huge =
            Buffer().apply {
                write(byteArrayOf(0xFF.toByte(), 0xD8.toByte()))
                repeat(140) { write(segment(0xE0, ByteArray(65_000))) }
                write(segment(0xDA, ByteArray(4)))
            }.readByteArray()

        val failure =
            assertThrows(SanitizationException.MalformedFile::class.java) {
                JpegSanitizer.sanitize(Buffer().write(huge), Buffer())
            }

        assertTrue(
            failure.message.orEmpty().contains("header", ignoreCase = true),
            "the refusal must name the oversized header, got: ${failure.message}",
        )
    }

    @Test
    fun `J3 a valid JPEG above 8 MiB with SOS split across a read boundary still sanitizes`() {
        val appPayload = ByteArray(65_527) { 0x21 }
        val scan = ByteArray(9 * 1024 * 1024) { 0x11 }
        val jpeg =
            Buffer().apply {
                write(byteArrayOf(0xFF.toByte(), 0xD8.toByte()))
                write(segment(0xE0, appPayload))
                // The first 64 KiB read ends with FF DA 00; the low length byte comes in the next read.
                write(byteArrayOf(0xFF.toByte(), 0xDA.toByte(), 0x00, 0x0C))
                write(ByteArray(10))
                write(scan)
            }.readByteArray()
        val output = Buffer()

        JpegSanitizer.sanitize(Buffer().write(jpeg), output)

        assertEquals(jpeg.size.toLong(), output.size)
    }

    @Test
    fun `J3 sniff I-O failures are translated to ReadFailed`() {
        val prefixes =
            listOf(
                byteArrayOf(),
                byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 1, 2, 3, 4),
            )
        for (prefix in prefixes) {
            val failure =
                assertThrows(SanitizationException.ReadFailed::class.java) {
                    Sanitizer.sanitize(FailingAfterSource(prefix).buffer(), Buffer())
                }
            assertTrue(failure.message.orEmpty().isNotBlank())
        }
    }

    /** Emits [prefix] on the first read, then fails with an I/O error on the next. */
    private class FailingAfterSource(
        private val prefix: ByteArray,
    ) : Source {
        private var sent = false

        override fun read(
            sink: Buffer,
            byteCount: Long,
        ): Long {
            if (sent) throw IOException("simulated sniff read failure")
            sent = true
            if (prefix.isEmpty()) throw IOException("simulated sniff read failure")
            sink.write(prefix)
            return prefix.size.toLong()
        }

        override fun timeout(): Timeout = Timeout.NONE

        override fun close() = Unit
    }

    /** A source that hands out exactly one byte per read, like a provider pipe can. */
    private class TrickleSource(
        private val bytes: ByteArray,
    ) : Source {
        private var at = 0

        override fun read(
            sink: Buffer,
            byteCount: Long,
        ): Long {
            if (at >= bytes.size) return -1L
            sink.writeByte(bytes[at++].toInt())
            return 1L
        }

        override fun timeout(): Timeout = Timeout.NONE

        override fun close() = Unit
    }

    /** The sanitized bytes of a fixture, through the same door an app calls. */
    private fun sanitized(name: String): ByteArray = sanitized(SyntheticFixtures.bytes(name))

    /** The sanitized bytes of a JPEG, through the same door an app calls. */
    private fun sanitized(jpeg: ByteArray): ByteArray {
        val out = Buffer()
        Sanitizer.sanitize(Buffer().write(jpeg), out)
        return out.readByteArray()
    }

    /** The Exif block of a JPEG, or `null` when it carries none. */
    private fun exifBlockOf(jpeg: ByteArray): ExifTiff? {
        val segment = JpegSegments.walk(jpeg).firstOrNull { it.marker == JpegSegments.APP1 } ?: return null
        return ExifTiff.read(jpeg.copyOfRange(segment.payloadStart, segment.payloadEnd))
    }

    /** The orientation a JPEG declares, or `null` when it declares none. */
    private fun orientationOf(jpeg: ByteArray): Int? {
        val exif = exifBlockOf(jpeg)
        val entry = exif?.ifd0?.entries?.firstOrNull { it.tag == ORIENTATION_TAG }
        return entry?.let { exif.valueOf(it) }
    }

    /** A JPEG made of the given header segments and a scan. */
    private fun jpegOf(vararg segments: ByteArray): ByteArray =
        Buffer()
            .write(byteArrayOf(0xFF.toByte(), 0xD8.toByte()))
            .apply { segments.forEach { write(it) } }
            .write(segment(0xDA, ByteArray(12)))
            .readByteArray()

    private companion object {
        const val TIFF_MAGIC = 42
        const val GPS_TAG = 0x8825
        const val ORIENTATION_TAG = 0x0112
        const val ASCII = 2
        const val SHORT = 3
        const val LONG = 4
        const val RATIONAL = 5
    }
}
