@file:Suppress("ktlint:standard:function-naming")
@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.github.fnunezkanut.bbcloud.ui.pullrequest.board

import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.IntSize
import com.github.fnunezkanut.bbcloud.ui.pullrequests.PullRequestListKey
import com.intellij.openapi.diagnostic.logger
import kotlin.math.roundToInt

private object PullRequestBoardDragLogCategory

private val LOG = logger<PullRequestBoardDragLogCategory>()

/** The transient state of an in-panel card drag. All coordinates are root coordinates unless named otherwise. */
@Stable
class BoardDragState {
    var draggedCard: PullRequestBoardCard? by mutableStateOf(null)
        private set
    var pointerInRoot: Offset by mutableStateOf(Offset.Zero)
        private set
    var grabOffset: Offset by mutableStateOf(Offset.Zero)
        private set
    var cardSize: IntSize by mutableStateOf(IntSize.Zero)
        private set
    var boardOrigin: Offset by mutableStateOf(Offset.Zero)
    var hoveredColumn: PullRequestBoardColumn? by mutableStateOf(null)
        private set

    val columnBounds = mutableStateMapOf<PullRequestBoardColumn, Rect>()
    val cardBounds = mutableMapOf<PullRequestListKey, Rect>()

    fun start(card: PullRequestBoardCard, pointerInRoot: Offset, grabOffset: Offset, cardSize: IntSize) {
        draggedCard = card
        this.pointerInRoot = pointerInRoot
        this.grabOffset = grabOffset
        this.cardSize = cardSize
        hoveredColumn = columnAt(pointer = pointerInRoot)
    }

    fun dragBy(delta: Offset) {
        pointerInRoot += delta
        hoveredColumn = columnAt(pointer = pointerInRoot)
    }

    fun clear() {
        draggedCard = null
        pointerInRoot = Offset.Zero
        grabOffset = Offset.Zero
        cardSize = IntSize.Zero
        hoveredColumn = null
    }

    private fun columnAt(pointer: Offset): PullRequestBoardColumn? {
        return columnBounds.entries.firstOrNull { (_, bounds) -> bounds.contains(pointer) }?.key
    }
}

/**
 * Adds the in-panel drag gesture. Clicks are not affected because [detectDragGestures] waits for touch slop. The caller
 * attaches this only when the card has a visible valid target.
 */
internal fun Modifier.boardCardDrag(
    card: PullRequestBoardCard,
    dragState: BoardDragState,
    onDrop: (PullRequestBoardCard, PullRequestBoardColumn) -> Unit
): Modifier {
    return this
        .onGloballyPositioned { coordinates ->
            dragState.cardBounds[card.key] = coordinates.boundsInRoot()
        }
        .pointerInput(card.key, card.column) {
            detectDragGestures(
                onDragStart = { offset ->
                    val bounds = dragState.cardBounds[card.key]
                    val pointer = bounds?.let { rect -> rect.topLeft + offset } ?: offset
                    dragState.start(
                        card = card,
                        pointerInRoot = pointer,
                        grabOffset = offset,
                        cardSize = bounds?.let { rect ->
                            IntSize(
                                width = rect.width.roundToInt(),
                                height = rect.height.roundToInt()
                            )
                        } ?: IntSize.Zero
                    )
                    LOG.info(
                        "User started dragging pull request #${card.key.id} " +
                            "from ${card.column} on the PR Kanban board"
                    )
                },
                onDrag = { change, dragAmount ->
                    change.consume()
                    dragState.dragBy(delta = dragAmount)
                },
                onDragEnd = {
                    val dragged = dragState.draggedCard
                    val target = dragState.hoveredColumn
                    if (
                        dragged != null &&
                        target != null &&
                        boardMoveAction(from = dragged.column, to = target) != null
                    ) {
                        LOG.info(
                            "User dropped pull request #${dragged.key.id} on $target " +
                                "on the PR Kanban board"
                        )
                        onDrop(dragged, target)
                    } else {
                        LOG.info(
                            "User cancelled the drag of pull request " +
                                "#${dragged?.key?.id ?: card.key.id} on the PR Kanban board"
                        )
                    }
                    dragState.clear()
                },
                onDragCancel = {
                    LOG.info(
                        "User cancelled the drag of pull request #${card.key.id} " +
                            "on the PR Kanban board"
                    )
                    dragState.clear()
                }
            )
        }
}