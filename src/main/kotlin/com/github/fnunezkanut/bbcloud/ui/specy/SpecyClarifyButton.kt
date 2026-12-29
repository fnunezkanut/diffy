@file:Suppress("ktlint:standard:function-naming")

package com.github.fnunezkanut.bbcloud.ui.specy

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.ui.setup.ButtonContent
import org.jetbrains.jewel.foundation.theme.JewelTheme
import org.jetbrains.jewel.ui.component.DefaultButton
import org.jetbrains.jewel.ui.icons.AllIconsKeys
import org.jetbrains.jewel.ui.theme.defaultButtonStyle

/**
 * The primary full-width "Clarify" button above Build Plan while kiro-cli waits for answers to its questions. It opens
 * the Clarify modal, which fills the prompt with the picked answers.
 */
@Composable
internal fun SpecyClarifyButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val text = DiffyBundle.message("workThread.action.clarify")
    DefaultButton(onClick = onClick, modifier = modifier.fillMaxWidth().pointerHoverIcon(PointerIcon.Hand)) {
        ButtonContent(
            icon = AllIconsKeys.General.ContextHelp,
            iconDescription = text,
            text = text,
            color = JewelTheme.defaultButtonStyle.colors.content
        )
    }
}