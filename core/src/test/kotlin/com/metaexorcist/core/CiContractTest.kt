package com.metaexorcist.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.file.Files

private data class SelectorResult(
    val exitCode: Int,
    val stdout: String,
    val log: String,
    val githubOutput: String,
)

private class ImageSelectorHarness(
    private val root: File,
    script: String,
) : AutoCloseable {
    private val workspace = Files.createTempDirectory("ci-image-selector-").toFile()
    private val log = File(workspace, "podman.log")
    private val output = File(workspace, "github-output")
    private val scriptFile = File(workspace, "image-selection.sh")
    private val bin = File(workspace, "bin")

    init {
        bin.mkdirs()
        scriptFile.writeText(script + "\n")
        val podman = File(bin, "podman")
        podman.writeText(
            """
            #!/usr/bin/env bash
            printf '%s\n' "${'$'}*" >> "${'$'}FAKE_PODMAN_LOG"
            case "${'$'}{1:-}" in
              pull) exit "${'$'}{FAKE_PODMAN_PULL:-0}" ;;
              image) echo "sha256:fake"; exit 0 ;;
              run)
                case "${'$'}*" in
                  *source.properties*) echo "${'$'}{FAKE_PODMAN_REV:-24.0}" ;;
                  *heif-enc*) echo "${'$'}{FAKE_PODMAN_HEIF:-1.23.7}" ;;
                  *) exit 1 ;;
                esac
                exit 0
                ;;
              build) [ "${'$'}{FAKE_PODMAN_BUILD_FAIL:-0}" = "1" ] && exit 1; exit 0 ;;
              create) echo "fake-container"; exit 0 ;;
              cp) exit 0 ;;
              rm) exit 0 ;;
              *) exit 1 ;;
            esac
            """.trimIndent() + "\n",
        )
        podman.setExecutable(true)
    }

    fun run(extra: Map<String, String>): SelectorResult {
        log.delete()
        output.writeText("")
        val process =
            ProcessBuilder("bash", scriptFile.absolutePath)
                .directory(root)
                .redirectErrorStream(true)
        val environment = process.environment()
        environment["PATH"] = "${bin.absolutePath}:${System.getenv("PATH")}"
        environment["GITHUB_REPOSITORY"] = "Kat404/MetaExorcist"
        environment["GITHUB_OUTPUT"] = output.absolutePath
        environment["FAKE_PODMAN_LOG"] = log.absolutePath
        environment.putAll(extra)
        val started = process.start()
        val text = started.inputStream.bufferedReader().readText()
        val exit = started.waitFor()
        return SelectorResult(
            exit,
            text,
            if (log.exists()) log.readText() else "",
            output.readText(),
        )
    }

    override fun close() {
        workspace.deleteRecursively()
    }
}

/**
 * The contracts of the CI wiring, as assertions instead of as a list of wishes.
 *
 * These files are read by hand, and a list nobody checks is a list of desires. Everything asserted
 * here is a property the roadmap demands and that nothing else in the repo enforces: the workflow
 * fires on the right events, asks for the least it can, pins its runner, mounts the repository
 * read-only, and the image carries both modules.
 *
 * The assertions are about behaviour, not about formatting: a runner label may move from
 * `ubuntu-24.04` to `ubuntu-26.04` and this test stays green. What it does not allow is a label
 * that floats, a workflow that starts publishing, or a module that quietly falls out of the image.
 */
class CiContractTest {
    private val workflow: String = withoutComments("../.github/workflows/ci.yml")

    private val containerfile: String = withoutComments("../Containerfile.ci")

    private val codeqlWorkflow: String = withoutComments("../.github/workflows/codeql.yml")

    private fun imageSelectionScript(): String {
        val lines = File("../.github/workflows/ci.yml").readLines()
        val stepLine = lines.indexOfFirst { it.trim() == "- name: The QA image, from the registry" }
        check(stepLine >= 0) { "the image selection step is missing from the workflow" }
        val runLine = (stepLine + 1 until lines.size).first { lines[it].trim() == "run: |" }
        val baseIndent = lines[runLine].indexOfFirst { !it.isWhitespace() }
        val body = mutableListOf<String>()
        for (index in runLine + 1 until lines.size) {
            val line = lines[index]
            if (line.isNotBlank() && line.indexOfFirst { !it.isWhitespace() } <= baseIndent) break
            body.add(if (line.length >= baseIndent + 2) line.substring(baseIndent + 2) else "")
        }
        return body.joinToString("\n")
    }

