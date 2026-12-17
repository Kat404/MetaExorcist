package com.metaexorcist.data.iso

import net.jqwik.api.ForAll
import net.jqwik.api.Property
import okio.Buffer
import org.junit.jupiter.api.Assertions.assertInstanceOf

/**
 * Properties over the HEIC parser and sanitizer: random input may be refused, but only with the
 * package's documented [IsoBmffParseException].
 */
class IsoHeifParserProperties {
    private fun assertDomainException(
        thrown: Throwable,
        what: String,
    ) {
        assertInstanceOf(
            IsoBmffParseException::class.java,
            thrown,
            "$what let ${thrown::class.java.name} escape: ${thrown.message}",
        )
    }

    @Property(tries = 300)
    fun `random bytes through the streaming HEIC sanitizer never escape the domain`(
        @ForAll bytes: ByteArray,
    ) {
        val thrown =
            runCatching {
                IsoHeifFileSanitizer.sanitizeReporting(Buffer().write(bytes), Buffer())
            }.exceptionOrNull()
        if (thrown != null) assertDomainException(thrown, "streaming HEIC sanitizer")
    }

    @Property(tries = 300)
    fun `random bytes through the seekable HEIC sanitizer never escape the domain`(
        @ForAll bytes: ByteArray,
    ) {
        val thrown =
            runCatching {
                IsoHeifFileSanitizer.sanitizeSeekableReporting(HeicBytesInput(bytes), Buffer())
            }.exceptionOrNull()
        if (thrown != null) assertDomainException(thrown, "seekable HEIC sanitizer")
    }

    @Property(tries = 300)
    fun `a meta box with a random payload never escapes the domain`(
        @ForAll payload: ByteArray,
    ) {
        val meta = HeicTestData.fullBox("meta", 0, 0, payload)
        val file = HeicTestData.concat(HeicTestData.ftyp(), meta)
        val thrown =
            runCatching {
                IsoHeifFileSanitizer.sanitizeReporting(Buffer().write(file), Buffer())
            }.exceptionOrNull()
        if (thrown != null) assertDomainException(thrown, "meta parser")
    }
}
