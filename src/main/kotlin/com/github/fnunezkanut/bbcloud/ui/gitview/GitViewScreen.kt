@file:Suppress("ktlint:standard:function-naming")

package com.github.fnunezkanut.bbcloud.ui.gitview

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.git.RebaseBackupEntry
import com.github.fnunezkanut.bbcloud.git.view.GitDiffHunk
import com.github.fnunezkanut.bbcloud.git.view.GitRefEntry
import com.github.fnunezkanut.bbcloud.git.view.GitStashEntry
import com.github.fnunezkanut.bbcloud.git.view.HistoryOrder
import com.github.fnunezkanut.bbcloud.git.view.HistoryScope
import com.github.fnunezkanut.bbcloud.ui.components.actionButtonHoverBackground
import com.github.fnunezkanut.bbcloud.ui.components.panelBackground
import org.jetbrains.jewel.ui.Orientation
import org.jetbrains.jewel.ui.component.CheckboxRow
import org.jetbrains.jewel.ui.component.CircularProgressIndicator
import org.jetbrains.jewel.ui.component.Divider
import org.jetbrains.jewel.ui.component.Icon
import org.jetbrains.jewel.ui.component.Link
import org.jetbrains.jewel.ui.component.Text
import org.jetbrains.jewel.ui.icons.AllIconsKeys
import java.nio.file.Path

/** The platform callbacks of the git view screen, supplied by [GitViewRepositoryPane]. */
class GitViewScreenActions(
    val available: Set<GitViewPlatformAction>,
    val onPlatformAction: (GitViewPlatformAction) -> Unit,
    val onPushClicked: () -> Unit,
    val onPullClicked: () -> Unit,
    val onWorktreePillClicked: () -> Unit,
    val onOpenFile: (String) -> Unit,
    val onShowDiff: (String) -> Unit,
    val onStageHunkRequested: (path: String, hunk: GitDiffHunk) -> Unit,
    val onUnstageHunkRequested: (path: String, hunk: GitDiffHunk) -> Unit,
    val onDiscardHunkRequested: (path: String, hunk: GitDiffHunk) -> Unit,
    val onDiscardRequested: (paths: List<String>, skippedNewFiles: Int) -> Unit,
    val onRemoveRequested: (paths: List<String>, keptFiles: Int) -> Unit,
    val onShowCommitDiff: (String) -> Unit,
    val onDeleteBranchRequested: (GitRefEntry) -> Unit,
    val onRenameBranchRequested: (GitRefEntry) -> Unit,
    val onNewBranchRequested: (GitRefEntry?) -> Unit,
    val onCreateTagRequested: (GitTagTarget) -> Unit,
    val onDeleteTagRequested: (GitRefEntry) -> Unit,
    val onCreatePullRequestRequested: (GitRefEntry) -> Unit,
    val onCompareWithMainRequested: (CompareWithMainTarget, CompareWithMainMode) -> Unit,
    val onAttachWorktreeRequested: (GitRefEntry) -> Unit,
    val onDetachWorktreeRequested: (GitRefEntry) -> Unit,
    val onLocalBranchCheckout: (GitRefEntry, LocalBranchCheckoutTrigger) -> Unit,
    val onRemoteBranchCheckout: (GitRefEntry) -> Unit,
    val onRemoteBranchDeleteRequested: (GitRefEntry) -> Unit,
    val onStashClicked: (GitStashEntry) -> Unit,
    val onStashDeleteRequested: (GitStashEntry) -> Unit,
    val onRebaseBackupSelect: (RebaseBackupEntry) -> Unit,
    val onRebaseBackupOpen: (RebaseBackupEntry) -> Unit,
    val onRebaseBackupRollback: (RebaseBackupEntry) -> Unit,
    val onStashRequested: () -> Unit,
    val onCommitAuthorSettingsRequested: () -> Unit,
    val onOpenWorktreeDirectory: (Path) -> Unit,
    val onRemovePullRequestWorktreeRequested: (LocalWorktreeNode) -> Unit,
    val onCleanupWorktrees: () -> Unit,
    val onSquashClicked: () -> Unit,
    val onUndoSquashClicked: () -> Unit,
    val repositoryChoices: () -> GitViewRepositoryChoices
)

