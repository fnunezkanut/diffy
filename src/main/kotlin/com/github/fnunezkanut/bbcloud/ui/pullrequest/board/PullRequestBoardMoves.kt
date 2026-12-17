package com.github.fnunezkanut.bbcloud.ui.pullrequest.board

import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestAction
import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestDetails
import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestState
import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestSummary

/** The pure decision after the fresh details read for a board draft move. */
internal sealed interface BoardMoveDecision {
    data class Proceed(val summary: PullRequestSummary) : BoardMoveDecision

    data object NoLongerApplicable : BoardMoveDecision

    data object Failed : BoardMoveDecision
}

/**
 * Decides whether a board move still applies. Missing details fail; a closed pull request or one already in the target
 * draft state needs no write. The fresh summary is carried so the write cannot use a stale title.
 */
internal fun boardMoveDecision(details: PullRequestDetails?, action: PullRequestAction): BoardMoveDecision {
    if (details == null) {
        return BoardMoveDecision.Failed
    }
    val summary = details.summary
    if (summary.state != PullRequestState.Open) {
        return BoardMoveDecision.NoLongerApplicable
    }
    val targetIsDraft = action == PullRequestAction.MarkAsDraft
    if (summary.isDraft == targetIsDraft) {
        return BoardMoveDecision.NoLongerApplicable
    }
    return BoardMoveDecision.Proceed(summary = summary)
}

/** The Bitbucket action a drop from [from] to [to] performs, or null when the drop is not allowed. */
internal fun boardMoveAction(from: PullRequestBoardColumn, to: PullRequestBoardColumn): PullRequestAction? {
    return when (from) {
        PullRequestBoardColumn.Draft -> {
            when (to) {
                PullRequestBoardColumn.PendingReview -> PullRequestAction.MarkAsReady
                else -> null
            }
        }
        PullRequestBoardColumn.PendingReview -> {
            when (to) {
                PullRequestBoardColumn.Draft -> PullRequestAction.MarkAsDraft
                else -> null
            }
        }
        PullRequestBoardColumn.RequiresChanges -> {
            when (to) {
                PullRequestBoardColumn.Draft -> PullRequestAction.MarkAsDraft
                else -> null
            }
        }
        PullRequestBoardColumn.Resolved -> {
            null
        }
    }
}

/** Whether [card] can be dragged: open cards in the three open columns, with no move already in flight. */
internal fun isDraggable(card: PullRequestBoardCard): Boolean {
    if (card.isMovePending || card.row.state != PullRequestState.Open) {
        return false
    }
    return card.column == PullRequestBoardColumn.Draft ||
        card.column == PullRequestBoardColumn.PendingReview ||
        card.column == PullRequestBoardColumn.RequiresChanges
}

/** The only valid drop target of [from], or null when that column has no drag move. */
internal fun validDropTarget(from: PullRequestBoardColumn): PullRequestBoardColumn? {
    return when (from) {
        PullRequestBoardColumn.Draft -> PullRequestBoardColumn.PendingReview
        PullRequestBoardColumn.PendingReview -> PullRequestBoardColumn.Draft
        PullRequestBoardColumn.RequiresChanges -> PullRequestBoardColumn.Draft
        PullRequestBoardColumn.Resolved -> null
    }
}