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

internal data class PointerSafeTooltipMetrics(
    val clearanceBelowPx: Int,
    val gapAbovePx: Int,
    val horizontalOffsetPx: Int,
    val pointerWidthPx: Int,
    val windowMarginPx: Int
)

/**
 * Returns a position for a tooltip that does not overlap the pointer glyph whenever any side of the pointer has room.
 *
 * The tooltip prefers the Jewel default position below and to the right of the pointer, then tries above, right and
 * left. If the popup is larger than every available side, the final clamp keeps it inside the window and may overlap
 * the pointer. Horizontal placement assumes a left-to-right pointer and ignores layout direction.
 */
internal fun pointerSafeTooltipPosition(pointer: IntOffset, windowSize: IntSize, popupSize: IntSize, metrics: PointerSafeTooltipMetrics): IntOffset {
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

    val yBelow = pointer.y + metrics.clearanceBelowPx
    if (yBelow + popupSize.height <= windowSize.height - margin) {
        return IntOffset(x = xFollow, y = yBelow)
    }

    val yAbove = pointer.y - metrics.gapAbovePx - popupSize.height
    if (yAbove >= margin) {
        return IntOffset(x = xFollow, y = yAbove)
    }

    val ySide = (pointer.y - popupSize.height / 2).coerceIn(
        minimumValue = margin,
        maximumValue = maxY
    )
    val xRight = pointer.x + metrics.pointerWidthPx + metrics.horizontalOffsetPx
    if (xRight + popupSize.width <= windowSize.width - margin) {
        return IntOffset(x = xRight, y = ySide)
    }

    val xLeft = pointer.x - metrics.horizontalOffsetPx - popupSize.width
    if (xLeft >= margin) {
        return IntOffset(x = xLeft, y = ySide)
    }

    return IntOffset(
        x = xFollow,
        y = yBelow.coerceIn(
            minimumValue = margin,
            maximumValue = maxY
        )
    )
}

internal class PointerSafeTooltipPositionProvider(private val cursorPositionPx: Offset, private val metrics: PointerSafeTooltipMetrics) :
    PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
        val pointer = IntOffset(
            x = anchorBounds.left + cursorPositionPx.x.roundToInt(),
            y = anchorBounds.top + cursorPositionPx.y.roundToInt()
        )
        return pointerSafeTooltipPosition(
            pointer = pointer,
            windowSize = windowSize,
            popupSize = popupContentSize,
            metrics = metrics
        )
    }
}

/**
 * A [TooltipPlacement] that keeps the tooltip off the mouse pointer.
 *
 * Compose's `PopupPositionProviderAtPosition` moves the tooltip when it overflows the window without reversing the
 * cursor offset, so the moved tooltip can cover the pointer. This placement instead tries below, above, right and left
 * before falling back to a clamped position. The first cursor position is retained while the tooltip is shown, matching
 * Jewel's `FixedCursorPoint` behavior.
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
            windowMarginPx = WINDOW_MARGIN.roundToPx()
        )
    }
}