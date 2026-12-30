package com.github.fnunezkanut.bbcloud.git

import com.github.fnunezkanut.bbcloud.git.view.GitProcessOutput
import com.github.fnunezkanut.bbcloud.git.view.GitViewProcessRunner
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Path

@Tag("unit")
class PullRequestBranchChangesReaderTest {
    private class FakeRunner(private val resolvable: Set<String>, private val diffExit: Int = 0, private val diffText: String = "diff text\n") :
        GitViewProcessRunner {
        val calls = mutableListOf<List<String>>()

        override fun run(workingDir: Path, arguments: List<String>): GitProcessOutput {
            calls += arguments
            return when (arguments.first()) {
                "rev-parse" -> {
                    val ref = arguments.last().removeSuffix("^{commit}")
                    output(exit = if (ref in resolvable) 0 else 1, text = "")
                }
                "log" -> {
                    output(exit = 0, text = "Add thing\n")
                }
                else -> {
                    if (arguments.contains("--name-status")) {
                        output(exit = diffExit, text = "M\ta.kt\n")
                    } else {
                        output(exit = diffExit, text = diffText)
                    }
                }
            }
        }

        private fun output(exit: Int, text: String): GitProcessOutput {
            return GitProcessOutput(exitCode = exit, stdout = text.toByteArray(), stderr = "", timedOut = false)
        }
    }

    private fun read(runner: FakeRunner, maxBytes: Int = 1000): PullRequestBranchChanges? {
        val reader = PullRequestBranchChangesReader(processRunner = runner, ioDispatcher = Dispatchers.Unconfined)
        return runBlocking {
            reader.read(worktreePath = Path.of("."), sourceBranch = "feature", destinationBranch = "main", maxDiffBytes = maxBytes)
        }
    }

    @Test
    fun `read - prefers remote refs and uses three dot ranges`() {
        // GIVEN
        val runner = FakeRunner(resolvable = setOf("origin/feature", "feature", "origin/main", "main"))

        // WHEN
        val changes = read(runner)

        // THEN
        assertSoftly {
            changes?.files shouldBe "M\ta.kt\n"
            changes?.commits shouldBe "Add thing\n"
            changes?.diffTruncated shouldBe false
            runner.calls.map { call -> call.last() } shouldContain "origin/main...origin/feature"
            runner.calls.map { call -> call.last() } shouldContain "origin/main..origin/feature"
        }
    }

    @Test
    fun `read - falls back to the local branch`() {
        // GIVEN
        val runner = FakeRunner(resolvable = setOf("feature", "origin/main"))

        // WHEN
        read(runner)

        // THEN
        runner.calls.map { call -> call.last() } shouldContain "origin/main...feature"
    }

    @Test
    fun `read - returns null when a ref does not resolve`() {
        // GIVEN
        val runner = FakeRunner(resolvable = setOf("feature"))

        // WHEN
        val changes = read(runner)

        // THEN
        changes shouldBe null
    }

    @Test
    fun `read - returns null when the diff fails`() {
        // GIVEN
        val runner = FakeRunner(resolvable = setOf("feature", "main"), diffExit = 128)

        // WHEN
        val changes = read(runner)

        // THEN
        changes shouldBe null
    }

    @Test
    fun `read - cuts a long diff at a line and flags it`() {
        // GIVEN
        val runner = FakeRunner(resolvable = setOf("feature", "main"), diffText = "line one\nline two\nline three\n")

        // WHEN
        val changes = read(runner, maxBytes = 12)

        // THEN
        assertSoftly {
            changes?.diff shouldBe "line one\n"
            changes?.diffTruncated shouldBe true
        }
    }
}