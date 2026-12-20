@file:Suppress("ktlint:standard:function-naming")
@file:OptIn(
    org.jetbrains.jewel.foundation.ExperimentalJewelApi::class,
    androidx.compose.foundation.ExperimentalFoundationApi::class
)

package com.github.fnunezkanut.bbcloud.ui.otherprojects

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.git.MainBranchSyncStatus
import com.github.fnunezkanut.bbcloud.project.WatchedProjectMapping
import com.github.fnunezkanut.bbcloud.project.WatchedProjectWorktreeRow
import com.github.fnunezkanut.bbcloud.ui.components.DiffyCompactOutlinedIconButton
import com.github.fnunezkanut.bbcloud.ui.components.DiffyTooltip
import com.github.fnunezkanut.bbcloud.ui.components.REPOSITORY_ICON_SIZE
import com.github.fnunezkanut.bbcloud.ui.main.ActionButtonOutlines
import com.github.fnunezkanut.bbcloud.ui.main.MainPanelStatusSupport
import com.intellij.ide.BrowserUtil
import org.jetbrains.jewel.foundation.layout.BasicTableLayout
import org.jetbrains.jewel.foundation.theme.JewelTheme
import org.jetbrains.jewel.ui.Orientation
import org.jetbrains.jewel.ui.component.Checkbox
import org.jetbrains.jewel.ui.component.Divider
import org.jetbrains.jewel.ui.component.Icon
import org.jetbrains.jewel.ui.component.Link
import org.jetbrains.jewel.ui.component.OutlinedButton
import org.jetbrains.jewel.ui.component.Text
import org.jetbrains.jewel.ui.component.TextField
import org.jetbrains.jewel.ui.component.VerticallyScrollableContainer
import org.jetbrains.jewel.ui.icons.AllIconsKeys
import kotlin.time.Clock

@Composable
fun WatchedProjectsScreen(viewModel: WatchedProjectsViewModel) {
    val state by viewModel.state
    Column(
        modifier = Modifier.fillMaxSize().padding(start = 8.dp, top = 8.dp, end = 8.dp)
    ) {
        if (state.rescanFailed) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    key = AllIconsKeys.General.Warning,
                    contentDescription = "Warning",
                    tint = JewelTheme.globalColors.text.warning
                )
                Text(
                    text = DiffyBundle.message("workspace.watchedProjects.rescan.failed"),
                    color = JewelTheme.globalColors.text.warning
                )
            }
        }
        if (state.card == WatchedProjectsCard.Listing) {
            WatchedProjectsFilterBar(
                showOnlyWatched = state.showOnlyWatched,
                query = state.searchQuery,
                onShowOnlyWatchedChange = viewModel::onShowOnlyWatchedChanged,
                onQueryChange = viewModel::onSearchQueryChanged,
                onClear = viewModel::onSearchCleared,
                checkoutEnabled = state.checkoutEnabled,
                onCheckoutProject = viewModel::onCheckoutProjectClicked
            )
        }
        if (state.card == WatchedProjectsCard.Empty) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                horizontalArrangement = Arrangement.End
            ) {
                CheckoutProjectButton(enabled = state.checkoutEnabled, onClick = viewModel::onCheckoutProjectClicked)
            }
        }
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when (state.card) {
                WatchedProjectsCard.Loading -> {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(text = DiffyBundle.message("workspace.watchedProjects.loading"))
                    }
                }

                WatchedProjectsCard.Empty -> {}
                WatchedProjectsCard.Listing -> {
                    if (state.visibleRows.isEmpty()) {
                        WatchedProjectsNoMatches(query = state.searchQuery)
                    } else {
                        WatchedProjectsTable(viewModel = viewModel)
                    }
                }
            }
        }
        WatchedProjectsFooter(
            state = state,
            onSync = viewModel::onSyncClicked,
            onPrune = viewModel::onPruneWorktreesClicked,
            onWorktreesHelp = viewModel::onWorktreesHelpClicked,
            onGoToWorkspace = viewModel::onGoToWorkspaceClicked
        )
    }
}

private enum class WatchedProjectsColumn {
    Watched,
    Remote,
    Local,
    Worktrees
}

