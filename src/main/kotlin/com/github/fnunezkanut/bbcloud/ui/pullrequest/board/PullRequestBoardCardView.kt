@file:Suppress("ktlint:standard:function-naming")
@file:OptIn(
    androidx.compose.foundation.ExperimentalFoundationApi::class,
    org.jetbrains.jewel.foundation.ExperimentalJewelApi::class
)

package com.github.fnunezkanut.bbcloud.ui.pullrequest.board

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.ui.components.BRANCH_ARROW
import com.github.fnunezkanut.bbcloud.ui.components.BranchChip
import com.github.fnunezkanut.bbcloud.ui.components.DiffyTooltip
import com.github.fnunezkanut.bbcloud.ui.components.mixColors
import com.github.fnunezkanut.bbcloud.ui.components.panelBackground
import com.github.fnunezkanut.bbcloud.ui.main.AuthorAvatarCache
import com.github.fnunezkanut.bbcloud.ui.main.PullRequestBadgeStyles
import com.github.fnunezkanut.bbcloud.ui.main.ReviewerAvatarStack
import com.github.fnunezkanut.bbcloud.ui.main.pullRequestAbsoluteDatesTooltip
import com.github.fnunezkanut.bbcloud.ui.otherprojects.WorkspacePullRequestRow
import com.github.fnunezkanut.bbcloud.ui.otherprojects.toComposeImageBitmap
import org.jetbrains.jewel.foundation.theme.JewelTheme
import org.jetbrains.jewel.ui.component.Badge
import org.jetbrains.jewel.ui.component.CircularProgressIndicator
import org.jetbrains.jewel.ui.component.Icon
import org.jetbrains.jewel.ui.component.Link
import org.jetbrains.jewel.ui.component.OutlinedButton
import org.jetbrains.jewel.ui.component.Text
import org.jetbrains.jewel.ui.icons.AllIconsKeys

private val CARD_SHAPE = RoundedCornerShape(8.dp)
private val CARD_TOP_LINE_FONT_SIZE = 12.sp
private val FOOTER_FONT_SIZE = 12.sp

/** One board card. Hovering or focusing reveals actions; [isGhost] renders the drag preview without interactions. */
@Composable
internal fun PullRequestBoardCardView(
    card: PullRequestBoardCard,
    source: PullRequestBoardSource,
    viewModel: PullRequestBoardViewModel,
    modifier: Modifier = Modifier,
    isGhost: Boolean = false,
    isDraggedOriginal: Boolean = false
) {
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    var focused by remember { mutableStateOf(false) }
    val row = card.row
    val backgroundColor = if (hovered && !isGhost) {
        mixColors(first = panelBackground(), second = Color.White, ratio = HOVER_LIGHTEN_RATIO)
    } else {
        panelBackground()
    }
    val borderColor = if (hovered && !isGhost) {
        JewelTheme.globalColors.outlines.focused
    } else {
        JewelTheme.globalColors.borders.normal
    }
    val stateModifier = if (isGhost) {
        Modifier
    } else {
        Modifier
            .hoverable(interactionSource = interactionSource)
            .onFocusChanged { focusState -> focused = focusState.isFocused }
            .focusable()
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown && event.key == Key.Enter) {
                    viewModel.onOpenTitle(card = card)
                    true
                } else {
                    false
                }
            }
    }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer {
                alpha = when {
                    isDraggedOriginal -> DRAGGED_ORIGINAL_ALPHA
                    isGhost -> GHOST_ALPHA
                    else -> 1f
                }
            }
            .shadow(elevation = if (isGhost) 8.dp else 0.dp, shape = CARD_SHAPE)
            .clip(CARD_SHAPE)
            .background(color = backgroundColor)
            .border(width = 1.dp, color = borderColor, shape = CARD_SHAPE)
            .then(stateModifier)
            .semantics { contentDescription = "${row.prId} ${row.title}" }
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (row.isMine) {
                DiffyTooltip(tooltip = { Text(text = DiffyBundle.message("board.card.mine.tooltip")) }) {
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .width(3.dp)
                            .background(
                                color = BOARD_MINE_PURPLE,
                                shape = RoundedCornerShape(topStart = 8.dp, bottomStart = 8.dp)
                            )
                    )
                }
            }
            Column(
                modifier = Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (card.badge != PullRequestBoardBadge.None) {
                    CardBadgeRow(badge = card.badge)
                }
                CardTopLine(
                    card = card,
                    source = source,
                    viewModel = viewModel,
                    isGhost = isGhost
                )
                CardTitle(card = card, viewModel = viewModel, isGhost = isGhost)
                CardBranches(row = row)
                CardAuthorRow(
                    row = row,
                    source = source,
                    avatarRevision = viewModel.state.value.avatarRevision
                )
                CardMetaRow(
                    row = row,
                    source = source,
                    avatarRevision = viewModel.state.value.avatarRevision
                )
                if (!isGhost && (hovered || focused) && !card.isMovePending &&
                    card.column != PullRequestBoardColumn.Resolved
                ) {
                    CardHoverActions(
                        card = card,
                        viewModel = viewModel
                    )
                }
            }
        }
    }
}

