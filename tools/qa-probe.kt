package com.metaexorcist.core

import org.junit.jupiter.api.Test
import java.io.File
import java.nio.file.Paths

/**
 * QA probe: writes the original and the sanitized copy of every MP4 fixture, so the external QA
 * layers have real files to judge instead of only a suite that agrees with itself.
 *
 * ## This is the vertical, not just the engine
 *
 * The probe calls [Sanitizer], not the ISO-BMFF engine underneath it. That is the whole point from
 * 2026-10-14: the layers below — `framemd5`, `mat2`, `exiftool` — now judge the output of the same
 * door an Android app will call, including its format detection and its atomic write, instead of the
 * engine on its own. A regression that only shows up in dispatch, or in leaving a half-written file,
 * is caught here rather than on a phone.
 *
 * ## Where this file lives and why
 *
 * It is NOT part of the suite. `just qa-files` copies it into the `:core` test source set, runs it,
 * and deletes it again. It has to be `:core` and not `:data-iso` because the dependency runs the
 * other way: the facade dispatches into the engine, so the engine cannot see the facade.
 *
 * It lives in `tools/` rather than inline in the justfile so the Kotlin is versioned, reviewable and
 * readable on its own, and so adding a real Gradle task to the module stays a separate decision — a
 * QA recipe has no business editing the build of the module it exists to test.
 *
 * Both sides land in one directory as `orig-*` and `clean-*`, so each QA layer compares inside that
 * directory instead of hunting for the original elsewhere. `QA_DIR` arrives absolute from the
 * justfile because Gradle runs tests with the MODULE directory as cwd, and a relative path would
 * silently land in `core/build/qa` where no recipe looks.
 *
 * Every failure here is loud on purpose, and asserted rather than printed: Gradle's test logging
 * shows pass/fail and swallows `println`, so a probe that silently wrote nothing used to look like a
 * probe that succeeded. The recipe also refuses to read an empty output directory.
 */
class QaProbe {
    @Test
    fun `write the original and sanitized copy of every MP4 fixture`() {
        val fixtures = File(FIXTURES_DIR)
        val outputDir = File(requireNotNull(System.getenv("QA_DIR")) { "QA_DIR is not set; run this through `just qa-files`" })
        outputDir.mkdirs()

        val sources = fixtures.listFiles { file -> file.extension == "mp4" }.orEmpty().sortedBy { it.name }
        check(sources.isNotEmpty()) { "No MP4 fixtures in ${fixtures.path}. Run just fixtures" }

        for (source in sources) {
            val target = Paths.get(outputDir.path, "clean-${source.name}")
            val handled = Sanitizer.sanitizeFile(source.toPath(), target)

            check(handled == FileFormat.ISO_BMFF) { "${source.name}: the facade routed it to $handled" }

            // The original is copied byte for byte so every layer below compares two files it can see
            // side by side. `copyTo` rather than a copy loop: this one is a fixture, not the hot path.
            val reference = File(outputDir, "orig-${source.name}")
            source.copyTo(reference, overwrite = true)

            // The size invariant is asserted here rather than only downstream: moov comes out padded
            // to the length it went in, so a mismatch means the geometry the whole design rests on
            // stopped holding, and that is worth failing on before any decoder sees the file.
            check(reference.length() == source.length()) { "${source.name}: reference copy is not byte-exact" }
            check(target.toFile().length() == source.length()) {
                "${source.name}: sanitized file is ${target.toFile().length()} bytes but the original is ${source.length()}"
            }
            // No temporary may survive the run. The facade deletes it on failure, and a file left
            // behind here would be the first sign that it stopped doing so.
            check(
                outputDir.listFiles()?.none { it.name.endsWith(TEMP_SUFFIX) } ?: true,
            ) { "a temporary file survived in $outputDir" }
        }
    }

    private companion object {
        /** The fixtures live in `:data-iso`; Gradle runs tests with the MODULE directory as cwd. */
        const val FIXTURES_DIR = "../data-iso/src/test/resources/generated"

        /** The middle name of the temporary [Sanitizer.sanitizeFile] writes before moving it. */
        const val TEMP_SUFFIX = ".metaexorcist-tmp"
    }
}