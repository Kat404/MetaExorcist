package com.metaexorcist.core

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

/**
 * The gates, as assertions instead of as a list of wishes.
 *
 * A gate that is not wired into the gate is a report. The image gate exists, it fails when the GPS
 * survives, and it has to be inside the pre-push gate — and inside it exactly once.
 */
class JustfileContractTest {
    private val justfile: List<String> =
        File("../justfile")
            .readLines()
            .filterNot { it.trimStart().startsWith("#") }

    @Test
    fun `the pre-push gate includes the image gate`() {
        val recipe = justfile.first { it.startsWith("qa:") }

        assertTrue(recipe.contains("qa-image"), "the pre-push gate leaves the photographs out")
    }

    @Test
    fun `the pre-push gate checks the oracle field allowlist`() {
        val recipe = justfile.first { it.startsWith("qa:") }

        assertTrue(
            recipe.contains("qa-oracle-fields"),
            "the pre-push gate leaves the oracle allowlist drift guard out",
        )
    }

    @Test
    fun `the everything gate does not run the image gate twice`() {
        val block = recipeBlock("qa-all")

        assertFalse(
            block.contains("qa-image"),
            "the everything gate runs the image gate that the pre-push gate already ran",
        )
    }

    /** The lines of the recipe called [name], its dependencies and its body. */
    private fun recipeBlock(name: String): String {
        val lines = justfile.toMutableList()
        val start = lines.indexOfFirst { it.startsWith("$name:") }
        check(start >= 0) { "the justfile has no recipe called $name" }
        val body = mutableListOf(lines[start])
        var at = start + 1
        while (at < lines.size && (lines[at].isBlank() || lines[at].startsWith(" "))) {
            body.add(lines[at])
            at++
        }
        return body.joinToString("\n")
    }
}
