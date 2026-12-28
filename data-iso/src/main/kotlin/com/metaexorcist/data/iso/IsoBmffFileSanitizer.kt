package com.metaexorcist.data.iso

import okio.Buffer
import okio.BufferedSink
import okio.BufferedSource
import okio.buffer
import okio.sink
import okio.source
import java.io.File
import java.io.IOException
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions

/**
 * Rewrites a whole MP4 so that every byte outside its `moov` lands on exactly the offset it started
 * at, while the `moov` leaves sanitized and any telemetry track is excised (TELEM).
 *
 * ## The one invariant this class exists to hold
 *
 * `stco` and `co64` hold **absolute file offsets** into `mdat`. Sanitizing never changes the total
 * length of `moov`: [IsoBmffMoovSanitizer] shrinks metadata boxes, [IsoBmffMoovPadder] puts a `free`
 * box back, and TELEM replaces a telemetry `trak` with a zeroed `free` of the same size. Everything
 * outside `moov` therefore lands where it started, and the media is copied through with a fixed
 * 64 KiB window — peak memory is one chunk plus the whole of `moov`, never the file.
 *
 * ## TELEM and `mdat`
 *
 * A telemetry track's own `trak` is zeroed, but its samples still live in `mdat`: the sample tables
 * (`stsz`/`stz2`, `stsc`, `stco`/`co64`) give the absolute byte ranges, and the copy overwrites only
 * those bytes with `0x00`. Ranges outside every `mdat` are refused with [IsoBmffParseException].
 *
 * The seekable route reads every `moov` before touching the media. The streaming route can meet
 * `mdat` before `moov`; in that case it spools the stretch until the `moov` arrives in a private
 * temporary file (owner-only permissions created atomically on POSIX, deleted in `finally` and
 * registered with `deleteOnExit`), so both routes produce the same bytes and the heap bound is
 * unchanged. A non-POSIX filesystem is refused rather than falling back to a readable temp file.
 * An abrupt process death can still leave the temp file to the OS temp-directory cleanup. On
 * Android the app startup sweep removes only its own staging directory, not this JVM temp directory;
 * the spool files are owner-only and left to the OS cleanup on process death.
 *
 * ## What it does not do
 *
 * A file with no `moov` is copied byte for byte; fragmented MP4 (`moof`) is refused by the facade.
 * HEIC is `ISO-1.7`.
 *
 * ## Failures
 *
 * Every rejection is an [IsoBmffParseException]: a truncated header, a payload the file does not
 * actually contain, an inconsistent telemetry sample table, or whatever the sanitizer and padder
 * refuse. Mapping those onto a user-facing error is the use case's job, never this layer's.
 */
object IsoBmffFileSanitizer {
    /**
     * Reads one MP4 from [source] and writes the sanitized one to [sink].
     *
     * [sink] receives bytes as they are produced, so a file that fails halfway leaves a partial file
     * behind. Write to a temporary file and move it into place only on success.
     *
     * @throws IsoBmffParseException if a top-level header or payload is truncated, if `moov` cannot
     *   be sanitized and padded, or if telemetry samples point outside `mdat`.
     */
    fun sanitize(
        source: BufferedSource,
        sink: BufferedSink,
    ) {
        sanitizeReporting(source, sink)
    }

    /**
     * The same pass as [sanitize], and says whether the output is really a cleaned file: a top-level
     * `moov` was sanitized **and** no top-level `moof` was seen.
     *
     * A file with no `moov`, or a fragmented one whose metadata lives in `moof`, is still copied
     * byte for byte by this walk — that is the engine's documented behavior — but it is **not**
     * cleaned, and the facade uses `false` to refuse to report it as unchanged as clean.
     */
    fun sanitizeReporting(
        source: BufferedSource,
        sink: BufferedSink,
    ): Boolean = StreamingFilePass(source, sink).run()

    /**
     * Reads one MP4 from [input] and writes the sanitized one to [sink].
     *
     * The route locates every top-level box by header, reads every `moov` before touching the media,
     * and copies the boxes in order with the sanitized `moov` in place of the original one. Both
     * routes produce the same bytes; [IsoBmffSeekableRouteTest] measures that.
     *
     * @throws IsoBmffParseException if a top-level header or payload is truncated, if `moov` cannot
     *   be sanitized and padded, or if telemetry samples point outside `mdat`.
     */
    fun sanitizeSeekable(
        input: IsoBmffSeekableInput,
        sink: BufferedSink,
    ) {
        sanitizeSeekableReporting(input, sink)
    }

