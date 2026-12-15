package com.metaexorcist.app

import android.app.Application
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.provider.OpenableColumns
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
 * stale name snapshot. The pending batch is saved in the instance state so process recreation while
 * the folder picker is open can still finish that batch; when the Activity is really finished,
 * [onCleared] stops the worker and the cancellation flag is checked right before every provider
 * write so no new document is created after teardown.
 *
 * Copy batches (A3 + A5) write into a chosen folder; replacement batches (A4 + A6) act only on the
 * chosen files and overwrite them via [ReplaceFile], never sweeping a folder.
 */
class MainViewModel(
    application: Application,
) : AndroidViewModel(application) {
    private val resolver = application.contentResolver
    private val stagingDir = application.noBackupFilesDir
    private val worker: ExecutorService = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val cleaner = CleanFile(log = { Log.e(TAG, "Unexpected cleaning failure", it) })
    private val replacer = ReplaceFile(log = { Log.e(TAG, "Unexpected replacement failure", it) })
    private val recovery = RecoveryTracker(PreferencesPendingRecords(application))

    @Volatile
    private var recoveryNotice: String? = recovery.initialNotice()

    private var flow: BatchFlow? = null
    private var batchMode: SaveMode = SaveMode.COPY
    private var pendingUris: Map<String, Uri> = emptyMap()
    private var awaitingFolder: Boolean = false

    @Volatile
    private var cancelled: Boolean = false

    /** The current screen state; read on the main thread. */
    var state: MainState = MainState.Idle
        private set

    /** Listener installed by the current Activity between onStart and onStop. */
    var onState: ((MainState) -> Unit)? = null

    init {
        Staging.cleanOrphans(stagingDir)
        recoveryNotice?.let { state = MainState.Done(it) }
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
        awaitingFolder = false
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
        awaitingFolder = false
        publish(MainState.Idle)
    }

    /** Called with the destination folder the user chose, or null if they backed out. */
    fun destinationChosen(tree: Uri?) {
        awaitingFolder = false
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

    /** Saves the pending batch so a recreated process can still finish the picker flow. */
    fun saveState(outState: Bundle) {
        val ids = pendingUris.keys.toList()
        if (ids.isEmpty()) return
        outState.putStringArrayList(KEY_PENDING_IDS, ArrayList(ids))
        outState.putString(KEY_PENDING_MODE, batchMode.name)
        outState.putBoolean(KEY_AWAITING_FOLDER, awaitingFolder)
    }

    /** Restores a pending batch saved before process recreation, before the picker result is handled. */
    fun restoreState(
        saved: Bundle?,
        settings: ConsentSettings,
    ) {
        val ids = saved?.getStringArrayList(KEY_PENDING_IDS) ?: return
        val mode =
            saved.getString(KEY_PENDING_MODE)?.let { stored ->
                runCatching { SaveMode.valueOf(stored) }.getOrDefault(SaveMode.COPY)
            } ?: SaveMode.COPY
        val uris = ids.map(Uri::parse)
        val batchFlow = BatchFlow(settings, mode)
        flow = batchFlow
        batchMode = mode
        pendingUris = uris.associateBy { it.toString() }
        cancelled = false
        val step = batchFlow.picked(ids)
        awaitingFolder = saved.getBoolean(KEY_AWAITING_FOLDER, false)
        val notice = recoveryNotice
        state =
            when {
                awaitingFolder -> if (notice != null) MainState.Done(notice) else MainState.Idle
                step is BatchStep.AskConfirmation ->
                    MainState.Confirming(if (notice != null) "$notice\n\n${step.message}" else step.message)
                else -> {
                    if (step is BatchStep.Idle) pendingUris = emptyMap()
                    if (notice != null) MainState.Done(notice) else MainState.Idle
                }
            }
    }

    /** Copy asks for a destination folder; replacement acts only on the files already chosen (S10). */
    private fun startDestination(ids: List<String>): Boolean {
        if (batchMode.asksForFolder) {
            awaitingFolder = true
            publish(MainState.Idle)
            return true
        }
        awaitingFolder = false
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
        recovery.beginWork()
        recoveryNotice = null
        val items = mutableListOf<BatchItem>()
        for (inputUri in inputUris) {
            if (cancelled) break
            val inputName = displayName(inputUri)
            val recoveryId = inputUri.toString()
            if (!recovery.markPending(recoveryId, inputName)) {
                items += BatchItem(inputName, recordFailure(), inputName)
                continue
            }
            if (cancelled) {
                recovery.clear(recoveryId)
                break
            }
            val result =
                replacer.run(
                    newTempFile = { Staging.newFile(stagingDir) },
                    openInput = {
                        resolver.openInputStream(inputUri)?.source()
                            ?: throw SanitizationException.ReadFailed(
                                IllegalStateException("Could not open input: $inputUri"),
                            )
                    },
                    openOutput = {
                        if (cancelled) {
                            null
                        } else {
                            resolver.openOutputStream(inputUri, "wt")?.sink()
                        }
                    },
                )
            recovery.clear(recoveryId)
            items += BatchItem(inputName, result, inputName)
        }
        if (!cancelled) publish(MainState.Done(BatchSummary.of(items)))
    }

    private fun copyBatch(
        treeUri: Uri,
        inputUris: List<Uri>,
    ) {
        recovery.beginWork()
        recoveryNotice = null
        val rootId = DocumentsContract.getTreeDocumentId(treeUri)
        val parent = DocumentsContract.buildDocumentUriUsingTree(treeUri, rootId)
        val existing = existingNames(treeUri, rootId)
        val items = mutableListOf<BatchItem>()
        for (inputUri in inputUris) {
            if (cancelled) break
            val inputName = displayName(inputUri)
            val requestedName = OutputName.available(inputName, existing)
            val outcome = cleanInto(parent, inputUri, requestedName, existing)
            items += BatchItem(inputName, outcome.result, outcome.outputName)
        }
        if (!cancelled) publish(MainState.Done(BatchSummary.of(items)))
    }

    private data class OutputOutcome(
        val outputName: String,
        val result: CleanResult,
    )

    private fun cleanInto(
        parent: Uri,
        inputUri: Uri,
        requestedName: String,
        existing: MutableSet<String>,
    ): OutputOutcome {
        if (cancelled) return OutputOutcome(requestedName, cancelledResult())
        val mime =
            try {
                resolver.getType(inputUri) ?: FALLBACK_MIME
            } catch (failure: Throwable) {
                val translated = asDomain(failure)
                return OutputOutcome(requestedName, CleanResult.Failed(UserMessage.of(translated), UserMessage.isDomain(translated)))
            }
        if (cancelled) return OutputOutcome(requestedName, cancelledResult())
        val creationId = "creating:" + System.nanoTime()
        if (!recovery.markPending(creationId, requestedName)) {
            return OutputOutcome(requestedName, recordFailure())
        }
        if (cancelled) {
            recovery.clear(creationId)
            return OutputOutcome(requestedName, cancelledResult())
        }
        val outputUri =
            try {
                DocumentsContract.createDocument(resolver, parent, mime, requestedName)
            } catch (failure: Throwable) {
                recovery.clear(creationId)
                val translated = asDomain(failure)
                return OutputOutcome(requestedName, CleanResult.Failed(UserMessage.of(translated), UserMessage.isDomain(translated)))
            } ?: run {
                recovery.clear(creationId)
                return OutputOutcome(
                    requestedName,
                    CleanResult.Failed(
                        UserMessage.of(SanitizationException.ReadFailed(IllegalStateException("Could not create $requestedName"))),
                        domain = true,
                    ),
                )
            }
        val actualName = displayName(outputUri).takeIf { it.isNotBlank() } ?: requestedName
        val recoveryId = outputUri.toString()
        val recorded = recovery.markPending(recoveryId, actualName)
        if (!recorded) {
            existing += actualName
            return finishFailure(outputUri, actualName, recoveryId, existing, recordFailure(), creationId)
        }
        recovery.clear(creationId)
        existing += actualName
        val temporary =
            try {
                Staging.newFile(stagingDir)
            } catch (failure: Throwable) {
                val translated = asDomain(failure)
                return finishFailure(
                    outputUri,
                    actualName,
                    recoveryId,
                    existing,
                    CleanResult.Failed(UserMessage.of(translated), UserMessage.isDomain(translated)),
                )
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
                return finishFailure(outputUri, actualName, recoveryId, existing, cleaned)
            }
            if (!copyToDocument(outputUri, temporary)) {
                val message = UserMessage.of(SanitizationException.ReadFailed(IOException("Could not write output")))
                return finishFailure(
                    outputUri,
                    actualName,
                    recoveryId,
                    existing,
                    CleanResult.Failed(message, domain = true),
                )
            }
            recovery.clear(recoveryId)
            return OutputOutcome(actualName, cleaned)
        } finally {
            temporary.delete()
        }
    }

    private fun finishFailure(
        outputUri: Uri,
        actualName: String,
        recoveryId: String,
        existing: MutableSet<String>,
        failure: CleanResult.Failed,
        provisionalId: String? = null,
    ): OutputOutcome {
        val deleted = runCatching { DocumentsContract.deleteDocument(resolver, outputUri) }.getOrDefault(false)
        if (deleted) {
            recovery.clear(recoveryId)
            provisionalId?.let { recovery.clear(it) }
            existing -= actualName
            return OutputOutcome(actualName, failure)
        }
        return OutputOutcome(
            actualName,
            CleanResult.Failed(
                "${failure.message}\nNo se ha podido borrar el archivo de salida sin resultado: $actualName.",
                failure.domain,
            ),
        )
    }

    private fun copyToDocument(
        outputUri: Uri,
        temporary: File,
    ): Boolean =
        try {
            val sink = resolver.openOutputStream(outputUri)?.sink() ?: return false
            sink.buffer().use { output ->
                temporary.source().use { source -> output.writeAll(source) }
            }
            true
        } catch (_: Throwable) {
            false
        }

    private fun cancelledResult(): CleanResult.Failed =
        CleanResult.Failed(
            UserMessage.of(SanitizationException.ReadFailed(IllegalStateException("Cancelled"))),
            domain = true,
        )

    private fun recordFailure(): CleanResult.Failed =
        CleanResult.Failed(
            "No se ha podido guardar el registro de recuperación, así que no se ha limpiado nada.",
            domain = true,
        )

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
        const val KEY_PENDING_IDS = "pending-ids"
        const val KEY_PENDING_MODE = "pending-mode"
        const val KEY_AWAITING_FOLDER = "awaiting-folder"
    }
}
