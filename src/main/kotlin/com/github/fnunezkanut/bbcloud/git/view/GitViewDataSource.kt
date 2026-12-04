package com.github.fnunezkanut.bbcloud.git.view

import com.github.fnunezkanut.bbcloud.git.WorktreeEntry

/** Which commits the git view lists. */
sealed interface HistoryScope {
    data class AllBranches(val includeRemotes: Boolean) : HistoryScope

    data object CurrentBranch : HistoryScope
}

/** The order of the commit list: by commit date, or ancestors after descendants (`--topo-order`). */
enum class HistoryOrder {
    DATE,
    ANCESTOR
}

/** The outcome of one git view read or write. The data source never throws for git failures. */
sealed interface GitViewResult<out T> {
    data class Success<T>(val value: T) : GitViewResult<T>

    data class Failure(val message: String) : GitViewResult<Nothing>
}

/** Everything the git view reads from and writes to one repository. */
interface GitViewDataSource {
    suspend fun loadCommits(scope: HistoryScope, order: HistoryOrder, limit: Int, skip: Int, remoteNames: List<String>): GitViewResult<List<GitLogCommit>>

    suspend fun loadRemoteNames(): GitViewResult<List<String>>

    suspend fun loadRefs(remoteNames: List<String>): GitViewResult<List<GitRefEntry>>

    suspend fun loadStashes(): GitViewResult<List<GitStashEntry>>

    suspend fun loadStatus(): GitViewResult<GitStatusSnapshot>

    suspend fun loadWorktrees(): GitViewResult<List<WorktreeEntry>>

    /** The file at [revision] (`HEAD`, a hash, or an empty string for the index); null when it does not exist there. */
    suspend fun loadFileContent(revision: String, path: String): GitViewResult<ByteArray?>

    suspend fun stage(paths: List<String>): GitViewResult<Unit>

    /** [isInitialRepository] selects `git rm --cached`, because `git restore --staged` needs a `HEAD` commit. */
    suspend fun unstage(paths: List<String>, isInitialRepository: Boolean): GitViewResult<Unit>

    /** `git worktree prune`: forgets worktrees whose folder no longer exists. It never deletes a folder. */
    suspend fun pruneWorktrees(): GitViewResult<Unit>
}