package com.metaexorcist.core

import com.metaexorcist.data.iso.IsoBmffFileSanitizer
import com.metaexorcist.data.iso.IsoBmffParseException
import okio.Buffer
import okio.BufferedSink
import okio.BufferedSource
import okio.Sink
import okio.Source
import okio.buffer
import okio.sink
import okio.source
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/**
 * The one door into the engine: it looks at what a file is, sends it to the right engine, and
 * reports failures in the caller's own vocabulary.
 *
 * ## Atomicity lives here, not in the caller
 *
 * [sanitizeFile] writes to a temporary beside the destination and moves it into place only after the
 * whole file has been produced. A run that dies half way leaves the original untouched and no
 * half-written file next to it — which matters more here than in an ordinary tool, because the worst
 * outcome is a file that looks cleaned and is not.
 *
 * [sanitize] cannot make that promise, because a `Sink` has no name and no rename. It is the entry
 * point for Android's `ContentResolver`, where the app owns the destination and therefore owns the
 * dance. Both paths run the same dispatch, so there is one set of rules and not two.
 *
 * ## What it does not know yet
 *
 * HEIF is `ISO-1.7`: it is recognised and it says so by name rather than passing as "unsupported",
 * because a user who opens a HEIC photo deserves to know the tool knows what a HEIC is and simply
 * has not got that far yet.
 */
object Sanitizer {
    /** Enough bytes to name any format; more than this is the engine's problem, not the door's. */
    private const val SNIFF_BYTES = 64L

    /**
     * Reads [input], strips what it recognises, and writes the result to [output].
     *
     * @return the family that was handled, so the caller can say what it did rather than guessing.
     * @throws SanitizationException if the format is unknown, not yet supported, or the file is
     *   malformed. Nothing else escapes.
     */
    fun sanitize(
        input: Source,
        output: Sink,
    ): FileFormat {
        val source = input.buffer()
        val format = FormatDetector.detect(readHead(source))
        return when (format) {
            FileFormat.ISO_BMFF -> runEngine(format, source, output)
            FileFormat.JPEG -> runJpegEngine(source, output)
            FileFormat.HEIF -> throw SanitizationException.FormatNotYetSupported(format)
            FileFormat.UNKNOWN -> throw SanitizationException.UnsupportedFormat(unsupportedMessage())
        }
    }

    /**
     * Sanitizes [input] into [destination], replacing it only once the whole file exists.
     *
     * The temporary is removed on any failure, so a run that dies leaves the directory as it found it
     * apart from the input it was asked to read.
     *
     * @throws SanitizationException with the same meanings as [sanitize], plus a read or write failure.
     */
    fun sanitizeFile(
        input: Path,
        destination: Path,
    ): FileFormat {
        val temporary = destination.resolveSibling("${destination.fileName}.metaexorcist-tmp")
        Files.deleteIfExists(temporary)
        return try {
            val format =
                input.source().buffer().use { source ->
                    temporary.sink().buffer().use { sink -> sanitize(source, sink) }
                }
            Files.move(temporary, destination, StandardCopyOption.REPLACE_EXISTING)
            format
        } catch (failure: SanitizationException) {
            Files.deleteIfExists(temporary)
            throw failure
        } catch (failure: Throwable) {
            Files.deleteIfExists(temporary)
            throw SanitizationException.ReadFailed(failure)
        }
    }

    /**
     * Runs the engine, translating anything it throws into the domain set.
     *
     * The split is deliberate: a parse failure means the file is bad and an I/O failure means the
     * plumbing is, and those read very differently to somebody deciding whether to trust the tool.
     */
    private fun runEngine(
        format: FileFormat,
        source: BufferedSource,
        output: Sink,
    ): FileFormat =
        try {
            output.buffer().use { sink: BufferedSink -> IsoBmffFileSanitizer.sanitize(source, sink) }
            format
        } catch (failure: SanitizationException) {
            throw failure
        } catch (failure: IsoBmffParseException) {
            throw SanitizationException.MalformedFile(failure)
        } catch (failure: IllegalStateException) {
            throw SanitizationException.MalformedFile(failure)
        } catch (failure: IndexOutOfBoundsException) {
            throw SanitizationException.MalformedFile(failure)
        } catch (failure: Throwable) {
            throw SanitizationException.ReadFailed(failure)
        }

    /**
     * Runs the JPEG engine, which rewrites the header and copies the picture through untouched.
     *
     * It reads the header in chunks and never holds the picture, so a photograph of any size costs
     * the same handful of buffers.
     */
    private fun runJpegEngine(
        source: BufferedSource,
        output: Sink,
    ): FileFormat =
        try {
            output.buffer().use { sink: BufferedSink -> JpegSanitizer.sanitize(source, sink) }
            FileFormat.JPEG
        } catch (failure: SanitizationException) {
            throw failure
        } catch (failure: Throwable) {
            throw SanitizationException.ReadFailed(failure)
        }

    /**
     * The first bytes of [source] **without consuming them**, because the engine reads the same
     * source straight after and there is no rewind on a `Source`.
     *
     * Peeking rather than reading is what keeps the two from fighting over the same bytes; reading
     * here and handing the engine a source that has already lost its header is the kind of bug that
     * passes a test on a file small enough to fit in the buffer.
     */
    private fun readHead(source: BufferedSource): ByteArray {
        val peek = source.peek()
        val head = Buffer()
        return try {
            peek.read(head, SNIFF_BYTES)
            head.readByteArray()
        } catch (_: java.io.EOFException) {
            ByteArray(0)
        }
    }

    private fun unsupportedMessage(): String =
        "This file's format could not be recognised from its first bytes, so nothing was changed. " +
            "MetaExorcist reads JPEG, MP4/MOV and HEIC."
}
