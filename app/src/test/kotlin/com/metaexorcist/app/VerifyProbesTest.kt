package com.metaexorcist.app

import com.metaexorcist.core.SanitizationException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Regression probes returned by the independent verifier of A3 + A5 (2026-12-14): they pin the
 * naming, consent, cancel and summary contracts on edge cases beyond the unit's own tests.
 */
class VerifyProbesTest {
    private class FakeSettings(
        var skip: Boolean,
    ) : ConsentSettings {
        override fun isSkipConfirmationEnabled() = skip

        override fun setSkipConfirmationEnabled(skip: Boolean) {
            this.skip = skip
        }
    }

    @Test
    fun `S5 available handles plain multi-dot leading-dot no-ext and filling gaps`() {
        assertEquals("foto-cleaned.jpg", OutputName.available("foto.jpg", emptySet()))
        assertEquals("archive.tar-cleaned.gz", OutputName.available("archive.tar.gz", emptySet()))
        assertEquals(".oculto-cleaned", OutputName.available(".oculto", emptySet()))
        assertEquals("sin-cleaned", OutputName.available("sin", emptySet()))
        assertEquals("foto-cleaned-2.jpg", OutputName.available("foto.jpg", setOf("foto-cleaned.jpg")))
        assertEquals(
            "foto-cleaned-4.jpg",
            OutputName.available("foto.jpg", setOf("foto-cleaned.jpg", "foto-cleaned-2.jpg", "foto-cleaned-3.jpg")),
        )
        assertEquals(
            "foto-cleaned-2.jpg",
            OutputName.available("foto.jpg", setOf("foto-cleaned.jpg", "foto-cleaned-3.jpg")),
        )
        assertEquals("foto-cleaned.jpg", OutputName.available("foto.jpg", setOf("other.jpg")))
    }

    @Test
    fun `S5 available never returns a name already present and sequential batch names are unique`() {
        val existing = mutableSetOf("foto-cleaned.jpg", "foto-cleaned-2.jpg", "foto-cleaned-5.jpg")
        val produced = mutableListOf<String>()
        repeat(10) {
            val n = OutputName.available("foto.jpg", existing)
            assertFalse(n in existing, "collision: $n")
            existing += n
            produced += n
        }
        assertEquals(produced.distinct(), produced, "unique batch names: $produced")
        assertEquals("foto-cleaned-3.jpg", produced.first())
        assertEquals("foto-cleaned-4.jpg", produced[1])
        assertEquals("foto-cleaned-6.jpg", produced[2])
    }

    @Test
    fun `S5 weird suffixes and names do not hang or crash`() {
        val names =
            listOf(
                "foto-cleaned.jpg", "foto-cleaned-2.jpg", "foto-cleaned-.jpg",
                "foto.tar.gz", ".oculto", "sin_extension", "foto.", "-cleaned.jpg", "a-cleaned-x.jpg",
                "foto-cleaned-0002.jpg",
            )
        for (n in names) {
            val r = OutputName.available(n, setOf(OutputName.suggest(n)))
            assertTrue(r.isNotEmpty())
            assertFalse(r in setOf(OutputName.suggest(n)))
        }
        val huge = OutputName.available("foto-cleaned-99999999999999999999.jpg", emptySet())
        assertEquals("foto-cleaned-100000000000000000000.jpg", huge)
        assertEquals("foto-cleaned--cleaned.jpg", OutputName.suggest("foto-cleaned-.jpg"))
        assertEquals("foto-cleaned-2.jpg", OutputName.suggest("foto-cleaned.jpg"))
    }

    @Test
    fun `S4 S8 S9 policy and cancel transitions`() {
        assertEquals(
            BatchStep.ChooseDestination(listOf("a", "b")),
            BatchFlow(FakeSettings(true)).picked(listOf("a", "b")),
        )
        assertTrue(BatchFlow(FakeSettings(false)).picked(listOf("a")) is BatchStep.AskConfirmation)
        for (skip in listOf(true, false)) {
            val f = BatchFlow(FakeSettings(skip), SaveMode.REPLACEMENT)
            assertTrue(f.picked(listOf("a")) is BatchStep.AskConfirmation)
            assertTrue(f.picked(listOf("a", "b")) is BatchStep.AskConfirmation)
        }
        val f = BatchFlow(FakeSettings(false))
        assertTrue(f.picked(listOf("a")) is BatchStep.AskConfirmation)
        assertEquals(BatchStep.Idle, f.picked(emptyList()))
        assertTrue(f.destinationChosen().isEmpty())
        f.picked(listOf("a", "b"))
        assertEquals(BatchStep.Idle, f.cancelled())
        assertEquals(BatchStep.Idle, f.cancelled())
        assertTrue(f.destinationChosen().isEmpty())
        f.picked(listOf("x"))
        assertEquals(BatchStep.ChooseDestination(listOf("x")), f.accepted())
        assertEquals(listOf("x"), f.destinationChosen())
        assertTrue(f.destinationChosen().isEmpty())
        f.picked(listOf("z"))
        f.cancelled()
        assertEquals(BatchStep.Idle, f.accepted(), "aceptar tras cancelar no reabre una tanda vacía")
    }

    @Test
    fun `S2 summary counts all-failed, singular and no raw exception`() {
        val malformed =
            CleanResult.Failed(UserMessage.of(SanitizationException.MalformedFile(IllegalStateException("RAW"))), true)
        val read =
            CleanResult.Failed(UserMessage.of(SanitizationException.ReadFailed(IllegalStateException("RAW2"))), true)
        val unexpected = CleanResult.Failed(UserMessage.of(IllegalStateException("RAW3")), false)
        val msg =
            BatchSummary.of(
                listOf(
                    BatchItem("a.mp4", malformed),
                    BatchItem("b.mp4", read),
                    BatchItem("c.mp4", unexpected),
                ),
            )
        assertTrue(msg.contains("0 de 3 archivos"), msg)
        assertTrue(msg.contains("a.mp4"), msg)
        assertTrue(msg.contains("b.mp4"), msg)
        assertTrue(msg.contains("c.mp4"), msg)
        assertFalse(msg.contains("RAW"), msg)
        assertTrue(msg.contains(malformed.message), msg)
        assertTrue(msg.contains(unexpected.message), msg)
        assertEquals(
            "Se han limpiado los metadatos de 1 archivo.",
            BatchSummary.of(listOf(BatchItem("a", CleanResult.Cleaned("ok")))),
        )
        assertEquals("No se ha seleccionado ningún archivo.", BatchSummary.of(emptyList()))
    }
}
