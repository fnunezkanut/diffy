package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.git.WorktreeEntry
import com.github.fnunezkanut.bbcloud.git.view.BranchWorktreeIndicator
import com.github.fnunezkanut.bbcloud.git.view.CurrentWorktreeInfo
import com.github.fnunezkanut.bbcloud.git.view.GitRefEntry
import com.github.fnunezkanut.bbcloud.git.view.GitRefKind
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Path

@Tag("unit")
class GitViewPullRequestWorktreeRemovalTest {
    private val main: Path = Path.of("/tmp/repo")
    private val pullRequest: Path = Path.of("/tmp/.worktrees/repo--pr-9")
    private val legacy: Path = Path.of("/tmp/.worktrees/repo--feature-test1")

    private fun entry(path: Path, branchName: String? = "feature/test1", isBare: Boolean = false, isPrunable: Boolean = false): WorktreeEntry {
        return WorktreeEntry(
            path = path,
            head = "abc",
            branchName = branchName,
            isBare = isBare,
            isDetached = branchName == null,
            isLocked = false,
            lockReason = null,
            isPrunable = isPrunable
        )
    }

    private fun node(worktree: WorktreeEntry, isMain: Boolean = false, branches: List<GitRefEntry> = emptyList()): LocalWorktreeNode {
        return LocalWorktreeNode(
            location = BranchWorktreeIndicator.location(entry = worktree, isMain = isMain),
            folderName = worktree.path.fileName.toString(),
            isCurrent = false,
            isBare = worktree.isBare,
            detachedHash = null,
            branches = branches
        )
    }

    private fun ref(fullName: String, shortName: String = fullName.removePrefix("refs/heads/")): GitRefEntry {
        return GitRefEntry(
            kind = GitRefKind.LOCAL,
            fullName = fullName,
            shortName = shortName,
            remote = null,
            targetHash = "abc",
            isHead = false,
            upstream = null,
            ahead = 0,
            behind = 0,
            upstreamGone = false
        )
    }

    @Test
    fun `offered - should include linked PR work trees and missing rows but not main, legacy or bare rows`() {
        // GIVEN
        val prNode = node(worktree = entry(path = pullRequest, branchName = "diffy/pr9__feature-test1"))
        val missingPrNode = node(
            worktree = entry(path = pullRequest, branchName = "diffy/pr9__feature-test1", isPrunable = true)
        )
        val mainNode = node(worktree = entry(path = main, branchName = "main"), isMain = true)
        val legacyNode = node(worktree = entry(path = legacy))
        val bareNode = node(worktree = entry(path = pullRequest, branchName = null, isBare = true))

        // WHEN / THEN
        assertSoftly {
            pullRequestWorktreeRemovalOffered(node = prNode) shouldBe true
            pullRequestWorktreeRemovalOffered(node = missingPrNode) shouldBe true
            pullRequestWorktreeRemovalOffered(node = mainNode) shouldBe false
            pullRequestWorktreeRemovalOffered(node = legacyNode) shouldBe false
            pullRequestWorktreeRemovalOffered(node = bareNode) shouldBe false
        }
    }

    @Test
    fun `offeredForBranch - should require the checked out alias of that work tree`() {
        // GIVEN
        val alias = ref(fullName = "refs/heads/diffy/pr9__feature-test1")
        val other = ref(fullName = "refs/heads/feature/test1")
        val prNode = node(
            worktree = entry(path = pullRequest, branchName = alias.shortName),
            branches = listOf(alias)
        )

        // WHEN / THEN
        assertSoftly {
            pullRequestWorktreeRemovalOfferedForBranch(node = prNode, ref = alias) shouldBe true
            pullRequestWorktreeRemovalOfferedForBranch(node = prNode, ref = other) shouldBe false
        }
    }

    @Test
    fun `offeredForBranch - should reject a non-alias branch`() {
        // GIVEN
        val legacyRef = ref(fullName = "refs/heads/feature/test1")
        val prNode = node(
            worktree = entry(path = pullRequest, branchName = legacyRef.shortName),
            branches = listOf(legacyRef)
        )

        // WHEN / THEN
        assertSoftly {
            pullRequestWorktreeRemovalOffered(node = prNode) shouldBe true
            pullRequestWorktreeRemovalOfferedForBranch(node = prNode, ref = legacyRef) shouldBe false
        }
    }

    @Test
    fun `enabled - should be false while any conflicting operation runs`() {
        // GIVEN
        val base = GitViewUiState(repository = GitViewRepository(root = main))

        // WHEN / THEN
        assertSoftly {
            pullRequestWorktreeRemovalEnabled(state = base) shouldBe true
            pullRequestWorktreeRemovalEnabled(state = base.copy(pruneInProgress = true)) shouldBe false
            pullRequestWorktreeRemovalEnabled(state = base.copy(worktreeAttachInProgress = true)) shouldBe false
            pullRequestWorktreeRemovalEnabled(state = base.copy(worktreeDetachInProgress = true)) shouldBe false
            pullRequestWorktreeRemovalEnabled(state = base.copy(branchDeletionInProgress = true)) shouldBe false
            pullRequestWorktreeRemovalEnabled(state = base.copy(branchRenameInProgress = true)) shouldBe false
            pullRequestWorktreeRemovalEnabled(state = base.copy(branchCheckoutInProgress = true)) shouldBe false
        }
    }

    @Test
    fun `removalSourceCheckoutRoot - should prefer the current worktree main path`() {
        // GIVEN
        val state = GitViewUiState(
            repository = GitViewRepository(root = legacy),
            currentWorktree = CurrentWorktreeInfo(
                isLinkedWorktree = true,
                mainWorktreePath = main,
                pullRequestId = 9
            ),
            worktrees = listOf(entry(path = legacy))
        )

        // WHEN / THEN
        removalSourceCheckoutRoot(state = state, repositoryRoot = legacy) shouldBe main
    }

    @Test
    fun `removalSourceCheckoutRoot - should fall back to the first non-bare entry then the repository root`() {
        // GIVEN
        val bare = entry(path = main, branchName = null, isBare = true)
        val withEntry = GitViewUiState(
            repository = GitViewRepository(root = legacy),
            worktrees = listOf(bare, entry(path = main, branchName = "main"))
        )
        val allBare = GitViewUiState(
            repository = GitViewRepository(root = legacy),
            worktrees = listOf(bare)
        )

        // WHEN / THEN
        assertSoftly {
            removalSourceCheckoutRoot(state = withEntry, repositoryRoot = legacy) shouldBe main
            removalSourceCheckoutRoot(state = allBare, repositoryRoot = legacy) shouldBe legacy
        }
    }
}