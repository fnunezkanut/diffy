package com.github.fnunezkanut.bbcloud.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import org.jetbrains.jewel.foundation.theme.JewelTheme
import org.jetbrains.jewel.ui.component.styling.LinkColors
import org.jetbrains.jewel.ui.component.styling.LinkStyle
import org.jetbrains.jewel.ui.theme.linkStyle

/** The theme's link style drawn in [color] in every enabled state (normal, hovered, pressed, focused and visited). */
@Composable
internal fun rememberColoredLinkStyle(color: Color): LinkStyle {
    val base = JewelTheme.linkStyle
    return remember(base, color) {
        LinkStyle(
            colors = LinkColors(
                content = color,
                contentDisabled = base.colors.contentDisabled,
                contentFocused = color,
                contentPressed = color,
                contentHovered = color,
                contentVisited = color
            ),
            metrics = base.metrics,
            icons = base.icons,
            underlineBehavior = base.underlineBehavior
        )
    }
}