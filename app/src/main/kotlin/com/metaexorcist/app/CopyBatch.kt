package com.metaexorcist.app

/** The provider operations copy-batch mode needs per input, so the batch loop stays Android-free. */
interface CopyBatchGateway {
    fun displayName(inputId: String): String

    fun gateway(inputId: String): CopyGateway
}

/**
 * Copy batch loop (A2a + A3/A5), without Android.
 *
 * The destination folder's existing names are injected so [OutputName.available] numbers each copy
 * past the files already there and past the copies created earlier in the same batch. Each input is
 * cleaned through [CopyFile]; cancellation between inputs stops the loop without reporting a done
 * summary.
 */
class CopyBatch(
    private val copyFile: CopyFile,
    private val isCancelled: () -> Boolean = { false },
) {
    /** The items of the last completed batch, including their engine reports. */
    var lastItems: List<BatchItem> = emptyList()
        private set

    /**
     * Cleans [inputIds] into the injected [existing] names and returns the [BatchSummary], or null
     * when the batch was cancelled before it could be reported as done.
     */
    fun run(
        inputIds: List<String>,
        existing: MutableSet<String>,
        gateway: CopyBatchGateway,
    ): String? {
        lastItems = emptyList()
        val items = mutableListOf<BatchItem>()
        for (inputId in inputIds) {
            if (isCancelled()) break
            val inputName = gateway.displayName(inputId)
            val requestedName = OutputName.available(inputName, existing)
            val outcome = copyFile.run(inputId, requestedName, existing, gateway.gateway(inputId))
            items += BatchItem(inputName, outcome.result, outcome.outputName)
        }
        if (isCancelled()) return null
        lastItems = items
        return BatchSummary.of(items)
    }
}
