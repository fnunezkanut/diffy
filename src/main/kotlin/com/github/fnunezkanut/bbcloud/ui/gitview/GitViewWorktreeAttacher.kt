package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.git.BranchWorktreeAddResult
import com.github.fnunezkanut.bbcloud.git.StashOutcome
import com.github.fnunezkanut.bbcloud.git.WorktreeRemovalResult
import java.nio.file.Path

/** The failure text [PlatformGitViewWorktreeAttacher] returns when an open work tree window cannot be closed. */
const val WORKTREE_WINDOW_CLOSE_FAILED = "the work tree window could not be closed"

/** Creates branch work trees and opens their windows for the Visual Git view model; the platform part of Attach to Work Tree. */
interface GitViewWorktreeAttacher {
    /** The root that holds all work trees (`<projectsDirectory>/.worktrees`), or null when no projects directory is set. */
    fun workTreeDirectory(): Path?

    /** Whether [path] can be moved to the Trash. Blocks on file system calls, so it runs off the EDT. */
    suspend fun canMoveToTrash(path: Path): Boolean

    /** Adds the work tree described by [request]. Never fetches and never forces. */
    suspend fun addWorktree(request: AttachWorktreeRequest): BranchWorktreeAddResult

    /**
     * Opens or focuses the window of [worktreePath] and its `visual.git` tab. Returns false when the IDE could not
     * open the project.
     */
    suspend fun openWorktreeWindow(displayName: String, worktreePath: Path): Boolean

    /** Saves the tracked and untracked changes of [worktreePath] under [message] before it is removed. */
    suspend fun stashWorktreeChanges(worktreePath: Path, message: String): StashOutcome

    /** Clears the `git worktree lock` flag of [worktreePath] so it can be removed or pruned. */
    suspend fun unlockWorktree(sourceCheckoutRoot: Path, worktreePath: Path): WorktreeRemovalResult

    /**
     * Closes the window open on [worktreePath], if any, then removes that work tree without forcing and prunes. The
     * branch is kept. [closeWindow] marks the window of the Visual Git view that started the detach.
     */
    suspend fun removeBranchWorktree(sourceCheckoutRoot: Path, worktreePath: Path, workTreeDirectory: Path, closeWindow: Boolean): WorktreeRemovalResult
}

/** The attacher of a view model that cannot attach: no projects directory and every operation fails. */
internal object NoGitViewWorktreeAttacher : GitViewWorktreeAttacher {
    override fun workTreeDirectory(): Path? {
        return null
    }

    override suspend fun canMoveToTrash(path: Path): Boolean {
        return false
    }

    override suspend fun addWorktree(request: AttachWorktreeRequest): BranchWorktreeAddResult {
        return BranchWorktreeAddResult.Failed(output = "")
    }

    override suspend fun openWorktreeWindow(displayName: String, worktreePath: Path): Boolean {
        return false
    }

    override suspend fun stashWorktreeChanges(worktreePath: Path, message: String): StashOutcome {
        return StashOutcome.Failed(output = "")
    }

    override suspend fun unlockWorktree(sourceCheckoutRoot: Path, worktreePath: Path): WorktreeRemovalResult {
        return WorktreeRemovalResult.Failed(output = "")
    }

    override suspend fun removeBranchWorktree(
        sourceCheckoutRoot: Path,
        worktreePath: Path,
        workTreeDirectory: Path,
        closeWindow: Boolean
    ): WorktreeRemovalResult {
        return WorktreeRemovalResult.Failed(output = "")
    }
}