    /**
     * The same pass as [sanitizeSeekable], returning whether the file is really clean: a top-level
     * `moov` was sanitized and there was no top-level `moof`.
     */
    fun sanitizeSeekableReporting(
        input: IsoBmffSeekableInput,
        sink: BufferedSink,
    ): Boolean {
        val boxes = locateTopLevel(input)
        val firstMoofIndex = boxes.indexOfFirst { it.type == TYPE_MOOF }
        val pass = SeekableMoovPass(input, boxes, firstMoofIndex)
        pass.rewriteAll()
        val deferredSeiFailure = pass.deferredSeiFailure
        if (deferredSeiFailure != null && firstMoofIndex < 0) throw deferredSeiFailure
        val multipleMoovs = boxes.count { it.type == TYPE_MOOV } > 1
        if (multipleMoovs && (pass.telemetryRanges.isNotEmpty() || pass.seiSamples.isNotEmpty())) {
            refuseMultipleMoovsWithTelemetry()
        }
        val mdatSpans =
            boxes
                .filter { it.type == TYPE_MDAT }
                .map { SampleRange(it.offset + it.headerSize, it.offset + it.totalSize) }
        val ranges = SampleRanges.merge(pass.telemetryRanges)
        SampleRanges.validate(ranges, mdatSpans)
        val sortedSeiSamples = pass.seiSamples.sortedBy { it.range.start }
        SampleRanges.validate(sortedSeiSamples.map { it.range }, mdatSpans, "Video")
        pass.copy(sortedSeiSamples, ranges, sink)
        verifyMoovSnapshots(input, pass.moovSnapshots)
        return boxes.any { it.type == TYPE_MOOV } && firstMoofIndex < 0
    }
}

/** Mutable state of one seekable pass; a separate class keeps the public method readable. */
private class SeekableMoovPass(
    private val input: IsoBmffSeekableInput,
    private val boxes: List<LocatedBox>,
    private val firstMoofIndex: Int,
) {
    val telemetryRanges = mutableListOf<SampleRange>()
    val seiSamples = mutableListOf<SeiSample>()
    val moovSnapshots = mutableListOf<ValidatedMoov>()
    var deferredSeiFailure: IsoBmffParseException? = null
    private var rewritten: List<IsoBmffBox?> = emptyList()

    fun rewriteAll() {
        rewritten =
            boxes.mapIndexed { index, box ->
                if (box.type != TYPE_MOOV) {
                    null
                } else {
                    if (box.extendsToEnd) refuseMoovToEnd()
                    val original = IsoBmffBox.read(input.openAt(box.offset, box.totalSize).buffer())
                    val originalBytes = Buffer().apply { IsoBmffBox.write(original, this) }.readByteArray()
                    val result = sanitizedMoov(original)
                    telemetryRanges += result.telemetryRanges
                    if (firstMoofIndex < 0 || index < firstMoofIndex) {
                        try {
                            seiSamples += result.retainedTracks.flatMap(IsoBmffSeiSamples::samples)
                        } catch (failure: IsoBmffParseException) {
                            if (deferredSeiFailure == null) deferredSeiFailure = failure
                        }
                    }
                    moovSnapshots += ValidatedMoov(box.offset, box.totalSize, originalBytes)
                    result.moov
                }
            }
    }

    fun copy(
        sortedSeiSamples: List<SeiSample>,
        ranges: List<SampleRange>,
        sink: BufferedSink,
    ) {
        boxes.forEachIndexed { index, box ->
            val moov = rewritten[index]
            val activeSei = if (firstMoofIndex >= 0 && index > firstMoofIndex) emptyList() else sortedSeiSamples
            when {
                box.type in TOP_LEVEL_METADATA_TYPES ->
                    writeReplacedMetadataBox(box, input.size - box.offset, sink)
                box.type == TYPE_MDAT -> {
                    val source = input.openAt(box.offset, box.totalSize).buffer()
                    val plan = MdatCopyPlan(ranges, activeSei, IsoBmffSeiSanitizer.GPS_SIGNATURE)
                    IsoBmffSeiMdatCopy.copy(source, sink, box.totalSize, box.offset, plan)
                }
                moov == null -> copyRange(input, box, sink, emptyList())
                else -> IsoBmffBox.write(moov, sink)
            }
        }
    }
}

private const val TYPE_MOOV = "moov"
private const val TYPE_MOOF = "moof"
private const val TYPE_MDAT = "mdat"
private val TOP_LEVEL_METADATA_TYPES = setOf("meta", "udta", "uuid")
private const val SPOOL_PREFIX = "metaexorcist-telem-"
private const val SPOOL_SUFFIX = ".tmp"
internal const val MAX_HEADER_BYTES = 32
private const val UNBOUNDED = Long.MAX_VALUE

