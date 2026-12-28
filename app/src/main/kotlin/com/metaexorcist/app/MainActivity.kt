package com.metaexorcist.app

import android.app.AlertDialog
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.ProgressBar
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels

/**
 * The minimal screen of issue #20 with batch consent and the replacement mode of A4 + A6.
 *
 * The user picks one or more files with `OpenMultipleDocuments`, confirms **once** in a modal that
 * says what will happen and how many files (unless the copy-mode omission is saved and the mode is
 * copy), and then either chooses a destination folder (`OpenDocumentTree`) for copies or replaces
 * the chosen documents in place. Originals are only ever opened for writing by replacement.
 *
 * Cancelling the modal is an absolute no-op: the batch is forgotten, no folder is requested, no
 * stream is opened and the engine is never reached. The flow, the worker and its outcomes live in
 * [MainViewModel], so rotation keeps the batch and re-shows the modal instead of starting a second
 * worker or losing the report. The back button is blocked while a batch is running because S8 says
 * a batch cannot be cancelled halfway; the report area scrolls so a long failure list never hides
 * the controls.
 */
@Suppress("TooManyFunctions") // one lifecycle/UI handler per screen event; splitting hides the state machine
class MainActivity : ComponentActivity() {
    private val model: MainViewModel by viewModels()

    private lateinit var settings: ConsentSettings
    private lateinit var status: TextView
    private lateinit var progress: ProgressBar
    private lateinit var choose: Button
    private lateinit var showReport: Button
    private lateinit var skipConfirmation: CheckBox
    private var currentDetails: List<BatchDetail> = emptyList()
    private lateinit var copyMode: RadioButton
    private lateinit var replaceMode: RadioButton
    private var chosenMode: SaveMode = SaveMode.COPY
    private var dialog: AlertDialog? = null
    private var reportDialog: AlertDialog? = null
    private var dialogMessage: String? = null

    private val backBlocker =
        object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() {
                // S8: a batch cannot be cancelled halfway, so back does nothing while it is running.
            }
        }

    private val openInputs =
        registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            if (model.filesPicked(uris, chosenMode, settings)) chooseFolder.launch(null)
        }

    private val chooseFolder =
        registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
            model.destinationChosen(tree)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        chosenMode =
            savedInstanceState?.getString(KEY_MODE)?.let { stored ->
                runCatching { SaveMode.valueOf(stored) }.getOrDefault(SaveMode.COPY)
            } ?: SaveMode.COPY
        settings = PreferenceConsentSettings(applicationContext)
        onBackPressedDispatcher.addCallback(this, backBlocker)
        setContentView(R.layout.activity_main)
        bindViews()
        model.restoreState(savedInstanceState, settings)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_MODE, chosenMode.name)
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
        reportDialog?.dismiss()
        reportDialog = null
        super.onDestroy()
    }

    private fun bindViews() {
        status = findViewById(R.id.batchReport)
        progress = findViewById(R.id.progress)
        choose = findViewById(R.id.chooseFiles)
        showReport = findViewById(R.id.showReport)
        skipConfirmation = findViewById(R.id.skipConfirmation)
        copyMode = findViewById(R.id.modeCopy)
        replaceMode = findViewById(R.id.modeReplace)
        val modes = findViewById<RadioGroup>(R.id.modeGroup)
        modes.check(if (chosenMode == SaveMode.REPLACEMENT) replaceMode.id else copyMode.id)
        modes.setOnCheckedChangeListener { _, checkedId ->
            chosenMode = if (checkedId == replaceMode.id) SaveMode.REPLACEMENT else SaveMode.COPY
        }
        choose.setOnClickListener { openInputs.launch(arrayOf("*/*")) }
        showReport.setOnClickListener { showReportDialog() }
        skipConfirmation.isChecked = settings.isSkipConfirmationEnabled()
        skipConfirmation.setOnCheckedChangeListener { _, checked -> settings.setSkipConfirmationEnabled(checked) }
    }

    private fun showDialog(message: String) {
        if (dialog?.isShowing == true && dialogMessage == message) return
        dismissDialog()
        dialogMessage = message
        dialog =
            AlertDialog.Builder(this)
                .setTitle(R.string.dialog_title)
                .setMessage(message)
                .setPositiveButton(R.string.action_clean) { _, _ -> onAccepted() }
                .setNegativeButton(R.string.action_cancel) { _, _ -> onCancelled() }
                .setOnCancelListener { onCancelled() }
                .show()
    }

    private fun dismissDialog() {
        dialog?.dismiss()
        dialog = null
        dialogMessage = null
    }

    private fun showReportDialog() {
        if (currentDetails.isEmpty()) return
        reportDialog?.dismiss()
        reportDialog =
            AlertDialog.Builder(this)
                .setTitle(R.string.report_dialog_title)
                .setMessage(ReportText.details(currentDetails))
                .setPositiveButton(R.string.action_close, null)
                .show()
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
                showReportButton(emptyList())
                show(getString(R.string.prompt), busy = false)
            }
            is MainState.Confirming -> {
                status.text = getString(R.string.prompt)
                progress.visibility = View.GONE
                showReportButton(emptyList())
                setControls(enabled = false)
                showDialog(state.message)
            }
            is MainState.Cleaning -> {
                dismissDialog()
                showReportButton(emptyList())
                show(state.text, busy = true)
            }
            is MainState.Done -> {
                dismissDialog()
                showReportButton(state.details)
                show(state.report, busy = false)
            }
        }
        backBlocker.isEnabled = state is MainState.Cleaning
    }

    private fun showReportButton(details: List<BatchDetail>) {
        currentDetails = details
        showReport.visibility = if (details.isEmpty()) View.GONE else View.VISIBLE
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
        copyMode.isEnabled = enabled
        replaceMode.isEnabled = enabled
    }

    private companion object {
        const val KEY_MODE = "chosen-mode"
    }
}
