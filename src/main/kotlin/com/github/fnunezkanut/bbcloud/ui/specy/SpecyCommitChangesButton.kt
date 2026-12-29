@file:Suppress("ktlint:standard:function-naming")

package com.github.fnunezkanut.bbcloud.ui.specy

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.ui.setup.ButtonContent
import org.jetbrains.jewel.ui.component.OutlinedButton
import org.jetbrains.jewel.ui.icons.AllIconsKeys

/**
 * The full-width "Commit Changes" button above the Specy prompt. It takes Build Plan's place once every plan step is
 * checked in a git project, and opens the Visual Git commit view. Specy itself never commits.
 */
@Composable
internal fun SpecyCommitChangesButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val text = DiffyBundle.message("workThread.action.commitChanges")
    OutlinedButton(onClick = onClick, modifier = modifier.fillMaxWidth().pointerHoverIcon(PointerIcon.Hand)) {
        ButtonContent(icon = AllIconsKeys.Actions.Commit, iconDescription = text, text = text, color = Color.Unspecified)
    }
}