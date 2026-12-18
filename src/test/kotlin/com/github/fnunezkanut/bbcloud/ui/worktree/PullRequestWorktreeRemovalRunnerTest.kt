package com.github.fnunezkanut.bbcloud.ui.worktree

import com.github.fnunezkanut.bbcloud.git.OpenProjectLocator
import com.github.fnunezkanut.bbcloud.git.PullRequestBranchCleanup
import com.github.fnunezkanut.bbcloud.git.WorktreeRemovalResult
import com.github.fnunezkanut.bbcloud.ui.pullrequest.decline.ProjectCloser
import io.kotest.assertions.assertSoftly
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Path
import kotlin.coroutines.cancellation.CancellationException

@Tag("unit")
class PullRequestWorktreeRemovalRunnerTest {
    private val source: Path = Path.of("/tmp/clone")
    private val worktree: Path = Path.of("/tmp/.worktrees/clone--pr-9")
    private val workTreeDirectory: Path = Path.of("/tmp/.worktrees")
    private val alias = "diffy/pr9__feature-test1"

    private fun target(aliasBranch: String? = alias): PullRequestWorktreeRemovalTarget {
        return PullRequestWorktreeRemovalTarget(
            prNumber = 9,
            worktreePath = worktree,
            sourceCheckoutRoot = source,
            workTreeDirectory = workTreeDirectory,
            aliasBranch = aliasBranch
        )
    }

    private fun runner(
        calls: MutableList<String>,
        openProject: Boolean = false,
        closeSucceeds: Boolean = true,
        currentBranch: String? = alias,
        removeResult: WorktreeRemovalResult = WorktreeRemovalResult.Success,
        removeThrows: Exception? = null,
        deleteBranchResult: (String) -> PullRequestBranchCleanup = {
            PullRequestBranchCleanup.Deleted(branchName = it)
        },
        deleteLeftover: () -> Unit = {},
        folderExists: () -> Boolean = { false }
    ): PullRequestWorktreeRemovalRunner {
        return PullRequestWorktreeRemovalRunner(
            openProjectLocator = OpenProjectLocator { path ->
                calls += "locate ${path.fileName}"
                if (openProject) mockk(relaxed = true) else null
            },
            projectCloser = ProjectCloser { _ ->
                calls += "close"
                closeSucceeds
            },
            removeWorktree = { _, _, _ ->
                calls += "remove"
                removeThrows?.let { exception -> throw exception }
                removeResult
            },
            deleteLeftoverFolder = { _, _ ->
                calls += "leftover"
                deleteLeftover()
                WorktreeRemovalResult.Success
            },
            deleteBranch = { _, _, branchName ->
                calls += "delete $branchName"
                deleteBranchResult(branchName)
            },
            currentBranch = { _, _ ->
                calls += "current"
                currentBranch
            },
            folderExists = { path ->
                calls += "exists ${path.fileName}"
                folderExists()
            }
        )
    }

    @Test
    fun `run - should close, remove, then delete the branch in order`() {
        // GIVEN
        val calls = mutableListOf<String>()
        val runner = runner(calls = calls, openProject = true)

        // WHEN
        val result = runBlocking { runner.run(target = target()) }

        // THEN
        assertSoftly {
            result shouldBe PullRequestWorktreeRemovalResult.Removed(deletedBranch = alias)
            calls shouldBe listOf(
                "current",
                "locate ${worktree.fileName}",
                "close",
                "remove",
                "exists ${worktree.fileName}",
                "delete $alias",
                "exists ${worktree.fileName}"
            )
        }
    }

    @Test
    fun `run - should not close when no window is open`() {
        // GIVEN
        val calls = mutableListOf<String>()
        val runner = runner(calls = calls)

        // WHEN
        val result = runBlocking { runner.run(target = target()) }

        // THEN
        assertSoftly {
            result shouldBe PullRequestWorktreeRemovalResult.Removed(deletedBranch = alias)
            calls.contains("close") shouldBe false
        }
    }

    @Test
    fun `run - should stop when the window cannot be closed`() {
        // GIVEN
        val calls = mutableListOf<String>()
        val runner = runner(calls = calls, openProject = true, closeSucceeds = false)

        // WHEN
        val result = runBlocking { runner.run(target = target()) }

        // THEN
        assertSoftly {
            result shouldBe PullRequestWorktreeRemovalResult.CloseFailed
            calls shouldBe listOf("current", "locate ${worktree.fileName}", "close")
        }
    }

