@file:Suppress("ktlint:standard:function-naming")

package com.github.fnunezkanut.bbcloud.ui.workthread

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.placeCursorAtEnd
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import com.github.fnunezkanut.bbcloud.kiro.KiroSkill
import com.intellij.openapi.diagnostic.logger
import com.intellij.ui.ScreenUtil
import com.intellij.ui.awt.RelativePoint
import com.intellij.util.ui.JBUI
import org.jetbrains.jewel.foundation.ExperimentalJewelApi
import org.jetbrains.jewel.foundation.LocalComponent
import java.awt.Component
import java.awt.Point
import kotlin.math.roundToInt

private val LOG = logger<SkillSuggestions>()

/**
 * Hosts the Kiro skill popup of the Specy prompt: opens, sizes and moves a [SkillSuggestionPopup] above the prompt box
 * (below it when there is no room above) while the list is open, and closes it on dispose (the prompt is replaced by
 * the Stop kiro-cli button, or the page goes away). A mouse pick puts the skill into [promptState] and focuses the
 * prompt again.
 */
@OptIn(ExperimentalJewelApi::class)
@Composable
internal fun SkillSuggestionPopupHost(
    suggestions: SkillSuggestions,
    promptState: TextFieldState,
    promptBounds: Rect?,
    chooseShortcut: String,
    focusRequester: FocusRequester
) {
    val state = suggestions.state.value
    val owner = LocalComponent.current
    val density = LocalDensity.current.density
    val popup = remember { mutableStateOf<SkillSuggestionPopup?>(null) }
    LaunchedEffect(state.isOpen, state.items, promptBounds) {
        val bounds = promptBounds
        if (state.isOpen && owner.isShowing && bounds != null) {
            val current = popup.value ?: SkillSuggestionPopup(
                owner = owner,
                suggestions = suggestions,
                chooseShortcut = chooseShortcut,
                onPick = { skill ->
                    insertPickedSkill(promptState = promptState, suggestions = suggestions, skill = skill, via = "mouse")
                    runCatching { focusRequester.requestFocus() }.onFailure { failure ->
                        LOG.debug("Could not focus the Specy prompt after a skill pick: ${failure.message}")
                    }
                },
                onClosedExternally = { suggestions.close() }
            ).also { popup.value = it }
            val height = skillPopupHeight(rowCount = state.items.size)
            current.update(width = (bounds.width / density.coerceAtLeast(0.01f)).roundToInt(), height = height)
            val scaledHeight = JBUI.scale(height)
            val above = skillPopupLocation(promptBoundsInRoot = bounds, popupHeight = scaledHeight, density = density)
            val point = if (fitsOnScreen(owner = owner, location = above)) {
                above
            } else {
                skillPopupLocation(promptBoundsInRoot = bounds, popupHeight = scaledHeight, density = density, above = false)
            }
            current.showAt(point = RelativePoint(owner, point))
        } else {
            popup.value?.close()
            popup.value = null
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            popup.value?.close()
            popup.value = null
            suggestions.close()
        }
    }
}

/**
 * Replaces the leading `/query` under the caret of [promptState] with the picked [skill] and a space, and closes the
 * list; does nothing when the caret is no longer in a `/` query.
 */
internal fun insertPickedSkill(promptState: TextFieldState, suggestions: SkillSuggestions, skill: KiroSkill, via: String) {
    val text = promptState.text.toString()
    val selection = promptState.selection
    val query = SkillSlashQueryDetector.find(text = text, selectionStart = selection.start, selectionEnd = selection.end)
    if (query == null) {
        suggestions.close()
        return
    }
    val (newText, caret) = SkillSlashTokens.insertSkill(text = text, query = query, skillName = skill.name)
    promptState.edit {
        replace(0, length, newText)
        val target = caret.coerceIn(0, length)
        if (target >= length) {
            placeCursorAtEnd()
        } else {
            placeCursorBeforeCharAt(target)
        }
    }
    suggestions.onPicked(skill = skill, via = via)
}

/** True when a popup at [location] (relative to [owner]) starts inside the screen [owner] is on. */
private fun fitsOnScreen(owner: Component, location: Point): Boolean {
    if (!owner.isShowing) {
        return true
    }
    val ownerOnScreen = owner.locationOnScreen
    val onScreen = Point(ownerOnScreen.x + location.x, ownerOnScreen.y + location.y)
    val screen = ScreenUtil.getScreenRectangle(Point(onScreen.x, ownerOnScreen.y))
    return onScreen.y >= screen.y
}