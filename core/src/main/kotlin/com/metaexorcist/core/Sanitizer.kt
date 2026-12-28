package com.metaexorcist.core

import com.metaexorcist.data.iso.FileSeekableInput
import com.metaexorcist.data.iso.IsoBmffFileSanitizer
import com.metaexorcist.data.iso.IsoBmffParseException
import com.metaexorcist.data.iso.IsoHeifFileSanitizer
import okio.Buffer
import okio.BufferedSink
import okio.BufferedSource
import okio.Sink
import okio.Source
import okio.buffer
import okio.sink
import okio.source
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption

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
 * ## HEIF/HEIC
 *
 * HEIF is `ISO-1.7` and goes through [IsoHeifFileSanitizer]: both reading routes clean the Exif and
 * XMP items and preserve the image items and the file geometry. The seekable route reads the
 * `meta` before copying `mdat`, exactly as the ISO-BMFF route does for `moov`.
 */
object Sanitizer {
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
    ): FileFormat = sanitizeWithReport(input, output).format

    /**
     * The same pass as [sanitize], returning what the engine actually removed and what it left
     * unexamined instead of only the format.
     */
    fun sanitizeWithReport(
        input: Source,
        output: Sink,
    ): SanitizationReport {
        val source = input.buffer()
        val format = FormatDetector.detect(readHead(source))
        return when (format) {
            FileFormat.ISO_BMFF -> runEngineWithReport(format, source, output)
            FileFormat.JPEG -> runJpegEngineWithReport(source, output)
            FileFormat.HEIF -> runHeifEngineWithReport(format, source, output)
            FileFormat.UNKNOWN -> throw SanitizationException.UnsupportedFormat(unsupportedMessage())
        }
    }

    /**
     * Sanitizes [input] into [destination], replacing it only once the whole file exists.
     *
     * The temporary is removed on any failure, so a run that dies leaves the directory as it found it
     * apart from the input it was asked to read.
     *
     * ## This is the seekable route
     *
     * A file **can** be read at any offset, so this is not [sanitize]: the ISO-BMFF engine locates the
     * `moov` by offset and reads it **before** it copies the media. The two routes produce the same
     * bytes —that is measured, not assumed— and the difference is what a caller pays: the seekable one
     * knows what it is cleaning before it copies the gigabyte.
     *
     * ISO-BMFF and HEIF both go by offset this way. The other formats go through [sanitize], because
     * the photo engine is a streaming one and the formats that are refused are refused with the same
     * message either way.
     *
     * @throws SanitizationException with the same meanings as [sanitize], plus a read or write failure.
     */
    fun sanitizeFile(
        input: Path,
        destination: Path,
    ): FileFormat = sanitizeFileWithReport(input, destination).format

    /** The same pass as [sanitizeFile], with the engine's record of what it removed and kept. */
    fun sanitizeFileWithReport(
        input: Path,
        destination: Path,
    ): SanitizationReport = sanitizeFileWithReport(input, destination) { Files.deleteIfExists(it) }

    /**
     * The test seam of [sanitizeFile]: lets a test simulate a cleanup that fails without a read-only
     * race, while production always passes [Files.deleteIfExists].
     */
    internal fun sanitizeFile(
        input: Path,
        destination: Path,
        deleteStaging: (Path) -> Boolean,
    ): FileFormat = sanitizeFileWithReport(input, destination, deleteStaging).format

    internal fun sanitizeFileWithReport(
        input: Path,
        destination: Path,
        deleteStaging: (Path) -> Boolean,
    ): SanitizationReport {
        val directory = destination.toAbsolutePath().parent
        var temporary: Path? = null
        return try {
            val staging =
                Files.createTempFile(
                    directory,
                    "${destination.fileName}.metaexorcist-",
                    ".metaexorcist-tmp",
                )
            temporary = staging
            val report = sanitizeFileTo(input, staging)
            Files.move(staging, destination, StandardCopyOption.REPLACE_EXISTING)
            report
        } catch (failure: SanitizationException) {
            deleteStagingQuietly(temporary, failure, deleteStaging)
            throw failure
        } catch (failure: Throwable) {
            val domain = SanitizationException.ReadFailed(failure)
            deleteStagingQuietly(temporary, domain, deleteStaging)
            throw domain
        }
    }

    /** Best-effort cleanup: a failing delete must never mask the failure being reported. */
    private fun deleteStagingQuietly(
        staging: Path?,
        failure: Throwable,
        deleteStaging: (Path) -> Boolean,
    ) {
        if (staging == null) return
        try {
            deleteStaging(staging)
        } catch (cleanup: Throwable) {
            failure.addSuppressed(cleanup)
        }
    }

    /**
     * The work of [sanitizeFile], out of the nesting: a file is read by offset.
     *
     * The format is read from the first bytes, because it decides the route: the ISO-BMFF engine goes
     * by offset, and everything else goes by [sanitize], which knows the photo engine and the
     * refusals.
     */
    private fun sanitizeFileTo(
        input: Path,
        temporary: Path,
    ): SanitizationReport =
        FileChannel.open(input, StandardOpenOption.READ).use { channel ->
            val seekable = FileSeekableInput(channel)
            val detected = FormatDetector.detect(seekable.openAt(0, SNIFF_BYTES).buffer().readByteArray())
            temporary.sink().buffer().use { sink -> sanitizeInto(seekable, detected, input, sink) }
        }

    /** The engine, by the route that fits the format. */
    private fun sanitizeInto(
        seekable: FileSeekableInput,
        detected: FileFormat,
        input: Path,
        sink: BufferedSink,
    ): SanitizationReport =
        when (detected) {
            FileFormat.ISO_BMFF -> {
                // The same translation as the streaming route: a malformed file is a malformed file,
                // and the route that found it must not change what the user is told.
                val record =
                    withEngineErrors {
                        IsoBmffFileSanitizer.sanitizeSeekableReportingWithRecord(seekable, sink)
                    }
                requireClean(record.clean, FileFormat.ISO_BMFF)
                SanitizationReport(detected, record.removed, record.notExamined)
            }
            FileFormat.HEIF -> {
                val record =
                    withEngineErrors {
                        IsoHeifFileSanitizer.sanitizeSeekableReportingWithRecord(seekable, sink)
                    }
                requireClean(record.clean, FileFormat.HEIF)
                SanitizationReport(detected, record.removed, record.notExamined)
            }
            else -> input.source().buffer().use { source -> sanitizeWithReport(source, sink) }
        }
}

