@file:Suppress("ktlint:standard:function-naming")

package com.github.fnunezkanut.bbcloud.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * Use this instead of Jewel `Tooltip` everywhere in the plugin. It keeps the tooltip off both the mouse pointer and
 * the hovered control, and shows it in a platform popup window so it can extend beyond small panels such as the
 * one-line editor bars. Guarded by `TooltipUsageGuardTest`.
 */
@Composable
internal fun DiffyTooltip(tooltip: @Composable () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable () -> Unit) {
    DiffyTooltipArea(
        tooltip = tooltip,
        modifier = modifier,
        enabled = enabled,
        content = content
    )
}