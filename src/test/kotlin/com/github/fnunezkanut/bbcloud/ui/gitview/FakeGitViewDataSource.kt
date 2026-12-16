package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.git.WorktreeEntry
import com.github.fnunezkanut.bbcloud.git.view.BranchMergeState
import com.github.fnunezkanut.bbcloud.git.view.GitCommitAuthor
import com.github.fnunezkanut.bbcloud.git.view.GitCommitDetail
import com.github.fnunezkanut.bbcloud.git.view.GitLogCommit
import com.github.fnunezkanut.bbcloud.git.view.GitPullOutcome
import com.github.fnunezkanut.bbcloud.git.view.GitPushBranch
import com.github.fnunezkanut.bbcloud.git.view.GitPushOutcome
import com.github.fnunezkanut.bbcloud.git.view.GitRefEntry
import com.github.fnunezkanut.bbcloud.git.view.GitStashEntry
import com.github.fnunezkanut.bbcloud.git.view.GitStatusBranchInfo
import com.github.fnunezkanut.bbcloud.git.view.GitStatusEntry
import com.github.fnunezkanut.bbcloud.git.view.GitStatusSnapshot
import com.github.fnunezkanut.bbcloud.git.view.GitViewDataSource
import com.github.fnunezkanut.bbcloud.git.view.GitViewResult
import com.github.fnunezkanut.bbcloud.git.view.HistoryOrder
import com.github.fnunezkanut.bbcloud.git.view.HistoryScope
import com.github.fnunezkanut.bbcloud.git.view.RemoteRenameOutcome
import kotlinx.coroutines.CompletableDeferred
import kotlin.time.Instant

internal fun testCommit(hash: String, vararg parents: String): GitLogCommit {
    return GitLogCommit(
        hash = hash,
        parents = parents.toList(),
        authorName = "a",
        authorEmail = "a@example.com",
        authorTime = Instant.fromEpochSeconds(0),
        subject = hash,
        decorations = emptyList()
    )
}

internal fun testEntry(path: String, index: Char = '.', workTree: Char = 'M', untracked: Boolean = false, conflicted: Boolean = false): GitStatusEntry {
    return GitStatusEntry(
        path = path,
        originalPath = null,
        indexStatus = if (untracked) '?' else index,
        workTreeStatus = if (untracked) '?' else workTree,
        isUntracked = untracked,
        isConflicted = conflicted,
        isSubmodule = false
    )
}

internal fun testBranchInfo(
    head: String = "main",
    headHash: String? = "c0",
    initial: Boolean = false,
    upstream: String? = null,
    ahead: Int = 0
): GitStatusBranchInfo {
    return GitStatusBranchInfo(
        head = head,
        headHash = headHash,
        isDetached = false,
        isInitial = initial,
        upstream = upstream,
        ahead = ahead,
        behind = 0
    )
}

/** One recorded call to [FakeGitViewDataSource.createBranch]. */
internal data class CreateBranchCall(val name: String, val startPoint: String, val checkout: Boolean)

/** One recorded call to [FakeGitViewDataSource.renameBranch]. */
internal data class RenameBranchCall(val oldName: String, val newName: String)

/** One recorded call to [FakeGitViewDataSource.renameRemoteBranch]. */
internal data class RenameRemoteBranchCall(val remote: String, val oldBranch: String, val newBranch: String, val localBranch: String)

/** One recorded call to [FakeGitViewDataSource.createTag]. */
internal data class CreateTagCall(val name: String, val commitHash: String)