    @Test
    fun `the workflow fires on main and on every pull request`() {
        assertTrue(workflow.contains("push:"), "there is no push trigger")
        assertTrue(workflow.contains("branches: [main]"), "the push trigger is not restricted to main")
        assertTrue(workflow.contains("pull_request:"), "there is no pull_request trigger")
    }

    @Test
    fun `the job asks for the least permissions and no secrets`() {
        assertTrue(workflow.contains("permissions:"), "the workflow does not declare its permissions")
        assertTrue(workflow.contains("contents: read"), "the workflow does not ask for contents: read")
        assertFalse(workflow.contains("contents: write"), "the gate must not write to the repository")
        assertFalse(workflow.contains("packages: write"), "the gate must not publish a package")
        assertFalse(workflow.contains("secrets."), "the gate must not need a secret")
    }

    @Test
    fun `the runner label is pinned`() {
        assertTrue(workflow.contains("runs-on: ubuntu-"), "the job does not name a runner label")
        assertFalse(workflow.contains("ubuntu-latest"), "ubuntu-latest breaks without notice")
    }

    @Test
    fun `the repository is mounted read-only and the cached Gradle feeds the image build`() {
        assertTrue(workflow.contains(":/src:ro"), "the repository is not mounted read-only")
        assertTrue(workflow.contains("path: ~/.gradle"), "the Gradle cache is not cached")
        assertTrue(
            workflow.contains("key: gradle-gate-") && workflow.contains("restore-keys: gradle-gate-"),
            "the gate cache is not in its own namespace",
        )
        assertFalse(
            codeqlWorkflow.contains("gradle-gate-"),
            "CodeQL must not restore the gate cache populated by a checkout-built image",
        )
        assertTrue(
            workflow.contains("-v \"\$HOME/.gradle\":/cache/gradle:ro"),
            "the cached Gradle is not fed read-only to the image build",
        )
        assertTrue(
            workflow.contains("--build-arg GRADLE_RO_CACHE=/cache/gradle"),
            "the image build does not copy the mounted read-only cache",
        )
        assertTrue(
            containerfile.contains("GRADLE_RO_CACHE"),
            "the image does not copy the read-only Gradle cache into its own home",
        )
    }

    @Test
    fun `the gate refuses a published image whose SDK differs from the checkout pin`() {
        assertTrue(
            workflow.contains("/opt/android-sdk/cmdline-tools/latest/source.properties"),
            "the image selector does not read the SDK revision from the published image",
        )
        assertTrue(
            workflow.contains("CMDLINE_TOOLS_REVISION"),
            "the image selector does not compare the image SDK with the checkout pin",
        )
        assertTrue(
            workflow.contains("libheif=") && workflow.contains("heif-enc --version"),
            "the image selector does not compare the image libheif with the checkout pin",
        )
    }

    @Test
    fun `the image selector reuses matching revisions, rebuilds mismatches and fails a failed build`() {
        val root = File("..").canonicalFile
        ImageSelectorHarness(root, imageSelectionScript()).use { harness ->
            val matching = harness.run(mapOf("FAKE_PODMAN_REV" to "24.0"))
            assertEquals(0, matching.exitCode, matching.stdout)
            assertTrue(matching.stdout.contains("The published image, by digest"), matching.stdout)
            assertTrue(matching.githubOutput.contains("image=ghcr.io/kat404/metaexorcist:ci@sha256:fake"))
            assertTrue(matching.log.lines().none { it.startsWith("build ") }, matching.log)

            val mismatched = harness.run(mapOf("FAKE_PODMAN_REV" to "22.0"))
            assertEquals(0, mismatched.exitCode, mismatched.stdout)
            assertTrue(mismatched.stdout.contains("building it"), mismatched.stdout)
            assertTrue(mismatched.log.lines().any { it.startsWith("build ") }, mismatched.log)
            assertTrue(mismatched.log.contains("--build-arg GRADLE_RO_CACHE=/cache/gradle"), mismatched.log)
            assertTrue(mismatched.log.contains("/cache/gradle:ro"), mismatched.log)
            assertTrue(mismatched.log.lines().any { it.startsWith("cp ") }, mismatched.log)
            assertTrue(mismatched.githubOutput.contains("image=ghcr.io/kat404/metaexorcist:ci"))
            assertFalse(mismatched.githubOutput.contains("@sha256:fake"))

            val failedBuild =
                harness.run(
                    mapOf(
                        "FAKE_PODMAN_REV" to "22.0",
                        "FAKE_PODMAN_BUILD_FAIL" to "1",
                    ),
                )
            assertNotEquals(0, failedBuild.exitCode, failedBuild.stdout)
            assertFalse(failedBuild.githubOutput.contains("image="), failedBuild.githubOutput)
        }
    }

