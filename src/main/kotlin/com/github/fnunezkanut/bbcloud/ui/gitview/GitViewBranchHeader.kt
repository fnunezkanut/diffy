@file:Suppress("ktlint:standard:function-naming")
@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.github.fnunezkanut.bbcloud.ui.gitview

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.git.view.WorktreeLocation
import com.github.fnunezkanut.bbcloud.ui.components.DiffyTooltip
import com.github.fnunezkanut.bbcloud.ui.components.actionButtonHoverBackground
import org.jetbrains.jewel.foundation.theme.JewelTheme
import org.jetbrains.jewel.ui.component.Icon
import org.jetbrains.jewel.ui.component.Link
import org.jetbrains.jewel.ui.component.Text
import org.jetbrains.jewel.ui.icons.AllIconsKeys

/** The warning text color used for the operation in progress and the "also checked out" pill. */
@Composable
internal fun gitViewWarningColor(): Color {
    return if (JewelTheme.isDark) Color(0xFFE5A04A) else Color(0xFFB86200)
}

/** A short, human name for a worktree: `PR #42 work tree`, `main worktree`, or its folder name. */
internal fun worktreeDisplayName(location: WorktreeLocation): String {
    return when {
        location.pullRequestId != null -> DiffyBundle.message("gitView.worktree.prWorktree", location.pullRequestId)
        location.isMainWorktree -> DiffyBundle.message("gitView.worktree.main", location.path.fileName?.toString().orEmpty())
        else -> location.path.fileName?.toString() ?: location.path.toString()
    }
}

/** The tooltip line for one worktree: its full path, plus the missing and `git worktree lock` markers. */
internal fun worktreeTooltipLine(location: WorktreeLocation): String {
    val markers = listOfNotNull(
        DiffyBundle.message("gitView.worktree.missing").takeIf { location.isMissing },
        DiffyBundle.message("gitView.worktree.gitLocked").takeIf { location.isGitLocked }
    )
    return if (markers.isEmpty()) location.path.toString() else "${location.path} (${markers.joinToString(separator = ", ")})"
}

/**
 * The row under the toolbar, shown only when [branchHeaderVisible]: an operation in progress, the "Also checked out in
 * ..." pill when another worktree has the current branch checked out too, and a Prune link when a worktree folder is
 * missing. The branch, its ahead/behind counts, its upstream and the current work tree are shown in the sidebar, not here.
 */
@Composable
internal fun GitViewBranchHeader(state: GitViewUiState, actions: GitViewScreenActions, onPrune: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(space = 8.dp)
    ) {
        Row(
            modifier = Modifier.weight(weight = 1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(space = 8.dp)
        ) {
            operationText(state = state.operationState)?.let { text ->
                Text(
                    text = text,
                    color = gitViewWarningColor(),
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            WorktreePill(state = state, onClick = actions.onWorktreePillClicked, modifier = Modifier.weight(weight = 1f, fill = false))
        }
        if (hasPrunableWorktrees(state = state) && !state.pruneInProgress) {
            DiffyTooltip(tooltip = { Text(text = DiffyBundle.message("gitView.worktree.prune.tooltip")) }) {
                Link(text = DiffyBundle.message("gitView.worktree.prune"), onClick = onPrune)
            }
        }
    }
}

private fun operationText(state: GitOperationState): String? {
    return when (state) {
        GitOperationState.NONE -> null
        GitOperationState.REBASING -> DiffyBundle.message("gitView.status.rebasing")
        GitOperationState.MERGING -> DiffyBundle.message("gitView.status.merging")
        GitOperationState.CHERRY_PICKING -> DiffyBundle.message("gitView.status.cherryPicking")
        GitOperationState.REVERTING -> DiffyBundle.message("gitView.status.reverting")
    }
}

@Composable
private fun WorktreePill(state: GitViewUiState, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val label = currentBranchWorktreeLabel(state = state) as? CurrentBranchWorktreeLabel.AlsoCheckedOut ?: return
    val first = worktreeDisplayName(location = label.others.first())
    val more = label.others.size - 1
    val name = if (more > 0) "$first ${DiffyBundle.message("gitView.worktree.more", more)}" else first
    val icon = AllIconsKeys.Nodes.Locked
    val text = DiffyBundle.message("gitView.worktree.alsoCheckedOut", name)
    val color = gitViewWarningColor()
    val tooltipLines = label.others.map { location -> worktreeTooltipLine(location = location) }
    val clickable = otherWorktrees(state = state).isNotEmpty()
    val pill: @Composable (Modifier) -> Unit = { outer ->
        Row(
            modifier = outer
                .background(color = actionButtonHoverBackground(), shape = RoundedCornerShape(size = 10.dp))
                .then(if (clickable) Modifier.clickable(onClick = onClick).pointerHoverIcon(PointerIcon.Hand) else Modifier)
                .padding(horizontal = 8.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(space = 4.dp)
        ) {
            Icon(key = icon, contentDescription = null, modifier = Modifier.size(size = 14.dp))
            Text(
                text = text,
                color = color,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(weight = 1f, fill = false)
            )
        }
    }
    if (tooltipLines.isEmpty()) {
        pill(modifier)
    } else {
        DiffyTooltip(
            modifier = modifier,
            tooltip = {
                Column {
                    Text(text = DiffyBundle.message("gitView.worktree.tooltip.title"), fontWeight = FontWeight.Bold)
                    tooltipLines.forEach { line -> Text(text = line) }
                }
            }
        ) {
            pill(Modifier)
        }
    }
}