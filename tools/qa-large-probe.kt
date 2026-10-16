package com.metaexorcist.core

import org.junit.jupiter.api.Test
import java.nio.file.Paths

/**
 * QA probe for acceptance criterion 8: sanitize one large file, named by the environment, with the
 * heap the recipe has deliberately made too small to hold it.
 *
 * The point is not that it finishes. The point is that it finishes **with `framemd5` identical to the
 * original**, on a heap far smaller than the file. The recipe runs this and then compares; a green run
 * of this probe alone proves nothing, which is why it is a probe and not a test in the suite.
 *
 * It is NOT part of the suite. `just qa-large` copies it into the `:core` test source set, runs it
 * with a constrained heap, and deletes it again.
 */
class QaLargeProbe {
    @Test
    fun `sanitize the large file the recipe named`() {
        val input = requireNotNull(System.getenv("LARGE_INPUT")) { "LARGE_INPUT is not set" }
        val output = requireNotNull(System.getenv("LARGE_OUTPUT")) { "LARGE_OUTPUT is not set" }

        val before = Paths.get(input).toFile().length()
        val format = Sanitizer.sanitizeFile(Paths.get(input), Paths.get(output))
        val after = Paths.get(output).toFile().length()

        check(format == FileFormat.ISO_BMFF) { "routed to $format" }
        check(after == before) { "the file changed length: $before in, $after out" }
    }
}
