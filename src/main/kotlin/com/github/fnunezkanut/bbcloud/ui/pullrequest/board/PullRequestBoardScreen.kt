@file:Suppress("ktlint:standard:function-naming")
@file:OptIn(
    androidx.compose.foundation.ExperimentalFoundationApi::class,
    org.jetbrains.jewel.foundation.ExperimentalJewelApi::class
)

package com.github.fnunezkanut.bbcloud.ui.pullrequest.board

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.ui.components.DiffyTooltip
import com.github.fnunezkanut.bbcloud.ui.components.NotConfiguredContent
import com.github.fnunezkanut.bbcloud.ui.main.CenteredError
import com.github.fnunezkanut.bbcloud.ui.main.CenteredMessage
import com.github.fnunezkanut.bbcloud.ui.main.MainPanelStatusSupport
import com.github.fnunezkanut.bbcloud.ui.pullrequests.ProjectScopeComboBox
import com.github.fnunezkanut.bbcloud.ui.pullrequests.PullRequestListingSource
import com.github.fnunezkanut.bbcloud.ui.pullrequests.UserScopeComboBox
import com.intellij.ide.BrowserUtil
import com.intellij.openapi.diagnostic.logger
import org.jetbrains.jewel.foundation.theme.JewelTheme
import org.jetbrains.jewel.ui.component.CheckboxRow
import org.jetbrains.jewel.ui.component.DefaultButton
import org.jetbrains.jewel.ui.component.Icon
import org.jetbrains.jewel.ui.component.Link
import org.jetbrains.jewel.ui.component.OutlinedButton
import org.jetbrains.jewel.ui.component.Text
import org.jetbrains.jewel.ui.component.TextField
import org.jetbrains.jewel.ui.icons.AllIconsKeys

private object PullRequestBoardScreenLogCategory

private val LOG = logger<PullRequestBoardScreenLogCategory>()

/** The stateless PR Kanban screen: header, filters, responsive columns and source warnings. */
@Composable
internal fun PullRequestBoardScreen(viewModel: PullRequestBoardViewModel, source: PullRequestBoardSource) {
    val state by viewModel.state
    val headerState by source.headerState
    val dragState = remember { BoardDragState() }
    var visibleColumns by remember {
        mutableStateOf(PullRequestBoardColumn.entries.toList())
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .onPreviewKeyEvent { event ->
                if (
                    event.type == KeyEventType.KeyDown &&
                    event.key == Key.Escape &&
                    dragState.draggedCard != null
                ) {
                    LOG.info("User cancelled the PR Kanban drag with Escape")
                    dragState.clear()
                    true
                } else {
                    false
                }
            }
    ) {
        BoardHeader(
            state = state,
            headerState = headerState,
            viewModel = viewModel
        )
        BoardFilterRow(
            state = state,
            viewModel = viewModel,
            visibleColumns = visibleColumns
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(color = JewelTheme.globalColors.borders.normal)
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(top = 12.dp)
        ) {
            BoardBody(
                state = state,
                source = source,
                viewModel = viewModel,
                dragState = dragState,
                onVisibleColumnsChanged = { columns -> visibleColumns = columns }
            )
        }
        FailedSources(
            failedSources = state.failedSources,
            modifier = Modifier.padding(top = 8.dp)
        )
    }
}

@Composable
private fun BoardHeader(
    state: PullRequestBoardUiState,
    headerState: com.github.fnunezkanut.bbcloud.ui.otherprojects.WorkspaceHeaderState,
    viewModel: PullRequestBoardViewModel
) {
    var searchField by remember { mutableStateOf(TextFieldValue(text = state.searchText)) }
    LaunchedEffect(state.searchText) {
        if (searchField.text != state.searchText) {
            searchField = TextFieldValue(text = state.searchText)
        }
    }
    Row(
        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = DiffyBundle.message("board.title"),
            fontWeight = FontWeight.SemiBold,
            fontSize = 18.sp,
            maxLines = 1
        )
        val workspaceUrl = headerState.workspaceUrl
        if (workspaceUrl != null) {
            val workspaceName = headerState.workspaceName
                ?: workspaceUrl.trimEnd('/')
                    .substringBeforeLast("/workspace/overview")
                    .substringAfterLast('/')
            Link(
                text = workspaceName,
                onClick = {
                    LOG.info("User opened the Bitbucket workspace overview from the PR Kanban board")
                    BrowserUtil.browse(workspaceUrl)
                }
            )
        }
        Spacer(modifier = Modifier.weight(1f))
        TextField(
            value = searchField,
            onValueChange = { updated ->
                searchField = updated
                viewModel.onSearchTextChanged(text = updated.text)
            },
            placeholder = { Text(text = DiffyBundle.message("board.search.placeholder")) },
            leadingIcon = {
                Icon(key = AllIconsKeys.Actions.Search, contentDescription = null)
            },
            modifier = Modifier.width(260.dp)
        )
        OutlinedButton(
            onClick = viewModel::onRefreshClicked,
            enabled = headerState.isRefreshEnabled
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(key = AllIconsKeys.Actions.Refresh, contentDescription = null)
                Text(text = DiffyBundle.message("otherProjects.refresh"))
            }
        }
        if (headerState.isCreatePullRequestVisible) {
            DefaultButton(onClick = viewModel::onCreatePullRequestClicked) {
                Text(text = DiffyBundle.message("main.pullRequests.create"))
            }
        }
    }
}