private val TABLE_COLUMNS = WatchedProjectsColumn.entries
private const val COLUMN_COUNT = 4
private val CHECKBOX_WIDTH = 36.dp
private val CELL_BORDER_WIDTH = 8.dp

// Below this width the "Show only watched" checkbox stacks above the search field instead of sharing the row.
private val FILTER_BAR_STACK_THRESHOLD = 480.dp

// Floors for the three flexible columns (Remote, Local, Worktrees). BasicTableLayout sizes columns to their intrinsic
// width and only scales down when the content overflows the available width, so without a floor a narrow tool window
// would collapse these columns to their content width. The floors keep the columns legible before the proportional
// distribution computed in WatchedProjectsTable kicks in.
private val REMOTE_MIN_WIDTH = 120.dp
private val LOCAL_MIN_WIDTH = 120.dp
private val WORKTREES_MIN_WIDTH = 240.dp

// Flexible column weights in the historical 1:1:2 ratio (Remote:Local:Worktrees). The leftover width after the fixed
// Watched column and inter-cell padding is split across the three flexible columns in this ratio.
private const val REMOTE_WEIGHT = 1
private const val LOCAL_WEIGHT = 1
private const val WORKTREES_WEIGHT = 2
private const val FLEXIBLE_WEIGHT_TOTAL = REMOTE_WEIGHT + LOCAL_WEIGHT + WORKTREES_WEIGHT

/** Resolved pixel-independent widths for the three flexible columns, computed from the table's available width. */
private data class FlexibleColumnWidths(
    val remote: androidx.compose.ui.unit.Dp,
    val local: androidx.compose.ui.unit.Dp,
    val worktrees: androidx.compose.ui.unit.Dp
)

/**
 * The row above the table: the "Show only watched" checkbox, the search field, and the Checkout Project button. At
 * [FILTER_BAR_STACK_THRESHOLD] or wider the checkbox and the search field share the row as two equal halves with the
 * button to the right of the search field; narrower, the checkbox stacks above a row holding the search field and the
 * button.
 */
@Composable
private fun WatchedProjectsFilterBar(
    showOnlyWatched: Boolean,
    query: String,
    onShowOnlyWatchedChange: (Boolean) -> Unit,
    onQueryChange: (String) -> Unit,
    onClear: () -> Unit,
    checkoutEnabled: Boolean,
    onCheckoutProject: () -> Unit
) {
    // Hold the TextFieldValue here, above the layout branch, so the caret survives switching between the two layouts;
    // resync from the incoming query only when the backing text differs (for example after the clear icon).
    var fieldValue by remember { mutableStateOf(TextFieldValue(text = query)) }
    LaunchedEffect(query) {
        if (fieldValue.text != query) {
            fieldValue = TextFieldValue(text = query)
        }
    }
    val onFieldValueChange: (TextFieldValue) -> Unit = { updated ->
        fieldValue = updated
        onQueryChange(updated.text)
    }
    BoxWithConstraints(modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
        if (maxWidth >= FILTER_BAR_STACK_THRESHOLD) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ShowOnlyWatchedCheckbox(
                    checked = showOnlyWatched,
                    onCheckedChange = onShowOnlyWatchedChange,
                    modifier = Modifier.weight(1f)
                )
                WatchedProjectsSearchField(
                    fieldValue = fieldValue,
                    onFieldValueChange = onFieldValueChange,
                    onClear = onClear,
                    modifier = Modifier.weight(1f)
                )
                CheckoutProjectButton(enabled = checkoutEnabled, onClick = onCheckoutProject)
            }
        } else {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                ShowOnlyWatchedCheckbox(
                    checked = showOnlyWatched,
                    onCheckedChange = onShowOnlyWatchedChange,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    WatchedProjectsSearchField(
                        fieldValue = fieldValue,
                        onFieldValueChange = onFieldValueChange,
                        onClear = onClear,
                        modifier = Modifier.weight(1f)
                    )
                    CheckoutProjectButton(enabled = checkoutEnabled, onClick = onCheckoutProject)
                }
            }
        }
    }
}