/**
 * Runs [block], translating anything the engine throws into the domain set.
 *
 * The split is deliberate: a parse failure means the file is bad and an I/O failure means the
 * plumbing is, and those read very differently to somebody deciding whether to trust the tool.
 *
 * **Both routes go through here.** A file that lies about its size is a bad file, not a broken
 * pipe, and that has to be true whichever route found it.
 */
private fun <T> withEngineErrors(block: () -> T): T =
    try {
        block()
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
 * Runs the engine over a stream, translating anything it throws into the domain set.
 *
 * The translation lives in [withEngineErrors], which the seekable route uses too.
 */
private fun runEngineWithReport(
    format: FileFormat,
    source: BufferedSource,
    output: Sink,
): SanitizationReport {
    val record =
        withEngineErrors {
            output.buffer().use { sink: BufferedSink ->
                IsoBmffFileSanitizer.sanitizeReportingWithRecord(source, sink)
            }
        }
    requireClean(record.clean, FileFormat.ISO_BMFF)
    return SanitizationReport(format, record.removed, record.notExamined)
}

/**
 * A file with no `moov` or with a top-level `moof` was only copied, never cleaned; reporting it
 * as clean would be the exact failure this tool exists to prevent. It is refused with the named
 * not-yet-supported failure for ISO-BMFF (fragmented MP4 is `ISO-1.6`, discarded for now), and
 * as a malformed file for a HEIC the sanitizer could not clean.
 */
private fun requireClean(
    cleaned: Boolean,
    format: FileFormat,
) {
    if (cleaned) return
    if (format == FileFormat.ISO_BMFF) throw SanitizationException.FormatNotYetSupported(format)
    throw SanitizationException.MalformedFile(IllegalStateException("${format.name} was not cleaned"))
}

/**
 * Runs the HEIF engine over a stream, translating any parse failure into the domain's malformed
 * file failure. A HEIC with no `meta` is malformed, never reported as clean.
 */
private fun runHeifEngineWithReport(
    format: FileFormat,
    source: BufferedSource,
    output: Sink,
): SanitizationReport {
    val record =
        withEngineErrors {
            output.buffer().use { sink: BufferedSink ->
                IsoHeifFileSanitizer.sanitizeReportingWithRecord(source, sink)
            }
        }
    requireClean(record.clean, format)
    return SanitizationReport(format, record.removed, record.notExamined)
}

/**
 * Runs the JPEG engine, which rewrites the header and copies the picture through untouched.
 *
 * It reads the header in chunks and never holds the picture, so a photograph of any size costs
 * the same handful of buffers.
 */
private fun runJpegEngineWithReport(
    source: BufferedSource,
    output: Sink,
): SanitizationReport =
    try {
        val removed =
            output.buffer().use { sink: BufferedSink -> JpegSanitizer.sanitizeWithRecord(source, sink) }
        SanitizationReport(FileFormat.JPEG, removed, JPEG_SURVIVING)
    } catch (failure: SanitizationException) {
        throw failure
    } catch (failure: Throwable) {
        throw SanitizationException.ReadFailed(failure)
    }

/** What a JPEG pass never examines or removes; the report says so instead of implying clean. */
private val JPEG_SURVIVING = listOf("jpeg.scan_payload", "jpeg.other_segments")

/** Enough bytes to name any format; more than this is the engine's problem, not the door's. */
private const val SNIFF_BYTES = 64L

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
    try {
        while (head.size < SNIFF_BYTES) {
            val read = peek.read(head, SNIFF_BYTES - head.size)
            if (read < 0) break
        }
    } catch (failure: Throwable) {
        throw SanitizationException.ReadFailed(failure)
    }
    return head.readByteArray()
}

private fun unsupportedMessage(): String =
    "This file's format could not be recognised from its first bytes, so nothing was changed. " +
        "MetaExorcist reads JPEG, MP4/MOV and HEIC."
