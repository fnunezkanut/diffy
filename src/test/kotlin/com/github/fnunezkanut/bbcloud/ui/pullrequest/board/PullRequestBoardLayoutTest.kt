package com.github.fnunezkanut.bbcloud.ui.pullrequest.board

import androidx.compose.ui.unit.dp
import io.kotest.matchers.collections.shouldContainExactly
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class PullRequestBoardLayoutTest {
    @Test
    fun `visibleBoardColumns - should show all four at the exact four-column threshold`() {
        // GIVEN exactly enough width for four columns and three gaps
        val width = 1076.dp

        // WHEN columns are resolved
        val columns = visibleBoardColumns(availableWidth = width)

        // THEN all four stay in enum order
        columns shouldContainExactly PullRequestBoardColumn.entries
    }

    @Test
    fun `visibleBoardColumns - should hide Resolved just below the four-column threshold`() {
        // GIVEN one dp less than the four-column threshold
        val width = 1075.dp

        // WHEN columns are resolved
        val columns = visibleBoardColumns(availableWidth = width)

        // THEN Resolved is hidden first
        columns shouldContainExactly listOf(
            PullRequestBoardColumn.Draft,
            PullRequestBoardColumn.PendingReview,
            PullRequestBoardColumn.RequiresChanges
        )
    }

    @Test
    fun `visibleBoardColumns - should hide Draft just below the three-column threshold`() {
        // GIVEN exactly three columns, then one dp less
        val threeColumns = visibleBoardColumns(availableWidth = 804.dp)
        val twoColumns = visibleBoardColumns(availableWidth = 803.dp)

        // THEN Draft is hidden after Resolved
        threeColumns shouldContainExactly listOf(
            PullRequestBoardColumn.Draft,
            PullRequestBoardColumn.PendingReview,
            PullRequestBoardColumn.RequiresChanges
        )
        twoColumns shouldContainExactly listOf(
            PullRequestBoardColumn.PendingReview,
            PullRequestBoardColumn.RequiresChanges
        )
    }

    @Test
    fun `visibleBoardColumns - should always return the two core columns when they do not fit`() {
        // GIVEN a width narrower than the two core columns
        val width = 100.dp

        // WHEN columns are resolved
        val columns = visibleBoardColumns(availableWidth = width)

        // THEN the screen can horizontally scroll the two core columns
        columns shouldContainExactly listOf(
            PullRequestBoardColumn.PendingReview,
            PullRequestBoardColumn.RequiresChanges
        )
    }
}