/*
 * The `visual.git` tab is made of several Compose panels that all read the same [GitViewViewModel]:
 * [GitViewHeader] (renamed local branch banner, toolbar, branch header, messages), [GitViewSidebarPane] (repository selector for multiple repositories,
 * sidebar filter and area 1, hosted by the `Diffy - Visual Git` tool window), [GitViewHistoryPane] (area 2), [GitViewFilesPane] (area 3),
 * [GitViewCommitPane] (area 4), [GitViewCommitFilesPane] and [GitViewCommitDetailPane]
 * (shown instead of areas 3 and 4 while a commit is selected). [GitViewHunksPane] sits next to the pending files inside
 * the changes card. [GitViewRepositoryPane] arranges the tab panels with
 * Swing splitters and hides the bottom area when it has no content; the sidebar is never part of the tab.
 */

/**
 * The top of the `visual.git` tab, full width: the renamed local branch banner when the current branch tracks a
 * differently named remote branch, the toolbar with history options, the branch header and the message banner.
 */
@Composable
fun GitViewHeader(viewModel: GitViewViewModel, actions: GitViewScreenActions) {
    val state = viewModel.state.value
    Column(modifier = Modifier.fillMaxWidth().background(color = panelBackground())) {
        currentBranchNameMapping(state = state)?.let { mapping ->
            LocalBranchNameMappingBanner(mapping = mapping)
            Divider(orientation = Orientation.Horizontal)
        }
        AdaptiveHeaderControls(
            modifier = Modifier.fillMaxWidth(),
            toolbar = {
                GitViewToolbar(
                    actions = actions,
                    uncommittedCount = state.statusEntries.size,
                    pushEnabled = pushAvailable(state = state),
                    pullEnabled = pullAvailable(state = state),
                    pullTooltip = pullTooltip(state = state),
                    branchEnabled = branchCreationAvailable(state = state),
                    branchDisabledTooltip = branchDisabledTooltip(state = state),
                    squashAvailability = squashAvailability(state = state),
                    onPushClicked = actions.onPushClicked,
                    onPullClicked = actions.onPullClicked,
                    onCommitClicked = viewModel::showChangesView,
                    onBranchClicked = { actions.onNewBranchRequested(null) },
                    onSquashClicked = actions.onSquashClicked
                )
            },
            options = {
                HistoryOptions(viewModel = viewModel, state = state)
            }
        )
        Divider(orientation = Orientation.Horizontal)
        if (branchHeaderVisible(state = state)) {
            GitViewBranchHeader(state = state, actions = actions, onPrune = viewModel::pruneMissingWorktrees)
            Divider(orientation = Orientation.Horizontal)
        }
        MessageBanner(
            state = state,
            onRetry = viewModel::onRefreshClicked,
            onDismiss = viewModel::dismissMessages,
            onUndoSquash = actions.onUndoSquashClicked
        )
    }
}

/**
 * Places [toolbar] and [options] on one row when their intrinsic widths fit, with the options at the end. Otherwise
 * places the options on a second, end-aligned row so neither group is clipped. This keeps the common header to one row
 * while allowing narrow Visual Git panes to show every control.
 */
@Composable
internal fun AdaptiveHeaderControls(modifier: Modifier = Modifier, toolbar: @Composable () -> Unit, options: @Composable () -> Unit) {
    Layout(
        modifier = modifier,
        content = {
            toolbar()
            options()
        }
    ) { measurables, constraints ->
        check(measurables.size == 2) { "AdaptiveHeaderControls expects toolbar and options content" }
        // Compose only allows one measure() call per child per pass, so use intrinsic measurements to decide whether
        // both groups fit before measuring each child exactly once.
        val toolbarIntrinsicWidth = measurables[0].maxIntrinsicWidth(height = constraints.maxHeight)
        val optionsIntrinsicWidth = measurables[1].maxIntrinsicWidth(height = constraints.maxHeight)
        val availableWidth = if (constraints.hasBoundedWidth) {
            constraints.maxWidth
        } else {
            maxOf(toolbarIntrinsicWidth + optionsIntrinsicWidth, constraints.minWidth)
        }
        val fitsOnOneRow = toolbarIntrinsicWidth + optionsIntrinsicWidth <= availableWidth
        val childConstraints = Constraints(
            minWidth = 0,
            maxWidth = availableWidth,
            minHeight = 0,
            maxHeight = constraints.maxHeight
        )
        val toolbarPlaceable = measurables[0].measure(childConstraints)
        val optionsPlaceable = measurables[1].measure(childConstraints)
        val width = if (constraints.hasBoundedWidth) {
            constraints.maxWidth
        } else {
            maxOf(
                constraints.minWidth,
                if (fitsOnOneRow) toolbarPlaceable.width + optionsPlaceable.width else maxOf(toolbarPlaceable.width, optionsPlaceable.width)
            )
        }
        val contentHeight = if (fitsOnOneRow) {
            maxOf(toolbarPlaceable.height, optionsPlaceable.height)
        } else {
            toolbarPlaceable.height + optionsPlaceable.height
        }
        val height = if (constraints.hasBoundedHeight) {
            contentHeight.coerceIn(
                minimumValue = constraints.minHeight,
                maximumValue = constraints.maxHeight
            )
        } else {
            contentHeight.coerceAtLeast(minimumValue = constraints.minHeight)
        }
        layout(width = width, height = height) {
            if (fitsOnOneRow) {
                toolbarPlaceable.placeRelative(
                    x = 0,
                    y = (height - toolbarPlaceable.height) / 2
                )
                optionsPlaceable.placeRelative(
                    x = width - optionsPlaceable.width,
                    y = (height - optionsPlaceable.height) / 2
                )
            } else {
                toolbarPlaceable.placeRelative(x = 0, y = 0)
                optionsPlaceable.placeRelative(
                    x = (width - optionsPlaceable.width).coerceAtLeast(minimumValue = 0),
                    y = toolbarPlaceable.height
                )
            }
        }
    }
}

