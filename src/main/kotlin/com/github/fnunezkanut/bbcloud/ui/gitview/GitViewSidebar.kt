@file:Suppress("ktlint:standard:function-naming")
@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.github.fnunezkanut.bbcloud.ui.gitview

import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.ContextMenuState
import androidx.compose.foundation.LocalContextMenuRepresentation
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.git.MainBranchChooser
import com.github.fnunezkanut.bbcloud.git.RebaseBackupEntry
import com.github.fnunezkanut.bbcloud.git.view.GitLogCommit
import com.github.fnunezkanut.bbcloud.git.view.GitRefEntry
import com.github.fnunezkanut.bbcloud.git.view.GitRemoteProvider
import com.github.fnunezkanut.bbcloud.git.view.GitStashEntry
import com.github.fnunezkanut.bbcloud.git.view.RemoteRefNode
import com.github.fnunezkanut.bbcloud.git.view.isRemoteHead
import com.github.fnunezkanut.bbcloud.git.view.remoteBranchName
import com.github.fnunezkanut.bbcloud.ui.components.DiffyPluginIcons
import com.github.fnunezkanut.bbcloud.ui.components.DiffyTooltip
import com.github.fnunezkanut.bbcloud.ui.components.contextHelpForeground
import com.github.fnunezkanut.bbcloud.ui.components.panelBackground
import com.github.fnunezkanut.bbcloud.ui.components.treeInactiveSelectionBackground
import kotlinx.datetime.TimeZone
import org.jetbrains.jewel.bridge.retrieveColor
import org.jetbrains.jewel.foundation.ExperimentalJewelApi
import org.jetbrains.jewel.foundation.theme.JewelTheme
import org.jetbrains.jewel.ui.Orientation
import org.jetbrains.jewel.ui.component.CircularProgressIndicator
import org.jetbrains.jewel.ui.component.ContextMenuItemOption
import org.jetbrains.jewel.ui.component.ContextMenuRepresentation
import org.jetbrains.jewel.ui.component.Divider
import org.jetbrains.jewel.ui.component.Icon
import org.jetbrains.jewel.ui.component.Link
import org.jetbrains.jewel.ui.component.Text
import org.jetbrains.jewel.ui.component.TextField
import org.jetbrains.jewel.ui.component.VerticallyScrollableContainer
import org.jetbrains.jewel.ui.icon.IconKey
import org.jetbrains.jewel.ui.icons.AllIconsKeys
import java.nio.file.Path
import kotlin.time.Clock

private val ROW_INDENT: Dp = 14.dp

/** The fill of a sidebar row. The context menu fill wins over the other transient row highlights. */
internal enum class SidebarRowBackground {
    DEFAULT,
    SELECTED,
    CONTEXT_MENU
}

/** Picks a sidebar row fill, keeping the row that opened a context menu highlighted while the menu is open. */
internal fun sidebarRowBackground(highlighted: Boolean, contextMenuOpen: Boolean): SidebarRowBackground {
    return when {
        contextMenuOpen -> SidebarRowBackground.CONTEXT_MENU
        highlighted -> SidebarRowBackground.SELECTED
        else -> SidebarRowBackground.DEFAULT
    }
}

/** The two compare entries of the branch and commit context menus, in the same order everywhere. */
internal fun MutableList<ContextMenuItem>.addCompareWithMainItems(onCompare: (CompareWithMainMode) -> Unit) {
    add(
        ContextMenuItemOption(
            icon = AllIconsKeys.Actions.Diff,
            actionType = null,
            label = DiffyBundle.message("gitView.compareMain.menu"),
            action = { onCompare(CompareWithMainMode.SINCE_BRANCHING) }
        )
    )
    add(
        ContextMenuItemOption(
            icon = AllIconsKeys.Diff.Compare3LeftRight,
            actionType = null,
            label = DiffyBundle.message("gitView.compareMainTip.menu"),
            action = { onCompare(CompareWithMainMode.WITH_MAIN_TIP) }
        )
    )
}

/**
 * The sidebar: Pull Requests, Local, Remotes, Tags, Stashes and Rebase Backups, each collapsible, with a name filter
 * at the top. The list shows the IDE's vertical scrollbar when it is longer than the pane. Pull
 * Requests is shown only for a repository with a Bitbucket remote; it starts collapsed and loads the first time it is
 * expanded. It lists the open pull requests, newest updated first, and clicking one opens it in its own PR work tree
 * window. The clicked row is highlighted and shows a spinner for five seconds. The row of the pull request whose work
 * tree this window is open in has a blue dot. Local lists the
 * worktrees (the main one first) with the branch each has checked out; the branches no worktree has checked out sit
 * under the main worktree. Clicking a local branch highlights its tip commit in the commit table; double-clicking it
 * checks it out in this worktree after any required confirmation, and a branch held by another worktree shows a
 * locked warning instead. While a merge, rebase, cherry-pick or revert is in progress, double-clicking only
 * highlights the tip. Clicking a worktree collapses or expands it;
 * clicking a stash asks to apply it; clicking any other entry also highlights its commit in the commit table. The
 * Remotes header shows the icon of the hosting service when every
 * remote is on it. Right-clicking a local branch offers Checkout (disabled for the current branch, while a checkout
 * or work tree detach runs, and while a merge, rebase, cherry-pick or revert is in progress), Copy Branch Name, Branch (unless a merge,
 * rebase, cherry-pick or revert is in progress), Create Tag (under the same availability rule), Create Pull Request,
 * Compare with main and Compare with main tip (both hidden for `main`, `master` and `<remote>/HEAD`), Attach to Work
 * Tree (or Detach from Work Tree when a linked work tree holds the branch; disabled while a merge,
 * rebase, cherry-pick or revert is in progress) and, for a branch no existing worktree has checked out, Delete Branch.
 * Rename Branch sits directly above Delete Branch. It is hidden for `main` and `master`; for every other local
 * branch it is shown disabled while a merge, rebase, cherry-pick or revert is in progress, while another branch
 * write runs, and for a branch checked out by a pull request work tree.
 * Right-clicking a linked PR work tree row offers Open Directory (folder icon, hidden when the folder is missing) and
 * Remove PR Work Tree (delete icon). A missing PR work tree row offers only Remove PR Work Tree. The `diffy/pr<N>`
 * branch row under that work tree offers Remove PR Work Tree directly below Attach/Detach to Work Tree.
 * Right-clicking an existing, non-bare work tree row offers Open in Another Window (IntelliJ project icon) above Open
 * Directory: every linked work tree (disabled for this window's own work tree, while that window is being opened and
 * while a detach or prune runs) and the main checkout when this window is a linked work tree. The branch row checked
 * out by such a work tree offers the same item directly below Attach/Detach to Work Tree. It opens or focuses that
 * work tree's window with its `visual.git` tab; a pull request work tree opens through the pull request flow with its
 * pull request tab.
 * Right-clicking a branch under Remotes offers Checkout, Copy Branch Name,
 * Delete, Create Pull Request, Compare with main and Compare with main tip. Right-clicking a stash offers Apply Stash and Delete Stash.
 * Rebase Backups appears under Stashes when the clone has backups saved by "Rebase onto latest with AI". Clicking a
 * backup selects it; double-clicking it, or right-clicking "Rollback to this backup", asks to reset the current work
 * tree to it and restore its uncommitted changes. It is available only in the pull request's work tree or on its
 * branch with no uncommitted changes and no git operation in progress.
 * Rows with a context menu use the IDE's inactive tree selection fill while the menu is open.
 * When the repository has at least one linked work tree, a "Cleanup All Work Trees" button sits at the bottom of the
 * sidebar; it removes every linked work tree (the work tree of this window last, closing it) after one confirmation
 * that warns about uncommitted changes.
 */

