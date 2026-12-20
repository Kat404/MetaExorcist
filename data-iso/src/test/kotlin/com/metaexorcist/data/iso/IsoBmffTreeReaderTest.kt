package com.metaexorcist.data.iso

import com.metaexorcist.testing.SyntheticFixtures
import okio.Buffer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/**
 * Wire-format tests for the streaming walk in [IsoBmffTreeReader] per ISO/IEC 14496-12 section 4.2.
 *
 * The walk never materializes a payload, so every fixture here is built around that one invariant:
 * opaque box payloads are filled with bytes that would parse as a valid box header if the reader
 * ever descended into them. A reader that read `mdat`, or that let a `size == 0` box run past its
 * container boundary, therefore turns those decoys into extra nodes and fails the sequence
 * assertions below rather than passing quietly.
 */
class IsoBmffTreeReaderTest {
    /** Writes a box header exactly as the wire does: `size` then `type`, both unnormalized. */
    private fun wire(
        size: Long,
        type: String,
        payload: ByteArray = ByteArray(0),
    ): ByteArray =
        Buffer()
            .writeInt(size.toInt())
            .write(type.toByteArray(Charsets.ISO_8859_1))
            .write(payload)
            .readByteArray()

    private fun box(
        type: String,
        payload: ByteArray = ByteArray(0),
    ): ByteArray = wire((HEADER + payload.size).toLong(), type, payload)

    private fun walk(
        wire: ByteArray,
        maxDepth: Int = IsoBmffTreeReader.DEFAULT_MAX_DEPTH,
    ): List<IsoBmffBoxNode> =
        IsoBmffTreeReader(Buffer().write(wire), maxDepth)
            .walk()
            .asSequence()
            .toList()

    /** A payload that decodes as a well-formed `free` box if the reader ever parses it as one. */
    private fun decoy(): ByteArray = wire(HEADER.toLong(), "free")

    @Nested
    inner class TopLevel {
        @Test
        fun `walks a flat sequence of sibling boxes`() {
            val stream =
                box("ftyp", ByteArray(8)) +
                    box("free") +
                    box("moov") +
                    box("mdat", ByteArray(16))

            val nodes = walk(stream)

            assertEquals(listOf("ftyp", "free", "moov", "mdat"), nodes.map { it.type })
            assertEquals(listOf(1, 1, 1, 1), nodes.map { it.depth })
            assertTrue(nodes.all { it.parent == null }, "top-level boxes have no parent")
            assertEquals(listOf(16L, 8L, 8L, 24L), nodes.map { it.declaredSize })
        }

        @Test
        fun `reports the depth and parent of a box nested in containers`() {
            val stream = box("trak", box("mdia"))
            val moov = box("moov", stream)

            val nodes = walk(box("ftyp", ByteArray(8)) + moov)

            assertEquals(listOf("ftyp", "moov", "trak", "mdia"), nodes.map { it.type })
            assertEquals(listOf(1, 1, 2, 3), nodes.map { it.depth })
            assertNull(nodes[0].parent)
            assertEquals("moov", nodes[2].parent?.type)
            assertEquals("moov", nodes[3].parent?.parent?.type)
            assertNull(nodes[3].parent?.parent?.parent)
        }

        @Test
        fun `does not descend into mdat and never reads its payload`() {
            // The decoy is a real `free` header: reading the payload would surface it as a node.
            val mdat = box("mdat", decoy() + ByteArray(4096) { 0x7F })
            val stream = box("ftyp", ByteArray(8)) + mdat + box("moov", box("trak"))

            val nodes = walk(stream)

            assertEquals(listOf("ftyp", "mdat", "moov", "trak"), nodes.map { it.type })
            assertFalse(nodes[1].isContainer, "mdat must never be treated as a container")
            // The sibling after the multi-kilobyte payload is still found, so the skip was byte-exact.
            assertNull(nodes[2].parent, "the box following mdat must be read from the right offset")
        }

        @Test
        fun `walks a box that declares a 64-bit largesize`() {
            val payload = ByteArray(32) { 0x5A }
            val largesize = 16L + payload.size
            val large =
                Buffer()
                    .writeInt(1)
                    .write("mdat".toByteArray(Charsets.ISO_8859_1))
                    .writeLong(largesize)
                    .write(payload)
                    .readByteArray()

            val nodes = walk(large + box("free"))

            assertEquals(listOf("mdat", "free"), nodes.map { it.type })
            assertEquals(1L, nodes[0].declaredSize)
            assertFalse(nodes[0].extendsToEnd)
        }

        @Test
        fun `size zero at the top level extends to the end of the stream`() {
            val stream = box("ftyp", ByteArray(8)) + wire(0, "mdat", decoy() + ByteArray(64) { 0x41 })

            val nodes = walk(stream)

            // A `size == 0` box swallows its decoy payload; the walk then ends with the stream.
            assertEquals(listOf("ftyp", "mdat"), nodes.map { it.type })
            assertTrue(nodes[1].extendsToEnd, "size zero must be reported as running to the end")
            assertEquals(0L, nodes[1].declaredSize)
        }
    }

