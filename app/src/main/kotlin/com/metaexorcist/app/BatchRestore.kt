package com.metaexorcist.app

/**
 * The pure restore decision of a saved pending batch, without `Bundle` or `Uri`.
 *
 * Restoring recovers the consent flow, the pending identities that remain and the screen state:
 * awaiting the destination folder wins over a pending confirmation; an undismissed recovery notice
 * is shown alone or above the confirmation modal; and an idle flow clears the pending files.
 */
object BatchRestore {
    /** What a restored pending batch keeps for the ViewModel. */
    data class Restored(
        val flow: BatchFlow,
        val state: MainState,
        val pendingIds: List<String>,
    )

    /** Restores [pendingIds] for [mode], reading [awaitingFolder] and [recoveryNotice]. */
    fun restore(
        pendingIds: List<String>,
        mode: SaveMode,
        awaitingFolder: Boolean,
        recoveryNotice: String?,
        settings: ConsentSettings,
    ): Restored {
        val flow = BatchFlow(settings, mode)
        val step = flow.picked(pendingIds)
        val state =
            when {
                awaitingFolder -> if (recoveryNotice != null) MainState.Done(recoveryNotice) else MainState.Idle
                step is BatchStep.AskConfirmation ->
                    MainState.Confirming(
                        if (recoveryNotice != null) "$recoveryNotice\n\n${step.message}" else step.message,
                    )
                else -> if (recoveryNotice != null) MainState.Done(recoveryNotice) else MainState.Idle
            }
        val kept = if (!awaitingFolder && step is BatchStep.Idle) emptyList() else pendingIds
        return Restored(flow, state, kept)
    }
}
