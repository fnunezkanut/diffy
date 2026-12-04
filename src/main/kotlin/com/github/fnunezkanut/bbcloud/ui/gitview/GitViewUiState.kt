package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.git.WorktreeEntry
import com.github.fnunezkanut.bbcloud.git.view.BranchWorktreeIndicator
import com.github.fnunezkanut.bbcloud.git.view.BranchWorktreeState
import com.github.fnunezkanut.bbcloud.git.view.CurrentWorktreeInfo
import com.github.fnunezkanut.bbcloud.git.view.GitLogCommit
import com.github.fnunezkanut.bbcloud.git.view.GitRefDecoration
import com.github.fnunezkanut.bbcloud.git.view.GitRefEntry
import com.github.fnunezkanut.bbcloud.git.view.GitRefKind
import com.github.fnunezkanut.bbcloud.git.view.GitStageState
import com.github.fnunezkanut.bbcloud.git.view.GitStashEntry
import com.github.fnunezkanut.bbcloud.git.view.GitStatusBranchInfo
import com.github.fnunezkanut.bbcloud.git.view.GitStatusEntry
import com.github.fnunezkanut.bbcloud.git.view.GraphEdge
import com.github.fnunezkanut.bbcloud.git.view.GraphRow
import com.github.fnunezkanut.bbcloud.git.view.HistoryOrder
import com.github.fnunezkanut.bbcloud.git.view.HistoryScope
import com.github.fnunezkanut.bbcloud.git.view.RemoteRefNode
import com.github.fnunezkanut.bbcloud.git.view.RemoteRefTree
import com.github.fnunezkanut.bbcloud.git.view.WorktreeLocation

/** The collapsible sections of the sidebar. */
enum class SidebarSection {
    BRANCHES,
    TAGS,
    REMOTES,
    STASHES
}

/** A git operation that is in progress in the repository, shown in the branch header. */
enum class GitOperationState {
    NONE,
    REBASING,
    MERGING,
    CHERRY_PICKING,
    REVERTING
}

/** The state of the master checkbox of the pending files list. */
enum class MasterCheckboxState {
    ON,
    OFF,
    INDETERMINATE
}

/** Everything the `<project>.bitbucket` tab shows. */
data class GitViewUiState(
    val repository: BitbucketGitViewRepository,
    val loading: Boolean = true,
    val loadingMore: Boolean = false,
    val errorMessage: String? = null,
    val infoMessage: String? = null,
    val isStale: Boolean = false,
    val historyScope: HistoryScope = HistoryScope.AllBranches(includeRemotes = true),
    val historyOrder: HistoryOrder = HistoryOrder.DATE,
    val commits: List<GitLogCommit> = emptyList(),
    val graphRows: List<GraphRow> = emptyList(),
    val canLoadMore: Boolean = false,
    val highlightedCommitHash: String? = null,
    val remoteNames: List<String> = emptyList(),
    val refs: List<GitRefEntry> = emptyList(),
    val stashes: List<GitStashEntry> = emptyList(),
    val sidebarFilter: String = "",
    val collapsedSidebarSections: Set<SidebarSection> = setOf(SidebarSection.TAGS, SidebarSection.REMOTES),
    val branchInfo: GitStatusBranchInfo? = null,
    val operationState: GitOperationState = GitOperationState.NONE,
    val worktrees: List<WorktreeEntry> = emptyList(),
    val branchWorktreeStates: Map<String, BranchWorktreeState> = emptyMap(),
    val currentWorktree: CurrentWorktreeInfo? = null,
    val statusEntries: List<GitStatusEntry> = emptyList(),
    val selectedStatusPath: String? = null,
    val stagingInProgress: Boolean = false,
    val pruneInProgress: Boolean = false
)

/** The sidebar lists after the filter is applied. */
data class SidebarContent(
    val localBranches: List<GitRefEntry>,
    val tags: List<GitRefEntry>,
    val remoteTree: List<RemoteRefNode>,
    val stashes: List<GitStashEntry>
)

fun filteredSidebar(state: GitViewUiState): SidebarContent {
    val filter = state.sidebarFilter.trim()
    val matches = { text: String -> filter.isEmpty() || text.contains(filter, ignoreCase = true) }
    val byName = compareBy<GitRefEntry, String>(String.CASE_INSENSITIVE_ORDER) { ref -> ref.shortName }
    return SidebarContent(
        localBranches = state.refs.filter { ref -> ref.kind == GitRefKind.LOCAL && matches(ref.shortName) }.sortedWith(byName),
        tags = state.refs.filter { ref -> ref.kind == GitRefKind.TAG && matches(ref.shortName) }.sortedWith(byName.reversed()),
        remoteTree = RemoteRefTree.build(remoteRefs = state.refs.filter { ref -> ref.kind == GitRefKind.REMOTE && matches(ref.shortName) }),
        stashes = state.stashes.filter { stash -> matches(stash.message) || matches(stash.selector) }
    )
}

