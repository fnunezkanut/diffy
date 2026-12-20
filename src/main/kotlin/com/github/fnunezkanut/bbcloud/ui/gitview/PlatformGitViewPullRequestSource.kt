package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.bitbucket.DiffyOpenPullRequestService
import com.github.fnunezkanut.bbcloud.cache.PullRequestCacheRefresh
import com.github.fnunezkanut.bbcloud.config.DiffyConfigurationService
import com.github.fnunezkanut.bbcloud.ui.worktree.PullRequestWorktreeOpener
import com.intellij.openapi.diagnostic.logger

/**
 * The production [GitViewPullRequestSource]. The listing is one page of 50 pull requests of every state, so an open pull
 * request that has not been updated for a long time can be missing in a busy repository.
 */
internal class PlatformGitViewPullRequestSource(
    private val configurationService: () -> DiffyConfigurationService,
    private val openPullRequestService: () -> DiffyOpenPullRequestService,
    private val worktreeOpener: () -> PullRequestWorktreeOpener = { PullRequestWorktreeOpener.getInstance() }
) : GitViewPullRequestSource {
    override suspend fun listPullRequests(workspace: String, repoSlug: String, refresh: PullRequestCacheRefresh): GitViewPullRequestsResult {
        if (!configurationService().isConfigured()) {
            return GitViewPullRequestsResult.NotConfigured
        }
        val result = openPullRequestService().listRecentPullRequestsForRepository(
            workspace = workspace,
            repoSlug = repoSlug,
            refresh = refresh
        )
        return GitViewPullRequestsResult.Listed(result = result)
    }

    override suspend fun listOpenPullRequestsFromBranch(workspace: String, repoSlug: String, sourceBranch: String): GitViewPullRequestsResult {
        if (!configurationService().isConfigured()) {
            return GitViewPullRequestsResult.NotConfigured
        }
        val result = openPullRequestService().listAllOpenPullRequestsForRepository(
            workspace = workspace,
            repoSlug = repoSlug
        )
        return GitViewPullRequestsResult.Listed(result = result)
    }

    override fun openPullRequest(workspace: String, repoSlug: String, prNumber: Long) {
        worktreeOpener().openInBackground(workspace = workspace, repoSlug = repoSlug, prNumber = prNumber)
    }

    override suspend fun loadMainBranchName(workspace: String, repoSlug: String): String? {
        if (!configurationService().isConfigured()) {
            LOG.info("Visual Git compare with main: Bitbucket is not configured, using the local heuristic")
            return null
        }
        return openPullRequestService().mainBranchNameFor(workspace = workspace, repoSlug = repoSlug)
            ?.trim()
            ?.takeIf { name -> name.isNotEmpty() }
    }

    companion object {
        private val LOG = logger<PlatformGitViewPullRequestSource>()
    }
}