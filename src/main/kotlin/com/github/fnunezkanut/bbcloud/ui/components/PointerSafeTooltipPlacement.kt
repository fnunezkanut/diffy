@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.github.fnunezkanut.bbcloud.ui.components

import androidx.compose.foundation.TooltipPlacement
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupPositionProvider
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The vertical gap below the pointer hotspot. It matches the Jewel default offset and keeps the tooltip below the
 * pointer glyph, whose tip is the hotspot.
 */
private val POINTER_CLEARANCE_BELOW = 24.dp

/**
 * The gap above the pointer hotspot. The hotspot is the top tip of the pointer arrow, so only a small gap is needed.
 */
private val POINTER_GAP_ABOVE = 4.dp

/** The horizontal offset from the hotspot, matching the Jewel default. */
private val POINTER_HORIZONTAL_OFFSET = 4.dp

/** The width of the pointer glyph to the right of the hotspot, used by the left and right fallbacks. */
private val POINTER_WIDTH = 16.dp

/** The minimum distance from the window edge, matching Jewel's `windowMargin`. */
private val WINDOW_MARGIN = 4.dp

/** The gap between the tooltip and the edge of the hovered control. */
private val ANCHOR_GAP = 4.dp

/**
 * The largest distance that a below or above position which avoids the hovered control may move away from the
 * matching pointer-only position. Above this distance, for example for a tall card, the pointer-only position is
 * used, so the tooltip stays near the pointer.
 */
private val MAX_ANCHOR_SHIFT_VERTICAL = 48.dp

/**
 * The largest distance that a right or left position which avoids the hovered control may move away from the
 * matching pointer-only position. Above this distance, for example for a wide message text, the pointer-only
 * position is used, so the tooltip stays near the pointer. The horizontal limit is larger than the vertical one
 * because a link can be about 200 px wide, and the pointer can be anywhere on it.
 */
private val MAX_ANCHOR_SHIFT_HORIZONTAL = 240.dp

internal data class PointerSafeTooltipMetrics(
    val clearanceBelowPx: Int,
    val gapAbovePx: Int,
    val horizontalOffsetPx: Int,
    val pointerWidthPx: Int,
    val windowMarginPx: Int,
    val anchorGapPx: Int,
    val maxAnchorShiftVerticalPx: Int,
    val maxAnchorShiftHorizontalPx: Int
)

private data class TooltipCandidate(val position: IntOffset, val shift: Int)

/**
 * Returns a position for a tooltip that does not overlap the hovered control or the pointer glyph whenever possible.
 *
 * The tooltip first tries below, above, right and left positions that clear both the control's [anchor] bounds and
 * the pointer glyph. The distance that such a position may move away from the matching pointer-only position is
 * bounded, so a large anchor cannot pull the tooltip far from the pointer. If no bounded anchor-avoiding position
 * fits, the tooltip tries the pointer-only positions below, above, right and left, and finally a clamped position
 * that may overlap the pointer. Horizontal placement assumes a left-to-right pointer and ignores layout direction.
 */
internal fun pointerSafeTooltipPosition(
    pointer: IntOffset,
    anchor: IntRect,
    windowSize: IntSize,
    popupSize: IntSize,
    metrics: PointerSafeTooltipMetrics
): IntOffset {
    val margin = metrics.windowMarginPx
    val maxX = max(
        a = margin,
        b = windowSize.width - margin - popupSize.width
    )
    val maxY = max(
        a = margin,
        b = windowSize.height - margin - popupSize.height
    )
    val xFollow = (pointer.x + metrics.horizontalOffsetPx).coerceIn(
        minimumValue = margin,
        maximumValue = maxX
    )
    val ySide = (pointer.y - popupSize.height / 2).coerceIn(
        minimumValue = margin,
        maximumValue = maxY
    )

    return firstFittingPosition(
        candidates = anchorVerticalCandidates(
            pointer = pointer,
            anchor = anchor,
            popupSize = popupSize,
            metrics = metrics,
            xFollow = xFollow
        ),
        maxShift = metrics.maxAnchorShiftVerticalPx,
        windowSize = windowSize,
        popupSize = popupSize,
        margin = margin
    ) ?: firstFittingPosition(
        candidates = anchorSideCandidates(
            pointer = pointer,
            anchor = anchor,
            popupSize = popupSize,
            metrics = metrics,
            ySide = ySide
        ),
        maxShift = metrics.maxAnchorShiftHorizontalPx,
        windowSize = windowSize,
        popupSize = popupSize,
        margin = margin
    ) ?: firstFittingPosition(
        candidates = pointerOnlyCandidates(
            pointer = pointer,
            popupSize = popupSize,
            metrics = metrics,
            xFollow = xFollow,
            ySide = ySide
        ),
        maxShift = 0,
        windowSize = windowSize,
        popupSize = popupSize,
        margin = margin
    ) ?: IntOffset(
        x = xFollow,
        y = (pointer.y + metrics.clearanceBelowPx).coerceIn(
            minimumValue = margin,
            maximumValue = maxY
        )
    )
}

private fun anchorVerticalCandidates(
    pointer: IntOffset,
    anchor: IntRect,
    popupSize: IntSize,
    metrics: PointerSafeTooltipMetrics,
    xFollow: Int
): List<TooltipCandidate> {
    val pointerBelowY = pointer.y + metrics.clearanceBelowPx
    val belowY = max(
        a = pointerBelowY,
        b = anchor.bottom + metrics.anchorGapPx
    )
    val pointerAboveY = pointer.y - metrics.gapAbovePx - popupSize.height
    val aboveY = min(
        a = pointer.y - metrics.gapAbovePx,
        b = anchor.top - metrics.anchorGapPx
    ) - popupSize.height

    return listOf(
        TooltipCandidate(
            position = IntOffset(x = xFollow, y = belowY),
            shift = belowY - pointerBelowY
        ),
        TooltipCandidate(
            position = IntOffset(x = xFollow, y = aboveY),
            shift = pointerAboveY - aboveY
        )
    )
}

