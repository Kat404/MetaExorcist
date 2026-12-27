package com.metaexorcist.core

import okio.Buffer
import okio.BufferedSink
import okio.BufferedSource

/**
 * Strips the metadata out of a JPEG, and keeps the one thing in it that is not metadata.
 *
 * ## What goes, and what comes back
 *
 * The `APP1` segment that carries Exif goes, and so does the one that carries XMP. What comes back
 * is a new `APP1` holding **only the orientation**: the tag that says which way up the picture is.
 *
 * ## Why the orientation is the exception
 *
 * Exif is not a bag of junk — one of its tags is load-bearing. Delete it and the picture is still
 * there, but every viewer outside this tool sees it sideways, because the pixels were never rotated:
 * the *tag* said they were. So the orientation is read out of the Exif before the Exif goes, and it
 * is written back on its own.
 *
 * ## What goes with it
 *
 * The Exif block also carries the camera's name, the model, the software and the time. None of that
 * is the GPS, and all of it says which machine took the picture, which is the whole reason this tool
 * exists. It goes with the block.
 *
 * ## The thumbnail
 *
 * `IFD1` is a second, smaller image embedded in the Exif — the thumbnail — and in the wild it brings
 * its own Exif with its own GPS. Removing the Exif block removes the thumbnail with it. That is the
 * price of not walking into every corner of the format, and it is a price worth paying: the
 * thumbnail is a preview, not the picture.
 *
 * ## The picture is not touched
 *
 * Everything from the `SOS` through `EOI` is entropy-coded picture data, and it is copied byte for
 * byte. The bytes a decoder sees are the bytes that came in, and the header is the only thing
 * rewritten. A trailer after `EOI` (MP4, gain map) is classified and stripped, or refused.
 *
 * ## What is not covered
 *
 * A JPEG carries more than Exif: `COM` comments, an `APP13` Photoshop block and an `APP2` colour
 * profile all fit in a header, and none of them is read here. This engine removes what it has been
 * asked to remove — the blocks a photograph's identity actually travels in — and says so in the
 * KDoc rather than implying it has swept the format.
 */
internal object JpegSanitizer {
    /** The tag that says which way up the picture is. */
    private const val ORIENTATION_TAG = 0x0112

    /** The six bytes an Exif `APP1` payload starts with. */
    private val EXIF_HEADER = "Exif\u0000\u0000".toByteArray(Charsets.US_ASCII)

    /** The twenty-nine bytes an XMP `APP1` payload starts with. */
    private val XMP_HEADER = "http://ns.adobe.com/xap/1.0/\u0000".toByteArray(Charsets.US_ASCII)

    /**
     * The extended XMP, in its own `APP1`.
     *
     * When the metadata does not fit in the standard XMP packet, the rest goes here — with its own
     * namespace, and with the same GPS inside it. Lightroom, Photoshop and several cameras write it,
     * so leaving it behind is leaving the metadata behind.
     */
    private val XMP_EXTENSION_HEADER =
        "http://ns.adobe.com/xmp/extension/\u0000".toByteArray(Charsets.US_ASCII)

    /** The marker of the segment that carries both Exif and XMP. */
    private const val APP1_MARKER = JpegSegments.APP1

    /** The marker of an `APP2` segment, where ICC profiles and MPF indexes live. */
    private const val APP2_MARKER = 0xE2

    /** The MPF index header (`MPF\0`) inside an `APP2`; other `APP2` payloads are left alone. */
    private val MPF_HEADER = "MPF\u0000".toByteArray(Charsets.US_ASCII)

    /** The `0xFF` that opens every marker. */
    private const val MARKER = 0xFF

    /** How much is read at a time while looking for the scan. */
    private const val CHUNK = 64 * 1024

    /**
     * Largest JPEG header the sanitizer will hold in memory.
     *
     * A camera header is far smaller; an untrusted file that starts with the JPEG magic and never
     * shows an `SOS` would otherwise make the app buffer the whole file and die with an OOM.
     */
    private const val MAX_HEADER_BYTES = 8 * 1024 * 1024

    /** How many bytes a marker takes: the `0xFF` and the marker byte. */
    private const val MARKER_BYTES: Int = 2

