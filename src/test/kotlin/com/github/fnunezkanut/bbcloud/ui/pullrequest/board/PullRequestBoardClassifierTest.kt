package com.github.fnunezkanut.bbcloud.ui.pullrequest.board

import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestReviewer
import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestState
import com.github.fnunezkanut.bbcloud.bitbucket.ReviewerStatus
import com.github.fnunezkanut.bbcloud.ui.otherprojects.WorkspacePullRequestRow
import com.github.fnunezkanut.bbcloud.ui.pullrequests.PullRequestListingSource
import com.github.fnunezkanut.bbcloud.ui.pullrequests.listEntry
import com.github.fnunezkanut.bbcloud.ui.pullrequests.toWorkspaceRow
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class PullRequestBoardClassifierTest {
    @Test
    fun `placementOf - should put merged and declined pull requests in Resolved`() {
        // GIVEN one merged draft and one declined pull request
        val merged = boardRow(id = 1, state = PullRequestState.Merged, isDraft = true)
        val declined = boardRow(id = 2, state = PullRequestState.Declined)

        // WHEN they are classified
        val mergedPlacement = PullRequestBoardClassifier.placementOf(row = merged)
        val declinedPlacement = PullRequestBoardClassifier.placementOf(row = declined)

        // THEN terminal state wins over the draft flag
        mergedPlacement shouldBe PullRequestBoardPlacement(
            column = PullRequestBoardColumn.Resolved,
            badge = PullRequestBoardBadge.Merged
        )
        declinedPlacement shouldBe PullRequestBoardPlacement(
            column = PullRequestBoardColumn.Resolved,
            badge = PullRequestBoardBadge.Declined
        )
    }

    @Test
    fun `placementOf - should keep a draft with change requests in Draft without a badge`() {
        // GIVEN a draft whose reviewer requested changes
        val row = boardRow(
            state = PullRequestState.Open,
            isDraft = true,
            reviewers = listOf(reviewer(status = ReviewerStatus.ChangesRequested))
        )

        // WHEN the row is classified
        val placement = PullRequestBoardClassifier.placementOf(row = row)

        // THEN the draft rule wins over reviewer state
        placement shouldBe PullRequestBoardPlacement(
            column = PullRequestBoardColumn.Draft,
            badge = PullRequestBoardBadge.None
        )
    }

    @Test
    fun `placementOf - should put rows without reviewer data in Pending Review without a badge`() {
        // GIVEN an open row for which participants are unavailable
        val row = boardRow(
            state = PullRequestState.Open,
            hasReviewerData = false,
            reviewers = listOf(reviewer(status = ReviewerStatus.ChangesRequested))
        )

        // WHEN the row is classified
        val placement = PullRequestBoardClassifier.placementOf(row = row)

        // THEN it does not pretend to know the reviewer status
        placement shouldBe PullRequestBoardPlacement(
            column = PullRequestBoardColumn.PendingReview,
            badge = PullRequestBoardBadge.None
        )
    }

    @Test
    fun `placementOf - should put any change request in Requires Changes without a badge even when approved by me`() {
        // GIVEN an open row approved by the current user and another reviewer who requested changes
        val row = boardRow(
            state = PullRequestState.Open,
            approverUuids = setOf(CURRENT_USER),
            reviewers = listOf(
                reviewer(uuid = "{approver}", status = ReviewerStatus.Approved),
                reviewer(uuid = "{changer}", status = ReviewerStatus.ChangesRequested)
            )
        )

        // WHEN the row is classified
        val placement = PullRequestBoardClassifier.placementOf(row = row)

        // THEN the change-request rule wins over approval
        placement shouldBe PullRequestBoardPlacement(
            column = PullRequestBoardColumn.RequiresChanges,
            badge = PullRequestBoardBadge.None
        )
    }

    @Test
    fun `placementOf - should show Approved only for the current user's approval`() {
        // GIVEN one row approved by the current user and one approved only by other reviewers
        val approvedByMe = boardRow(
            id = 1,
            state = PullRequestState.Open,
            approverUuids = setOf(CURRENT_USER),
            reviewers = listOf(reviewer(uuid = CURRENT_USER, status = ReviewerStatus.Approved))
        )
        val approvedByOthers = boardRow(
            id = 2,
            state = PullRequestState.Open,
            approverUuids = setOf("{other}"),
            reviewers = listOf(
                reviewer(uuid = "{a}", status = ReviewerStatus.Approved),
                reviewer(uuid = "{b}", status = ReviewerStatus.Approved)
            )
        )

        // WHEN both rows are classified
        val mine = PullRequestBoardClassifier.placementOf(row = approvedByMe)
        val others = PullRequestBoardClassifier.placementOf(row = approvedByOthers)

        // THEN the badge reflects only the current user's approval
        mine shouldBe PullRequestBoardPlacement(
            column = PullRequestBoardColumn.PendingReview,
            badge = PullRequestBoardBadge.Approved
        )
        others shouldBe PullRequestBoardPlacement(
            column = PullRequestBoardColumn.PendingReview,
            badge = PullRequestBoardBadge.None
        )
    }

    @Test
    fun `placementOf - should put an open row with no reviewers in Pending Review without a badge`() {
        // GIVEN an open row with no reviewers
        val row = boardRow(state = PullRequestState.Open, reviewers = emptyList())

        // WHEN the row is classified
        val placement = PullRequestBoardClassifier.placementOf(row = row)

        // THEN the fallback rule applies
        placement shouldBe PullRequestBoardPlacement(
            column = PullRequestBoardColumn.PendingReview,
            badge = PullRequestBoardBadge.None
        )
    }

    private fun reviewer(uuid: String = "{reviewer}", status: ReviewerStatus): PullRequestReviewer {
        return PullRequestReviewer(
            uuid = uuid,
            displayName = "Reviewer $uuid",
            avatarUrl = null,
            status = status
        )
    }

    private fun boardRow(
        id: Long = 1,
        state: PullRequestState = PullRequestState.Open,
        isDraft: Boolean = false,
        approverUuids: Set<String> = emptySet(),
        reviewers: List<PullRequestReviewer> = emptyList(),
        hasReviewerData: Boolean = true
    ): WorkspacePullRequestRow {
        return listEntry(
            id = id,
            source = PullRequestListingSource.ProjectOpen,
            state = state,
            isDraft = isDraft,
            approverUuids = approverUuids,
            reviewers = reviewers
        ).toWorkspaceRow(
            organizationUrl = null,
            currentUserUuid = CURRENT_USER
        ).copy(hasReviewerData = hasReviewerData)
    }

    private companion object {
        const val CURRENT_USER = "{5b10ac8d}"
    }
}