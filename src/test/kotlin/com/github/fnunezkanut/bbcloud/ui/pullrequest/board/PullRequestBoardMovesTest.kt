package com.github.fnunezkanut.bbcloud.ui.pullrequest.board

import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestAction
import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestDetails
import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestState
import com.github.fnunezkanut.bbcloud.ui.otherprojects.WorkspacePullRequestRow
import com.github.fnunezkanut.bbcloud.ui.pullrequests.PullRequestListingSource
import com.github.fnunezkanut.bbcloud.ui.pullrequests.listEntry
import com.github.fnunezkanut.bbcloud.ui.pullrequests.toWorkspaceRow
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class PullRequestBoardMovesTest {
    @Test
    fun `boardMoveAction - should return the three allowed actions and reject every other pair`() {
        // GIVEN the allowed pairs and their expected actions
        val allowed = mapOf(
            (PullRequestBoardColumn.Draft to PullRequestBoardColumn.PendingReview) to PullRequestAction.MarkAsReady,
            (PullRequestBoardColumn.PendingReview to PullRequestBoardColumn.Draft) to PullRequestAction.MarkAsDraft,
            (PullRequestBoardColumn.RequiresChanges to PullRequestBoardColumn.Draft) to PullRequestAction.MarkAsDraft
        )

        // WHEN every ordered pair is evaluated
        val results = PullRequestBoardColumn.entries.flatMap { from ->
            PullRequestBoardColumn.entries.map { to ->
                Triple(from, to, boardMoveAction(from = from, to = to))
            }
        }

        // THEN only the three pairs have an action
        for ((from, to, action) in results) {
            action shouldBe allowed[from to to]
        }
    }

    @Test
    fun `validDropTarget - should match the allowed move for each source column`() {
        // GIVEN each source column
        val expected = mapOf(
            PullRequestBoardColumn.Draft to PullRequestBoardColumn.PendingReview,
            PullRequestBoardColumn.PendingReview to PullRequestBoardColumn.Draft,
            PullRequestBoardColumn.RequiresChanges to PullRequestBoardColumn.Draft,
            PullRequestBoardColumn.Resolved to null
        )

        // WHEN the valid target is requested
        val results = PullRequestBoardColumn.entries.associateWith { column ->
            validDropTarget(from = column)
        }

        // THEN resolved has none and the other columns have their one target
        results shouldBe expected
    }

    @Test
    fun `isDraggable - should allow only open cards in the three draggable columns without a pending move`() {
        // GIVEN cards in every column and state
        val draft = card(column = PullRequestBoardColumn.Draft)
        val pendingReview = card(column = PullRequestBoardColumn.PendingReview)
        val requiresChanges = card(column = PullRequestBoardColumn.RequiresChanges)
        val resolved = card(column = PullRequestBoardColumn.Resolved, state = PullRequestState.Merged)
        val pending = card(column = PullRequestBoardColumn.PendingReview, isMovePending = true)
        val closed = card(column = PullRequestBoardColumn.PendingReview, state = PullRequestState.Declined)

        // WHEN draggability is evaluated
        val results = listOf(draft, pendingReview, requiresChanges, resolved, pending, closed).map {
            isDraggable(card = it)
        }

        // THEN only open cards in the three columns with no pending move are draggable
        results shouldBe listOf(true, true, true, false, false, false)
    }

    @Test
    fun `boardMoveDecision - should fail when details are missing`() {
        // GIVEN no details from Bitbucket
        val details = null

        // WHEN the move is decided
        val decision = boardMoveDecision(details = details, action = PullRequestAction.MarkAsReady)

        // THEN no write is attempted
        decision shouldBe BoardMoveDecision.Failed
    }

    @Test
    fun `boardMoveDecision - should stop for closed or already matching pull requests`() {
        // GIVEN a merged pull request and an open pull request already in the target draft state
        val merged = details(state = PullRequestState.Merged, isDraft = false)
        val alreadyDraft = details(state = PullRequestState.Open, isDraft = true)
        val alreadyReady = details(state = PullRequestState.Open, isDraft = false)

        // WHEN each move is decided
        val closedDecision = boardMoveDecision(details = merged, action = PullRequestAction.MarkAsDraft)
        val draftDecision = boardMoveDecision(details = alreadyDraft, action = PullRequestAction.MarkAsDraft)
        val readyDecision = boardMoveDecision(details = alreadyReady, action = PullRequestAction.MarkAsReady)

        // THEN none of them writes
        closedDecision shouldBe BoardMoveDecision.NoLongerApplicable
        draftDecision shouldBe BoardMoveDecision.NoLongerApplicable
        readyDecision shouldBe BoardMoveDecision.NoLongerApplicable
    }

    @Test
    fun `boardMoveDecision - should proceed with the fresh summary`() {
        // GIVEN an open draft whose fresh title differs from the stale listing title
        val details = details(
            state = PullRequestState.Open,
            isDraft = true,
            title = "Fresh title"
        )

        // WHEN a Mark as ready move is decided
        val decision = boardMoveDecision(details = details, action = PullRequestAction.MarkAsReady)

        // THEN the fresh summary is carried into the write
        decision shouldBe BoardMoveDecision.Proceed(summary = details.summary)
        (decision as BoardMoveDecision.Proceed).summary.title shouldBe "Fresh title"
    }

    private fun details(state: PullRequestState, isDraft: Boolean, title: String = "Title"): PullRequestDetails {
        val entry = listEntry(
            id = 1,
            source = PullRequestListingSource.ProjectOpen,
            state = state,
            isDraft = isDraft
        )
        return PullRequestDetails(
            summary = entry.pullRequest.summary.copy(title = title),
            isApprovedByCurrentUser = false
        )
    }

    private fun card(column: PullRequestBoardColumn, state: PullRequestState = PullRequestState.Open, isMovePending: Boolean = false): PullRequestBoardCard {
        return PullRequestBoardCard(
            row = boardRow(state = state),
            badge = PullRequestBoardBadge.None,
            column = column,
            isMovePending = isMovePending
        )
    }

    private fun boardRow(state: PullRequestState): WorkspacePullRequestRow {
        return listEntry(
            id = 1,
            source = PullRequestListingSource.ProjectOpen,
            state = state
        ).toWorkspaceRow(organizationUrl = null, currentUserUuid = null)
    }
}