/** Conflicted files cannot be staged from the view, so they do not count. An empty list is [MasterCheckboxState.OFF]. */
fun masterCheckboxState(entries: List<GitStatusEntry>): MasterCheckboxState {
    val toggleable = entries.filterNot { entry -> entry.isConflicted }
    return when {
        toggleable.isEmpty() -> MasterCheckboxState.OFF
        toggleable.all { entry -> entry.stageState == GitStageState.STAGED } -> MasterCheckboxState.ON
        toggleable.none { entry -> entry.stageState != GitStageState.UNSTAGED } -> MasterCheckboxState.OFF
        else -> MasterCheckboxState.INDETERMINATE
    }
}

/** The kind of a ref chip in the Description column. */
enum class RefChipKind {
    HEAD,
    LOCAL_BRANCH,
    TAG,
    REMOTE_BRANCH,
    REMOTE_HEAD
}

/** One ref chip. [isLockedByOtherWorktree] is set for a local branch that another worktree has checked out. */
data class RefChip(val kind: RefChipKind, val label: String, val isHead: Boolean, val isLockedByOtherWorktree: Boolean)

/** The chips of a commit: the HEAD branch first, then local branches, tags, remote branches, and remote HEADs last. */
fun refChipsFor(commit: GitLogCommit, branchWorktreeStates: Map<String, BranchWorktreeState>): List<RefChip> {
    val chips = commit.decorations.mapNotNull { decoration ->
        when (decoration) {
            GitRefDecoration.Head -> RefChip(kind = RefChipKind.HEAD, label = "HEAD", isHead = true, isLockedByOtherWorktree = false)
            is GitRefDecoration.LocalBranch -> RefChip(
                kind = RefChipKind.LOCAL_BRANCH,
                label = decoration.name,
                isHead = decoration.isHead,
                isLockedByOtherWorktree = branchWorktreeStates[decoration.name] is BranchWorktreeState.LockedByOtherWorktree
            )
            is GitRefDecoration.Tag -> RefChip(kind = RefChipKind.TAG, label = decoration.name, isHead = false, isLockedByOtherWorktree = false)
            is GitRefDecoration.RemoteBranch -> RefChip(
                kind = RefChipKind.REMOTE_BRANCH,
                label = "${decoration.remote}/${decoration.name}",
                isHead = false,
                isLockedByOtherWorktree = false
            )
            is GitRefDecoration.RemoteHead -> RefChip(
                kind = RefChipKind.REMOTE_HEAD,
                label = "${decoration.remote}/HEAD",
                isHead = false,
                isLockedByOtherWorktree = false
            )
            GitRefDecoration.Stash -> null
        }
    }
    return chips.sortedBy { chip -> chipOrder(chip = chip) }
}

private fun chipOrder(chip: RefChip): Int {
    return when {
        chip.kind == RefChipKind.HEAD || chip.isHead -> 0
        chip.kind == RefChipKind.LOCAL_BRANCH -> 1
        chip.kind == RefChipKind.TAG -> 2
        chip.kind == RefChipKind.REMOTE_BRANCH -> 3
        else -> 4
    }
}

/** One row of the commit table. */
sealed interface CommitTableRow {
    val graph: GraphRow

    /** "Uncommitted changes", shown first when the working tree has changes. */
    data class WorkingTree(override val graph: GraphRow, val pendingCount: Int) : CommitTableRow

    data class Commit(val commit: GitLogCommit, override val graph: GraphRow) : CommitTableRow
}

const val WORKING_TREE_ROW_KEY = "working-tree"

/**
 * The commit table rows. When the working tree has changes, an "Uncommitted changes" row comes first. When `HEAD` is
 * the first commit row, the two are linked with a dashed line on the lane of `HEAD`; otherwise the row sits on lane 0
 * without a line.
 */
