package com.github.fnunezkanut.bbcloud.ui.worktree

import com.github.fnunezkanut.bbcloud.git.WorktreeEntry
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Path

@Tag("unit")
class PullRequestWorktreeRemovalCheckTest {
    private val source: Path = Path.of("/tmp/clone")
    private val worktree: Path = Path.of("/tmp/.worktrees/clone--pr-9")
    private val alias = "diffy/pr9__feature-test1"

    private fun entry(branchName: String? = alias, isPrunable: Boolean = false, isLocked: Boolean = false): WorktreeEntry {
        return WorktreeEntry(
            path = worktree,
            head = "abc",
            branchName = branchName,
            isBare = false,
            isDetached = branchName == null,
            isLocked = isLocked,
            lockReason = null,
            isPrunable = isPrunable
        )
    }

    private fun checker(
        entry: WorktreeEntry? = entry(),
        hasUncommittedChanges: () -> Boolean = { false },
        localOnlyCommitCount: () -> Int? = { 0 },
        folderIsDirectory: () -> Boolean = { true }
    ): PullRequestWorktreeRemovalChecker {
        return PullRequestWorktreeRemovalChecker(
            entry = { _, _ -> entry },
            hasUncommittedChanges = { hasUncommittedChanges() },
            localOnlyCommitCount = { _, _ -> localOnlyCommitCount() },
            folderIsDirectory = { folderIsDirectory() }
        )
    }

    private fun check(
        aliasBranch: String? = alias,
        keptBranch: String? = null,
        hasUncommittedChanges: Boolean = false,
        unpublishedCommitCount: Int = 0,
        isMissing: Boolean = false,
        isGitLocked: Boolean = false,
        closesHostingWindow: Boolean = false
    ): PullRequestWorktreeRemovalCheck {
        return PullRequestWorktreeRemovalCheck(
            prNumber = 9,
            worktreePath = worktree,
            aliasBranch = aliasBranch,
            keptBranch = keptBranch,
            hasUncommittedChanges = hasUncommittedChanges,
            unpublishedCommitCount = unpublishedCommitCount,
            isMissing = isMissing,
            isGitLocked = isGitLocked,
            closesHostingWindow = closesHostingWindow
        )
    }

    @Test
    fun `check - should classify the checked out branch`() {
        // GIVEN / WHEN
        val alias = runBlocking { checker().check(source, worktree, 9, false) }
        val otherPullRequestAlias = runBlocking {
            checker(entry = entry(branchName = "diffy/pr10__feature-test1")).check(source, worktree, 9, false)
        }
        val legacy = runBlocking {
            checker(entry = entry(branchName = "feature/test1")).check(source, worktree, 9, false)
        }
        val detached = runBlocking {
            checker(entry = entry(branchName = null)).check(source, worktree, 9, false)
        }

        // THEN
        assertSoftly {
            alias.aliasBranch shouldBe this@PullRequestWorktreeRemovalCheckTest.alias
            alias.keptBranch shouldBe null
            otherPullRequestAlias.aliasBranch shouldBe null
            otherPullRequestAlias.keptBranch shouldBe "diffy/pr10__feature-test1"
            legacy.aliasBranch shouldBe null
            legacy.keptBranch shouldBe "feature/test1"
            detached.aliasBranch shouldBe null
            detached.keptBranch shouldBe null
        }
    }

    @Test
    fun `check - should map missing and locked flags`() {
        // GIVEN / WHEN
        val missing = runBlocking {
            checker(
                entry = entry(isPrunable = true, isLocked = true),
                folderIsDirectory = { false }
            ).check(source, worktree, 9, false)
        }
        val unregistered = runBlocking {
            checker(entry = null, folderIsDirectory = { false }).check(source, worktree, 9, false)
        }

        // THEN
        assertSoftly {
            missing.isMissing shouldBe true
            missing.isGitLocked shouldBe true
            unregistered.isMissing shouldBe true
            unregistered.isGitLocked shouldBe false
        }
    }

