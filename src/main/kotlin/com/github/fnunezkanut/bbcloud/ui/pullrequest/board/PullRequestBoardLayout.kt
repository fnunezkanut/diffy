package com.github.fnunezkanut.bbcloud.ui.pullrequest.board

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

internal val BOARD_COLUMN_MIN_WIDTH: Dp = 260.dp
internal val BOARD_COLUMN_GAP: Dp = 12.dp

/** Columns hidden first as the board gets narrower: Resolved, then Draft. */
internal val COLUMN_HIDE_ORDER = listOf(
    PullRequestBoardColumn.Resolved,
    PullRequestBoardColumn.Draft
)

/**
 * The columns that fit [availableWidth] at [minColumnWidth] plus [gap] between adjacent columns. The core Pending
 * Review and Requires Changes columns are always returned, even when they do not fit and the screen must scroll.
 */
internal fun visibleBoardColumns(availableWidth: Dp, minColumnWidth: Dp = BOARD_COLUMN_MIN_WIDTH, gap: Dp = BOARD_COLUMN_GAP): List<PullRequestBoardColumn> {
    val visible = PullRequestBoardColumn.entries.toMutableList()
    for (column in COLUMN_HIDE_ORDER) {
        val count = visible.size
        val requiredWidth = minColumnWidth * count + gap * (count - 1)
        if (requiredWidth <= availableWidth) {
            break
        }
        visible.remove(column)
    }
    return visible
}