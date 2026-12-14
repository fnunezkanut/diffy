package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.git.view.GraphEdge
import com.github.fnunezkanut.bbcloud.git.view.GraphLayoutState
import com.github.fnunezkanut.bbcloud.git.view.GraphRow
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class CommitGraphCanvasTest {
    @Test
    fun `TrunkLineStroke - should split the outer width into two rails around the gap`() {
        // GIVEN
        val line = TrunkLineStroke(outerWidth = 4.5f, gapWidth = 1.5f)

        // THEN
        line.railWidth shouldBe 1.5f
    }

    @Test
    fun `edgeDrawOrder - should draw trunk edges of both halves first and keep the order inside each group`() {
        // GIVEN
        val trunkTop = GraphEdge(fromLane = 0, toLane = 0, colorIndex = GraphLayoutState.TRUNK_COLOR_INDEX, isTrunk = true)
        val otherTop = GraphEdge(fromLane = 1, toLane = 0, colorIndex = 1)
        val otherBottom = GraphEdge(fromLane = 0, toLane = 2, colorIndex = 2)
        val trunkBottom = GraphEdge(fromLane = 0, toLane = 0, colorIndex = GraphLayoutState.TRUNK_COLOR_INDEX, isTrunk = true)
        val row = GraphRow(
            commitHash = "abc",
            nodeLane = 0,
            colorIndex = GraphLayoutState.TRUNK_COLOR_INDEX,
            edgesTop = listOf(otherTop, trunkTop),
            edgesBottom = listOf(otherBottom, trunkBottom),
            laneCount = 3
        )

        // WHEN
        val order = edgeDrawOrder(row = row)

        // THEN
        order shouldBe listOf(
            RowEdge(edge = trunkTop, isTopHalf = true),
            RowEdge(edge = trunkBottom, isTopHalf = false),
            RowEdge(edge = otherTop, isTopHalf = true),
            RowEdge(edge = otherBottom, isTopHalf = false)
        )
    }

    @Test
    fun `edgeDrawOrder - should stay empty for a row without edges`() {
        // GIVEN
        val row = GraphRow(commitHash = "abc", nodeLane = 0, colorIndex = 0, edgesTop = emptyList(), edgesBottom = emptyList(), laneCount = 1)

        // THEN
        edgeDrawOrder(row = row) shouldBe emptyList()
    }
}