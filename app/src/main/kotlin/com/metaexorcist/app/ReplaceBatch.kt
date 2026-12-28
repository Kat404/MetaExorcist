package com.metaexorcist.app

import com.metaexorcist.core.SanitizationException
import okio.Sink
import okio.Source
import java.io.File

/** The provider operations replacement mode needs, so the batch loop stays Android-free. */
interface ReplaceGateway {
    fun displayName(inputId: String): String

    fun openInput(inputId: String): Source?

    fun openOutput(inputId: String): Sink?
}

/**
 * Replacement batch loop (A4 + A6), without Android.
 *
 * Each chosen document is overwritten in place through [ReplaceFile], one at a time, with a
 * recovery record held only while its write is in flight. A record that cannot be saved skips the
 * file without touching it, cancellation stops the loop and leaves the rest untouched, and a
 * cancelled batch publishes no done summary. Starting the batch acknowledges the previous notice
 * through [RecoveryTracker.beginWork], exactly like copy mode.
 */
class ReplaceBatch(
    private val replacer: ReplaceFile,
    private val recovery: RecoveryTracker,
    private val newStagingFile: () -> File,
    private val isCancelled: () -> Boolean = { false },
) {
    /** The items of the last completed batch, including their engine reports. */
    var lastItems: List<BatchItem> = emptyList()
        private set

    /**
     * Replaces [inputIds] through [gateway] and returns the [BatchSummary], or null when the batch
     * was cancelled before it could be reported as done.
     */
    fun run(
        inputIds: List<String>,
        gateway: ReplaceGateway,
    ): String? {
        recovery.beginWork()
        lastItems = emptyList()
        val items = mutableListOf<BatchItem>()
        var index = 0
        while (index < inputIds.size && !isCancelled()) {
            val inputId = inputIds[index++]
            val inputName = gateway.displayName(inputId)
            if (!recovery.markPending(inputId, inputName)) {
                items += BatchItem(inputName, RecoveryTracker.recordFailure(), inputName)
            } else if (isCancelled()) {
                recovery.clear(inputId)
                break
            } else {
                val result =
                    replacer.run(
                        newTempFile = newStagingFile,
                        openInput = {
                            gateway.openInput(inputId)
                                ?: throw SanitizationException.ReadFailed(
                                    IllegalStateException("Could not open input: $inputId"),
                                )
                        },
                        openOutput = {
                            if (isCancelled()) null else gateway.openOutput(inputId)
                        },
                    )
                recovery.clear(inputId)
                items += BatchItem(inputName, result, inputName)
            }
        }
        if (isCancelled()) return null
        lastItems = items
        return BatchSummary.of(items)
    }
}
