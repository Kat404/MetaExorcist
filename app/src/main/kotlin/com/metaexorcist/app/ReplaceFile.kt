package com.metaexorcist.app

import com.metaexorcist.core.FileFormat
import com.metaexorcist.core.SanitizationReport
import okio.Sink
import okio.Source
import okio.buffer
import okio.sink
import okio.source
import java.io.File
import java.io.IOException

/**
 * Replaces a chosen document with a clean copy of itself (specs S10 and S11).
 *
 * SAF has no delete API, so replacement overwrites the writable Uri: same name, same place, original
 * content substituted. To keep the original intact when sanitizing fails, the clean bytes go first
 * to a private temporary file and the document is only opened for writing once the whole clean file
 * exists. If the provider refuses the write, the result is [CleanResult.Skipped] with a reason; it
 * never falls back silently to a copy.
 */
class ReplaceFile(
    sanitize: (Source, Sink) -> FileFormat = Exorcist::sanitize,
    private val log: (Throwable) -> Unit = {},
    reporting: ((Source, Sink) -> SanitizationReport)? = null,
) {
    private val clean = CleanFile(sanitize, log, reporting)

    /**
     * Cleans [openInput] into a temporary created by [newTempFile], then overwrites the document
     * opened by [openOutput] with those clean bytes. The temporary is always deleted.
     */
    fun run(
        newTempFile: () -> File,
        openInput: () -> Source,
        openOutput: () -> Sink?,
    ): CleanResult {
        val temporary =
            try {
                newTempFile()
            } catch (failure: Throwable) {
                return UserMessage.failed(failure, log)
            }
        try {
            val cleaned = clean.run(openInput = openInput, openOutput = { temporary.sink().buffer() })
            if (cleaned !is CleanResult.Cleaned) return cleaned
            val sink =
                try {
                    openOutput()
                } catch (failure: Throwable) {
                    if (
                        failure is IOException ||
                        failure is SecurityException ||
                        failure is IllegalArgumentException ||
                        failure is UnsupportedOperationException
                    ) {
                        return CleanResult.Skipped(UserMessage.notWritable())
                    }
                    return UserMessage.failed(failure, log)
                } ?: return CleanResult.Skipped(UserMessage.notWritable())
            return try {
                sink.buffer().use { output ->
                    temporary.source().use { source -> output.writeAll(source) }
                }
                CleanResult.Cleaned(cleaned.message, cleaned.report)
            } catch (failure: Throwable) {
                UserMessage.failed(failure, log)
            }
        } finally {
            temporary.delete()
        }
    }
}
