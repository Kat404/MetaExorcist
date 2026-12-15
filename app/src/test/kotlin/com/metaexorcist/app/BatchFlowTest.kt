package com.metaexorcist.app

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The consent flow of a batch, without Android: when the modal is asked, when the saved omission lets
 * the batch go straight to the destination picker, and what cancelling leaves behind.
 */
class BatchFlowTest {
    private class FakeSettings(
        var skip: Boolean,
    ) : ConsentSettings {
        override fun isSkipConfirmationEnabled(): Boolean = skip

        override fun setSkipConfirmationEnabled(skip: Boolean) {
            this.skip = skip
        }
    }

    @Test
    fun `copy mode asks once for the whole batch with the count`() {
        val flow = BatchFlow(FakeSettings(skip = false))

        val step = flow.picked(listOf("a", "b", "c"))

        assertTrue(step is BatchStep.AskConfirmation, "modo copia sin omisión pregunta")
        val message = (step as BatchStep.AskConfirmation).message
        assertTrue(message.contains("3 archivos"), "la modal dice cuántos: $message")
        assertEquals(BatchStep.ChooseDestination(listOf("a", "b", "c")), flow.accepted())
    }

    @Test
    fun `the modal warns that replacement overwrites the original and cannot be undone`() {
        val flow = BatchFlow(FakeSettings(skip = false), SaveMode.REPLACEMENT)

        val message = (flow.picked(listOf("a", "b")) as BatchStep.AskConfirmation).message

        assertTrue(message.contains("reemplazará"), "dice que reemplaza: $message")
        assertTrue(message.contains("no se puede deshacer"), "avisa de que es irreversible: $message")
        assertFalse(message.contains("no se modifican"), "no miente sobre el original: $message")
    }

    @Test
    fun `only copy mode asks for a destination folder`() {
        assertTrue(SaveMode.COPY.asksForFolder)
        assertFalse(SaveMode.REPLACEMENT.asksForFolder, "S10: replacement no pide carpeta ni barre")
    }

    @Test
    fun `the modal wording changes for a single file`() {
        val flow = BatchFlow(FakeSettings(skip = false))

        val message = (flow.picked(listOf("a")) as BatchStep.AskConfirmation).message

        assertTrue(message.contains("1 archivo"), "singular: $message")
        assertFalse(message.contains("1 archivos"), "sin plural falso: $message")
    }

    @Test
    fun `skip in copy mode goes straight to the destination picker`() {
        val flow = BatchFlow(FakeSettings(skip = true))

        assertEquals(BatchStep.ChooseDestination(listOf("a", "b")), flow.picked(listOf("a", "b")))
        assertFalse(flow.needsConfirmation())
    }

    @Test
    fun `skip never applies to replacement mode`() {
        val flow = BatchFlow(FakeSettings(skip = true), mode = SaveMode.REPLACEMENT)

        assertTrue(
            flow.picked(listOf("a")) is BatchStep.AskConfirmation,
            "S9: el consentimiento pasado no vale para borrar una foto nueva",
        )
        assertTrue(flow.needsConfirmation())
    }

    @Test
    fun `cancel is an absolute no-op - nothing remains to pick or clean`() {
        val flow = BatchFlow(FakeSettings(skip = false))
        flow.picked(listOf("a", "b"))

        assertEquals(BatchStep.Idle, flow.cancelled())
        assertEquals(BatchStep.Idle, flow.accepted(), "aceptar tras cancelar no abre una tanda vacía")
        assertTrue(flow.destinationChosen().isEmpty(), "tras cancelar no queda nada que limpiar")
    }

    @Test
    fun `an empty selection does nothing`() {
        val flow = BatchFlow(FakeSettings(skip = false))

        assertEquals(BatchStep.Idle, flow.picked(emptyList()))
        assertTrue(flow.destinationChosen().isEmpty())
    }

    @Test
    fun `choosing a destination consumes the batch`() {
        val flow = BatchFlow(FakeSettings(skip = true))
        flow.picked(listOf("a"))

        assertEquals(listOf("a"), flow.destinationChosen())
        assertTrue(flow.destinationChosen().isEmpty(), "la tanda se consume una sola vez")
    }
}
