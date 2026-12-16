package com.github.fnunezkanut.bbcloud.ui.main

import androidx.compose.ui.geometry.Rect
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * Where the "Add reviewer" link sits inside its Compose host, in Swing logical pixels relative to the host's
 * top-left corner. [top] and [bottom] are the link row's edges, so the popup can open below it or flip above it.
 */
data class ReviewerSearchAnchor(val x: Int, val top: Int, val bottom: Int)

/** Converts the Add reviewer row's Compose root bounds to Swing logical pixels relative to the Compose host. */
internal fun reviewerSearchAnchor(boundsInRoot: Rect, density: Float): ReviewerSearchAnchor {
    val safeDensity = if (density <= 0f) 1f else density
    val x = (boundsInRoot.left / safeDensity).roundToInt()
    val top = (boundsInRoot.top / safeDensity).roundToInt()
    // Round the bottom up so the popup never overlaps the link because of a rounding pixel.
    val bottom = ceil(boundsInRoot.bottom / safeDensity).roundToInt()
    return ReviewerSearchAnchor(x = x, top = top, bottom = bottom)
}

/**
 * The popup's top edge on screen: just below the link, above it when there is no room below, or below it for the
 * platform's screen-fit logic when there is no room either way.
 */
internal fun reviewerSearchPopupScreenY(anchorTopOnScreen: Int, anchorBottomOnScreen: Int, popupHeight: Int, screenTop: Int, screenBottom: Int, gap: Int): Int {
    val below = anchorBottomOnScreen + gap
    if (below + popupHeight <= screenBottom) {
        return below
    }
    val above = anchorTopOnScreen - gap - popupHeight
    if (above >= screenTop) {
        return above
    }
    return below
}