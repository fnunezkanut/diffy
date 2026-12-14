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
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.github.fnunezkanut.bbcloud.git.view.GraphEdge
import com.github.fnunezkanut.bbcloud.git.view.GraphEdgeLineStyle
import com.github.fnunezkanut.bbcloud.git.view.GraphLayoutState
import com.github.fnunezkanut.bbcloud.git.view.GraphNodeKind
import com.github.fnunezkanut.bbcloud.git.view.GraphRow
import org.jetbrains.jewel.foundation.theme.JewelTheme

/**
 * The lane colors of the commit graph, in a light and a dark variant that both read well on the theme background.
 * The `main` / `master` line is the plugin icon green, and the selected branch is the plugin icon purple. The lane
 * palette contains neither color, so no other line is ever drawn in those reserved colors.
 */
internal object GitGraphPalette {
    internal val lightColors = listOf(
        Color(0xFF2F6FDB),
        Color(0xFFE0731A),
        Color(0xFF8C5A2B),
        Color(0xFFD03A3A),
        Color(0xFF1F9AA5),
        Color(0xFFC79A00),
        Color(0xFFCC4C9B)
    )
    internal val darkColors = listOf(
        Color(0xFF5C93F0),
        Color(0xFFF0954A),
        Color(0xFFC28B55),
        Color(0xFFEB6A6A),
        Color(0xFF4CC3CD),
        Color(0xFFE5C04A),
        Color(0xFFE47DBC)
    )
    internal val trunkLight = Color(0xFF59A869)
    internal val trunkDark = Color(0xFF59A869)
    internal val selectedLight = Color(0xFF8E44AD)
    internal val selectedDark = Color(0xFF8E44AD)

    @Composable
    fun colors(): List<Color> {
        return if (JewelTheme.isDark) darkColors else lightColors
    }

    @Composable
    fun trunk(): Color {
        return if (JewelTheme.isDark) trunkDark else trunkLight
    }

    @Composable
    fun selected(): Color {
        return if (JewelTheme.isDark) selectedDark else selectedLight
    }

    /**
     * The color of [colorIndex]: the plugin icon green for [GraphLayoutState.TRUNK_COLOR_INDEX], the plugin icon
     * purple for [GraphLayoutState.SELECTED_COLOR_INDEX], otherwise a palette entry.
     */
    internal fun laneColor(colorIndex: Int, palette: List<Color>, trunk: Color, selected: Color): Color {
        return when (colorIndex) {
            GraphLayoutState.TRUNK_COLOR_INDEX -> trunk
            GraphLayoutState.SELECTED_COLOR_INDEX -> selected
            else -> palette[colorIndex.mod(palette.size)]
        }
    }
}

internal val GRAPH_LANE_WIDTH: Dp = 14.dp
internal val GRAPH_PADDING: Dp = 8.dp
internal val GRAPH_MAX_WIDTH: Dp = 160.dp
private val GRAPH_STROKE: Dp = 1.5.dp
private val GRAPH_TRUNK_OUTER_WIDTH: Dp = 4.5.dp
private val GRAPH_TRUNK_GAP_WIDTH: Dp = 1.5.dp
private val GRAPH_SELECTED_STROKE: Dp = 2.dp
private val GRAPH_UNPUSHED_STROKE: Dp = 1.2.dp
private val GRAPH_NODE_RADIUS: Dp = 3.5.dp
private val GRAPH_WORKING_TREE_RADIUS: Dp = 4.dp
private val GRAPH_MERGE_NODE_RADIUS: Dp = 6.dp
private val GRAPH_CORNER_RADIUS: Dp = 10.dp
private val GRAPH_GLYPH_STROKE: Dp = 1.5.dp

