package com.metaexorcist.data.iso

import com.metaexorcist.testing.SyntheticFixtures
import okio.Buffer
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Closes findings R3-003, R3-004 and R3-005 of the native review of `ISO-1.3`.
 *
 * All three are about a test that cannot fail when it should, or about a hazard that is documented
 * instead of handled. None of them was wrong code in the engine; two were a green test that proved
 * less than it looked, and one was a real trap waiting for the wrong file.
 */
class IsoBmffFindingsTest {
    /**
     * A box header, in whichever of the three declared forms the caller asks for.
     *
     * R3-005 said the hand-built boxes always wrote a 32-bit `size`, so no run ever mixed the
     * `largesize` and `uuid` variants. This is the builder that can, and the run below is the proof.
     */
    private fun box(
        type: String,
        payload: ByteArray = ByteArray(0),
        extendedType: ByteArray? = null,
        forceLargesize: Boolean = false,
    ): ByteArray {
        val headerSize = if (forceLargesize) LARGESIZE_HEADER_SIZE else IsoBmffBox.HEADER_SIZE
        val fixed = headerSize + (extendedType?.size ?: 0) + payload.size
        val header = Buffer()
        if (forceLargesize) {
            header.writeInt(LARGE_MARKER)
        } else {
            header.writeInt(fixed)
        }
        header.write(type.toByteArray(Charsets.US_ASCII))
        if (forceLargesize) header.writeLong(fixed.toLong())
        if (extendedType != null) header.write(extendedType)
        return header.write(payload).readByteArray()
    }

    // ── R3-003 · atar los números ───────────────────────────────────────────────────────────────

    /**
     * The absolute offset of every top-level box **type** in a real fixture, read from the file rather
     * than accumulated from the parser's own `size` fields.
     *
     * This is the half `IsoBmffFileSanitizerTest` could not assert: that test advanced a cursor by the
     * declared sizes the parser returned and then read the type it expected at that offset, so both
     * ends of the equality came from the same source. It catches a `size` misread and nothing else.
     *
     * These offsets were measured with `grep -abo` on the generated files, not produced by this code.
     * If one of them fails, **the fixture changed, not the parser**: the bytes of a synthetic fixture
     * are a function of the toolchain that made it, and FFmpeg 9.x and the CI image do not agree.
     */
    @Test
    fun `R3-003 top-level box types sit at the offsets the file really has`() {
        val expected =
            mapOf(
                "moov-after-mdat.mp4" to listOf("ftyp" to 4, "free" to 36, "mdat" to 44, "moov" to 3149),
                "moov-metadata.mp4" to listOf("ftyp" to 4, "free" to 36, "mdat" to 44, "moov" to 3149),
                "sei-h264-gps.mp4" to listOf("ftyp" to 4, "free" to 36, "mdat" to 44, "moov" to 3215),
                "sei-mixed-sei.mp4" to listOf("ftyp" to 4, "free" to 36, "mdat" to 44, "moov" to 3218),
                "sei-multichunk.mp4" to listOf("ftyp" to 4, "free" to 36, "mdat" to 44, "moov" to 3215),
                "sei-stz2.mp4" to listOf("ftyp" to 4, "free" to 36, "mdat" to 44, "moov" to 3215),
            )

        expected.forEach { (name, boxes) ->
            val bytes = SyntheticFixtures.bytes(name)
            boxes.forEach { (type, at) ->
                // The exact type, not "one of the types a box could have": seven possibilities were
                // seven chances to let a fixture that drifted pass anyway.
                assertEquals(
                    type,
                    bytes.copyOfRange(at, at + 4).toString(Charsets.ISO_8859_1),
                    "$name: expected '$type' at byte $at but found " +
                        "'${bytes.copyOfRange(at, at + 4).toString(Charsets.ISO_8859_1)}'. " +
                        "If the fixture changed, this is toolchain drift, not a parser bug: the " +
                        "fixtures were made with ${SyntheticFixtures.toolchain()}. Regenerate them " +
                        "with that toolchain, or update the offsets this test pins.",
                )
            }
        }
    }

    // ── R3-004 · size 0 que traga hermanos ───────────────────────────────────────────────────────

