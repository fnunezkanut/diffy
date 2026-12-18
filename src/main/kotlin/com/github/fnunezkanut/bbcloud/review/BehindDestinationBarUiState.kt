package com.github.fnunezkanut.bbcloud.review

import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.bitbucket.ItemCount
import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestState

/**
 * What the yellow "pull request is behind its destination branch" bar shows.
 *
 * @param pullRequestId the pull request the count belongs to.
 * @param message the sentence, for example: This pull request is 2 commits behind "main".
 * @param tooltip the longer explanation shown on hover over the message.
 * @param sourceBranch the source branch of the pull request.
 * @param destinationBranch the destination branch of the pull request.
 */
data class BehindDestinationBarUiState(
    val pullRequestId: Long,
    val message: String,
    val tooltip: String,
    val sourceBranch: String,
    val destinationBranch: String
)

/**
 * Builds the state of the yellow bar, or null when nothing is shown: the pull request is not open, the number of
 * commits behind is unknown, or the pull request is up to date with its destination branch.
 */
internal fun behindDestinationBarStateOf(
    pullRequestId: Long,
    state: PullRequestState,
    commitsBehind: ItemCount?,
    sourceBranch: String,
    destinationBranch: String
): BehindDestinationBarUiState? {
    if (state != PullRequestState.Open || commitsBehind == null || commitsBehind.value == 0) {
        return null
    }
    val countText = if (commitsBehind.isTruncated) {
        DiffyBundle.message("main.branch.count.truncated", commitsBehind.value)
    } else {
        commitsBehind.value.toString()
    }
    return BehindDestinationBarUiState(
        pullRequestId = pullRequestId,
        message = DiffyBundle.message("main.branch.overview.behind", countText, commitsBehind.value, destinationBranch),
        tooltip = DiffyBundle.message("worktree.behindDestinationBar.tooltip", destinationBranch, sourceBranch),
        sourceBranch = sourceBranch,
        destinationBranch = destinationBranch
    )
}

/** What the end of the yellow bar shows. */
enum class RebaseLinkMode {
    /** Nothing: the link is not allowed. */
    Hidden,

    /** The clickable "Rebase onto latest with AI" link. */
    Link,

    /** The plain text "Rebase currently in progress" while git reports that a rebase is running. */
    InProgress,

    /**
     * The plain text "Rebase currently in progress": the work tree branch has the latest destination commits but is
     * not pushed yet.
     */
    AwaitingPush,

    /**
     * The plain text "Rebase currently in progress": the branch was pushed and Bitbucket has not counted the commits
     * again yet.
     */
    AwaitingBitbucket
}

/**
 * What takes the place of the "Rebase onto latest with AI" link.
 *
 * A known [RebaseProgress] replaces the link with a non-clickable text, even when the red "local branches are behind
 * Bitbucket" bar is visible or the Air plugin is missing: the text only informs, so the force push that the link could
 * cause is not offered. Otherwise the link is shown only when Air is available and the red bar is hidden, because a
 * force push would then discard commits the local branch lacks. While "Sync now" runs or waits for Bitbucket, the
 * whole slot is hidden so a merge does not say "Rebase currently in progress".
 */
internal fun rebaseLinkModeOf(isAirAvailable: Boolean, isRedBarVisible: Boolean, rebaseProgress: RebaseProgress, isSyncActive: Boolean): RebaseLinkMode {
    return when {
        isSyncActive -> RebaseLinkMode.Hidden
        rebaseProgress == RebaseProgress.Rebasing -> RebaseLinkMode.InProgress
        rebaseProgress == RebaseProgress.AwaitingPush -> RebaseLinkMode.AwaitingPush
        rebaseProgress == RebaseProgress.AwaitingBitbucket -> RebaseLinkMode.AwaitingBitbucket
        !isAirAvailable || isRedBarVisible -> RebaseLinkMode.Hidden
        else -> RebaseLinkMode.Link
    }
}