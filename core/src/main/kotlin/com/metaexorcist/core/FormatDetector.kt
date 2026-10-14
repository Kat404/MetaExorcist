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

    /** ISO base media: MP4, MOV, 3GP, anything whose first box is an `ftyp` with a movie brand. */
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
 * ## The two that look alike
 *
 * ISO-BMFF and HEIF both start with an `ftyp` box, and that is the whole problem: a camera writes
 * `mif1` as the major brand of a HEIC file and `isom` as the major brand of an MP4. Splitting them
 * means reading the brand **and** the compatible-brand list, because a HEIC whose major brand is the
 * generic `mif1` still names `heic` further down. Getting this backwards sends a photo down the video
 * path, which then refuses to find a `moov`.
 *
 * ## What it deliberately does not do
 *
 * It does not validate the file. A header can lie and still be recognised; whether the body parses is
 * the engine's problem and its own error message. Sniffing exists to route, not to certify.
 */
object FormatDetector {
    /** Enough of a `ftyp` box to read its size, its type, the major brand and one compatible brand. */
    private const val HEADER_BYTES = 16

    /** JPEG opens with SOI followed by the first marker; `E0` is APP0, but any third byte will do. */
    private val JPEG_START = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())

    private const val TYPE_OFFSET = 4

    private const val BRAND_OFFSET = 8

    private const val BRAND_LENGTH = 4

    /** `qt  ` has trailing spaces that `trim()` would eat and turn it into a different brand. */
    private const val QUICKTIME_BRAND = "qt  "

    private val HEIF_BRANDS =
        setOf(
            "heic", "heix", "heim", "heis", "hevc", "hevx", "hevm", "hevs",
            "mif1", "miaf", "msf1", "crx ",
        )

    /** Returns what [bytes] starts with, or [FileFormat.UNKNOWN] when it cannot tell. */
    fun detect(bytes: ByteArray): FileFormat =
        when {
            bytes.startsWith(JPEG_START) -> FileFormat.JPEG
            bytes.boxesFtyp() -> if (bytes.namesHeif()) FileFormat.HEIF else FileFormat.ISO_BMFF
            else -> FileFormat.UNKNOWN
        }

    /**
     * Returns [format] when it is one this tool can open, and throws otherwise.
     *
     * The message quotes the first bytes so a user can tell "that is not a photo" from "the app is
     * broken", which are very different problems with the same symptom.
     *
     * @throws UnsupportedMediaException if [format] is [FileFormat.UNKNOWN].
     */
    fun requireKnown(format: FileFormat): FileFormat {
        if (format == FileFormat.UNKNOWN) {
            throw UnsupportedMediaException(
                "This file's format could not be recognised from its first bytes, so nothing was " +
                    "changed. MetaExorcist reads JPEG, MP4/MOV and HEIC.",
            )
        }
        return format
    }

    /** True when the fourth-to-eighth bytes spell `ftyp`, which is how every ISO base media file opens. */
    private fun ByteArray.boxesFtyp(): Boolean = sliceAt(TYPE_OFFSET, "ftyp") != null

    /** True when [prefix] matches the opening bytes, tolerating an input shorter than the prefix. */
    private fun ByteArray.startsWith(prefix: ByteArray): Boolean =
        size >= prefix.size && copyOfRange(0, prefix.size).contentEquals(prefix)

    /**
     * True when the major brand or any compatible brand names HEIF.
     *
     * The compatible list is scanned because a `mif1` major brand on its own is not enough to tell a
     * still image from a motion HEIF, and because some encoders put the specific brand second.
     */
    private fun ByteArray.namesHeif(): Boolean {
        val major = sliceAt(BRAND_OFFSET, null) ?: return false
        if (major == QUICKTIME_BRAND) return false
        if (major in HEIF_BRANDS) return true
        return brands().any { it in HEIF_BRANDS }
    }

    /** Every four-character brand this header declares: the major one first, then the compatible ones. */
    private fun ByteArray.brands(): List<String> {
        val major = sliceAt(BRAND_OFFSET, null) ?: return emptyList()
        val rest = copyOfRange(BRAND_OFFSET + BRAND_LENGTH + 4, minOf(size, HEADER_BYTES + 64))
        val compatible =
            (0 until rest.size / BRAND_LENGTH).mapNotNull { offset ->
                sliceAt(BRAND_OFFSET + BRAND_LENGTH + 4 + offset, null)
            }
        return listOf(major) + compatible
    }

    /**
     * The four bytes at [offset] as text, or `null` when they are not there.
     *
     * [expected] short-circuits a mismatch so the common case reads as a comparison, not a substring
     * search that could match `ftyp` in the middle of a payload.
     */
    private fun ByteArray.sliceAt(
        offset: Int,
        expected: String?,
    ): String? {
        if (offset + BRAND_LENGTH > size) return null
        val slice = copyOfRange(offset, offset + BRAND_LENGTH).toString(Charsets.ISO_8859_1)
        return if (expected == null || slice == expected) slice else null
    }
}

/** Raised when a file is not one of the families this tool knows. The app turns this into a message. */
class UnsupportedMediaException(
    message: String,
) : RuntimeException(message)