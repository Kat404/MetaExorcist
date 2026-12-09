package com.metaexorcist.core

/**
 * The file families this tool knows how to read, and the one it does not.
 *
 * `UNKNOWN` is a real answer rather than an error path: a user who hands the app a PDF has not done
 * anything wrong, and saying "unsupported" with the first bytes quoted is more use to them than a
 * crash with a stack trace.
 */
enum class FileFormat {
    /** A still image: `FF D8 FF`. The Exif half is `J1`–`J3`. */
    JPEG,

    /** ISO base media: MP4, MOV, 3GP, DASH segments, anything built out of boxes. */
    ISO_BMFF,

    /** HEIF and its relatives, including HEIC. Item-based, not sample-based — see `ISO-1.7`. */
    HEIF,

    /** Anything else, including a file too short to carry a header. */
    UNKNOWN,
}

/**
 * Decides what a file is from its first bytes.
 *
 * ## Why bytes and not the extension
 *
 * A phone hands over whatever the user picked, and a `.jpg` that is really a PNG is a thing that
 * happens: WhatsApp renames, messengers transcode and mislabel, and the file manager happily shows a
 * name the bytes do not back. Sniffing the header is the only thing that cannot be lied to, and it is
 * what decides whether the engine opens the file at all.
 *
 * ## Why UNKNOWN is the expensive answer
 *
 * In a tool whose whole promise is "this file no longer carries your location", the one failure that
 * is worse than a crash is a file that goes through untouched and is reported as clean. `UNKNOWN`
 * exists to make that impossible: routing a file to the wrong engine, or to none, is always safer
 * than guessing. It is also why the boundaries below are deliberately generous about what counts as
 * ISO base media and deliberately strict about what counts as HEIF.
 *
 * ## The two that look alike
 *
 * ISO-BMFF and HEIF both start with a box, and the `ftyp` box carries a brand. Splitting them means
 * reading the major brand **and** the whole compatible-brand list: a HEIC whose major brand is the
 * generic `mif1` still names `heic` further down. Getting this backwards sends a photo down the video
 * path, which then refuses to find a `moov`.
 *
 * The compatible list is scanned up to the size the box declares, not up to a fixed window. A real
 * HEIC from this machine declares a 28-byte `ftyp` with `mif1 heic miaf`; a longer one exists, and a
 * fixed window would silently turn it into `UNKNOWN`.
 *
 * ## What it deliberately does not do
 *
 * It does not validate the file. A header can lie and still be recognised; whether the body parses is
 * the engine's problem and its own error message. Sniffing exists to route, not to certify.
 */
object FormatDetector {
    /** Enough of a `ftyp` box to read its size, its type and the major brand. */
    private const val MINIMUM_HEADER_BYTES = 12

    /** A declared size past this is not a brand list we are willing to scan; the file is not ours. */
    private const val MAX_FTYP_BYTES = 4096

    /** Width of the big-endian `size` field every box header starts with. */
    private const val SIZE_FIELD_LENGTH = 4

    /** Bits in a byte: the size field is read one byte at a time, big-endian. */
    private const val BYTE_BITS = 8

    private const val TYPE_OFFSET = 4

    private const val TYPE_LENGTH = 4

    private const val BRAND_OFFSET = 8

    private const val BRAND_LENGTH = 4

    /** `version(0)` + `flags` occupy four bytes between the box header and the first brand. */
    private const val MINOR_VERSION_LENGTH = 4

    /** JPEG opens with SOI followed by the first marker; `E0` is APP0, but any third byte will do. */
    private val JPEG_START = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())

    private const val TYPE_FTYP = "ftyp"

    /**
     * `styp` is the same box with a different meaning: it opens a self-initialising DASH or CMAF
     * segment. It is not the common case, but it is the spec's own marker for the fragmented one and
     * reading it as unknown would reject a file the engine handles perfectly well.
     */
    private const val TYPE_STYP = "styp"

    /**
     * Top-level types that identify an ISO base media file **even without an `ftyp`**.
     *
     * `ftyp` is mandatory in the specification and absent in the wild often enough to matter: older
     * QuickTime files, and anything a tool has rewritten without re-emitting the header. The check is
     * on a fixed offset, never a search, so it cannot mistake a `moov` buried in someone else's
     * payload for a box header — which is the failure mode a recursive scan would have.
     */
    private val ISO_BMFF_TOP_LEVEL_TYPES =
        setOf(TYPE_FTYP, TYPE_STYP, "moov", "mdat", "free", "skip", "wide", "uuid", "moof", "sidx")

    private val HEIF_BRANDS =
        setOf(
            "heic", "heix", "heim", "heis", "hevc", "hevx", "hevm", "hevs",
            "mif1", "miaf", "msf1",
        )

    /** Returns what [bytes] starts with, or [FileFormat.UNKNOWN] when it cannot tell. */
    fun detect(bytes: ByteArray): FileFormat =
        when {
            bytes.startsWith(JPEG_START) -> FileFormat.JPEG
            !bytes.opensIsoBaseMediaBox() -> FileFormat.UNKNOWN
            bytes.namesHeifBrand() -> FileFormat.HEIF
            else -> FileFormat.ISO_BMFF
        }

    private fun ByteArray.startsWith(prefix: ByteArray): Boolean =
        size >= prefix.size && copyOfRange(0, prefix.size).contentEquals(prefix)

    private fun ByteArray.opensIsoBaseMediaBox(): Boolean = textAt(TYPE_OFFSET, TYPE_LENGTH) in ISO_BMFF_TOP_LEVEL_TYPES

    /** True when the major brand or any compatible brand names HEIF. */
    private fun ByteArray.namesHeifBrand(): Boolean {
        if (textAt(TYPE_OFFSET, TYPE_LENGTH) != TYPE_FTYP) return false
        return brands().any { it in HEIF_BRANDS }
    }

    /**
     * Every four-character brand this `ftyp` declares: the major one first, then the compatible ones.
     *
     * The list is read up to the size the box declares rather than up to a fixed number of bytes, so
     * a long brand list cannot push a real `heic` out of view.
     */
    private fun ByteArray.brands(): List<String> {
        val declared = sizeField()
        val limit = minOf(size, declared.coerceAtMost(MAX_FTYP_BYTES))
        val first = BRAND_OFFSET
        val after = first + BRAND_LENGTH + MINOR_VERSION_LENGTH
        if (limit <= first || limit < after) return emptyList()
        val major = copyOfRange(first, first + BRAND_LENGTH).toString(Charsets.ISO_8859_1)
        val compatible =
            (after until limit - BRAND_LENGTH + 1 step BRAND_LENGTH).mapNotNull { at ->
                copyOfRange(at, at + BRAND_LENGTH).toString(Charsets.ISO_8859_1)
            }
        return listOf(major) + compatible
    }

    /** The declared length of the first box, or a value that keeps [brands] from reading anything. */
    private fun ByteArray.sizeField(): Int {
        if (size < MINIMUM_HEADER_BYTES) return 0
        return copyOfRange(0, SIZE_FIELD_LENGTH).fold(0) { acc, b -> (acc shl BYTE_BITS) or (b.toInt() and 0xFF) }
    }

    /** The [length] bytes at [offset] as text, or `null` when they are not there. */
    private fun ByteArray.textAt(
        offset: Int,
        length: Int,
    ): String? =
        if (offset + length > size) null else copyOfRange(offset, offset + length).toString(Charsets.ISO_8859_1)
}

/** Raised when a file is not one of the families this tool knows. The app turns this into a message. */
class UnsupportedMediaException(
    message: String,
) : RuntimeException(message)
