@file:Suppress("ktlint:standard:function-naming")

package com.github.fnunezkanut.bbcloud.ui.gitview

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.rememberTextMeasurer
import org.jetbrains.jewel.foundation.theme.JewelTheme
import org.jetbrains.jewel.ui.component.Text

private const val ELLIPSIS = "…"

/** Share of the kept characters taken from the start; the rest is taken from the end so the file name survives. */
private const val PREFIX_SHARE_DIVISOR = 3

/**
 * Shortens [text] to at most [keep] characters plus an ellipsis in the middle, favoring the end of the text.
 */
fun middleEllipsize(text: String, keep: Int): String {
    if (keep >= text.length) {
        return text
    }
    val safeKeep = keep.coerceAtLeast(1)
    val prefixLength = safeKeep / PREFIX_SHARE_DIVISOR
    val suffixLength = safeKeep - prefixLength
    return text.take(prefixLength) + ELLIPSIS + text.takeLast(suffixLength)
}

/** A single-line text that collapses its middle into an ellipsis when it does not fit, keeping the end visible. */
@Composable
fun MiddleEllipsisText(text: String, color: Color, modifier: Modifier = Modifier) {
    val measurer = rememberTextMeasurer()
    val style = JewelTheme.defaultTextStyle.copy(color = color)
    BoxWithConstraints(modifier = modifier) {
        val maxWidth = constraints.maxWidth
        val shown = remember(text, maxWidth, style) {
            fun fits(candidate: String): Boolean {
                return measurer.measure(text = candidate, style = style, softWrap = false, maxLines = 1).size.width <= maxWidth
            }
            if (!constraints.hasBoundedWidth || fits(candidate = text)) {
                text
            } else {
                var low = 1
                var high = text.length - 1
                while (low < high) {
                    val mid = (low + high + 1) / 2
                    if (fits(candidate = middleEllipsize(text = text, keep = mid))) low = mid else high = mid - 1
                }
                middleEllipsize(text = text, keep = low)
            }
        }
        Text(text = shown, maxLines = 1, softWrap = false, color = color)
    }
}