    @Test
    fun `run - should leave the branch when removal fails`() {
        // GIVEN
        val calls = mutableListOf<String>()
        val runner = runner(
            calls = calls,
            removeResult = WorktreeRemovalResult.Failed(output = "locked")
        )

        // WHEN
        val result = runBlocking { runner.run(target = target()) }

        // THEN
        assertSoftly {
            result shouldBe PullRequestWorktreeRemovalResult.RemovalFailed(output = "locked", cause = null)
            calls.none { call -> call.startsWith("delete") } shouldBe true
        }
    }

    @Test
    fun `run - should keep a live non-alias branch`() {
        // GIVEN
        val calls = mutableListOf<String>()
        val runner = runner(calls = calls, currentBranch = "feature/test1")

        // WHEN
        val result = runBlocking { runner.run(target = target()) }

        // THEN
        assertSoftly {
            result shouldBe PullRequestWorktreeRemovalResult.Removed(deletedBranch = null)
            calls.none { call -> call.startsWith("delete") } shouldBe true
        }
    }

    @Test
    fun `run - should fall back to the target alias when the live branch is null`() {
        // GIVEN
        val calls = mutableListOf<String>()
        val runner = runner(calls = calls, currentBranch = null)

        // WHEN
        val result = runBlocking { runner.run(target = target()) }

        // THEN
        assertSoftly {
            result shouldBe PullRequestWorktreeRemovalResult.Removed(deletedBranch = alias)
            calls.contains("delete $alias") shouldBe true
        }
    }

    @Test
    fun `run - should report a branch that could not be deleted`() {
        // GIVEN
        val runner = runner(
            calls = mutableListOf(),
            deleteBranchResult = { PullRequestBranchCleanup.Failed(branchName = it, output = "denied") }
        )

        // WHEN
        val result = runBlocking { runner.run(target = target()) }

        // THEN
        result shouldBe PullRequestWorktreeRemovalResult.BranchNotDeleted(branchName = alias, output = "denied")
    }

    @Test
    fun `run - should treat an already deleted branch as success`() {
        // GIVEN
        val runner = runner(
            calls = mutableListOf(),
            deleteBranchResult = { PullRequestBranchCleanup.AlreadyGone }
        )

        // WHEN
        val result = runBlocking { runner.run(target = target()) }

        // THEN
        result shouldBe PullRequestWorktreeRemovalResult.Removed(deletedBranch = alias)
    }

    @Test
    fun `run - should delete a leftover folder and succeed`() {
        // GIVEN
        var exists = true
        val calls = mutableListOf<String>()
        val runner = runner(
            calls = calls,
            deleteLeftover = { exists = false },
            folderExists = { exists }
        )

        // WHEN
        val result = runBlocking { runner.run(target = target()) }

        // THEN
        assertSoftly {
            result shouldBe PullRequestWorktreeRemovalResult.Removed(deletedBranch = alias)
            calls.contains("leftover") shouldBe true
        }
    }

    @Test
    fun `run - should report a leftover folder`() {
        // GIVEN
        val runner = runner(calls = mutableListOf(), folderExists = { true })

        // WHEN
        val result = runBlocking { runner.run(target = target()) }

        // THEN
        result shouldBe PullRequestWorktreeRemovalResult.FolderLeft(path = worktree, deletedBranch = alias)
    }

    @Test
    fun `run - should skip the leftover step without a projects directory`() {
        // GIVEN
        val calls = mutableListOf<String>()
        val runner = runner(calls = calls)
        val target = target().copy(workTreeDirectory = null)

        // WHEN
        val result = runBlocking { runner.run(target = target) }

        // THEN
        assertSoftly {
            result shouldBe PullRequestWorktreeRemovalResult.Removed(deletedBranch = alias)
            calls.contains("leftover") shouldBe false
        }
    }

    @Test
    fun `run - should convert a throwing seam into RemovalFailed`() {
        // GIVEN
        val runner = runner(calls = mutableListOf(), removeThrows = IllegalStateException("boom"))

        // WHEN
        val result = runBlocking { runner.run(target = target()) }

        // THEN
        assertSoftly {
            result.shouldBeInstanceOf<PullRequestWorktreeRemovalResult.RemovalFailed>()
            result.output shouldBe "boom"
            result.cause.shouldBeInstanceOf<IllegalStateException>()
        }
    }

    @Test
    fun `run - should rethrow cancellation`() {
        // GIVEN
        val runner = runner(calls = mutableListOf(), removeThrows = CancellationException("stop"))

        // WHEN / THEN
        shouldThrow<CancellationException> {
            runBlocking { runner.run(target = target()) }
        }
    }
}