package com.metaexorcist.app

import android.content.ContentResolver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.util.Log
import androidx.lifecycle.ViewModel
import com.metaexorcist.core.SanitizationException
import okio.sink
import okio.source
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
 * The Activity only wires SAF and renders [state]; the worker, the running pass and the result live
 * here, so rotating while the picker or the pass is open neither loses the selection nor starts a
 * second run nor throws the result away. The resolver passed to [start] is the application's, never
 * an Activity's: this object outlives the screen.
 *
 * If the pass fails after `CreateDocument` already created the destination, the empty or partial
 * document is deleted. When the provider refuses the delete, the message names the document so the
 * user knows it remains and can remove it.
 */
class CleanViewModel : ViewModel() {
    private val worker: ExecutorService = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val cleaner = CleanFile(log = { Log.e(TAG, "Unexpected cleaning failure", it) })

    /** The current screen state; read on the main thread. */
    var state: ScreenState = ScreenState.Idle
        private set

    /** Listener installed by the current Activity between onStart and onStop. */
    var onState: ((ScreenState) -> Unit)? = null

    /** Starts one pass from the chosen input to the chosen output document. */
    fun start(
        resolver: ContentResolver,
        inputUri: Uri,
        outputUri: Uri,
        outputName: String,
    ) {
        if (state is ScreenState.Cleaning) return
        publish(ScreenState.Cleaning)
        worker.execute {
            val result =
                cleaner.run(
                    openInput = {
                        resolver.openInputStream(inputUri)?.source()
                            ?: throw SanitizationException.ReadFailed(
                                IllegalStateException("Could not open input: $inputUri"),
                            )
                    },
                    openOutput = {
                        resolver.openOutputStream(outputUri)?.sink()
                            ?: throw SanitizationException.ReadFailed(
                                IllegalStateException("Could not open output: $outputUri"),
                            )
                    },
                )
            publish(
                when (result) {
                    is CleanResult.Cleaned -> ScreenState.Done(result.message)
                    is CleanResult.Failed -> ScreenState.Done(discardFailedOutput(resolver, outputUri, outputName, result.message))
                },
            )
        }
    }

    private fun discardFailedOutput(
        resolver: ContentResolver,
        outputUri: Uri,
        outputName: String,
        failureMessage: String,
    ): String {
        val deleted = runCatching { DocumentsContract.deleteDocument(resolver, outputUri) }.getOrDefault(false)
        return if (deleted) {
            failureMessage
        } else {
            "$failureMessage\nNo se ha podido borrar el archivo de salida sin resultado: $outputName."
        }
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
    }
}
