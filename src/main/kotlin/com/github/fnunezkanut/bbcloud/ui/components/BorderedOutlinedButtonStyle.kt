package com.github.fnunezkanut.bbcloud.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import org.jetbrains.jewel.foundation.theme.JewelTheme
import org.jetbrains.jewel.ui.component.styling.ButtonColors
import org.jetbrains.jewel.ui.component.styling.ButtonStyle
import org.jetbrains.jewel.ui.theme.outlinedButtonStyle

/** The theme's outlined button style with a [color] border in every enabled state. */
@Composable
internal fun rememberBorderedOutlinedButtonStyle(color: Color): ButtonStyle {
    val base = JewelTheme.outlinedButtonStyle
    return remember(base, color) {
        val brush = SolidColor(color)
        ButtonStyle(
            colors = ButtonColors(
                background = base.colors.background,
                backgroundDisabled = base.colors.backgroundDisabled,
                backgroundFocused = base.colors.backgroundFocused,
                backgroundPressed = base.colors.backgroundPressed,
                backgroundHovered = base.colors.backgroundHovered,
                content = base.colors.content,
                contentDisabled = base.colors.contentDisabled,
                contentFocused = base.colors.contentFocused,
                contentPressed = base.colors.contentPressed,
                contentHovered = base.colors.contentHovered,
                border = brush,
                borderDisabled = base.colors.borderDisabled,
                borderFocused = brush,
                borderPressed = brush,
                borderHovered = brush
            ),
            metrics = base.metrics,
            focusOutlineAlignment = base.focusOutlineAlignment
        )
    }
}