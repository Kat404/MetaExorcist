package com.metaexorcist.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.file.Files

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
    /**
     * The file without its comments.
     *
     * A comment is allowed to say "not `ubuntu-latest`" — in fact it should — and a test that
     * matched the raw text would fail on the explanation instead of on the behaviour.
     */
    private fun withoutComments(path: String): String =
        File(path)
            .readLines()
            .filterNot { it.trimStart().startsWith("#") }
            .joinToString("\n")

    private val workflow: String = withoutComments("../.github/workflows/ci.yml")

    private val containerfile: String = withoutComments("../Containerfile.ci")

    private val ciImageScript: String = withoutComments("../tools/ci-image.sh")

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
            ciImageScript.contains("-v \"\$HOME/.gradle\":/cache/gradle"),
            "the cached Gradle is not fed to the image build",
        )
        assertTrue(
            ciImageScript.contains("--build-arg GRADLE_CACHE=/cache/gradle"),
            "the image build does not warm the mounted cache",
        )
    }

    @Test
    fun `the gate refuses a published image whose SDK differs from the checkout pin`() {
        assertTrue(
            ciImageScript.contains("/opt/android-sdk/cmdline-tools/latest/source.properties"),
            "the image selector does not read the SDK revision from the published image",
        )
        assertTrue(
            ciImageScript.contains("CMDLINE_TOOLS_REVISION"),
            "the image selector does not compare the image SDK with the checkout pin",
        )
    }

    @Test
    fun `the image selector reuses matching revisions, rebuilds mismatches and fails a failed build`() {
        val root = File("..").canonicalFile
        val workspace = Files.createTempDirectory("ci-image-selector-").toFile()
        try {
            val bin = File(workspace, "bin").apply { mkdirs() }
            val log = File(workspace, "podman.log")
            val output = File(workspace, "github-output")
            val podman = File(bin, "podman")
            podman.writeText(
                """
                #!/usr/bin/env bash
                printf '%s\n' "${'$'}*" >> "${'$'}FAKE_PODMAN_LOG"
                case "${'$'}{1:-}" in
                  pull) exit "${'$'}{FAKE_PODMAN_PULL:-0}" ;;
                  image) echo "sha256:fake"; exit 0 ;;
                  run) echo "${'$'}{FAKE_PODMAN_REV:-24.0}"; exit 0 ;;
                  build) [ "${'$'}{FAKE_PODMAN_BUILD_FAIL:-0}" = "1" ] && exit 1; exit 0 ;;
                  *) exit 1 ;;
                esac
                """.trimIndent() + "\n",
            )
            podman.setExecutable(true)

            fun run(extra: Map<String, String>): Pair<Int, String> {
                log.delete()
                output.writeText("")
                val process =
                    ProcessBuilder("bash", "tools/ci-image.sh")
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
                return started.waitFor() to text
            }

            val matching = run(mapOf("FAKE_PODMAN_REV" to "24.0"))
            assertEquals(0, matching.first, matching.second)
            assertTrue(matching.second.contains("The published image, by digest"), matching.second)
            assertTrue(output.readText().contains("image=ghcr.io/kat404/metaexorcist:ci@sha256:fake"))
            assertTrue(log.readLines().none { it.startsWith("build ") }, log.readText())

            val mismatched = run(mapOf("FAKE_PODMAN_REV" to "22.0"))
            assertEquals(0, mismatched.first, mismatched.second)
            assertTrue(mismatched.second.contains("building it"), mismatched.second)
            assertTrue(log.readLines().any { it.startsWith("build ") }, log.readText())
            assertTrue(output.readText().contains("image=ghcr.io/kat404/metaexorcist:ci"))
            assertFalse(output.readText().contains("@sha256:fake"))

            val failedBuild =
                run(
                    mapOf(
                        "FAKE_PODMAN_REV" to "22.0",
                        "FAKE_PODMAN_BUILD_FAIL" to "1",
                    ),
                )
            assertNotEquals(0, failedBuild.first, failedBuild.second)
            assertFalse(output.readText().contains("image="), output.readText())
        } finally {
            workspace.deleteRecursively()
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
            containerfile.contains("COPY --chown=builder:builder detekt.yml .editorconfig /repo/"),
            "the lint configuration is not in the image",
        )
    }

    @Test
    fun `the build fails if a module is missing from the image`() {
        assertTrue(containerfile.contains("test -d /repo/core/src/main"), "there is no smoke guard for :core")
        assertTrue(
            containerfile.contains("test -d /repo/data-iso/src/main"),
            "there is no smoke guard for :data-iso",
        )
    }
}