/** An in-memory [GitViewDataSource] that serves [allCommits] in pages and records calls. */
internal class FakeGitViewDataSource(
    var allCommits: List<GitLogCommit> = emptyList(),
    var statusEntries: List<GitStatusEntry> = emptyList(),
    var branchInfo: GitStatusBranchInfo = testBranchInfo(),
    var worktrees: List<WorktreeEntry> = emptyList(),
    var refs: List<GitRefEntry> = emptyList(),
    var remoteUrls: GitViewResult<Map<String, List<String>>> = GitViewResult.Success(
        value = mapOf("origin" to listOf("git@bitbucket.org:example-workspace/example-repo.git"))
    )
) : GitViewDataSource {
    var statusLoads = 0
    var stageCalls = mutableListOf<List<String>>()
    var unstageCalls = mutableListOf<Pair<List<String>, Boolean>>()
    var pruneCalls = 0
    var stageResult: GitViewResult<Unit> = GitViewResult.Success(value = Unit)
    var pruneResult: GitViewResult<Unit> = GitViewResult.Success(value = Unit)
    val discardCalls = mutableListOf<List<String>>()
    var discardResult: GitViewResult<Unit> = GitViewResult.Success(value = Unit)
    val pathsInRevision = mutableMapOf<String, Set<String>>()
    val pathsInRevisionCalls = mutableListOf<Pair<String, List<String>>>()
    var pathsInRevisionFailure: GitViewResult.Failure? = null
    var statusResult: GitViewResult<GitStatusSnapshot>? = null

    /** The next this-many [loadStatus] calls fail; later calls use [statusResult] or the scripted entries. */
    var statusFailuresRemaining = 0
    var commitAuthor: GitViewResult<GitCommitAuthor> = GitViewResult.Success(GitCommitAuthor(name = "Test User", email = "test@example.com"))
    var headCommitMessage: GitViewResult<String> = GitViewResult.Success("previous message")
    var commitResult: GitViewResult<Int> = GitViewResult.Success(1)
    var pushResult: GitViewResult<Unit> = GitViewResult.Success(Unit)
    val commitCalls = mutableListOf<Pair<String, Boolean>>()
    val pushCalls = mutableListOf<Triple<String, String, Boolean>>()
    var pullResult: GitViewResult<GitPullOutcome> = GitViewResult.Success(value = GitPullOutcome(upToDate = false))
    val pullCalls = mutableListOf<Pair<String, String>>()
    var pushBranchesResult: GitViewResult<GitPushOutcome> =
        GitViewResult.Success(GitPushOutcome(refs = emptyList(), trackingFailures = emptyList(), tagsPushed = null))
    val pushBranchesCalls = mutableListOf<Triple<String, List<GitPushBranch>, Boolean>>()
    var remotePushUrls: Map<String, String> = emptyMap()
    var fetchResult: GitViewResult<Unit> = GitViewResult.Success(value = Unit)
    var fetchGate: CompletableDeferred<Unit>? = null
    var fetchCalls = 0

    val commitRequests = mutableListOf<Pair<Int, Int>>()
    val commitOrders = mutableListOf<HistoryOrder>()
    var firstParentHistory: GitViewResult<Set<String>> = GitViewResult.Success(value = emptySet())
    val firstParentHistoryRequests = mutableListOf<List<String>>()
    var unpushedHashes: GitViewResult<Set<String>> = GitViewResult.Success(value = emptySet())
    val unpushedRequests = mutableListOf<List<String>>()
    var remoteOnlyHashes: GitViewResult<Set<String>> = GitViewResult.Success(value = emptySet())
    val remoteOnlyRequests = mutableListOf<List<String>>()
    var commitDetails: Map<String, GitViewResult<GitCommitDetail>> = emptyMap()
    var defaultCommitDetail: GitViewResult<GitCommitDetail> = GitViewResult.Success(value = GitCommitDetail(message = "message", files = emptyList()))
    val commitDetailRequests = mutableListOf<String>()
    var deleteLocalBranchResult: GitViewResult<Unit> = GitViewResult.Success(Unit)
    var deleteRemoteBranchResult: GitViewResult<Unit> = GitViewResult.Success(Unit)
    var createBranchResult: GitViewResult<Unit> = GitViewResult.Success(Unit)
    var renameBranchResult: GitViewResult<Unit> = GitViewResult.Success(Unit)
    var renameRemoteBranchResult: GitViewResult<RemoteRenameOutcome> =
        GitViewResult.Success(RemoteRenameOutcome.Renamed)
    var createTagResult: GitViewResult<Unit> = GitViewResult.Success(Unit)
    var checkoutBranchResult: GitViewResult<Unit> = GitViewResult.Success(Unit)
    var branchMergeState: BranchMergeState = BranchMergeState.MERGED
    val deleteLocalBranchCalls = mutableListOf<Pair<String, Boolean>>()
    val deleteRemoteBranchCalls = mutableListOf<Pair<String, String>>()
    val createBranchCalls = mutableListOf<CreateBranchCall>()
    val renameBranchCalls = mutableListOf<RenameBranchCall>()
    val renameRemoteBranchCalls = mutableListOf<RenameRemoteBranchCall>()
    val createTagCalls = mutableListOf<CreateTagCall>()
    var deleteLocalTagResult: GitViewResult<Unit> = GitViewResult.Success(Unit)
    var deleteRemoteTagResult: GitViewResult<Unit> = GitViewResult.Success(Unit)
    val deleteLocalTagCalls = mutableListOf<String>()
    val deleteRemoteTagCalls = mutableListOf<Pair<String, String>>()
    val checkoutBranchCalls = mutableListOf<String>()
    var checkoutDetachedResult: GitViewResult<Unit> = GitViewResult.Success(Unit)
    var checkoutDetachedCalls = 0

    /** When set, prune and checkout calls append their name here so a test can assert the order across fakes. */
    var eventLog: MutableList<String>? = null
    val mergeStateRequests = mutableListOf<Pair<String, String>>()

    /** When set, [loadCommits] suspends until it completes; lets a test hold a page read open. */
    var loadCommitsGate: CompletableDeferred<Unit>? = null

    /** When set, [pushBranches] suspends until it completes; lets a test hold a push open. */
    var pushBranchesGate: CompletableDeferred<Unit>? = null

    /** When set, [pull] suspends until it completes; lets a test hold a pull open. */
    var pullGate: CompletableDeferred<Unit>? = null

    /** When set, [deleteLocalBranch] suspends until it completes; lets a test hold a deletion open. */
    var deleteLocalBranchGate: CompletableDeferred<Unit>? = null

    /** When set, [createBranch] suspends until it completes; lets a test hold a creation open. */
    var createBranchGate: CompletableDeferred<Unit>? = null

    /** When set, [renameBranch] suspends until it completes; lets a test hold a rename open. */
    var renameBranchGate: CompletableDeferred<Unit>? = null

    /** When set, [renameRemoteBranch] suspends until it completes; lets a test hold the remote rename open. */
    var renameRemoteBranchGate: CompletableDeferred<Unit>? = null

    /** When set, [createTag] suspends until it completes; lets a test hold a tag creation open. */
    var createTagGate: CompletableDeferred<Unit>? = null

    /** When set, [checkoutBranch] suspends until it completes; lets a test hold a checkout open. */
    var checkoutBranchGate: CompletableDeferred<Unit>? = null

    /** Runs at the start of [createBranch]; a test throws a `CancellationException` here to cancel the creation. */
    var onCreateBranch: () -> Unit = {}

    /** Runs at the start of [renameBranch]; a test throws a `CancellationException` here to cancel the rename. */
    var onRenameBranch: () -> Unit = {}

    /** Runs at the start of [deleteRemoteBranch]; a test throws a `CancellationException` here to cancel the deletion. */
    var onDeleteRemoteBranch: () -> Unit = {}

    /** Runs at the start of [pushBranches]; a test throws a `CancellationException` here to cancel the optional tag push. */
    var onPushBranches: () -> Unit = {}

    /** Runs at the start of [pull]; a test throws a `CancellationException` here to cancel the pull. */
    var beforePull: suspend () -> Unit = {}

    /** When set, [loadCommitDetail] suspends until it completes; lets a test hold a read open. */
    var commitDetailGate: CompletableDeferred<Unit>? = null

    var resolvedStashes: Map<String, GitViewResult<String>> = emptyMap()
    val resolveStashRequests = mutableListOf<String>()

    /** Called with the 1-based number of the resolve call after its result is computed; lets a test change [resolvedStashes] for the next check. */
    var onResolveStash: (Int) -> Unit = {}
    var applyStashResult: GitViewResult<Unit> = GitViewResult.Success(Unit)
    val applyStashCalls = mutableListOf<String>()
    var stashResult: GitViewResult<Unit> = GitViewResult.Success(Unit)
    val stashCalls = mutableListOf<Pair<String, List<String>>>()

    /** When set, [stash] suspends until it completes; lets a test hold a stash open. */
    var stashGate: CompletableDeferred<Unit>? = null
    var dropStashResult: GitViewResult<Unit> = GitViewResult.Success(Unit)
    val dropStashCalls = mutableListOf<String>()

    /** When set, [applyStash] suspends until it completes; lets a test hold an apply open. */
    var applyStashGate: CompletableDeferred<Unit>? = null

    /** When set, [dropStash] suspends until it completes; lets a test hold a delete open. */
    var dropStashGate: CompletableDeferred<Unit>? = null

    override suspend fun loadCommits(
        scope: HistoryScope,
        order: HistoryOrder,
        limit: Int,
        skip: Int,
        remoteNames: List<String>
    ): GitViewResult<List<GitLogCommit>> {
        loadCommitsGate?.await()
        commitRequests += limit to skip
        commitOrders += order
        return GitViewResult.Success(value = allCommits.drop(skip).take(limit))
    }

    override suspend fun loadCommitDetail(hash: String): GitViewResult<GitCommitDetail> {
        commitDetailRequests += hash
        commitDetailGate?.await()
        return commitDetails[hash] ?: defaultCommitDetail
    }

    override suspend fun loadRemoteNames(): GitViewResult<List<String>> {
        return GitViewResult.Success(value = listOf("origin"))
    }

    override suspend fun fetchRemote(): GitViewResult<Unit> {
        fetchCalls++
        fetchGate?.await()
        return fetchResult
    }

    override suspend fun loadRemoteUrls(): GitViewResult<Map<String, List<String>>> {
        return remoteUrls
    }

    override suspend fun loadRemotePushUrls(): GitViewResult<Map<String, String>> {
        return GitViewResult.Success(value = remotePushUrls)
    }

    override suspend fun loadRefs(remoteNames: List<String>): GitViewResult<List<GitRefEntry>> {
        return GitViewResult.Success(value = refs)
    }

    override suspend fun loadFirstParentHistory(refNames: List<String>, limit: Int): GitViewResult<Set<String>> {
        firstParentHistoryRequests += refNames
        return firstParentHistory
    }

    override suspend fun loadUnpushedHashes(remoteNames: List<String>, limit: Int): GitViewResult<Set<String>> {
        unpushedRequests += remoteNames
        return unpushedHashes
    }

    override suspend fun loadRemoteOnlyHashes(remoteNames: List<String>, limit: Int): GitViewResult<Set<String>> {
        remoteOnlyRequests += remoteNames
        return remoteOnlyHashes
    }

    override suspend fun loadStashes(): GitViewResult<List<GitStashEntry>> {
        return GitViewResult.Success(value = emptyList())
    }

    override suspend fun resolveStash(selector: String): GitViewResult<String> {
        resolveStashRequests += selector
        val result = resolvedStashes[selector] ?: GitViewResult.Failure(message = "no such stash")
        onResolveStash(resolveStashRequests.size)
        return result
    }

    override suspend fun applyStash(selector: String): GitViewResult<Unit> {
        applyStashGate?.await()
        applyStashCalls += selector
        return applyStashResult
    }

    override suspend fun stash(message: String, paths: List<String>): GitViewResult<Unit> {
        stashGate?.await()
        stashCalls += message to paths
        return stashResult
    }

    override suspend fun dropStash(selector: String): GitViewResult<Unit> {
        dropStashGate?.await()
        dropStashCalls += selector
        return dropStashResult
    }

    override suspend fun loadStatus(): GitViewResult<GitStatusSnapshot> {
        statusLoads++
        if (statusFailuresRemaining > 0) {
            statusFailuresRemaining--
            return GitViewResult.Failure(message = "status failed")
        }
        return statusResult ?: GitViewResult.Success(value = GitStatusSnapshot(branch = branchInfo, entries = statusEntries))
    }

    override suspend fun loadWorktrees(): GitViewResult<List<WorktreeEntry>> {
        return GitViewResult.Success(value = worktrees)
    }

    override suspend fun stage(paths: List<String>): GitViewResult<Unit> {
        stageCalls += paths
        return stageResult
    }

    override suspend fun unstage(paths: List<String>, isInitialRepository: Boolean): GitViewResult<Unit> {
        unstageCalls += paths to isInitialRepository
        return stageResult
    }

    override suspend fun discardChanges(paths: List<String>): GitViewResult<Unit> {
        discardCalls += paths
        return discardResult
    }

    override suspend fun loadPathsInRevision(revision: String, paths: List<String>): GitViewResult<Set<String>> {
        pathsInRevisionCalls += revision to paths
        val failure = pathsInRevisionFailure
        if (failure != null) {
            return failure
        }
        return GitViewResult.Success(value = paths.filter { path -> path in pathsInRevision[revision].orEmpty() }.toSet())
    }

    override suspend fun pruneWorktrees(): GitViewResult<Unit> {
        pruneCalls++
        eventLog?.add("prune")
        return pruneResult
    }

    override suspend fun loadCommitAuthor(): GitViewResult<GitCommitAuthor> {
        return commitAuthor
    }

    override suspend fun loadHeadCommitMessage(): GitViewResult<String> {
        return headCommitMessage
    }

    override suspend fun commit(message: String, amend: Boolean): GitViewResult<Int> {
        commitCalls += message to amend
        return commitResult
    }

    override suspend fun push(remote: String, branch: String, setUpstream: Boolean): GitViewResult<Unit> {
        pushCalls += Triple(remote, branch, setUpstream)
        return pushResult
    }

    override suspend fun pull(remote: String, branch: String): GitViewResult<GitPullOutcome> {
        beforePull()
        pullGate?.await()
        pullCalls += remote to branch
        return pullResult
    }

    override suspend fun pushBranches(remote: String, branches: List<GitPushBranch>, pushAllTags: Boolean): GitViewResult<GitPushOutcome> {
        onPushBranches()
        pushBranchesGate?.await()
        pushBranchesCalls += Triple(remote, branches, pushAllTags)
        return pushBranchesResult
    }

    override suspend fun deleteLocalBranch(name: String, force: Boolean): GitViewResult<Unit> {
        deleteLocalBranchGate?.await()
        deleteLocalBranchCalls += name to force
        return deleteLocalBranchResult
    }

    override suspend fun deleteRemoteBranch(remote: String, branch: String): GitViewResult<Unit> {
        onDeleteRemoteBranch()
        deleteRemoteBranchCalls += remote to branch
        return deleteRemoteBranchResult
    }

    override suspend fun createBranch(name: String, startPoint: String, checkout: Boolean): GitViewResult<Unit> {
        onCreateBranch()
        createBranchGate?.await()
        createBranchCalls += CreateBranchCall(name = name, startPoint = startPoint, checkout = checkout)
        return createBranchResult
    }

    override suspend fun renameBranch(oldName: String, newName: String): GitViewResult<Unit> {
        onRenameBranch()
        renameBranchGate?.await()
        renameBranchCalls += RenameBranchCall(oldName = oldName, newName = newName)
        return renameBranchResult
    }

    override suspend fun renameRemoteBranch(remote: String, oldBranch: String, newBranch: String, localBranch: String): GitViewResult<RemoteRenameOutcome> {
        renameRemoteBranchGate?.await()
        renameRemoteBranchCalls += RenameRemoteBranchCall(
            remote = remote,
            oldBranch = oldBranch,
            newBranch = newBranch,
            localBranch = localBranch
        )
        return renameRemoteBranchResult
    }

    override suspend fun createTag(name: String, commitHash: String): GitViewResult<Unit> {
        createTagGate?.await()
        createTagCalls += CreateTagCall(name = name, commitHash = commitHash)
        return createTagResult
    }

    override suspend fun deleteLocalTag(name: String): GitViewResult<Unit> {
        deleteLocalTagCalls += name
        return deleteLocalTagResult
    }

    override suspend fun deleteRemoteTag(remote: String, name: String): GitViewResult<Unit> {
        deleteRemoteTagCalls += remote to name
        return deleteRemoteTagResult
    }

    override suspend fun checkoutBranch(name: String): GitViewResult<Unit> {
        checkoutBranchGate?.await()
        checkoutBranchCalls += name
        eventLog?.add("checkout:$name")
        return checkoutBranchResult
    }

    override suspend fun checkoutDetached(): GitViewResult<Unit> {
        checkoutDetachedCalls++
        eventLog?.add("checkoutDetached")
        return checkoutDetachedResult
    }

    override suspend fun loadBranchMergeState(branch: String, target: String): BranchMergeState {
        mergeStateRequests += branch to target
        return branchMergeState
    }
}