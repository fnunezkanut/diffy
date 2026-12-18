package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.git.WorktreeEntry
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Path

@Tag("unit")
class GitViewWorktreeCleanupTest {
    private val main = Path.of("/tmp/repo")
    private val linked = Path.of("/tmp/.worktrees/repo--pr-1")
    private val other = Path.of("/tmp/.worktrees/repo--feat")

    private fun entry(path: Path, branch: String? = "feat", isBare: Boolean = false, isPrunable: Boolean = false): WorktreeEntry {
        return WorktreeEntry(
            path = path,
            head = "abc1234",
            branchName = branch,
            isBare = isBare,
            isDetached = branch == null,
            isLocked = false,
            lockReason = null,
            isPrunable = isPrunable
        )
    }

    private fun state(root: Path = main, worktrees: List<WorktreeEntry>): GitViewUiState {
        return GitViewUiState(repository = GitViewRepository(root = root), worktrees = worktrees)
    }

    @Test
    fun `cleanupWorktreeTargets - should be empty when only the main work tree exists`() {
        // GIVEN
        val state = state(worktrees = listOf(entry(path = main, branch = "main")))

        // WHEN
        val targets = cleanupWorktreeTargets(state = state)

        // THEN
        targets.shouldBeEmpty()
    }

    @Test
    fun `cleanupWorktreeTargets - should keep every linked work tree but the main one`() {
        // GIVEN
        val prunable = entry(path = other, branch = "other", isPrunable = true)
        val state = state(
            worktrees = listOf(
                entry(path = main, branch = "main"),
                entry(path = linked, branch = "pr"),
                prunable
            )
        )

        // WHEN
        val targets = cleanupWorktreeTargets(state = state)

        // THEN
        targets shouldContainExactly listOf(entry(path = linked, branch = "pr"), prunable)
    }

    @Test
    fun `cleanupWorktreeTargets - should exclude a bare entry`() {
        // GIVEN
        val state = state(
            worktrees = listOf(
                entry(path = main, branch = "main"),
                entry(path = linked, branch = null, isBare = true),
                entry(path = other, branch = "feat")
            )
        )

        // WHEN
        val targets = cleanupWorktreeTargets(state = state)

        // THEN
        targets shouldContainExactly listOf(entry(path = other, branch = "feat"))
    }

    @Test
    fun `cleanupWorktreeTargets - should include the linked work tree this window is open in`() {
        // GIVEN
        val state = state(
            root = linked,
            worktrees = listOf(
                entry(path = main, branch = "main"),
                entry(path = linked, branch = "pr"),
                entry(path = other, branch = "feat")
            )
        )

        // WHEN
        val targets = cleanupWorktreeTargets(state = state)

        // THEN
        targets shouldContainExactly listOf(
            entry(path = linked, branch = "pr"),
            entry(path = other, branch = "feat")
        )
    }

    @Test
    fun `cleanupWarningLines - should name the branch and folder of each dirty work tree`() {
        // GIVEN
        val dirty = listOf(
            entry(path = linked, branch = "feature/one"),
            entry(path = other, branch = null)
        )

        // WHEN
        val lines = cleanupWarningLines(dirty = dirty)

        // THEN
        lines shouldContainExactly listOf(
            "  • feature/one ($linked)",
            "  • detached HEAD ($other)"
        )
    }

    @Test
    fun `WorktreeCleanupSummary - should count removed and not removed work trees`() {
        // GIVEN
        val summary = WorktreeCleanupSummary(removed = 2) + WorktreeCleanupSummary(failed = 1, skipped = 1)

        // THEN
        assertSoftly {
            summary.total shouldBe 4
            summary.notRemoved shouldBe 2
        }
    }
}