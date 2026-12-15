package com.metaexorcist.app

import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels

/**
 * The minimal screen of issue #20: pick a file, clean it, see what happened.
 *
 * The file is read through `ContentResolver` and the result goes to a **new** document chosen with
 * `CreateDocument`, so the original is never opened for writing. Zero runtime permissions: SAF is
 * the whole permission model.
 *
 * The screen only wires SAF to [CleanFile]; the pass itself, its messages and its stream handling
 * live in pure Kotlin and are tested on the JVM. [CleanViewModel] owns the running pass and its
 * result across rotations, and the pending input is saved in the instance state so a recreated
 * Activity does not drop the file the picker was asked about. What is left here is Android plumbing
 * and is verified on a device (issue #21).
 */
class MainActivity : ComponentActivity() {
    private val model: CleanViewModel by viewModels()

    private lateinit var status: TextView
    private lateinit var progress: ProgressBar
    private lateinit var choose: Button

    private var pendingInput: Uri? = null

    private val openInput =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) selectInput(uri)
        }

    private val createOutput =
        registerForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
            val input = pendingInput
            pendingInput = null
            when {
                uri == null -> Unit
                input == null ->
                    render(
                        ScreenState.Done(
                            "No se ha podido recuperar el archivo elegido, así que no se ha cambiado nada.",
                        ),
                    )
                model.state !is ScreenState.Cleaning ->
                    model.start(applicationContext.contentResolver, input, uri, displayName(uri))
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pendingInput = savedInstanceState?.getString(KEY_PENDING_INPUT)?.let(Uri::parse)
        setContentView(buildScreen())
        render(model.state)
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

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        pendingInput?.let { outState.putString(KEY_PENDING_INPUT, it.toString()) }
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
        choose =
            Button(this).apply {
                text = "Elegir archivo"
                setOnClickListener { openInput.launch(arrayOf("*/*")) }
            }
        layout.addView(choose)
        return layout
    }

    /** After the user picked the input, ask where the cleaned copy should go. */
    private fun selectInput(uri: Uri) {
        pendingInput = uri
        createOutput.launch(OutputName.suggest(displayName(uri)))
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

    private fun render(state: ScreenState) {
        when (state) {
            ScreenState.Idle -> show(PROMPT, busy = false)
            ScreenState.Cleaning -> show(CLEANING, busy = true)
            is ScreenState.Done -> show(state.message, busy = false)
        }
    }

    private fun show(
        text: String,
        busy: Boolean,
    ) {
        status.text = text
        progress.visibility = if (busy) View.VISIBLE else View.GONE
        choose.isEnabled = !busy
    }

    private companion object {
        const val KEY_PENDING_INPUT = "pending-input"
        const val PROMPT = "Elige un archivo para limpiar sus metadatos."
        const val CLEANING = "Limpiando…"
    }
}
