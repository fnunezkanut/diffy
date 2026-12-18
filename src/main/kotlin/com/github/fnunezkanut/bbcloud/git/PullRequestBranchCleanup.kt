package com.github.fnunezkanut.bbcloud.git

/** The result of cleaning up the separate local branch of a pull request after its work tree was removed. */
sealed interface PullRequestBranchCleanup {
    /** The branch is not the separate local branch of this pull request (for example the user's legacy branch). */
    data object NotAlias : PullRequestBranchCleanup

    /** The branch no longer exists. */
    data object AlreadyGone : PullRequestBranchCleanup

    /** The branch is checked out in a work tree, so git would refuse to delete it. */
    data object CheckedOutElsewhere : PullRequestBranchCleanup

    /** The branch was deleted. */
    data class Deleted(val branchName: String) : PullRequestBranchCleanup

    /** The branch was kept: [count] commit(s) exist only on this computer. */
    data class KeptUnpublished(val branchName: String, val count: Int) : PullRequestBranchCleanup

    /** The branch was kept because Bitbucket could not confirm its commits; [localOnlyCount] commit(s) are local-only. */
    data class KeptUnverified(val branchName: String, val localOnlyCount: Int) : PullRequestBranchCleanup

    /** The branch could not be deleted. */
    data class Failed(val branchName: String, val output: String) : PullRequestBranchCleanup
}