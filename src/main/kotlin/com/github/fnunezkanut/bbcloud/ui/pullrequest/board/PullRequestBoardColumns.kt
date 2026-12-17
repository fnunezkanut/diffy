@file:Suppress("ktlint:standard:function-naming")
@file:OptIn(
    androidx.compose.foundation.ExperimentalFoundationApi::class,
    org.jetbrains.jewel.foundation.ExperimentalJewelApi::class
)

package com.github.fnunezkanut.bbcloud.ui.pullrequest.board

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.ui.components.RoundedBadge
import com.github.fnunezkanut.bbcloud.ui.components.actionButtonHoverBackground
import com.github.fnunezkanut.bbcloud.ui.components.dottedBorder
import org.jetbrains.jewel.foundation.theme.JewelTheme
import org.jetbrains.jewel.ui.component.Icon
import org.jetbrains.jewel.ui.component.Link
import org.jetbrains.jewel.ui.component.Text
import kotlin.math.roundToInt

private val COLUMN_SHAPE = RoundedCornerShape(10.dp)
private val COLUMN_ICON_SHAPE = RoundedCornerShape(6.dp)

/** The responsive board columns, including the drag ghost overlay. */
@Composable
internal fun PullRequestBoardColumns(
    state: PullRequestBoardUiState,
    source: PullRequestBoardSource,
    viewModel: PullRequestBoardViewModel,
    dragState: BoardDragState,
    onVisibleColumnsChanged: (List<PullRequestBoardColumn>) -> Unit,
    modifier: Modifier = Modifier
) {
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val visibleColumns = visibleBoardColumns(availableWidth = maxWidth)
        val needsHorizontalScroll = visibleColumns.size == 2 &&
            maxWidth < BOARD_COLUMN_MIN_WIDTH * 2 + BOARD_COLUMN_GAP
        LaunchedEffect(visibleColumns) {
            onVisibleColumnsChanged(visibleColumns)
            dragState.columnBounds.keys.retainAll(visibleColumns.toSet())
        }
        LaunchedEffect(visibleColumns, dragState.draggedCard) {
            val dragged = dragState.draggedCard ?: return@LaunchedEffect
            val target = validDropTarget(from = dragged.column)
            if (target !in visibleColumns) {
                dragState.clear()
            }
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .onGloballyPositioned { coordinates ->
                    dragState.boardOrigin = coordinates.boundsInRoot().topLeft
                }
        ) {
            val rowModifier = if (needsHorizontalScroll) {
                Modifier.fillMaxHeight().horizontalScroll(rememberScrollState())
            } else {
                Modifier.fillMaxSize()
            }
            Row(
                modifier = rowModifier,
                horizontalArrangement = Arrangement.spacedBy(BOARD_COLUMN_GAP)
            ) {
                for (column in visibleColumns) {
                    val columnState = state.columns.first { columnState -> columnState.column == column }
                    val columnModifier = if (needsHorizontalScroll) {
                        Modifier.width(BOARD_COLUMN_MIN_WIDTH).fillMaxHeight()
                    } else {
                        Modifier.weight(1f).fillMaxHeight()
                    }
                    PullRequestBoardColumnView(
                        columnState = columnState,
                        state = state,
                        source = source,
                        viewModel = viewModel,
                        dragState = dragState,
                        visibleColumns = visibleColumns,
                        modifier = columnModifier
                    )
                }
            }
            DragGhost(
                source = source,
                viewModel = viewModel,
                dragState = dragState
            )
        }
    }
}

