package com.metaexorcist.app

/** One file of a batch and what happened to it. */
data class BatchItem(
    val name: String,
    val result: CleanResult,
)

/**
 * What the user reads when a whole batch ends.
 *
 * Every message comes from [CleanResult], which already went through [UserMessage]: the summary
 * cannot leak a raw exception because it never receives one. Failed files are named one per line
 * with their domain message, so the user knows which of the batch was not cleaned and why.
 */
object BatchSummary {
    fun of(items: List<BatchItem>): String {
        if (items.isEmpty()) return NO_FILES
        val cleaned = items.count { it.result is CleanResult.Cleaned }
        val header =
            if (cleaned == items.size) {
                "Se han limpiado los metadatos de ${files(items.size)}."
            } else {
                "Se han limpiado $cleaned de ${files(items.size)}."
            }
        val problems =
            items.mapNotNull { item ->
                val problem =
                    when (val result = item.result) {
                        is CleanResult.Cleaned -> null
                        is CleanResult.Failed -> result.message
                        is CleanResult.Skipped -> result.reason
                    }
                problem?.let { "${item.name}: $it" }
            }
        return if (problems.isEmpty()) header else "$header\n" + problems.joinToString("\n")
    }

    private fun files(count: Int): String = if (count == 1) "1 archivo" else "$count archivos"

    private const val NO_FILES = "No se ha seleccionado ningún archivo."
}