    /** The byte that opens every marker. */
    private const val MARKER_BYTE: Byte = 0xFF.toByte()

    /** The byte of the marker that starts the scan. */
    private const val SCAN_BYTE: Byte = 0xDA.toByte()

    /** The two bytes a JPEG opens with. */
    private const val SOI_LENGTH = 2

    /** The TIFF magic number, 42. */
    private const val TIFF_MAGIC = 42

    /** Where IFD0 sits in a TIFF block, counted from the start of the block. */
    private const val IFD0_OFFSET = 8

    /** The TIFF field type of a SHORT. */
    private const val TYPE_SHORT = 3

    /**
     * Reads [source], drops what is metadata, and writes the result to [sink].
     *
     * The header is read in chunks and the picture is never held in memory, so a photograph of any
     * size costs the same handful of buffers.
     *
     * @throws SanitizationException.MalformedFile if the file holds no scan, and so no picture.
     */
    fun sanitize(
        source: BufferedSource,
        sink: BufferedSink,
    ) {
        val bytes = readHeader(source).readByteArray()
        val segments = JpegSegments.walk(bytes)
        val scan =
            segments.firstOrNull { it.marker == JpegSegments.SOS }
                ?: throw SanitizationException.MalformedFile(
                    IllegalStateException("this JPEG holds no scan marker, so it holds no picture to keep"),
                )
        requireCompleteScan(bytes, scan)

        val out = Buffer()
        // The `SOI` is not a segment the walk reports: it is the two bytes every JPEG opens with,
        // and they are copied like everything else.
        out.write(bytes, 0, SOI_LENGTH)
        for (segment in segments) {
            if (segment.marker == JpegSegments.SOS) break
            val isApp1 = segment.marker == APP1_MARKER
            val isMpf = segment.marker == APP2_MARKER && bytes.startsWithAt(segment, MPF_HEADER)
            // Only Exif/XMP `APP1` and the `MPF` index in `APP2` are inspected. Other `APP2`
            // payloads (ICC, etc.) and comments are somebody else's data and stay.
            when {
                isApp1 && bytes.startsWithAt(segment, EXIF_HEADER) -> {
                    // The orientation is read out of the block before the block goes, and it comes
                    // back on its own. A block with no orientation leaves nothing behind.
                    val payload = bytes.copyOfRange(segment.payloadStart, segment.payloadEnd)
                    val orientation = orientationOf(payload)
                    if (orientation != null) out.write(exifSegmentWith(orientation))
                }
                isApp1 && bytes.startsWithAt(segment, XMP_HEADER) -> Unit
                isApp1 && bytes.startsWithAt(segment, XMP_EXTENSION_HEADER) -> Unit
                isMpf -> Unit
                else -> out.write(bytes, segment.offset, segment.payloadEnd - segment.offset)
            }
        }
        sink.writeAll(out)
        // The scan through EOI is the picture, copied byte for byte; the trailer behind it is
        // classified and stripped (or the file is refused) by JpegTrailer.
        JpegTrailer.copyScanAndHandleTrailer(sink, bytes, scan.offset, scan.payloadEnd, source)
    }

    /**
     * The header of the file, read until the marker that starts the scan shows up.
     *
     * The header has no fixed size — a big Exif block or an ICC profile can be megabytes — and the
     * picture behind it must never be pulled into memory, so the header is found by reading until
     * the scan appears.
     */
    private fun readHeader(source: BufferedSource): Buffer {
        val header = Buffer()
        val chunk = ByteArray(CHUNK)
        // The last bytes of the previous chunk, so a marker split across two of them is still seen.
        var tail = ByteArray(0)
        var spent = false
        while (!spent) {
            val budget = MAX_HEADER_BYTES - header.size
            if (budget <= 0) {
                throw SanitizationException.MalformedFile(
                    IllegalStateException(
                        "JPEG header exceeds the ${MAX_HEADER_BYTES}-byte limit without a scan marker",
                    ),
                )
            }
            // Never read past the budget: a chunk that starts with SOS but also crosses the limit
            // must be inspected for the marker before the file is refused.
            val read = source.read(chunk, 0, minOf(chunk.size.toLong(), budget).toInt())
            if (read == -1) {
                spent = true
            } else {
                val fresh = chunk.copyOf(read)
                header.write(fresh)
                val window = tail + fresh
                // The walk is O(header) and this runs on every chunk, so a big header would cost
                // its square. The cheap scan first: only walk when this chunk might hold the
                // marker.
                spent = holdsScanMarker(window) && findsScan(header)
                tail =
                    if (window.size <= TAIL_BYTES) {
                        window
                    } else {
                        window.copyOfRange(window.size - TAIL_BYTES, window.size)
                    }
            }
        }
        return header
    }