fun tableRows(state: GitViewUiState): List<CommitTableRow> {
    val commitRows = state.commits.zip(state.graphRows) { commit, graph -> CommitTableRow.Commit(commit = commit, graph = graph) }
    if (state.statusEntries.isEmpty()) {
        return commitRows
    }
    val headHash = state.branchInfo?.headHash
    val first = commitRows.firstOrNull()
    val linked = first != null && headHash != null && first.commit.hash == headHash
    val lane = if (linked) first.graph.nodeLane else 0
    val color = if (linked) first.graph.colorIndex else 0
    val workingTree = CommitTableRow.WorkingTree(
        graph = GraphRow(
            commitHash = WORKING_TREE_ROW_KEY,
            nodeLane = lane,
            colorIndex = color,
            edgesTop = emptyList(),
            edgesBottom = if (linked) listOf(GraphEdge(fromLane = lane, toLane = lane, colorIndex = color, dashed = true)) else emptyList(),
            laneCount = lane + 1,
            isWorkingTree = true
        ),
        pendingCount = state.statusEntries.size
    )
    val adjustedRows = if (linked) {
        val dashedTop = GraphEdge(fromLane = lane, toLane = lane, colorIndex = color, dashed = true)
        listOf(first.copy(graph = first.graph.copy(edgesTop = first.graph.edgesTop + dashedTop))) + commitRows.drop(1)
    } else {
        commitRows
    }
    return listOf(workingTree) + adjustedRows
}

/** The file the diff pane shows. */
data class GitViewDiffTarget(
    val path: String,
    val originalPath: String?,
    val isUntracked: Boolean,
    val isAdded: Boolean,
    val isDeleted: Boolean,
    val isSubmodule: Boolean
)

fun selectedDiffTarget(state: GitViewUiState): GitViewDiffTarget? {
    val entry = state.statusEntries.firstOrNull { candidate -> candidate.path == state.selectedStatusPath } ?: return null
    return GitViewDiffTarget(
        path = entry.path,
        originalPath = entry.originalPath,
        isUntracked = entry.isUntracked,
        isAdded = entry.isAdded,
        isDeleted = entry.isDeleted,
        isSubmodule = entry.isSubmodule
    )
}

/**
 * What the diff pane shows: the selected pending file plus the HEAD hash, so a commit (HEAD moves while the same file
 * stays selected) reloads the diff.
 */
fun diffSyncKey(state: GitViewUiState): Pair<GitViewDiffTarget?, String?> {
    return selectedDiffTarget(state = state) to state.branchInfo?.headHash
}

/** What the branch header says about the current branch and worktrees. */
sealed interface CurrentBranchWorktreeLabel {
    /** Detached HEAD or a repository without commits: no worktree pill. */
    data object None : CurrentBranchWorktreeLabel

    data object NotLocked : CurrentBranchWorktreeLabel

    data class AlsoCheckedOut(val others: List<WorktreeLocation>) : CurrentBranchWorktreeLabel
}

fun currentBranchWorktreeLabel(state: GitViewUiState): CurrentBranchWorktreeLabel {
    val branch = state.branchInfo?.takeUnless { info -> info.isDetached || info.isInitial }?.head ?: return CurrentBranchWorktreeLabel.None
    return when (val worktreeState = state.branchWorktreeStates[branch]) {
        is BranchWorktreeState.CheckedOutHereAndElsewhere -> CurrentBranchWorktreeLabel.AlsoCheckedOut(others = worktreeState.others)
        else -> CurrentBranchWorktreeLabel.NotLocked
    }
}

/** The worktrees other than the one the project is open in, for the worktree popup. */
fun otherWorktrees(state: GitViewUiState): List<WorktreeLocation> {
    val current = BranchWorktreeIndicator.comparablePath(path = state.repository.root)
    return state.worktrees.withIndex()
        .filter { (_, entry) -> !entry.isBare && BranchWorktreeIndicator.comparablePath(path = entry.path) != current }
        .map { (index, entry) -> BranchWorktreeIndicator.location(entry = entry, isMain = index == 0) }
}

fun hasPrunableWorktrees(state: GitViewUiState): Boolean {
    return state.worktrees.any { entry -> entry.isPrunable }
}

/** Shortens [name] to at most [maxChars] characters by replacing its middle with an ellipsis. */
fun middleEllipsis(name: String, maxChars: Int): String {
    if (name.length <= maxChars || maxChars < MIN_ELLIPSIS_LENGTH) {
        return name
    }
    val keep = maxChars - 1
    val head = keep / 2
    val tail = keep - head
    return name.take(head) + "…" + name.takeLast(tail)
}

private const val MIN_ELLIPSIS_LENGTH = 5