package com.github.fnunezkanut.bbcloud.git.branchreview

import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestState
import com.github.fnunezkanut.bbcloud.cache.CachedPullRequest
import com.github.fnunezkanut.bbcloud.git.PrWorktreeBranchNaming

/**
 * Matches the local branches the Git Worktrees tab shows to open pull requests.
 *
 * This is display only. It must never be used for safety decisions: the open flow re-checks the pull request live
 * before it touches a work tree (ARCHITECTURE.md).
 */
object BranchPullRequestMatcher {
    /**
     * Returns one open pull request per matched branch. A branch matches the pull request source name or this pull
     * request's Diffy alias (`diffy/pr<N>...`). When several open pull requests match one branch, the most recently
     * updated one wins, with the higher pull request number breaking ties.
     */
    fun match(branchNames: Set<String>, openPullRequests: List<CachedPullRequest>): Map<String, CachedPullRequest> {
        if (branchNames.isEmpty() || openPullRequests.isEmpty()) {
            return emptyMap()
        }
        val open = openPullRequests.filter { pullRequest -> pullRequest.state == PullRequestState.Open }
        if (open.isEmpty()) {
            return emptyMap()
        }

        val matches = mutableMapOf<String, CachedPullRequest>()
        for (branchName in branchNames) {
            val best = open
                .filter { pullRequest ->
                    branchName == pullRequest.sourceBranch ||
                        PrWorktreeBranchNaming.isAliasFor(
                            prNumber = pullRequest.key.prNum,
                            branchName = branchName
                        )
                }
                .maxWithOrNull(
                    compareBy<CachedPullRequest> { pullRequest -> pullRequest.updatedOn }
                        .thenBy { pullRequest -> pullRequest.key.prNum }
                )
            if (best != null) {
                matches[branchName] = best
            }
        }
        return matches
    }
}