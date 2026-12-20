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

    @Test
    fun `the fresh suite gate runs the app unit tests too`() {
        val block = recipeBlock("test-fresh")

        assertTrue(
            block.contains(":app:testDebugUnitTest"),
            "the fresh suite skips the app's tests, so CI can stay green with the app broken",
        )
    }

    @Test
    fun `the container gate runs the SDK installer contract too`() {
        val block = recipeBlock("ci-gate")

        assertTrue(block.contains("test-sdk"), "the container gate skips the SDK installer contract")
    }

    @Test
    fun `the container gate runs one fresh suite plus coverage recipe`() {
        val gate = recipeBlock("ci-gate")
        assertTrue(gate.contains("ci-coverage"), "the container gate does not use the combined fresh coverage recipe")
        assertFalse(gate.contains("test-fresh"), "the container gate runs the suites twice")
        val combined = recipeBlock("ci-coverage")
        assertTrue(combined.contains(":app:testDebugUnitTest"), "the combined run skips the app tests")
        assertTrue(combined.contains(":core:koverVerify") && combined.contains(":data-iso:koverVerify"))
    }

    @Test
    fun `check and build lint the app too`() {
        for (recipe in listOf("check", "build")) {
            val block = recipeBlock(recipe)
            assertTrue(block.contains(":app:detekt"), "$recipe skips app detekt")
            assertTrue(block.contains(":app:ktlintCheck"), "$recipe skips app ktlint")
        }
    }

    @Test
    fun `test-one finds classes declared by the app module`() {
        val raw = File("../justfile").readText()

        assertTrue(raw.contains("app/src/test"), "just test-one cannot run an app test class")
    }

    @Test
    fun `clean removes the app build directory too`() {
        val block = recipeBlock("clean")

        assertTrue(block.contains("app/build"), "just clean leaves stale Android build artifacts")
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
