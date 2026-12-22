@file:Suppress("ktlint:standard:function-naming")
@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.github.fnunezkanut.bbcloud.ui.gitview

import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.HorizontalScrollbar
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalContextMenuRepresentation
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.ui.components.DiffyPluginIcons
import com.github.fnunezkanut.bbcloud.ui.components.DiffyTooltip
import com.github.fnunezkanut.bbcloud.ui.components.contextHelpForeground
import com.github.fnunezkanut.bbcloud.ui.components.panelBackground
import com.github.fnunezkanut.bbcloud.ui.otherprojects.toComposeImageBitmap
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.datetime.TimeZone
import org.jetbrains.jewel.bridge.retrieveColor
import org.jetbrains.jewel.foundation.theme.JewelTheme
import org.jetbrains.jewel.ui.Orientation
import org.jetbrains.jewel.ui.component.ContextMenuItemOption
import org.jetbrains.jewel.ui.component.ContextMenuRepresentation
import org.jetbrains.jewel.ui.component.Divider
import org.jetbrains.jewel.ui.component.Icon
import org.jetbrains.jewel.ui.component.Link
import org.jetbrains.jewel.ui.component.Text
import org.jetbrains.jewel.ui.component.VerticalScrollbar
import org.jetbrains.jewel.ui.icons.AllIconsKeys
import java.awt.Cursor
import kotlin.math.roundToInt
import kotlin.time.Clock

private val ROW_HEIGHT: Dp = 22.dp
private val AVATAR_SIZE: Dp = 16.dp
private val RESIZE_HANDLE_WIDTH: Dp = 8.dp
private val RESIZE_KEYBOARD_STEP_DP = 10
private const val LOAD_MORE_KEY = "load-more"
private const val STRIPE_ALPHA = 0.12f

/** Room kept free at the bottom of the commit list, and under the vertical scrollbar, for the horizontal scrollbar. */
private val HORIZONTAL_SCROLLBAR_RESERVE: Dp = 12.dp

/** The selection background of the uncommitted changes row, yellow so it differs from the blue commit selection. */
private val WORKING_TREE_SELECTED_LIGHT = Color(0xFFFFF1B3)
private val WORKING_TREE_SELECTED_DARK = Color(0xFF5C4F1E)

/**
 * The commit table: Graph, Date, Author, Commit and Description, with the "Uncommitted changes" row first. Clicking a
 * row highlights it, and the Uncommitted changes row also shows the changes view below. Up and Down move the highlight
 * and include that row. Shift+clicking a commit extends the selection from the last plain click to that row. The next
 * page loads when the last row becomes visible. A vertical scrollbar sits at the right edge below the header and stays
 * in place while the table scrolls sideways.
 *
 * Every visible column has a trailing resize handle in the header. Widths persist as IDE-wide view preferences. The
 * Commit column shows the short hash while Show Commit Hashes is on; hiding it omits its width and handle but keeps
 * its saved size. The Author cell shows a 16 dp avatar (the matched Bitbucket user, or the default author icon) and
 * the author name, with a tooltip for `Name <email>` and, when it differs, the matched Bitbucket display name.
 * Right-clicking a row selects it and opens Copy Commit Hash / Copy Short Commit Hash / Create Tag / Compare with
 * main / Compare with main tip for commit rows. Create Tag is omitted during git operations and while another tag
 * creation runs.
 */
