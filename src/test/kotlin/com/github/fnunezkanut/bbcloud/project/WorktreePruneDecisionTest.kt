package com.github.fnunezkanut.bbcloud.project

import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestDetails
import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestState
import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestSummary
import com.github.fnunezkanut.bbcloud.ui.worktree.PullRequestWorktreeRemovalCheck
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Path
import kotlin.time.Instant

@Tag("unit")
class WorktreePruneDecisionTest {
    @Test
    fun `actionFor - maps pull request outcomes to safe actions`() {
        // GIVEN
        val outcomes = listOf(
            PullRequestOpenCheckResult.StillOpen(details = details(state = PullRequestState.Open)),
            PullRequestOpenCheckResult.NotOpen(state = PullRequestState.Merged),
            PullRequestOpenCheckResult.NotOpen(state = PullRequestState.Declined),
            PullRequestOpenCheckResult.NotFound,
            PullRequestOpenCheckResult.Failed(cause = IllegalStateException("lookup failed"))
        )

        // WHEN
        val actions = outcomes.map { result -> WorktreePruneDecision.actionFor(result) }

        // THEN
        assertSoftly {
            actions shouldBe listOf(
                WorktreePruneAction.Keep,
                WorktreePruneAction.Remove,
                WorktreePruneAction.Remove,
                WorktreePruneAction.Remove,
                WorktreePruneAction.Skip
            )
        }
    }

    @Test
    fun `pruneBranchAction - should force-delete an alias when unpublished deletion is allowed`() {
        // GIVEN
        val check = removalCheck(alias = "diffy/pr9__feature-test1", unpublished = 2)

        // WHEN
        val action = pruneBranchAction(check = check, deleteUnpublished = true)

        // THEN
        action shouldBe PruneBranchAction.DELETE_WITH_FORCE
    }

    @Test
    fun `pruneBranchAction - should use the conservative cleaner for an unpublished alias when the user keeps branches`() {
        // GIVEN
        val check = removalCheck(alias = "diffy/pr9__feature-test1", unpublished = 2)

        // WHEN
        val action = pruneBranchAction(check = check, deleteUnpublished = false)

        // THEN
        action shouldBe PruneBranchAction.CONSERVATIVE_CLEANUP
    }

    @Test
    fun `pruneBranchAction - should force-delete an alias without unpublished commits either way`() {
        // GIVEN
        val check = removalCheck(alias = "diffy/pr9__feature-test1", unpublished = 0)

        // WHEN / THEN
        assertSoftly {
            pruneBranchAction(check = check, deleteUnpublished = true) shouldBe PruneBranchAction.DELETE_WITH_FORCE
            pruneBranchAction(check = check, deleteUnpublished = false) shouldBe PruneBranchAction.DELETE_WITH_FORCE
        }
    }

    @Test
    fun `pruneBranchAction - should do nothing for a non-alias or missing branch`() {
        // GIVEN
        val legacy = removalCheck(alias = null, unpublished = 1)
        val detached = removalCheck(alias = null, unpublished = 0)

        // WHEN / THEN
        assertSoftly {
            pruneBranchAction(check = legacy, deleteUnpublished = true) shouldBe PruneBranchAction.NONE
            pruneBranchAction(check = detached, deleteUnpublished = false) shouldBe PruneBranchAction.NONE
        }
    }

    private fun removalCheck(alias: String?, unpublished: Int): PullRequestWorktreeRemovalCheck {
        return PullRequestWorktreeRemovalCheck(
            prNumber = 9,
            worktreePath = Path.of("/tmp/my-repo--pr-9"),
            aliasBranch = alias,
            keptBranch = if (alias == null) "feature/test1" else null,
            hasUncommittedChanges = false,
            unpublishedCommitCount = unpublished,
            isMissing = false,
            isGitLocked = false,
            closesHostingWindow = false
        )
    }

    private fun details(state: PullRequestState): PullRequestDetails {
        val summary = PullRequestSummary(
            id = 42L,
            title = "PR 42",
            authorDisplayName = "Test author",
            authorAvatarUrl = null,
            createdOn = Instant.parse("2026-09-01T12:00:00Z"),
            updatedOn = Instant.parse("2026-09-01T12:00:00Z"),
            sourceBranch = "feature/42",
            destinationBranch = "main",
            commentCount = 0,
            webUrl = "https://bitbucket.org/acme/my-repo/pull-requests/42",
            state = state,
            isDraft = false
        )
        return PullRequestDetails(
            summary = summary,
            isApprovedByCurrentUser = false
        )
    }
}