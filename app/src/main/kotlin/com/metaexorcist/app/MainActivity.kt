package com.metaexorcist.app

import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.util.Log
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import com.metaexorcist.core.SanitizationException
import okio.sink
import okio.source
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * The minimal screen of issue #20: pick a file, clean it, see what happened.
 *
 * The file is read through `ContentResolver` and the result goes to a **new** document chosen with
 * `CreateDocument`, so the original is never opened for writing. Zero runtime permissions: SAF is
 * the whole permission model.
 *
 * The screen only wires SAF to [CleanFile]; the pass itself, its messages and its stream handling
 * live in pure Kotlin and are tested on the JVM. What is left here is Android plumbing and is
 * verified on a device (issue #21).
 */
class MainActivity : ComponentActivity() {
    private val worker: ExecutorService = Executors.newSingleThreadExecutor()

    private lateinit var status: TextView
    private lateinit var progress: ProgressBar
    private lateinit var choose: Button

    // shortcut: pendingInput lives in the Activity and is not restored after process death; move the
    // flow into a saved-state holder when the batch/modal unit (A3) needs to survive rotation.
    private var pendingInput: Uri? = null
    private var working: Boolean = false

    private val openInput =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) selectInput(uri)
        }

    private val createOutput =
        registerForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
            val input = pendingInput
            pendingInput = null
            if (uri != null && input != null && !working) clean(input, uri)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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

    private fun clean(
        inputUri: Uri,
        outputUri: Uri,
    ) {
        working = true
        render(CLEANING, busy = true)
        val resolver = contentResolver
        worker.execute {
            val result =
                CleanFile(log = { Log.e(TAG, "Unexpected cleaning failure", it) }).run(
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
            runOnUiThread {
                working = false
                if (!isFinishing && !isDestroyed) {
                    val message =
                        when (result) {
                            is CleanResult.Cleaned -> result.message
                            is CleanResult.Failed -> result.message
                        }
                    render(message)
                }
            }
        }
    }

    private fun render(
        text: String,
        busy: Boolean = false,
    ) {
        status.text = text
        progress.visibility = if (busy) View.VISIBLE else View.GONE
        choose.isEnabled = !busy
    }

    private companion object {
        const val TAG = "MetaExorcist"
        const val PROMPT = "Elige un archivo para limpiar sus metadatos."
        const val CLEANING = "Limpiando…"
    }
}