    @Test
    fun `the image selector rebuilds when only the libheif version differs`() {
        val root = File("..").canonicalFile
        ImageSelectorHarness(root, imageSelectionScript()).use { harness ->
            val result =
                harness.run(
                    mapOf(
                        "FAKE_PODMAN_REV" to "24.0",
                        "FAKE_PODMAN_HEIF" to "1.23.6",
                    ),
                )

            assertEquals(0, result.exitCode, result.stdout)
            assertTrue(result.stdout.contains("building it"), result.stdout)
            assertTrue(result.log.lines().any { it.startsWith("build ") }, result.log)
            assertTrue(result.githubOutput.contains("image=ghcr.io/kat404/metaexorcist:ci"))
            assertFalse(result.githubOutput.contains("@sha256:fake"))
        }
    }

    @Test
    fun `the image carries both modules and the lint configuration`() {
        assertTrue(
            containerfile.contains("COPY --chown=builder:builder core/ /repo/core/"),
            ":core is not in the image",
        )
        assertTrue(
            containerfile.contains("COPY --chown=builder:builder data-iso/ /repo/data-iso/"),
            ":data-iso is not in the image",
        )
        assertTrue(
            containerfile.contains("COPY --chown=builder:builder shared-test/ /repo/shared-test/"),
            "the shared test source set is not in the image",
        )
        assertTrue(
            containerfile.contains("COPY --chown=builder:builder detekt.yml .editorconfig /repo/"),
            "the lint configuration is not in the image",
        )
    }

    @Test
    fun `the dependency review allows permissive licenses and rejects copyleft`() {
        val dependencyReview = withoutComments("../.github/workflows/dependency-review.yml")
        val allowLine = dependencyReview.lines().single { it.contains("allow-licenses:") }
        val allowed = allowLine.substringAfter("allow-licenses:").split(",").map { it.trim() }.toSet()
        assertTrue(
            allowed.containsAll(
                setOf("Apache-2.0", "MIT", "BSD-2-Clause", "BSD-3-Clause", "ISC", "0BSD", "Unlicense", "CC0-1.0"),
            ),
            "permissive allowlist is incomplete: $allowed",
        )
        val copyleft = listOf("GPL", "AGPL", "LGPL", "MPL", "EPL")
        assertTrue(
            allowed.none { license -> copyleft.any { license.startsWith(it) } },
            "copyleft license allowed: $allowed",
        )
        assertTrue(
            dependencyReview.contains("steps.graph.outputs.available == 'true'"),
            "the license check must stay behind the dependency-graph guard",
        )
        assertTrue(
            dependencyReview.contains("actions/dependency-review-action@"),
            "the dependency-review action must stay pinned",
        )
    }

    @Test
    fun `the build fails if a module is missing from the image`() {
        assertTrue(containerfile.contains("test -d /repo/core/src/main"), "there is no smoke guard for :core")
        assertTrue(
            containerfile.contains("test -d /repo/data-iso/src/main"),
            "there is no smoke guard for :data-iso",
        )
        assertTrue(
            containerfile.contains("test -d /repo/shared-test/src/main/kotlin"),
            "there is no smoke guard for shared-test",
        )
    }
}
