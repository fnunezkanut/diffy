@file:Suppress("ktlint:standard:function-naming")
@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.github.fnunezkanut.bbcloud.ui.gitview

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.ui.unit.dp
import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.git.view.GitLogCommit
import com.github.fnunezkanut.bbcloud.git.view.WorktreeLocation
import com.github.fnunezkanut.bbcloud.ui.components.actionButtonHoverBackground
import com.github.fnunezkanut.bbcloud.ui.components.contextHelpForeground
import org.jetbrains.jewel.foundation.theme.JewelTheme
import org.jetbrains.jewel.ui.component.Icon
import org.jetbrains.jewel.ui.component.Link
import org.jetbrains.jewel.ui.component.Text
import org.jetbrains.jewel.ui.component.Tooltip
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
 * The row under the toolbar: the current branch (or detached HEAD / no commits), ahead and behind counts, the upstream,
 * an operation in progress, and the worktree status of the current branch, with a Prune link when a worktree folder is
 * missing.
 */
@Composable
internal fun GitViewBranchHeader(state: GitViewUiState, actions: GitViewScreenActions, onPrune: () -> Unit) {
    val branch = state.branchInfo
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(space = 8.dp)
    ) {
        Icon(key = AllIconsKeys.Vcs.Branch, contentDescription = null)
        val title = when {
            branch == null -> state.repository.repoSlug
            branch.isInitial -> DiffyBundle.message("gitView.branch.noCommits")
            branch.isDetached -> DiffyBundle.message("gitView.branch.detached", branch.headHash.orEmpty().take(GitLogCommit.SHORT_HASH_LENGTH))
            else -> branch.head.orEmpty()
        }
        Text(text = title, fontWeight = FontWeight.Bold)
        if (branch != null && branch.upstream != null) {
            Text(text = "↑${branch.ahead} ↓${branch.behind}", color = contextHelpForeground())
            Text(text = branch.upstream, color = contextHelpForeground())
        }
        operationText(state = state.operationState)?.let { text ->
            Text(text = text, color = gitViewWarningColor(), fontWeight = FontWeight.Bold)
        }
        WorktreePill(state = state, onClick = actions.onWorktreePillClicked)
        CurrentWorktreeLabel(state = state)
        Spacer(modifier = Modifier.weight(weight = 1f))
        if (hasPrunableWorktrees(state = state) && !state.pruneInProgress) {
            Tooltip(tooltip = { Text(text = DiffyBundle.message("gitView.worktree.prune.tooltip")) }) {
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
private fun WorktreePill(state: GitViewUiState, onClick: () -> Unit) {
    val label = currentBranchWorktreeLabel(state = state)
    if (label == CurrentBranchWorktreeLabel.None) {
        return
    }
    val others = otherWorktrees(state = state)
    val (icon, text, color) = when (label) {
        is CurrentBranchWorktreeLabel.AlsoCheckedOut -> {
            val first = worktreeDisplayName(location = label.others.first())
            val more = label.others.size - 1
            val name = if (more > 0) "$first ${DiffyBundle.message("gitView.worktree.more", more)}" else first
            Triple(AllIconsKeys.Nodes.Locked, DiffyBundle.message("gitView.worktree.alsoCheckedOut", name), gitViewWarningColor())
        }
        else -> {
            Triple(AllIconsKeys.Nodes.Padlock, DiffyBundle.message("gitView.worktree.notLocked"), contextHelpForeground())
        }
    }
    val tooltipLines = when (label) {
        is CurrentBranchWorktreeLabel.AlsoCheckedOut -> label.others.map { location -> worktreeTooltipLine(location = location) }
        else -> others.map { location -> worktreeTooltipLine(location = location) }
    }
    val clickable = others.isNotEmpty()
    val pill: @Composable () -> Unit = {
        Row(
            modifier = Modifier
                .background(color = actionButtonHoverBackground(), shape = RoundedCornerShape(size = 10.dp))
                .then(if (clickable) Modifier.clickable(onClick = onClick).pointerHoverIcon(PointerIcon.Hand) else Modifier)
                .padding(horizontal = 8.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(space = 4.dp)
        ) {
            Icon(key = icon, contentDescription = null, modifier = Modifier.size(size = 14.dp))
            Text(text = text, color = color)
        }
    }
    if (tooltipLines.isEmpty()) {
        pill()
    } else {
        Tooltip(
            tooltip = {
                Column {
                    Text(text = DiffyBundle.message("gitView.worktree.tooltip.title"), fontWeight = FontWeight.Bold)
                    tooltipLines.forEach { line -> Text(text = line) }
                }
            }
        ) {
            pill()
        }
    }
}

@Composable
private fun CurrentWorktreeLabel(state: GitViewUiState) {
    val current = state.currentWorktree ?: return
    val text = when {
        current.pullRequestId != null -> DiffyBundle.message("gitView.worktree.prWorktree", current.pullRequestId)
        current.isLinkedWorktree -> DiffyBundle.message(
            "gitView.worktree.linkedOf",
            current.mainWorktreePath?.fileName?.toString().orEmpty()
        )
        else -> return
    }
    Text(text = text, color = contextHelpForeground())
}