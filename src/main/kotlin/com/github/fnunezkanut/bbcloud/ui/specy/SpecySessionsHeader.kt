@file:Suppress("ktlint:standard:function-naming")

package com.github.fnunezkanut.bbcloud.ui.specy

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.ui.components.DiffyCompactOutlinedIconButton
import com.github.fnunezkanut.bbcloud.ui.components.DiffyTooltip
import com.github.fnunezkanut.bbcloud.ui.gitview.MiddleEllipsisText
import com.github.fnunezkanut.bbcloud.ui.main.ActionButtonOutlines
import com.github.fnunezkanut.bbcloud.workthread.SpecyPlanEntry
import org.jetbrains.jewel.foundation.theme.JewelTheme
import org.jetbrains.jewel.ui.component.InlineInformationBanner
import org.jetbrains.jewel.ui.component.Text
import org.jetbrains.jewel.ui.component.VerticallyScrollableContainer
import org.jetbrains.jewel.ui.icons.AllIconsKeys

private val ROW_HEIGHT = 28.dp
private const val VISIBLE_ROWS = 3
private const val HOVER_ALPHA = 0.15f

/**
 * The top of the empty Specy plan page. Without plan files in `.agents/plans/` a blue banner says what Specy does;
 * otherwise "Continue existing sessions:" and a table, three rows high and newest first, of the plan files. A
 * double-click on a row continues that plan and its kiro-cli session ([onOpen]); the trash icon moves the plan to the
 * Trash ([onDelete]). The current plan is bold. Rows do nothing while [enabled] is false (a turn is running).
 */
@Composable
internal fun SpecySessionsHeader(
    plans: List<SpecyPlanEntry>,
    currentPlanFileName: String?,
    enabled: Boolean,
    onOpen: (SpecyPlanEntry) -> Unit,
    onDelete: (SpecyPlanEntry) -> Unit,
    modifier: Modifier = Modifier
) {
    if (plans.isEmpty()) {
        InlineInformationBanner(text = DiffyBundle.message("specy.sessions.intro"), modifier = modifier.fillMaxWidth())
        return
    }
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(text = DiffyBundle.message("specy.sessions.label"))
        SpecyPlanTable(plans = plans, currentPlanFileName = currentPlanFileName, enabled = enabled, onOpen = onOpen, onDelete = onDelete)
    }
}

@Composable
private fun SpecyPlanTable(
    plans: List<SpecyPlanEntry>,
    currentPlanFileName: String?,
    enabled: Boolean,
    onOpen: (SpecyPlanEntry) -> Unit,
    onDelete: (SpecyPlanEntry) -> Unit
) {
    val listState = rememberLazyListState()
    val shape = RoundedCornerShape(size = 4.dp)
    VerticallyScrollableContainer(
        scrollState = listState,
        modifier = Modifier.fillMaxWidth()
            .height(ROW_HEIGHT * VISIBLE_ROWS)
            .border(width = 1.dp, color = JewelTheme.globalColors.borders.normal, shape = shape)
    ) {
        LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
            items(items = plans, key = { entry -> entry.fileName }) { entry ->
                SpecyPlanRow(
                    entry = entry,
                    isCurrent = entry.fileName == currentPlanFileName,
                    enabled = enabled,
                    onOpen = { onOpen(entry) },
                    onDelete = { onDelete(entry) }
                )
            }
        }
    }
}

@Composable
private fun SpecyPlanRow(entry: SpecyPlanEntry, isCurrent: Boolean, enabled: Boolean, onOpen: () -> Unit, onDelete: () -> Unit) {
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    val background = if (hovered && enabled) {
        Modifier.background(color = JewelTheme.globalColors.outlines.focused.copy(alpha = HOVER_ALPHA))
    } else {
        Modifier
    }
    Row(
        modifier = Modifier.fillMaxWidth()
            .height(ROW_HEIGHT)
            .then(background)
            .hoverable(interactionSource = interactionSource)
            .pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default)
            .pointerInput(entry.fileName, enabled) {
                detectTapGestures(
                    onDoubleTap = {
                        if (enabled) {
                            onOpen()
                        }
                    }
                )
            }
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        DiffyTooltip(
            tooltip = {
                Column {
                    Text(text = entry.fileName)
                    Text(text = DiffyBundle.message("specy.sessions.row.tooltip"), color = JewelTheme.globalColors.text.info)
                }
            },
            modifier = Modifier.weight(1f)
        ) {
            MiddleEllipsisText(
                text = entry.fileName,
                color = JewelTheme.globalColors.text.normal,
                fontWeight = if (isCurrent) FontWeight.Bold else null,
                modifier = Modifier.fillMaxWidth()
            )
        }
        DiffyTooltip(tooltip = { Text(text = DiffyBundle.message("specy.sessions.delete.tooltip")) }) {
            DiffyCompactOutlinedIconButton(
                icon = AllIconsKeys.Actions.GC,
                contentDescription = DiffyBundle.message("specy.sessions.delete.contentDescription", entry.fileName),
                outlineColor = ActionButtonOutlines.red(),
                enabled = enabled,
                onClick = onDelete
            )
        }
    }
}