@Composable
private fun BoardFilterRow(state: PullRequestBoardUiState, viewModel: PullRequestBoardViewModel, visibleColumns: List<PullRequestBoardColumn>) {
    val hiddenColumns = PullRequestBoardColumn.entries.filter { column -> column !in visibleColumns }
    Row(
        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        UserScopeComboBox(
            userScope = state.filter.userScope,
            onUserScopeChanged = viewModel::onUserScopeChanged
        )
        ProjectScopeComboBox(
            projectScope = state.filter.projectScope,
            isProjectScopeOffered = state.isProjectScopeOffered,
            onProjectScopeChanged = viewModel::onProjectScopeChanged
        )
        CheckboxRow(
            text = DiffyBundle.message("pullRequests.exclude.approvedByMe"),
            checked = state.filter.excludeApprovedByMe,
            onCheckedChange = viewModel::onExcludeApprovedByMeChanged
        )
        if (state.isUserFilterUnavailable) {
            Text(
                text = DiffyBundle.message("pullRequests.userFilterUnavailable"),
                color = MainPanelStatusSupport.warningForeground()
            )
        }
        Spacer(modifier = Modifier.weight(1f))
        if (hiddenColumns.isNotEmpty()) {
            DiffyTooltip(
                tooltip = {
                    Column {
                        hiddenColumns.forEach { column ->
                            Text(text = DiffyBundle.message(column.titleKey))
                        }
                    }
                }
            ) {
                Text(
                    text = DiffyBundle.message("board.columns.hidden", hiddenColumns.size),
                    color = JewelTheme.globalColors.text.info,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun BoardBody(
    state: PullRequestBoardUiState,
    source: PullRequestBoardSource,
    viewModel: PullRequestBoardViewModel,
    dragState: BoardDragState,
    onVisibleColumnsChanged: (List<PullRequestBoardColumn>) -> Unit
) {
    when (state.content) {
        PullRequestBoardContent.NotConfigured -> {
            NotConfiguredContent(
                onGoToSettings = viewModel::onGoToSettings,
                modifier = Modifier.fillMaxSize()
            )
        }
        PullRequestBoardContent.Hidden,
        PullRequestBoardContent.Loading -> {
            CenteredMessage(message = DiffyBundle.message("main.pullRequests.loading"))
        }
        PullRequestBoardContent.Error -> {
            CenteredError(message = DiffyBundle.message("pullRequests.overview.loadFailed"))
        }
        PullRequestBoardContent.Empty -> {
            CenteredMessage(message = DiffyBundle.message("pullRequests.overview.none"))
        }
        PullRequestBoardContent.FilteredEmpty -> {
            CenteredMessage(message = DiffyBundle.message("pullRequests.noneMatchFilters"))
        }
        PullRequestBoardContent.SearchEmpty -> {
            CenteredMessage(message = DiffyBundle.message("board.search.noMatch"))
        }
        PullRequestBoardContent.CurrentProjectUnavailable -> {
            CenteredMessage(
                message = DiffyBundle.message("pullRequests.overview.currentProjectUnavailable")
            )
        }
        PullRequestBoardContent.Board -> {
            PullRequestBoardColumns(
                state = state,
                source = source,
                viewModel = viewModel,
                dragState = dragState,
                onVisibleColumnsChanged = onVisibleColumnsChanged
            )
        }
    }
}

@Composable
private fun FailedSources(failedSources: Set<PullRequestListingSource>, modifier: Modifier = Modifier) {
    val messageKeys = failedSourceMessageKeys(failedSources = failedSources)
    if (messageKeys.isEmpty()) {
        return
    }
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        messageKeys.forEach { key ->
            Text(
                text = DiffyBundle.message(key),
                color = MainPanelStatusSupport.warningForeground()
            )
        }
    }
}

private fun failedSourceMessageKeys(failedSources: Set<PullRequestListingSource>): List<String> {
    val keys = mutableListOf<String>()
    if (
        PullRequestListingSource.ProjectOpen in failedSources ||
        PullRequestListingSource.ProjectResolved in failedSources
    ) {
        keys.add("pullRequests.sourceFailed.project")
    }
    if (
        PullRequestListingSource.WatchedOpen in failedSources ||
        PullRequestListingSource.WatchedResolved in failedSources
    ) {
        keys.add("pullRequests.sourceFailed.watched")
    }
    if (PullRequestListingSource.WorkspaceAuthored in failedSources) {
        keys.add("pullRequests.sourceFailed.authored")
    }
    return keys
}