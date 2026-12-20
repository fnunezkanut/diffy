@file:Suppress("ktlint:standard:function-naming")
@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.github.fnunezkanut.bbcloud.ui.pullrequest.editor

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
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.review.BehindDestinationBarUiState
import com.github.fnunezkanut.bbcloud.review.RebaseLinkMode
import com.github.fnunezkanut.bbcloud.review.SyncNowLinkMode
import com.github.fnunezkanut.bbcloud.ui.components.DiffyPluginIcons
import com.github.fnunezkanut.bbcloud.ui.components.DiffyTooltip
import com.github.fnunezkanut.bbcloud.ui.components.labelForeground
import org.jetbrains.jewel.foundation.theme.JewelTheme
import org.jetbrains.jewel.ui.component.Icon
import org.jetbrains.jewel.ui.component.Link
import org.jetbrains.jewel.ui.component.Text
import org.jetbrains.jewel.ui.icons.AllIconsKeys

private val SEGMENT_GAP = 6.dp
private val LINK_ICON_GAP = 4.dp

/**
 * The yellow bar under the red bar that warns that the pull request is behind its destination branch.
 *
 * It is one line: the "behind destination" icon and the message with an ellipsis and a tooltip with the details on the
 * left, the "Sync now" link right after the message when the destination merges cleanly, and the "Rebase onto latest
 * with AI" link at the end. It renders nothing when the pull request is not proven open or there is no [state].
 *
 * @param state what the bar shows, or null when the pull request is not behind.
 * @param isPullRequestOpen whether the pull request is proven open.
 * @param rebaseLinkMode what the end of the bar shows: the rebase link, the "Rebase currently in progress" text while
 *   a rebase runs, while the rebased branch is not pushed, or while Bitbucket counts the pushed commits again, or
 *   nothing when the Air plugin is missing or the red bar is visible. The text is shown for a known rebase even then.
 * @param onRebaseWithAi puts the rebase prompt into a new Air chat.
 * @param syncNowLinkMode what follows the message: the "Sync now" link, the "Sync in progress" text while the merge
 *   and push run or while Bitbucket counts the pushed merge, or nothing when the merge is not proven clean.
 * @param onSyncNow merges the latest destination branch into the work tree and pushes it.
 * @param modifier the modifier of the bar.
 */
