package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.git.view.BranchWorktreeState
import com.github.fnunezkanut.bbcloud.git.view.GitRefEntry
import com.github.fnunezkanut.bbcloud.git.view.WorktreeLocation

/** Why Visual Git asks for confirmation before checking out a local branch. */
enum class CheckoutWarningKind {
    /** The status read found staged, unstaged, conflicted or untracked work, or the last known status did. */
    UNCOMMITTED_CHANGES,

    /** The fresh status read failed and the last known status did not show any work. */
    STATUS_UNAVAILABLE
}

/** The outcome of clicking a local branch in the Visual Git sidebar. */
sealed interface BranchCheckoutDecision {
    /** The branch is not checked out in this worktree and no other worktree holds it. */
    data class Checkout(val branchName: String) : BranchCheckoutDecision

    /** The branch is already the current checkout of this worktree, including a forced double checkout. */
    data object AlreadyCheckedOutHere : BranchCheckoutDecision

    /** Git refuses to check the branch out here because another registered worktree holds it. */
    data class LockedByOtherWorktree(val branchName: String, val worktrees: List<WorktreeLocation>) : BranchCheckoutDecision
}

/**
 * Decides what a local branch click should do from the structural worktree state. A branch that is not in [states] is
 * free, which covers ordinary branches that no worktree has checked out. A branch that this worktree already has is a
 * no-op even when another worktree was forced to check it out as well.
 */
fun branchCheckoutDecision(ref: GitRefEntry, states: Map<String, BranchWorktreeState>): BranchCheckoutDecision {
    return when (val state = states[ref.shortName]) {
        is BranchWorktreeState.LockedByOtherWorktree -> {
            BranchCheckoutDecision.LockedByOtherWorktree(branchName = ref.shortName, worktrees = state.worktrees)
        }
        BranchWorktreeState.CheckedOutHereOnly,
        is BranchWorktreeState.CheckedOutHereAndElsewhere -> {
            BranchCheckoutDecision.AlreadyCheckedOutHere
        }
        BranchWorktreeState.NotCheckedOut,
        null -> {
            if (ref.isHead) BranchCheckoutDecision.AlreadyCheckedOutHere else BranchCheckoutDecision.Checkout(branchName = ref.shortName)
        }
    }
}