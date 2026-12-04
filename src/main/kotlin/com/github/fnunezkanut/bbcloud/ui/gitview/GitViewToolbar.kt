@file:Suppress("ktlint:standard:function-naming")
@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.github.fnunezkanut.bbcloud.ui.gitview

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.unit.dp
import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.ui.components.DiffyPluginIcons
import com.github.fnunezkanut.bbcloud.ui.components.contextHelpForeground
import org.jetbrains.jewel.ui.Orientation
import org.jetbrains.jewel.ui.component.Divider
import org.jetbrains.jewel.ui.component.Icon
import org.jetbrains.jewel.ui.component.Text
import org.jetbrains.jewel.ui.component.Tooltip
import org.jetbrains.jewel.ui.icon.IconKey
import org.jetbrains.jewel.ui.icons.AllIconsKeys

/**
 * One toolbar button. [name] selects the bundle keys `gitView.toolbar.<name>` and `gitView.toolbar.<name>.tooltip`. A
 * non-null [badge] is drawn as a pill at the top right of the icon, and a non-null [tooltip] replaces the bundle tooltip.
 */
private data class ToolbarButton(
    val icon: IconKey,
    val name: String,
    val action: GitViewPlatformAction?,
    val onClick: (() -> Unit)?,
    val badge: String? = null,
    val tooltip: String? = null
) {
    val labelKey: String
        get() = "gitView.toolbar.$name"

    val tooltipKey: String
        get() = "gitView.toolbar.$name.tooltip"
}

/**
 * The SourceTree-style toolbar: icon-over-label buttons that call the IntelliJ git actions, plus a native Refresh. A
 * button whose IntelliJ action is missing is hidden.
 */
@Composable
internal fun GitViewToolbar(actions: GitViewScreenActions, uncommittedCount: Int, onRefresh: () -> Unit) {
    val commitTooltip = if (uncommittedCount > 0) DiffyBundle.message("gitView.toolbar.commit.tooltip.count", uncommittedCount) else null
    val groups = listOf(
        listOf(
            ToolbarButton(
                icon = DiffyPluginIcons.gitViewCommit,
                name = "commit",
                action = GitViewPlatformAction.COMMIT,
                onClick = null,
                badge = commitBadgeText(uncommittedCount = uncommittedCount),
                tooltip = commitTooltip
            ),
            ToolbarButton(icon = AllIconsKeys.Actions.CheckOut, name = "pull", action = GitViewPlatformAction.PULL, onClick = null),
            ToolbarButton(icon = AllIconsKeys.Vcs.Push, name = "push", action = GitViewPlatformAction.PUSH, onClick = null),
            ToolbarButton(icon = AllIconsKeys.Vcs.Fetch, name = "fetch", action = GitViewPlatformAction.FETCH, onClick = null)
        ),
        listOf(
            ToolbarButton(icon = AllIconsKeys.Vcs.Branch, name = "branch", action = GitViewPlatformAction.BRANCH, onClick = null),
            ToolbarButton(icon = AllIconsKeys.Vcs.Merge, name = "merge", action = GitViewPlatformAction.MERGE, onClick = null)
        ),
        listOf(
            ToolbarButton(icon = AllIconsKeys.Vcs.ShelveSilent, name = "stash", action = GitViewPlatformAction.STASH, onClick = null),
            ToolbarButton(icon = AllIconsKeys.Nodes.Tag, name = "tag", action = GitViewPlatformAction.TAG, onClick = null),
            ToolbarButton(icon = AllIconsKeys.Actions.Refresh, name = "refresh", action = null, onClick = onRefresh)
        )
    )
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        groups.forEachIndexed { index, group ->
            if (index > 0) {
                Divider(orientation = Orientation.Vertical, modifier = Modifier.height(height = 32.dp).padding(horizontal = 6.dp))
            }
            group.forEach { button -> ToolbarButtonView(button = button, actions = actions) }
        }
    }
}

@Composable
private fun ToolbarButtonView(button: ToolbarButton, actions: GitViewScreenActions) {
    if (button.action != null && button.action !in actions.available) {
        return
    }
    val onClick = button.onClick ?: { actions.onPlatformAction(button.action!!) }
    Tooltip(tooltip = { Text(text = button.tooltip ?: DiffyBundle.message(button.tooltipKey)) }) {
        Column(
            modifier = Modifier
                .clickable(onClick = onClick)
                .pointerHoverIcon(PointerIcon.Hand)
                .padding(horizontal = 6.dp, vertical = 2.dp)
                .width(width = 72.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(space = 2.dp)
        ) {
            Box(modifier = Modifier.size(size = 20.dp)) {
                Icon(key = button.icon, contentDescription = null, modifier = Modifier.size(size = 20.dp))
                button.badge?.let { text ->
                    CommitBadge(
                        text = text,
                        modifier = Modifier.align(alignment = Alignment.TopEnd).offset(x = 8.dp, y = (-5).dp)
                    )
                }
            }
            Text(text = DiffyBundle.message(button.labelKey), color = contextHelpForeground(), maxLines = 1)
        }
    }
}