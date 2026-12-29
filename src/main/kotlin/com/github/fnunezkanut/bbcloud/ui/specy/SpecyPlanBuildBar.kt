@file:Suppress("ktlint:standard:function-naming")

package com.github.fnunezkanut.bbcloud.ui.specy

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.ui.components.DiffyTooltip
import com.github.fnunezkanut.bbcloud.ui.components.labelForeground
import com.github.fnunezkanut.bbcloud.ui.pullrequest.editor.BANNER_BOTTOM_GAP
import com.github.fnunezkanut.bbcloud.ui.pullrequest.editor.BORDER_WIDTH
import com.github.fnunezkanut.bbcloud.ui.pullrequest.editor.ROW_HORIZONTAL_PADDING
import com.github.fnunezkanut.bbcloud.ui.pullrequest.editor.ROW_VERTICAL_PADDING
import com.github.fnunezkanut.bbcloud.ui.pullrequest.editor.WorktreeBehindDestinationBarColors
import com.github.fnunezkanut.bbcloud.ui.pullrequest.editor.WorktreeLocalBehindRemoteBarColors
import com.github.fnunezkanut.bbcloud.ui.pullrequest.editor.topAndBottomBorder
import com.github.fnunezkanut.bbcloud.workthread.SpecyPlanBuildBanner
import org.jetbrains.jewel.ui.component.Icon
import org.jetbrains.jewel.ui.component.Link
import org.jetbrains.jewel.ui.component.Text
import org.jetbrains.jewel.ui.icons.AllIconsKeys

private val SEGMENT_GAP = 6.dp
private val LINK_ICON_GAP = 4.dp

/**
 * The build stripe above an open Specy plan file: yellow while kiro-cli builds it, red once the build is complete.
 * The complete stripe ends with a Delete plan link that moves the plan to the Trash.
 */
@Composable
internal fun SpecyPlanBuildBar(banner: SpecyPlanBuildBanner, onDelete: () -> Unit, modifier: Modifier = Modifier) {
    if (banner is SpecyPlanBuildBanner.None) {
        return
    }
    val borderColor: Color
    val backgroundColor: Color
    when (banner) {
        SpecyPlanBuildBanner.InProgress -> {
            borderColor = WorktreeBehindDestinationBarColors.border()
            backgroundColor = WorktreeBehindDestinationBarColors.background()
        }
        is SpecyPlanBuildBanner.Built -> {
            borderColor = WorktreeLocalBehindRemoteBarColors.border()
            backgroundColor = WorktreeLocalBehindRemoteBarColors.background()
        }
        SpecyPlanBuildBanner.None -> {
            return
        }
    }
    Column(modifier = modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .topAndBottomBorder(width = BORDER_WIDTH, color = borderColor)
                .background(color = backgroundColor)
                .padding(horizontal = ROW_HORIZONTAL_PADDING, vertical = ROW_VERTICAL_PADDING)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(SEGMENT_GAP)
            ) {
                when (banner) {
                    SpecyPlanBuildBanner.InProgress -> {
                        Icon(key = AllIconsKeys.General.Information, contentDescription = null)
                        Text(
                            text = DiffyBundle.message("specy.planBuildBar.inProgress"),
                            color = labelForeground(),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    is SpecyPlanBuildBanner.Built -> {
                        Icon(key = AllIconsKeys.General.InspectionsOK, contentDescription = null)
                        Text(
                            text = DiffyBundle.message("specy.planBuildBar.built", banner.endedAt),
                            color = labelForeground(),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        DeletePlanLink(onClick = onDelete)
                    }
                    SpecyPlanBuildBanner.None -> {
                        // The outer guard returned before the stripe is drawn.
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(BANNER_BOTTOM_GAP))
    }
}

@Composable
private fun DeletePlanLink(onClick: () -> Unit) {
    DiffyTooltip(tooltip = { Text(text = DiffyBundle.message("specy.planBuildBar.delete.tooltip")) }) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LINK_ICON_GAP)
        ) {
            Icon(
                key = AllIconsKeys.Actions.GC,
                contentDescription = null,
                modifier = Modifier.clickable(onClick = onClick).pointerHoverIcon(PointerIcon.Hand)
            )
            Link(text = DiffyBundle.message("specy.planBuildBar.delete"), onClick = onClick)
        }
    }
}