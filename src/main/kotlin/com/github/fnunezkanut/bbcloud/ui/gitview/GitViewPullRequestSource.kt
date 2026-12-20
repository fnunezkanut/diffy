package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestListResult
import com.github.fnunezkanut.bbcloud.cache.PullRequestCacheRefresh

/** The answer of [GitViewPullRequestSource.listPullRequests]. */
sealed interface GitViewPullRequestsResult {
    /** The plugin is not configured or has no working Bitbucket login; nothing was requested. */
    data object NotConfigured : GitViewPullRequestsResult

    /** The listing result of Bitbucket or the cache. */
    data class Listed(val result: PullRequestListResult) : GitViewPullRequestsResult
}

/** Supplies the open pull requests of the Pull Requests sidebar section and opens one in its own work tree window. */
interface GitViewPullRequestSource {
    /**
     * The recent pull requests of [workspace]/[repoSlug], or [GitViewPullRequestsResult.NotConfigured]. Called off the
     * EDT.
     */
    suspend fun listPullRequests(workspace: String, repoSlug: String, refresh: PullRequestCacheRefresh): GitViewPullRequestsResult

    /**
     * All open pull requests of [workspace]/[repoSlug], live and never cached, so the caller can find the ones whose
     * source is a branch. Called off the EDT.
     */
    suspend fun listOpenPullRequestsFromBranch(workspace: String, repoSlug: String, sourceBranch: String): GitViewPullRequestsResult

    /** Opens [prNumber] in its own PR work tree window, or focuses that window. Returns at once; the work runs in the background. */
    fun openPullRequest(workspace: String, repoSlug: String, prNumber: Long)

    /**
     * The repository's Bitbucket `mainbranch` name, or null when it is not configured, not signed in or the lookup
     * fails. Called off the EDT.
     */
    suspend fun loadMainBranchName(workspace: String, repoSlug: String): String?
}

/** No pull requests: used for repositories without a Bitbucket remote and as the default in tests. */
internal object NoGitViewPullRequests : GitViewPullRequestSource {
    override suspend fun listPullRequests(workspace: String, repoSlug: String, refresh: PullRequestCacheRefresh): GitViewPullRequestsResult {
        return GitViewPullRequestsResult.Listed(result = PullRequestListResult.Success(pullRequests = emptyList()))
    }

    override suspend fun listOpenPullRequestsFromBranch(workspace: String, repoSlug: String, sourceBranch: String): GitViewPullRequestsResult {
        return GitViewPullRequestsResult.Listed(result = PullRequestListResult.Success(pullRequests = emptyList()))
    }

    override fun openPullRequest(workspace: String, repoSlug: String, prNumber: Long) {
    }

    override suspend fun loadMainBranchName(workspace: String, repoSlug: String): String? {
        return null
    }
}