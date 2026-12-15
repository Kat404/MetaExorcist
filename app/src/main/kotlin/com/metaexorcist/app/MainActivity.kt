package com.metaexorcist.app

import android.app.AlertDialog
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels

/**
 * The minimal screen of issue #20 with the batch consent of A3 + A5.
 *
 * The user picks one or more files with `OpenMultipleDocuments`, confirms **once** in a modal that
 * says what will happen and how many files (unless the copy-mode omission is saved), and then
 * chooses a destination folder with `OpenDocumentTree`. Each output is a new document named
 * `<nombre>-cleaned.<ext>`, numbered if the folder already has that name. Originals are only ever
 * opened for reading.
 *
 * Cancelling the modal is an absolute no-op: the batch is forgotten, no folder is requested, no
 * stream is opened and the engine is never reached. The flow, the worker and its outcomes live in
 * [MainViewModel], so rotation keeps the batch and re-shows the modal instead of starting a second
 * worker or losing the report. The back button is blocked while a batch is running because S8 says
 * a batch cannot be cancelled halfway; the report area scrolls so a long failure list never hides
 * the controls.
 */
class MainActivity : ComponentActivity() {
    private val model: MainViewModel by viewModels()

    private lateinit var settings: ConsentSettings
    private lateinit var status: TextView
    private lateinit var progress: ProgressBar
    private lateinit var choose: Button
    private lateinit var skipConfirmation: CheckBox
    private var dialog: AlertDialog? = null
    private var dialogMessage: String? = null

    private val backBlocker =
        object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() {
                // S8: a batch cannot be cancelled halfway, so back does nothing while it is running.
            }
        }

    private val openInputs =
        registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            if (model.filesPicked(uris, settings)) chooseFolder.launch(null)
        }

    private val chooseFolder =
        registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
            model.destinationChosen(tree)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settings = PreferenceConsentSettings(applicationContext)
        onBackPressedDispatcher.addCallback(this, backBlocker)
        setContentView(buildScreen())
        model.restoreState(savedInstanceState, settings)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        model.saveState(outState)
    }

    override fun onStart() {
        super.onStart()
        model.onState = { render(it) }
        render(model.state)
    }

    override fun onStop() {
        model.onState = null
        super.onStop()
    }

    override fun onDestroy() {
        dismissDialog()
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
        // The report gets the space that is left and scrolls; the controls below stay reachable
        // even when a batch reports hundreds of failures.
        val reportArea = ScrollView(this)
        reportArea.addView(status)
        layout.addView(
            reportArea,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f,
            ),
        )
        progress = ProgressBar(this).apply { visibility = View.GONE }
        layout.addView(progress)
        choose =
            Button(this).apply {
                text = "Elegir archivos"
                setOnClickListener { openInputs.launch(arrayOf("*/*")) }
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

    private fun showDialog(message: String) {
        if (dialog?.isShowing == true && dialogMessage == message) return
        dismissDialog()
        dialogMessage = message
        dialog =
            AlertDialog.Builder(this)
                .setTitle("¿Limpiar metadatos?")
                .setMessage(message)
                .setPositiveButton("Limpiar") { _, _ -> onAccepted() }
                .setNegativeButton("Cancelar") { _, _ -> onCancelled() }
                .setOnCancelListener { onCancelled() }
                .show()
    }

    private fun dismissDialog() {
        dialog?.dismiss()
        dialog = null
        dialogMessage = null
    }

    private fun onAccepted() {
        if (model.accept()) chooseFolder.launch(null)
    }

    private fun onCancelled() {
        model.cancel()
    }

    private fun render(state: MainState) {
        when (state) {
            MainState.Idle -> {
                dismissDialog()
                show(PROMPT, busy = false)
            }
            is MainState.Confirming -> {
                status.text = PROMPT
                progress.visibility = View.GONE
                setControls(enabled = false)
                showDialog(state.message)
            }
            is MainState.Cleaning -> {
                dismissDialog()
                show(state.text, busy = true)
            }
            is MainState.Done -> {
                dismissDialog()
                show(state.report, busy = false)
            }
        }
        backBlocker.isEnabled = state is MainState.Cleaning
    }

    private fun show(
        text: String,
        busy: Boolean,
    ) {
        status.text = text
        progress.visibility = if (busy) View.VISIBLE else View.GONE
        setControls(enabled = !busy)
    }

    private fun setControls(enabled: Boolean) {
        choose.isEnabled = enabled
        skipConfirmation.isEnabled = enabled
    }

    private companion object {
        const val PROMPT = "Elige uno o varios archivos para limpiar sus metadatos."
    }
}
