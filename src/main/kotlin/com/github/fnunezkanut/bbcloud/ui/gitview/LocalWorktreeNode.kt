package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.git.WorktreeEntry
import com.github.fnunezkanut.bbcloud.git.view.BranchWorktreeIndicator
import com.github.fnunezkanut.bbcloud.git.view.GitRefEntry
import com.github.fnunezkanut.bbcloud.git.view.GitRefKind
import com.github.fnunezkanut.bbcloud.git.view.WorktreeLocation
import com.github.fnunezkanut.bbcloud.ui.components.shortenHomePath
import java.nio.file.Path
import kotlin.io.path.invariantSeparatorsPathString

/**
 * One worktree in the Local section of the sidebar with the local [branches] listed under it. [location] carries the
 * path, the pull request id and the missing and `git worktree lock` flags. [isCurrent] marks the worktree the project is
 * open in. [detachedHash] is set when the worktree has a detached HEAD. [branches] list the checked-out branch first.
 */
data class LocalWorktreeNode(
    val location: WorktreeLocation,
    val folderName: String,
    val isCurrent: Boolean,
    val isBare: Boolean,
    val detachedHash: String?,
    val branches: List<GitRefEntry>
)

/** The visible path of a worktree, relative to the user home when it is a whole-segment descendant of it. */
internal fun worktreeDisplayPath(path: Path, userHome: Path): String {
    return shortenHomePath(
        path = path.invariantSeparatorsPathString,
        userHome = userHome.invariantSeparatorsPathString
    )
}

private val BRANCH_NAME_ORDER = compareBy<GitRefEntry, String>(String.CASE_INSENSITIVE_ORDER) { ref -> ref.shortName }

/**
 * Groups the local branches of [refs] under the worktree that has each one checked out. The main worktree (the first
 * entry of [worktrees]) also holds every branch that no worktree has checked out. Without worktrees (not loaded yet) a
 * single node for [repositoryRoot] holds all branches. The nodes are ordered main worktree first, then the current
 * worktree when it is a linked one, then the rest by folder name. A non-blank [filter] keeps the branches whose name
 * contains it (ignoring case) and hides the nodes left empty.
 */
fun localWorktreeTree(refs: List<GitRefEntry>, worktrees: List<WorktreeEntry>, repositoryRoot: Path, filter: String): List<LocalWorktreeNode> {
    val localRefs = refs.filter { ref -> ref.kind == GitRefKind.LOCAL }
    val entries = worktrees.ifEmpty { listOf(rootEntry(root = repositoryRoot)) }
    val currentPath = BranchWorktreeIndicator.comparablePath(path = repositoryRoot)
    val checkedOut = entries.mapNotNull { entry -> entry.branchName.takeUnless { entry.isBare } }.toSet()
    val unassigned = localRefs.filter { ref -> ref.shortName !in checkedOut }
    val nodes = entries.mapIndexed { index, entry ->
        val own = localRefs.filter { ref -> ref.shortName == entry.branchName && !entry.isBare }
        val extra = if (index == 0) unassigned else emptyList()
        LocalWorktreeNode(
            location = BranchWorktreeIndicator.location(entry = entry, isMain = index == 0),
            folderName = entry.path.fileName?.toString() ?: entry.path.toString(),
            isCurrent = BranchWorktreeIndicator.comparablePath(path = entry.path) == currentPath,
            isBare = entry.isBare,
            detachedHash = entry.head.takeIf { entry.isDetached && !entry.isBare },
            branches = own + extra.sortedWith(BRANCH_NAME_ORDER)
        )
    }
    return ordered(nodes = applyFilter(nodes = nodes, filter = filter.trim()))
}

private fun rootEntry(root: Path): WorktreeEntry {
    return WorktreeEntry(
        path = root,
        head = null,
        branchName = null,
        isBare = false,
        isDetached = false,
        isLocked = false,
        lockReason = null,
        isPrunable = false
    )
}

private fun applyFilter(nodes: List<LocalWorktreeNode>, filter: String): List<LocalWorktreeNode> {
    if (filter.isEmpty()) {
        return nodes
    }
    return nodes
        .map { node ->
            node.copy(
                branches = node.branches.filter { ref -> ref.shortName.contains(filter, ignoreCase = true) },
                detachedHash = null
            )
        }
        .filter { node -> node.branches.isNotEmpty() }
}

private fun ordered(nodes: List<LocalWorktreeNode>): List<LocalWorktreeNode> {
    val main = nodes.filter { node -> node.location.isMainWorktree }
    val rest = nodes.filterNot { node -> node.location.isMainWorktree }
    val byFolder = compareBy<LocalWorktreeNode, String>(String.CASE_INSENSITIVE_ORDER) { node -> node.folderName }
        .thenBy { node -> node.location.path.toString() }
    val (current, others) = rest.partition { node -> node.isCurrent }
    return main + current + others.sortedWith(byFolder)
}