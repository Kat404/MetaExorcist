package com.metaexorcist.app

/** One file of a batch and what happened to it, with the output document it produced when known. */
data class BatchItem(
    val name: String,
    val result: CleanResult,
    val outputName: String? = null,
)

/**
 * What the user reads when a whole batch ends.
 *
 * Every message comes from [CleanResult], which already went through [UserMessage]: the summary
 * cannot leak a raw exception because it never receives one. Non-cleaned files are listed one per
 * line, numbered by their position in the batch and with their output document when it differs, so
 * two inputs with the same display name are still distinguishable.
 */
object BatchSummary {
    fun of(items: List<BatchItem>): String {
        if (items.isEmpty()) return AppText.text("summary_no_files")
        val cleaned = items.count { it.result is CleanResult.Cleaned }
        val header =
            if (cleaned == items.size) {
                AppText.text("summary_all_cleaned", files(items.size))
            } else {
                AppText.text("summary_partial", cleaned, files(items.size))
            }
        val problems =
            items.mapIndexedNotNull { index, item ->
                val problem =
                    when (val result = item.result) {
                        is CleanResult.Cleaned -> null
                        is CleanResult.Failed -> result.message
                        is CleanResult.Skipped -> result.reason
                    }
                problem?.let {
                    val output =
                        item.outputName
                            ?.takeIf { name -> name != item.name }
                            ?.let { name -> AppText.text("summary_output_arrow", name) }
                            .orEmpty()
                    AppText.text("summary_problem_line", index + 1, item.name, output, it)
                }
            }
        return if (problems.isEmpty()) header else "$header\n" + problems.joinToString("\n")
    }

    /** The engine reports of the cleaned files, one per cleaned item, for the reveal dialog. */
    fun details(items: List<BatchItem>): List<BatchDetail> =
        items.mapNotNull { item ->
            val report = (item.result as? CleanResult.Cleaned)?.report ?: return@mapNotNull null
            BatchDetail(item.name, report.removed, report.surviving)
        }

    private fun files(count: Int): String =
        if (count == 1) AppText.text("file_count_one") else AppText.text("file_count_many", count)
}