/**
 * The streaming walk. It keeps the small amount of state that spans boxes — the telemetry ranges
 * learned from `moov`, the `mdat` spans seen, the source offset, and the optional spool — and
 * processes one box per step.
 */
private class StreamingFilePass(
    private val source: BufferedSource,
    private val sink: BufferedSink,
) {
    private val copier = StreamingCopyState(source, sink, SPOOL_PREFIX, TOP_LEVEL_METADATA_TYPES)
    private var sanitizedMoov = false
    private var fragmented = false
    private var moovCount = 0
    private val telemetryRanges = mutableListOf<SampleRange>()
    private var mergedTelemetryRanges: List<SampleRange> = emptyList()
    private val seiSamples = mutableListOf<SeiSample>()
    private var mergedSeiSamples: List<SeiSample> = emptyList()
    private var deferredSeiFailure: IsoBmffParseException? = null

    fun run(): Boolean {
        try {
            while (!source.exhausted()) processNextBox()
            if (!fragmented) deferredSeiFailure?.let { throw it }
            val seiTargets = if (fragmented) emptyList() else mergedSeiSamples
            copier.drainSpool(mergedTelemetryRanges, seiTargets)
            SampleRanges.validate(mergedTelemetryRanges, copier.mdatSpans)
            SampleRanges.validate(seiTargets.map { it.range }, copier.mdatSpans, "Video")
            return sanitizedMoov && !fragmented
        } finally {
            copier.closeSpool()
        }
    }

    private fun processNextBox() {
        val boxStart = copier.sourceOffset
        val header = peekHeader(source)
        if (header.type == TYPE_MOOF) fragmented = true
        if (header.type == TYPE_MOOV) {
            readAndWriteMoov(header)
        } else {
            copyNonMoov(header, boxStart)
        }
    }

    private fun readAndWriteMoov(header: IsoBmffHeader) {
        if (header.extendsToEnd) refuseMoovToEnd()
        val original = IsoBmffBox.read(source)
        copier.sourceOffset += header.declaredSize
        moovCount++
        val result = sanitizedMoov(original)
        telemetryRanges += result.telemetryRanges
        if (!fragmented) {
            try {
                seiSamples += result.retainedTracks.flatMap(IsoBmffSeiSamples::samples)
            } catch (failure: IsoBmffParseException) {
                if (deferredSeiFailure == null) deferredSeiFailure = failure
            }
        }
        if (moovCount > 1 && (telemetryRanges.isNotEmpty() || seiSamples.isNotEmpty())) {
            refuseMultipleMoovsWithTelemetry()
        }
        mergedTelemetryRanges = SampleRanges.merge(telemetryRanges)
        mergedSeiSamples = seiSamples.sortedBy { it.range.start }
        sanitizedMoov = true
        copier.drainSpool(mergedTelemetryRanges, if (fragmented) emptyList() else mergedSeiSamples)
        IsoBmffBox.write(result.moov, sink)
    }

    private fun copyNonMoov(
        header: IsoBmffHeader,
        boxStart: Long,
    ) {
        val totalBytes = if (header.extendsToEnd) UNBOUNDED else header.declaredSize
        val zeroRanges =
            if (header.type == TYPE_MDAT && sanitizedMoov) mergedTelemetryRanges else emptyList()
        val seiTargets = if (fragmented) emptyList() else mergedSeiSamples
        val plan = MdatCopyPlan(zeroRanges, seiTargets, IsoBmffSeiSanitizer.GPS_SIGNATURE)
        copier.copyNonTarget(header, boxStart, totalBytes, plan, sanitizedMoov)
    }
}

internal class Spool(
    val file: File,
    val sink: BufferedSink,
    val startOffset: Long,
) {
    var writtenBytes: Long = 0

    fun drainTo(
        output: BufferedSink,
        zeroRanges: List<SampleRange>,
        seiSamples: List<SeiSample> = emptyList(),
    ) {
        try {
            sink.close()
            file.source().buffer().use { spooled ->
                val plan = MdatCopyPlan(zeroRanges, seiSamples, IsoBmffSeiSanitizer.GPS_SIGNATURE)
                IsoBmffSeiMdatCopy.copy(spooled, output, writtenBytes, startOffset, plan)
            }
        } catch (failure: IOException) {
            throw spoolFailure(failure)
        }
    }
}

