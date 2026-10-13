package com.metaexorcist.data.iso

import okio.buffer
import okio.sink
import okio.source
import org.junit.jupiter.api.Test
import java.io.File

/**
 * QA probe: writes the original and the sanitized copy of every MP4 fixture, so the external QA
 * layers have real files to judge instead of only a suite that agrees with itself.
 *
 * This file is NOT part of the test suite. `just qa-files` copies it into the test source set, runs
 * it, and deletes it again, because the engine is a library and there is no `metaexorcist clean` to
 * shell out to. Copy it as `QaProbe.kt` and run `com.metaexorcist.data.iso.QaProbe`.
 *
 * It lives in `tools/` rather than inline in the justfile so the Kotlin is versioned, reviewable and
 * readable on its own, and so adding a real Gradle task to the module stays a separate decision —
 * a QA recipe has no business editing the build of the module it exists to test.
 *
 * Both sides land in one directory as `orig-*` and `clean-*`, so each QA layer compares inside that
 * directory instead of hunting for the original elsewhere. `QA_DIR` arrives absolute from the
 * justfile because Gradle runs tests with the MODULE directory as cwd, and a relative path would
 * silently land in `data-iso/build/qa` where no recipe looks.
 *
 * Every failure here is loud on purpose, and asserted rather than printed: Gradle's test logging
 * shows pass/fail and swallows `println`, so a probe that silently wrote nothing used to look like
 * a probe that succeeded. The recipe also refuses to read an empty output directory.
 */
class QaProbe {
    @Test
    fun `write the original and sanitized copy of every MP4 fixture`() {
        val fixtures = File(FIXTURES_DIR)
        val outputDir = File(requireNotNull(System.getenv("QA_DIR")) { "QA_DIR is not set; run this through `just qa-files`" })
        outputDir.mkdirs()

        val sources = fixtures.listFiles { file -> file.extension == "mp4" }.orEmpty().sortedBy { it.name }
        check(sources.isNotEmpty()) { "No MP4 fixtures in ${fixtures.path}. Run ./tools/generate-fixtures.sh" }

        for (source in sources) {
            val target = File(outputDir, "clean-${source.name}")
            source.source().buffer().use { input ->
                target.sink().buffer().use { sink ->
                    IsoBmffFileSanitizer.sanitize(input, sink)
                }
            }
            // The original is copied byte for byte so every layer below compares two files it can see
            // side by side. `copyTo` rather than a copy loop: this one is a fixture, not the hot path.
            val reference = File(outputDir, "orig-${source.name}")
            source.copyTo(reference, overwrite = true)

            // The size invariant is asserted here rather than only downstream: moov comes out padded
            // to the length it went in, so a mismatch means the geometry the whole design rests on
            // stopped holding, and that is worth failing on before any decoder sees the file.
            check(reference.length() == source.length()) { "${source.name}: reference copy is not byte-exact" }
            check(target.length() == source.length()) {
                "${source.name}: sanitized file is ${target.length()} bytes but the original is ${source.length()}"
            }
        }
    }

    private companion object {
        /** Matches the `FIXTURES` recipe path; Gradle runs tests with the module directory as cwd. */
        const val FIXTURES_DIR = "src/test/resources/generated"
    }
}