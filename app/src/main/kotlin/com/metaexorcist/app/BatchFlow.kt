package com.metaexorcist.app

/** What the screen has to do next after files were picked or the modal was answered. */
sealed interface BatchStep {
    /** Nothing to do: no files, or the batch was cancelled. */
    data object Idle : BatchStep

    /** One modal for the whole batch, with the message explaining what will happen. */
    data class AskConfirmation(
        val message: String,
    ) : BatchStep

    /** The user can now pick the destination folder for these files. */
    data class ChooseDestination(
        val ids: List<String>,
    ) : BatchStep
}

/**
 * The consent flow of a batch (specs S8 and S9), without Android.
 *
 * It remembers the files picked and decides whether the single confirmation modal is needed. The
 * saved omission only applies to [SaveMode.COPY]; in replacement mode the answer is always yes,
 * because a consent given in the past does not cover deleting a new photo.
 *
 * Cancelling forgets the batch entirely and returns [BatchStep.Idle]: nothing is left to pick a
 * destination for, so nothing is opened, read, written or cleaned.
 */
class BatchFlow(
    private val settings: ConsentSettings,
    private val mode: SaveMode = SaveMode.COPY,
) {
    private var pending: List<String> = emptyList()

    /** Records the picked files and says whether the modal is needed. */
    fun picked(ids: List<String>): BatchStep {
        pending = ids
        if (ids.isEmpty()) return BatchStep.Idle
        return if (needsConfirmation()) {
            BatchStep.AskConfirmation(CONFIRMATION.count(ids.size, mode))
        } else {
            BatchStep.ChooseDestination(ids)
        }
    }

    /** The user accepted the modal; the next step is choosing the destination folder. */
    fun accepted(): BatchStep =
        if (pending.isEmpty()) {
            BatchStep.Idle
        } else {
            BatchStep.ChooseDestination(pending)
        }

    /** The user cancelled: the batch is forgotten and no work remains. */
    fun cancelled(): BatchStep {
        pending = emptyList()
        return BatchStep.Idle
    }

    /** Returns the files to clean once the destination is chosen, and consumes the batch. */
    fun destinationChosen(): List<String> = pending.also { pending = emptyList() }

    /** Whether this run has to ask. S9: the saved omission never applies to replacement. */
    fun needsConfirmation(): Boolean =
        mode != SaveMode.COPY || !settings.isSkipConfirmationEnabled()
}

/** The words of the single confirmation modal, honest about what the chosen mode does. */
object CONFIRMATION {
    fun count(
        count: Int,
        mode: SaveMode,
    ): String {
        val files = if (count == 1) "1 archivo" else "$count archivos"
        return when (mode) {
            SaveMode.COPY ->
                "Se quitarán los metadatos de $files y se guardará una copia limpia de cada uno. " +
                    "Los originales no se modifican."
            SaveMode.REPLACEMENT ->
                "Se quitarán los metadatos de $files y se reemplazará el contenido original de cada " +
                    "uno. Esto no se puede deshacer."
        }
    }
}
