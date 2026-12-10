package com.metaexorcist.core

import org.junit.jupiter.api.Assumptions
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.file.Paths

/**
 * QA probe: writes the original and the sanitized copy of every JPEG fixture, so the image QA layer
 * has real files to judge instead of only a suite that agrees with itself.
 *
 * ## This is the vertical, not just the engine
 *
 * The probe calls [Sanitizer], the same door an Android app calls, so the layer below judges the
 * output of the real path: its format detection, its dispatch and its atomic write. A regression
 * that only shows up in the door is caught here rather than on a phone.
 *
 * ## Where this file lives and why
 *
 * It is NOT part of the suite. `just qa-image` copies it into the `:core` test source set, runs it,
 * and deletes it again, exactly as `just qa-files` does for the video half. It lives in `tools/`
 * rather than inline in the justfile so the Kotlin is versioned and reviewable on its own.
 *
 * Both sides land in one directory as `orig-*` and `clean-*`, so the layer below compares inside
 * that directory instead of hunting for the original elsewhere. `QA_DIR` arrives absolute from the
 * justfile because Gradle runs tests with the MODULE directory as cwd, and a relative path would
 * silently land in `core/build/qa` where no recipe looks.
 *
 * Every failure here is loud on purpose, and asserted rather than printed: Gradle's test logging
 * shows pass/fail and swallows `println`, so a probe that silently wrote nothing used to look like a
 * probe that succeeded.
 */
class QaImageProbe {
    @Test
    fun `write the original and sanitized copy of every JPEG fixture`() {
        val fixtures = File(FIXTURES_DIR)
        // A probe left behind by an interrupted run must not turn the whole suite red: without
        // QA_DIR there is nothing to write, and the recipe that owns this file is not running.
        val outputDirPath = System.getenv("QA_DIR")
        Assumptions.assumeTrue(
            outputDirPath != null,
            "QA_DIR is not set: this probe only runs through `just qa-image`",
        )
        val outputDir = File(outputDirPath!!)
        outputDir.mkdirs()

        val sources = fixtures.listFiles { file -> file.extension == "jpg" }.orEmpty().sortedBy { it.name }
        check(sources.isNotEmpty()) { "No JPEG fixtures in ${fixtures.path}. Run just fixtures" }

        for (source in sources) {
            val target = Paths.get(outputDir.path, "clean-${source.name}")
            val handled = Sanitizer.sanitizeFile(source.toPath(), target)

            check(handled == FileFormat.JPEG) { "${source.name}: the facade routed it to $handled" }

            // The original is copied byte for byte so every layer below compares two files it can
            // see side by side.
            val reference = File(outputDir, "orig-${source.name}")
            source.copyTo(reference, overwrite = true)
            check(reference.length() == source.length()) { "${source.name}: reference copy is not byte-exact" }

            // The size is NOT a contract: a JPEG without metadata comes out the same size, and one
            // whose Exif is smaller than the orientation block we write comes out BIGGER. What the
            // file must satisfy is measured by the layer below, with exiftool and a decoder.

            // No temporary may survive the run. The facade deletes it on failure, and a file left
            // behind here would be the first sign that it stopped doing so.
            check(outputDir.listFiles()?.none { it.name.endsWith(TEMP_SUFFIX) } ?: true) {
                "a temporary file survived in $outputDir"
            }
        }
    }

    private companion object {
        /** The fixtures live in `:data-iso`; Gradle runs tests with the MODULE directory as cwd. */
        const val FIXTURES_DIR = "../data-iso/src/test/resources/generated"

        /** The middle name of the temporary [Sanitizer.sanitizeFile] writes before moving it. */
        const val TEMP_SUFFIX = ".metaexorcist-tmp"
    }
}
