package com.metaexorcist.app

import android.app.Application
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import com.metaexorcist.core.SanitizationException
import okio.sink
import okio.source
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/** What the screen shows; kept in the ViewModel so rotation keeps the batch, modal and result. */
sealed interface MainState {
    data object Idle : MainState

    data class Confirming(
        val message: String,
    ) : MainState

    data class Cleaning(
        val text: String,
    ) : MainState

    data class Done(
        val report: String,
    ) : MainState
}

/**
 * Owns the batch flow, the single worker and its outcomes across configuration changes.
 *
 * The Activity only carries out SAF plumbing and renders [state]. Keeping the flow and the worker
 * here means a rotation while the modal, the folder picker or the batch is open neither forgets the
 * picked files nor starts a second worker that could create documents in the same folder with a
 * stale name snapshot. When the Activity is really finished (not rotated) [onCleared] stops the
 * worker and its cancellation flag prevents further documents from being created.
 *
 * Copy batches (A3 + A5) write into a chosen folder; replacement batches (A4 + A6) act only on the
 * chosen files and overwrite them via [ReplaceFile], never sweeping a folder.
 */
class MainViewModel(
    application: Application,
) : AndroidViewModel(application) {
    private val resolver = application.contentResolver
    private val cacheDir = application.cacheDir
    private val worker: ExecutorService = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val cleaner = CleanFile(log = { Log.e(TAG, "Unexpected cleaning failure", it) })
    private val replacer = ReplaceFile(log = { Log.e(TAG, "Unexpected replacement failure", it) })
    private val recovery = RecoveryTracker(PreferencesPendingRecords(application))

    private var flow: BatchFlow? = null
    private var batchMode: SaveMode = SaveMode.COPY
    private var pendingUris: Map<String, Uri> = emptyMap()

    @Volatile
    private var cancelled: Boolean = false

    /** The current screen state; read on the main thread. */
    var state: MainState = MainState.Idle
        private set

    /** Listener installed by the current Activity between onStart and onStop. */
    var onState: ((MainState) -> Unit)? = null

    init {
        recovery.initialNotice()?.let { state = MainState.Done(it) }
    }

    /**
     * Records the picked files. Returns true when the Activity has to launch the destination folder
     * picker; false when the modal is now showing or there was nothing to do.
     */
    fun filesPicked(
        uris: List<Uri>,
        mode: SaveMode,
        settings: ConsentSettings,
    ): Boolean {
        cancelled = false
        batchMode = mode
        val batchFlow = BatchFlow(settings, mode)
        flow = batchFlow
        pendingUris = uris.associateBy { it.toString() }
        return when (val step = batchFlow.picked(uris.map { it.toString() })) {
            is BatchStep.AskConfirmation -> {
                publish(MainState.Confirming(step.message))
                false
            }
            is BatchStep.ChooseDestination -> startDestination(step.ids)
            BatchStep.Idle -> {
                pendingUris = emptyMap()
                publish(MainState.Idle)
                false
            }
        }
    }

    /** Accepts the modal. Returns true when the Activity has to launch the destination folder picker. */
    fun accept(): Boolean {
        val batchFlow = flow ?: return false
        return when (val step = batchFlow.accepted()) {
            is BatchStep.ChooseDestination -> startDestination(step.ids)
            BatchStep.Idle -> {
                pendingUris = emptyMap()
                publish(MainState.Idle)
                false
            }
            is BatchStep.AskConfirmation -> false
        }
    }

    /** Cancels the modal: the batch is forgotten and nothing else happens (A5). */
    fun cancel() {
        flow?.cancelled()
        pendingUris = emptyMap()
        publish(MainState.Idle)
    }

    /** Called with the destination folder the user chose, or null if they backed out. */
    fun destinationChosen(tree: Uri?) {
        if (tree == null) {
            flow?.cancelled()
            pendingUris = emptyMap()
            publish(MainState.Done("No se ha elegido ninguna carpeta, así que no se ha cambiado nada."))
            return
        }
        val ids = flow?.destinationChosen() ?: emptyList()
        val uris = ids.mapNotNull { pendingUris[it] }
        pendingUris = emptyMap()
        if (uris.isEmpty()) {
            publish(MainState.Idle)
            return
        }
        publish(MainState.Cleaning(CLEANING))
        worker.execute { copyBatch(tree, uris) }
    }

    /** Copy asks for a destination folder; replacement acts only on the files already chosen (S10). */
    private fun startDestination(ids: List<String>): Boolean {
        if (batchMode.asksForFolder) {
            publish(MainState.Idle)
            return true
        }
        val uris = ids.mapNotNull { pendingUris[it] }
        pendingUris = emptyMap()
        if (uris.isEmpty()) {
            publish(MainState.Idle)
            return false
        }
        publish(MainState.Cleaning(CLEANING))
        worker.execute { replaceLoop(uris) }
        return false
    }

    /** Replaces only the chosen documents in place; no folder is queried or swept (S10). */
    private fun replaceLoop(inputUris: List<Uri>) {
        val items = mutableListOf<BatchItem>()
        for (inputUri in inputUris) {
            if (cancelled) break
            val inputName = displayName(inputUri)
            recovery.markPending(inputName)
            val result =
                replacer.run(
                    newTempFile = { File.createTempFile("metaexorcist-", ".tmp", cacheDir) },
                    openInput = {
                        resolver.openInputStream(inputUri)?.source()
                            ?: throw SanitizationException.ReadFailed(
                                IllegalStateException("Could not open input: $inputUri"),
                            )
                    },
                    openOutput = { resolver.openOutputStream(inputUri, "wt")?.sink() },
                )
            recovery.clear(inputName)
            items += BatchItem(inputName, result, inputName)
        }
        publish(MainState.Done(BatchSummary.of(items)))
    }

    private fun copyBatch(
        treeUri: Uri,
        inputUris: List<Uri>,
    ) {
        val rootId = DocumentsContract.getTreeDocumentId(treeUri)
        val parent = DocumentsContract.buildDocumentUriUsingTree(treeUri, rootId)
        val existing = existingNames(treeUri, rootId)
        val items = mutableListOf<BatchItem>()
        for (inputUri in inputUris) {
            if (cancelled) break
            val inputName = displayName(inputUri)
            val outputName = OutputName.available(inputName, existing)
            val result = cleanInto(parent, inputUri, outputName, existing)
            items += BatchItem(inputName, result, outputName)
        }
        publish(MainState.Done(BatchSummary.of(items)))
    }

    private fun cleanInto(
        parent: Uri,
        inputUri: Uri,
        outputName: String,
        existing: MutableSet<String>,
    ): CleanResult {
        recovery.markPending(outputName)
        val outputUri =
            try {
                val mime = resolver.getType(inputUri) ?: FALLBACK_MIME
                DocumentsContract.createDocument(resolver, parent, mime, outputName)
            } catch (failure: Throwable) {
                recovery.clear(outputName)
                val translated = asDomain(failure)
                return CleanResult.Failed(UserMessage.of(translated), UserMessage.isDomain(translated))
            } ?: run {
                recovery.clear(outputName)
                return CleanResult.Failed(
                    UserMessage.of(SanitizationException.ReadFailed(IllegalStateException("Could not create $outputName"))),
                    domain = true,
                )
            }
        // The document exists even if cleaning fails later; the next file must not reuse its name.
        existing += outputName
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
        if (result !is CleanResult.Failed) {
            recovery.clear(outputName)
            return result
        }
        // A failed run must not leave an empty or partial "-cleaned" document behind.
        val deleted = runCatching { DocumentsContract.deleteDocument(resolver, outputUri) }.getOrDefault(false)
        if (deleted) {
            recovery.clear(outputName)
            existing -= outputName
            return result
        }
        // The leftover stays in the recovery record so the next start can name it.
        return CleanResult.Failed(
            "${result.message}\nNo se ha podido borrar el archivo de salida sin resultado: $outputName.",
            result.domain,
        )
    }

    private fun asDomain(failure: Throwable): Throwable =
        if (failure is SanitizationException) failure else SanitizationException.ReadFailed(failure)

    private fun existingNames(
        treeUri: Uri,
        rootId: String,
    ): MutableSet<String> {
        val names = mutableSetOf<String>()
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, rootId)
        runCatching {
            resolver
                .query(
                    children,
                    arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                    null,
                    null,
                    null,
                )?.use { cursor ->
                    val column = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                    if (column >= 0) {
                        while (cursor.moveToNext()) cursor.getString(column)?.let(names::add)
                    }
                }
        }
        return names
    }

    private fun displayName(uri: Uri): String {
        // A misbehaving provider can throw from query(); that must not crash the screen with a raw
        // exception. When it cannot say the name, the URI's last segment is a safe fallback.
        val fromProvider =
            runCatching {
                resolver
                    .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                    ?.use { cursor ->
                        if (cursor.moveToFirst()) {
                            val column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                            if (column >= 0) cursor.getString(column) else null
                        } else {
                            null
                        }
                    }
            }.getOrNull()
        return fromProvider?.takeIf { it.isNotBlank() }
            ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
            ?: "archivo"
    }

    private fun publish(next: MainState) {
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
        cancelled = true
        worker.shutdownNow()
        super.onCleared()
    }

    private companion object {
        const val TAG = "MetaExorcist"
        const val FALLBACK_MIME = "application/octet-stream"
        const val CLEANING = "Limpiando…"
    }
}
