package com.metaexorcist.app

import android.app.AlertDialog
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.util.Log
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import com.metaexorcist.core.SanitizationException
import okio.sink
import okio.source
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * The minimal screen of issue #20, now with the batch consent of A3 + A5.
 *
 * The user picks one or more files with `OpenMultipleDocuments`, confirms **once** in a modal that
 * says what will happen and how many files (unless the copy-mode omission is saved and the mode is
 * copy), and then chooses a destination folder with `OpenDocumentTree`. Each output is a new
 * document named `<nombre>-cleaned.<ext>`, numbered if the folder already has that name. Originals
 * are only ever opened for reading.
 *
 * Cancelling the modal is an absolute no-op: the batch is forgotten, no folder is requested, no
 * stream is opened and the engine is never reached. All decisions of the flow live in pure Kotlin
 * ([BatchFlow], [OutputName], [BatchSummary]); the Activity only carries out SAF plumbing, which is
 * verified on a device (issue #21).
 */
class MainActivity : ComponentActivity() {
    private val worker: ExecutorService = Executors.newSingleThreadExecutor()
    private val cleaner = CleanFile(log = { Log.e(TAG, "Unexpected cleaning failure", it) })
    private val replacer = ReplaceFile(log = { Log.e(TAG, "Unexpected replacement failure", it) })

    private lateinit var settings: ConsentSettings
    private lateinit var flow: BatchFlow
    private lateinit var status: TextView
    private lateinit var progress: ProgressBar
    private lateinit var choose: Button
    private lateinit var skipConfirmation: CheckBox
    private lateinit var copyMode: RadioButton
    private lateinit var replaceMode: RadioButton

    // shortcut: the batch and the dialog state live in the Activity and are not restored after
    // rotation or process death; move the flow into a saved-state holder when that becomes a unit.
    private var pendingUris: Map<String, Uri> = emptyMap()
    private var batchMode: SaveMode = SaveMode.COPY
    private var working: Boolean = false

    private val openInputs =
        registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            onFilesPicked(uris)
        }

    private val chooseFolder =
        registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
            onDestinationChosen(tree)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settings = PreferenceConsentSettings(this)
        flow = BatchFlow(settings, batchMode)
        setContentView(buildScreen())
        render(PROMPT)
    }

    override fun onDestroy() {
        worker.shutdownNow()
        super.onDestroy()
    }

    private fun buildScreen(): View {
        val padding = (16 * resources.displayMetrics.density).toInt()
        val layout =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(padding, padding, padding, padding)
            }
        layout.addView(TextView(this).apply { text = "MetaExorcist"; textSize = 24f })
        status = TextView(this).apply { textSize = 16f }
        layout.addView(status)
        progress = ProgressBar(this).apply { visibility = View.GONE }
        layout.addView(progress)
        val modes =
            RadioGroup(this).apply {
                orientation = RadioGroup.VERTICAL
            }
        copyMode =
            RadioButton(this).apply {
                id = View.generateViewId()
                text = "Copia limpia (recomendado)"
            }
        replaceMode =
            RadioButton(this).apply {
                id = View.generateViewId()
                text = "Reemplazar el original (lo sobrescribe)"
            }
        modes.addView(copyMode)
        modes.addView(replaceMode)
        modes.check(copyMode.id)
        layout.addView(modes)
        choose =
            Button(this).apply {
                text = "Elegir archivos"
                setOnClickListener {
                    batchMode = selectedMode()
                    openInputs.launch(arrayOf("*/*"))
                }
            }
        layout.addView(choose)
        skipConfirmation =
            CheckBox(this).apply {
                text = "Ajustes: omitir la confirmación en modo copia"
                isChecked = settings.isSkipConfirmationEnabled()
                setOnCheckedChangeListener { _, checked -> settings.setSkipConfirmationEnabled(checked) }
            }
        layout.addView(skipConfirmation)
        return layout
    }

    private fun selectedMode(): SaveMode = if (replaceMode.isChecked) SaveMode.REPLACEMENT else SaveMode.COPY

    private fun onFilesPicked(uris: List<Uri>) {
        flow = BatchFlow(settings, batchMode)
        pendingUris = uris.associateBy { it.toString() }
        when (val step = flow.picked(uris.map { it.toString() })) {
            is BatchStep.AskConfirmation -> showConfirmation(step.message)
            is BatchStep.ChooseDestination -> startDestination()
            BatchStep.Idle -> {
                pendingUris = emptyMap()
                render(PROMPT)
            }
        }
    }

    /** Copy asks for a destination folder; replacement acts only on the files already chosen (S10). */
    private fun startDestination() {
        if (batchMode.asksForFolder) {
            chooseFolder.launch(null)
            return
        }
        val ids = flow.destinationChosen()
        val uris = ids.mapNotNull { pendingUris[it] }
        pendingUris = emptyMap()
        if (uris.isEmpty()) {
            render(PROMPT)
        } else {
            replaceBatch(uris)
        }
    }

    /** One modal for the whole batch (S8). Cancel is a real no-op (S8/A5). */
    private fun showConfirmation(message: String) {
        AlertDialog.Builder(this)
            .setTitle("¿Limpiar metadatos?")
            .setMessage(message)
            .setPositiveButton("Limpiar") { _, _ -> onAccepted() }
            .setNegativeButton("Cancelar") { _, _ -> onCancelled() }
            .setOnCancelListener { onCancelled() }
            .show()
    }

    private fun onAccepted() {
        when (flow.accepted()) {
            is BatchStep.ChooseDestination -> startDestination()
            BatchStep.Idle -> {
                pendingUris = emptyMap()
                render(PROMPT)
            }
            is BatchStep.AskConfirmation -> Unit
        }
    }

    private fun onCancelled() {
        flow.cancelled()
        pendingUris = emptyMap()
        render(PROMPT)
    }

    private fun onDestinationChosen(tree: Uri?) {
        if (tree == null) {
            flow.cancelled()
            pendingUris = emptyMap()
            render("No se ha elegido ninguna carpeta, así que no se ha cambiado nada.")
            return
        }
        val ids = flow.destinationChosen()
        val uris = ids.mapNotNull { pendingUris[it] }
        pendingUris = emptyMap()
        if (uris.isEmpty()) {
            render(PROMPT)
            return
        }
        cleanBatch(tree, uris)
    }

    private fun cleanBatch(
        treeUri: Uri,
        inputUris: List<Uri>,
    ) {
        working = true
        render(CLEANING, busy = true)
        val resolver = contentResolver
        worker.execute {
            val rootId = DocumentsContract.getTreeDocumentId(treeUri)
            val parent = DocumentsContract.buildDocumentUriUsingTree(treeUri, rootId)
            val existing = existingNames(treeUri, rootId)
            val items = mutableListOf<BatchItem>()
            for (inputUri in inputUris) {
                val inputName = displayName(inputUri)
                val outputName = OutputName.available(inputName, existing)
                val result = cleanInto(parent, inputUri, outputName, existing)
                items += BatchItem(inputName, result)
            }
            val report = BatchSummary.of(items)
            runOnUiThread {
                working = false
                if (!isFinishing && !isDestroyed) render(report)
            }
        }
    }

    private fun cleanInto(
        parent: Uri,
        inputUri: Uri,
        outputName: String,
        existing: MutableSet<String>,
    ): CleanResult {
        val resolver = contentResolver
        val outputUri =
            try {
                val mime = resolver.getType(inputUri) ?: FALLBACK_MIME
                DocumentsContract.createDocument(resolver, parent, mime, outputName)
            } catch (failure: Throwable) {
                val translated = asDomain(failure)
                return CleanResult.Failed(UserMessage.of(translated), UserMessage.isDomain(translated))
            } ?: return CleanResult.Failed(
                UserMessage.of(SanitizationException.ReadFailed(IllegalStateException("Could not create $outputName"))),
                domain = true,
            )
        // The document exists even if cleaning fails later; the next file must not reuse its name.
        existing += outputName
        return cleaner.run(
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
    }

    /** Replaces each chosen document in place; no folder is listed or swept (S10). */
    private fun replaceBatch(inputUris: List<Uri>) {
        working = true
        render(CLEANING, busy = true)
        val resolver = contentResolver
        val cache = cacheDir
        worker.execute {
            val items = mutableListOf<BatchItem>()
            for (inputUri in inputUris) {
                val inputName = displayName(inputUri)
                val result =
                    replacer.run(
                        newTempFile = { File.createTempFile("metaexorcist-", ".tmp", cache) },
                        openInput = {
                            resolver.openInputStream(inputUri)?.source()
                                ?: throw SanitizationException.ReadFailed(
                                    IllegalStateException("Could not open input: $inputUri"),
                                )
                        },
                        openOutput = { resolver.openOutputStream(inputUri, "wt")?.sink() },
                    )
                items += BatchItem(inputName, result)
            }
            val report = BatchSummary.of(items)
            runOnUiThread {
                working = false
                if (!isFinishing && !isDestroyed) render(report)
            }
        }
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
            contentResolver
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
                contentResolver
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

    private fun render(
        text: String,
        busy: Boolean = false,
    ) {
        status.text = text
        progress.visibility = if (busy) View.VISIBLE else View.GONE
        choose.isEnabled = !busy
        skipConfirmation.isEnabled = !busy
        copyMode.isEnabled = !busy
        replaceMode.isEnabled = !busy
    }

    private companion object {
        const val TAG = "MetaExorcist"
        const val FALLBACK_MIME = "application/octet-stream"
        const val PROMPT = "Elige uno o varios archivos para limpiar sus metadatos."
        const val CLEANING = "Limpiando…"
    }
}
