package com.metaexorcist.app

import java.io.File

/**
 * Private staging area for cleaning temporaries.
 *
 * The files live in `noBackupFilesDir` (not cache, which Android may evict mid-cleaning, and not
 * backed up). A startup sweep removes only old app-owned temporaries, so an active file is kept and
 * nothing else in the directory is touched.
 */
object Staging {
    const val PREFIX = "metaexorcist-"
    const val SUFFIX = ".tmp"

    /** A temporary older than this is an orphan from a dead process, not an active cleaning. */
    private const val MAX_ORPHAN_AGE_MILLIS = 24L * 60L * 60L * 1000L

    fun newFile(directory: File): File = File.createTempFile(PREFIX, SUFFIX, directory)

    /** Removes old app-owned temporaries in [directory]; returns how many were deleted. */
    fun cleanOrphans(
        directory: File,
        now: Long = System.currentTimeMillis(),
    ): Int {
        val cutoff = now - MAX_ORPHAN_AGE_MILLIS
        val orphans =
            directory.listFiles()?.filter { file ->
                file.isFile &&
                    file.name.startsWith(PREFIX) &&
                    file.name.endsWith(SUFFIX) &&
                    file.lastModified() < cutoff
            } ?: return 0
        return orphans.count { it.delete() }
    }
}