/** Area 1: the optional repository selector and the sidebar with a name filter, branches, tags, remotes and stashes. */
@Composable
fun GitViewSidebarPane(viewModel: GitViewViewModel, actions: GitViewScreenActions, userHome: Path) {
    Column(modifier = Modifier.fillMaxSize().background(color = panelBackground())) {
        val choices = actions.repositoryChoices()
        if (choices.showSelector) {
            GitViewRepositorySelector(
                choices = choices,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
            )
            Divider(orientation = Orientation.Horizontal)
        }
        Box(modifier = Modifier.fillMaxWidth().weight(weight = 1f)) {
            GitViewSidebar(
                viewModel = viewModel,
                onDeleteBranch = actions.onDeleteBranchRequested,
                onRenameBranch = actions.onRenameBranchRequested,
                onBranchFromRef = actions.onNewBranchRequested,
                onCreateTag = actions.onCreateTagRequested,
                onDeleteTag = actions.onDeleteTagRequested,
                onCreatePullRequest = actions.onCreatePullRequestRequested,
                onCompareWithMain = actions.onCompareWithMainRequested,
                onAttachWorktree = actions.onAttachWorktreeRequested,
                onDetachWorktree = actions.onDetachWorktreeRequested,
                onLocalBranchCheckout = actions.onLocalBranchCheckout,
                onRemoteBranchCheckout = actions.onRemoteBranchCheckout,
                onRemoteBranchDelete = actions.onRemoteBranchDeleteRequested,
                onStashClick = actions.onStashClicked,
                onStashDelete = actions.onStashDeleteRequested,
                onRebaseBackupSelect = actions.onRebaseBackupSelect,
                onRebaseBackupOpen = actions.onRebaseBackupOpen,
                onRebaseBackupRollback = actions.onRebaseBackupRollback,
                onOpenWorktreeDirectory = actions.onOpenWorktreeDirectory,
                onRemovePullRequestWorktree = actions.onRemovePullRequestWorktreeRequested,
                onCleanupWorktrees = actions.onCleanupWorktrees,
                userHome = userHome
            )
        }
    }
}

/** Area 2: the commit table with the graph. History options live in the header. */
@Composable
fun GitViewHistoryPane(viewModel: GitViewViewModel, actions: GitViewScreenActions) {
    Column(modifier = Modifier.fillMaxSize().background(color = panelBackground())) {
        GitViewCommitTable(
            viewModel = viewModel,
            onCreateTagRequested = actions.onCreateTagRequested,
            onCompareWithMainRequested = actions.onCompareWithMainRequested,
            onSquashRequested = actions.onSquashClicked
        )
    }
}

/** Area 3: the pending files. */
@Composable
fun GitViewFilesPane(viewModel: GitViewViewModel, actions: GitViewScreenActions) {
    Box(modifier = Modifier.fillMaxSize().background(color = panelBackground())) {
        GitViewFileList(viewModel = viewModel, actions = actions)
    }
}

/** The hunks of the selected pending file, next to the pending files inside the changes card. */
@Composable
fun GitViewHunksPane(viewModel: GitViewViewModel, actions: GitViewScreenActions) {
    Box(modifier = Modifier.fillMaxSize().background(color = panelBackground())) {
        GitViewHunkList(viewModel = viewModel, actions = actions)
    }
}

/** The files of the selected commit. */
@Composable
fun GitViewCommitFilesPane(viewModel: GitViewViewModel, actions: GitViewScreenActions) {
    Box(modifier = Modifier.fillMaxSize().background(color = panelBackground())) {
        GitViewCommitFileList(viewModel = viewModel, actions = actions)
    }
}

