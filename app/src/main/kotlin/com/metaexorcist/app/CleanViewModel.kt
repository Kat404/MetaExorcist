package com.metaexorcist.app

import android.app.Application
import android.content.ContentResolver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import com.metaexorcist.core.SanitizationException
import okio.buffer
import okio.sink
import okio.source
import java.io.File
import java.io.IOException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/** What the single-file screen shows; kept in the ViewModel so a rotation keeps the run and result. */
sealed interface ScreenState {
    data object Idle : ScreenState

    data object Cleaning : ScreenState

    data class Done(
        val message: String,
    ) : ScreenState
}

/**
 * Owns the single-file cleaning pass and its result across configuration changes.
 *
 * The clean bytes are produced in a private temporary file first and copied to the provider only
 * after the facade accepted the cleaning verdict, so a refused file never sends its original
 * metadata bytes to the provider. The recovery record is keyed by the output URI and persisted with
 * a durable write before cleaning starts, so a process death mid-run is reported on the next start.
 */
class CleanViewModel(
    application: Application,
) : AndroidViewModel(application) {
    private val worker: ExecutorService = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val cleaner = CleanFile(log = { Log.e(TAG, "Unexpected cleaning failure", it) })
    private val recovery = RecoveryTracker(PreferencesPendingRecords(application))

    /** The current screen state; read on the main thread. */
    var state: ScreenState = ScreenState.Idle
        private set

    /** Listener installed by the current Activity between onStart and onStop. */
    var onState: ((ScreenState) -> Unit)? = null

    init {
        recovery.initialNotice()?.let { state = ScreenState.Done(it) }
    }

    /** Starts one pass from the chosen input to the chosen output document. */
    fun start(
        resolver: ContentResolver,
        inputUri: Uri,
        outputUri: Uri,
        outputName: String,
    ) {
        if (state is ScreenState.Cleaning) return
        publish(ScreenState.Cleaning)
        val recoveryId = outputUri.toString()
        val cache = getApplication<Application>().cacheDir
        worker.execute {
            recovery.beginWork()
            if (!recovery.markPending(recoveryId, outputName)) {
                publish(ScreenState.Done(RECORD_FAILED))
                return@execute
            }
            val temporary =
                try {
                    File.createTempFile("metaexorcist-", ".tmp", cache)
                } catch (failure: Throwable) {
                    val message = UserMessage.of(SanitizationException.ReadFailed(failure))
                    publish(ScreenState.Done(failAndDiscard(resolver, outputUri, outputName, recoveryId, message)))
                    return@execute
                }
            try {
                val cleaned =
                    cleaner.run(
                        openInput = {
                            resolver.openInputStream(inputUri)?.source()
                                ?: throw SanitizationException.ReadFailed(
                                    IllegalStateException("Could not open input: $inputUri"),
                                )
                        },
                        openOutput = { temporary.sink().buffer() },
                    )
                if (cleaned is CleanResult.Failed) {
                    publish(ScreenState.Done(failAndDiscard(resolver, outputUri, outputName, recoveryId, cleaned.message)))
                    return@execute
                }
                if (!writeToDocument(resolver, outputUri, temporary)) {
                    val message = UserMessage.of(SanitizationException.ReadFailed(IOException("Could not write output")))
                    publish(ScreenState.Done(failAndDiscard(resolver, outputUri, outputName, recoveryId, message)))
                    return@execute
                }
                recovery.clear(recoveryId)
                publish(ScreenState.Done((cleaned as CleanResult.Cleaned).message))
            } finally {
                temporary.delete()
            }
        }
    }

    private fun writeToDocument(
        resolver: ContentResolver,
        outputUri: Uri,
        temporary: File,
    ): Boolean =
        try {
            val sink = resolver.openOutputStream(outputUri)?.sink() ?: return false
            temporary.source().use { source ->
                sink.buffer().use { output -> output.writeAll(source) }
            }
            true
        } catch (_: Throwable) {
            false
        }

    private fun failAndDiscard(
        resolver: ContentResolver,
        outputUri: Uri,
        outputName: String,
        recoveryId: String,
        failureMessage: String,
    ): String {
        val deleted = runCatching { DocumentsContract.deleteDocument(resolver, outputUri) }.getOrDefault(false)
        if (deleted) {
            recovery.clear(recoveryId)
            return failureMessage
        }
        return "$failureMessage\nNo se ha podido borrar el archivo de salida sin resultado: $outputName."
    }

    private fun publish(next: ScreenState) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            state = next
            onState?.invoke(next)
        } else {
            main.post {
                state = next
                onState?.invoke(next)
            }
        }
    }

    override fun onCleared() {
        worker.shutdownNow()
        super.onCleared()
    }

    private companion object {
        const val TAG = "MetaExorcist"
        const val RECORD_FAILED =
            "No se ha podido guardar el registro de recuperación, así que no se ha limpiado nada."
    }
}
