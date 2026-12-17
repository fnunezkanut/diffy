package com.github.fnunezkanut.bbcloud.ui.pullrequest.board

import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestState
import com.github.fnunezkanut.bbcloud.bitbucket.ReviewerStatus
import com.github.fnunezkanut.bbcloud.ui.otherprojects.WorkspacePullRequestRow

/** The column and badge assigned to one board card. */
data class PullRequestBoardPlacement(val column: PullRequestBoardColumn, val badge: PullRequestBoardBadge)

/**
 * Pure PR Kanban classification. Rules are evaluated in this order (first match wins):
 * 1. Merged or declined pull requests go to Resolved; Resolved holds only those states (approved open pull requests
 *    stay in Pending Review).
 * 2. A draft goes to Draft, even when a reviewer requested changes.
 * 3. A row without reviewer data goes to Pending Review with no badge because its approvals are unknown.
 * 4. Any ChangesRequested reviewer puts the card in Requires Changes, even when the current user approved it.
 * 5. The current user's own approval (from approverUuids and the current user uuid) shows the Approved badge in
 *    Pending Review; approvals by other reviewers only appear in the reviewer avatar stack.
 * 6. Everything else is Pending Review with no badge.
 *
 * Draft and Requires Changes cards have no badge because their columns already convey those states.
 */
object PullRequestBoardClassifier {
    fun placementOf(row: WorkspacePullRequestRow): PullRequestBoardPlacement {
        val summary = row.pullRequest.summary
        return when {
            summary.state == PullRequestState.Merged -> {
                PullRequestBoardPlacement(
                    column = PullRequestBoardColumn.Resolved,
                    badge = PullRequestBoardBadge.Merged
                )
            }
            summary.state == PullRequestState.Declined -> {
                PullRequestBoardPlacement(
                    column = PullRequestBoardColumn.Resolved,
                    badge = PullRequestBoardBadge.Declined
                )
            }
            summary.isDraft -> {
                PullRequestBoardPlacement(
                    column = PullRequestBoardColumn.Draft,
                    badge = PullRequestBoardBadge.None
                )
            }
            !row.hasReviewerData -> {
                PullRequestBoardPlacement(
                    column = PullRequestBoardColumn.PendingReview,
                    badge = PullRequestBoardBadge.None
                )
            }
            summary.reviewers.any { reviewer -> reviewer.status == ReviewerStatus.ChangesRequested } -> {
                PullRequestBoardPlacement(
                    column = PullRequestBoardColumn.RequiresChanges,
                    badge = PullRequestBoardBadge.None
                )
            }
            row.isApprovedByMe -> {
                PullRequestBoardPlacement(
                    column = PullRequestBoardColumn.PendingReview,
                    badge = PullRequestBoardBadge.Approved
                )
            }
            else -> {
                PullRequestBoardPlacement(
                    column = PullRequestBoardColumn.PendingReview,
                    badge = PullRequestBoardBadge.None
                )
            }
        }
    }
}