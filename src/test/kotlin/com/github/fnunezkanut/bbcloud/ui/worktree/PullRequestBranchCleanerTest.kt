package com.github.fnunezkanut.bbcloud.ui.worktree

import com.github.fnunezkanut.bbcloud.git.DiffyWorktreeService
import com.github.fnunezkanut.bbcloud.git.PullRequestBranchCleanup
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Path

@Tag("unit")
class PullRequestBranchCleanerTest {
    private val sourceRoot = Path.of("/tmp/clone")
    private val worktree = Path.of("/tmp/.worktrees/repo--pr-9")
    private val alias = "diffy/pr9__feature"
    private val worktreeService = mockk<DiffyWorktreeService>()
    private val commitHashesLoader = mockk<PullRequestBranchCleaner.CommitHashesLoader>()
    private val notifier = mockk<PullRequestBranchCleaner.KeptBranchNotifier>(relaxed = true)
    private val cleaner = PullRequestBranchCleaner(
        worktreeService = worktreeService,
        commitHashesLoader = commitHashesLoader,
        notifier = notifier
    )

    @Test
    fun `captureBranch - should return the alias of the work tree`() {
        // GIVEN
        coEvery { worktreeService.worktreeBranch(sourceRoot, worktree) } returns alias

        // WHEN
        val branch = runBlocking { cleaner.captureBranch(sourceRoot, worktree, prNumber = 9) }

        // THEN
        branch shouldBe alias
    }

    @Test
    fun `captureBranch - should ignore the legacy branch and a missing work tree`() {
        // GIVEN
        coEvery { worktreeService.worktreeBranch(sourceRoot, worktree) } returns "feature"

        // WHEN
        val legacy = runBlocking { cleaner.captureBranch(sourceRoot, worktree, prNumber = 9) }

        // THEN
        legacy shouldBe null
    }

    @Test
    fun `cleanup - should load the pull request commits and pass them to git`() {
        // GIVEN
        val hashes = listOf("aaaa", "bbbb")
        coEvery { commitHashesLoader.load(sourceRoot, "https://acme.example", 9) } returns hashes
        coEvery {
            worktreeService.cleanUpPullRequestBranch(sourceRoot, 9, alias, hashes)
        } returns PullRequestBranchCleanup.Deleted(branchName = alias)

        // WHEN
        val result = runBlocking { cleaner.cleanup(sourceRoot, 9, alias, "https://acme.example") }

        // THEN
        result shouldBe PullRequestBranchCleanup.Deleted(branchName = alias)
        coVerify(exactly = 1) { worktreeService.cleanUpPullRequestBranch(sourceRoot, 9, alias, hashes) }
    }

    @Test
    fun `cleanup - should pass a null commit list when the loader fails`() {
        // GIVEN
        coEvery { commitHashesLoader.load(any(), any(), any()) } throws IllegalStateException("offline")
        coEvery {
            worktreeService.cleanUpPullRequestBranch(sourceRoot, 9, alias, null)
        } returns PullRequestBranchCleanup.KeptUnverified(branchName = alias, localOnlyCount = 2)

        // WHEN
        val result = runBlocking { cleaner.cleanup(sourceRoot, 9, alias, "https://acme.example") }

        // THEN
        result shouldBe PullRequestBranchCleanup.KeptUnverified(branchName = alias, localOnlyCount = 2)
    }

    @Test
    fun `notifyKept - should report one branch`() {
        // WHEN
        cleaner.notifyKept(
            cleanups = listOf(PullRequestBranchCleanup.KeptUnpublished(branchName = alias, count = 2))
        )

        // THEN
        verify(exactly = 1) {
            notifier.notify(listOf(PullRequestBranchCleaner.KeptBranch(branchName = alias, commitCount = 2)))
        }
    }

    @Test
    fun `notifyKept - should report all kept branches of a prune run in one notification`() {
        // WHEN
        cleaner.notifyKept(
            cleanups = listOf(
                PullRequestBranchCleanup.KeptUnpublished(branchName = "diffy/pr1__a", count = 1),
                PullRequestBranchCleanup.Deleted(branchName = "diffy/pr2__b"),
                PullRequestBranchCleanup.KeptUnpublished(branchName = "diffy/pr3__c", count = 3)
            )
        )

        // THEN
        verify(exactly = 1) {
            notifier.notify(
                listOf(
                    PullRequestBranchCleaner.KeptBranch(branchName = "diffy/pr1__a", commitCount = 1),
                    PullRequestBranchCleaner.KeptBranch(branchName = "diffy/pr3__c", commitCount = 3)
                )
            )
        }
    }

    @Test
    fun `notifyKept - should not notify for deleted or unverified branches`() {
        // WHEN
        cleaner.notifyKept(
            cleanups = listOf(
                PullRequestBranchCleanup.Deleted(branchName = alias),
                PullRequestBranchCleanup.KeptUnverified(branchName = "diffy/pr2__b", localOnlyCount = 1),
                PullRequestBranchCleanup.NotAlias,
                PullRequestBranchCleanup.AlreadyGone,
                PullRequestBranchCleanup.CheckedOutElsewhere
            )
        )

        // THEN
        verify(exactly = 0) { notifier.notify(any()) }
    }
}