@Composable
internal fun GitViewCommitTable(
    viewModel: GitViewViewModel,
    onCreateTagRequested: (GitTagTarget) -> Unit,
    onCompareWithMainRequested: (CompareWithMainTarget, CompareWithMainMode) -> Unit,
    onSquashRequested: () -> Unit
) {
    val state = viewModel.state.value
    val showCommitHashes = state.showCommitHashes
    val selectedHashes = remember(
        state.commits,
        state.highlightedCommitHash,
        state.commitSelectionAnchorHash,
        state.workingTreeSelected
    ) { selectedCommitHashes(state = state) }
    val shiftOnPress = remember { BooleanArray(size = 1) }
    val rows = remember(
        state.commits,
        state.graphRows,
        state.highlightedCommitHash,
        state.statusEntries,
        state.unpushedHashes,
        state.graphHeadLead,
        state.branchInfo
    ) {
        tableRows(state = state)
    }
    val selectedSegment = remember(rows, state.highlightedCommitHash, state.graphHeadLead, state.branchInfo) {
        selectedSegment(state = state)
    }
    val graphLaneMinimumWidthDp = graphColumnWidth(
        laneCount = rows.maxOfOrNull { row -> row.graph.laneCount } ?: 1
    ).value.roundToInt()
    val listState = rememberLazyListState()
    val focusRequester = remember { FocusRequester() }
    val formatter = remember { GitViewDateFormatter() }
    val avatarBitmaps = remember { HashMap<String, ImageBitmap>() }
    val now = Clock.System.now()
    val zone = remember { TimeZone.currentSystemDefault() }
    val selectedBackground = retrieveColor(key = "List.selectionBackground", default = panelBackground())
    val background = panelBackground()
    val stripedBackground = JewelTheme.globalColors.borders.normal.copy(alpha = STRIPE_ALPHA).compositeOver(background)
    val workingTreeSelectedBackground = if (JewelTheme.isDark) WORKING_TREE_SELECTED_DARK else WORKING_TREE_SELECTED_LIGHT

    LaunchedEffect(state.highlightedCommitHash, state.workingTreeSelected, rows.size) {
        val index = selectedRowIndex(rows = rows, state = state)
        val visible = listState.layoutInfo.visibleItemsInfo.map { item -> item.index }
        if (index >= 0 && index !in visible) {
            listState.animateScrollToItem(index = index)
        }
    }
    LaunchedEffect(listState, state.canLoadMore) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.key == LOAD_MORE_KEY }
            .distinctUntilChanged()
            .collect { atEnd ->
                if (atEnd && state.canLoadMore) {
                    viewModel.loadMore()
                }
            }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val viewportWidthDp = maxWidth.value.roundToInt()
        val layout = state.commitTableLayout
        val graphWidthDp = layout.resolvedGraphWidthDp(laneMinimumWidthDp = graphLaneMinimumWidthDp)
        val descriptionWidthDp = layout.resolvedDescriptionWidthDp(
            availableWidthDp = viewportWidthDp,
            graphWidthDp = graphWidthDp,
            showCommitHashes = showCommitHashes
        )
        val contentWidthDp = layout.visibleWidthDp(
            availableWidthDp = viewportWidthDp,
            graphLaneMinimumWidthDp = graphLaneMinimumWidthDp,
            showCommitHashes = showCommitHashes
        )
        val tableWidthDp = maxOf(viewportWidthDp, contentWidthDp)
        val hasHorizontalOverflow = contentWidthDp > viewportWidthDp
        val horizontalScrollState = rememberScrollState()
        var headerHeightPx by remember { mutableIntStateOf(0) }
        val headerHeight = with(LocalDensity.current) { headerHeightPx.toDp() }

        Box(modifier = Modifier.fillMaxSize()) {
            Column(modifier = Modifier.fillMaxSize().horizontalScroll(state = horizontalScrollState)) {
                Column(modifier = Modifier.width(width = tableWidthDp.dp).fillMaxHeight()) {
                    Column(modifier = Modifier.fillMaxWidth().onSizeChanged { size -> headerHeightPx = size.height }) {
                        HeaderRow(
                            layout = layout,
                            graphWidthDp = graphWidthDp,
                            descriptionWidthDp = descriptionWidthDp,
                            showCommitHashes = showCommitHashes,
                            onResize = viewModel::resizeCommitTableLayout,
                            onResizeFinished = viewModel::commitTableLayoutResizeFinished
                        )
                        Divider(orientation = Orientation.Horizontal)
                    }
                    CompositionLocalProvider(LocalContextMenuRepresentation provides ContextMenuRepresentation) {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(weight = 1f)
                                .focusRequester(focusRequester)
                                .focusable()
                                .onKeyEvent { event ->
                                    if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                                    val current = selectedRowIndex(rows = rows, state = state)
                                    val next = when (event.key) {
                                        Key.DirectionDown -> (current + 1).coerceAtMost(rows.lastIndex)
                                        Key.DirectionUp -> (current - 1).coerceAtLeast(0)
                                        else -> return@onKeyEvent false
                                    }
                                    rows.getOrNull(next)?.let { row -> selectRow(viewModel = viewModel, row = row) }
                                    true
                                },
                            contentPadding = PaddingValues(bottom = if (hasHorizontalOverflow) HORIZONTAL_SCROLLBAR_RESERVE else 0.dp)
                        ) {
                            itemsIndexed(items = rows, key = { _, row -> row.graph.commitHash }) { rowIndex, row ->
                                val highlighted = isRowHighlighted(
                                    row = row,
                                    state = state,
                                    selectedHashes = selectedHashes
                                )
                                val rowBackground = when {
                                    highlighted && row is CommitTableRow.WorkingTree -> workingTreeSelectedBackground
                                    highlighted -> selectedBackground
                                    rowIndex % 2 == 1 -> stripedBackground
                                    else -> background
                                }
                                ContextMenuArea(
                                    items = {
                                        when (row) {
                                            is CommitTableRow.WorkingTree -> {
                                                emptyList()
                                            }
                                            is CommitTableRow.Commit -> {
                                                buildList<ContextMenuItem> {
                                                    if (row.commit.hash in selectedHashes &&
                                                        squashAvailability(state = state) is SquashAvailability.Ready
                                                    ) {
                                                        add(
                                                            ContextMenuItemOption(
                                                                icon = DiffyPluginIcons.gitViewSquash,
                                                                actionType = null,
                                                                label = DiffyBundle.message(
                                                                    "gitView.commits.squashMenu",
                                                                    selectedHashes.size
                                                                ),
                                                                action = onSquashRequested
                                                            )
                                                        )
                                                    }
                                                    add(
                                                        ContextMenuItemOption(
                                                            icon = AllIconsKeys.Actions.Copy,
                                                            actionType = null,
                                                            label = DiffyBundle.message("gitView.commits.copyHash"),
                                                            action = { viewModel.copyCommitHash(commit = row.commit) }
                                                        )
                                                    )
                                                    add(
                                                        ContextMenuItemOption(
                                                            icon = AllIconsKeys.Actions.Copy,
                                                            actionType = null,
                                                            label = DiffyBundle.message("gitView.commits.copyShortHash"),
                                                            action = { viewModel.copyShortCommitHash(commit = row.commit) }
                                                        )
                                                    )
                                                    if (tagCreationAvailable(state = state)) {
                                                        add(
                                                            ContextMenuItemOption(
                                                                icon = AllIconsKeys.Nodes.Tag,
                                                                actionType = null,
                                                                label = DiffyBundle.message("gitView.tag.menu"),
                                                                action = {
                                                                    onCreateTagRequested(commitTagTarget(commit = row.commit))
                                                                }
                                                            )
                                                        )
                                                    }
                                                    addCompareWithMainItems(
                                                        onCompare = { mode ->
                                                            onCompareWithMainRequested(
                                                                commitCompareTarget(commit = row.commit),
                                                                mode
                                                            )
                                                        }
                                                    )
                                                }
                                            }
                                        }
                                    }
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(height = ROW_HEIGHT)
                                            .background(color = rowBackground)
                                            .pointerInput(row.graph.commitHash) {
                                                awaitPointerEventScope {
                                                    while (true) {
                                                        val event = awaitPointerEvent(pass = PointerEventPass.Initial)
                                                        if (event.type == PointerEventType.Press) {
                                                            shiftOnPress[0] = event.keyboardModifiers.isShiftPressed
                                                            if (event.buttons.isSecondaryPressed) {
                                                                focusRequester.requestFocus()
                                                                if (
                                                                    !isRowHighlighted(
                                                                        row = row,
                                                                        state = viewModel.state.value,
                                                                        selectedHashes = selectedHashes
                                                                    )
                                                                ) {
                                                                    selectRow(viewModel = viewModel, row = row)
                                                                }
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                            .clickable {
                                                focusRequester.requestFocus()
                                                val shift = shiftOnPress[0]
                                                shiftOnPress[0] = false
                                                if (shift && row is CommitTableRow.Commit) {
                                                    viewModel.extendCommitSelection(hash = row.commit.hash)
                                                } else {
                                                    selectRow(viewModel = viewModel, row = row)
                                                }
                                            },
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        GraphCell(
                                            row = row,
                                            width = graphWidthDp.dp,
                                            background = rowBackground
                                        )
                                        when (row) {
                                            is CommitTableRow.WorkingTree -> {
                                                WorkingTreeCells(
                                                    pendingCount = row.pendingCount,
                                                    layout = layout,
                                                    descriptionWidthDp = descriptionWidthDp,
                                                    showCommitHashes = showCommitHashes
                                                )
                                            }
                                            is CommitTableRow.Commit -> {
                                                CommitCells(
                                                    row = row,
                                                    dateText = formatter.format(
                                                        instant = row.commit.authorTime,
                                                        now = now,
                                                        timeZone = zone
                                                    ),
                                                    state = state,
                                                    selectedSegment = selectedSegment,
                                                    layout = layout,
                                                    descriptionWidthDp = descriptionWidthDp,
                                                    showCommitHashes = showCommitHashes,
                                                    viewModel = viewModel,
                                                    avatarBitmaps = avatarBitmaps
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                            if (state.canLoadMore) {
                                item(key = LOAD_MORE_KEY) {
                                    Box(
                                        modifier = Modifier.fillMaxWidth().padding(all = 6.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        if (state.loadingMore) {
                                            Text(
                                                text = DiffyBundle.message("gitView.commits.loadingMore"),
                                                color = contextHelpForeground()
                                            )
                                        } else {
                                            Link(
                                                text = DiffyBundle.message("gitView.commits.loadMore"),
                                                onClick = viewModel::loadMore
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (hasHorizontalOverflow) {
                HorizontalScrollbar(
                    adapter = rememberScrollbarAdapter(scrollState = horizontalScrollState),
                    modifier = Modifier.align(alignment = Alignment.BottomStart).fillMaxWidth()
                )
            }
            VerticalScrollbar(
                scrollState = listState,
                modifier = Modifier
                    .align(alignment = Alignment.TopEnd)
                    .fillMaxHeight()
                    .padding(top = headerHeight, bottom = if (hasHorizontalOverflow) HORIZONTAL_SCROLLBAR_RESERVE else 0.dp)
            )
        }
    }
}

/** The graph cell of a row. An unpushed commit shows a tooltip that explains its hollow node. */
@Composable
private fun GraphCell(row: CommitTableRow, width: Dp, background: Color) {
    if (row is CommitTableRow.Commit && row.graph.isUnpushed) {
        DiffyTooltip(tooltip = { Text(text = DiffyBundle.message("gitView.commits.unpushed.tooltip")) }) {
            Box(modifier = Modifier.width(width = width).fillMaxHeight()) {
                CommitGraphCanvas(row = row.graph, width = width, background = background)
            }
        }
    } else {
        CommitGraphCanvas(row = row.graph, width = width, background = background)
    }
}

private fun isRowHighlighted(row: CommitTableRow, state: GitViewUiState, selectedHashes: Set<String>): Boolean {
    return when (row) {
        is CommitTableRow.WorkingTree -> state.workingTreeSelected
        is CommitTableRow.Commit -> row.commit.hash in selectedHashes
    }
}

/** The index of the lead row, or -1 when none is. Up and Down continue from the last clicked commit of a range. */
private fun selectedRowIndex(rows: List<CommitTableRow>, state: GitViewUiState): Int {
    if (state.workingTreeSelected) {
        return rows.indexOfFirst { row -> row is CommitTableRow.WorkingTree }
    }
    val leadHash = state.highlightedCommitHash ?: return -1
    return rows.indexOfFirst { row -> row is CommitTableRow.Commit && row.commit.hash == leadHash }
}

private fun selectRow(viewModel: GitViewViewModel, row: CommitTableRow) {
    when (row) {
        is CommitTableRow.WorkingTree -> viewModel.selectWorkingTree()
        is CommitTableRow.Commit -> viewModel.highlightCommit(hash = row.commit.hash)
    }
}

@Composable
private fun HeaderRow(
    layout: GitViewCommitTableLayout,
    graphWidthDp: Int,
    descriptionWidthDp: Int,
    showCommitHashes: Boolean,
    onResize: (GitViewCommitColumn, Int) -> Unit,
    onResizeFinished: () -> Unit
) {
    // Intrinsic height keeps the full-height resize handles to the label height instead of the whole table height.
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).height(intrinsicSize = IntrinsicSize.Min),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ResizableHeaderCell(
            column = GitViewCommitColumn.GRAPH,
            label = DiffyBundle.message("gitView.column.graph"),
            widthDp = graphWidthDp,
            onResize = onResize,
            onResizeFinished = onResizeFinished,
            modifier = Modifier.padding(start = 4.dp)
        )
        ResizableHeaderCell(
            column = GitViewCommitColumn.DATE,
            label = DiffyBundle.message("gitView.column.date"),
            widthDp = layout.dateWidthDp,
            onResize = onResize,
            onResizeFinished = onResizeFinished
        )
        ResizableHeaderCell(
            column = GitViewCommitColumn.AUTHOR,
            label = DiffyBundle.message("gitView.column.author"),
            widthDp = layout.authorWidthDp,
            onResize = onResize,
            onResizeFinished = onResizeFinished
        )
        if (showCommitHashes) {
            ResizableHeaderCell(
                column = GitViewCommitColumn.COMMIT,
                label = DiffyBundle.message("gitView.column.commit"),
                widthDp = layout.commitWidthDp,
                onResize = onResize,
                onResizeFinished = onResizeFinished
            )
        }
        ResizableHeaderCell(
            column = GitViewCommitColumn.DESCRIPTION,
            label = DiffyBundle.message("gitView.column.description"),
            widthDp = descriptionWidthDp,
            onResize = onResize,
            onResizeFinished = onResizeFinished
        )
    }
}

@Composable
private fun ResizableHeaderCell(
    column: GitViewCommitColumn,
    label: String,
    widthDp: Int,
    onResize: (GitViewCommitColumn, Int) -> Unit,
    onResizeFinished: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(modifier = Modifier.width(width = widthDp.dp).then(modifier)) {
        Text(
            text = label,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.fillMaxWidth().padding(end = RESIZE_HANDLE_WIDTH),
            maxLines = 1
        )
        ColumnResizeHandle(
            columnLabel = label,
            currentWidthDp = widthDp,
            onResize = { width -> onResize(column, width) },
            onResizeFinished = onResizeFinished,
            modifier = Modifier.align(alignment = Alignment.CenterEnd)
        )
    }
}

/** The draggable trailing edge of a commit-table header cell. */
@Composable
private fun ColumnResizeHandle(columnLabel: String, currentWidthDp: Int, onResize: (Int) -> Unit, onResizeFinished: () -> Unit, modifier: Modifier = Modifier) {
    val density = LocalDensity.current.density
    val currentWidth by rememberUpdatedState(newValue = currentWidthDp)
    var dragWidthDp by remember { mutableStateOf(value = 0f) }
    var dragging by remember { mutableStateOf(value = false) }
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    val resizeLabel = DiffyBundle.message("gitView.column.resize", columnLabel)

    Box(
        modifier = modifier
            .width(width = RESIZE_HANDLE_WIDTH)
            .fillMaxHeight()
            .hoverable(interactionSource = interactionSource)
            .pointerHoverIcon(icon = PointerIcon(Cursor.getPredefinedCursor(Cursor.E_RESIZE_CURSOR)))
            .pointerInput(columnLabel, density) {
                detectDragGestures(
                    onDragStart = { _ ->
                        dragWidthDp = currentWidth.toFloat()
                        dragging = true
                    },
                    onDragEnd = {
                        dragging = false
                        onResizeFinished()
                    },
                    onDragCancel = {
                        dragging = false
                        onResizeFinished()
                    },
                    onDrag = { change, dragAmount ->
                        change.consume()
                        dragWidthDp += dragAmount.x / density
                        onResize(dragWidthDp.roundToInt())
                    }
                )
            }
            .focusable(interactionSource = interactionSource)
            .onKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                val delta = when (event.key) {
                    Key.DirectionLeft -> -RESIZE_KEYBOARD_STEP_DP
                    Key.DirectionRight -> RESIZE_KEYBOARD_STEP_DP
                    else -> return@onKeyEvent false
                }
                onResize(currentWidth + delta)
                onResizeFinished()
                true
            }
            .semantics { contentDescription = resizeLabel },
        contentAlignment = Alignment.Center
    ) {
        val handleColor = if (hovered || dragging) contextHelpForeground() else contextHelpForeground().copy(alpha = 0.35f)
        Box(
            modifier = Modifier
                .width(width = 1.dp)
                .fillMaxHeight()
                .background(color = handleColor)
        )
    }
}

@Composable
private fun WorkingTreeCells(pendingCount: Int, layout: GitViewCommitTableLayout, descriptionWidthDp: Int, showCommitHashes: Boolean) {
    Text(text = "", modifier = Modifier.width(width = layout.dateWidthDp.dp))
    Text(text = "", modifier = Modifier.width(width = layout.authorWidthDp.dp))
    if (showCommitHashes) {
        Text(text = "", modifier = Modifier.width(width = layout.commitWidthDp.dp))
    }
    Text(
        text = DiffyBundle.message("gitView.commits.uncommitted", pendingCount),
        fontWeight = FontWeight.Bold,
        modifier = Modifier.width(width = descriptionWidthDp.dp),
        maxLines = 1
    )
}

@Composable
private fun CommitCells(
    row: CommitTableRow.Commit,
    dateText: String,
    state: GitViewUiState,
    selectedSegment: Int?,
    layout: GitViewCommitTableLayout,
    descriptionWidthDp: Int,
    showCommitHashes: Boolean,
    viewModel: GitViewViewModel,
    avatarBitmaps: MutableMap<String, ImageBitmap>
) {
    val commit = row.commit
    val match = viewModel.authorMatch(commit = commit)
    Text(
        text = dateText,
        modifier = Modifier.width(width = layout.dateWidthDp.dp),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
    )
    Box(modifier = Modifier.width(width = layout.authorWidthDp.dp).padding(end = 8.dp)) {
        DiffyTooltip(
            tooltip = {
                Column {
                    Text(text = authorIdentityLine(authorName = commit.authorName, authorEmail = commit.authorEmail))
                    bitbucketNameLine(authorName = commit.authorName, bitbucketDisplayName = match?.displayName)?.let { name ->
                        Text(text = DiffyBundle.message("gitView.commits.author.bitbucket", name))
                    }
                }
            }
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(space = 6.dp)
            ) {
                AuthorAvatar(
                    avatarUrl = match?.avatarUrl,
                    revision = state.authorAvatarRevision,
                    loadedIcon = viewModel::loadedAvatarIcon,
                    bitmaps = avatarBitmaps
                )
                Text(
                    text = authorCellText(authorName = commit.authorName, authorEmail = commit.authorEmail),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(weight = 1f, fill = false)
                )
            }
        }
    }
    if (showCommitHashes) {
        Text(
            text = commit.shortHash,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.width(width = layout.commitWidthDp.dp),
            maxLines = 1
        )
    }
    Row(
        modifier = Modifier.width(width = descriptionWidthDp.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(space = 4.dp)
    ) {
        val selected = row.graph.segmentId == selectedSegment
        refChipsFor(
            commit = commit,
            branchWorktreeStates = state.branchWorktreeStates,
            selected = selected
        ).forEach { chip -> GitViewRefChip(chip = chip) }
        Text(
            text = commit.subject,
            modifier = Modifier.weight(weight = 1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** The 16 dp author avatar: the loaded Bitbucket avatar, else the default author icon used across the plugin. */
@Composable
private fun AuthorAvatar(avatarUrl: String?, revision: Int, loadedIcon: (String) -> javax.swing.Icon?, bitmaps: MutableMap<String, ImageBitmap>) {
    val bitmap = remember(avatarUrl, revision) {
        if (avatarUrl == null) {
            return@remember null
        }
        bitmaps[avatarUrl] ?: loadedIcon(avatarUrl)?.toComposeImageBitmap()?.also { image ->
            bitmaps[avatarUrl] = image
        }
    }
    if (bitmap != null) {
        Image(
            bitmap = bitmap,
            contentDescription = null,
            modifier = Modifier.size(size = AVATAR_SIZE).clip(shape = CircleShape),
            filterQuality = FilterQuality.High
        )
    } else {
        Icon(
            key = AllIconsKeys.General.User,
            contentDescription = null,
            modifier = Modifier.size(size = AVATAR_SIZE)
        )
    }
}