package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.git.MainBranchChooser
import com.github.fnunezkanut.bbcloud.git.PrWorktreeBranchNaming
import com.github.fnunezkanut.bbcloud.git.RebaseBackupEntry
import com.github.fnunezkanut.bbcloud.git.WorktreeEntry
import com.github.fnunezkanut.bbcloud.git.view.BranchWorktreeIndicator
import com.github.fnunezkanut.bbcloud.git.view.BranchWorktreeState
import com.github.fnunezkanut.bbcloud.git.view.CurrentWorktreeInfo
import com.github.fnunezkanut.bbcloud.git.view.GitCommitAuthor
import com.github.fnunezkanut.bbcloud.git.view.GitLogCommit
import com.github.fnunezkanut.bbcloud.git.view.GitRefDecoration
import com.github.fnunezkanut.bbcloud.git.view.GitRefEntry
import com.github.fnunezkanut.bbcloud.git.view.GitRefKind
import com.github.fnunezkanut.bbcloud.git.view.GitRemoteProvider
import com.github.fnunezkanut.bbcloud.git.view.GitStageState
import com.github.fnunezkanut.bbcloud.git.view.GitStashEntry
import com.github.fnunezkanut.bbcloud.git.view.GitStatusBranchInfo
import com.github.fnunezkanut.bbcloud.git.view.GitStatusEntry
import com.github.fnunezkanut.bbcloud.git.view.GraphEdge
import com.github.fnunezkanut.bbcloud.git.view.GraphEdgeLineStyle
import com.github.fnunezkanut.bbcloud.git.view.GraphHeadLead
import com.github.fnunezkanut.bbcloud.git.view.GraphLayoutState
import com.github.fnunezkanut.bbcloud.git.view.GraphRow
import com.github.fnunezkanut.bbcloud.git.view.HistoryOrder
import com.github.fnunezkanut.bbcloud.git.view.HistoryScope
import com.github.fnunezkanut.bbcloud.git.view.RemoteRefNode
import com.github.fnunezkanut.bbcloud.git.view.RemoteRefTree
import com.github.fnunezkanut.bbcloud.git.view.WorktreeLocation