    /** Keeps the leading `FF` when a chunk ends in `FF DA <len-hi>` and the marker is still incomplete. */
    private const val TAIL_BYTES: Int = MARKER_BYTES + 1

    /** Whether [bytes] hold the two bytes that start the scan. */
    private fun holdsScanMarker(bytes: ByteArray): Boolean {
        for (index in 0 until bytes.size - 1) {
            if (bytes[index] == MARKER_BYTE && bytes[index + 1] == SCAN_BYTE) return true
        }
        return false
    }

    /** Whether the header read so far already holds the complete marker that starts the scan. */
    private fun findsScan(header: Buffer): Boolean {
        val bytes = header.snapshot().toByteArray()
        val scan = JpegSegments.walk(bytes).firstOrNull { it.marker == JpegSegments.SOS } ?: return false
        return bytes.size >= scan.payloadEnd
    }

    private fun requireCompleteScan(
        bytes: ByteArray,
        scan: JpegSegment,
    ) {
        if (bytes.size < scan.payloadEnd) {
            throw SanitizationException.MalformedFile(
                IllegalStateException(
                    "its scan marker declares ${scan.payloadEnd - scan.offset} bytes " +
                        "and only ${bytes.size - scan.offset} are present, so the picture is truncated",
                ),
            )
        }
    }

    /** Whether the payload of [segment] in this byte array begins with [prefix]. */
    private fun ByteArray.startsWithAt(
        segment: JpegSegment,
        prefix: ByteArray,
    ): Boolean =
        segment.payloadEnd - segment.payloadStart >= prefix.size &&
            segment.payloadStart >= 0 &&
            segment.payloadEnd <= size &&
            prefix.indices.all { this[segment.payloadStart + it] == prefix[it] }

    /**
     * The orientation the Exif block declares, or `null` when it declares none.
     *
     * A block that does not parse is a block that goes, orientation or not: whatever is inside it
     * goes with it, and a file whose Exif is broken is still a file whose picture is fine. A block
     * that lies about its own offsets is exactly that case, so the index errors a corrupt block can
     * raise are caught here too.
     */
    private fun orientationOf(payload: ByteArray): Int? {
        val exif =
            try {
                ExifTiff.read(payload)
            } catch (_: IllegalArgumentException) {
                null
            } catch (_: IndexOutOfBoundsException) {
                null
            }
        val entry = exif?.ifd0?.entries?.firstOrNull { it.tag == ORIENTATION_TAG }
        return try {
            entry?.let { exif.valueOf(it) }
        } catch (_: IndexOutOfBoundsException) {
            null
        }
    }

    /**
     * A fresh `APP1` segment carrying nothing but the orientation.
     *
     * The block is written big-endian whatever the original was: every Exif block carries its own
     * byte order, so a decoder reads this one correctly, and one code path is one thing to get
     * wrong.
     */
    private fun exifSegmentWith(orientation: Int): ByteArray {
        val payload =
            Buffer()
                .write(EXIF_HEADER)
                .writeByte('M'.code)
                .writeByte('M'.code)
                .writeShort(TIFF_MAGIC)
                .writeInt(IFD0_OFFSET)
                .writeShort(1)
                .writeShort(ORIENTATION_TAG)
                .writeShort(TYPE_SHORT)
                .writeInt(1)
                .writeShort(orientation)
                .writeShort(0)
                .writeInt(0)
        val segment = Buffer()
        segment.writeByte(MARKER)
        segment.writeByte(APP1_MARKER)
        segment.writeShort(payload.size.toInt() + 2)
        segment.write(payload, payload.size)
        return segment.readByteArray()
    }
}
