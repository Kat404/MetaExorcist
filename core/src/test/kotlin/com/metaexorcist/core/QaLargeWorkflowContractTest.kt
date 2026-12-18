package com.metaexorcist.core

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

/**
 * The contract of the large-file CI job (#29), as assertions instead of a list of wishes.
 *
 * Criterion 8 costs a gigabyte of disk and minutes of runner time, so it lives in its own scheduled
 * or on-demand workflow instead of every pull-request gate. These tests pin what makes that safe:
 * the triggers, the least permissions, a pinned runner, a digest-pinned QA image, a disk guard, and
 * evidence attached to the run.
 */
class QaLargeWorkflowContractTest {
    private val workflow = withoutComments("../.github/workflows/qa-large.yml")
    private val script = File("../tools/qa-largefile.py").readText()
    private val codeRabbit = withoutComments("../.coderabbit.yaml")
    private val agents = File("../AGENTS.md").readText()

    @Test
    fun `the large-file workflow is scheduled and manual, never a pull-request gate`() {
        assertTrue(workflow.contains("schedule:"), "the nightly schedule is missing")
        assertTrue(workflow.contains("workflow_dispatch:"), "the manual trigger is missing")
        assertFalse(workflow.contains("pull_request:"), "criterion 8 must not run on every pull request")
    }

    @Test
    fun `the large-file job pins runner and permissions and runs just qa-large from a digest image`() {
        assertTrue(workflow.contains("runs-on: ubuntu-"), "the runner label is missing")
        assertFalse(workflow.contains("ubuntu-latest"), "ubuntu-latest breaks without notice")
        assertTrue(workflow.contains("contents: read"), "the job does not ask for contents: read")
        assertFalse(workflow.contains("contents: write"), "the job must not write to the repository")
        assertFalse(workflow.contains("secrets."), "the job must not need a secret")
        assertTrue(
            workflow.contains("podman image inspect --format '{{.Digest}}'"),
            "the image is not consumed by digest",
        )
        assertTrue(workflow.contains("steps.image.outputs.image"), "the resolved digest is not used")
        assertTrue(workflow.contains("just qa-large"), "the job does not run just qa-large")
        assertTrue(workflow.contains("timeout-minutes:"), "the job has no time budget")
        assertTrue(workflow.contains(":/src:ro"), "the repository is not mounted read-only")
        assertTrue(
            workflow.contains("/work/repo"),
            "the job does not copy the read-only checkout to a writable container path",
        )
    }

    @Test
    fun `the large-file job checks disk, writes the run summary and uploads the result`() {
        assertTrue(workflow.contains("df "), "the job does not check free disk")
        assertTrue(workflow.contains("GITHUB_STEP_SUMMARY"), "the job does not publish a run summary")
        assertTrue(
            Regex("actions/upload-artifact@[0-9a-f]{40}").containsMatchIn(workflow),
            "the job does not upload an artifact pinned by commit SHA",
        )
        assertTrue(workflow.contains("qa-large.log"), "the qa-large log is not persisted")
        assertTrue(
            workflow.contains("build/qa-large/result.txt"),
            "the script result file is not attached to the run",
        )
    }

    @Test
    fun `the large-file script reports elapsed time, heap and framemd5 fingerprint`() {
        assertTrue(
            script.contains("time.monotonic") || script.contains("time.perf_counter"),
            "the script does not report elapsed time",
        )
        assertTrue(script.contains("hashlib.sha256"), "the script does not fingerprint framemd5")
        assertTrue(script.contains("result.txt"), "the script does not write its result file")
        assertTrue(
            script.contains("data-iso/src/test/resources/generated"),
            "the script does not ensure the Gradle test input directory on a fresh checkout",
        )
        assertTrue(
            script.contains("unlink(missing_ok=True)"),
            "the script does not invalidate stale result files before a new run",
        )
        assertTrue(script.contains("framemd5") && script.contains("sha256"), "framemd5 fingerprint missing")
    }

    @Test
    fun `the acceptance matrix defers criterion 8 unless explicitly asked`() {
        val acceptance = File("../tools/acceptance.py").readText()
        val reason = Regex(""""8"\s*:""").containsMatchIn(acceptance)
        assertTrue(
            acceptance.contains("--include-large"),
            "acceptance.py has no opt-in way to run criterion 8",
        )
        assertTrue(
            acceptance.contains("include_large = \"--include-large\" in sys.argv[1:]"),
            "acceptance.py does not parse the opt-in argument",
        )
        assertTrue(
            acceptance.contains("number == \"8\" and not include_large"),
            "acceptance.py does not gate criterion 8 on the opt-in",
        )
        assertTrue(reason, "acceptance.py has no deferred reason for criterion 8")
    }

    @Test
    fun `CodeRabbit disables automatic pause and AGENTS explains the OSS manual trigger`() {
        assertTrue(
            codeRabbit.contains("auto_pause_after_reviewed_commits: 0"),
            "CodeRabbit still pauses automatic reviews after reviewed pushes",
        )
        assertTrue(agents.contains("@coderabbitai review"), "AGENTS does not name the manual trigger")
        assertTrue(agents.contains("@coderabbitai full review"), "AGENTS does not name the full review trigger")
        assertTrue(agents.contains("10 stars"), "AGENTS does not explain the OSS under-10-stars rule")
    }
}
