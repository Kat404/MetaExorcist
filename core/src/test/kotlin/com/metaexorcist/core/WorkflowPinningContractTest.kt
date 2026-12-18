package com.metaexorcist.core

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

/**
 * Every GitHub Action used by any workflow is pinned by a full commit SHA, not a mutable tag.
 * Dependabot may update the SHA (with the version comment); a human PR is then reviewed as usual.
 */
class WorkflowPinningContractTest {
    @Test
    fun `every uses line in every workflow is pinned to a 40-character commit SHA`() {
        val workflows = File("../.github/workflows").listFiles { file -> file.extension == "yml" }.orEmpty()
        assertTrue(workflows.isNotEmpty(), "no workflow files found")
        val pinned = Regex("""uses:\s*\S+@[0-9a-f]{40}(\s+#.*)?$""")
        val unpinned =
            workflows.flatMap { file ->
                file.readLines().mapIndexedNotNull { index, line ->
                    val trimmed = line.trim()
                    if (trimmed.startsWith("uses:") && !pinned.matches(trimmed)) {
                        "${file.name}:${index + 1}: $trimmed"
                    } else {
                        null
                    }
                }
            }

        assertTrue(unpinned.isEmpty(), "actions must be pinned by commit SHA: $unpinned")
    }
}
