@file:Suppress("ktlint:standard:function-naming")
@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.github.fnunezkanut.bbcloud.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import org.jetbrains.jewel.ui.component.Tooltip

/**
 * Use this instead of Jewel `Tooltip` everywhere in the plugin; it keeps the tooltip off the mouse pointer. Guarded by
 * `TooltipUsageGuardTest`.
 */
@Composable
internal fun DiffyTooltip(tooltip: @Composable () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable () -> Unit) {
    Tooltip(
        tooltip = tooltip,
        modifier = modifier,
        enabled = enabled,
        tooltipPlacement = PointerSafeTooltipPlacement,
        content = content
    )
}