@Composable
private fun PullRequestBoardColumnView(
    columnState: PullRequestBoardColumnState,
    state: PullRequestBoardUiState,
    source: PullRequestBoardSource,
    viewModel: PullRequestBoardViewModel,
    dragState: BoardDragState,
    visibleColumns: List<PullRequestBoardColumn>,
    modifier: Modifier = Modifier
) {
    val column = columnState.column
    val accent = PullRequestBoardColors.accent(column = column)
    val dragged = dragState.draggedCard
    val isDragActive = dragged != null
    val validTarget = dragged?.let { card -> validDropTarget(from = card.column) }
    val isValidTarget = isDragActive && column == validTarget
    val isPointerOver = isValidTarget && dragState.hoveredColumn == column
    val backgroundColor = if (isPointerOver) {
        accent.copy(alpha = DROP_TARGET_TINT_ALPHA)
    } else {
        PullRequestBoardColors.columnBackground()
    }
    Column(
        modifier = modifier
            .onGloballyPositioned { coordinates ->
                dragState.columnBounds[column] = coordinates.boundsInRoot()
            }
            .graphicsLayer {
                alpha = if (isDragActive && !isValidTarget) INACTIVE_COLUMN_ALPHA else 1f
            }
            .clip(COLUMN_SHAPE)
            .background(color = backgroundColor, shape = COLUMN_SHAPE)
            .border(
                width = 1.dp,
                color = if (isValidTarget) accent else JewelTheme.globalColors.borders.normal,
                shape = COLUMN_SHAPE
            )
            .then(
                if (isValidTarget) {
                    Modifier.dottedBorder(
                        color = accent,
                        width = 1.dp,
                        cornerRadius = 10.dp,
                        dashLength = 4.dp,
                        dashGap = 3.dp
                    )
                } else {
                    Modifier
                }
            )
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(3.dp)
                .background(
                    color = accent,
                    shape = RoundedCornerShape(topStart = 10.dp, topEnd = 10.dp)
                )
        )
        ColumnHeader(
            column = column,
            count = columnState.cards.size,
            hiddenOlderCount = columnState.hiddenOlderCount
        )
        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f),
            contentPadding = PaddingValues(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (columnState.cards.isEmpty()) {
                item {
                    Box(
                        modifier = Modifier.fillParentMaxSize().padding(16.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = DiffyBundle.message("board.column.empty"),
                            color = JewelTheme.globalColors.text.info,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            } else {
                items(items = columnState.cards, key = { card -> card.key }) { card ->
                    val target = validDropTarget(from = card.column)
                    val canDrag = isDraggable(card = card) && target in visibleColumns
                    val cardModifier = if (canDrag) {
                        Modifier.boardCardDrag(
                            card = card,
                            dragState = dragState,
                            onDrop = viewModel::onCardDropped
                        )
                    } else {
                        Modifier
                    }
                    PullRequestBoardCardView(
                        card = card,
                        source = source,
                        viewModel = viewModel,
                        modifier = cardModifier,
                        isDraggedOriginal = dragState.draggedCard?.key == card.key
                    )
                }
            }
        }
        if (
            column == PullRequestBoardColumn.Resolved &&
            (columnState.hiddenOlderCount > 0 || state.isShowingOlderResolved)
        ) {
            ResolvedFooter(
                hiddenOlderCount = columnState.hiddenOlderCount,
                isShowingOlderResolved = state.isShowingOlderResolved,
                onShowOlderResolvedChanged = viewModel::onShowOlderResolvedChanged
            )
        }
    }
}

@Composable
private fun ColumnHeader(column: PullRequestBoardColumn, count: Int, hiddenOlderCount: Int) {
    val accent = PullRequestBoardColors.accent(column = column)
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(
            modifier = Modifier
                .size(24.dp)
                .background(color = accent.copy(alpha = 0.16f), shape = COLUMN_ICON_SHAPE),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                key = PullRequestBoardColors.icon(column = column),
                contentDescription = null,
                modifier = Modifier.size(14.dp),
                tint = accent
            )
        }
        Text(
            text = DiffyBundle.message(column.titleKey),
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        RoundedBadge(
            text = count.toString(),
            fillColor = actionButtonHoverBackground()
        )
        if (column == PullRequestBoardColumn.Resolved && hiddenOlderCount > 0) {
            Text(
                text = DiffyBundle.message("board.column.resolved.hint"),
                color = JewelTheme.globalColors.text.info,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false)
            )
        }
    }
}

@Composable
private fun ResolvedFooter(hiddenOlderCount: Int, isShowingOlderResolved: Boolean, onShowOlderResolvedChanged: (Boolean) -> Unit) {
    Box(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        if (isShowingOlderResolved) {
            Link(
                text = DiffyBundle.message("board.resolved.hideOlder"),
                onClick = { onShowOlderResolvedChanged(false) }
            )
        } else {
            Link(
                text = DiffyBundle.message("board.resolved.showOlder", hiddenOlderCount),
                onClick = { onShowOlderResolvedChanged(true) }
            )
        }
    }
}

@Composable
private fun DragGhost(source: PullRequestBoardSource, viewModel: PullRequestBoardViewModel, dragState: BoardDragState) {
    val dragged = dragState.draggedCard ?: return
    if (dragState.cardSize.width <= 0) {
        return
    }
    val density = LocalDensity.current
    val width = with(density) { dragState.cardSize.width.toDp() }
    val offset = dragState.pointerInRoot - dragState.boardOrigin - dragState.grabOffset
    Box(
        modifier = Modifier
            .offset { IntOffset(offset.x.roundToInt(), offset.y.roundToInt()) }
            .width(width)
            .zIndex(1f)
    ) {
        PullRequestBoardCardView(
            card = dragged,
            source = source,
            viewModel = viewModel,
            isGhost = true
        )
    }
}

private const val DROP_TARGET_TINT_ALPHA = 0.10f
private const val INACTIVE_COLUMN_ALPHA = 0.60f