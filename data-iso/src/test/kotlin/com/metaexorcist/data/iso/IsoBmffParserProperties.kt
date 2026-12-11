package com.metaexorcist.data.iso

import net.jqwik.api.ForAll
import net.jqwik.api.Property
import okio.Buffer
import org.junit.jupiter.api.Assertions.assertInstanceOf

/**
 * Properties over the ISO-BMFF parsers, with input nobody asked for.
 *
 * ## Why this class exists
 *
 * The suite was made of hand-written fixtures, and a hand-written fixture only covers the shapes
 * somebody thought of. The parsers, though, read whatever a file happens to contain — including the
 * malformed ones that a truncated download, a broken camera or a hostile sender can produce. The
 * four defects the last review found (`peekShape`, the depth limit, the `meta` heuristic, the
 * corrupted orientation offset) are exactly the class a generator finds and a fixture does not.
 *
 * ## The property
 *
 * **No input escapes the module's own vocabulary.** Whatever bytes arrive, the only thing that can
 * come out is an [IsoBmffParseException] — never an `IndexOutOfBoundsException`, never an
 * `OutOfMemoryError`, never a `StackOverflowError`. That is the contract this package documents, and
 * a property is the only honest way to hold a contract about *all* the inputs.
 *
 * ## The seeds
 *
 * jqwik prints the seed of a failing example, and that seed is the regression test: fix the defect
 * and the seed is pinned in this class. While the properties hold, there is no seed to pin — and the
 * number of tries is what decides how much of the space was looked at.
 */
class IsoBmffParserProperties {
    /** One box's bytes, header included. */
    private fun boxOf(
        type: String,
        payload: ByteArray,
    ): ByteArray =
        Buffer()
            .writeInt(8 + payload.size)
            .write(type.toByteArray(Charsets.US_ASCII))
            .write(payload)
            .readByteArray()

    private fun concat(vararg parts: ByteArray): ByteArray =
        Buffer().apply { parts.forEach(::write) }.readByteArray()

    /** The only exception this package is allowed to let out. */
    private fun assertDomainException(
        thrown: Throwable,
        what: String,
    ) {
        assertInstanceOf(
            IsoBmffParseException::class.java,
            thrown,
            "$what dejó escapar ${thrown::class.java.name}: ${thrown.message}",
        )
    }

    @Property(tries = 300)
    fun `a random header never escapes the domain`(
        @ForAll bytes: ByteArray,
    ) {
        val thrown =
            runCatching {
                IsoBmffHeader.read(Buffer().write(bytes))
            }.exceptionOrNull()
        if (thrown != null) {
            assertDomainException(thrown, "la cabecera")
        }
    }

    @Property(tries = 300)
    fun `a box that declares a random size never escapes the domain`(
        @ForAll declaredSize: Int,
        @ForAll payload: ByteArray,
    ) {
        // The declared size is what a hostile file lies about, and the payload is what it hides
        // behind the lie.
        val box =
            Buffer()
                .writeInt(declaredSize)
                .write("mdat".toByteArray(Charsets.US_ASCII))
                .write(payload)
                .readByteArray()
        val thrown =
            runCatching {
                IsoBmffBox.read(Buffer().write(box))
            }.exceptionOrNull()
        if (thrown != null) {
            assertDomainException(thrown, "la caja")
        }
    }

    @Property(tries = 300)
    fun `a random walk never escapes the domain`(
        @ForAll bytes: ByteArray,
    ) {
        val thrown =
            runCatching {
                IsoBmffTreeReader(Buffer().write(bytes)).walk().forEach { it.type }
            }.exceptionOrNull()
        if (thrown != null) {
            assertDomainException(thrown, "el recorrido")
        }
    }

    @Property(tries = 300)
    fun `a moov with a random payload never escapes the domain`(
        @ForAll payload: ByteArray,
    ) {
        val file = concat(boxOf("moov", payload), boxOf("mdat", ByteArray(16)))
        val thrown =
            runCatching {
                IsoBmffFileSanitizer.sanitize(Buffer().write(file), Buffer())
            }.exceptionOrNull()
        if (thrown != null) {
            assertDomainException(thrown, "el saneador")
        }
    }
}