    @Test
    fun `check - should read status only when the folder exists and should treat failures as clean`() {
        // GIVEN
        var statusCalls = 0
        val missingFolder = runBlocking {
            checker(
                hasUncommittedChanges = {
                    statusCalls++
                    true
                },
                folderIsDirectory = { false }
            ).check(source, worktree, 9, false)
        }
        val failedStatus = runBlocking {
            checker(hasUncommittedChanges = { throw IllegalStateException("status failed") })
                .check(source, worktree, 9, false)
        }

        // THEN
        assertSoftly {
            missingFolder.hasUncommittedChanges shouldBe false
            failedStatus.hasUncommittedChanges shouldBe false
            statusCalls shouldBe 0
        }
    }

    @Test
    fun `check - should map a null unpublished count to zero`() {
        // GIVEN
        val checker = checker(localOnlyCommitCount = { null })

        // WHEN
        val result = runBlocking { checker.check(source, worktree, 9, false) }

        // THEN
        result.unpublishedCommitCount shouldBe 0
    }

    @Test
    fun `losesWork - should be true for dirty work or local-only alias commits only`() {
        // GIVEN / WHEN / THEN
        assertSoftly {
            check(hasUncommittedChanges = true).losesWork shouldBe true
            check(unpublishedCommitCount = 1).losesWork shouldBe true
            check(unpublishedCommitCount = 1, aliasBranch = null).losesWork shouldBe false
            check().losesWork shouldBe false
        }
    }

    @Test
    fun `message - should contain only the applicable lines`() {
        // GIVEN
        val plain = check()
        val dirty = check(hasUncommittedChanges = true, isGitLocked = true, closesHostingWindow = true)

        // WHEN
        val plainMessage = pullRequestWorktreeRemovalMessage(check = plain)
        val dirtyMessage = pullRequestWorktreeRemovalMessage(check = dirty)

        // THEN
        assertSoftly {
            plainMessage shouldContain "Remove the work tree of PR #9?"
            plainMessage shouldContain "Local branch $alias is deleted."
            plainMessage shouldNotContain "uncommitted"
            dirtyMessage shouldContain "uncommitted or untracked changes"
            dirtyMessage shouldContain "locked with git worktree lock"
            dirtyMessage shouldContain "This window is open in this work tree"
        }
    }

    @Test
    fun `message - should use singular and plural local-only commit text`() {
        // GIVEN / WHEN
        val singular = pullRequestWorktreeRemovalMessage(check = check(unpublishedCommitCount = 1))
        val plural = pullRequestWorktreeRemovalMessage(check = check(unpublishedCommitCount = 2))

        // THEN
        assertSoftly {
            singular shouldContain "1 commit of $alias is only on this computer"
            plural shouldContain "2 commits of $alias are only on this computer"
        }
    }

    @Test
    fun `bulkWarningLines - should include only losing work trees and cap the lines`() {
        // GIVEN
        val checks = listOf(
            check(prNumber = 1, hasUncommittedChanges = true),
            check(prNumber = 2, unpublishedCommitCount = 2),
            check(prNumber = 3, hasUncommittedChanges = true, unpublishedCommitCount = 1),
            check(prNumber = 4)
        )

        // WHEN
        val all = bulkRemovalWarningLines(checks = checks, limit = 10)
        val capped = bulkRemovalWarningLines(checks = checks, limit = 2)

        // THEN
        assertSoftly {
            all.size shouldBe 4
            all[0] shouldContain "PR #1"
            all[1] shouldContain "PR #2"
            all[2] shouldContain "PR #3"
            all[3] shouldContain "1 commit"
            capped.size shouldBe 3
            capped[2] shouldContain "2 more"
        }
    }

    private fun check(prNumber: Long, hasUncommittedChanges: Boolean = false, unpublishedCommitCount: Int = 0): PullRequestWorktreeRemovalCheck {
        return PullRequestWorktreeRemovalCheck(
            prNumber = prNumber,
            worktreePath = worktree,
            aliasBranch = alias,
            keptBranch = null,
            hasUncommittedChanges = hasUncommittedChanges,
            unpublishedCommitCount = unpublishedCommitCount,
            isMissing = false,
            isGitLocked = false,
            closesHostingWindow = false
        )
    }
}