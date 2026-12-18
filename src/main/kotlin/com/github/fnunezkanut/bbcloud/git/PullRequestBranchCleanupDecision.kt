package com.github.fnunezkanut.bbcloud.git

import com.github.fnunezkanut.bbcloud.review.WorktreePullRequestHeadMembership

/**
 * The pure decision of what may happen to a separate local pull request branch when its work tree is removed.
 *
 * `git branch -d` cannot make this decision: after a squash merge whose source branch was deleted on Bitbucket, it
 * refuses even when every commit is published. The decision therefore compares the commits that exist on no
 * remote-tracking ref ([localOnly]) with the commits Bitbucket lists for the pull request. A null [localOnly] or a
 * null commit list means "could not be read", and nothing is ever deleted in that state.
 */
object PullRequestBranchCleanupDecision {
    /** What to do with the branch. */
    sealed interface Decision {
        /** Every commit is published, so the branch can be force-deleted safely. */
        data object Delete : Decision

        /** [count] commit(s) exist only locally; the branch must be kept. */
        data class KeepUnpublished(val count: Int) : Decision

        /** The decision could not be verified; the branch must be kept. */
        data class KeepUnverified(val localOnlyCount: Int) : Decision
    }

    /**
     * Decides from [localOnly] (the output of `git rev-list <tip> --not --remotes`, null when the read failed) and
     * [pullRequestCommitHashes] (the commits Bitbucket lists for the pull request, null when it could not be loaded).
     */
    fun decide(localOnly: List<String>?, pullRequestCommitHashes: List<String>?): Decision {
        if (localOnly == null) {
            return Decision.KeepUnverified(localOnlyCount = 0)
        }
        if (localOnly.isEmpty()) {
            return Decision.Delete
        }
        if (pullRequestCommitHashes == null) {
            return Decision.KeepUnverified(localOnlyCount = localOnly.size)
        }
        val unpublished = localOnly.filterNot { hash ->
            WorktreePullRequestHeadMembership.isRevisionInList(
                headRevision = hash,
                pullRequestCommitHashes = pullRequestCommitHashes
            )
        }
        if (unpublished.isEmpty()) {
            return Decision.Delete
        }
        return Decision.KeepUnpublished(count = unpublished.size)
    }
}