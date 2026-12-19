package com.metaexorcist.app

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The restore decision of a saved pending batch, without Bundle or Uri: awaiting folder wins over
 * the confirmation modal, an undismissed recovery notice is shown alone or above the modal, and an
 * idle restore clears the pending files.
 */
class BatchRestoreTest {
    private class FakeSettings(
        var skip: Boolean,
    ) : ConsentSettings {
        override fun isSkipConfirmationEnabled(): Boolean = skip

        override fun setSkipConfirmationEnabled(skip: Boolean) {
            this.skip = skip
        }
    }

    private val ids = listOf("content://in/a", "content://in/b")
    private val notice =
        "La aplicación se cerró durante una limpieza anterior: comprueba «a.jpg»; " +
            "puede estar incompleto o sin limpiar."

    @Test
    fun `awaiting folder restores idle or the recovery notice and keeps the pending files`() {
        val idle =
            BatchRestore.restore(
                ids,
                SaveMode.COPY,
                awaitingFolder = true,
                recoveryNotice = null,
                settings = FakeSettings(skip = false),
            )

        assertEquals(MainState.Idle, idle.state)
        assertEquals(ids, idle.pendingIds, "the folder result still needs the saved files")

        val withNotice =
            BatchRestore.restore(
                ids,
                SaveMode.COPY,
                awaitingFolder = true,
                recoveryNotice = notice,
                settings = FakeSettings(skip = false),
            )

        assertEquals(MainState.Done(notice), withNotice.state)
        assertEquals(ids, withNotice.pendingIds)
    }

    @Test
    fun `the confirmation modal is restored alone or after the recovery notice`() {
        val step = BatchFlow(FakeSettings(false), SaveMode.COPY).picked(ids) as BatchStep.AskConfirmation

        val alone =
            BatchRestore.restore(
                ids,
                SaveMode.COPY,
                awaitingFolder = false,
                recoveryNotice = null,
                settings = FakeSettings(skip = false),
            )

        assertEquals(MainState.Confirming(step.message), alone.state)
        assertEquals(ids, alone.pendingIds)

        val withNotice =
            BatchRestore.restore(
                ids,
                SaveMode.COPY,
                awaitingFolder = false,
                recoveryNotice = notice,
                settings = FakeSettings(skip = false),
            )

        assertEquals(MainState.Confirming("$notice\n\n${step.message}"), withNotice.state)
    }

    @Test
    fun `replacement still asks after restore even when the copy omission is saved`() {
        val restored =
            BatchRestore.restore(
                ids,
                SaveMode.REPLACEMENT,
                awaitingFolder = false,
                recoveryNotice = notice,
                settings = FakeSettings(skip = true),
            )

        val message = (restored.state as MainState.Confirming).message
        assertTrue(message.startsWith("$notice\n\n"), message)
        assertTrue(message.contains("reemplazará"), message)
        assertEquals(ids, restored.pendingIds)
        assertEquals(BatchStep.ChooseDestination(ids), restored.flow.accepted())
    }

    @Test
    fun `an empty pending batch is cleared and shows idle or the recovery notice`() {
        val idle =
            BatchRestore.restore(
                emptyList(),
                SaveMode.COPY,
                awaitingFolder = false,
                recoveryNotice = null,
                settings = FakeSettings(skip = false),
            )

        assertEquals(MainState.Idle, idle.state)
        assertTrue(idle.pendingIds.isEmpty())

        val withNotice =
            BatchRestore.restore(
                emptyList(),
                SaveMode.COPY,
                awaitingFolder = false,
                recoveryNotice = notice,
                settings = FakeSettings(skip = false),
            )

        assertEquals(MainState.Done(notice), withNotice.state)
        assertTrue(withNotice.pendingIds.isEmpty())
    }

    @Test
    fun `skipping confirmation without a folder wait restores idle and keeps the files for the picker`() {
        val restored =
            BatchRestore.restore(
                ids,
                SaveMode.COPY,
                awaitingFolder = false,
                recoveryNotice = null,
                settings = FakeSettings(skip = true),
            )

        assertEquals(MainState.Idle, restored.state)
        assertEquals(ids, restored.pendingIds)
        assertEquals(BatchStep.ChooseDestination(ids), restored.flow.accepted())
    }
}
