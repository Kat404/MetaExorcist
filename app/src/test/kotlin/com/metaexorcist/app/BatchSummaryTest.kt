package com.metaexorcist.app

import com.metaexorcist.core.SanitizationException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * What the user reads when a whole batch ends: how many files were cleaned, how many of how many,
 * and which file failed with which domain message — never a raw exception.
 */
class BatchSummaryTest {
    @Test
    fun `all cleaned says how many files`() {
        val message =
            BatchSummary.of(
                listOf(
                    BatchItem("a.mp4", CleanResult.Cleaned("ok")),
                    BatchItem("b.mp4", CleanResult.Cleaned("ok")),
                ),
            )

        assertTrue(message.contains("2 archivos"), "dice cuántos: $message")
    }

    @Test
    fun `one cleaned uses singular`() {
        val message = BatchSummary.of(listOf(BatchItem("a.mp4", CleanResult.Cleaned("ok"))))

        assertTrue(message.contains("1 archivo"), "singular: $message")
        assertFalse(message.contains("1 archivos"), "sin plural falso: $message")
    }

    @Test
    fun `partial failures count and name each failing file with its domain message`() {
        val failed =
            CleanResult.Failed(
                UserMessage.of(SanitizationException.MalformedFile(IllegalStateException("x"))),
                domain = true,
            )

        val message =
            BatchSummary.of(
                listOf(
                    BatchItem("foto.jpg", CleanResult.Cleaned("ok")),
                    BatchItem("roto.mp4", failed),
                ),
            )

        assertTrue(message.contains("1 de 2"), "dice cuántos de cuántos: $message")
        assertTrue(message.contains("roto.mp4"), "nombra el que falló: $message")
        assertTrue(message.contains(failed.message), "conserva el mensaje del dominio: $message")
    }

    @Test
    fun `a skipped replacement is named with its reason and counts as not cleaned`() {
        val skipped = CleanResult.Skipped(UserMessage.notWritable())

        val message =
            BatchSummary.of(
                listOf(
                    BatchItem("foto.jpg", CleanResult.Cleaned("ok")),
                    BatchItem("solo-lectura.mp4", skipped),
                ),
            )

        assertTrue(message.contains("1 de 2"), "dice cuántos de cuántos: $message")
        assertTrue(message.contains("solo-lectura.mp4"), "nombra el que se saltó: $message")
        assertTrue(message.contains(UserMessage.notWritable()), "informa del motivo: $message")
    }

    @Test
    fun `duplicate display names are distinguished by ordinal and output name`() {
        val failed =
            CleanResult.Failed(
                UserMessage.of(SanitizationException.MalformedFile(IllegalStateException("x"))),
                domain = true,
            )
        val malformedAgain =
            CleanResult.Failed(
                UserMessage.of(SanitizationException.MalformedFile(IllegalStateException("y"))),
                domain = true,
            )

        val message =
            BatchSummary.of(
                listOf(
                    BatchItem("foto.jpg", CleanResult.Cleaned("ok"), "foto-cleaned.jpg"),
                    BatchItem("foto.jpg", failed, "foto-cleaned-2.jpg"),
                    BatchItem("foto.jpg", malformedAgain, "foto-cleaned-3.jpg"),
                ),
            )

        assertTrue(
            message.contains("2. foto.jpg -> foto-cleaned-2.jpg"),
            "el fallo se identifica por posición y salida: $message",
        )
        assertTrue(
            message.contains("3. foto.jpg -> foto-cleaned-3.jpg"),
            "el segundo fallo también: $message",
        )
    }

    @Test
    fun `no files is not a lie about cleaning`() {
        assertEquals("No se ha seleccionado ningún archivo.", BatchSummary.of(emptyList()))
    }

    @Test
    fun `an unexpected failure stays generic in the summary`() {
        val message =
            BatchSummary.of(
                listOf(
                    BatchItem(
                        "a.mp4",
                        CleanResult.Failed(UserMessage.of(IllegalStateException("RAW_STACK")), domain = false),
                    ),
                ),
            )

        assertFalse(message.contains("RAW_STACK"), "el resumen no filtra el rastro de la excepción: $message")
        assertTrue(message.contains("a.mp4"), "pero sí nombra el archivo: $message")
    }
}