internal fun createSpoolFile(prefix: String = SPOOL_PREFIX): File {
    if ("posix" !in FileSystems.getDefault().supportedFileAttributeViews()) {
        throw IsoBmffParseException(
            "Temporary telemetry spool requires POSIX owner-only permissions, which this filesystem does not support",
        )
    }
    val permissions = PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------"))
    val file =
        try {
            Files.createTempFile(prefix, SPOOL_SUFFIX, permissions).toFile()
        } catch (_: UnsupportedOperationException) {
            throw IsoBmffParseException(
                "Temporary telemetry spool cannot apply POSIX owner-only permissions",
            )
        }
    file.deleteOnExit()
    return file
}

internal fun deleteSpoolFile(file: File) {
    if (!file.delete() && file.exists()) file.deleteOnExit()
}

internal fun spoolFailure(failure: IOException): IsoBmffParseException =
    IsoBmffParseException("Temporary telemetry spool failed: ${failure.message ?: failure::class.java.simpleName}")

/** Runs the `moov` sanitizer and pads it back to the length it arrived with. */
private fun sanitizedMoov(moov: IsoBmffBox): SanitizedMoov {
    val sanitized = IsoBmffMoovSanitizer.sanitizeWithTelemetry(moov)
    return SanitizedMoov(
        IsoBmffMoovPadder.pad(moov, sanitized.moov),
        sanitized.telemetryRanges,
        sanitized.retainedTracks,
    )
}

private fun refuseMoovToEnd(): Nothing =
    throw IsoBmffParseException(
        "The '$TYPE_MOOV' at the top level declares size 0, which means it runs to the " +
            "end of the file; that length cannot be kept when sanitizing shrinks it, so " +
            "the file is refused",
    )

private fun refuseMultipleMoovsWithTelemetry(): Nothing =
    throw IsoBmffParseException(
        "File has more than one '$TYPE_MOOV' box and a telemetry track; which sample table " +
            "to trust is ambiguous, so the file is refused",
    )

/** Every top-level box of [input], located by reading **only** their headers. */
internal fun locateTopLevel(input: IsoBmffSeekableInput): List<LocatedBox> {
    val boxes = mutableListOf<LocatedBox>()
    var offset = 0L
    while (offset < input.size) {
        val header = readHeaderAt(input, offset)
        val total = if (header.extendsToEnd) input.size - offset else header.declaredSize
        boxes.add(LocatedBox(offset, total, header.type, header.extendsToEnd, header.headerSize))
        offset = if (total > input.size - offset) input.size else offset + total
    }
    return boxes
}

internal fun readHeaderAt(
    input: IsoBmffSeekableInput,
    offset: Long,
): IsoBmffHeader = IsoBmffHeader.read(input.openAt(offset, MAX_HEADER_BYTES.toLong()).buffer())

internal fun copyRange(
    input: IsoBmffSeekableInput,
    box: LocatedBox,
    sink: BufferedSink,
    zeroRanges: List<SampleRange>,
) {
    val source = input.openAt(box.offset, box.totalSize).buffer()
    SampleRanges.copy(source, sink, box.totalSize, box.offset, zeroRanges)
}

/**
 * Re-reads every `moov` after the copy; a concurrent in-place writer that changed the movie while
 * the media was copied makes the telemetry ranges stale, so the run is refused instead of publishing
 * a mask the validated movie no longer describes.
 */
private fun verifyMoovSnapshots(
    input: IsoBmffSeekableInput,
    snapshots: List<ValidatedMoov>,
) {
    for (snapshot in snapshots) {
        val current =
            try {
                input.openAt(snapshot.offset, snapshot.totalSize).buffer().use {
                    it.readByteArray()
                }
            } catch (failure: IOException) {
                throw IsoBmffParseException(
                    "Could not re-read '$TYPE_MOOV' at offset ${snapshot.offset}: " +
                        (failure.message ?: failure::class.java.simpleName),
                )
            }
        if (!current.contentEquals(snapshot.originalBytes)) {
            throw IsoBmffParseException(
                "Seekable input changed its '$TYPE_MOOV' at offset ${snapshot.offset} while sanitizing; " +
                    "refusing stale telemetry ranges",
            )
        }
    }
}

internal fun peekHeader(source: BufferedSource): IsoBmffHeader {
    val peek = source.peek()
    peek.request(MAX_HEADER_BYTES.toLong())
    return IsoBmffHeader.read(peek)
}

internal data class LocatedBox(
    val offset: Long,
    val totalSize: Long,
    val type: String,
    val extendsToEnd: Boolean,
    val headerSize: Int,
)

private data class ValidatedMoov(
    val offset: Long,
    val totalSize: Long,
    val originalBytes: ByteArray,
)
