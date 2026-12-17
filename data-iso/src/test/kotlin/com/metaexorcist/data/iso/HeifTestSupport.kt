package com.metaexorcist.data.iso

import okio.Buffer
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.assertThrows

internal fun List<ByteArray>.withReplaced(
    index: Int,
    value: ByteArray,
): List<ByteArray> = toMutableList().apply { this[index] = value }

/** Shared builders and route assertions for the HEIC test classes. */
internal object HeifTestSupport {
    val imageBytes = "IMAGE-PAYLOAD-0123456789".toByteArray()
    val exifBytes = "EXIF-GPS-SECRET-BYTES".toByteArray()

    fun sanitizeStreaming(bytes: ByteArray): ByteArray {
        val output = Buffer()
        assertTrue(
            IsoHeifFileSanitizer.sanitizeReporting(Buffer().write(bytes), output),
            "a valid HEIC must report as cleaned",
        )
        return output.readByteArray()
    }

    fun sanitizeSeekable(bytes: ByteArray): ByteArray {
        val output = Buffer()
        assertTrue(
            IsoHeifFileSanitizer.sanitizeSeekableReporting(HeicBytesInput(bytes), output),
            "a valid HEIC must report as cleaned",
        )
        return output.readByteArray()
    }

    fun sanitizeBothRoutes(bytes: ByteArray): ByteArray {
        val streaming = sanitizeStreaming(bytes)
        val seekable = sanitizeSeekable(bytes)
        assertArrayEquals(streaming, seekable, "both reading routes must produce identical bytes")
        return streaming
    }

    fun assertRejectedBothRoutes(
        bytes: ByteArray,
        fragment: String,
    ) {
        val streaming = assertThrows<IsoBmffParseException> { sanitizeStreaming(bytes) }
        val seekable = assertThrows<IsoBmffParseException> { sanitizeSeekable(bytes) }
        assertTrue(
            streaming.message.orEmpty().contains(fragment),
            "streaming refusal '${streaming.message}' should mention '$fragment'",
        )
        assertTrue(
            seekable.message.orEmpty().contains(fragment),
            "seekable refusal '${seekable.message}' should mention '$fragment'",
        )
        assertEquals(streaming.message, seekable.message, "both routes must refuse the same way")
    }

    fun validChildren(imageOffset: Long): List<ByteArray> =
        listOf(
            HeicTestData.hdlr(),
            HeicTestData.iloc(
                version = 0,
                entries =
                    listOf(
                        TestIlocItem(
                            1,
                            0,
                            extents = listOf(TestExtent(offset = imageOffset, length = imageBytes.size.toLong())),
                        ),
                        TestIlocItem(
                            2,
                            0,
                            extents =
                                listOf(
                                    TestExtent(
                                        offset = imageOffset + imageBytes.size,
                                        length = exifBytes.size.toLong(),
                                    ),
                                ),
                        ),
                    ),
            ),
            HeicTestData.iinf(
                listOf(
                    HeicTestData.infe(1, "hvc1", hidden = true),
                    HeicTestData.infe(2, "Exif", hidden = true),
                ),
            ),
            HeicTestData.iref(0, listOf(TestRef("cdsc", 2, listOf(1)))),
        )

    fun validHeic(): ByteArray = metaThenMdat { offset -> validChildren(offset) }

    fun mutatedHeic(transform: (List<ByteArray>, Long) -> List<ByteArray>): ByteArray =
        metaThenMdat { offset -> transform(validChildren(offset), offset) }

    fun metaThenMdat(
        mdatPayload: ByteArray = HeicTestData.concat(imageBytes, exifBytes),
        metaCount: Int = 1,
        buildChildren: (Long) -> List<ByteArray>,
    ): ByteArray {
        val placeholder = HeicTestData.meta(buildChildren(0))
        val firstMdatPayload = HeicTestData.ftyp().size.toLong() + placeholder.size.toLong() * metaCount + 8
        val meta = HeicTestData.meta(buildChildren(firstMdatPayload))
        val parts = mutableListOf(HeicTestData.ftyp())
        repeat(metaCount) { parts += meta }
        parts += HeicTestData.mdat(mdatPayload)
        return HeicTestData.concat(*parts.toTypedArray())
    }
}
