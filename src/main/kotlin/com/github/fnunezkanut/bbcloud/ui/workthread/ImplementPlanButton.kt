@file:Suppress("ktlint:standard:function-naming")

package com.github.fnunezkanut.bbcloud.ui.workthread

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.ui.components.DiffyTooltip
import org.jetbrains.jewel.foundation.theme.JewelTheme
import org.jetbrains.jewel.ui.component.DefaultButton
import org.jetbrains.jewel.ui.component.Icon
import org.jetbrains.jewel.ui.component.OutlinedButton
import org.jetbrains.jewel.ui.component.Text
import org.jetbrains.jewel.ui.icons.AllIconsKeys
import org.jetbrains.jewel.ui.theme.defaultButtonStyle

/**
 * The full-width button above the work thread prompt that starts the Build turn: "Build Plan", or "Continue
 * Implementation" once an implementation was stopped, failed or left steps unchecked. It is not shown once every plan
 * step is checked. It is a primary button, but a normal one while kiro-cli waits for answers to its questions
 * ([primary] is false), so it is not clicked by accident; clicking it still builds with the recommended options. The
 * one-line label shows in full in a tooltip when it is clipped.
 */
@Composable
internal fun ImplementPlanButton(continuing: Boolean, primary: Boolean, onClick: () -> Unit) {
    val label = if (continuing) {
        DiffyBundle.message("workThread.action.continueImplementation")
    } else {
        DiffyBundle.message("workThread.action.implement")
    }
    val modifier = Modifier.fillMaxWidth().pointerHoverIcon(PointerIcon.Hand)
    if (primary) {
        val contentColor = JewelTheme.defaultButtonStyle.colors.content
        DefaultButton(onClick = onClick, modifier = modifier) {
            ImplementPlanButtonContent(label = label, color = contentColor, fontWeight = FontWeight.Bold)
        }
    } else {
        OutlinedButton(onClick = onClick, modifier = modifier) {
            ImplementPlanButtonContent(label = label, color = Color.Unspecified, fontWeight = FontWeight.Normal)
        }
    }
}

@Composable
private fun ImplementPlanButtonContent(label: String, color: Color, fontWeight: FontWeight) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(space = 6.dp)) {
        Icon(key = AllIconsKeys.Actions.Execute, contentDescription = null, tint = color)
        var clipped by remember { mutableStateOf(false) }
        DiffyTooltip(tooltip = { Text(text = label) }, modifier = Modifier.weight(1f, fill = false), enabled = clipped) {
            Text(
                text = label,
                color = color,
                fontWeight = fontWeight,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                onTextLayout = { layout -> clipped = layout.hasVisualOverflow }
            )
        }
    }
}