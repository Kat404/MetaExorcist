package com.metaexorcist.app

import com.metaexorcist.core.SanitizationException
import okio.Sink
import okio.Source
import okio.buffer
import okio.sink
import java.io.File
import java.io.IOException

/** The provider operations copy mode needs, so the transaction itself stays Android-free and testable. */
interface CopyGateway {
    fun mimeType(inputId: String): String?

    fun createOutput(
        mime: String,
        name: String,
    ): String?

    fun openInput(inputId: String): Source?

    fun writeOutput(
        outputId: String,
        staging: File,
    ): Boolean

    fun deleteOutput(outputId: String): Boolean

    fun displayName(outputId: String): String
}

/**
 * Copy-mode cleaning transaction (A2a + A3/A5): the engine always produces the clean bytes in a
 * private staging file, and only a fully successful clean is copied into the destination document.
 * An engine failure therefore never leaves a partially sanitized document that looks clean; when
 * the empty created document cannot even be deleted, the failure says so.
 *
 * The transaction is pure JVM and takes its provider operations through [CopyGateway], so the
 * failure and cancellation paths are covered without a device.
 */
class CopyFile(
    private val cleaner: CleanFile,
    private val recovery: RecoveryTracker,
    private val newStagingFile: () -> File,
    private val isCancelled: () -> Boolean = { false },
    private val log: (Throwable) -> Unit = {},
) {
    data class Outcome(
        val outputName: String,
        val result: CleanResult,
    )

    fun run(
        inputLabel: String,
        requestedName: String,
        existing: MutableSet<String>,
        gateway: CopyGateway,
    ): Outcome {
        if (isCancelled()) return Outcome(requestedName, cancelledResult())
        val mime =
            try {
                gateway.mimeType(inputLabel) ?: FALLBACK_MIME
            } catch (failure: Throwable) {
                return Outcome(requestedName, UserMessage.failed(failure, log))
            }
        if (isCancelled()) return Outcome(requestedName, cancelledResult())
        val creationId = "creating:" + System.nanoTime()
        if (!recovery.markPending(creationId, requestedName)) {
            return Outcome(requestedName, recordFailure())
        }
        if (isCancelled()) {
            recovery.clear(creationId)
            return Outcome(requestedName, cancelledResult())
        }
        val outputId =
            try {
                gateway.createOutput(mime, requestedName)
            } catch (failure: Throwable) {
                recovery.clear(creationId)
                return Outcome(requestedName, UserMessage.failed(failure, log))
            } ?: run {
                recovery.clear(creationId)
                return Outcome(
                    requestedName,
                    UserMessage.failed(
                        SanitizationException.ReadFailed(IllegalStateException("Could not create $requestedName")),
                    ),
                )
            }
        val actualName = gateway.displayName(outputId).takeIf { it.isNotBlank() } ?: requestedName
        val recoveryId = outputId
        if (!recovery.markPending(recoveryId, actualName)) {
            existing += actualName
            return finishUnrecorded(outputId, actualName, recoveryId, existing, creationId, gateway)
        }
        recovery.clear(creationId)
        existing += actualName
        if (isCancelled()) {
            return finishFailure(outputId, actualName, recoveryId, existing, cancelledResult(), gateway)
        }
        val staging =
            try {
                newStagingFile()
            } catch (failure: Throwable) {
                return finishFailure(
                    outputId,
                    actualName,
                    recoveryId,
                    existing,
                    UserMessage.failed(failure, log),
                    gateway,
                )
            }
        try {
            val cleaned =
                cleaner.run(
                    openInput = {
                        gateway.openInput(inputLabel)
                            ?: throw SanitizationException.ReadFailed(
                                IllegalStateException("Could not open input: $inputLabel"),
                            )
                    },
                    openOutput = { staging.sink().buffer() },
                )
            if (cleaned is CleanResult.Failed) {
                return finishFailure(outputId, actualName, recoveryId, existing, cleaned, gateway)
            }
            if (isCancelled()) {
                return finishFailure(outputId, actualName, recoveryId, existing, cancelledResult(), gateway)
            }
            if (!gateway.writeOutput(outputId, staging)) {
                val failure =
                    UserMessage.failed(SanitizationException.ReadFailed(IOException("Could not write output")))
                return finishFailure(outputId, actualName, recoveryId, existing, failure, gateway)
            }
            recovery.clear(recoveryId)
            return Outcome(actualName, cleaned)
        } finally {
            staging.delete()
        }
    }

    private fun finishUnrecorded(
        outputId: String,
        actualName: String,
        recoveryId: String,
        existing: MutableSet<String>,
        creationId: String,
        gateway: CopyGateway,
    ): Outcome {
        val failure = recordFailure()
        val deleted = runCatching { gateway.deleteOutput(outputId) }.getOrDefault(false)
        if (deleted) {
            recovery.clear(recoveryId)
            recovery.clear(creationId)
            existing -= actualName
            return Outcome(actualName, failure)
        }
        return Outcome(
            actualName,
            CleanResult.Failed(
                "${failure.message}\nNo se ha podido borrar el archivo de salida sin resultado: $actualName.",
                domain = true,
            ),
        )
    }

    private fun finishFailure(
        outputId: String,
        actualName: String,
        recoveryId: String,
        existing: MutableSet<String>,
        failure: CleanResult.Failed,
        gateway: CopyGateway,
    ): Outcome {
        val deleted = runCatching { gateway.deleteOutput(outputId) }.getOrDefault(false)
        if (deleted) {
            recovery.clear(recoveryId)
            existing -= actualName
            return Outcome(actualName, failure)
        }
        return Outcome(
            actualName,
            CleanResult.Failed(
                "${failure.message}\nNo se ha podido borrar el archivo de salida sin resultado: $actualName.",
                failure.domain,
            ),
        )
    }

    private fun cancelledResult(): CleanResult.Failed =
        UserMessage.failed(SanitizationException.ReadFailed(IllegalStateException("Cancelled")))

    private fun recordFailure(): CleanResult.Failed =
        CleanResult.Failed(
            "No se ha podido guardar el registro de recuperación, así que no se ha limpiado nada.",
            domain = true,
        )

    private companion object {
        const val FALLBACK_MIME = "application/octet-stream"
    }
}
