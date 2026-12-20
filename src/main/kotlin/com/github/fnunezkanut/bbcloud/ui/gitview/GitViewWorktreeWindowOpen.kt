package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.git.WorktreeEntry
import com.github.fnunezkanut.bbcloud.git.view.GitRefEntry

/**
 * True for an existing, non-bare work tree row that can be opened in another window: every linked work tree, including
 * this window's own (shown disabled), and the main checkout when this window is a linked work tree.
 */
internal fun worktreeWindowOpenOffered(node: LocalWorktreeNode): Boolean {
    if (node.isBare || node.location.isMissing) {
        return false
    }
    return !node.location.isMainWorktree || !node.isCurrent
}

/**
 * True when [ref] is the branch [node] has checked out. Branches that no work tree has checked out are listed under the
 * main node too, and are never offered. The main checkout is offered only when this window is a linked work tree.
 */
internal fun worktreeWindowOpenOfferedForBranch(node: LocalWorktreeNode, ref: GitRefEntry, worktrees: List<WorktreeEntry>): Boolean {
    if (!worktreeWindowOpenOffered(node = node)) {
        return false
    }
    val entry = worktrees.firstOrNull { candidate -> candidate.path == node.location.path } ?: return false
    return !entry.isBare && entry.branchName == ref.shortName
}

/**
 * False for this window's own work tree, while that window is already being opened, and while a detach or prune runs.
 */
internal fun worktreeWindowOpenEnabled(node: LocalWorktreeNode, state: GitViewUiState): Boolean {
    return !node.isCurrent &&
        node.location.path.toString() !in state.worktreeWindowOpeningPaths &&
        !state.worktreeDetachInProgress &&
        !state.pruneInProgress
}