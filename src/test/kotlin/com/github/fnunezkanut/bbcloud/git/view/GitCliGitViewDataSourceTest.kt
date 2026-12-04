package com.github.fnunezkanut.bbcloud.git.view

import com.github.fnunezkanut.bbcloud.git.GitCommandResult
import com.github.fnunezkanut.bbcloud.git.GitCommandRunner
import com.intellij.openapi.project.Project
import git4idea.commands.GitCommand
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Path

@Tag("unit")
class GitCliGitViewDataSourceTest {
    private val root = Path.of("/repo")

    private class RecordingWriteRunner(private val success: Boolean = true) : GitCommandRunner {
        val calls = mutableListOf<Pair<GitCommand, List<String>>>()

        override fun run(
            project: Project?,
            workingDir: Path,
            command: GitCommand,
            parameters: List<String>,
            remoteUrl: String?,
            background: Boolean
        ): GitCommandResult {
            calls += command to parameters
            return GitCommandResult(success = success, combinedOutput = "$ git\nfatal: boom")
        }
    }

    private fun processOutput(exitCode: Int, stderr: String): GitProcessOutput {
        return GitProcessOutput(exitCode = exitCode, stdout = ByteArray(0), stderr = stderr, timedOut = false)
    }

    private fun dataSource(
        processRunner: GitViewProcessRunner = GitViewProcessRunner { _, _ -> processOutput(exitCode = 0, stderr = "") },
        writeRunner: GitCommandRunner = RecordingWriteRunner()
    ): GitCliGitViewDataSource {
        return GitCliGitViewDataSource(
            project = null,
            root = root,
            processRunner = processRunner,
            writeRunner = writeRunner,
            ioDispatcher = Dispatchers.Unconfined
        )
    }

    @Nested
    inner class LogArguments {
        @Test
        fun `logArguments - should list all refs except stash with remotes in date order`() {
            // WHEN
            val arguments = GitCliGitViewDataSource.logArguments(
                scope = HistoryScope.AllBranches(includeRemotes = true),
                order = HistoryOrder.DATE,
                limit = 500,
                skip = 0
            )

            // THEN
            arguments.take(4) shouldContainExactly listOf("log", "--exclude=refs/stash", "--all", "--date-order")
        }

        @Test
        fun `logArguments - should list local branches, tags and HEAD without remotes`() {
            // WHEN
            val arguments = GitCliGitViewDataSource.logArguments(
                scope = HistoryScope.AllBranches(includeRemotes = false),
                order = HistoryOrder.ANCESTOR,
                limit = 500,
                skip = 1000
            )

            // THEN
            assertSoftly {
                arguments.take(5) shouldContainExactly listOf("log", "--branches", "--tags", "HEAD", "--topo-order")
                arguments.contains("--skip=1000") shouldBe true
                arguments.contains("--max-count=500") shouldBe true
            }
        }

        @Test
        fun `logArguments - should list only HEAD for the current branch`() {
            // WHEN
            val arguments = GitCliGitViewDataSource.logArguments(scope = HistoryScope.CurrentBranch, order = HistoryOrder.DATE, limit = 10, skip = 0)

            // THEN
            arguments.take(3) shouldContainExactly listOf("log", "HEAD", "--date-order")
        }
    }

    @Test
    fun `unstage - should use rm cached in an initial repository and restore staged otherwise`() {
        // GIVEN
        val writeRunner = RecordingWriteRunner()
        val source = dataSource(writeRunner = writeRunner)

        // WHEN
        runBlocking {
            source.unstage(paths = listOf("a.txt"), isInitialRepository = true)
            source.unstage(paths = listOf("b.txt"), isInitialRepository = false)
        }

        // THEN
        writeRunner.calls shouldContainExactly listOf(
            GitCommand.RM to listOf("--cached", "-r", "-q", "--", "a.txt"),
            GitCommand.RESTORE to listOf("--staged", "--", "b.txt")
        )
    }

    @Test
    fun `stage - should split large path lists into chunks`() {
        // GIVEN
        val writeRunner = RecordingWriteRunner()
        val paths = (1..450).map { index -> "file$index.txt" }

        // WHEN
        runBlocking { dataSource(writeRunner = writeRunner).stage(paths = paths) }

        // THEN
        assertSoftly {
            writeRunner.calls shouldHaveSize 3
            writeRunner.calls.map { (_, parameters) -> parameters.size - 2 } shouldContainExactly listOf(200, 200, 50)
            writeRunner.calls.first().second.take(2) shouldContainExactly listOf("-A", "--")
        }
    }

    @Test
    fun `stage - should return the last git output line on failure`() {
        // WHEN
        val result = runBlocking { dataSource(writeRunner = RecordingWriteRunner(success = false)).stage(paths = listOf("a")) }

        // THEN
        result shouldBe GitViewResult.Failure(message = "fatal: boom")
    }

    @Test
    fun `loadFileContent - should return null when the path does not exist in the revision`() {
        // GIVEN
        val processRunner = mockk<GitViewProcessRunner>()
        every { processRunner.run(any(), listOf("show", "HEAD:new.txt")) } returns processOutput(exitCode = 128, stderr = "fatal: path")

        // WHEN
        val result = runBlocking { dataSource(processRunner = processRunner).loadFileContent(revision = "HEAD", path = "new.txt") }

        // THEN
        result.shouldBeInstanceOf<GitViewResult.Success<ByteArray?>>().value.shouldBeNull()
    }

    @Test
    fun `loadStatus - should report the stderr line when git fails`() {
        // GIVEN
        val processRunner = GitViewProcessRunner { _, _ -> processOutput(exitCode = 1, stderr = "warning\nfatal: not a git repository\n") }

        // WHEN
        val result = runBlocking { dataSource(processRunner = processRunner).loadStatus() }

        // THEN
        result shouldBe GitViewResult.Failure(message = "fatal: not a git repository")
    }

    @Test
    fun `pruneWorktrees - should run git worktree prune`() {
        // GIVEN
        val writeRunner = RecordingWriteRunner()

        // WHEN
        val result = runBlocking { dataSource(writeRunner = writeRunner).pruneWorktrees() }

        // THEN
        assertSoftly {
            result shouldBe GitViewResult.Success(value = Unit)
            writeRunner.calls shouldContainExactly listOf(GitCommand.WORKTREE to listOf("prune"))
        }
    }
}