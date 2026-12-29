@file:Suppress("ktlint:standard:function-naming")

package com.github.fnunezkanut.bbcloud.ui.specy

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.ui.components.labelDisabledForeground
import com.github.fnunezkanut.bbcloud.ui.setup.ButtonContent
import org.jetbrains.jewel.ui.component.OutlinedButton
import org.jetbrains.jewel.ui.icons.AllIconsKeys

/**
 * The full-width "Start New Plan" button at the top of the Specy plan page. It does what the New Plan title action
 * does: clears the transcript and switches to a new plan and kiro-cli session; the plan shown before stays in
 * `.agents/plans/`. Disabled while a turn runs.
 */
@Composable
internal fun SpecyStartNewPlanButton(enabled: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.fillMaxWidth().pointerHoverIcon(PointerIcon.Hand)
    ) {
        ButtonContent(
            icon = AllIconsKeys.General.Add,
            iconDescription = DiffyBundle.message("specy.startNewPlan.text"),
            text = DiffyBundle.message("specy.startNewPlan.text"),
            color = if (enabled) Color.Unspecified else labelDisabledForeground()
        )
    }
}