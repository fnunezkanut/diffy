@file:Suppress("ktlint:standard:function-naming")

package com.github.fnunezkanut.bbcloud.ui.gitview

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.github.fnunezkanut.bbcloud.git.view.GraphEdge
import com.github.fnunezkanut.bbcloud.git.view.GraphRow
import org.jetbrains.jewel.foundation.theme.JewelTheme

/** The lane colors of the commit graph, in a light and a dark variant that both read well on the theme background. */
internal object GitGraphPalette {
    private val light = listOf(
        Color(0xFF2F6FDB),
        Color(0xFFE0731A),
        Color(0xFF3C9A4B),
        Color(0xFF8E44AD),
        Color(0xFFD03A3A),
        Color(0xFF1F9AA5),
        Color(0xFFC79A00),
        Color(0xFFCC4C9B)
    )
    private val dark = listOf(
        Color(0xFF5C93F0),
        Color(0xFFF0954A),
        Color(0xFF65BF73),
        Color(0xFFB57BD0),
        Color(0xFFEB6A6A),
        Color(0xFF4CC3CD),
        Color(0xFFE5C04A),
        Color(0xFFE47DBC)
    )

    @Composable
    fun color(index: Int): Color {
        val colors = if (JewelTheme.isDark) dark else light
        return colors[index.mod(colors.size)]
    }

    @Composable
    fun colors(): List<Color> {
        return if (JewelTheme.isDark) dark else light
    }
}

internal val GRAPH_LANE_WIDTH: Dp = 14.dp
internal val GRAPH_PADDING: Dp = 8.dp
internal val GRAPH_MAX_WIDTH: Dp = 160.dp
private val GRAPH_STROKE: Dp = 2.dp
private val GRAPH_NODE_RADIUS: Dp = 4.dp

/** The width of the graph column for rows that use at most [laneCount] lanes. */
internal fun graphColumnWidth(laneCount: Int): Dp {
    val width = GRAPH_LANE_WIDTH * maxOf(laneCount, 1) + GRAPH_PADDING
    return if (width > GRAPH_MAX_WIDTH) GRAPH_MAX_WIDTH else width
}

/**
 * Draws one row of the commit graph: [GraphRow.edgesTop] from the top of the row to the node, [GraphRow.edgesBottom]
 * from the node to the bottom, and the node itself (hollow for the working tree row). Diagonal edges are drawn as
 * curves.
 */
@Composable
internal fun CommitGraphCanvas(row: GraphRow, width: Dp, background: Color) {
    val palette = GitGraphPalette.colors()
    Canvas(modifier = Modifier.width(width).fillMaxHeight()) {
        val lane = GRAPH_LANE_WIDTH.toPx()
        val left = GRAPH_PADDING.toPx() / 2 + lane / 2
        val middle = size.height / 2
        val stroke = GRAPH_STROKE.toPx()

        fun x(index: Int): Float = left + index * lane
        for (edge in row.edgesTop) {
            drawEdge(
                edge = edge,
                fromX = x(edge.fromLane),
                fromY = 0f,
                toX = x(edge.toLane),
                toY = middle,
                color = palette[edge.colorIndex.mod(palette.size)],
                stroke = stroke
            )
        }
        for (edge in row.edgesBottom) {
            drawEdge(
                edge = edge,
                fromX = x(edge.fromLane),
                fromY = middle,
                toX = x(edge.toLane),
                toY = size.height,
                color = palette[edge.colorIndex.mod(palette.size)],
                stroke = stroke
            )
        }
        val nodeColor = palette[row.colorIndex.mod(palette.size)]
        val center = Offset(x = x(row.nodeLane), y = middle)
        val radius = GRAPH_NODE_RADIUS.toPx()
        if (row.isWorkingTree) {
            drawCircle(color = background, radius = radius, center = center)
            drawCircle(color = nodeColor, radius = radius, center = center, style = Stroke(width = stroke))
        } else {
            drawCircle(color = nodeColor, radius = radius, center = center)
        }
    }
}

private fun DrawScope.drawEdge(edge: GraphEdge, fromX: Float, fromY: Float, toX: Float, toY: Float, color: Color, stroke: Float) {
    val effect = if (edge.dashed) PathEffect.dashPathEffect(intervals = floatArrayOf(stroke * 1.5f, stroke * 1.5f)) else null
    if (fromX == toX) {
        drawLine(color = color, start = Offset(x = fromX, y = fromY), end = Offset(x = toX, y = toY), strokeWidth = stroke, pathEffect = effect)
        return
    }
    val path = Path().apply {
        moveTo(fromX, fromY)
        val midY = (fromY + toY) / 2
        cubicTo(fromX, midY, toX, midY, toX, toY)
    }
    drawPath(path = path, color = color, style = Stroke(width = stroke, cap = StrokeCap.Round, pathEffect = effect))
}