    @Nested
    inner class Containers {
        @Test
        fun `size zero inside a container stops at the container boundary`() {
            // `free` claims to run to the end of its scope, but its scope is `trak`, not the file.
            val trak = box("trak", wire(0, "free", ByteArray(64) { 0x41 }))
            val moov = box("moov", trak + box("mvhd"))

            val nodes = walk(moov)

            assertEquals(listOf("moov", "trak", "free", "mvhd"), nodes.map { it.type })
            assertEquals(listOf(1, 2, 3, 2), nodes.map { it.depth })
            assertTrue(nodes[2].extendsToEnd)
            assertEquals("trak", nodes[2].parent?.type)
            assertEquals("moov", nodes[3].parent?.type)
        }

        @Test
        fun `an empty container yields no children`() {
            val nodes = walk(box("moov") + box("free"))

            assertEquals(listOf("moov", "free"), nodes.map { it.type })
            assertTrue(nodes[0].isContainer, "moov is a known container type")
        }

        @Test
        fun `descends into every declared container type`() {
            val containerTypes = IsoBmffTreeReader.CONTAINER_TYPES.sorted()

            containerTypes.forEach { type ->
                val nodes = walk(box(type, box("free")))

                assertEquals(listOf(type, "free"), nodes.map { it.type }, "$type must be descended into")
                assertTrue(nodes[0].isContainer, "$type must be reported as a container")
            }
        }
    }

    /**
     * The `meta` box is the one container whose payload starts differently depending on who wrote
     * the file: ISO/IEC 14496-12 makes it a FullBox, so four bytes of version and flags come before
     * the children, while QuickTime writes the children straight away.
     */
    @Nested
    inner class MetaBox {
        /** The version/flags field that ISO/IEC 14496-12 writes in front of a `meta`'s children. */
        private val versionFlags = byteArrayOf(0, 0, 0, 0)

        @Test
        fun `reads the children of a meta written in ISO style`() {
            val meta = box("meta", versionFlags + box("hdlr", ByteArray(20)) + box("ilst"))

            val nodes = walk(box("moov", meta))

            assertEquals(listOf("moov", "meta", "hdlr", "ilst"), nodes.map { it.type })
            assertEquals(listOf(1, 2, 3, 3), nodes.map { it.depth })
        }

        @Test
        fun `reads the children of a meta written in QuickTime style`() {
            // No version/flags field in front: the children start at the first byte of the payload.
            val meta = box("meta", box("hdlr", ByteArray(20)) + box("ilst"))

            val nodes = walk(box("moov", meta))

            assertEquals(listOf("moov", "meta", "hdlr", "ilst"), nodes.map { it.type })
        }

        /**
         * A QuickTime `meta` whose first child claims a size of zero.
         *
         * That child opens with four zeros, exactly like a version/flags field, so a reader that
         * tells the two layouts apart by those four bytes alone reads it as an ISO `meta`, swallows
         * the rest of the container as an impossible box, and refuses a file it used to read.
         */
        @Test
        fun `reads a QuickTime meta whose first child claims a size of zero`() {
            val meta = box("meta", wire(0, "hdlr", ByteArray(12)))

            val nodes = walk(box("moov", meta))

            assertEquals(listOf("moov", "meta", "hdlr"), nodes.map { it.type })
            assertTrue(nodes[2].extendsToEnd, "a size of zero means the child runs to the end of its scope")
        }

        /** A FullBox declares a version, and the format allows more than the zero. */
        @Test
        fun `reads the children of an ISO meta that declares a version of one`() {
            val meta = box("meta", byteArrayOf(1, 0, 0, 0) + box("hdlr", ByteArray(20)) + box("ilst"))

            val nodes = walk(box("moov", meta))

            assertEquals(listOf("moov", "meta", "hdlr", "ilst"), nodes.map { it.type })
        }

        /**
         * A `meta` with nothing in it, right in front of a box that declares a size of zero.
         *
         * Reading the empty payload as a version/flags field would take four bytes from the sibling
         * behind it, and leave the container with a negative rest.
         */
        @Test
        fun `reads a meta with an empty payload without a negative rest`() {
            val nodes = walk(box("moov", box("meta") + wire(0, "free", ByteArray(4))))

            assertEquals(listOf("moov", "meta", "free"), nodes.map { it.type })
        }

        @Test
        fun `the real fixture's meta yields its children instead of swallowing them`() {
            val nodes = walk(SyntheticFixtures.bytes("moov-metadata.mp4"))

            val metas = nodes.filter { it.type == "meta" }
            assertTrue(metas.isNotEmpty(), "the fixture must contain a meta box")
            metas.forEach { meta ->
                val children = nodes.filter { it.parent === meta }
                assertTrue(
                    children.any { it.type == "hdlr" },
                    "the meta at depth ${meta.depth} must yield its children, not swallow them",
                )
            }
        }
    }

