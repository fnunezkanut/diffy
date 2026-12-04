package com.github.fnunezkanut.bbcloud.ui.gitview

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import com.github.fnunezkanut.bbcloud.git.WorktreeEntry
import com.github.fnunezkanut.bbcloud.git.view.BranchWorktreeIndicator
import com.github.fnunezkanut.bbcloud.git.view.GitLogCommit
import com.github.fnunezkanut.bbcloud.git.view.GitRefEntry
import com.github.fnunezkanut.bbcloud.git.view.GitStageState
import com.github.fnunezkanut.bbcloud.git.view.GitStashEntry
import com.github.fnunezkanut.bbcloud.git.view.GitStatusEntry
import com.github.fnunezkanut.bbcloud.git.view.GitStatusSnapshot
import com.github.fnunezkanut.bbcloud.git.view.GitViewDataSource
import com.github.fnunezkanut.bbcloud.git.view.GitViewResult
import com.github.fnunezkanut.bbcloud.git.view.GraphLayoutState
import com.github.fnunezkanut.bbcloud.git.view.HistoryOrder
import com.github.fnunezkanut.bbcloud.git.view.HistoryScope
import com.intellij.openapi.diagnostic.logger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/**
 * Holds the state of one `<project>.bitbucket` tab and runs its loading and staging.
 *
 * A refresh loads the refs, stashes, status, worktrees and the first commit page in parallel and applies them in one
 * update. Refresh generations drop the result of a refresh that a newer one replaced. Refresh requests from git events
 * are debounced, and while the tab is hidden they only mark the state as stale. State changes run through [runOnEdt].
 */