    @Test
    fun `R3-004 a size zero box inside a known scope is refused instead of swallowing its siblings`() {
        // `udta` declaring size 0 would absorb `mvhd` behind it, and `ISO-1.4` removes `udta`. The
        // moov sanitizer already refused this; what was missing was the refusal at the layer that
        // knows the scope, so the hazard was documented rather than handled.
        val payload =
            Buffer()
                .write(box("udta", ByteArray(0), declaredSize = 0))
                .write(box("mvhd", ByteArray(20)))
                .readByteArray()

        val failure =
            assertThrows(IsoBmffParseException::class.java) {
                IsoBmffBoxSequence.readAll(Buffer().write(payload), boundedBy = payload.size.toLong())
            }

        assertTrue(failure.message!!.contains("udta"), failure.message!!)
    }

    @Test
    fun `R3-004 an unbounded read still accepts a trailing size zero box`() {
        val payload =
            Buffer()
                .write(box("mvhd", ByteArray(20)))
                .write(box("mdat", ByteArray(0), declaredSize = 0))
                .readByteArray()

        val boxes = IsoBmffBoxSequence.readAll(Buffer().write(payload))

        assertEquals(listOf("mvhd", "mdat"), boxes.map { it.type }, "at the top level size 0 means the end")
    }

    @Test
    fun `R3-004 the moov sanitizer refuses the same file and names the box`() {
        val inner =
            Buffer()
                .write(box("mvhd", ByteArray(20)))
                .write(box("udta", ByteArray(4) { 0x41 }, declaredSize = 0))
                .readByteArray()
        val moov = box("moov", inner)

        val failure = assertThrows(IsoBmffParseException::class.java) { IsoBmffMoovSanitizer.sanitize(moovBox(moov)) }

        assertTrue(failure.message!!.contains("udta"), failure.message!!)
    }

    // ── R3-005 · variantes de cabecera mezcladas ────────────────────────────────────────────────

    @Test
    fun `R3-005 a run mixing plain, largesize and uuid boxes round trips byte for byte`() {
        val uuidPayload = ByteArray(24) { (it * 3).toByte() }
        val original =
            Buffer()
                .write(box("ftyp", byteArrayOf(0x66, 0x74, 0x79, 0x70)))
                .write(box("mdat", ByteArray(24) { (it and 0xFF).toByte() }, forceLargesize = true))
                .write(box("uuid", uuidPayload, extendedType = ByteArray(16) { 0xA5.toByte() }))
                .write(box("moov", ByteArray(12) { 0x11 }))
                .readByteArray()

        val boxes = IsoBmffBoxSequence.readAll(Buffer().write(original))
        val written = Buffer().apply { IsoBmffBoxSequence.writeAll(boxes, this) }.readByteArray()

        assertArrayEquals(original, written)
        assertEquals(listOf("ftyp", "mdat", "uuid", "moov"), boxes.map { it.type })
        assertEquals(40L, boxes[1].largesize, "the mdat in this run must carry a 64-bit largesize")
        assertEquals(16, boxes[2].extendedType?.size, "the uuid box must carry its 16-byte extended type")
    }

    @Test
    fun `R3-005 a uuid box inside a bounded scope keeps its extended type`() {
        val extended = ByteArray(16) { 0x5C.toByte() }
        val payload = Buffer().write(box("uuid", ByteArray(8) { 0x7 }, extendedType = extended)).readByteArray()

        val boxes = IsoBmffBoxSequence.readAll(Buffer().write(payload), boundedBy = payload.size.toLong())

        assertArrayEquals(extended, boxes.single().extendedType)
    }

    private fun moovBox(bytes: ByteArray): IsoBmffBox =
        IsoBmffBox.read(Buffer().write(bytes))

    private fun box(
        type: String,
        payload: ByteArray,
        declaredSize: Int,
    ): ByteArray =
        Buffer()
            .writeInt(declaredSize)
            .write(type.toByteArray(Charsets.US_ASCII))
            .write(payload)
            .readByteArray()

    private companion object {
        /** `size == 1` defers the real length to the 64-bit `largesize` field. */
        const val LARGE_MARKER = 1

        /** `size` + `type` + the 8-byte `largesize`: the header a wide box really has. */
        const val LARGESIZE_HEADER_SIZE = 16
    }
}
