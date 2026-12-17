package com.github.fnunezkanut.bbcloud.ui.pullrequest.board

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestState
import com.github.fnunezkanut.bbcloud.ui.components.editorBackground
import com.github.fnunezkanut.bbcloud.ui.components.mixColors
import com.github.fnunezkanut.bbcloud.ui.main.ActionButtonOutlines
import com.github.fnunezkanut.bbcloud.ui.main.PullRequestStateStyle
import org.jetbrains.jewel.ui.icon.IconKey
import org.jetbrains.jewel.ui.icons.AllIconsKeys

/** The plugin purple used for the "mine" accent bar. */
internal val BOARD_MINE_PURPLE = Color(0xFF8E44AD)

/** Theme-aware colors and icons of the PR Kanban columns. */
object PullRequestBoardColors {
    /** The accent of [column], resolved from the current theme on every recomposition. */
    @Composable
    fun accent(column: PullRequestBoardColumn): Color {
        return when (column) {
            PullRequestBoardColumn.Draft -> PullRequestStateStyle.draftColor()
            PullRequestBoardColumn.PendingReview -> PullRequestStateStyle.color(PullRequestState.Open)
            PullRequestBoardColumn.RequiresChanges -> ActionButtonOutlines.orange()
            PullRequestBoardColumn.Resolved -> PullRequestStateStyle.color(PullRequestState.Merged)
        }
    }

    /** The column icon key of [column]. */
    @Composable
    fun icon(column: PullRequestBoardColumn): IconKey {
        return when (column) {
            PullRequestBoardColumn.Draft -> AllIconsKeys.Actions.Edit
            PullRequestBoardColumn.PendingReview -> AllIconsKeys.Actions.Show
            PullRequestBoardColumn.RequiresChanges -> AllIconsKeys.General.BalloonWarning
            PullRequestBoardColumn.Resolved -> AllIconsKeys.Actions.Checked
        }
    }

    /** A column surface a little darker than the editor background. */
    @Composable
    fun columnBackground(): Color {
        return mixColors(first = editorBackground(), second = Color.Black, ratio = COLUMN_DARKEN_RATIO)
    }

    private const val COLUMN_DARKEN_RATIO = 0.04f
}