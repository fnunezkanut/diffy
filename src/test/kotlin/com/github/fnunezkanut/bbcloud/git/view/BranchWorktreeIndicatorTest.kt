package com.github.fnunezkanut.bbcloud.git.view

import com.github.fnunezkanut.bbcloud.git.WorktreeEntry
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.maps.shouldNotContainKey
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

@Tag("unit")
class BranchWorktreeIndicatorTest {
    private fun entry(path: String, branch: String?, prunable: Boolean = false, locked: Boolean = false): WorktreeEntry {
        return WorktreeEntry(
            path = Path.of(path),
            head = "abc",
            branchName = branch,
            isBare = false,
            isDetached = branch == null,
            isLocked = locked,
            lockReason = null,
            isPrunable = prunable
        )
    }

    @Test
    fun `branchWorktreeStates - should mark the current branch free of other worktrees`() {
        // GIVEN
        val worktrees = listOf(entry(path = "/nonexistent/repo", branch = "1.19.0"))

        // WHEN
        val states = BranchWorktreeIndicator.branchWorktreeStates(currentWorktreeRoot = Path.of("/nonexistent/repo"), worktrees = worktrees)

        // THEN
        assertSoftly {
            states["1.19.0"] shouldBe BranchWorktreeState.CheckedOutHereOnly
            states shouldNotContainKey "main"
        }
    }

    @Test
    fun `branchWorktreeStates - should mark a branch locked by a Diffy PR work tree`() {
        // GIVEN
        val worktrees = listOf(
            entry(path = "/nonexistent/repo", branch = "main"),
            entry(path = "/nonexistent/.worktrees/repo--pr-42", branch = "feature/x", locked = true)
        )

        // WHEN
        val states = BranchWorktreeIndicator.branchWorktreeStates(currentWorktreeRoot = Path.of("/nonexistent/repo"), worktrees = worktrees)

        // THEN
        val state = states["feature/x"].shouldBeInstanceOf<BranchWorktreeState.LockedByOtherWorktree>()
        assertSoftly(state.worktrees.single()) {
            pullRequestId shouldBe 42L
            isMainWorktree shouldBe false
            isGitLocked shouldBe true
            isMissing shouldBe false
        }
    }

    @Test
    fun `branchWorktreeStates - should mark the main worktree branch as locked when the project is a linked worktree`() {
        // GIVEN
        val worktrees = listOf(
            entry(path = "/nonexistent/repo", branch = "main"),
            entry(path = "/nonexistent/.worktrees/repo--pr-7", branch = "feature/y")
        )

        // WHEN
        val states = BranchWorktreeIndicator.branchWorktreeStates(
            currentWorktreeRoot = Path.of("/nonexistent/.worktrees/repo--pr-7"),
            worktrees = worktrees
        )

        // THEN
        val main = states["main"].shouldBeInstanceOf<BranchWorktreeState.LockedByOtherWorktree>()
        assertSoftly {
            main.worktrees.single().isMainWorktree shouldBe true
            states["feature/y"] shouldBe BranchWorktreeState.CheckedOutHereOnly
        }
    }

    @Test
    fun `branchWorktreeStates - should report a forced double checkout`() {
        // GIVEN
        val worktrees = listOf(
            entry(path = "/nonexistent/repo", branch = "main"),
            entry(path = "/nonexistent/copy", branch = "main")
        )

        // WHEN
        val states = BranchWorktreeIndicator.branchWorktreeStates(currentWorktreeRoot = Path.of("/nonexistent/repo"), worktrees = worktrees)

        // THEN
        val state = states["main"].shouldBeInstanceOf<BranchWorktreeState.CheckedOutHereAndElsewhere>()
        state.others.single().path shouldBe Path.of("/nonexistent/copy")
    }

    @Test
    fun `branchWorktreeStates - should keep a missing worktree as locking`() {
        // GIVEN
        val worktrees = listOf(
            entry(path = "/nonexistent/repo", branch = "main"),
            entry(path = "/nonexistent/gone", branch = "old", prunable = true)
        )

        // WHEN
        val states = BranchWorktreeIndicator.branchWorktreeStates(currentWorktreeRoot = Path.of("/nonexistent/repo"), worktrees = worktrees)

        // THEN
        val state = states["old"].shouldBeInstanceOf<BranchWorktreeState.LockedByOtherWorktree>()
        state.worktrees.single().isMissing shouldBe true
    }

    @Test
    fun `branchWorktreeStates - should match a worktree path through a symbolic link`(
        @TempDir temp: Path
    ) {
        // GIVEN
        val real = Files.createDirectory(temp.resolve("real"))
        val link = Files.createSymbolicLink(temp.resolve("link"), real)
        val worktrees = listOf(entry(path = real.toString(), branch = "main"))

        // WHEN
        val states = BranchWorktreeIndicator.branchWorktreeStates(currentWorktreeRoot = link, worktrees = worktrees)

        // THEN
        states["main"] shouldBe BranchWorktreeState.CheckedOutHereOnly
    }

    @Test
    fun `currentWorktreeInfo - should describe a linked PR work tree`() {
        // GIVEN
        val worktrees = listOf(
            entry(path = "/nonexistent/repo", branch = "main"),
            entry(path = "/nonexistent/.worktrees/repo--pr-42", branch = "feature/x")
        )

        // WHEN
        val info = BranchWorktreeIndicator.currentWorktreeInfo(
            currentWorktreeRoot = Path.of("/nonexistent/.worktrees/repo--pr-42"),
            worktrees = worktrees
        )

        // THEN
        assertSoftly(info) {
            isLinkedWorktree shouldBe true
            mainWorktreePath shouldBe Path.of("/nonexistent/repo")
            pullRequestId shouldBe 42L
            worktreePath shouldBe Path.of("/nonexistent/.worktrees/repo--pr-42")
            isGitLocked shouldBe false
        }
    }

    @Test
    fun `currentWorktreeInfo - should carry the lock flag of this linked work tree`() {
        // GIVEN
        val worktrees = listOf(
            entry(path = "/nonexistent/repo", branch = "main"),
            entry(path = "/nonexistent/.worktrees/repo--feat", branch = "feat", locked = true)
        )

        // WHEN
        val info = BranchWorktreeIndicator.currentWorktreeInfo(
            currentWorktreeRoot = Path.of("/nonexistent/.worktrees/repo--feat"),
            worktrees = worktrees
        )

        // THEN
        assertSoftly(info) {
            isLinkedWorktree shouldBe true
            worktreePath shouldBe Path.of("/nonexistent/.worktrees/repo--feat")
            isGitLocked shouldBe true
        }
    }
}