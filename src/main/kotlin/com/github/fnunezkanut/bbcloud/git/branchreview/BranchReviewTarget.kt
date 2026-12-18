package com.github.fnunezkanut.bbcloud.git.branchreview

import com.github.fnunezkanut.bbcloud.cache.CachedPullRequest

/** The pull request a Worktrees tab row opens, with the original-case repository coordinates. */
data class BranchReviewTarget(val workspace: String, val repoSlug: String, val prNumber: Long, val title: String)

/** Maps a cached entry to the target the Worktrees tab opens. */
fun CachedPullRequest.toBranchReviewTarget(): BranchReviewTarget {
    return BranchReviewTarget(
        workspace = workspace,
        repoSlug = repoSlug,
        prNumber = key.prNum,
        title = title
    )
}