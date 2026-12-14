package com.github.fnunezkanut.bbcloud.ui.gitview

import kotlin.math.abs
import kotlin.math.sign

/** The cubic Bézier constant that approximates a quarter circle. */
internal const val QUARTER_CIRCLE_KAPPA = 0.5523f

internal data class GraphPoint(val x: Float, val y: Float)

/**
 * A lane change drawn as an elbow: a straight line `start → cornerStart`, a curve `cornerStart → cornerEnd` that bends
 * around [corner], and a straight line `cornerEnd → end`. Either straight part may have zero length.
 */
internal data class GraphElbow(
    val start: GraphPoint,
    val cornerStart: GraphPoint,
    val corner: GraphPoint,
    val cornerEnd: GraphPoint,
    val end: GraphPoint,
    val radius: Float
) {
    /** The first control point of the corner curve. */
    val control1: GraphPoint
        get() = towardCorner(from = cornerStart)

    /** The second control point of the corner curve. */
    val control2: GraphPoint
        get() = towardCorner(from = cornerEnd)

    private fun towardCorner(from: GraphPoint): GraphPoint {
        return GraphPoint(
            x = from.x + (corner.x - from.x) * QUARTER_CIRCLE_KAPPA,
            y = from.y + (corner.y - from.y) * QUARTER_CIRCLE_KAPPA
        )
    }
}

/**
 * Builds the elbow between the node at ([nodeX], [middleY]) and the row edge at ([laneX], [outerY]). The horizontal part
 * runs at [middleY], the vertical part at [laneX]. The corner radius is [preferredRadius], clamped to the horizontal
 * and vertical distance. [nodeFirst] is true for a bottom-half edge (it starts at the node) and false for a top-half
 * edge (it ends at the node).
 */
internal fun graphElbow(nodeX: Float, middleY: Float, laneX: Float, outerY: Float, preferredRadius: Float, nodeFirst: Boolean): GraphElbow {
    val dx = laneX - nodeX
    val dy = outerY - middleY
    val radius = minOf(preferredRadius, abs(dx), abs(dy))
    val corner = GraphPoint(x = laneX, y = middleY)
    val onHorizontal = GraphPoint(x = laneX - sign(dx) * radius, y = middleY)
    val onVertical = GraphPoint(x = laneX, y = middleY + sign(dy) * radius)
    val node = GraphPoint(x = nodeX, y = middleY)
    val outer = GraphPoint(x = laneX, y = outerY)
    return if (nodeFirst) {
        GraphElbow(start = node, cornerStart = onHorizontal, corner = corner, cornerEnd = onVertical, end = outer, radius = radius)
    } else {
        GraphElbow(start = outer, cornerStart = onVertical, corner = corner, cornerEnd = onHorizontal, end = node, radius = radius)
    }
}