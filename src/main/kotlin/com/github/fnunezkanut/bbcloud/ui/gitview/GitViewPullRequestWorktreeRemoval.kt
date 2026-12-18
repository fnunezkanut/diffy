package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.git.PrWorktreeBranchNaming
import com.github.fnunezkanut.bbcloud.git.view.GitRefEntry
import java.nio.file.Path

/** True for a linked, non-bare PR work tree row; missing (prunable) rows are included. */
internal fun pullRequestWorktreeRemovalOffered(node: LocalWorktreeNode): Boolean {
    return node.location.pullRequestId != null && !node.location.isMainWorktree && !node.isBare
}

/**
 * True for the `diffy/pr<N>` branch row that the PR work tree of [node] has checked out. Linked work tree nodes hold
 * only their own checked-out branch, so the first branch is that branch; the main node also holds unassigned branches
 * but is never offered removal.
 */
internal fun pullRequestWorktreeRemovalOfferedForBranch(node: LocalWorktreeNode, ref: GitRefEntry): Boolean {
    val prNumber = node.location.pullRequestId ?: return false
    return pullRequestWorktreeRemovalOffered(node = node) &&
        node.branches.firstOrNull()?.fullName == ref.fullName &&
        PrWorktreeBranchNaming.isAliasFor(prNumber = prNumber, branchName = ref.shortName)
}

/** False while another sidebar operation writes to the work tree, branch or repository. */
internal fun pullRequestWorktreeRemovalEnabled(state: GitViewUiState): Boolean {
    return !state.pruneInProgress &&
        !state.worktreeAttachInProgress &&
        !state.worktreeDetachInProgress &&
        !state.branchDeletionInProgress &&
        !state.branchRenameInProgress &&
        !state.branchCheckoutInProgress
}

/** The main checkout to run git from when removing a linked work tree of this window's repository. */
internal fun removalSourceCheckoutRoot(state: GitViewUiState, repositoryRoot: Path): Path {
    return state.currentWorktree?.mainWorktreePath
        ?: state.worktrees.firstOrNull { entry -> !entry.isBare }?.path
        ?: repositoryRoot
}