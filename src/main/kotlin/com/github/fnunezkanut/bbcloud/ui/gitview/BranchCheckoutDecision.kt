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

/** The sidebar control that requested a local branch checkout, for logging. */
enum class LocalBranchCheckoutTrigger {
    /** A double click on the local branch row. */
    DOUBLE_CLICK,

    /** Checkout in the local branch context menu. */
    CONTEXT_MENU,

    /** Checkout in a remote branch context menu that resolved to an existing local branch. */
    REMOTE_BRANCH_MENU
}

/**
 * The outcome of a local branch checkout request in the Visual Git sidebar (a double click or Checkout in the context
 * menu).
 */
sealed interface BranchCheckoutDecision {
    /** The branch is not checked out in this worktree and no other worktree holds it. */
    data class Checkout(val branchName: String) : BranchCheckoutDecision

    /** The branch is already the current checkout of this worktree, including a forced double checkout. */
    data object AlreadyCheckedOutHere : BranchCheckoutDecision

    /** Git refuses to check the branch out here because another registered worktree holds it. */
    data class LockedByOtherWorktree(val branchName: String, val worktrees: List<WorktreeLocation>) : BranchCheckoutDecision
}

/**
 * Decides what a local branch checkout request should do from the structural worktree state. A branch that is not in
 * [states] is free, which covers ordinary branches that no worktree has checked out. A branch that this worktree
 * already has is a no-op even when another worktree was forced to check it out as well.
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

/**
 * True while a merge, rebase, cherry-pick or revert is in progress, when Visual Git does not start a local branch
 * checkout. The remote branch Checkout that creates a new local branch is not covered.
 */
internal fun localBranchCheckoutBlockedByOperation(state: GitViewUiState): Boolean {
    return state.operationState != GitOperationState.NONE
}

/**
 * Whether the Checkout entry of a local branch context menu is enabled: not for the branch this worktree already has
 * checked out, not while a checkout or a work tree detach runs, and not while a merge, rebase, cherry-pick or revert
 * is in progress. A branch another worktree holds stays enabled so that choosing it explains the lock.
 */
internal fun localBranchCheckoutEnabled(ref: GitRefEntry, state: GitViewUiState): Boolean {
    if (state.branchCheckoutInProgress || state.worktreeDetachInProgress || state.branchRenameInProgress) {
        return false
    }
    if (localBranchCheckoutBlockedByOperation(state = state)) {
        return false
    }
    return branchCheckoutDecision(ref = ref, states = state.branchWorktreeStates) !is BranchCheckoutDecision.AlreadyCheckedOutHere
}