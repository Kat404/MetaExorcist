package com.metaexorcist.app

import com.metaexorcist.core.FileFormat
import com.metaexorcist.core.SanitizationReport
import com.metaexorcist.core.Sanitizer
import okio.Sink
import okio.Source

/**
 * The app's only door to the engine.
 *
 * Everything the engine does happens behind [Sanitizer], which dispatches on the format and reports
 * failures in its own vocabulary: four closed cases, and nothing else escapes. This object exists
 * so the Android side has exactly one place that knows about the engine — when the screen and the
 * SAF plumbing arrive, this is the only file that has to change.
 *
 * The types are okio's because the engine's are: a `ContentResolver` stream is a `Source` and a
 * `ParcelFileDescriptor` is a `Sink`, and neither can be swapped for a path without losing the
 * promise that the engine never sees file names.
 */
object Exorcist {
    /**
     * Strips what can be stripped from [source], writing the result to [sink].
     *
     * @return the family that was handled, so the caller can say what it did rather than guessing.
     * @throws com.metaexorcist.core.SanitizationException if the format is unknown, not yet
     *   supported, or the file is malformed. Nothing else escapes.
     */
    fun sanitize(source: Source, sink: Sink): FileFormat = Sanitizer.sanitize(source, sink)

    /** The same pass, with the engine's record of what it removed and what it did not examine. */
    fun sanitizeWithReport(source: Source, sink: Sink): SanitizationReport =
        Sanitizer.sanitizeWithReport(source, sink)
}