class GitViewViewModel(
    repository: BitbucketGitViewRepository,
    private val dataSource: GitViewDataSource,
    private val coroutineScope: CoroutineScope,
    private val runOnEdt: (() -> Unit) -> Unit,
    private val operationState: () -> GitOperationState,
    private val jumpTargetNotLoadedMessage: () -> String,
    private val pageSize: Int = DEFAULT_PAGE_SIZE,
    private val debounce: Duration = DEFAULT_DEBOUNCE,
    private val debounceDelay: suspend (Duration) -> Unit = { duration -> delay(duration) }
) {
    val state: MutableState<GitViewUiState> = mutableStateOf(GitViewUiState(repository = repository))

    private val generation = AtomicInteger(0)
    private var layoutState = GraphLayoutState()
    private val debounceLock = Any()
    private var debounceJob: Job? = null

    @Volatile
    private var tabSelected = true

    /** Reloads everything now. Must be called on the EDT. */
    fun refresh() {
        refresh(resetCommits = false)
    }

    /** A refresh requested by a git or VCS event; debounced, and deferred while the tab is hidden. Thread safe. */
    fun requestRefresh(reason: String) {
        if (!tabSelected) {
            LOG.debug("Bitbucket git view marked stale while hidden ($reason)")
            runOnEdt { state.value = state.value.copy(isStale = true) }
            return
        }
        LOG.debug("Bitbucket git view refresh requested ($reason)")
        synchronized(debounceLock) {
            debounceJob?.cancel()
            debounceJob = coroutineScope.launch {
                debounceDelay(debounce)
                runOnEdt { refresh() }
            }
        }
    }

    fun setTabSelected(selected: Boolean) {
        tabSelected = selected
        if (selected && state.value.isStale) {
            refresh()
        }
    }

    fun onRefreshClicked() {
        LOG.info("User refreshed the Bitbucket git view")
        refresh()
    }

    fun highlightCommit(hash: String?) {
        LOG.info("User highlighted a commit in the Bitbucket git view: ${hash?.take(GitLogCommit.SHORT_HASH_LENGTH)}")
        state.value = state.value.copy(highlightedCommitHash = hash)
    }

    fun selectStatusFile(path: String) {
        LOG.info("User selected a pending file in the Bitbucket git view")
        state.value = state.value.copy(selectedStatusPath = path)
    }

    fun setHistoryScope(scope: HistoryScope) {
        if (scope == state.value.historyScope) return
        LOG.info("User changed the Bitbucket git view branch scope to $scope")
        state.value = state.value.copy(historyScope = scope)
        refresh(resetCommits = true)
    }

    fun setHistoryOrder(order: HistoryOrder) {
        if (order == state.value.historyOrder) return
        LOG.info("User changed the Bitbucket git view commit order to $order")
        state.value = state.value.copy(historyOrder = order)
        refresh(resetCommits = true)
    }

    fun setSidebarFilter(filter: String) {
        state.value = state.value.copy(sidebarFilter = filter)
    }

    fun toggleSidebarSection(section: SidebarSection) {
        LOG.info("User toggled the $section section of the Bitbucket git view")
        val collapsed = state.value.collapsedSidebarSections
        state.value = state.value.copy(collapsedSidebarSections = if (section in collapsed) collapsed - section else collapsed + section)
    }

    fun dismissMessages() {
        state.value = state.value.copy(errorMessage = null, infoMessage = null)
    }

    fun loadMore() {
        val current = state.value
        if (current.loadingMore || !current.canLoadMore) return
        LOG.info("User loaded more commits in the Bitbucket git view: loaded=${current.commits.size}")
        loadPages(targetHash = null, maxPages = 1)
    }

    /** Highlights the commit [hash] points at, loading up to [MAX_JUMP_PAGES] more pages when it is not loaded yet. */
    fun jumpToCommit(hash: String) {
        LOG.info("User jumped to ${hash.take(GitLogCommit.SHORT_HASH_LENGTH)} in the Bitbucket git view")
        if (state.value.commits.any { commit -> commit.hash == hash }) {
            state.value = state.value.copy(highlightedCommitHash = hash, infoMessage = null)
            return
        }
        if (!state.value.canLoadMore || state.value.loadingMore) {
            state.value = state.value.copy(infoMessage = jumpTargetNotLoadedMessage())
            return
        }
        loadPages(targetHash = hash, maxPages = MAX_JUMP_PAGES)
    }

    fun toggleStaged(path: String) {
        val current = state.value
        val entry = current.statusEntries.firstOrNull { candidate -> candidate.path == path } ?: return
        if (current.stagingInProgress || entry.isConflicted) return
        val unstage = entry.stageState == GitStageState.STAGED
        LOG.info("User ${if (unstage) "unstaged" else "staged"} a file in the Bitbucket git view")
        changeStaging(entries = listOf(entry), unstage = unstage)
    }

    fun toggleAllStaged() {
        val current = state.value
        if (current.stagingInProgress) return
        val toggleable = current.statusEntries.filterNot { entry -> entry.isConflicted }
        val unstage = masterCheckboxState(entries = current.statusEntries) == MasterCheckboxState.ON
        val affected = if (unstage) toggleable else toggleable.filter { entry -> entry.stageState != GitStageState.STAGED }
        if (affected.isEmpty()) return
        LOG.info("User ${if (unstage) "unstaged" else "staged"} all pending files in the Bitbucket git view: count=${affected.size}")
        changeStaging(entries = affected, unstage = unstage)
    }

    fun pruneMissingWorktrees() {
        val current = state.value
        if (current.pruneInProgress) return
        val prunable = current.worktrees.count { entry -> entry.isPrunable }
        LOG.info("User pruned missing worktrees: count=$prunable")
        state.value = current.copy(pruneInProgress = true)
        coroutineScope.launch {
            val result = dataSource.pruneWorktrees()
            runOnEdt {
                state.value = state.value.copy(pruneInProgress = false)
                when (result) {
                    is GitViewResult.Success -> {
                        refresh()
                    }
                    is GitViewResult.Failure -> {
                        LOG.warn("Pruning missing worktrees failed in the Bitbucket git view")
                        state.value = state.value.copy(errorMessage = result.message)
                    }
                }
            }
        }
    }

    private fun changeStaging(entries: List<GitStatusEntry>, unstage: Boolean) {
        val before = state.value
        val changedPaths = entries.map { entry -> entry.path }.toSet()
        val optimistic = before.statusEntries.map { entry ->
            if (entry.path in changedPaths) optimisticEntry(entry = entry, unstage = unstage) else entry
        }
        state.value = before.copy(statusEntries = optimistic, stagingInProgress = true)
        val paths = entries.flatMap { entry -> listOfNotNull(entry.path, entry.originalPath.takeIf { unstage }) }.distinct()
        val isInitial = before.branchInfo?.isInitial == true
        coroutineScope.launch {
            val result = if (unstage) {
                dataSource.unstage(paths = paths, isInitialRepository = isInitial)
            } else {
                dataSource.stage(paths = paths)
            }
            runOnEdt {
                state.value = state.value.copy(stagingInProgress = false)
                if (result is GitViewResult.Failure) {
                    LOG.warn("Changing the staged files failed in the Bitbucket git view: count=${paths.size}")
                    state.value = state.value.copy(statusEntries = before.statusEntries, errorMessage = result.message)
                }
                refresh()
            }
        }
    }

    private fun optimisticEntry(entry: GitStatusEntry, unstage: Boolean): GitStatusEntry {
        return if (unstage) {
            if (entry.indexStatus == GitStatusEntry.ADDED) {
                entry.copy(indexStatus = '?', workTreeStatus = '?', isUntracked = true)
            } else {
                entry.copy(indexStatus = GitStatusEntry.UNCHANGED, workTreeStatus = entry.indexStatus)
            }
        } else {
            val indexStatus = when {
                entry.isUntracked -> GitStatusEntry.ADDED
                entry.workTreeStatus != GitStatusEntry.UNCHANGED -> entry.workTreeStatus
                else -> entry.indexStatus
            }
            entry.copy(indexStatus = indexStatus, workTreeStatus = GitStatusEntry.UNCHANGED, isUntracked = false)
        }
    }

    private fun refresh(resetCommits: Boolean) {
        val refreshGeneration = generation.incrementAndGet()
        val before = state.value
        state.value = before.copy(loading = true, isStale = false)
        val limit = if (resetCommits) pageSize else maxOf(pageSize, before.commits.size)
        val scope = before.historyScope
        val order = before.historyOrder
        coroutineScope.launch {
            val remoteNames = (dataSource.loadRemoteNames() as? GitViewResult.Success)?.value ?: before.remoteNames
            val refs = async { dataSource.loadRefs(remoteNames = remoteNames) }
            val stashes = async { dataSource.loadStashes() }
            val status = async { dataSource.loadStatus() }
            val worktrees = async { dataSource.loadWorktrees() }
            val commits = async { dataSource.loadCommits(scope = scope, order = order, limit = limit, skip = 0, remoteNames = remoteNames) }
            val loaded = RefreshResult(
                remoteNames = remoteNames,
                refs = refs.await(),
                stashes = stashes.await(),
                status = status.await(),
                worktrees = worktrees.await(),
                commits = commits.await(),
                operation = operationState(),
                limit = limit
            )
            runOnEdt {
                if (refreshGeneration == generation.get()) {
                    apply(result = loaded)
                } else {
                    LOG.debug("Dropping a stale Bitbucket git view refresh")
                }
            }
        }
    }

    private class RefreshResult(
        val remoteNames: List<String>,
        val refs: GitViewResult<List<GitRefEntry>>,
        val stashes: GitViewResult<List<GitStashEntry>>,
        val status: GitViewResult<GitStatusSnapshot>,
        val worktrees: GitViewResult<List<WorktreeEntry>>,
        val commits: GitViewResult<List<GitLogCommit>>,
        val operation: GitOperationState,
        val limit: Int
    )

    private fun apply(result: RefreshResult) {
        val before = state.value
        val status = (result.status as? GitViewResult.Success)?.value
        val isInitial = status?.branch?.isInitial == true
        // `git log HEAD` fails in a repository without commits; that is not an error for the view.
        val commitsResult = if (isInitial) GitViewResult.Success(value = emptyList()) else result.commits
        val failures = listOf(result.refs, result.stashes, result.status, result.worktrees, commitsResult)
            .filterIsInstance<GitViewResult.Failure>()
        if (failures.isNotEmpty()) {
            LOG.warn("Bitbucket git view refresh failed for ${failures.size} of 5 reads")
        }

        val worktrees = (result.worktrees as? GitViewResult.Success)?.value ?: before.worktrees
        val root = before.repository.root
        val entries = status?.entries ?: before.statusEntries
        val newCommits = (commitsResult as? GitViewResult.Success)?.value
        var next = before.copy(
            loading = false,
            errorMessage = failures.firstOrNull()?.message,
            remoteNames = result.remoteNames,
            refs = (result.refs as? GitViewResult.Success)?.value ?: before.refs,
            stashes = (result.stashes as? GitViewResult.Success)?.value ?: before.stashes,
            branchInfo = status?.branch ?: before.branchInfo,
            operationState = result.operation,
            worktrees = worktrees,
            branchWorktreeStates = BranchWorktreeIndicator.branchWorktreeStates(currentWorktreeRoot = root, worktrees = worktrees),
            currentWorktree = BranchWorktreeIndicator.currentWorktreeInfo(currentWorktreeRoot = root, worktrees = worktrees),
            statusEntries = entries,
            selectedStatusPath = before.selectedStatusPath?.takeIf { path -> entries.any { entry -> entry.path == path } }
                ?: entries.firstOrNull()?.path
        )
        if (newCommits != null) {
            // Keeping the same list instance when nothing changed keeps the table's scroll position and graph colors.
            if (newCommits != before.commits) {
                layoutState = GraphLayoutState()
                next = next.copy(
                    commits = newCommits,
                    graphRows = layoutState.append(commits = newCommits),
                    canLoadMore = newCommits.size >= result.limit,
                    highlightedCommitHash = before.highlightedCommitHash?.takeIf { hash -> newCommits.any { commit -> commit.hash == hash } }
                )
            }
        }
        LOG.debug("Bitbucket git view refreshed: commits=${next.commits.size}, refs=${next.refs.size}, pending=${entries.size}, worktrees=${worktrees.size}")
        state.value = next
    }

    private fun loadPages(targetHash: String?, maxPages: Int) {
        val loadGeneration = generation.get()
        val before = state.value
        state.value = before.copy(loadingMore = true, infoMessage = null)
        coroutineScope.launch {
            val fetched = ArrayList<GitLogCommit>()
            var exhausted = false
            var failure: GitViewResult.Failure? = null
            var pages = 0
            while (pages < maxPages && !exhausted && (targetHash == null || fetched.none { commit -> commit.hash == targetHash })) {
                val result = dataSource.loadCommits(
                    scope = before.historyScope,
                    order = before.historyOrder,
                    limit = pageSize,
                    skip = before.commits.size + fetched.size,
                    remoteNames = before.remoteNames
                )
                pages++
                when (result) {
                    is GitViewResult.Success -> {
                        fetched += result.value
                        exhausted = result.value.size < pageSize
                    }
                    is GitViewResult.Failure -> {
                        failure = result
                        break
                    }
                }
            }
            runOnEdt {
                if (loadGeneration != generation.get()) {
                    state.value = state.value.copy(loadingMore = false)
                    return@runOnEdt
                }
                val current = state.value
                val found = targetHash != null && fetched.any { commit -> commit.hash == targetHash }
                if (failure != null) {
                    LOG.warn("Loading more commits failed in the Bitbucket git view")
                }
                state.value = current.copy(
                    loadingMore = false,
                    commits = current.commits + fetched,
                    graphRows = current.graphRows + layoutState.append(commits = fetched),
                    canLoadMore = !exhausted && failure == null,
                    highlightedCommitHash = if (found) targetHash else current.highlightedCommitHash,
                    errorMessage = failure?.message ?: current.errorMessage,
                    infoMessage = if (targetHash != null && !found) jumpTargetNotLoadedMessage() else null
                )
            }
        }
    }

    companion object {
        private val LOG = logger<GitViewViewModel>()
        const val DEFAULT_PAGE_SIZE = 500
        const val MAX_JUMP_PAGES = 10
        val DEFAULT_DEBOUNCE: Duration = 300.milliseconds
    }
}