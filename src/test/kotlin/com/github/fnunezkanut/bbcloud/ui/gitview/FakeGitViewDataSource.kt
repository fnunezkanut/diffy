package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.git.WorktreeEntry
import com.github.fnunezkanut.bbcloud.git.view.GitLogCommit
import com.github.fnunezkanut.bbcloud.git.view.GitRefEntry
import com.github.fnunezkanut.bbcloud.git.view.GitStashEntry
import com.github.fnunezkanut.bbcloud.git.view.GitStatusBranchInfo
import com.github.fnunezkanut.bbcloud.git.view.GitStatusEntry
import com.github.fnunezkanut.bbcloud.git.view.GitStatusSnapshot
import com.github.fnunezkanut.bbcloud.git.view.GitViewDataSource
import com.github.fnunezkanut.bbcloud.git.view.GitViewResult
import com.github.fnunezkanut.bbcloud.git.view.HistoryOrder
import com.github.fnunezkanut.bbcloud.git.view.HistoryScope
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

internal fun testBranchInfo(head: String = "main", headHash: String? = "c0", initial: Boolean = false): GitStatusBranchInfo {
    return GitStatusBranchInfo(
        head = head,
        headHash = headHash,
        isDetached = false,
        isInitial = initial,
        upstream = null,
        ahead = 0,
        behind = 0
    )
}

/** An in-memory [GitViewDataSource] that serves [allCommits] in pages and records calls. */
internal class FakeGitViewDataSource(
    var allCommits: List<GitLogCommit> = emptyList(),
    var statusEntries: List<GitStatusEntry> = emptyList(),
    var branchInfo: GitStatusBranchInfo = testBranchInfo(),
    var worktrees: List<WorktreeEntry> = emptyList(),
    var refs: List<GitRefEntry> = emptyList()
) : GitViewDataSource {
    var statusLoads = 0
    var stageCalls = mutableListOf<List<String>>()
    var unstageCalls = mutableListOf<Pair<List<String>, Boolean>>()
    var pruneCalls = 0
    var stageResult: GitViewResult<Unit> = GitViewResult.Success(value = Unit)
    var pruneResult: GitViewResult<Unit> = GitViewResult.Success(value = Unit)
    var statusResult: GitViewResult<GitStatusSnapshot>? = null
    val commitRequests = mutableListOf<Pair<Int, Int>>()

    override suspend fun loadCommits(
        scope: HistoryScope,
        order: HistoryOrder,
        limit: Int,
        skip: Int,
        remoteNames: List<String>
    ): GitViewResult<List<GitLogCommit>> {
        commitRequests += limit to skip
        return GitViewResult.Success(value = allCommits.drop(skip).take(limit))
    }

    override suspend fun loadRemoteNames(): GitViewResult<List<String>> {
        return GitViewResult.Success(value = listOf("origin"))
    }

    override suspend fun loadRefs(remoteNames: List<String>): GitViewResult<List<GitRefEntry>> {
        return GitViewResult.Success(value = refs)
    }

    override suspend fun loadStashes(): GitViewResult<List<GitStashEntry>> {
        return GitViewResult.Success(value = emptyList())
    }

    override suspend fun loadStatus(): GitViewResult<GitStatusSnapshot> {
        statusLoads++
        return statusResult ?: GitViewResult.Success(value = GitStatusSnapshot(branch = branchInfo, entries = statusEntries))
    }

    override suspend fun loadWorktrees(): GitViewResult<List<WorktreeEntry>> {
        return GitViewResult.Success(value = worktrees)
    }

    override suspend fun loadFileContent(revision: String, path: String): GitViewResult<ByteArray?> {
        return GitViewResult.Success(value = null)
    }

    override suspend fun stage(paths: List<String>): GitViewResult<Unit> {
        stageCalls += paths
        return stageResult
    }

    override suspend fun unstage(paths: List<String>, isInitialRepository: Boolean): GitViewResult<Unit> {
        unstageCalls += paths to isInitialRepository
        return stageResult
    }

    override suspend fun pruneWorktrees(): GitViewResult<Unit> {
        pruneCalls++
        return pruneResult
    }
}