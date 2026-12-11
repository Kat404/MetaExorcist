package com.metaexorcist.data.iso

import okio.Source

/**
 * A file the engine can read at any offset.
 *
 * ## Why this exists
 *
 * The engine had **one** reading route: the one that consumes the `Source` it is given. That route
 * serves both cases —a file and a `ContentResolver`— but it cannot go back, and going back is what
 * lets the engine answer a question before it pays for it: *where is the `moov`, and what is in it?*
 *
 * On a seekable input the answer costs a few dozen bytes: the top-level headers are read at their
 * offsets and the payloads are stepped over, never read. The `moov` is located, read and sanitized
 * **before** the media is copied —so an implementation that only wants the metadata never pays for
 * the gigabyte.
 *
 * ## The contract
 *
 * [openAt] must return a **fresh** stream every time: the caller may open the same range twice, and
 * the two streams must not interfere. A range that runs past the end of the file may simply end
 * early —the caller checks against [size].
 */
interface IsoBmffSeekableInput {
    /** How many bytes the file holds. */
    val size: Long

    /**
     * A fresh stream over the bytes in `[offset, offset + length)`.
     *
     * The stream ends at the end of the file, which may be **before** `offset + length`: a file that
     * declares more bytes than it holds is a broken file, and the caller finds out because the copy
     * runs short —the same way the streaming route finds out, by running out of source.
     */
    fun openAt(offset: Long, length: Long): Source
}
