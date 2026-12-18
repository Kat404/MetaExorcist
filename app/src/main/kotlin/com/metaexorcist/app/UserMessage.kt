package com.metaexorcist.app

import com.metaexorcist.core.FileFormat
import com.metaexorcist.core.SanitizationException
import java.io.IOException

/**
 * What the user is told, in the user's language.
 *
 * The engine speaks English — the code and its messages are English, like the rest of this
 * repository — and the app speaks Spanish: spec S4 of `odd/tasks/core-and-app.md` says the domain
 * failures have to be **translatable into a message in Spanish**, and translating them is the app's
 * job, not the engine's, because the engine must not know who is reading.
 *
 * The domain failures are a closed set (`SanitizationException`), so this is a `when` over them and
 * not a guess. Anything that does not fit is a bug in this repository, and the engine says so
 * itself: hiding it behind a friendly message would cost the report that says so. Such a failure
 * therefore gets a sentence the user can read **and** it is logged, so the report survives.
 */
object UserMessage {
    /**
     * The message for a failure, whatever it is.
     *
     * The four domain cases get their own words, because they read very differently to somebody
     * deciding whether to trust the tool: a file that is not ours, a format we have not got to yet,
     * a file that lies about itself, and a pipe that broke.
     */
    fun of(failure: Throwable): String =
        when (failure) {
            is SanitizationException.UnsupportedFormat -> UNSUPPORTED
            is SanitizationException.FormatNotYetSupported -> notYetSupported(failure.format)
            is SanitizationException.MalformedFile -> MALFORMED
            is SanitizationException.ReadFailed -> READ_FAILED
            else -> UNEXPECTED
        }

    /**
     * Turns any failure into the app's result: normalize I/O into the domain, classify it, log the
     * ones that are bugs, and return the message plus the domain flag.
     */
    fun failed(
        failure: Throwable,
        log: (Throwable) -> Unit = {},
    ): CleanResult.Failed {
        val reported = normalize(failure)
        val domain = isDomain(reported)
        if (!domain) log(reported)
        return CleanResult.Failed(of(reported), domain)
    }

    /**
     * Normalizes plumbing and provider refusals into the domain; only real bugs stay outside it.
     *
     * A close can fail with an I/O error after the engine succeeded, and SAF providers raise
     * `SecurityException`, `IllegalArgumentException` or `UnsupportedOperationException` when they
     * refuse a URI or an operation: those are the file/provider talking, not a bug in this app.
     */
    private fun normalize(failure: Throwable): Throwable =
        when (failure) {
            is SanitizationException -> failure
            is IOException,
            is SecurityException,
            is IllegalArgumentException,
            is UnsupportedOperationException,
            -> SanitizationException.ReadFailed(failure)
            else -> failure
        }

    /** The message for a replacement the provider refused to let us write (S11). */
    fun notWritable(): String = NOT_WRITABLE

    /** The message for a success: what was cleaned, by name. */
    fun of(format: FileFormat): String =
        when (format) {
            FileFormat.JPEG -> "Se han limpiado los metadatos de la foto."
            FileFormat.ISO_BMFF -> "Se han limpiado los metadatos del vídeo."
            FileFormat.HEIF -> "Se han limpiado los metadatos de la foto HEIC."
            FileFormat.UNKNOWN -> "No se reconoce el formato del fichero, así que no se ha cambiado nada."
        }

    /**
     * Whether [failure] is one of the four the domain defines.
     *
     * The screen logs the ones that are **not**: a malformed file is the user's file and not a
     * report, but anything outside the closed set is a bug here, and its stack trace is the report.
     */
    fun isDomain(failure: Throwable): Boolean =
        when (failure) {
            is SanitizationException.UnsupportedFormat -> true
            is SanitizationException.FormatNotYetSupported -> true
            is SanitizationException.MalformedFile -> true
            is SanitizationException.ReadFailed -> true
            else -> false
        }

    private fun notYetSupported(format: FileFormat): String =
        "El formato ${format.name} está reconocido, pero todavía no se puede limpiar, así que no se " +
            "ha cambiado nada."

    private const val UNSUPPORTED =
        "No se reconoce el formato de este archivo a partir de sus primeros bytes, así que no se ha " +
            "cambiado nada. MetaExorcist limpia JPEG, MP4/MOV y HEIC."

    private const val MALFORMED =
        "Este archivo no está bien formado, así que no se ha cambiado nada."

    private const val READ_FAILED =
        "No se ha podido leer ni escribir este archivo, así que no se ha cambiado nada."

    private const val UNEXPECTED =
        "Algo ha fallado de una forma que no esperábamos, así que no se ha cambiado nada."

    private const val NOT_WRITABLE =
        "El proveedor de archivos no permite escribir en este documento, así que se ha saltado sin " +
            "cambiar nada."
}