private fun anchorSideCandidates(
    pointer: IntOffset,
    anchor: IntRect,
    popupSize: IntSize,
    metrics: PointerSafeTooltipMetrics,
    ySide: Int
): List<TooltipCandidate> {
    val pointerRightX = pointer.x + metrics.pointerWidthPx + metrics.horizontalOffsetPx
    val rightX = max(
        a = pointerRightX,
        b = anchor.right + metrics.anchorGapPx
    )
    val pointerLeftX = pointer.x - metrics.horizontalOffsetPx - popupSize.width
    val leftX = min(
        a = pointer.x - metrics.horizontalOffsetPx,
        b = anchor.left - metrics.anchorGapPx
    ) - popupSize.width

    return listOf(
        TooltipCandidate(
            position = IntOffset(x = rightX, y = ySide),
            shift = rightX - pointerRightX
        ),
        TooltipCandidate(
            position = IntOffset(x = leftX, y = ySide),
            shift = pointerLeftX - leftX
        )
    )
}

private fun pointerOnlyCandidates(
    pointer: IntOffset,
    popupSize: IntSize,
    metrics: PointerSafeTooltipMetrics,
    xFollow: Int,
    ySide: Int
): List<TooltipCandidate> {
    return listOf(
        TooltipCandidate(
            position = IntOffset(
                x = xFollow,
                y = pointer.y + metrics.clearanceBelowPx
            ),
            shift = 0
        ),
        TooltipCandidate(
            position = IntOffset(
                x = xFollow,
                y = pointer.y - metrics.gapAbovePx - popupSize.height
            ),
            shift = 0
        ),
        TooltipCandidate(
            position = IntOffset(
                x = pointer.x + metrics.pointerWidthPx + metrics.horizontalOffsetPx,
                y = ySide
            ),
            shift = 0
        ),
        TooltipCandidate(
            position = IntOffset(
                x = pointer.x - metrics.horizontalOffsetPx - popupSize.width,
                y = ySide
            ),
            shift = 0
        )
    )
}

private fun firstFittingPosition(candidates: List<TooltipCandidate>, maxShift: Int, windowSize: IntSize, popupSize: IntSize, margin: Int): IntOffset? {
    return candidates.firstOrNull { candidate ->
        candidate.shift <= maxShift && fitsInWindow(
            position = candidate.position,
            windowSize = windowSize,
            popupSize = popupSize,
            margin = margin
        )
    }?.position
}

private fun fitsInWindow(position: IntOffset, windowSize: IntSize, popupSize: IntSize, margin: Int): Boolean {
    val maxX = max(
        a = margin,
        b = windowSize.width - margin - popupSize.width
    )
    val maxY = max(
        a = margin,
        b = windowSize.height - margin - popupSize.height
    )
    return position.x in margin..maxX && position.y in margin..maxY
}

/**
 * Calculates a pointer-safe position for [anchorBounds], which are in the same coordinate space as the cursor and
 * window for both the Compose popup renderer and the bridge's platform popup renderer.
 */
internal class PointerSafeTooltipPositionProvider(private val cursorPositionPx: Offset, private val metrics: PointerSafeTooltipMetrics) :
    PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
        val pointer = IntOffset(
            x = anchorBounds.left + cursorPositionPx.x.roundToInt(),
            y = anchorBounds.top + cursorPositionPx.y.roundToInt()
        )
        return pointerSafeTooltipPosition(
            pointer = pointer,
            anchor = anchorBounds,
            windowSize = windowSize,
            popupSize = popupContentSize,
            metrics = metrics
        )
    }
}

/**
 * A [TooltipPlacement] that keeps the tooltip off the mouse pointer and the hovered control.
 *
 * Compose's `PopupPositionProviderAtPosition` moves the tooltip when it overflows the window without reversing the
 * cursor offset, so the moved tooltip can cover the pointer. This placement first tries positions that avoid both the
 * pointer glyph and the anchor, then positions that avoid the pointer alone, before falling back to a clamped
 * position. The first cursor position is retained while the tooltip is shown, matching Jewel's `FixedCursorPoint`
 * behavior.
 */
internal object PointerSafeTooltipPlacement : TooltipPlacement {
    @Composable
    override fun positionProvider(cursorPosition: Offset): PopupPositionProvider {
        val density = LocalDensity.current
        val initialCursorPosition = remember { cursorPosition }
        return remember(density) {
            PointerSafeTooltipPositionProvider(
                cursorPositionPx = initialCursorPosition,
                metrics = pointerSafeTooltipMetrics(density = density)
            )
        }
    }
}

private fun pointerSafeTooltipMetrics(density: Density): PointerSafeTooltipMetrics {
    return with(density) {
        PointerSafeTooltipMetrics(
            clearanceBelowPx = POINTER_CLEARANCE_BELOW.roundToPx(),
            gapAbovePx = POINTER_GAP_ABOVE.roundToPx(),
            horizontalOffsetPx = POINTER_HORIZONTAL_OFFSET.roundToPx(),
            pointerWidthPx = POINTER_WIDTH.roundToPx(),
            windowMarginPx = WINDOW_MARGIN.roundToPx(),
            anchorGapPx = ANCHOR_GAP.roundToPx(),
            maxAnchorShiftVerticalPx = MAX_ANCHOR_SHIFT_VERTICAL.roundToPx(),
            maxAnchorShiftHorizontalPx = MAX_ANCHOR_SHIFT_HORIZONTAL.roundToPx()
        )
    }
}