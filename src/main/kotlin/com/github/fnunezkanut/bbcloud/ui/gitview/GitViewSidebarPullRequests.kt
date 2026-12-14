package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestState
import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestSummary
import com.github.fnunezkanut.bbcloud.git.view.CurrentWorktreeInfo
import kotlin.time.Instant

/** One open pull request of the Pull Requests sidebar section. */
data class SidebarPullRequest(val id: Long, val title: String, val updatedOn: Instant, val isDraft: Boolean, val webUrl: String)

/** What the Pull Requests sidebar section shows. */
sealed interface SidebarPullRequestsState {
    /** No Bitbucket remote; the section is not drawn. */
    data object Hidden : SidebarPullRequestsState

    /** Bitbucket repository, the section was never expanded, nothing requested yet. */
    data object NotLoaded : SidebarPullRequestsState

    /** The first load runs and there is nothing to show yet. */
    data object Loading : SidebarPullRequestsState

    /** The plugin is not configured or has no working Bitbucket login; the section shows the sign-in link row. */
    data object NotConfigured : SidebarPullRequestsState

    /**
     * The open pull requests, newest updated first. [isStale] is true when the result came from a stale cache fallback,
     * or when a later load failed and the previous list is kept.
     */
    data class Loaded(val pullRequests: List<SidebarPullRequest>, val isStale: Boolean = false) : SidebarPullRequestsState

    /** The request failed and there is no cached listing. */
    data object Failed : SidebarPullRequestsState
}

/** Keeps the open pull requests, newest updated first, with a deterministic order for equal timestamps. */
fun openSidebarPullRequests(summaries: List<PullRequestSummary>): List<SidebarPullRequest> {
    return summaries
        .filter { summary -> summary.state == PullRequestState.Open }
        .sortedWith(compareByDescending<PullRequestSummary> { summary -> summary.updatedOn }.thenByDescending { summary -> summary.id })
        .map { summary ->
            SidebarPullRequest(
                id = summary.id,
                title = summary.title,
                updatedOn = summary.updatedOn,
                isDraft = summary.isDraft,
                webUrl = summary.webUrl
            )
        }
}

/** The row and tooltip label: `#<prNum> <prTitle>`, or only `#<prNum>` when the title is blank. */
fun sidebarPullRequestLabel(pullRequest: SidebarPullRequest): String {
    val title = pullRequest.title.trim()
    return if (title.isEmpty()) "#${pullRequest.id}" else "#${pullRequest.id} $title"
}

/** True when [pullRequest] is the one whose PR work tree the IDE window is open in. */
fun isCurrentWorktreePullRequest(pullRequest: SidebarPullRequest, currentWorktree: CurrentWorktreeInfo?): Boolean {
    return currentWorktree?.pullRequestId == pullRequest.id
}