@Composable
private fun CardBadgeRow(badge: PullRequestBoardBadge) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.End
    ) {
        BoardBadge(badge = badge)
    }
}

@Composable
private fun CardTopLine(card: PullRequestBoardCard, source: PullRequestBoardSource, viewModel: PullRequestBoardViewModel, isGhost: Boolean) {
    val row = card.row
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = row.prId,
            color = JewelTheme.globalColors.text.info,
            fontSize = CARD_TOP_LINE_FONT_SIZE,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
        RepositoryLabel(
            card = card,
            source = source,
            viewModel = viewModel,
            isGhost = isGhost
        )
        Spacer(modifier = Modifier.weight(1f))
        if (card.isMovePending) {
            CircularProgressIndicator(modifier = Modifier.size(12.dp))
        }
    }
}

@Composable
private fun RepositoryLabel(card: PullRequestBoardCard, source: PullRequestBoardSource, viewModel: PullRequestBoardViewModel, isGhost: Boolean) {
    val row = card.row
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        val avatarUrl = row.repoAvatarUrl
        if (avatarUrl != null) {
            val bitmap = remember(avatarUrl, viewModel.state.value.avatarRevision) {
                source.avatarIconFor(
                    url = avatarUrl,
                    fallback = AuthorAvatarCache.REPOSITORY_PLACEHOLDER_ICON
                ).toComposeImageBitmap()
            }
            Image(
                bitmap = bitmap,
                contentDescription = null,
                modifier = Modifier.size(14.dp).clip(CircleShape),
                filterQuality = FilterQuality.High
            )
        } else {
            Icon(
                key = AllIconsKeys.Nodes.Folder,
                contentDescription = null,
                modifier = Modifier.size(14.dp)
            )
        }
        if (isGhost) {
            Text(text = row.repoSlug, maxLines = 1, overflow = TextOverflow.Ellipsis)
        } else {
            Link(
                text = row.repoSlug,
                onClick = { viewModel.onOpenRepository(card = card) },
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun BoardBadge(badge: PullRequestBoardBadge) {
    when (badge) {
        PullRequestBoardBadge.None -> {}
        PullRequestBoardBadge.Approved -> {
            DiffyTooltip(tooltip = { Text(text = DiffyBundle.message("board.badge.approved.tooltip")) }) {
                Badge(style = PullRequestBadgeStyles.approved()) {
                    Text(text = DiffyBundle.message("main.pullRequests.approved"))
                }
            }
        }
        PullRequestBoardBadge.Merged -> {
            Badge(style = PullRequestBadgeStyles.merged()) {
                Text(text = DiffyBundle.message("main.pullRequests.state.merged"))
            }
        }
        PullRequestBoardBadge.Declined -> {
            Badge(style = PullRequestBadgeStyles.declined()) {
                Text(text = DiffyBundle.message("main.pullRequests.state.declined"))
            }
        }
    }
}

@Composable
private fun UpdatedTime(row: com.github.fnunezkanut.bbcloud.ui.otherprojects.WorkspacePullRequestRow) {
    DiffyTooltip(
        tooltip = {
            Text(text = pullRequestAbsoluteDatesTooltip(summary = row.pullRequest.summary))
        }
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Icon(
                key = AllIconsKeys.Vcs.History,
                contentDescription = null,
                modifier = Modifier.size(12.dp)
            )
            Text(
                text = row.updatedRelative,
                color = JewelTheme.globalColors.text.info,
                fontSize = CARD_TOP_LINE_FONT_SIZE,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun CardTitle(card: PullRequestBoardCard, viewModel: PullRequestBoardViewModel, isGhost: Boolean) {
    val titleStyle = JewelTheme.defaultTextStyle.copy(
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp
    )
    if (isGhost) {
        Text(
            text = card.row.title,
            style = titleStyle,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth()
        )
        return
    }
    DiffyTooltip(tooltip = { Text(text = card.row.title) }) {
        Link(
            text = card.row.title,
            onClick = { viewModel.onOpenTitle(card = card) },
            modifier = Modifier.fillMaxWidth(),
            textStyle = titleStyle,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun CardBranches(row: com.github.fnunezkanut.bbcloud.ui.otherprojects.WorkspacePullRequestRow) {
    DiffyTooltip(tooltip = { Text(text = row.branches) }) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            BranchChip(text = row.sourceBranch, modifier = Modifier.weight(1f, fill = false))
            Text(text = BRANCH_ARROW, color = JewelTheme.globalColors.text.info, maxLines = 1)
            BranchChip(text = row.destinationBranch, modifier = Modifier.weight(1f, fill = false))
        }
    }
}

@Composable
private fun CardAuthorRow(row: WorkspacePullRequestRow, source: PullRequestBoardSource, avatarRevision: Int) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        val authorBitmap = remember(row.authorAvatarUrl, avatarRevision) {
            source.avatarIconFor(
                url = row.authorAvatarUrl,
                fallback = AuthorAvatarCache.PLACEHOLDER_ICON
            ).toComposeImageBitmap()
        }
        Image(
            bitmap = authorBitmap,
            contentDescription = "Author avatar",
            modifier = Modifier.size(22.dp).clip(CircleShape),
            filterQuality = FilterQuality.High
        )
        Text(
            text = row.authorDisplayName,
            color = JewelTheme.globalColors.text.info,
            fontSize = FOOTER_FONT_SIZE,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        UpdatedTime(row = row)
    }
}

@Composable
private fun CardMetaRow(row: WorkspacePullRequestRow, source: PullRequestBoardSource, avatarRevision: Int) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        CommentCount(row = row)
        Spacer(modifier = Modifier.weight(1f))
        if (!row.hasReviewerData) {
            DiffyTooltip(
                tooltip = { Text(text = DiffyBundle.message("board.card.reviewUnknown.tooltip")) }
            ) {
                Icon(
                    key = AllIconsKeys.General.Information,
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                    tint = JewelTheme.globalColors.text.info
                )
            }
        }
        ReviewerAvatarStack(
            stack = row.reviewerStack,
            avatarRevision = avatarRevision,
            avatarIconFor = source::avatarIconFor
        )
    }
}

@Composable
private fun CommentCount(row: com.github.fnunezkanut.bbcloud.ui.otherprojects.WorkspacePullRequestRow) {
    DiffyTooltip(
        tooltip = {
            Text(text = DiffyBundle.message("main.pullRequests.commentCount", row.commentCount))
        }
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Icon(
                key = AllIconsKeys.General.Balloon,
                contentDescription = "Comments",
                modifier = Modifier.size(14.dp)
            )
            Text(text = row.commentCount.toString(), fontSize = FOOTER_FONT_SIZE)
        }
    }
}

@Composable
private fun CardHoverActions(card: PullRequestBoardCard, viewModel: PullRequestBoardViewModel) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(color = JewelTheme.globalColors.borders.normal)
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            when (card.column) {
                PullRequestBoardColumn.Draft -> {
                    OutlinedButton(
                        onClick = {
                            viewModel.onMoveRequested(
                                card = card,
                                target = PullRequestBoardColumn.PendingReview
                            )
                        }
                    ) {
                        Text(text = DiffyBundle.message("main.branch.action.markReady"))
                    }
                }
                PullRequestBoardColumn.PendingReview,
                PullRequestBoardColumn.RequiresChanges -> {
                    OutlinedButton(
                        onClick = {
                            viewModel.onMoveRequested(
                                card = card,
                                target = PullRequestBoardColumn.Draft
                            )
                        }
                    ) {
                        Text(text = DiffyBundle.message("main.branch.action.markDraft"))
                    }
                }
                PullRequestBoardColumn.Resolved -> {}
            }
        }
    }
}

private const val DRAGGED_ORIGINAL_ALPHA = 0.4f
private const val GHOST_ALPHA = 0.9f
private const val HOVER_LIGHTEN_RATIO = 0.06f