@Composable
internal fun WorktreeBehindDestinationBar(
    state: BehindDestinationBarUiState?,
    isPullRequestOpen: Boolean,
    rebaseLinkMode: RebaseLinkMode,
    onRebaseWithAi: () -> Unit,
    syncNowLinkMode: SyncNowLinkMode,
    onSyncNow: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (!isPullRequestOpen || state == null) {
        return
    }
    val iconTooltip = DiffyBundle.message("worktree.behindDestinationBar.iconTooltip")
    Column(modifier = modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .topAndBottomBorder(width = BORDER_WIDTH, color = WorktreeBehindDestinationBarColors.border())
                .background(color = WorktreeBehindDestinationBarColors.background())
                .padding(horizontal = ROW_HORIZONTAL_PADDING, vertical = ROW_VERTICAL_PADDING)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(SEGMENT_GAP)
            ) {
                DiffyTooltip(tooltip = { Text(text = iconTooltip) }) {
                    Icon(key = DiffyPluginIcons.behindDestination, contentDescription = iconTooltip)
                }
                // The weighted row takes the space left by the icon and the links. Inside it, the tooltip takes only the
                // width the message needs (and shrinks with an ellipsis), so "Sync now" sits right after the text.
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(SEGMENT_GAP)
                ) {
                    DiffyTooltip(
                        tooltip = { Text(text = state.tooltip) },
                        modifier = Modifier.weight(1f, fill = false)
                    ) {
                        Text(
                            text = state.message,
                            color = labelForeground(),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    when (syncNowLinkMode) {
                        SyncNowLinkMode.Link -> {
                            SyncNowLink(
                                onClick = onSyncNow,
                                tooltip = DiffyBundle.message(
                                    "worktree.behindDestinationBar.syncNow.tooltip",
                                    state.destinationBranch,
                                    state.sourceBranch
                                )
                            )
                        }
                        SyncNowLinkMode.InProgress -> {
                            SyncInProgressText(
                                tooltip = DiffyBundle.message(
                                    "worktree.behindDestinationBar.syncInProgress.tooltip",
                                    state.destinationBranch,
                                    state.sourceBranch
                                )
                            )
                        }
                        SyncNowLinkMode.AwaitingBitbucket -> {
                            SyncInProgressText(
                                tooltip = DiffyBundle.message(
                                    "worktree.behindDestinationBar.syncAwaitingBitbucket.tooltip",
                                    state.destinationBranch
                                )
                            )
                        }
                        SyncNowLinkMode.Hidden -> {}
                    }
                }
                when (rebaseLinkMode) {
                    RebaseLinkMode.Link -> {
                        RebaseWithAiLink(onClick = onRebaseWithAi)
                    }
                    RebaseLinkMode.InProgress -> {
                        RebaseInProgressText(
                            tooltip = DiffyBundle.message("worktree.behindDestinationBar.rebaseInProgress.tooltip")
                        )
                    }
                    RebaseLinkMode.AwaitingPush -> {
                        RebaseInProgressText(
                            tooltip = DiffyBundle.message(
                                "worktree.behindDestinationBar.awaitingPush.tooltip",
                                state.destinationBranch
                            )
                        )
                    }
                    RebaseLinkMode.AwaitingBitbucket -> {
                        RebaseInProgressText(
                            tooltip = DiffyBundle.message(
                                "worktree.behindDestinationBar.awaitingBitbucket.tooltip",
                                state.destinationBranch
                            )
                        )
                    }
                    RebaseLinkMode.Hidden -> {}
                }
            }
        }
        Spacer(modifier = Modifier.height(BANNER_BOTTOM_GAP))
    }
}

@Composable
private fun RebaseWithAiLink(onClick: () -> Unit) {
    DiffyTooltip(tooltip = { Text(text = DiffyBundle.message("worktree.behindDestinationBar.rebaseWithAi.tooltip")) }) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LINK_ICON_GAP)
        ) {
            Icon(
                key = DiffyPluginIcons.aiSparkle,
                contentDescription = null,
                modifier = Modifier.clickable(onClick = onClick).pointerHoverIcon(PointerIcon.Hand)
            )
            Link(text = DiffyBundle.message("worktree.behindDestinationBar.rebaseWithAi"), onClick = onClick)
        }
    }
}

@Composable
private fun SyncNowLink(onClick: () -> Unit, tooltip: String) {
    DiffyTooltip(tooltip = { Text(text = tooltip) }) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LINK_ICON_GAP)
        ) {
            Icon(
                key = AllIconsKeys.Actions.Refresh,
                contentDescription = null,
                modifier = Modifier.clickable(onClick = onClick).pointerHoverIcon(PointerIcon.Hand)
            )
            Link(text = DiffyBundle.message("worktree.behindDestinationBar.syncNow"), onClick = onClick)
        }
    }
}

/**
 * Replaces the "Sync now" link while the merge and push run, and while Bitbucket counts the pushed merge again. It is
 * not clickable and has no icon, so it cannot be mistaken for the link.
 */
@Composable
private fun SyncInProgressText(tooltip: String) {
    DiffyTooltip(tooltip = { Text(text = tooltip) }) {
        Text(
            text = DiffyBundle.message("worktree.behindDestinationBar.syncInProgress"),
            color = JewelTheme.globalColors.text.info,
            maxLines = 1
        )
    }
}

/**
 * Replaces the link while a rebase runs, while the rebased branch is not pushed, or while Bitbucket counts the pushed
 * commits again. It is not clickable and has no icon, so it cannot be mistaken for the link.
 */
@Composable
private fun RebaseInProgressText(tooltip: String) {
    DiffyTooltip(tooltip = { Text(text = tooltip) }) {
        Text(
            text = DiffyBundle.message("worktree.behindDestinationBar.rebaseInProgress"),
            color = JewelTheme.globalColors.text.info,
            maxLines = 1
        )
    }
}