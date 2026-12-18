package com.github.fnunezkanut.bbcloud.project

import com.github.fnunezkanut.bbcloud.ui.worktree.PullRequestWorktreeRemovalCheck

/** The safe action to take for a discovered pull-request worktree after checking its pull-request state. */
enum class WorktreePruneAction {
    Remove,
    Keep,
    Skip
}

/** What to do with the local branch of a pruned pull request work tree. */
enum class PruneBranchAction {
    /** The branch is this PR's `diffy/pr<N>` alias, and the user allowed deleting local-only commits. */
    DELETE_WITH_FORCE,

    /** The branch is this PR's alias with local-only commits, and the user chose to keep it; use the safe cleaner. */
    CONSERVATIVE_CLEANUP,

    /** No separate alias branch is checked out, so there is nothing to delete. */
    NONE
}

/** Maps pull-request state-check outcomes to safe worktree pruning decisions. */
object WorktreePruneDecision {
    /**
     * Selects the safe action for a worktree based on its pull-request check result. A failed check always skips
     * removal so transient network or authentication failures can never delete a worktree whose pull request may still
     * be open.
     */
    fun actionFor(result: PullRequestOpenCheckResult): WorktreePruneAction {
        return when (result) {
            is PullRequestOpenCheckResult.StillOpen -> WorktreePruneAction.Keep
            is PullRequestOpenCheckResult.NotOpen -> WorktreePruneAction.Remove
            PullRequestOpenCheckResult.NotFound -> WorktreePruneAction.Remove
            is PullRequestOpenCheckResult.Failed -> WorktreePruneAction.Skip
        }
    }
}

/**
 * The branch action of one pruned work tree. A non-alias or detached branch is never touched. An alias with
 * local-only commits is deleted only when [deleteUnpublished] is true (the user chose Delete Branches, or there was no
 * such branch in the batch); otherwise the conservative cleaner decides.
 */
internal fun pruneBranchAction(check: PullRequestWorktreeRemovalCheck, deleteUnpublished: Boolean): PruneBranchAction {
    if (check.aliasBranch == null) {
        return PruneBranchAction.NONE
    }
    if (check.unpublishedCommitCount > 0 && !deleteUnpublished) {
        return PruneBranchAction.CONSERVATIVE_CLEANUP
    }
    return PruneBranchAction.DELETE_WITH_FORCE
}