@file:Suppress("ktlint:standard:function-naming")

package com.github.fnunezkanut.bbcloud.ui.gitview

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.git.view.HistoryOrder
import com.github.fnunezkanut.bbcloud.git.view.HistoryScope
import com.github.fnunezkanut.bbcloud.ui.components.actionButtonHoverBackground
import com.github.fnunezkanut.bbcloud.ui.components.panelBackground
import org.jetbrains.jewel.ui.Orientation
import org.jetbrains.jewel.ui.component.Checkbox
import org.jetbrains.jewel.ui.component.CircularProgressIndicator
import org.jetbrains.jewel.ui.component.Divider
import org.jetbrains.jewel.ui.component.Icon
import org.jetbrains.jewel.ui.component.Link
import org.jetbrains.jewel.ui.component.ListComboBox
import org.jetbrains.jewel.ui.component.Text
import org.jetbrains.jewel.ui.icons.AllIconsKeys

/** The platform callbacks of the git view screen, supplied by [DiffyGitViewFileEditor]. */
class GitViewScreenActions(
    val available: Set<GitViewPlatformAction>,
    val onPlatformAction: (GitViewPlatformAction) -> Unit,
    val onWorktreePillClicked: () -> Unit,
    val onOpenFile: (String) -> Unit
)

/*
 * The `<project>.bitbucket` tab is made of several Compose panels that all read the same [GitViewViewModel]:
 * [GitViewHeader] (toolbar, branch header, messages), [GitViewSidebarPane] (area 1), [GitViewHistoryPane] (area 2)
 * and [GitViewFilesPane] (area 3). [DiffyGitViewFileEditor] arranges them with Swing splitters, next to the Swing
 * [GitViewDiffPane] (area 4).
 */

/** The top of the `<project>.bitbucket` tab: toolbar, branch header and message banner, full width. */
@Composable
fun GitViewHeader(viewModel: GitViewViewModel, actions: GitViewScreenActions) {
    val state = viewModel.state.value
    Column(modifier = Modifier.fillMaxWidth().background(color = panelBackground())) {
        GitViewToolbar(actions = actions, uncommittedCount = state.statusEntries.size, onRefresh = viewModel::onRefreshClicked)
        Divider(orientation = Orientation.Horizontal)
        GitViewBranchHeader(state = state, actions = actions, onPrune = viewModel::pruneMissingWorktrees)
        Divider(orientation = Orientation.Horizontal)
        MessageBanner(state = state, onRetry = viewModel::onRefreshClicked, onDismiss = viewModel::dismissMessages)
    }
}

/** Area 1: the sidebar with branches, tags, remotes and stashes. */
@Composable
fun GitViewSidebarPane(viewModel: GitViewViewModel) {
    Box(modifier = Modifier.fillMaxSize().background(color = panelBackground())) {
        GitViewSidebar(viewModel = viewModel)
    }
}

/** Area 2: the history options and the commit table with the graph. */
@Composable
fun GitViewHistoryPane(viewModel: GitViewViewModel) {
    val state = viewModel.state.value
    Column(modifier = Modifier.fillMaxSize().background(color = panelBackground())) {
        OptionsBar(viewModel = viewModel, state = state)
        Divider(orientation = Orientation.Horizontal)
        GitViewCommitTable(viewModel = viewModel)
    }
}

/** Area 3: the pending files. */
@Composable
fun GitViewFilesPane(viewModel: GitViewViewModel, actions: GitViewScreenActions) {
    Box(modifier = Modifier.fillMaxSize().background(color = panelBackground())) {
        GitViewFileList(viewModel = viewModel, actions = actions)
    }
}

@Composable
private fun MessageBanner(state: GitViewUiState, onRetry: () -> Unit, onDismiss: () -> Unit) {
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
        if (error != null) {
            Link(text = DiffyBundle.message("gitView.error.retry"), onClick = onRetry)
        }
        Link(text = DiffyBundle.message("gitView.message.dismiss"), onClick = onDismiss)
    }
}

@Composable
private fun OptionsBar(viewModel: GitViewViewModel, state: GitViewUiState) {
    val scopeOptions = listOf(DiffyBundle.message("gitView.options.allBranches"), DiffyBundle.message("gitView.options.currentBranch"))
    val orderOptions = listOf(DiffyBundle.message("gitView.options.dateOrder"), DiffyBundle.message("gitView.options.ancestorOrder"))
    val allBranches = state.historyScope as? HistoryScope.AllBranches
    val jumpTargets = filteredSidebar(state = state.copy(sidebarFilter = "")).let { sidebar -> sidebar.localBranches + sidebar.tags }
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(space = 12.dp)
    ) {
        ListComboBox(
            items = scopeOptions,
            selectedIndex = if (allBranches != null) 0 else 1,
            onSelectedItemChange = { index ->
                viewModel.setHistoryScope(
                    scope = if (index == 0) HistoryScope.AllBranches(includeRemotes = true) else HistoryScope.CurrentBranch
                )
            },
            modifier = Modifier.size(width = 150.dp, height = 28.dp)
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(space = 4.dp)) {
            Checkbox(
                checked = allBranches?.includeRemotes == true,
                onCheckedChange = { checked -> viewModel.setHistoryScope(scope = HistoryScope.AllBranches(includeRemotes = checked)) },
                enabled = allBranches != null
            )
            Text(text = DiffyBundle.message("gitView.options.showRemoteBranches"))
        }
        ListComboBox(
            items = orderOptions,
            selectedIndex = if (state.historyOrder == HistoryOrder.DATE) 0 else 1,
            onSelectedItemChange = { index -> viewModel.setHistoryOrder(order = if (index == 0) HistoryOrder.DATE else HistoryOrder.ANCESTOR) },
            modifier = Modifier.size(width = 150.dp, height = 28.dp)
        )
        if (state.loading || state.stagingInProgress) {
            CircularProgressIndicator()
        }
        Spacer(modifier = Modifier.weight(weight = 1f))
        if (jumpTargets.isNotEmpty()) {
            Text(text = DiffyBundle.message("gitView.options.jumpTo"))
            ListComboBox(
                items = listOf(DiffyBundle.message("gitView.options.jumpTo.placeholder")) + jumpTargets.map { ref -> ref.shortName },
                selectedIndex = 0,
                onSelectedItemChange = { index ->
                    jumpTargets.getOrNull(index - 1)?.let { ref -> viewModel.jumpToCommit(hash = ref.targetHash) }
                },
                modifier = Modifier.size(width = 200.dp, height = 28.dp)
            )
        }
    }
}