// Glyph coordinates as fractions of the merge circle radius, relative to its center (y grows downward).
private const val CHECK_START_X = -0.42f
private const val CHECK_START_Y = 0.02f
private const val CHECK_BOTTOM_X = -0.12f
private const val CHECK_BOTTOM_Y = 0.32f
private const val CHECK_END_X = 0.42f
private const val CHECK_END_Y = -0.28f
private const val PLUS_HALF_LENGTH = 0.45f

/** The `main` / `master` line drawn as two rails: [outerWidth] across both rails, [gapWidth] between them. */
internal data class TrunkLineStroke(val outerWidth: Float, val gapWidth: Float) {
    /** The width of one rail. */
    val railWidth: Float
        get() = (outerWidth - gapWidth) / 2
}

/** One edge of a row and the half of the row it is drawn in. */
internal data class RowEdge(val edge: GraphEdge, val isTopHalf: Boolean)

/**
 * The order in which the edges of [row] are drawn: trunk edges of both halves first, so the gap of the double line
 * never paints over another lane that touches lane 0, then the other edges. Order inside each group is kept.
 */
internal fun edgeDrawOrder(row: GraphRow): List<RowEdge> {
    val all = row.edgesTop.map { edge -> RowEdge(edge = edge, isTopHalf = true) } +
        row.edgesBottom.map { edge -> RowEdge(edge = edge, isTopHalf = false) }
    val (trunk, others) = all.partition { rowEdge -> rowEdge.edge.isTrunk }
    return trunk + others
}

/** The width of the graph column for rows that use at most [laneCount] lanes. */
internal fun graphColumnWidth(laneCount: Int): Dp {
    val width = GRAPH_LANE_WIDTH * maxOf(laneCount, 1) + GRAPH_PADDING
    return if (width > GRAPH_MAX_WIDTH) GRAPH_MAX_WIDTH else width
}

/**
 * Draws one row of the commit graph: [GraphRow.edgesTop] from the top of the row to the node, [GraphRow.edgesBottom]
 * from the node to the bottom, and the node itself. A lane change is an elbow with a rounded corner. Plain commits are
 * solid dots, plain commits that are not pushed yet are hollow circles, a pull request merged into `main` / `master` is
 * a circle with a check mark, any other merge is a circle with a plus sign, and the working tree row has a hollow
 * node. The `main` / `master` line is green and drawn as two parallel rails with a gap; the selected branch is purple and slightly thicker than the
 * other lanes.
 */
@Composable
internal fun CommitGraphCanvas(row: GraphRow, width: Dp, background: Color) {
    val palette = GitGraphPalette.colors()
    val trunk = GitGraphPalette.trunk()
    val selected = GitGraphPalette.selected()
    Canvas(modifier = Modifier.width(width).fillMaxHeight()) {
        val lane = GRAPH_LANE_WIDTH.toPx()
        val left = GRAPH_PADDING.toPx() / 2 + lane / 2
        val middle = size.height / 2
        val stroke = GRAPH_STROKE.toPx()
        val trunkLine = TrunkLineStroke(outerWidth = GRAPH_TRUNK_OUTER_WIDTH.toPx(), gapWidth = GRAPH_TRUNK_GAP_WIDTH.toPx())
        val selectedStroke = GRAPH_SELECTED_STROKE.toPx()
        val cornerRadius = GRAPH_CORNER_RADIUS.toPx()

        fun x(index: Int): Float = left + index * lane
        for (rowEdge in edgeDrawOrder(row = row)) {
            val edge = rowEdge.edge
            drawEdge(
                edge = edge,
                fromX = x(edge.fromLane),
                fromY = if (rowEdge.isTopHalf) 0f else middle,
                toX = x(edge.toLane),
                toY = if (rowEdge.isTopHalf) middle else size.height,
                color = GitGraphPalette.laneColor(
                    colorIndex = edge.colorIndex,
                    palette = palette,
                    trunk = trunk,
                    selected = selected
                ),
                stroke = edgeStroke(edge = edge, stroke = stroke, selectedStroke = selectedStroke),
                trunkLine = trunkLine,
                background = background,
                cornerRadius = cornerRadius,
                nodeFirst = !rowEdge.isTopHalf
            )
        }
        drawNode(
            row = row,
            center = Offset(x = x(row.nodeLane), y = middle),
            color = GitGraphPalette.laneColor(
                colorIndex = row.colorIndex,
                palette = palette,
                trunk = trunk,
                selected = selected
            ),
            background = background,
            stroke = stroke,
            selectedStroke = selectedStroke
        )
    }
}