@Composable
internal fun GitViewSidebar(
    viewModel: GitViewViewModel,
    onDeleteBranch: (GitRefEntry) -> Unit,
    onRenameBranch: (GitRefEntry) -> Unit,
    onBranchFromRef: (GitRefEntry) -> Unit,
    onCreateTag: (GitTagTarget) -> Unit,
    onDeleteTag: (GitRefEntry) -> Unit,
    onCreatePullRequest: (GitRefEntry) -> Unit,
    /** Compares the right-clicked branch with the main branch. */
    onCompareWithMain: (CompareWithMainTarget, CompareWithMainMode) -> Unit,
    /** Attaches the right-clicked local branch to a new work tree; see [attachWorktreeDecision]. */
    onAttachWorktree: (GitRefEntry) -> Unit,
    /** Detaches the right-clicked local branch from its work tree; see [detachWorktreeDecision]. */
    onDetachWorktree: (GitRefEntry) -> Unit,
    onLocalBranchCheckout: (GitRefEntry, LocalBranchCheckoutTrigger) -> Unit,
    onRemoteBranchCheckout: (GitRefEntry) -> Unit,
    onRemoteBranchDelete: (GitRefEntry) -> Unit,
    onStashClick: (GitStashEntry) -> Unit,
    onStashDelete: (GitStashEntry) -> Unit,
    onRebaseBackupSelect: (RebaseBackupEntry) -> Unit,
    onRebaseBackupOpen: (RebaseBackupEntry) -> Unit,
    onRebaseBackupRollback: (RebaseBackupEntry) -> Unit,
    onOpenWorktreeDirectory: (Path) -> Unit,
    onRemovePullRequestWorktree: (LocalWorktreeNode) -> Unit,
    onCleanupWorktrees: () -> Unit,
    userHome: Path
) {
    val state = viewModel.state.value
    val content = filteredSidebar(state = state)
    val cleanupTargets = cleanupWorktreeTargets(state = state)
    val collapsed = state.collapsedSidebarSections
    val missingOnRemote = localBranchesMissingOnRemote(refs = state.refs)
    val syncBadges = branchSyncBadges(refs = state.refs, remoteNames = state.remoteNames)
    val tagCreationEnabled = tagCreationAvailable(state = state)
    val rebaseBackupDateFormatter = remember { GitViewDateFormatter() }
    val rebaseBackupNow = Clock.System.now()
    val rebaseBackupZone = TimeZone.currentSystemDefault()
    val listState = rememberLazyListState()
    Column(modifier = Modifier.fillMaxSize()) {
        SidebarFilter(value = state.sidebarFilter, onChange = viewModel::setSidebarFilter)
        Divider(orientation = Orientation.Horizontal)
        VerticallyScrollableContainer(
            scrollState = listState,
            modifier = Modifier.weight(weight = 1f).fillMaxWidth().padding(vertical = 4.dp)
        ) {
            LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                if (pullRequestsSectionVisible(state = state)) {
                    section(
                        section = SidebarSection.PULL_REQUESTS,
                        titleKey = "gitView.sidebar.pullRequests",
                        icon = pullRequestsSectionIcon(),
                        collapsed = SidebarSection.PULL_REQUESTS in collapsed,
                        onToggle = viewModel::toggleSidebarSection
                    ) {
                        when (val pullRequests = state.pullRequests) {
                            SidebarPullRequestsState.NotLoaded,
                            SidebarPullRequestsState.Loading -> {
                                item(key = "pr-status") {
                                    SidebarRow(
                                        depth = 1,
                                        text = DiffyBundle.message("gitView.sidebar.pullRequests.loading"),
                                        muted = true,
                                        onClick = {}
                                    )
                                }
                            }
                            SidebarPullRequestsState.NotConfigured -> {
                                item(key = "pr-status") {
                                    PullRequestsSignInRow(onClick = viewModel::signInClicked)
                                }
                            }
                            SidebarPullRequestsState.Failed -> {
                                item(key = "pr-status") {
                                    SidebarRow(
                                        depth = 1,
                                        text = DiffyBundle.message("gitView.sidebar.pullRequests.failed"),
                                        muted = true,
                                        onClick = {}
                                    )
                                }
                            }
                            is SidebarPullRequestsState.Loaded -> {
                                if (pullRequests.pullRequests.isEmpty()) {
                                    item(key = "pr-status") {
                                        SidebarRow(
                                            depth = 1,
                                            text = DiffyBundle.message("gitView.sidebar.pullRequests.empty"),
                                            muted = true,
                                            onClick = {}
                                        )
                                    }
                                } else {
                                    items(items = content.pullRequests, key = { pullRequest -> "pr:${pullRequest.id}" }) { pullRequest ->
                                        PullRequestRow(
                                            pullRequest = pullRequest,
                                            current = isCurrentWorktreePullRequest(
                                                pullRequest = pullRequest,
                                                currentWorktree = state.currentWorktree
                                            ),
                                            opening = state.openingPullRequestId == pullRequest.id,
                                            onClick = { viewModel.openPullRequest(pullRequest = pullRequest) }
                                        )
                                    }
                                }
                            }
                            SidebarPullRequestsState.Hidden -> {}
                        }
                    }
                }
                section(
                    section = SidebarSection.LOCAL,
                    titleKey = "gitView.sidebar.local",
                    icon = AllIconsKeys.Vcs.Branch,
                    collapsed = SidebarSection.LOCAL in collapsed,
                    onToggle = viewModel::toggleSidebarSection
                ) {
                    content.localWorktrees.forEach { node ->
                        val path = node.location.path.toString()
                        val nodeCollapsed = path in state.collapsedWorktreePaths
                        item(key = "worktree:$path") {
                            WorktreeNodeRow(
                                node = node,
                                collapsed = nodeCollapsed,
                                onToggle = { viewModel.toggleWorktreeNode(path = path) },
                                onOpenWorktreeDirectory = onOpenWorktreeDirectory,
                                openInAnotherWindowOffered = worktreeWindowOpenOffered(node = node),
                                openInAnotherWindowEnabled = worktreeWindowOpenEnabled(node = node, state = state),
                                onOpenInAnotherWindow = { viewModel.openWorktreeInAnotherWindow(node = node) },
                                removeOffered = pullRequestWorktreeRemovalOffered(node = node),
                                removeEnabled = pullRequestWorktreeRemovalEnabled(state = state),
                                onRemovePullRequestWorktree = { onRemovePullRequestWorktree(node) },
                                userHome = userHome
                            )
                        }
                        if (!nodeCollapsed) {
                            node.detachedHash?.let { hash ->
                                item(key = "detached:$path") {
                                    SidebarRow(
                                        depth = 2,
                                        text = DiffyBundle.message("gitView.sidebar.detachedAt", hash.take(GitLogCommit.SHORT_HASH_LENGTH)),
                                        muted = true,
                                        onClick = { viewModel.jumpToCommit(hash = hash) }
                                    )
                                }
                            }
                            items(items = node.branches, key = { ref -> "local:$path:${ref.fullName}" }) { ref ->
                                val trackTargets = branchTrackTargets(
                                    badge = syncBadges[ref.fullName],
                                    refs = state.refs,
                                    remoteNames = state.remoteNames
                                )
                                LocalBranchRow(
                                    ref = ref,
                                    syncBadge = syncBadges[ref.fullName],
                                    trackTargets = trackTargets,
                                    trackEnabled = state.operationState == GitOperationState.NONE &&
                                        !state.upstreamSetInProgress && !state.branchRenameInProgress &&
                                        !state.branchDeletionInProgress,
                                    onTrack = { target -> viewModel.setUpstream(target = target) },
                                    missingOnRemote = ref.shortName in missingOnRemote,
                                    deletable = branchDeletable(ref = ref, worktrees = state.worktrees) &&
                                        !state.branchDeletionInProgress && !state.worktreeDetachInProgress &&
                                        !state.branchRenameInProgress,
                                    branchActionEnabled = state.operationState == GitOperationState.NONE,
                                    tagCreationEnabled = tagCreationEnabled,
                                    checkoutEnabled = localBranchCheckoutEnabled(ref = ref, state = state),
                                    onDelete = { onDeleteBranch(ref) },
                                    onCopyBranchName = { viewModel.copyBranchName(branchName = ref.shortName) },
                                    renameOffered = renameOffered(ref = ref),
                                    renameEnabled = localBranchRenameEnabled(ref = ref, state = state),
                                    onRename = { onRenameBranch(ref) },
                                    onBranch = { onBranchFromRef(ref) },
                                    onCreateTag = { onCreateTag(branchTagTarget(ref = ref, commits = state.commits)) },
                                    createPullRequestEnabled = state.repository.hasBitbucketRemote &&
                                        ref.shortName !in missingOnRemote,
                                    onCreatePullRequest = { onCreatePullRequest(ref) },
                                    compareWithMainOffered = compareWithMainOffered(ref = ref),
                                    onCompareWithMain = { mode -> onCompareWithMain(localBranchCompareTarget(ref = ref), mode) },
                                    attachWorktreeEnabled = worktreeAttachEnabled(ref = ref, state = state),
                                    onAttachWorktree = { onAttachWorktree(ref) },
                                    detachWorktree = branchShowsDetach(ref = ref, state = state),
                                    detachWorktreeEnabled = worktreeDetachEnabled(ref = ref, state = state),
                                    onDetachWorktree = { onDetachWorktree(ref) },
                                    openInAnotherWindowOffered = worktreeWindowOpenOfferedForBranch(
                                        node = node,
                                        ref = ref,
                                        worktrees = state.worktrees
                                    ),
                                    openInAnotherWindowEnabled = worktreeWindowOpenEnabled(node = node, state = state),
                                    onOpenInAnotherWindow = { viewModel.openWorktreeInAnotherWindow(node = node) },
                                    removePullRequestWorktree = pullRequestWorktreeRemovalOfferedForBranch(
                                        node = node,
                                        ref = ref
                                    ),
                                    removePullRequestWorktreeEnabled = pullRequestWorktreeRemovalEnabled(state = state),
                                    onRemovePullRequestWorktree = { onRemovePullRequestWorktree(node) },
                                    onSelect = { viewModel.jumpToCommit(hash = ref.targetHash) },
                                    onCheckout = { trigger -> onLocalBranchCheckout(ref, trigger) }
                                )
                            }
                        }
                    }
                }
                section(
                    section = SidebarSection.REMOTES,
                    titleKey = "gitView.sidebar.remotes",
                    icon = remotesSectionIcon(provider = state.remoteProvider),
                    collapsed = SidebarSection.REMOTES in collapsed,
                    onToggle = viewModel::toggleSidebarSection
                ) {
                    item(key = "remotes-tree") {
                        Column {
                            content.remoteTree.forEach { node ->
                                RemoteNode(
                                    node = node,
                                    depth = 1,
                                    onRefClick = { ref -> viewModel.jumpToCommit(hash = ref.targetHash) },
                                    deleteEnabled = !state.remoteBranchDeletionInProgress && !state.branchRenameInProgress,
                                    createPullRequestRemoteName = state.repository.remoteName,
                                    onCheckout = onRemoteBranchCheckout,
                                    onCopyBranchName = viewModel::copyBranchName,
                                    onDelete = onRemoteBranchDelete,
                                    onCreatePullRequest = onCreatePullRequest,
                                    onCompareWithMain = { ref, mode ->
                                        onCompareWithMain(remoteBranchCompareTarget(ref = ref), mode)
                                    }
                                )
                            }
                        }
                    }
                }
                section(
                    section = SidebarSection.TAGS,
                    titleKey = "gitView.sidebar.tags",
                    icon = AllIconsKeys.Nodes.Tag,
                    collapsed = SidebarSection.TAGS in collapsed,
                    onToggle = viewModel::toggleSidebarSection
                ) {
                    items(items = content.tags, key = { ref -> "tag:${ref.fullName}" }) { ref ->
                        CompositionLocalProvider(LocalContextMenuRepresentation provides ContextMenuRepresentation) {
                            SidebarContextMenuArea(
                                items = {
                                    buildList {
                                        if (!state.tagDeletionInProgress) {
                                            add(
                                                ContextMenuItemOption(
                                                    icon = AllIconsKeys.General.Delete,
                                                    actionType = null,
                                                    label = DiffyBundle.message("gitView.sidebar.tag.delete"),
                                                    action = { onDeleteTag(ref) }
                                                )
                                            )
                                        }
                                    }
                                },
                                enabled = !state.tagDeletionInProgress
                            ) { contextMenuOpen ->
                                SidebarRow(
                                    depth = 1,
                                    text = ref.shortName,
                                    onClick = { viewModel.jumpToCommit(hash = ref.targetHash) },
                                    contextMenuOpen = contextMenuOpen
                                )
                            }
                        }
                    }
                }
                section(
                    section = SidebarSection.STASHES,
                    titleKey = "gitView.sidebar.stashes",
                    icon = AllIconsKeys.Vcs.ShelveSilent,
                    collapsed = SidebarSection.STASHES in collapsed,
                    onToggle = viewModel::toggleSidebarSection
                ) {
                    items(items = content.stashes, key = { stash -> "stash:${stash.selector}" }) { stash ->
                        CompositionLocalProvider(LocalContextMenuRepresentation provides ContextMenuRepresentation) {
                            SidebarContextMenuArea(
                                items = {
                                    listOf(
                                        ContextMenuItemOption(
                                            icon = AllIconsKeys.Vcs.Unshelve,
                                            actionType = null,
                                            label = DiffyBundle.message("gitView.sidebar.stash.apply"),
                                            action = { onStashClick(stash) }
                                        ),
                                        ContextMenuItemOption(
                                            icon = AllIconsKeys.General.Delete,
                                            actionType = null,
                                            label = DiffyBundle.message("gitView.sidebar.stash.delete"),
                                            action = { onStashDelete(stash) }
                                        )
                                    )
                                }
                            ) { contextMenuOpen ->
                                SidebarRow(
                                    depth = 1,
                                    text = stash.message,
                                    muted = state.stashApplyInProgress || state.stashDeletionInProgress,
                                    onClick = { onStashClick(stash) },
                                    contextMenuOpen = contextMenuOpen
                                )
                            }
                        }
                    }
                }
                if (state.rebaseBackups.isNotEmpty()) {
                    section(
                        section = SidebarSection.REBASE_BACKUPS,
                        titleKey = "gitView.sidebar.rebaseBackups",
                        icon = AllIconsKeys.General.History,
                        collapsed = SidebarSection.REBASE_BACKUPS in collapsed,
                        onToggle = viewModel::toggleSidebarSection
                    ) {
                        items(items = content.rebaseBackups, key = { backup -> "rebase-backup:${backup.headRef}" }) { backup ->
                            val availability = rebaseBackupRollbackAvailability(state = state, entry = backup)
                            val label = rebaseBackupLabel(
                                entry = backup,
                                formattedDate = rebaseBackupDateFormatter.format(
                                    instant = backup.createdAt,
                                    now = rebaseBackupNow,
                                    timeZone = rebaseBackupZone
                                )
                            )
                            CompositionLocalProvider(LocalContextMenuRepresentation provides ContextMenuRepresentation) {
                                SidebarContextMenuArea(
                                    items = {
                                        listOf(
                                            ContextMenuItemOption(
                                                icon = AllIconsKeys.Actions.Rollback,
                                                actionType = null,
                                                label = DiffyBundle.message("gitView.sidebar.rebaseBackup.rollback"),
                                                enabled = availability == RebaseBackupRollbackAvailability.AVAILABLE,
                                                action = { onRebaseBackupRollback(backup) }
                                            )
                                        )
                                    }
                                ) { contextMenuOpen ->
                                    if (contextMenuOpen) {
                                        LaunchedEffect(backup.headRef) {
                                            onRebaseBackupSelect(backup)
                                        }
                                    }
                                    SidebarRow(
                                        depth = 1,
                                        text = label,
                                        muted = state.rebaseBackupRollbackInProgress,
                                        highlighted = state.selectedRebaseBackupRef == backup.headRef,
                                        onClick = { onRebaseBackupSelect(backup) },
                                        onDoubleClick = { onRebaseBackupOpen(backup) },
                                        contextMenuOpen = contextMenuOpen
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        if (cleanupTargets.isNotEmpty()) {
            WorktreeCleanupBar(onClick = onCleanupWorktrees)
        }
    }
}

/** The Remotes header icon: Bitbucket, GitHub or GitLab, and a globe for anything else. */
internal fun remotesSectionIcon(provider: GitRemoteProvider): IconKey {
    return when (provider) {
        GitRemoteProvider.BITBUCKET -> {
            DiffyPluginIcons.remoteBitbucket
        }
        GitRemoteProvider.GITHUB -> {
            AllIconsKeys.Vcs.Vendors.Github
        }
        GitRemoteProvider.GITLAB -> {
            DiffyPluginIcons.remoteGitlab
        }
        GitRemoteProvider.OTHER -> {
            AllIconsKeys.General.Web
        }
    }
}

/** The Pull Requests header icon: the plugin's green and purple pull request merge glyph. */
internal fun pullRequestsSectionIcon(): IconKey {
    return DiffyPluginIcons.pr
}

private fun LazyListScope.section(
    section: SidebarSection,
    titleKey: String,
    icon: IconKey,
    collapsed: Boolean,
    onToggle: (SidebarSection) -> Unit,
    content: LazyListScope.() -> Unit
) {
    item(key = "header:$section") {
        Row(
            modifier = Modifier.fillMaxWidth().clickable { onToggle(section) }.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(space = 6.dp)
        ) {
            Icon(key = if (collapsed) AllIconsKeys.General.ChevronRight else AllIconsKeys.General.ChevronDown, contentDescription = null)
            Icon(key = icon, contentDescription = null)
            Text(text = DiffyBundle.message(titleKey), fontWeight = FontWeight.Bold)
        }
    }
    if (!collapsed) {
        content()
    }
}

@Composable
private fun SidebarRow(
    depth: Int,
    text: String,
    onClick: () -> Unit,
    onDoubleClick: (() -> Unit)? = null,
    bold: Boolean = false,
    muted: Boolean = false,
    textColor: Color = Color.Unspecified,
    annotatedText: AnnotatedString? = null,
    highlighted: Boolean = false,
    contextMenuOpen: Boolean = false,
    leading: @Composable () -> Unit = {},
    trailing: @Composable RowScope.() -> Unit = {}
) {
    val backgroundColor = when (sidebarRowBackground(highlighted = highlighted, contextMenuOpen = contextMenuOpen)) {
        SidebarRowBackground.CONTEXT_MENU -> treeInactiveSelectionBackground()
        SidebarRowBackground.SELECTED -> retrieveColor(key = "List.selectionBackground", default = panelBackground())
        SidebarRowBackground.DEFAULT -> Color.Transparent
    }
    val clickModifier = if (onDoubleClick == null) {
        Modifier.clickable(onClick = onClick)
    } else {
        Modifier.combinedClickable(onClick = onClick, onDoubleClick = onDoubleClick)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(color = backgroundColor)
            .then(clickModifier)
            .padding(start = ROW_INDENT * depth + 8.dp, end = 8.dp, top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(space = 6.dp)
    ) {
        leading()
        Text(
            text = annotatedText ?: AnnotatedString(text),
            color = if (muted) contextHelpForeground() else textColor,
            fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(weight = 1f, fill = false)
        )
        trailing()
    }
}

/**
 * A [ContextMenuArea] that reports whether its menu is open, so the row under it can keep the Project-view-style
 * inactive selection fill while the menu has focus.
 */
@Composable
private fun SidebarContextMenuArea(items: () -> List<ContextMenuItem>, enabled: Boolean = true, content: @Composable (contextMenuOpen: Boolean) -> Unit) {
    val menuState = remember { ContextMenuState() }
    ContextMenuArea(
        items = items,
        state = menuState,
        enabled = enabled
    ) {
        content(enabled && menuState.status is ContextMenuState.Status.Open)
    }
}

@Composable
private fun PullRequestsSignInRow(onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = ROW_INDENT + 8.dp, end = 8.dp, top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Link(text = DiffyBundle.message("gitView.sidebar.pullRequests.signIn"), onClick = onClick)
    }
}

/** A pull request of the Pull Requests section, with the blue dot for the PR work tree of this window and click feedback. */
@Composable
private fun PullRequestRow(pullRequest: SidebarPullRequest, current: Boolean, opening: Boolean, onClick: () -> Unit) {
    val label = sidebarPullRequestLabel(pullRequest = pullRequest)
    val currentDescription = DiffyBundle.message("gitView.sidebar.pullRequests.current")
    val openingDescription = DiffyBundle.message("gitView.sidebar.pullRequests.opening")
    val annotatedLabel = sidebarPullRequestAnnotatedLabel(pullRequest = pullRequest, numberColor = contextHelpForeground())
    DiffyTooltip(
        tooltip = {
            Column {
                Text(text = label)
                if (pullRequest.isDraft) {
                    Text(text = DiffyBundle.message("gitView.sidebar.pullRequests.draft"))
                }
                if (current) {
                    Text(text = currentDescription)
                }
            }
        }
    ) {
        SidebarRow(
            depth = 1,
            text = label,
            bold = current,
            annotatedText = annotatedLabel,
            highlighted = opening,
            onClick = onClick,
            leading = {
                Box(modifier = Modifier.size(size = 8.dp)) {
                    if (current) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(color = SidebarPullRequestColors.currentDot(), shape = CircleShape)
                                .semantics { contentDescription = currentDescription }
                        )
                    }
                }
            },
            trailing = {
                if (pullRequest.isDraft) {
                    Text(
                        text = DiffyBundle.message("gitView.sidebar.pullRequests.draft"),
                        color = contextHelpForeground(),
                        maxLines = 1
                    )
                }
                if (opening) {
                    CircularProgressIndicator(
                        modifier = Modifier
                            .size(size = 12.dp)
                            .semantics { contentDescription = openingDescription }
                    )
                }
            }
        )
    }
}

/** The full label of [pullRequest] with its `#<number>` prefix in [numberColor]. */
internal fun sidebarPullRequestAnnotatedLabel(pullRequest: SidebarPullRequest, numberColor: Color): AnnotatedString {
    val label = sidebarPullRequestLabel(pullRequest = pullRequest)
    val numberEnd = "#${pullRequest.id}".length
    return buildAnnotatedString {
        append(label)
        addStyle(style = SpanStyle(color = numberColor), start = 0, end = numberEnd)
    }
}

/** The blue of the commit graph's lane 0, used by the current PR work tree dot. */
internal object SidebarPullRequestColors {
    @Composable
    fun currentDot(): Color {
        return if (JewelTheme.isDark) GitGraphPalette.darkColors[0] else GitGraphPalette.lightColors[0]
    }
}

/** The folder icon of a worktree row: blue for the main checkout, orange for every linked or pull request worktree. */
internal fun worktreeFolderIcon(isMainWorktree: Boolean, isMissing: Boolean): IconKey {
    if (isMainWorktree) {
        return if (isMissing) DiffyPluginIcons.worktreeMainMissing else DiffyPluginIcons.worktreeMain
    }
    return if (isMissing) DiffyPluginIcons.worktreeLinkedMissing else DiffyPluginIcons.worktreeLinked
}

/**
 * The title of a worktree row: `PR #<n>` for a Diffy PR work tree, whose folder name only repeats the repository slug
 * and the number, otherwise the folder name.
 */
internal fun worktreeRowLabel(node: LocalWorktreeNode): String {
    val pullRequestId = node.location.pullRequestId ?: return node.folderName
    return DiffyBundle.message("gitView.sidebar.worktree.prTag", pullRequestId)
}

/** A worktree of the Local section: its folder name (or `PR #<n>` for a PR work tree) and a home-relative path when possible. */
@Composable
private fun WorktreeNodeRow(
    node: LocalWorktreeNode,
    collapsed: Boolean,
    onToggle: () -> Unit,
    onOpenWorktreeDirectory: (Path) -> Unit,
    openInAnotherWindowOffered: Boolean,
    openInAnotherWindowEnabled: Boolean,
    onOpenInAnotherWindow: () -> Unit,
    removeOffered: Boolean,
    removeEnabled: Boolean,
    onRemovePullRequestWorktree: () -> Unit,
    userHome: Path
) {
    val muted = node.location.isMissing
    CompositionLocalProvider(LocalContextMenuRepresentation provides ContextMenuRepresentation) {
        SidebarContextMenuArea(
            items = {
                buildList {
                    if (openInAnotherWindowOffered) {
                        add(
                            ContextMenuItemOption(
                                icon = AllIconsKeys.Nodes.IdeaProject,
                                actionType = null,
                                enabled = openInAnotherWindowEnabled,
                                label = DiffyBundle.message("gitView.sidebar.worktree.openInAnotherWindow"),
                                action = onOpenInAnotherWindow
                            )
                        )
                    }
                    if (!node.location.isMissing) {
                        add(
                            ContextMenuItemOption(
                                icon = AllIconsKeys.Nodes.Folder,
                                actionType = null,
                                label = DiffyBundle.message("gitView.sidebar.worktree.openDirectory"),
                                action = { onOpenWorktreeDirectory(node.location.path) }
                            )
                        )
                    }
                    if (removeOffered) {
                        add(
                            ContextMenuItemOption(
                                icon = AllIconsKeys.General.Delete,
                                actionType = null,
                                enabled = removeEnabled,
                                label = DiffyBundle.message("gitView.sidebar.worktree.removePullRequest"),
                                action = onRemovePullRequestWorktree
                            )
                        )
                    }
                }
            },
            enabled = !node.location.isMissing || removeOffered
        ) { contextMenuOpen ->
            DiffyTooltip(tooltip = { Text(text = worktreeTooltipLine(location = node.location)) }) {
                SidebarRow(
                    depth = 1,
                    text = worktreeRowLabel(node = node),
                    bold = node.isCurrent,
                    muted = muted,
                    onClick = onToggle,
                    contextMenuOpen = contextMenuOpen,
                    leading = {
                        Icon(key = if (collapsed) AllIconsKeys.General.ChevronRight else AllIconsKeys.General.ChevronDown, contentDescription = null)
                        Icon(
                            key = worktreeFolderIcon(
                                isMainWorktree = node.location.isMainWorktree,
                                isMissing = node.location.isMissing
                            ),
                            contentDescription = null
                        )
                    },
                    trailing = {
                        if (node.isBare) {
                            Text(text = DiffyBundle.message("gitView.sidebar.worktree.bare"), color = contextHelpForeground(), maxLines = 1)
                        }
                        MiddleEllipsisText(
                            text = worktreeDisplayPath(path = node.location.path, userHome = userHome),
                            color = contextHelpForeground(),
                            modifier = Modifier.weight(weight = 1f, fill = false)
                        )
                        if (node.location.isMissing) {
                            Icon(key = AllIconsKeys.General.Warning, contentDescription = DiffyBundle.message("gitView.worktree.missing"))
                        }
                        if (node.location.isGitLocked) {
                            Icon(key = AllIconsKeys.Nodes.Locked, contentDescription = DiffyBundle.message("gitView.worktree.gitLocked"))
                        }
                    }
                )
            }
        }
    }
}

/** Which reserved graph color a local branch row of the sidebar uses. */
internal enum class LocalBranchTint {
    /** `main` / `master`: the trunk green, whether or not it is checked out. */
    TRUNK,

    /** The checked-out branch: the selected-branch purple. */
    CURRENT,

    /** Any other branch: the default text color. */
    DEFAULT
}

internal fun localBranchTint(ref: GitRefEntry): LocalBranchTint {
    return when {
        MainBranchChooser.isMainBranchName(branchName = ref.shortName) -> LocalBranchTint.TRUNK
        ref.isHead -> LocalBranchTint.CURRENT
        else -> LocalBranchTint.DEFAULT
    }
}

@Composable
private fun LocalBranchRow(
    ref: GitRefEntry,
    syncBadge: BranchSyncBadge?,
    trackTargets: List<BranchTrackTarget>,
    trackEnabled: Boolean,
    onTrack: (BranchTrackTarget) -> Unit,
    missingOnRemote: Boolean,
    deletable: Boolean,
    branchActionEnabled: Boolean,
    tagCreationEnabled: Boolean,
    checkoutEnabled: Boolean,
    createPullRequestEnabled: Boolean,
    compareWithMainOffered: Boolean,
    attachWorktreeEnabled: Boolean,
    detachWorktree: Boolean,
    detachWorktreeEnabled: Boolean,
    onDelete: () -> Unit,
    onCopyBranchName: () -> Unit,
    renameOffered: Boolean,
    renameEnabled: Boolean,
    onRename: () -> Unit,
    onBranch: () -> Unit,
    onCreateTag: () -> Unit,
    onCreatePullRequest: () -> Unit,
    onCompareWithMain: (CompareWithMainMode) -> Unit,
    onAttachWorktree: () -> Unit,
    onDetachWorktree: () -> Unit,
    openInAnotherWindowOffered: Boolean,
    openInAnotherWindowEnabled: Boolean,
    onOpenInAnotherWindow: () -> Unit,
    removePullRequestWorktree: Boolean,
    removePullRequestWorktreeEnabled: Boolean,
    onRemovePullRequestWorktree: () -> Unit,
    onSelect: () -> Unit,
    onCheckout: (LocalBranchCheckoutTrigger) -> Unit
) {
    val current = ref.isHead
    val tint = localBranchTint(ref = ref)
    val branchColor = when (tint) {
        LocalBranchTint.TRUNK -> GitGraphPalette.trunk()
        LocalBranchTint.CURRENT -> GitGraphPalette.selected()
        LocalBranchTint.DEFAULT -> Color.Unspecified
    }
    CompositionLocalProvider(LocalContextMenuRepresentation provides ContextMenuRepresentation) {
        SidebarContextMenuArea(
            items = {
                buildList {
                    add(
                        ContextMenuItemOption(
                            icon = AllIconsKeys.Actions.CheckOut,
                            actionType = null,
                            enabled = checkoutEnabled,
                            label = DiffyBundle.message("gitView.sidebar.branch.checkout"),
                            action = { onCheckout(LocalBranchCheckoutTrigger.CONTEXT_MENU) }
                        )
                    )
                    add(
                        ContextMenuItemOption(
                            icon = AllIconsKeys.Actions.Copy,
                            actionType = null,
                            label = DiffyBundle.message("gitView.sidebar.branch.copyName"),
                            action = onCopyBranchName
                        )
                    )
                    trackTargets.forEach { target ->
                        add(
                            ContextMenuItemOption(
                                icon = AllIconsKeys.Vcs.Branch,
                                actionType = null,
                                enabled = trackEnabled,
                                label = DiffyBundle.message("gitView.sidebar.branch.track", target.displayName),
                                action = { onTrack(target) }
                            )
                        )
                    }
                    if (branchActionEnabled) {
                        add(
                            ContextMenuItemOption(
                                icon = AllIconsKeys.Vcs.Branch,
                                actionType = null,
                                label = DiffyBundle.message("gitView.sidebar.branch.new"),
                                action = onBranch
                            )
                        )
                    }
                    if (tagCreationEnabled) {
                        add(
                            ContextMenuItemOption(
                                icon = AllIconsKeys.Nodes.Tag,
                                actionType = null,
                                label = DiffyBundle.message("gitView.tag.menu"),
                                action = onCreateTag
                            )
                        )
                    }
                    add(
                        ContextMenuItemOption(
                            icon = DiffyPluginIcons.pr,
                            actionType = null,
                            enabled = createPullRequestEnabled,
                            label = DiffyBundle.message("main.pullRequests.create"),
                            action = onCreatePullRequest
                        )
                    )
                    if (compareWithMainOffered) {
                        addCompareWithMainItems(onCompare = onCompareWithMain)
                    }
                    if (detachWorktree) {
                        add(
                            ContextMenuItemOption(
                                icon = DiffyPluginIcons.worktreeLinked,
                                actionType = null,
                                enabled = detachWorktreeEnabled,
                                label = DiffyBundle.message("gitView.sidebar.branch.detachWorktree"),
                                action = onDetachWorktree
                            )
                        )
                    } else {
                        add(
                            ContextMenuItemOption(
                                icon = DiffyPluginIcons.worktreeLinked,
                                actionType = null,
                                enabled = attachWorktreeEnabled,
                                label = DiffyBundle.message("gitView.sidebar.branch.attachWorktree"),
                                action = onAttachWorktree
                            )
                        )
                    }
                    if (openInAnotherWindowOffered) {
                        add(
                            ContextMenuItemOption(
                                icon = AllIconsKeys.Nodes.IdeaProject,
                                actionType = null,
                                enabled = openInAnotherWindowEnabled,
                                label = DiffyBundle.message("gitView.sidebar.worktree.openInAnotherWindow"),
                                action = onOpenInAnotherWindow
                            )
                        )
                    }
                    if (removePullRequestWorktree) {
                        add(
                            ContextMenuItemOption(
                                icon = AllIconsKeys.General.Delete,
                                actionType = null,
                                enabled = removePullRequestWorktreeEnabled,
                                label = DiffyBundle.message("gitView.sidebar.worktree.removePullRequest"),
                                action = onRemovePullRequestWorktree
                            )
                        )
                    }
                    if (renameOffered) {
                        add(
                            ContextMenuItemOption(
                                icon = AllIconsKeys.Actions.Edit,
                                actionType = null,
                                enabled = renameEnabled,
                                label = DiffyBundle.message("gitView.sidebar.branch.rename"),
                                action = onRename
                            )
                        )
                    }
                    if (deletable) {
                        add(
                            ContextMenuItemOption(
                                icon = AllIconsKeys.General.Delete,
                                actionType = null,
                                label = DiffyBundle.message("gitView.sidebar.branch.delete"),
                                action = onDelete
                            )
                        )
                    }
                }
            }
        ) { contextMenuOpen ->
            SidebarRow(
                depth = 2,
                text = ref.shortName,
                bold = current,
                muted = missingOnRemote && !current && tint != LocalBranchTint.TRUNK,
                textColor = branchColor,
                onClick = onSelect,
                onDoubleClick = {
                    onSelect()
                    onCheckout(LocalBranchCheckoutTrigger.DOUBLE_CLICK)
                },
                contextMenuOpen = contextMenuOpen,
                leading = {
                    Box(modifier = Modifier.size(size = 8.dp)) {
                        if (current) {
                            Box(modifier = Modifier.fillMaxSize().background(color = branchColor, shape = CircleShape))
                        }
                    }
                },
                trailing = {
                    if (syncBadge != null) {
                        BranchSyncPill(badge = syncBadge)
                    }
                }
            )
        }
    }
}

@Composable
private fun RemoteNode(
    node: RemoteRefNode,
    depth: Int,
    onRefClick: (GitRefEntry) -> Unit,
    deleteEnabled: Boolean,
    createPullRequestRemoteName: String?,
    onCheckout: (GitRefEntry) -> Unit,
    onCopyBranchName: (String) -> Unit,
    onDelete: (GitRefEntry) -> Unit,
    onCreatePullRequest: (GitRefEntry) -> Unit,
    onCompareWithMain: (GitRefEntry, CompareWithMainMode) -> Unit
) {
    when (node) {
        is RemoteRefNode.Leaf -> {
            if (isRemoteHead(ref = node.ref)) {
                SidebarRow(depth = depth + 1, text = node.name, onClick = { onRefClick(node.ref) })
            } else {
                CompositionLocalProvider(LocalContextMenuRepresentation provides ContextMenuRepresentation) {
                    SidebarContextMenuArea(
                        items = {
                            buildList {
                                add(
                                    ContextMenuItemOption(
                                        icon = AllIconsKeys.Actions.CheckOut,
                                        actionType = null,
                                        label = DiffyBundle.message("gitView.sidebar.remoteBranch.checkout"),
                                        action = { onCheckout(node.ref) }
                                    )
                                )
                                add(
                                    ContextMenuItemOption(
                                        icon = AllIconsKeys.Actions.Copy,
                                        actionType = null,
                                        label = DiffyBundle.message("gitView.sidebar.remoteBranch.copyName"),
                                        action = { onCopyBranchName(remoteBranchName(ref = node.ref)) }
                                    )
                                )
                                add(
                                    ContextMenuItemOption(
                                        icon = AllIconsKeys.General.Delete,
                                        actionType = null,
                                        enabled = deleteEnabled,
                                        label = DiffyBundle.message("gitView.sidebar.remoteBranch.delete"),
                                        action = { onDelete(node.ref) }
                                    )
                                )
                                add(
                                    ContextMenuItemOption(
                                        icon = DiffyPluginIcons.pr,
                                        actionType = null,
                                        enabled = createPullRequestRemoteName != null &&
                                            node.ref.remote == createPullRequestRemoteName,
                                        label = DiffyBundle.message("main.pullRequests.create"),
                                        action = { onCreatePullRequest(node.ref) }
                                    )
                                )
                                if (compareWithMainOffered(ref = node.ref)) {
                                    addCompareWithMainItems(
                                        onCompare = { mode -> onCompareWithMain(node.ref, mode) }
                                    )
                                }
                            }
                        }
                    ) { contextMenuOpen ->
                        SidebarRow(
                            depth = depth + 1,
                            text = node.name,
                            onClick = { onRefClick(node.ref) },
                            contextMenuOpen = contextMenuOpen
                        )
                    }
                }
            }
        }
        is RemoteRefNode.Folder -> {
            var expanded by remember(node.path) { mutableStateOf(depth == 1) }
            SidebarRow(
                depth = depth,
                text = node.name,
                onClick = { expanded = !expanded },
                leading = {
                    Icon(key = if (expanded) AllIconsKeys.General.ChevronDown else AllIconsKeys.General.ChevronRight, contentDescription = null)
                    Icon(key = AllIconsKeys.Nodes.Folder, contentDescription = null)
                }
            )
            if (expanded) {
                node.children.forEach { child ->
                    RemoteNode(
                        node = child,
                        depth = depth + 1,
                        onRefClick = onRefClick,
                        deleteEnabled = deleteEnabled,
                        createPullRequestRemoteName = createPullRequestRemoteName,
                        onCheckout = onCheckout,
                        onCopyBranchName = onCopyBranchName,
                        onDelete = onDelete,
                        onCreatePullRequest = onCreatePullRequest,
                        onCompareWithMain = onCompareWithMain
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalJewelApi::class)
@Composable
private fun SidebarFilter(value: String, onChange: (String) -> Unit) {
    var fieldValue by remember { mutableStateOf(TextFieldValue(text = value)) }
    Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(key = AllIconsKeys.Actions.Search, contentDescription = null)
        Spacer(modifier = Modifier.width(width = 4.dp))
        TextField(
            value = fieldValue,
            onValueChange = { newValue ->
                fieldValue = newValue
                onChange(newValue.text)
            },
            placeholder = { Text(text = DiffyBundle.message("gitView.sidebar.filter")) },
            modifier = Modifier.weight(weight = 1f)
        )
    }
}