    @Nested
    inner class MalformedInput {
        @Test
        fun `rejects a box whose declared size runs past the available bytes`() {
            assertThrows<IsoBmffParseException> {
                walk(wire(4096, "free", ByteArray(4)))
            }
        }

        @Test
        fun `rejects a container whose declared size exceeds the available bytes`() {
            val failure =
                assertThrows<IsoBmffParseException> {
                    walk(wire(40, "moov"))
                }

            assertTrue(failure.message.orEmpty().isNotBlank(), "exception must explain what went wrong")
        }

        @Test
        fun `rejects a truncated child box inside a container`() {
            // Seven bytes of container payload: half a header, so no box can start there.
            val container = box("moov", byteArrayOf(0x00, 0x00, 0x00, 0x18, 0x74, 0x72, 0x61))

            assertThrows<IsoBmffParseException> { walk(container) }
        }

        @Test
        fun `rejects a child whose declared size runs past its container boundary`() {
            val container = box("moov", wire(64, "trak"))

            assertThrows<IsoBmffParseException> { walk(container) }
        }

        @Test
        fun `rejects a truncated top-level header`() {
            val failure =
                assertThrows<IsoBmffParseException> {
                    walk(wire(24, "moov").copyOf(3))
                }

            assertTrue(failure.message.orEmpty().isNotBlank(), "exception must explain what went wrong")
        }

        @Test
        fun `rejects a child whose extended header overflows its container`() {
            // A `size == 0` `uuid` needs a 24-byte header but `moov` only holds 20, so resolving its
            // payload against the container would be negative. The `free` sibling sits outside `moov`
            // so the header read succeeds anyway and only the boundary check can stop it.
            val uuidHeader = wire(0, "uuid") + ByteArray(16) { 0x11 }
            val stream = box("moov", uuidHeader.copyOf(20)) + box("free")

            assertThrows<IsoBmffParseException> { walk(stream) }
        }
    }

    @Nested
    inner class DepthLimit {
        /** [depth] nested `moov` containers wrapped around a single `mdat` leaf. */
        private fun nested(depth: Int): ByteArray =
            (1 until depth).fold(box("mdat")) { inner, _ -> box("moov", inner) }

        @Test
        fun `accepts nesting exactly at the depth limit`() {
            val nodes = walk(nested(IsoBmffTreeReader.DEFAULT_MAX_DEPTH))

            assertEquals(IsoBmffTreeReader.DEFAULT_MAX_DEPTH, nodes.size)
            assertEquals(IsoBmffTreeReader.DEFAULT_MAX_DEPTH, nodes.last().depth)
        }

        @Test
        fun `rejects nesting beyond the depth limit`() {
            val failure =
                assertThrows<IsoBmffParseException> {
                    walk(nested(IsoBmffTreeReader.DEFAULT_MAX_DEPTH + 8))
                }

            assertTrue(failure.message.orEmpty().isNotBlank(), "exception must explain what went wrong")
        }
    }

    private companion object {
        const val HEADER = 8
    }
}