/** The selected branch stroke wins over the normal lane stroke. Trunk edges use the double line instead. */
private fun edgeStroke(edge: GraphEdge, stroke: Float, selectedStroke: Float): Float {
    return when {
        edge.isTrunk -> stroke
        edge.colorIndex == GraphLayoutState.SELECTED_COLOR_INDEX -> selectedStroke
        else -> stroke
    }
}

private fun DrawScope.drawNode(row: GraphRow, center: Offset, color: Color, background: Color, stroke: Float, selectedStroke: Float) {
    val ringStroke = if (row.colorIndex == GraphLayoutState.SELECTED_COLOR_INDEX) selectedStroke else stroke
    if (row.isWorkingTree) {
        drawHollowNode(center = center, color = color, background = background, radius = GRAPH_WORKING_TREE_RADIUS.toPx(), stroke = ringStroke)
        return
    }
    when (row.nodeKind) {
        GraphNodeKind.COMMIT -> {
            if (row.isUnpushed) {
                drawHollowNode(
                    center = center,
                    color = color,
                    background = background,
                    radius = GRAPH_NODE_RADIUS.toPx(),
                    stroke = if (row.colorIndex == GraphLayoutState.SELECTED_COLOR_INDEX) {
                        selectedStroke
                    } else {
                        GRAPH_UNPUSHED_STROKE.toPx()
                    }
                )
            } else {
                drawCircle(color = color, radius = GRAPH_NODE_RADIUS.toPx(), center = center)
            }
        }
        GraphNodeKind.PULL_REQUEST_MERGE -> {
            val radius = drawMergeCircle(center = center, color = color, background = background, stroke = stroke)
            drawCheck(center = center, radius = radius, color = color)
        }
        GraphNodeKind.BRANCH_MERGE -> {
            val radius = drawMergeCircle(center = center, color = color, background = background, stroke = stroke)
            drawPlus(center = center, radius = radius, color = color)
        }
    }
}

/** Fills the circle with the row background so lines under it are hidden, then draws the ring. */
private fun DrawScope.drawHollowNode(center: Offset, color: Color, background: Color, radius: Float, stroke: Float) {
    drawCircle(color = background, radius = radius, center = center)
    drawCircle(color = color, radius = radius, center = center, style = Stroke(width = stroke))
}

/** Fills the circle with the row background so lines under it are hidden, then draws the ring. Returns the radius. */
private fun DrawScope.drawMergeCircle(center: Offset, color: Color, background: Color, stroke: Float): Float {
    val radius = GRAPH_MERGE_NODE_RADIUS.toPx()
    drawCircle(color = background, radius = radius, center = center)
    drawCircle(color = color, radius = radius, center = center, style = Stroke(width = stroke))
    return radius
}

