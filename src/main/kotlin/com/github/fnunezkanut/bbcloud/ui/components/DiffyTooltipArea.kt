@file:Suppress("ktlint:standard:function-naming")

package com.github.fnunezkanut.bbcloud.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.areAnyPressed
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupProperties
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jetbrains.jewel.foundation.theme.JewelTheme
import org.jetbrains.jewel.foundation.theme.LocalContentColor
import org.jetbrains.jewel.foundation.theme.LocalTextStyle
import org.jetbrains.jewel.foundation.theme.OverrideDarkMode
import org.jetbrains.jewel.ui.component.LocalPopupRenderer
import org.jetbrains.jewel.ui.component.styling.TooltipAutoHideBehavior
import org.jetbrains.jewel.ui.theme.tooltipStyle
import org.jetbrains.jewel.ui.util.isDark

/** The widest a tooltip may be; longer text wraps onto more lines, as the platform `HelpTooltip` does. */
private val TOOLTIP_MAX_WIDTH = 560.dp

/**
 * A copy of Jewel's internal `JewelTooltipArea` that always renders its tooltip through [LocalPopupRenderer].
 *
 * In panels created with `org.jetbrains.jewel.bridge.compose`, the bridge provides `JBPopupRenderer`, so the tooltip is
 * a platform popup window that can extend beyond a short Compose panel such as the one-line editor bars. Hosts that
 * use a raw ComposePanel fall back to the default in-panel Compose popup; no production host in this plugin is a raw
 * ComposePanel. The process-wide `JewelFlags.useCustomPopupRenderer` flag is deliberately not changed, because other
 * plugins share it.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun DiffyTooltipArea(tooltip: @Composable () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable () -> Unit) {
    val style = JewelTheme.tooltipStyle
    var parentBounds by remember { mutableStateOf(Rect.Zero) }
    var cursorPosition by remember { mutableStateOf(Offset.Zero) }
    var isVisible by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var job: Job? by remember { mutableStateOf(null) }

    fun startShowing() {
        if (job?.isActive == true) {
            return
        }
        job = scope.launch {
            delay(style.metrics.showDelay)
            isVisible = true
        }
    }

    fun hide() {
        job?.cancel()
        job = null
        isVisible = false
    }

    fun hideIfNotHovered(globalPosition: Offset) {
        if (!parentBounds.contains(globalPosition)) {
            hide()
        }
    }

    Box(
        modifier = modifier
            .onGloballyPositioned { parentBounds = it.boundsInWindow() }
            .onPointerEvent(PointerEventType.Enter) { event ->
                cursorPosition = event.position
                if (!isVisible && !event.buttons.areAnyPressed) {
                    startShowing()
                }
            }
            .onPointerEvent(PointerEventType.Move) { event ->
                cursorPosition = event.position
                if (!isVisible && !event.buttons.areAnyPressed) {
                    startShowing()
                }
            }
            .onPointerEvent(PointerEventType.Exit) { event ->
                hideIfNotHovered(parentBounds.topLeft + event.position)
            }
            .onPointerEvent(PointerEventType.Press, pass = PointerEventPass.Initial) { hide() }
    ) {
        content()
        if (isVisible) {
            DisableSelection {
                LocalPopupRenderer.current.Popup(
                    popupPositionProvider = PointerSafeTooltipPlacement.positionProvider(
                        cursorPosition = cursorPosition
                    ),
                    properties = PopupProperties(),
                    onDismissRequest = { _ -> isVisible = false },
                    onPreviewKeyEvent = null,
                    onKeyEvent = null,
                    cornerSize = style.metrics.cornerSize,
                    windowShape = null
                ) {
                    Box(
                        modifier = Modifier.onPointerEvent(PointerEventType.Exit) { hide() }
                    ) {
                        DiffyTooltipContent(
                            enabled = enabled,
                            tooltip = tooltip
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DiffyTooltipContent(enabled: Boolean, tooltip: @Composable () -> Unit) {
    val style = JewelTheme.tooltipStyle
    var isVisible by remember { mutableStateOf(true) }
    if (!enabled) return

    LaunchedEffect(style.autoHideBehavior) {
        when (style.autoHideBehavior) {
            TooltipAutoHideBehavior.Normal -> {
                delay(style.metrics.regularDisappearDelay)
                isVisible = false
            }

            TooltipAutoHideBehavior.Long -> {
                delay(style.metrics.fullDisappearDelay)
                isVisible = false
            }

            TooltipAutoHideBehavior.Never -> {}
        }
    }

    if (!isVisible) return

    CompositionLocalProvider(
        LocalContentColor provides style.colors.content,
        LocalTextStyle provides LocalTextStyle.current.copy(color = style.colors.content)
    ) {
        Box(
            modifier = Modifier
                .widthIn(max = TOOLTIP_MAX_WIDTH)
                .background(
                    color = style.colors.background,
                    shape = RoundedCornerShape(style.metrics.cornerSize)
                )
                .padding(style.metrics.contentPadding)
        ) {
            OverrideDarkMode(isDark = style.colors.background.isDark()) {
                tooltip()
            }
        }
    }
}

private val PointerEvent.position
    get() = changes.first().position