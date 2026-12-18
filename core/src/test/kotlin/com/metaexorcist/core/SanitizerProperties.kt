package com.metaexorcist.core

import net.jqwik.api.ForAll
import net.jqwik.api.Property
import okio.Buffer
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertTrue
import java.nio.file.Files

/**
 * Properties over the door the app opens, with input nobody asked for.
 *
 * ## Why this class exists
 *
 * The facade is what the Android app calls, and what it calls it is a file that came from a
 * `ContentResolver`: a photo from the gallery, a video from a chat, a download that stopped halfway.
 * The suite could only prove the facade with files it wrote itself.
 *
 * ## The property
 *
 * **The door speaks only its own vocabulary.** Whatever bytes arrive, the only thing that can come
 * out is a [SanitizationException] — one of the four closed cases — and never a raw
 * `IndexOutOfBoundsException`, never a `NullPointerException`, never an `OutOfMemoryError`. The user
 * reads that message; anything else is a stack trace con el número de línea dentro.
 *
 * ## The seeds
 *
 * jqwik prints the seed of a failing example, and that seed is the regression test: fix the defect and
 * the seed is pinned in this class.
 */
class SanitizerProperties {
    /** The only exceptions the door is allowed to let out: the four closed cases, explicitly. */
    private fun assertDomainException(
        thrown: Throwable,
        what: String,
    ) {
        val domain =
            when (thrown) {
                is SanitizationException.UnsupportedFormat,
                is SanitizationException.FormatNotYetSupported,
                is SanitizationException.MalformedFile,
                is SanitizationException.ReadFailed,
                -> true
                else -> false
            }
        assertTrue(
            domain,
            "$what dejó escapar ${thrown::class.java.name}: ${thrown.message}",
        )
    }

    @Property(tries = 300)
    fun `random bytes never escape the domain vocabulary`(
        @ForAll bytes: ByteArray,
    ) {
        val thrown =
            runCatching {
                Sanitizer.sanitize(Buffer().write(bytes), Buffer())
            }.exceptionOrNull()
        if (thrown != null) {
            assertDomainException(thrown, "la puerta")
        }
    }

    @Property(tries = 300)
    fun `a photo with random bytes never escapes the domain vocabulary`(
        @ForAll bytes: ByteArray,
    ) {
        // The three bytes that say "this is a JPEG", and then whatever follows.
        val photo =
            Buffer()
                .write(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte()))
                .write(bytes)
                .readByteArray()
        val thrown =
            runCatching {
                Sanitizer.sanitize(Buffer().write(photo), Buffer())
            }.exceptionOrNull()
        if (thrown != null) {
            assertDomainException(thrown, "la puerta con una foto")
        }
    }

    private fun ftypFile(
        brand: String,
        payload: ByteArray,
    ): ByteArray {
        val out =
            Buffer().apply {
                writeInt(16)
                write("ftyp".toByteArray(Charsets.US_ASCII))
                write(brand.toByteArray(Charsets.US_ASCII))
                write(ByteArray(4))
            }
        if (payload.isEmpty()) return out.readByteArray()
        val types = listOf("moov", "mdat", "free", "trak")
        var at = 0
        var boxes = 1 + (payload[0].toInt() and 0xFF) % 3
        while (boxes > 0 && at < payload.size) {
            val selector = payload[at].toInt() and 0xFF
            val slice = minOf(payload.size - at, 1 + selector % 24)
            val body = payload.copyOfRange(at, at + slice)
            // Sometimes lie about the declared size so truncation and oversize paths are fuzzed too.
            val declared = 8 + body.size + if (selector % 8 == 0) 16 else 0
            out.writeInt(declared)
            out.write(types[selector % types.size].toByteArray(Charsets.US_ASCII))
            out.write(body)
            at += slice
            boxes--
        }
        return out.readByteArray()
    }

    @Property(tries = 300)
    fun `an HEIC-branded random file never escapes the domain vocabulary through the facade`(
        @ForAll bytes: ByteArray,
    ) {
        val thrown =
            runCatching {
                Sanitizer.sanitize(Buffer().write(ftypFile("heic", bytes)), Buffer())
            }.exceptionOrNull()
        if (thrown != null) {
            assertDomainException(thrown, "la fachada HEIC")
        }
    }

    @Property(tries = 300)
    fun `an MP4-branded random file never escapes the domain vocabulary through the facade`(
        @ForAll bytes: ByteArray,
    ) {
        val thrown =
            runCatching {
                Sanitizer.sanitize(Buffer().write(ftypFile("isom", bytes)), Buffer())
            }.exceptionOrNull()
        if (thrown != null) {
            assertDomainException(thrown, "la fachada MP4")
        }
    }

    @Property(tries = 100)
    fun `random bytes through sanitizeFile never escape the domain vocabulary`(
        @ForAll bytes: ByteArray,
    ) {
        val dir = Files.createTempDirectory("metaexorcist-prop")
        try {
            val input = dir.resolve("in.bin")
            Files.write(input, bytes)
            val thrown =
                runCatching {
                    Sanitizer.sanitizeFile(input, dir.resolve("out.bin"))
                }.exceptionOrNull()
            if (thrown != null) {
                assertDomainException(thrown, "la puerta de fichero")
            }
        } finally {
            Files.walk(dir).use { paths ->
                paths.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
            }
        }
    }

    @Property(tries = 300)
    fun `every jpeg segment the walk reports lies inside the file`(
        @ForAll bytes: ByteArray,
    ) {
        for (segment in JpegSegments.walk(bytes)) {
            assertTrue(
                segment.payloadEnd <= bytes.size,
                "el segmento '${segment.marker}' acaba en ${segment.payloadEnd} y el fichero tiene " +
                    "${bytes.size} bytes",
            )
        }
    }

    @Property(tries = 300)
    fun `the exif reader only ever returns null or complains`(
        @ForAll bytes: ByteArray,
    ) {
        val thrown =
            runCatching {
                ExifTiff.read(bytes)
            }.exceptionOrNull()
        if (thrown != null) {
            assertInstanceOf(
                IllegalArgumentException::class.java,
                thrown,
                "el lector de Exif dejó escapar ${thrown::class.java.name}: ${thrown.message}",
            )
        }
    }
}