private fun DrawScope.drawCheck(center: Offset, radius: Float, color: Color) {
    val path = Path().apply {
        moveTo(center.x + CHECK_START_X * radius, center.y + CHECK_START_Y * radius)
        lineTo(center.x + CHECK_BOTTOM_X * radius, center.y + CHECK_BOTTOM_Y * radius)
        lineTo(center.x + CHECK_END_X * radius, center.y + CHECK_END_Y * radius)
    }
    drawPath(path = path, color = color, style = Stroke(width = GRAPH_GLYPH_STROKE.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
}

private fun DrawScope.drawPlus(center: Offset, radius: Float, color: Color) {
    val half = PLUS_HALF_LENGTH * radius
    val width = GRAPH_GLYPH_STROKE.toPx()
    drawLine(
        color = color,
        start = Offset(x = center.x - half, y = center.y),
        end = Offset(x = center.x + half, y = center.y),
        strokeWidth = width,
        cap = StrokeCap.Round
    )
    drawLine(
        color = color,
        start = Offset(x = center.x, y = center.y - half),
        end = Offset(x = center.x, y = center.y + half),
        strokeWidth = width,
        cap = StrokeCap.Round
    )
}

/**
 * Draws one edge. A lane change is an elbow: [nodeFirst] is true for a bottom-half edge, which starts at the node, and
 * false for a top-half edge, which ends at the node. Remote-only edges use long dashes; the uncommitted lead uses round dots. A trunk edge is drawn twice on the same geometry: in [color] with the outer width
 * of [trunkLine], then in [background] with its gap width, which leaves two rails with a gap between them.
 */
private fun DrawScope.drawEdge(
    edge: GraphEdge,
    fromX: Float,
    fromY: Float,
    toX: Float,
    toY: Float,
    color: Color,
    stroke: Float,
    trunkLine: TrunkLineStroke,
    background: Color,
    cornerRadius: Float,
    nodeFirst: Boolean
) {
    val dashBase = if (edge.isTrunk) trunkLine.railWidth else stroke
    val effect = when (edge.lineStyle) {
        GraphEdgeLineStyle.SOLID -> null
        GraphEdgeLineStyle.DOTTED -> PathEffect.dashPathEffect(intervals = floatArrayOf(0.01f, dashBase * 2.5f))
        GraphEdgeLineStyle.DASHED -> PathEffect.dashPathEffect(intervals = floatArrayOf(dashBase * 4f, dashBase * 2f))
    }
    val path = if (fromX == toX) {
        null
    } else {
        val elbow = if (nodeFirst) {
            graphElbow(nodeX = fromX, middleY = fromY, laneX = toX, outerY = toY, preferredRadius = cornerRadius, nodeFirst = true)
        } else {
            graphElbow(nodeX = toX, middleY = toY, laneX = fromX, outerY = fromY, preferredRadius = cornerRadius, nodeFirst = false)
        }
        Path().apply {
            moveTo(elbow.start.x, elbow.start.y)
            lineTo(elbow.cornerStart.x, elbow.cornerStart.y)
            cubicTo(elbow.control1.x, elbow.control1.y, elbow.control2.x, elbow.control2.y, elbow.cornerEnd.x, elbow.cornerEnd.y)
            lineTo(elbow.end.x, elbow.end.y)
        }
    }
    val start = Offset(x = fromX, y = fromY)
    val end = Offset(x = toX, y = toY)
    if (!edge.isTrunk) {
        strokeEdge(path = path, start = start, end = end, color = color, width = stroke, cap = StrokeCap.Round, effect = effect)
        return
    }
    val trunkCap = if (edge.lineStyle == GraphEdgeLineStyle.DOTTED) StrokeCap.Round else StrokeCap.Butt
    strokeEdge(path = path, start = start, end = end, color = color, width = trunkLine.outerWidth, cap = trunkCap, effect = effect)
    strokeEdge(path = path, start = start, end = end, color = background, width = trunkLine.gapWidth, cap = trunkCap, effect = effect)
}

/** Strokes [path] when it is an elbow, otherwise the straight line from [start] to [end]. */
private fun DrawScope.strokeEdge(path: Path?, start: Offset, end: Offset, color: Color, width: Float, cap: StrokeCap, effect: PathEffect?) {
    if (path == null) {
        drawLine(color = color, start = start, end = end, strokeWidth = width, cap = cap, pathEffect = effect)
        return
    }
    drawPath(path = path, color = color, style = Stroke(width = width, cap = cap, join = StrokeJoin.Round, pathEffect = effect))
}