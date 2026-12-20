@file:Suppress("ktlint:standard:function-naming")
@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.github.fnunezkanut.bbcloud.ui.gitview

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.unit.dp
import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.ui.components.DiffyPluginIcons
import com.github.fnunezkanut.bbcloud.ui.components.DiffyTooltip
import com.github.fnunezkanut.bbcloud.ui.components.contextHelpForeground
import org.jetbrains.jewel.ui.Orientation
import org.jetbrains.jewel.ui.component.Divider
import org.jetbrains.jewel.ui.component.Icon
import org.jetbrains.jewel.ui.component.Text
import org.jetbrains.jewel.ui.icon.IconKey
import org.jetbrains.jewel.ui.icons.AllIconsKeys

private const val DISABLED_ALPHA = 0.4f

/**
 * One toolbar button. [name] selects the bundle keys `gitView.toolbar.<name>` and `gitView.toolbar.<name>.tooltip`. A
 * non-null [badge] is drawn as a pill at the top right of the icon, and a non-null [tooltip] replaces the bundle tooltip.
 * A button that is not [enabled] is dimmed and ignores clicks.
 */
private data class ToolbarButton(
    val icon: IconKey,
    val name: String,
    val action: GitViewPlatformAction?,
    val onClick: (() -> Unit)?,
    val badge: String? = null,
    val tooltip: String? = null,
    val enabled: Boolean = true
) {
    val labelKey: String
        get() = "gitView.toolbar.$name"

    val tooltipKey: String
        get() = "gitView.toolbar.$name.tooltip"
}

/**
 * The SourceTree-style toolbar: icon-over-label buttons. Pull pulls the current branch from its upstream (or the
 * same-named branch on origin) and opens the IntelliJ Pull dialog only when the target is unclear. Fetch and merge
 * call the IntelliJ git actions and hide when the action is missing. Commit, Push and Branch are native Diffy buttons; Push opens the Visual Git dialog and
 * stays visible as long as the repository has a remote and a local branch. Branch opens the Diffy New Branch dialog
 * and is disabled without a commit or while a git operation runs. Stashing is done from the pending files header
 * (Stash selected). Squash appears while two or more commits are selected; it is dimmed with a reason tooltip when the
 * selection cannot be squashed.
 */
@Composable
internal fun GitViewToolbar(
    actions: GitViewScreenActions,
    uncommittedCount: Int,
    pushEnabled: Boolean,
    pullEnabled: Boolean,
    pullTooltip: String?,
    branchEnabled: Boolean,
    branchDisabledTooltip: String?,
    squashAvailability: SquashAvailability,
    onPushClicked: () -> Unit,
    onPullClicked: () -> Unit,
    onCommitClicked: () -> Unit,
    onBranchClicked: () -> Unit,
    onSquashClicked: () -> Unit
) {
    val commitTooltip = if (uncommittedCount > 0) DiffyBundle.message("gitView.toolbar.commit.tooltip.count", uncommittedCount) else null
    val historyButtons = buildList<ToolbarButton> {
        add(
            ToolbarButton(
                icon = AllIconsKeys.Vcs.Branch,
                name = "branch",
                action = null,
                onClick = onBranchClicked,
                tooltip = branchDisabledTooltip,
                enabled = branchEnabled
            )
        )
        add(
            ToolbarButton(
                icon = AllIconsKeys.Vcs.Merge,
                name = "merge",
                action = GitViewPlatformAction.MERGE,
                onClick = null
            )
        )
        if (squashAvailability !is SquashAvailability.Hidden) {
            add(
                ToolbarButton(
                    icon = DiffyPluginIcons.gitViewSquash,
                    name = "squash",
                    action = null,
                    onClick = onSquashClicked,
                    tooltip = when (squashAvailability) {
                        is SquashAvailability.Ready -> {
                            DiffyBundle.message(
                                "gitView.toolbar.squash.tooltip.count",
                                squashAvailability.plan.commits.size
                            )
                        }
                        is SquashAvailability.Blocked -> {
                            squashBlockerTooltip(blocker = squashAvailability.blocker)
                        }
                        SquashAvailability.Hidden -> {
                            null
                        }
                    },
                    enabled = squashAvailability is SquashAvailability.Ready
                )
            )
        }
    }
    val groups = listOf(
        listOf(
            ToolbarButton(
                icon = DiffyPluginIcons.gitViewCommit,
                name = "commit",
                action = null,
                onClick = onCommitClicked,
                badge = commitBadgeText(uncommittedCount = uncommittedCount),
                tooltip = commitTooltip
            ),
            ToolbarButton(
                icon = AllIconsKeys.Actions.CheckOut,
                name = "pull",
                action = null,
                onClick = onPullClicked,
                tooltip = pullTooltip,
                enabled = pullEnabled
            ),
            ToolbarButton(
                icon = AllIconsKeys.Vcs.Push,
                name = "push",
                action = null,
                onClick = onPushClicked,
                tooltip = DiffyBundle.message("gitView.toolbar.push.tooltip.unavailable").takeIf { !pushEnabled },
                enabled = pushEnabled
            ),
            ToolbarButton(icon = AllIconsKeys.Vcs.Fetch, name = "fetch", action = GitViewPlatformAction.FETCH, onClick = null)
        ),
        historyButtons
    )
    Row(
        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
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
    val clickModifier = if (button.enabled) {
        Modifier.clickable(onClick = onClick).pointerHoverIcon(PointerIcon.Hand)
    } else {
        Modifier.alpha(alpha = DISABLED_ALPHA)
    }
    DiffyTooltip(tooltip = { Text(text = button.tooltip ?: DiffyBundle.message(button.tooltipKey)) }) {
        Column(
            modifier = clickModifier
                .padding(horizontal = 6.dp, vertical = 2.dp)
                .width(width = 72.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(space = 2.dp)
        ) {
            Box {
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