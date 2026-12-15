package com.metaexorcist.app

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * The suggested name for the cleaned copy, spec S7 of `odd/tasks/core-and-app.md`:
 * `<nombre>-cleaned.<ext>`, numbered when the name already carries the suffix so another run's copy
 * is never overwritten.
 */
class OutputNameTest {
    @Test
    fun `adds the cleaned suffix before the extension`() {
        assertEquals("foto-cleaned.jpg", OutputName.suggest("foto.jpg"))
        assertEquals("video-cleaned.mp4", OutputName.suggest("video.mp4"))
    }

    @Test
    fun `keeps only the last extension`() {
        assertEquals("archive.tar-cleaned.gz", OutputName.suggest("archive.tar.gz"))
    }

    @Test
    fun `a file without extension keeps its whole name`() {
        assertEquals("sin_extension-cleaned", OutputName.suggest("sin_extension"))
        assertEquals(".oculto-cleaned", OutputName.suggest(".oculto"))
    }

    @Test
    fun `a name that already has the suffix is numbered instead of repeated`() {
        assertEquals("foto-cleaned-2.jpg", OutputName.suggest("foto-cleaned.jpg"))
        assertEquals("foto-cleaned-3.jpg", OutputName.suggest("foto-cleaned-2.jpg"))
    }

    @Test
    fun `suffix numbering survives int overflow instead of resetting or going negative`() {
        assertEquals("foto-cleaned-2147483647.jpg", OutputName.suggest("foto-cleaned-2147483646.jpg"))
        assertEquals("foto-cleaned-2147483648.jpg", OutputName.suggest("foto-cleaned-2147483647.jpg"))
        assertEquals("foto-cleaned-2147483649.jpg", OutputName.suggest("foto-cleaned-2147483648.jpg"))
        assertEquals(
            "foto-cleaned-2147483649.jpg",
            OutputName.suggest("foto-cleaned-2147483648.jpg"),
            "un sufijo mayor que Int.MAX no se parsea como ausente",
        )
    }

    @Test
    fun `available numbers a copy when the folder already has the suggested name`() {
        assertEquals("foto-cleaned.jpg", OutputName.available("foto.jpg", emptySet()))
        assertEquals("foto-cleaned-2.jpg", OutputName.available("foto.jpg", setOf("foto-cleaned.jpg")))
        assertEquals(
            "foto-cleaned-3.jpg",
            OutputName.available("foto.jpg", setOf("foto-cleaned.jpg", "foto-cleaned-2.jpg")),
        )
        assertEquals(
            "archive.tar-cleaned-3.gz",
            OutputName.available(
                "archive.tar.gz",
                setOf("archive.tar-cleaned.gz", "archive.tar-cleaned-2.gz"),
            ),
        )
    }

    @Test
    fun `available continues from an already suffixed input`() {
        assertEquals("foto-cleaned-2.jpg", OutputName.available("foto-cleaned.jpg", emptySet()))
        assertEquals(
            "foto-cleaned-3.jpg",
            OutputName.available("foto-cleaned.jpg", setOf("foto-cleaned-2.jpg")),
        )
        assertEquals("foto-cleaned-4.jpg", OutputName.available("foto-cleaned-3.jpg", emptySet()))
        assertEquals(
            "foto-cleaned-5.jpg",
            OutputName.available("foto-cleaned-3.jpg", setOf("foto-cleaned-4.jpg")),
        )
    }

    @Test
    fun `available increments past int max instead of resetting the sequence`() {
        assertEquals(
            "foto-cleaned-2147483649.jpg",
            OutputName.available("foto-cleaned-2147483647.jpg", setOf("foto-cleaned-2147483648.jpg")),
        )
    }
}