/** The details of the selected commit: avatar, message, hash, parents, author, date and labels. */
@Composable
fun GitViewCommitDetailPane(viewModel: GitViewViewModel) {
    Box(modifier = Modifier.fillMaxSize().background(color = panelBackground())) {
        GitViewCommitDetailPanel(viewModel = viewModel)
    }
}

/** The summary of a Shift+click range: how many commits are selected and the oldest and newest short hashes. */
@Composable
fun GitViewCommitSelectionPane(viewModel: GitViewViewModel) {
    Box(modifier = Modifier.fillMaxSize().background(color = panelBackground())) {
        GitViewCommitSelectionSummary(viewModel = viewModel)
    }
}

@Composable
private fun MessageBanner(state: GitViewUiState, onRetry: () -> Unit, onDismiss: () -> Unit, onUndoSquash: () -> Unit) {
    val error = state.errorMessage
    val info = state.infoMessage
    if (error == null && info == null) {
        return
    }
    Row(
        modifier = Modifier.fillMaxWidth().background(color = actionButtonHoverBackground()).padding(horizontal = 12.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(space = 8.dp)
    ) {
        Icon(key = if (error != null) AllIconsKeys.General.Error else AllIconsKeys.General.Information, contentDescription = null)
        Text(text = error ?: info.orEmpty(), modifier = Modifier.weight(weight = 1f))
        if (squashUndoAvailable(state = state)) {
            Link(text = DiffyBundle.message("gitView.squash.undo"), onClick = onUndoSquash)
        }
        if (error != null) {
            Link(text = DiffyBundle.message("gitView.error.retry"), onClick = onRetry)
        }
        Link(text = DiffyBundle.message("gitView.message.dismiss"), onClick = onDismiss)
    }
}

/** The history options at the end of the Visual Git header: ordering, commit hashes, remote branches, and progress. */
@Composable
private fun HistoryOptions(viewModel: GitViewViewModel, state: GitViewUiState) {
    Row(
        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(space = 12.dp)
    ) {
        if (state.loading || state.backgroundFetchInProgress || state.stagingInProgress || state.stashApplyInProgress ||
            state.stashDeletionInProgress || state.stashInProgress || state.tagDeletionInProgress ||
            state.remoteBranchDeletionInProgress || state.branchCheckoutInProgress || state.pushInProgress ||
            state.tagCreationInProgress || state.commitAuthorUpdateInProgress ||
            state.squashInProgress || state.squashUndoInProgress
        ) {
            CircularProgressIndicator()
        }
        val useAncestorOrderingText = DiffyBundle.message("gitView.options.useAncestorOrdering")
        val useAncestorOrderingDescription = DiffyBundle.message("gitView.options.useAncestorOrdering.description")
        CheckboxRow(
            checked = state.historyOrder == HistoryOrder.ANCESTOR,
            onCheckedChange = { checked -> viewModel.setUseAncestorOrdering(enabled = checked) },
            modifier = Modifier.semantics { contentDescription = useAncestorOrderingDescription }
        ) {
            Text(text = useAncestorOrderingText)
        }
        val showCommitHashesText = DiffyBundle.message("gitView.options.showCommitHashes")
        val showCommitHashesDescription = DiffyBundle.message("gitView.options.showCommitHashes.description")
        CheckboxRow(
            checked = state.showCommitHashes,
            onCheckedChange = { checked -> viewModel.setShowCommitHashes(show = checked) },
            modifier = Modifier.semantics { contentDescription = showCommitHashesDescription }
        ) {
            Text(text = showCommitHashesText)
        }
        val showRemoteBranchesText = DiffyBundle.message("gitView.options.showRemoteBranches")
        val showRemoteBranchesDescription = DiffyBundle.message("gitView.options.showRemoteBranches.description")
        CheckboxRow(
            checked = state.historyScope.includeRemotes,
            onCheckedChange = { checked -> viewModel.setHistoryScope(scope = HistoryScope(includeRemotes = checked)) },
            modifier = Modifier.semantics { contentDescription = showRemoteBranchesDescription }
        ) {
            Text(text = showRemoteBranchesText)
        }
    }
}

/** Area 4: the commit panel below the pending files; empty when there is nothing to commit. */
@Composable
fun GitViewCommitPane(viewModel: GitViewViewModel, actions: GitViewScreenActions) {
    if (commitPanelVisible(state = viewModel.state.value)) {
        GitViewCommitPanel(viewModel = viewModel, onAuthorSettings = actions.onCommitAuthorSettingsRequested)
    }
}