package com.github.fnunezkanut.bbcloud.git.view

import com.github.fnunezkanut.bbcloud.git.WorktreeEntry
import com.github.fnunezkanut.bbcloud.project.PullRequestWorktreeLayout
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

/**
 * Where a branch is checked out. [pullRequestId] is set when the folder is a Diffy PR work tree (`<slug>--pr-<n>`).
 * [isMissing] means the folder no longer exists (`prunable`): git still refuses to check the branch out elsewhere until
 * `git worktree prune` runs. [isGitLocked] is the `git worktree lock` flag.
 */
data class WorktreeLocation(val path: Path, val isMainWorktree: Boolean, val pullRequestId: Long?, val isMissing: Boolean, val isGitLocked: Boolean)

/** Whether a local branch is checked out in a worktree, seen from the worktree the project is open in. */
sealed interface BranchWorktreeState {
    /** No worktree has the branch checked out, so it can be checked out here. */
    data object NotCheckedOut : BranchWorktreeState

    /** The current branch of this worktree, and no other worktree has it. */
    data object CheckedOutHereOnly : BranchWorktreeState

    /** Another worktree has the branch checked out, so git refuses to check it out here. */
    data class LockedByOtherWorktree(val worktrees: List<WorktreeLocation>) : BranchWorktreeState

    /** The current branch of this worktree that another worktree also has (after `git worktree add --force`). */
    data class CheckedOutHereAndElsewhere(val others: List<WorktreeLocation>) : BranchWorktreeState
}

/**
 * The worktree facts the view shows about the project itself. [worktreePath] and [isGitLocked] describe this window's
 * linked work tree; they are null / false when the window is the main work tree.
 */
data class CurrentWorktreeInfo(
    val isLinkedWorktree: Boolean,
    val mainWorktreePath: Path?,
    val pullRequestId: Long?,
    val worktreePath: Path? = null,
    val isGitLocked: Boolean = false
)

/** Pure mapping from `git worktree list` entries to per-branch [BranchWorktreeState]s. */
object BranchWorktreeIndicator {
    /** Branches without an entry in the result are [BranchWorktreeState.NotCheckedOut]. */
    fun branchWorktreeStates(currentWorktreeRoot: Path, worktrees: List<WorktreeEntry>): Map<String, BranchWorktreeState> {
        val current = comparablePath(path = currentWorktreeRoot)
        val byBranch = worktrees
            .withIndex()
            .filter { (_, entry) -> entry.branchName != null && !entry.isBare }
            .groupBy { (_, entry) -> entry.branchName.orEmpty() }
        return byBranch.mapValues { (_, indexed) ->
            val (here, elsewhere) = indexed.partition { (_, entry) -> comparablePath(path = entry.path) == current }
            val others = elsewhere.map { (index, entry) -> location(entry = entry, isMain = index == 0) }
            when {
                here.isEmpty() -> BranchWorktreeState.LockedByOtherWorktree(worktrees = others)
                others.isEmpty() -> BranchWorktreeState.CheckedOutHereOnly
                else -> BranchWorktreeState.CheckedOutHereAndElsewhere(others = others)
            }
        }
    }

    fun currentWorktreeInfo(currentWorktreeRoot: Path, worktrees: List<WorktreeEntry>): CurrentWorktreeInfo {
        val main = worktrees.firstOrNull()
        val current = comparablePath(path = currentWorktreeRoot)
        val currentEntry = worktrees.firstOrNull { entry -> comparablePath(path = entry.path) == current }
        val isLinked = main != null && comparablePath(path = main.path) != current && currentEntry != null
        return CurrentWorktreeInfo(
            isLinkedWorktree = isLinked,
            mainWorktreePath = if (isLinked) main.path else null,
            pullRequestId = pullRequestIdOf(path = currentWorktreeRoot),
            worktreePath = if (isLinked) currentEntry.path else null,
            isGitLocked = isLinked && currentEntry.isLocked
        )
    }

    fun location(entry: WorktreeEntry, isMain: Boolean): WorktreeLocation {
        return WorktreeLocation(
            path = entry.path,
            isMainWorktree = isMain,
            pullRequestId = pullRequestIdOf(path = entry.path),
            isMissing = entry.isPrunable,
            isGitLocked = entry.isLocked
        )
    }

    private fun pullRequestIdOf(path: Path): Long? {
        val folderName = path.fileName?.toString() ?: return null
        return PullRequestWorktreeLayout.prNumberFromWorktreeFolderName(folderName)
    }

    /**
     * Resolves symbolic links when the folder exists (macOS reports `/var/...` and `/private/var/...` for the same
     * folder), and falls back to the normalized absolute path otherwise.
     */
    internal fun comparablePath(path: Path): Path {
        val normalized = path.toAbsolutePath().normalize()
        return try {
            if (Files.exists(normalized)) normalized.toRealPath() else normalized
        } catch (_: IOException) {
            normalized
        }
    }
}