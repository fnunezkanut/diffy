package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.git.BranchWorktreeAddResult
import com.github.fnunezkanut.bbcloud.git.StashOutcome
import com.github.fnunezkanut.bbcloud.git.WorktreeRemovalResult
import kotlinx.coroutines.CompletableDeferred
import java.nio.file.Path

/** One recorded call to [FakeGitViewWorktreeAttacher.removeBranchWorktree]. */
internal data class RemoveBranchWorktreeCall(val sourceCheckoutRoot: Path, val worktreePath: Path, val workTreeDirectory: Path, val closeWindow: Boolean)

/** A scriptable [GitViewWorktreeAttacher] that records every request. */
internal class FakeGitViewWorktreeAttacher : GitViewWorktreeAttacher {
    var workTreeDirectoryValue: Path? = Path.of("/tmp/.worktrees")
    var trashAvailable = true
    var openResult = true
    val addRequests = mutableListOf<AttachWorktreeRequest>()
    val openCalls = mutableListOf<Pair<String, Path>>()

    /** Results returned by successive [addWorktree] calls; when empty, a success is returned. */
    val queuedResults = ArrayDeque<BranchWorktreeAddResult>()

    /** When set, [addWorktree] suspends until it completes. */
    var addGate: CompletableDeferred<Unit>? = null

    /** When set, calls append their name so a test can assert the order across fakes. */
    var eventLog: MutableList<String>? = null

    /** Results returned by successive [stashWorktreeChanges] calls; when empty, [NothingToStash] is returned. */
    val stashResults = ArrayDeque<StashOutcome>()
    val stashRequests = mutableListOf<Pair<Path, String>>()

    /** Results returned by successive [unlockWorktree] calls; when empty, a success is returned. */
    val unlockResults = ArrayDeque<WorktreeRemovalResult>()
    val unlockRequests = mutableListOf<Pair<Path, Path>>()

    /** Results returned by successive [removeBranchWorktree] calls; when empty, a success is returned. */
    val removeResults = ArrayDeque<WorktreeRemovalResult>()
    val removeCalls = mutableListOf<RemoveBranchWorktreeCall>()

    /** When set, [removeBranchWorktree] suspends until it completes. */
    var removeGate: CompletableDeferred<Unit>? = null

    override fun workTreeDirectory(): Path? {
        return workTreeDirectoryValue
    }

    override suspend fun canMoveToTrash(path: Path): Boolean {
        return trashAvailable
    }

    override suspend fun addWorktree(request: AttachWorktreeRequest): BranchWorktreeAddResult {
        addGate?.await()
        addRequests += request
        eventLog?.add("add")
        return queuedResults.removeFirstOrNull()
            ?: BranchWorktreeAddResult.Success(worktreePath = request.worktreePath, leftoverAction = request.leftoverAction)
    }

    /** When set, [openWorktreeWindow] suspends until it completes. */
    var openGate: CompletableDeferred<Unit>? = null

    override suspend fun openWorktreeWindow(displayName: String, worktreePath: Path): Boolean {
        openGate?.await()
        openCalls += displayName to worktreePath
        eventLog?.add("open")
        return openResult
    }

    override suspend fun stashWorktreeChanges(worktreePath: Path, message: String): StashOutcome {
        stashRequests += worktreePath to message
        eventLog?.add("stash")
        return stashResults.removeFirstOrNull() ?: StashOutcome.NothingToStash
    }

    override suspend fun unlockWorktree(sourceCheckoutRoot: Path, worktreePath: Path): WorktreeRemovalResult {
        unlockRequests += sourceCheckoutRoot to worktreePath
        eventLog?.add("unlock")
        return unlockResults.removeFirstOrNull() ?: WorktreeRemovalResult.Success
    }

    override suspend fun removeBranchWorktree(
        sourceCheckoutRoot: Path,
        worktreePath: Path,
        workTreeDirectory: Path,
        closeWindow: Boolean
    ): WorktreeRemovalResult {
        removeGate?.await()
        removeCalls += RemoveBranchWorktreeCall(
            sourceCheckoutRoot = sourceCheckoutRoot,
            worktreePath = worktreePath,
            workTreeDirectory = workTreeDirectory,
            closeWindow = closeWindow
        )
        eventLog?.add("remove")
        return removeResults.removeFirstOrNull() ?: WorktreeRemovalResult.Success
    }
}