/** The collapsible sections of the sidebar. */
enum class SidebarSection {
    PULL_REQUESTS,
    LOCAL,
    REMOTES,
    TAGS,
    STASHES,
    REBASE_BACKUPS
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

/** Everything the `visual.git` tab shows. */
data class GitViewUiState(
    val repository: GitViewRepository,
    val loading: Boolean = true,
    /** True while the automatic open/focus fetch runs; the options bar shows its progress indicator. */
    val backgroundFetchInProgress: Boolean = false,
    val loadingMore: Boolean = false,
    val errorMessage: String? = null,
    val infoMessage: String? = null,
    val isStale: Boolean = false,
    val historyScope: HistoryScope = HistoryScope(includeRemotes = false),
    /** The order of the history: date order by default, or ancestor order; an IDE-wide preference. */
    val historyOrder: HistoryOrder = HistoryOrder.DATE,
    /** True when the commit table shows the Commit (short hash) column; an IDE-wide preference, default true. */
    val showCommitHashes: Boolean = true,
    /** The persisted widths of the commit table; Commit keeps its width while its column is hidden. */
    val commitTableLayout: GitViewCommitTableLayout = GitViewCommitTableLayout(),
    val commits: List<GitLogCommit> = emptyList(),
    val graphRows: List<GraphRow> = emptyList(),
    /** The lane the layout opened for the Uncommitted changes row; null when HEAD is unknown or not in the first page. */
    val graphHeadLead: GraphHeadLead? = null,
    /** The hashes of the commits on a local branch that no remote branch contains; their graph nodes are hollow. */
    val unpushedHashes: Set<String> = emptySet(),
    /** The hashes of the commits that are on a remote-tracking branch but no local branch; their graph lanes are dashed. */
    val remoteOnlyHashes: Set<String> = emptySet(),
    val canLoadMore: Boolean = false,
    val highlightedCommitHash: String? = null,
    /**
     * The commit row where a Shift+click range starts; null for a single selection. The selection is every commit row
     * between this anchor and [highlightedCommitHash] in [commits] order. Never set while [workingTreeSelected].
     */
    val commitSelectionAnchorHash: String? = null,
    /**
     * True when the Uncommitted changes row is the selection; the changes view (pending files, diff and commit panel)
     * shows only then. Never true together with a highlighted commit.
     */
    val workingTreeSelected: Boolean = false,
    val remoteNames: List<String> = emptyList(),
    val remoteProvider: GitRemoteProvider = GitRemoteProvider.OTHER,
    /** The push URLs by remote, shown in the native Push dialog. */
    val remotePushUrls: Map<String, String> = emptyMap(),
    val refs: List<GitRefEntry> = emptyList(),
    val stashes: List<GitStashEntry> = emptyList(),
    val sidebarFilter: String = "",
    val collapsedSidebarSections: Set<SidebarSection> = setOf(SidebarSection.PULL_REQUESTS, SidebarSection.TAGS, SidebarSection.REMOTES),
    /**
     * The open pull requests of the Bitbucket repository for the Pull Requests sidebar section; Hidden without a
     * Bitbucket remote.
     */
    val pullRequests: SidebarPullRequestsState = SidebarPullRequestsState.Hidden,
    /**
     * The pull request whose click feedback (spinner and row highlight) is shown; null when no feedback is active.
     */
    val openingPullRequestId: Long? = null,
    /** The paths (`Path.toString()`) of the collapsed worktree nodes of the Local section; not persisted. */
    val collapsedWorktreePaths: Set<String> = emptySet(),
    val branchInfo: GitStatusBranchInfo? = null,
    val operationState: GitOperationState = GitOperationState.NONE,
    val worktrees: List<WorktreeEntry> = emptyList(),
    val branchWorktreeStates: Map<String, BranchWorktreeState> = emptyMap(),
    val currentWorktree: CurrentWorktreeInfo? = null,
    val statusEntries: List<GitStatusEntry> = emptyList(),
    val selectedStatusPath: String? = null,
    /** The hunks of [selectedStatusPath]; [FileHunksState.None] while the changes view is hidden. */
    val fileHunks: FileHunksState = FileHunksState.None,
    val stagingInProgress: Boolean = false,
    val pruneInProgress: Boolean = false,
    val branchDeletionInProgress: Boolean = false,
    /** True while a remote branch is being deleted, so a second delete is ignored. */
    val remoteBranchDeletionInProgress: Boolean = false,
    val tagDeletionInProgress: Boolean = false,
    /** True while a branch is being created, so a second request is ignored. */
    val branchCreationInProgress: Boolean = false,
    /** True while a local branch is being renamed, so a second request is ignored. */
    val branchRenameInProgress: Boolean = false,
    /** True while a local branch's upstream is being set, so a second request is ignored. */
    val upstreamSetInProgress: Boolean = false,
    /** True while a tag is being created (and optionally pushed), so a second request is ignored. */
    val tagCreationInProgress: Boolean = false,
    /** True while a squash (and its tag moves and optional force push) runs. */
    val squashInProgress: Boolean = false,
    /** True while Undo squash runs. */
    val squashUndoInProgress: Boolean = false,
    /** The last squash that can still be undone; see [SquashUndo]. */
    val squashUndo: SquashUndo? = null,
    /** True while a local branch checkout is being confirmed or run, so a second request is ignored. */
    val branchCheckoutInProgress: Boolean = false,
    /** True while a branch is being attached to a new work tree, so a second request is ignored. */
    val worktreeAttachInProgress: Boolean = false,
    /** True while a branch is being detached from its work tree, so concurrent work tree writes are ignored. */
    val worktreeDetachInProgress: Boolean = false,
    /** The work tree paths (`Path.toString()`) whose window Open in Another Window is opening now. */
    val worktreeWindowOpeningPaths: Set<String> = emptySet(),
    /** True while a stash is being applied (and deleted), so a second apply is ignored. */
    val stashApplyInProgress: Boolean = false,
    /** True while a stash is being deleted, so a second delete is ignored. */
    val stashDeletionInProgress: Boolean = false,
    /** True while a stash is being created, so a second stash is ignored. */
    val stashInProgress: Boolean = false,
    /** The snapshots of "Rebase onto latest with AI" in `refs/diffy/backups`, newest first. */
    val rebaseBackups: List<RebaseBackupEntry> = emptyList(),
    /** The head ref of the selected row of the Rebase Backups section; null when no row is selected. */
    val selectedRebaseBackupRef: String? = null,
    /** The source branches of the open pull requests of [rebaseBackups], by pull request id, when Bitbucket knows them. */
    val rebaseBackupSourceBranches: Map<Long, String> = emptyMap(),
    /** True while a rollback to a rebase backup runs, so a second rollback and other writes are ignored. */
    val rebaseBackupRollbackInProgress: Boolean = false,
    /** True while the native Push dialog's request runs. */
    val pushInProgress: Boolean = false,
    /** True while the toolbar Pull runs, so a second pull is ignored and other writes can wait for it. */
    val pullInProgress: Boolean = false,
    val commitAuthor: GitCommitAuthor? = null,
    /** The Bitbucket identity of each commit author that matched; empty without a Bitbucket remote. */
    val authorMatches: Map<GitViewAuthor, GitViewAuthorMatch> = emptyMap(),
    /** Bumped each time an author avatar finishes loading, so the table re-reads the loaded icons. */
    val authorAvatarRevision: Int = 0,
    val commitMessage: String = "",
    val pushAfterCommit: Boolean = false,
    val commitInProgress: Boolean = false,
    /** True while kiro-cli is set up and logged in, so the commit panel offers "Generate commit message with Kiro". */
    val kiroCommitMessageAvailable: Boolean = false,
    /** True while Kiro writes a commit message; the message box is read-only meanwhile. */
    val commitMessageGenerating: Boolean = false,
    /** True while the commit author setting is being written to the repository config. */
    val commitAuthorUpdateInProgress: Boolean = false,
    /** The files and message of the highlighted commit; [CommitDetailState.None] while no commit is highlighted. */
    val commitDetail: CommitDetailState = CommitDetailState.None,
    val selectedCommitFilePath: String? = null
)

/** The bottom area shows the changes view while the Uncommitted changes row is selected. A selected commit shows its detail instead (see [commitDetailVisible]). */
fun changesViewVisible(state: GitViewUiState): Boolean {
    return state.workingTreeSelected
}

/**
 * True when the bottom area has useful content: the selected commit's detail, the multi-commit selection summary, or
 * the selected changes view while the working tree has pending files. A clean working tree has no bottom content,
 * even if its selection is still active.
 */
fun bottomAreaVisible(state: GitViewUiState): Boolean {
    return commitDetailVisible(state = state) || multiCommitSelectionVisible(state = state) ||
        (changesViewVisible(state = state) && state.statusEntries.isNotEmpty())
}

/** The commit panel shows while the working tree has pending files, or while a commit is running. */
fun commitPanelVisible(state: GitViewUiState): Boolean {
    return state.statusEntries.isNotEmpty() || state.commitInProgress
}

/** True when the commit author dialog may open: the author was read, and no commit or author update is running. */
fun commitAuthorSettingsAvailable(state: GitViewUiState): Boolean {
    return state.commitAuthor != null && !state.commitInProgress && !state.commitAuthorUpdateInProgress
}

/** Why the Commit button is disabled. */
enum class CommitBlocker {
    IN_PROGRESS,
    CONFLICTS,
    REBASING,
    NOTHING_STAGED,
    EMPTY_MESSAGE,
    NO_AUTHOR
}

/** The first reason the commit cannot run, or null when Commit is enabled. */
fun commitBlocker(state: GitViewUiState): CommitBlocker? {
    return when {
        state.commitInProgress || state.stagingInProgress || state.commitAuthorUpdateInProgress ||
            state.squashInProgress || state.squashUndoInProgress || state.commitMessageGenerating -> CommitBlocker.IN_PROGRESS
        state.statusEntries.any { entry -> entry.isConflicted } -> CommitBlocker.CONFLICTS
        state.operationState == GitOperationState.REBASING -> CommitBlocker.REBASING
        state.statusEntries.none { entry -> entry.stageState != GitStageState.UNSTAGED } -> CommitBlocker.NOTHING_STAGED
        state.commitMessage.isBlank() -> CommitBlocker.EMPTY_MESSAGE
        state.commitAuthor?.let { author -> author.name.isBlank() || author.email.isBlank() } == true -> CommitBlocker.NO_AUTHOR
        else -> null
    }
}

/**
 * True when "Generate commit message with Kiro" can be clicked: Kiro is available, something is staged and no other
 * write runs. Also true while a message is being written, so the same button can stop it.
 */
fun commitMessageGenerationEnabled(state: GitViewUiState): Boolean {
    return state.kiroCommitMessageAvailable && stagedFileCount(state = state) > 0 && !state.commitInProgress &&
        !state.stagingInProgress && !state.commitAuthorUpdateInProgress && !state.squashInProgress && !state.squashUndoInProgress
}

/** How many pending files are checked (fully or partially staged) and would go into the next commit. */
fun stagedFileCount(state: GitViewUiState): Int {
    return state.statusEntries.count { entry -> entry.stageState != GitStageState.UNSTAGED }
}

/**
 * Stash is available only on the Uncommitted changes row with at least one checked (staged or partially staged)
 * file that is not conflicted and not a submodule. Only those files are stashed.
 */
fun stashAvailable(state: GitViewUiState): Boolean {
    return state.workingTreeSelected && pendingFileSelection(state = state).stashable.isNotEmpty()
}

/** The author line of the commit panel, or null when the name or email is missing. */
fun commitAuthorLabel(author: GitCommitAuthor?): String? {
    if (author == null || author.name.isBlank() || author.email.isBlank()) {
        return null
    }
    return "${author.name} <${author.email}>"
}

/** Where "Push changes immediately" pushes: [label] is shown in the checkbox, e.g. `origin/1.20.0`. */
data class PushTarget(val remote: String, val branch: String, val setUpstream: Boolean) {
    val label: String
        get() = "$remote/$branch"
}

fun pushTarget(state: GitViewUiState): PushTarget? {
    val info = state.branchInfo ?: return null
    val head = info.head
    if (info.isDetached || head == null || state.remoteNames.isEmpty()) {
        return null
    }
    val upstream = info.upstream
    val currentRef = state.refs.firstOrNull { ref -> ref.kind == GitRefKind.LOCAL && ref.isHead }
    if (currentRef?.upstreamRemote != null) {
        val remote = state.remoteNames.firstOrNull { name -> name == currentRef.upstreamRemote }
        val branch = currentRef.upstreamBranch
        if (remote != null && branch != null) {
            return nonAliasPushTarget(target = PushTarget(remote = remote, branch = branch, setUpstream = false))
        }
    } else if (upstream != null) {
        val remote = state.remoteNames.firstOrNull { name -> upstream.startsWith("$name/") }
        if (remote != null) {
            return nonAliasPushTarget(
                target = PushTarget(remote = remote, branch = upstream.removePrefix("$remote/"), setUpstream = false)
            )
        }
    }
    val remote = if ("origin" in state.remoteNames) "origin" else state.remoteNames.first()
    return nonAliasPushTarget(target = PushTarget(remote = remote, branch = head, setUpstream = true))
}

/**
 * Returns [target] unless it would create or update a separate local pull request review branch on the remote.
 * The upstream is the normal target of an alias; a same-named alias target is always refused.
 */
private fun nonAliasPushTarget(target: PushTarget?): PushTarget? {
    if (target == null) {
        return null
    }
    if (PrWorktreeBranchNaming.isAnyPullRequestAlias(branchName = target.branch)) {
        return null
    }
    return target
}

/** False when pushing is impossible. */
fun pushAllowed(state: GitViewUiState): Boolean {
    if (pushTarget(state = state) == null) {
        return false
    }
    return state.branchInfo != null
}

/** False while a push or pull runs or when there is no remote or local branch to push. */
fun pushAvailable(state: GitViewUiState): Boolean {
    return !state.pushInProgress && !state.pullInProgress && !state.branchRenameInProgress &&
        !state.squashInProgress && !state.squashUndoInProgress &&
        state.remoteNames.isNotEmpty() && state.refs.any { ref -> ref.kind == GitRefKind.LOCAL }
}

/** False while a pull or push runs. An unclear target is still clickable because the IntelliJ Pull dialog is useful. */
fun pullAvailable(state: GitViewUiState): Boolean {
    return !state.pullInProgress && !state.pushInProgress && !state.squashInProgress && !state.squashUndoInProgress
}

/** The change kind of a file row, which selects its icon and color. */
enum class PendingFileIconKind {
    ADDED,
    MODIFIED,
    DELETED,
    RENAMED,
    CONFLICTED
}

fun pendingFileIconKind(entry: GitStatusEntry): PendingFileIconKind {
    return when {
        entry.isConflicted -> PendingFileIconKind.CONFLICTED
        entry.isDeleted -> PendingFileIconKind.DELETED
        entry.isAdded -> PendingFileIconKind.ADDED
        entry.isRenamed -> PendingFileIconKind.RENAMED
        else -> PendingFileIconKind.MODIFIED
    }
}

/** The sidebar lists after the filter is applied. */
data class SidebarContent(
    val localWorktrees: List<LocalWorktreeNode>,
    val tags: List<GitRefEntry>,
    val remoteTree: List<RemoteRefNode>,
    val stashes: List<GitStashEntry>,
    val rebaseBackups: List<RebaseBackupEntry>,
    val pullRequests: List<SidebarPullRequest>
)

fun filteredSidebar(state: GitViewUiState): SidebarContent {
    val filter = state.sidebarFilter.trim()
    val matches = { text: String -> filter.isEmpty() || text.contains(filter, ignoreCase = true) }
    val byName = compareBy<GitRefEntry, String>(String.CASE_INSENSITIVE_ORDER) { ref -> ref.shortName }
    val pullRequestsState = state.pullRequests
    return SidebarContent(
        localWorktrees = localWorktreeTree(
            refs = state.refs,
            worktrees = state.worktrees,
            repositoryRoot = state.repository.root,
            filter = filter
        ),
        tags = state.refs.filter { ref -> ref.kind == GitRefKind.TAG && matches(ref.shortName) }.sortedWith(byName.reversed()),
        remoteTree = RemoteRefTree.build(remoteRefs = state.refs.filter { ref -> ref.kind == GitRefKind.REMOTE && matches(ref.shortName) }),
        stashes = state.stashes.filter { stash -> matches(stash.message) || matches(stash.selector) },
        rebaseBackups = state.rebaseBackups.filter { backup -> matches("PR #${backup.pullRequestId}") },
        pullRequests = when (pullRequestsState) {
            is SidebarPullRequestsState.Loaded -> {
                pullRequestsState.pullRequests.filter { pullRequest ->
                    matches(sidebarPullRequestLabel(pullRequest = pullRequest))
                }
            }
            else -> {
                emptyList()
            }
        }
    )
}

/** The only visibility rule of the Pull Requests sidebar section. */
fun pullRequestsSectionVisible(state: GitViewUiState): Boolean {
    return state.pullRequests !is SidebarPullRequestsState.Hidden
}

/**
 * The short names of the local branches that have no branch on a remote: no upstream, an upstream that was deleted
 * on the remote, or no remote branch of the same name when there is no upstream.
 */
fun localBranchesMissingOnRemote(refs: List<GitRefEntry>): Set<String> {
    val remoteRefs = refs.filter { ref -> ref.kind == GitRefKind.REMOTE }
    val remoteShortNames = remoteRefs.map { ref -> ref.shortName }.toSet()
    val remoteBranchNames = remoteRefs.mapNotNull { ref -> remoteBranchName(ref = ref) }.toSet()
    return refs
        .filter { ref -> ref.kind == GitRefKind.LOCAL }
        .filter { ref ->
            val upstream = ref.upstream
            if (upstream != null) {
                upstream !in remoteShortNames
            } else {
                ref.shortName !in remoteBranchNames
            }
        }
        .map { ref -> ref.shortName }
        .toSet()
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

/** The reserved color of a ref chip: green for the main line, purple for the selected branch. */
enum class RefChipTint {
    DEFAULT,
    TRUNK,
    SELECTED
}

/** One ref chip. [isLockedByOtherWorktree] is set for a local branch that another worktree has checked out. */
data class RefChip(
    val kind: RefChipKind,
    val label: String,
    val isHead: Boolean,
    val isLockedByOtherWorktree: Boolean,
    val tint: RefChipTint = RefChipTint.DEFAULT
)

/**
 * The chips of a commit: the HEAD branch first, then local branches, tags, remote branches, and remote HEADs last.
 * Main branch chips are green and, when [selected] is true, the chips of the selected branch run are purple.
 */
fun refChipsFor(commit: GitLogCommit, branchWorktreeStates: Map<String, BranchWorktreeState>, selected: Boolean = false): List<RefChip> {
    val chips = commit.decorations.mapNotNull { decoration ->
        when (decoration) {
            GitRefDecoration.Head -> {
                RefChip(
                    kind = RefChipKind.HEAD,
                    label = "HEAD",
                    isHead = true,
                    isLockedByOtherWorktree = false,
                    tint = if (selected) RefChipTint.SELECTED else RefChipTint.DEFAULT
                )
            }
            is GitRefDecoration.LocalBranch -> {
                RefChip(
                    kind = RefChipKind.LOCAL_BRANCH,
                    label = decoration.name,
                    isHead = decoration.isHead,
                    isLockedByOtherWorktree = branchWorktreeStates[decoration.name] is BranchWorktreeState.LockedByOtherWorktree,
                    tint = branchTint(branchName = decoration.name, selected = selected)
                )
            }
            is GitRefDecoration.Tag -> {
                RefChip(
                    kind = RefChipKind.TAG,
                    label = decoration.name,
                    isHead = false,
                    isLockedByOtherWorktree = false
                )
            }
            is GitRefDecoration.RemoteBranch -> {
                RefChip(
                    kind = RefChipKind.REMOTE_BRANCH,
                    label = "${decoration.remote}/${decoration.name}",
                    isHead = false,
                    isLockedByOtherWorktree = false,
                    tint = branchTint(branchName = decoration.name, selected = selected)
                )
            }
            is GitRefDecoration.RemoteHead -> {
                RefChip(
                    kind = RefChipKind.REMOTE_HEAD,
                    label = "${decoration.remote}/HEAD",
                    isHead = false,
                    isLockedByOtherWorktree = false
                )
            }
            GitRefDecoration.Stash -> {
                null
            }
        }
    }
    return chips.sortedBy { chip -> chipOrder(chip = chip) }
}

/** Main branches win over the selection tint; a branch of the selected run is purple. */
private fun branchTint(branchName: String, selected: Boolean): RefChipTint {
    return when {
        MainBranchChooser.isMainBranchName(branchName = branchName) -> RefChipTint.TRUNK
        selected -> RefChipTint.SELECTED
        else -> RefChipTint.DEFAULT
    }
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
 * The lane run that carries the selection overlay. The highlighted commit's run wins while it is loaded, then the
 * checked-out branch: its lead lane when the layout opened one, otherwise the loaded HEAD row. Null when no run is
 * known or the row was built outside the layout.
 */
fun selectedSegment(state: GitViewUiState): Int? {
    val highlightedHash = state.highlightedCommitHash
    if (highlightedHash != null) {
        val highlightedRow = loadedGraphRow(state = state, hash = highlightedHash)
        if (highlightedRow != null) {
            return highlightedRow.segmentId.takeIf { segment -> segment != GraphLayoutState.NO_SEGMENT }
        }
    }
    val lead = state.graphHeadLead
    if (lead != null) {
        return lead.segmentId.takeIf { segment -> segment != GraphLayoutState.NO_SEGMENT }
    }
    val headHash = state.branchInfo?.headHash ?: return null
    val headRow = loadedGraphRow(state = state, hash = headHash) ?: return null
    return headRow.segmentId.takeIf { segment -> segment != GraphLayoutState.NO_SEGMENT }
}

/** The graph row loaded for [hash], matched against the commit list so stale graph rows are ignored. */
private fun loadedGraphRow(state: GitViewUiState, hash: String): GraphRow? {
    val index = state.commits.indexOfFirst { commit -> commit.hash == hash }
    if (index < 0) {
        return null
    }
    return state.graphRows.getOrNull(index)?.takeIf { row -> row.commitHash == hash }
}

/**
 * Recolors the selected lane run purple. The main line keeps its green nodes and edges, and rows without a selected
 * node or edge keep their identity, so a selection change only copies the rows it actually recolors.
 */
private fun withSelection(graph: GraphRow, segment: Int?): GraphRow {
    if (segment == null || segment == GraphLayoutState.NO_SEGMENT) {
        return graph
    }
    val selectNode = graph.segmentId == segment && graph.colorIndex != GraphLayoutState.TRUNK_COLOR_INDEX
    val edgesTop = selectedEdges(edges = graph.edgesTop, segment = segment)
    val edgesBottom = selectedEdges(edges = graph.edgesBottom, segment = segment)
    if (!selectNode && edgesTop === graph.edgesTop && edgesBottom === graph.edgesBottom) {
        return graph
    }
    return graph.copy(
        colorIndex = if (selectNode) GraphLayoutState.SELECTED_COLOR_INDEX else graph.colorIndex,
        edgesTop = edgesTop,
        edgesBottom = edgesBottom
    )
}

/** Recolors the edges of the selected lane run, except the green main line edges; returns the same list when unchanged. */
private fun selectedEdges(edges: List<GraphEdge>, segment: Int): List<GraphEdge> {
    var changed = false
    val selected = edges.map { edge ->
        if (edge.segmentId == segment && !edge.isTrunk && edge.colorIndex != GraphLayoutState.TRUNK_COLOR_INDEX) {
            changed = true
            edge.copy(colorIndex = GraphLayoutState.SELECTED_COLOR_INDEX)
        } else {
            edge
        }
    }
    return if (changed) selected else edges
}

/**
 * The commit table rows. The layout opens a lead lane next to the main line for the checked-out commit, so the
 * "Uncommitted changes" row sits on that lane and the layout's dotted lead edges link it to HEAD through any newer
 * unrelated commits. A clean working tree removes those dotted edges but keeps the lane. Without a lead lane the row
 * falls back to the HEAD lane when HEAD is the first commit row, and to lane 0 without a line otherwise.
 *
 * The selected lane run is recolored purple by an overlay; the main line stays green. A click never rebuilds the
 * layout.
 */
fun tableRows(state: GitViewUiState): List<CommitTableRow> {
    val selectedSegment = selectedSegment(state = state)
    val commitRows = state.commits.zip(state.graphRows) { commit, graph ->
        val marked = if (state.unpushedHashes.isEmpty()) graph else graph.copy(isUnpushed = commit.hash in state.unpushedHashes)
        CommitTableRow.Commit(commit = commit, graph = withSelection(graph = marked, segment = selectedSegment))
    }
    if (state.statusEntries.isEmpty()) {
        return withoutHeadLead(rows = commitRows)
    }
    val lead = state.graphHeadLead
    if (lead != null) {
        val workingTree = withSelection(
            graph = leadWorkingTreeRow(lead = lead, pendingCount = state.statusEntries.size).graph,
            segment = selectedSegment
        )
        return listOf(CommitTableRow.WorkingTree(graph = workingTree, pendingCount = state.statusEntries.size)) + commitRows
    }
    return fallbackWorkingTreeRows(state = state, commitRows = commitRows, selectedSegment = selectedSegment)
}

/** Removes the layout's lead edges, copying only the rows that have one; the lane itself stays reserved. */
private fun withoutHeadLead(rows: List<CommitTableRow.Commit>): List<CommitTableRow.Commit> {
    var changed = false
    val stripped = rows.map { row ->
        val edgesTop = row.graph.edgesTop.filterNot { edge -> edge.isHeadLead }
        val edgesBottom = row.graph.edgesBottom.filterNot { edge -> edge.isHeadLead }
        if (edgesTop.size == row.graph.edgesTop.size && edgesBottom.size == row.graph.edgesBottom.size) {
            row
        } else {
            changed = true
            row.copy(graph = row.graph.copy(edgesTop = edgesTop, edgesBottom = edgesBottom))
        }
    }
    return if (changed) stripped else rows
}

/** The Uncommitted changes row on the lead lane, with the dotted edge that joins the layout's lead edges. */
private fun leadWorkingTreeRow(lead: GraphHeadLead, pendingCount: Int): CommitTableRow.WorkingTree {
    val edge = GraphEdge(
        fromLane = lead.lane,
        toLane = lead.lane,
        colorIndex = lead.colorIndex,
        lineStyle = GraphEdgeLineStyle.DOTTED,
        isHeadLead = true,
        segmentId = lead.segmentId
    )
    val graph = GraphRow(
        commitHash = WORKING_TREE_ROW_KEY,
        nodeLane = lead.lane,
        colorIndex = lead.colorIndex,
        edgesTop = emptyList(),
        edgesBottom = listOf(edge),
        laneCount = lead.lane + 1,
        isWorkingTree = true,
        segmentId = lead.segmentId
    )
    return CommitTableRow.WorkingTree(graph = graph, pendingCount = pendingCount)
}

/**
 * The Uncommitted changes rows when the layout has no lead: link to HEAD only when it is the first commit row, and
 * otherwise sit on lane 0 without a line. The node and its dotted line are purple while the checked-out branch is the
 * selected run; otherwise they take the HEAD row color, or palette index 0 when HEAD is not loaded.
 */
private fun fallbackWorkingTreeRows(state: GitViewUiState, commitRows: List<CommitTableRow.Commit>, selectedSegment: Int?): List<CommitTableRow> {
    val headHash = state.branchInfo?.headHash
    val first = commitRows.firstOrNull()
    val linked = first != null && headHash != null && first.commit.hash == headHash
    val lane = if (linked) first.graph.nodeLane else 0
    val headRow = commitRows.firstOrNull { row -> headHash != null && row.commit.hash == headHash }
    val headSelected = state.highlightedCommitHash == null ||
        (selectedSegment != null && headRow != null && headRow.graph.segmentId == selectedSegment)
    val color = when {
        headSelected -> GraphLayoutState.SELECTED_COLOR_INDEX
        headRow != null -> headRow.graph.colorIndex
        else -> 0
    }
    val workingTree = CommitTableRow.WorkingTree(
        graph = GraphRow(
            commitHash = WORKING_TREE_ROW_KEY,
            nodeLane = lane,
            colorIndex = color,
            edgesTop = emptyList(),
            edgesBottom = if (linked) {
                listOf(GraphEdge(fromLane = lane, toLane = lane, colorIndex = color, lineStyle = GraphEdgeLineStyle.DOTTED))
            } else {
                emptyList()
            },
            laneCount = lane + 1,
            isWorkingTree = true,
            segmentId = headRow?.graph?.segmentId ?: GraphLayoutState.NO_SEGMENT
        ),
        pendingCount = state.statusEntries.size
    )
    val adjustedRows = if (linked) {
        val dottedTop = GraphEdge(fromLane = lane, toLane = lane, colorIndex = color, lineStyle = GraphEdgeLineStyle.DOTTED)
        listOf(first.copy(graph = first.graph.copy(edgesTop = first.graph.edgesTop + dottedTop))) + commitRows.drop(1)
    } else {
        commitRows
    }
    return listOf(workingTree) + adjustedRows
}

/** The diff chain for a double-clicked pending file: the items that have a diff, in list order, and the index of the selected file in it. */
data class GitViewDiffChain<T>(val items: List<T>, val selectedIndex: Int)

/**
 * Maps every pending file to its diff item with [itemFor] (null when the file has no diff), keeps the list order, and
 * returns the position of [selectedPath]. Returns null when [selectedPath] has no diff item.
 */
fun <T> pendingDiffChain(entries: List<GitStatusEntry>, selectedPath: String, itemFor: (GitStatusEntry) -> T?): GitViewDiffChain<T>? {
    return diffChain(entries = entries, selectedPath = selectedPath, pathOf = { entry -> entry.path }, itemFor = itemFor)
}

/** The shared body of the pending and committed diff chains: [itemFor] gives the diff item of an entry, or null when it has none. */
fun <E, T> diffChain(entries: List<E>, selectedPath: String, pathOf: (E) -> String, itemFor: (E) -> T?): GitViewDiffChain<T>? {
    val items = mutableListOf<T>()
    var selectedIndex = -1
    entries.forEach { entry ->
        val item = itemFor(entry) ?: return@forEach
        if (pathOf(entry) == selectedPath) {
            selectedIndex = items.size
        }
        items.add(item)
    }
    if (selectedIndex < 0) {
        return null
    }
    return GitViewDiffChain(items = items, selectedIndex = selectedIndex)
}

/** What the branch header says about the current branch and worktrees. */
sealed interface CurrentBranchWorktreeLabel {
    /** Detached HEAD, a repository without commits, or a branch no other worktree has checked out: no worktree pill. */
    data object None : CurrentBranchWorktreeLabel

    data class AlsoCheckedOut(val others: List<WorktreeLocation>) : CurrentBranchWorktreeLabel
}

fun currentBranchWorktreeLabel(state: GitViewUiState): CurrentBranchWorktreeLabel {
    val branch = state.branchInfo?.takeUnless { info -> info.isDetached || info.isInitial }?.head ?: return CurrentBranchWorktreeLabel.None
    return when (val worktreeState = state.branchWorktreeStates[branch]) {
        is BranchWorktreeState.CheckedOutHereAndElsewhere -> CurrentBranchWorktreeLabel.AlsoCheckedOut(others = worktreeState.others)
        else -> CurrentBranchWorktreeLabel.None
    }
}

/**
 * True when the branch header row has something to say: an operation in progress, a branch that another worktree has
 * checked out too, or a work tree folder that is missing. The branch, its sync state and the current work tree are shown
 * in the sidebar.
 */
fun branchHeaderVisible(state: GitViewUiState): Boolean {
    return state.operationState != GitOperationState.NONE ||
        currentBranchWorktreeLabel(state = state) != CurrentBranchWorktreeLabel.None ||
        hasPrunableWorktrees(state = state)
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