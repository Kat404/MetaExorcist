package com.metaexorcist.app

import com.metaexorcist.core.FileFormat
import com.metaexorcist.core.SanitizationException
import okio.Sink
import okio.Source
import java.io.IOException

/** What the screen shows when a cleaning pass ends. */
sealed interface CleanResult {
    /** The file was cleaned; the message names what was cleaned. */
    data class Cleaned(
        val message: String,
    ) : CleanResult

    /**
     * The file was not changed. [domain] says whether the failure belongs to the closed set the user
     * can act on, or is a bug that was logged for the report.
     */
    data class Failed(
        val message: String,
        val domain: Boolean,
    ) : CleanResult

    /**
     * The file was left untouched because its provider would not let us write to it (S11). It is
     * skipped and reported with [reason]; it never falls back silently to a copy.
     */
    data class Skipped(
        val reason: String,
    ) : CleanResult
}

/**
 * Runs one cleaning pass and turns its outcome into what the user reads.
 *
 * The streams are opened by the caller because a `ContentResolver` is Android's business; this class
 * only owns the pass itself: give the facade a [Source] and a [Sink], close both, and translate the
 * result through [UserMessage]. A failure while opening or closing a stream is plumbing — a broken
 * pipe is `ReadFailed`, not a bug in this repository — while a failure outside the domain is logged
 * and never shown with its stack trace.
 */
class CleanFile(
    private val sanitize: (Source, Sink) -> FileFormat = Exorcist::sanitize,
    private val log: (Throwable) -> Unit = {},
) {
    /** Runs the pass over the streams opened by [openInput] and [openOutput]. */
    fun run(
        openInput: () -> Source,
        openOutput: () -> Sink,
    ): CleanResult =
        try {
            val source = reading(openInput)
            source.use { input ->
                val sink = reading(openOutput)
                sink.use { output ->
                    CleanResult.Cleaned(UserMessage.of(sanitize(input, output)))
                }
            }
        } catch (failure: Throwable) {
            val reported = normalize(failure)
            val domain = UserMessage.isDomain(reported)
            if (!domain) log(reported)
            CleanResult.Failed(UserMessage.of(reported), domain)
        }

    /** Opening a stream is plumbing: anything that is not already a domain failure is a read failure. */
    private fun <T> reading(block: () -> T): T =
        try {
            block()
        } catch (failure: SanitizationException) {
            throw failure
        } catch (failure: Throwable) {
            throw SanitizationException.ReadFailed(failure)
        }

    /** A close can fail with an I/O error after the engine succeeded; that is still a broken pipe. */
    private fun normalize(failure: Throwable): Throwable =
        when (failure) {
            is SanitizationException -> failure
            is IOException -> SanitizationException.ReadFailed(failure)
            else -> failure
        }
}
