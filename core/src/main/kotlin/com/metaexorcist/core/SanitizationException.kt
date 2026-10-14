package com.metaexorcist.core

/**
 * Everything the engine can fail with, as a closed set the caller can switch on.
 *
 * ## Why not let the engine's exceptions out
 *
 * Underneath there are three packages throwing their own types: okio for a truncated read, the
 * ISO-BMFF parser for a structure it cannot walk, and the platform for anything coming off a
 * `ContentResolver`. An app that passes those through shows the user a stack trace with an index
 * somewhere in the middle of it, and the user concludes the app is broken rather than that the file
 * is not what it claimed to be.
 *
 * ## Why these five and not a general error type
 *
 * They are the five answers a person can act on. Anything that does not fit one of them is a bug in
 * this repository, and hiding it behind a friendly message would cost the report that says so.
 */
sealed class SanitizationException(
    message: String,
    cause: Throwable? = null,
) : RuntimeException(message, cause) {
    /** The bytes do not name any family this tool knows. Nothing was changed. */
    class UnsupportedFormat(
        message: String,
    ) : SanitizationException(message)

    /**
     * The family is real and named, but nothing can clean it yet.
     *
     * [format] is carried so the app can say *which* one, instead of a flat "unsupported file" that
     * is wrong for half the cases the user cares about.
     */
    class FormatNotYetSupported(
        val format: FileFormat,
    ) : SanitizationException(
            "${format.name} is recognised, but cleaning it is not implemented yet, so nothing was changed.",
        )

    /** The family is right and the body is not: a truncated file, or a box that lies about its size. */
    class MalformedFile(
        cause: Throwable,
    ) : SanitizationException(
            "This file is ${cause.message ?: "not a well-formed media file"}, so nothing was changed.",
            cause,
        )

    /** The input could not be read, or the output could not be written. */
    class ReadFailed(
        cause: Throwable,
    ) : SanitizationException(
            "This file could not be read or written, so nothing was changed.",
            cause,
        )
}
