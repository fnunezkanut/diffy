package com.github.fnunezkanut.bbcloud.git

import com.github.fnunezkanut.bbcloud.project.BranchWorktreeLayout.LeftoverAction
import java.nio.file.Path

/** The outcome of `git worktree add` for an existing local branch. */
sealed interface BranchWorktreeAddResult {
    /** The work tree was created, after applying [leftoverAction] to a leftover target. */
    data class Success(val worktreePath: Path, val leftoverAction: LeftoverAction) : BranchWorktreeAddResult

    /** Git refused because the branch is checked out in another work tree. */
    data class BranchCheckedOutElsewhere(val output: String) : BranchWorktreeAddResult

    /** The target path is already registered as a work tree. */
    data class PathAlreadyExists(val worktreePath: Path) : BranchWorktreeAddResult

    /** The leftover target must not be removed. */
    data class LeftoverNotRemovable(val reason: LeftoverRefusal) : BranchWorktreeAddResult

    /** Moving the leftover target to the Trash is impossible or failed; permanent deletion may be offered. */
    data class TrashUnavailable(val worktreePath: Path, val cause: Throwable? = null) : BranchWorktreeAddResult

    /** The work tree could not be created. */
    data class Failed(val output: String, val cause: Throwable? = null) : BranchWorktreeAddResult
}

/** Why a leftover work tree target cannot be removed. */
enum class LeftoverRefusal {
    /** The target is a full git clone. */
    REPOSITORY,

    /** The target is a symbolic link. */
    SYMBOLIC_LINK,

    /** The target is open as a project in an IDE window. */
    OPEN_IN_IDE
}