/** The Checkout Project button: clones a repository of the workspace into the projects directory. */
@Composable
private fun CheckoutProjectButton(enabled: Boolean, onClick: () -> Unit) {
    DiffyTooltip(
        tooltip = {
            Text(text = DiffyBundle.message("workspace.watchedProjects.checkout.tooltip"))
        }
    ) {
        OutlinedButton(
            onClick = onClick,
            enabled = enabled,
            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    key = AllIconsKeys.Vcs.Clone,
                    contentDescription = DiffyBundle.message("workspace.watchedProjects.checkout.button")
                )
                Text(text = DiffyBundle.message("workspace.watchedProjects.checkout.button"), maxLines = 1)
            }
        }
    }
}

/** The "Show only watched" checkbox with a clickable label. */
@Composable
private fun ShowOnlyWatchedCheckbox(checked: Boolean, onCheckedChange: (Boolean) -> Unit, modifier: Modifier) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Checkbox(checked = checked, onCheckedChange = onCheckedChange)
        Text(
            text = DiffyBundle.message("workspace.watchedProjects.showOnlyWatched.label"),
            modifier = Modifier.clickable { onCheckedChange(!checked) }.pointerHoverIcon(PointerIcon.Hand),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** The filter field. Its text is the session-only [WatchedProjectsUiState.searchQuery]. */
@Composable
private fun WatchedProjectsSearchField(fieldValue: TextFieldValue, onFieldValueChange: (TextFieldValue) -> Unit, onClear: () -> Unit, modifier: Modifier) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        TextField(
            value = fieldValue,
            onValueChange = onFieldValueChange,
            modifier = Modifier.weight(1f),
            placeholder = { Text(text = DiffyBundle.message("workspace.watchedProjects.search.placeholder")) },
            leadingIcon = {
                Icon(
                    key = AllIconsKeys.Actions.Search,
                    contentDescription = DiffyBundle.message("workspace.watchedProjects.search.icon.description")
                )
            }
        )
        if (fieldValue.text.isNotEmpty()) {
            DiffyTooltip(
                tooltip = {
                    Text(text = DiffyBundle.message("workspace.watchedProjects.search.clear.tooltip"))
                }
            ) {
                Icon(
                    key = AllIconsKeys.Actions.Close,
                    contentDescription = DiffyBundle.message("workspace.watchedProjects.search.clear.tooltip"),
                    modifier = Modifier.clickable(onClick = onClear).pointerHoverIcon(PointerIcon.Hand)
                )
            }
        }
    }
}

