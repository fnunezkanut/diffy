package com.github.fnunezkanut.bbcloud.ui.pullrequest.board

import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestAction
import com.github.fnunezkanut.bbcloud.bitbucket.ReviewingPullRequest

/** The side effects the PR Kanban board delegates to the tool window and Bitbucket services. */
interface PullRequestBoardActions {
    fun openTitle(pullRequest: ReviewingPullRequest)

    fun openRepository(pullRequest: ReviewingPullRequest)

    fun refresh()

    /** Reloads the listing with IfStale after a draft change; the cache entry was already patched. */
    fun reloadAfterMove()

    fun createPullRequest()

    fun goToSettings()

    /** Runs the draft change on Bitbucket. Called off the EDT. */
    suspend fun changeDraftState(pullRequest: ReviewingPullRequest, action: PullRequestAction): BoardMoveResult

    /** Shows the failure balloon in the project. */
    fun notifyMoveFailed(pullRequest: ReviewingPullRequest, action: PullRequestAction, message: String?)
}

/** The outcome of the details read and draft write for one card move. */
sealed interface BoardMoveResult {
    data object Success : BoardMoveResult

    data object NoLongerApplicable : BoardMoveResult

    data class Failed(val message: String?) : BoardMoveResult
}