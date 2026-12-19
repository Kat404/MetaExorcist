package com.metaexorcist.core

import org.junit.jupiter.api.Assumptions
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.file.Paths

/**
 * QA probe for the HEIC half: writes the original and the sanitized copy of every HEIC fixture, so
 * `just qa-image` can check with exiftool that no identity, GPS or XMP survives and with heif-dec
 * that the photo still decodes.
 *
 * ## Where this file lives and why
 *
 * It is NOT part of the suite. `just qa-image` copies it into the `:core` test source set, runs it,
 * and deletes it again, exactly as it does for `tools/qa-image-probe.kt`. It lives in `tools/`
 * rather than inline in the justfile so the Kotlin is versioned and reviewable on its own.
 *
 * It runs only when QA_DIR is set by the recipe; in the normal suite the assumption skips it.
 */
class QaHeicProbe {
    @Test
    fun `write the original and sanitized copy of every HEIC fixture`() {
        val fixtures = File(FIXTURES_DIR)
        val outputDirPath = System.getenv("QA_DIR")
        Assumptions.assumeTrue(
            outputDirPath != null,
            "QA_DIR is not set: this probe only runs through `just qa-image`",
        )
        val outputDir = File(outputDirPath!!)
        outputDir.mkdirs()

        val sources = fixtures.listFiles { file -> file.extension == "heic" }.orEmpty().sortedBy { it.name }
        check(sources.isNotEmpty()) { "No HEIC fixtures in ${fixtures.path}. Run just fixtures" }

        for (source in sources) {
            val target = Paths.get(outputDir.path, "clean-${source.name}")
            val handled = Sanitizer.sanitizeFile(source.toPath(), target)
            check(handled == FileFormat.HEIF) { "${source.name}: the facade routed it to $handled" }

            val reference = File(outputDir, "orig-${source.name}")
            source.copyTo(reference, overwrite = true)
            check(reference.length() == source.length()) { "${source.name}: reference copy is not byte-exact" }
            check(target.toFile().length() == source.length()) {
                "${source.name}: sanitized length ${target.toFile().length()} differs from ${source.length()}"
            }
            check(outputDir.listFiles()?.none { it.name.endsWith(TEMP_SUFFIX) } ?: true) {
                "a temporary file survived in $outputDir"
            }
        }
    }

    private companion object {
        const val FIXTURES_DIR = "../data-iso/src/test/resources/generated"
        const val TEMP_SUFFIX = ".metaexorcist-tmp"
    }
}