/** The message shown in place of the table when the search query matches no project. */
@Composable
private fun WatchedProjectsNoMatches(query: String) {
    Box(
        modifier = Modifier.fillMaxSize().padding(8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = if (query.isBlank()) {
                DiffyBundle.message("workspace.watchedProjects.showOnlyWatched.noResults")
            } else {
                DiffyBundle.message("workspace.watchedProjects.search.noResults", query)
            },
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun WatchedProjectsTable(viewModel: WatchedProjectsViewModel) {
    val state by viewModel.state
    val visibleRows = state.visibleRows
    Column(modifier = Modifier.fillMaxSize()) {
        VerticallyScrollableContainer(modifier = Modifier.fillMaxSize()) {
            // BoxWithConstraints exposes the available width so the flexible columns can be sized to consume the whole
            // tool window. BasicTableLayout never grows columns past their intrinsic width, so the fill-to-width split
            // has to be computed here and handed to the cells as explicit widths.
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val flexibleWidths = computeFlexibleColumnWidths(availableWidth = maxWidth)
                val rows: List<List<@Composable () -> Unit>> = listOf(
                    watchedProjectsHeaderCells(
                        flexibleWidths = flexibleWidths
                    )
                ) + visibleRows.mapIndexed { index, row ->
                    watchedProjectRowCells(
                        row = row,
                        rowIndex = index,
                        flexibleWidths = flexibleWidths,
                        viewModel = viewModel
                    )
                }

                BasicTableLayout(
                    rowCount = visibleRows.size + 1,
                    columnCount = COLUMN_COUNT,
                    cellBorderColor = Color.Unspecified,
                    cellBorderWidth = CELL_BORDER_WIDTH,
                    rows = rows,
                    modifier = Modifier.fillMaxWidth().trimBottomPadding(trim = CELL_BORDER_WIDTH)
                )
            }
        }
    }
}

/** Reports a height smaller by [trim], removing the empty border BasicTableLayout reserves below the last row. */
private fun Modifier.trimBottomPadding(trim: androidx.compose.ui.unit.Dp): Modifier {
    return this.layout { measurable, constraints ->
        val placeable = measurable.measure(constraints)
        val trimPx = trim.roundToPx()
        layout(width = placeable.width, height = (placeable.height - trimPx).coerceAtLeast(0)) {
            placeable.place(x = 0, y = 0)
        }
    }
}

/**
 * Splits the width left after the fixed Watched column and the inter-cell padding across the three flexible
 * columns in the 1:1:2 ratio, so the table fills the whole available width. Falls back to the per-column floors when
 * the window is too narrow to honor the ratio; BasicTableLayout then scales everything down proportionally.
 */
private fun computeFlexibleColumnWidths(availableWidth: androidx.compose.ui.unit.Dp): FlexibleColumnWidths {
    // BasicTableLayout reserves cellBorderWidth on both edges and between every column (columnCount + 1 gaps).
    val totalPadding = CELL_BORDER_WIDTH * (COLUMN_COUNT + 1)
    val flexibleWidth = availableWidth - CHECKBOX_WIDTH - totalPadding
    val minimumFlexibleWidth = REMOTE_MIN_WIDTH + LOCAL_MIN_WIDTH + WORKTREES_MIN_WIDTH
    if (flexibleWidth <= minimumFlexibleWidth) {
        return FlexibleColumnWidths(
            remote = REMOTE_MIN_WIDTH,
            local = LOCAL_MIN_WIDTH,
            worktrees = WORKTREES_MIN_WIDTH
        )
    }
    val unit = flexibleWidth / FLEXIBLE_WEIGHT_TOTAL
    return FlexibleColumnWidths(
        remote = unit * REMOTE_WEIGHT,
        local = unit * LOCAL_WEIGHT,
        worktrees = unit * WORKTREES_WEIGHT
    )
}

private fun watchedProjectsHeaderCells(flexibleWidths: FlexibleColumnWidths): List<@Composable () -> Unit> {
    return TABLE_COLUMNS.map { column ->
        when (column) {
            WatchedProjectsColumn.Watched -> {
                {
                    Box(modifier = Modifier.width(CHECKBOX_WIDTH).fillMaxHeight())
                }
            }

            WatchedProjectsColumn.Remote -> {
                headerCell(
                    text = DiffyBundle.message("workspace.watchedProjects.column.remote"),
                    width = flexibleWidths.remote
                )
            }

            WatchedProjectsColumn.Local -> {
                headerCell(
                    text = DiffyBundle.message("workspace.watchedProjects.column.local"),
                    width = flexibleWidths.local
                )
            }

            WatchedProjectsColumn.Worktrees -> {
                headerCell(
                    text = DiffyBundle.message("workspace.watchedProjects.column.worktrees"),
                    width = flexibleWidths.worktrees
                )
            }
        }
    }
}

private fun headerCell(text: String, width: androidx.compose.ui.unit.Dp): @Composable () -> Unit {
    return {
        Box(
            modifier = Modifier.width(width),
            contentAlignment = Alignment.TopStart
        ) {
            Text(
                text = text,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

private fun watchedProjectRowCells(
    row: WatchedProjectRow,
    rowIndex: Int,
    flexibleWidths: FlexibleColumnWidths,
    viewModel: WatchedProjectsViewModel
): List<@Composable () -> Unit> {
    return TABLE_COLUMNS.map { column ->
        when (column) {
            WatchedProjectsColumn.Watched -> {
                stripedCell(rowIndex) {
                    Box(
                        modifier = Modifier.width(CHECKBOX_WIDTH).fillMaxHeight(),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        Checkbox(
                            checked = row.mapping.watched,
                            onCheckedChange = { watched ->
                                viewModel.onWatchedChanged(row.mapping, watched)
                            }
                        )
                    }
                }
            }

            WatchedProjectsColumn.Remote -> {
                stripedCell(rowIndex) {
                    RemoteCell(
                        row = row,
                        viewModel = viewModel,
                        modifier = Modifier.width(flexibleWidths.remote)
                    )
                }
            }

            WatchedProjectsColumn.Local -> {
                stripedCell(rowIndex) {
                    LocalCell(
                        row = row,
                        viewModel = viewModel,
                        modifier = Modifier.width(flexibleWidths.local)
                    )
                }
            }

            WatchedProjectsColumn.Worktrees -> {
                stripedCell(rowIndex) {
                    WorktreesCell(
                        row = row,
                        viewModel = viewModel,
                        modifier = Modifier.width(flexibleWidths.worktrees)
                    )
                }
            }
        }
    }
}

private fun stripedCell(rowIndex: Int, content: @Composable () -> Unit): @Composable () -> Unit {
    return {
        val stripeColor = JewelTheme.globalColors.borders.normal.copy(alpha = 0.12f)
        Box(
            modifier = Modifier.fillMaxSize().then(
                if (rowIndex % 2 == 1) {
                    Modifier.background(color = stripeColor)
                } else {
                    Modifier
                }
            ),
            contentAlignment = Alignment.TopStart
        ) {
            content()
        }
    }
}

@Composable
private fun RemoteCell(row: WatchedProjectRow, viewModel: WatchedProjectsViewModel, modifier: Modifier) {
    val icon = remember(row.avatarUrl, viewModel.state.value.avatarRevision) {
        viewModel.avatarIconFor(row.avatarUrl).toComposeImageBitmap()
    }
    val remoteModifier = if (row.remoteUrl != null) {
        modifier.clickable {
            BrowserUtil.browse(row.remoteUrl)
        }.pointerHoverIcon(PointerIcon.Hand)
    } else {
        modifier
    }
    DiffyTooltip(
        tooltip = { if (row.remoteUrl != null) Text(text = row.remoteUrl) },
        enabled = row.remoteUrl != null
    ) {
        Row(
            modifier = remoteModifier,
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Image(
                bitmap = icon,
                contentDescription = "Repository avatar",
                modifier = Modifier.size(REPOSITORY_ICON_SIZE),
                filterQuality = FilterQuality.High
            )
            Text(
                text = row.mapping.remoteRepoSlug,
                modifier = Modifier.weight(1f),
                color = if (row.remoteUrl != null) {
                    MainPanelStatusSupport.projectFoundForeground()
                } else {
                    JewelTheme.globalColors.text.disabled
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun LocalCell(row: WatchedProjectRow, viewModel: WatchedProjectsViewModel, modifier: Modifier) {
    Column(modifier = modifier) {
        DiffyTooltip(
            tooltip = { Text(text = row.mapping.localFolderPath) },
            enabled = row.mapping.localFolderPath.isNotBlank()
        ) {
            Text(
                text = row.localSlug,
                modifier = if (row.isLocalOpenable) {
                    Modifier.clickable { viewModel.onOpenLocalProject(row.mapping) }
                        .pointerHoverIcon(PointerIcon.Hand)
                } else {
                    Modifier
                },
                color = if (row.isLocalOpenable) {
                    JewelTheme.globalColors.text.normal
                } else {
                    JewelTheme.globalColors.text.disabled
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (row.isLocalOpenable && !row.localBranch.isNullOrBlank()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    key = AllIconsKeys.Vcs.Branch,
                    contentDescription = "Local branch"
                )
                Text(
                    text = row.localBranch,
                    modifier = Modifier.weight(1f),
                    color = JewelTheme.globalColors.text.info,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        row.mainBranchSync?.let { status -> MainBranchSyncLine(status = status) }
    }
}

@Composable
private fun MainBranchSyncLine(status: MainBranchSyncStatus) {
    val now = remember(status) { Clock.System.now() }
    if (!MainBranchSyncText.isWarning(status = status)) {
        Text(
            text = MainBranchSyncText.summary(status = status, now = now),
            color = JewelTheme.globalColors.text.info,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        return
    }
    DiffyTooltip(tooltip = { Text(text = MainBranchSyncText.warning(status = status)) }) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                key = AllIconsKeys.General.Warning,
                contentDescription = DiffyBundle.message("workspace.watchedProjects.mainSync.tooltip")
            )
            Text(
                text = status.branch ?: DiffyBundle.message("workspace.watchedProjects.mainSync.noMainBranch"),
                color = JewelTheme.globalColors.text.info,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun WorktreesCell(row: WatchedProjectRow, viewModel: WatchedProjectsViewModel, modifier: Modifier) {
    Column(modifier = modifier) {
        row.worktrees.forEach { worktree ->
            WorktreeEntry(
                mapping = row.mapping,
                worktree = worktree,
                viewModel = viewModel
            )
        }
    }
}

@Composable
private fun WorktreeEntry(mapping: WatchedProjectMapping, worktree: WatchedProjectWorktreeRow, viewModel: WatchedProjectsViewModel) {
    val label = if (worktree.branchName.isNullOrBlank()) {
        "#${worktree.prNumber}"
    } else {
        "#${worktree.prNumber}  ${worktree.branchName}"
    }
    DiffyTooltip(
        tooltip = {
            if (!worktree.branchName.isNullOrBlank()) {
                Text(text = worktree.branchName)
            }
        },
        enabled = !worktree.branchName.isNullOrBlank()
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                key = AllIconsKeys.General.Tree,
                contentDescription = "Worktree"
            )
            Link(
                text = label,
                onClick = { viewModel.onOpenWorktree(mapping, worktree) },
                modifier = Modifier.weight(1f),
                overflow = TextOverflow.Ellipsis
            )
            val removeTooltip = DiffyBundle.message("workspace.watchedProjects.worktree.remove.tooltip")
            DiffyTooltip(tooltip = { Text(text = removeTooltip) }) {
                DiffyCompactOutlinedIconButton(
                    icon = AllIconsKeys.Actions.GC,
                    contentDescription = DiffyBundle.message(
                        "workspace.watchedProjects.worktree.remove.contentDescription",
                        worktree.prNumber
                    ),
                    outlineColor = ActionButtonOutlines.red(),
                    enabled = true,
                    onClick = { viewModel.onRemoveWorktree(mapping = mapping, worktree = worktree) }
                )
            }
        }
    }
}

@Composable
private fun WatchedProjectsFooter(
    state: WatchedProjectsUiState,
    onSync: () -> Unit,
    onPrune: () -> Unit,
    onWorktreesHelp: () -> Unit,
    onGoToWorkspace: () -> Unit
) {
    Divider(
        orientation = Orientation.Horizontal,
        modifier = Modifier.fillMaxWidth()
    )
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = DiffyBundle.message("workspace.watchedProjects.footerNote.prefix"),
            color = JewelTheme.globalColors.text.info,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        Link(
            text = DiffyBundle.message("workspace.watchedProjects.footerNote.workspaceLink"),
            onClick = onGoToWorkspace
        )
        Text(
            text = DiffyBundle.message("workspace.watchedProjects.footerNote.suffix"),
            color = JewelTheme.globalColors.text.info,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.weight(1f))
        Link(
            text = DiffyBundle.message("workspace.watchedProjects.worktreesHelp.link"),
            onClick = onWorktreesHelp
        )
        if (state.syncVisible) {
            Spacer(modifier = Modifier.width(12.dp))
            DiffyTooltip(
                tooltip = {
                    Text(text = DiffyBundle.message("workspace.watchedProjects.prune.tooltip"))
                }
            ) {
                OutlinedButton(
                    onClick = onPrune,
                    enabled = state.pruneEnabled && state.syncEnabled && !state.checkoutInProgress,
                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            key = AllIconsKeys.Actions.MenuCut,
                            contentDescription = DiffyBundle.message("workspace.watchedProjects.prune.button")
                        )
                        Text(text = DiffyBundle.message("workspace.watchedProjects.prune.button"))
                    }
                }
            }
            Spacer(modifier = Modifier.width(8.dp))
            OutlinedButton(
                onClick = onSync,
                enabled = state.syncEnabled && state.pruneEnabled && !state.checkoutInProgress,
                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        key = AllIconsKeys.Actions.Refresh,
                        contentDescription = "Sync"
                    )
                    Text(text = DiffyBundle.message("workspace.watchedProjects.sync"))
                }
            }
        }
    }
}