@file:Suppress("ktlint:standard:function-naming")
@file:OptIn(
    org.jetbrains.jewel.foundation.ExperimentalJewelApi::class,
    androidx.compose.foundation.ExperimentalFoundationApi::class,
    kotlinx.coroutines.FlowPreview::class
)

package com.github.fnunezkanut.bbcloud.ui.main

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.bitbucket.CommentEmojiResolver
import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestReviewer
import com.github.fnunezkanut.bbcloud.bitbucket.ReviewerStatus
import com.github.fnunezkanut.bbcloud.settings.DiffySettings
import com.github.fnunezkanut.bbcloud.ui.components.DiffyOutlinedActionButton
import com.github.fnunezkanut.bbcloud.ui.components.DiffyPluginIcons
import com.github.fnunezkanut.bbcloud.ui.components.DiffyTooltip
import com.github.fnunezkanut.bbcloud.ui.otherprojects.toComposeImageBitmap
import com.intellij.ide.BrowserUtil
import com.intellij.openapi.diagnostic.logger
import kotlinx.coroutines.flow.debounce
import org.jetbrains.jewel.foundation.theme.JewelTheme
import org.jetbrains.jewel.ui.component.Checkbox
import org.jetbrains.jewel.ui.component.HorizontalSplitLayout
import org.jetbrains.jewel.ui.component.Icon
import org.jetbrains.jewel.ui.component.Link
import org.jetbrains.jewel.ui.component.SplitLayoutState
import org.jetbrains.jewel.ui.component.Text
import org.jetbrains.jewel.ui.component.TextArea
import org.jetbrains.jewel.ui.component.TextField
import org.jetbrains.jewel.ui.component.VerticallyScrollableContainer
import org.jetbrains.jewel.ui.component.rememberSplitLayoutState
import org.jetbrains.jewel.ui.icon.IconKey
import org.jetbrains.jewel.ui.icons.AllIconsKeys
import kotlin.math.abs

private val LOG = logger<PullRequestOverviewViewModel>()

private val CARD_GAP = 8.dp
private val TITLE_MIN_WIDTH = 200.dp
private val ACTIONS_ROW_GAP = 4.dp
private val LEFT_PANE_MIN_WIDTH = 320.dp
private val RIGHT_PANE_MIN_WIDTH = 240.dp
private const val SPLIT_PERSIST_DEBOUNCE_MILLIS = 400L

/** Divider changes smaller than this (about one pixel on a 1000 px page) are not written back to the settings. */
private const val SPLIT_PERSIST_TOLERANCE = 0.001f

/**
 * The pull-request page content: the description with the Activity timeline beneath it on the left, and four existing
 * cards on the right, in a draggable Jewel horizontal split whose position is persisted and defaults to 75/25. The
 * left column scrolls as one, so a long description and a long timeline do not fight over the height. The comment
 * composer sits at the top of the Activity card, under the description.
 */
@Composable
fun PullRequestOverviewScreen(
    viewModel: PullRequestOverviewViewModel,
    historyViewModel: PullRequestHistoryViewModel,
    conversationViewModel: PullRequestConversationViewModel
) {
    val state by viewModel.state
    val leftScrollState = rememberScrollState()
    val settings = remember { DiffySettings.getInstance() }
    val splitState = rememberSplitLayoutState(initialSplitFraction = settings.prPageSplitFraction)
    val sectionRequesters = remember { CheckSection.entries.associateWith { BringIntoViewRequester() } }
    PersistSplitFraction(splitState = splitState, settings = settings)
    SectionScrollEffect(target = state.scrollTarget, requesters = sectionRequesters, onConsumed = viewModel::onScrollTargetConsumed)
    HorizontalSplitLayout(
        modifier = Modifier.fillMaxSize(),
        state = splitState,
        firstPaneMinWidth = LEFT_PANE_MIN_WIDTH,
        secondPaneMinWidth = RIGHT_PANE_MIN_WIDTH,
        first = {
            VerticallyScrollableContainer(
                modifier = Modifier.fillMaxSize(),
                scrollState = leftScrollState
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(end = CARD_GAP / 2),
                    verticalArrangement = Arrangement.spacedBy(CARD_GAP)
                ) {
                    TitledCardBox(title = null) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            TitleWithActions(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 4.dp),
                                title = { Text(text = state.description.title, fontWeight = FontWeight.Bold) },
                                actions = { DescriptionActionButtons(state = state.description, viewModel = viewModel) }
                            )
                            DescriptionBody(viewModel = viewModel)
                        }
                    }
                    // The timeline renders its own bold "Activity" title, so the card carries no title of its own.
                    TitledCardBox {
                        PullRequestActivityFeedScreen(
                            historyViewModel = historyViewModel,
                            conversationViewModel = conversationViewModel
                        )
                    }
                }
            }
        },
        second = {
            VerticallyScrollableContainer(
                modifier = Modifier.fillMaxSize()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = CARD_GAP / 2),
                    verticalArrangement = Arrangement.spacedBy(CARD_GAP)
                ) {
                    if (state.tickets.rows.isNotEmpty()) {
                        TitledCardBox {
                            TicketsCard(viewModel = viewModel)
                        }
                    }
                    TitledCardBox(modifier = Modifier.bringIntoViewRequester(sectionRequesters.getValue(CheckSection.Builds))) {
                        BuildsCard(viewModel = viewModel)
                    }
                    TitledCardBox {
                        ChecksCard(viewModel = viewModel)
                    }
                    TitledCardBox(modifier = Modifier.bringIntoViewRequester(sectionRequesters.getValue(CheckSection.Reviewers))) {
                        ReviewersCard(viewModel = viewModel)
                    }
                    TitledCardBox(modifier = Modifier.bringIntoViewRequester(sectionRequesters.getValue(CheckSection.Tasks))) {
                        TasksCard(viewModel = viewModel)
                    }
                }
            }
        }
    )
    ActivityScrollEffect(conversationViewModel = conversationViewModel, scrollState = leftScrollState)
}

/** Scrolls the card a check row links to into view once its section is expanded, then reports the request as handled. */
@Composable
private fun SectionScrollEffect(target: CheckSection?, requesters: Map<CheckSection, BringIntoViewRequester>, onConsumed: () -> Unit) {
    if (target == null) {
        return
    }
    LaunchedEffect(target) {
        // Wait one frame so a section that was collapsed has its body laid out before the card is scrolled to.
        withFrameNanos { }
        requesters.getValue(target).bringIntoView()
        onConsumed()
    }
}

/**
 * Writes the divider position back to [DiffySettings] once the user stops dragging. The position is observed through
 * a debounce so the settings are not written on every drag frame. Changes within [SPLIT_PERSIST_TOLERANCE] of the
 * stored value are skipped, because the layout rounds the divider to whole pixels and the first layout pass after
 * opening the tab would otherwise write a value that differs only by rounding.
 */
@Composable
private fun PersistSplitFraction(splitState: SplitLayoutState, settings: DiffySettings) {
    LaunchedEffect(splitState) {
        snapshotFlow { splitState.dividerPosition }
            .debounce(SPLIT_PERSIST_DEBOUNCE_MILLIS)
            .collect { fraction ->
                if (abs(fraction - settings.prPageSplitFraction) < SPLIT_PERSIST_TOLERANCE) {
                    return@collect
                }
                settings.prPageSplitFraction = fraction
                LOG.debug("Persisted pull request page split fraction: $fraction")
            }
    }
}

/**
 * Brings the top of the page (description, composer and newest activity) back into view when the view model asks for
 * it. A forced request always scrolls; otherwise the page only scrolls when the reader is still near the top.
 */
@Composable
internal fun ActivityScrollEffect(conversationViewModel: PullRequestConversationViewModel, scrollState: ScrollState) {
    val state by conversationViewModel.state
    val scrollRequest = state.scrollRequest ?: return
    LaunchedEffect(scrollRequest.id) {
        if (scrollRequest.force || ConversationThreadRules.shouldSnapToTop(offsetPx = scrollState.value)) {
            scrollState.scrollTo(0)
        }
    }
}

@Composable
private fun DescriptionActionButtons(state: DescriptionSectionState, viewModel: PullRequestOverviewViewModel) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(CARD_GAP),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (state.isReviewWithAiVisible && !state.isEditing) {
            ReviewWithAiButton(onClick = viewModel::onReviewWithAi)
        }
        if (state.isExplainWithAiVisible && !state.isEditing) {
            ExplainWithAiButton(onClick = viewModel::onExplainWithAi)
        }
        if (state.isEditable && !state.isEditing) {
            EditDescriptionButton(onClick = viewModel::onEditDescription)
        }
    }
}

/**
 * Puts [title] and [actions] on one row when the title keeps at least [TITLE_MIN_WIDTH]; otherwise puts [actions] on a
 * second row under the title, aligned to the end.
 */
@Composable
private fun TitleWithActions(title: @Composable () -> Unit, actions: @Composable () -> Unit, modifier: Modifier = Modifier) {
    Layout(
        contents = listOf(title, actions),
        modifier = modifier
    ) { (titleMeasurables, actionsMeasurables), constraints ->
        val gap = CARD_GAP.roundToPx()
        val rowGap = ACTIONS_ROW_GAP.roundToPx()
        val looseConstraints = constraints.copy(minWidth = 0, minHeight = 0)
        val actionsPlaceable = actionsMeasurables.map { measurable -> measurable.measure(looseConstraints) }
        val actionsWidth = actionsPlaceable.maxOfOrNull { placeable -> placeable.width } ?: 0
        val actionsHeight = actionsPlaceable.maxOfOrNull { placeable -> placeable.height } ?: 0
        val sideBySideTitleWidth = constraints.maxWidth - actionsWidth - gap
        val isSideBySide = actionsWidth == 0 || sideBySideTitleWidth >= TITLE_MIN_WIDTH.roundToPx()
        val titleMaxWidth = if (isSideBySide) {
            if (actionsWidth == 0) constraints.maxWidth else sideBySideTitleWidth
        } else {
            constraints.maxWidth
        }
        val titlePlaceable = titleMeasurables.map { measurable ->
            measurable.measure(looseConstraints.copy(maxWidth = titleMaxWidth))
        }
        val titleHeight = titlePlaceable.maxOfOrNull { placeable -> placeable.height } ?: 0
        val width = constraints.maxWidth
        if (isSideBySide) {
            val height = maxOf(titleHeight, actionsHeight)
            layout(width = width, height = height) {
                titlePlaceable.forEach { placeable -> placeable.placeRelative(x = 0, y = (height - placeable.height) / 2) }
                actionsPlaceable.forEach { placeable ->
                    placeable.placeRelative(x = width - placeable.width, y = (height - placeable.height) / 2)
                }
            }
        } else {
            val height = titleHeight + rowGap + actionsHeight
            layout(width = width, height = height) {
                titlePlaceable.forEach { placeable -> placeable.placeRelative(x = 0, y = 0) }
                actionsPlaceable.forEach { placeable ->
                    placeable.placeRelative(x = width - placeable.width, y = titleHeight + rowGap)
                }
            }
        }
    }
}

@Composable
private fun ReviewWithAiButton(onClick: () -> Unit) {
    val label = DiffyBundle.message("main.branch.overview.description.reviewWithAi")
    val tooltip = DiffyBundle.message("main.branch.overview.description.reviewWithAi.tooltip")
    DiffyTooltip(tooltip = { Text(text = tooltip) }) {
        DiffyOutlinedActionButton(
            text = label,
            icon = DiffyPluginIcons.aiSparkle,
            outlineColor = ActionButtonOutlines.purple(),
            enabled = true,
            onClick = onClick
        )
    }
}

@Composable
private fun ExplainWithAiButton(onClick: () -> Unit) {
    val label = DiffyBundle.message("main.branch.overview.description.explainWithAi")
    val tooltip = DiffyBundle.message("main.branch.overview.description.explainWithAi.tooltip")
    DiffyTooltip(tooltip = { Text(text = tooltip) }) {
        DiffyOutlinedActionButton(
            text = label,
            icon = DiffyPluginIcons.aiSparkle,
            outlineColor = ActionButtonOutlines.green(),
            enabled = true,
            onClick = onClick
        )
    }
}

@Composable
private fun EditDescriptionButton(onClick: () -> Unit) {
    val label = DiffyBundle.message("main.branch.overview.description.edit")
    DiffyTooltip(tooltip = { Text(text = label) }) {
        DiffyOutlinedActionButton(
            text = label,
            icon = AllIconsKeys.Actions.Edit,
            outlineColor = ActionButtonOutlines.blue(),
            enabled = true,
            onClick = onClick
        )
    }
}

@Composable
private fun DescriptionBody(viewModel: PullRequestOverviewViewModel) {
    val state by viewModel.state
    if (!state.description.isEditing) {
        val markdown = state.description.markdown
        if (markdown.isNullOrBlank()) {
            state.description.emptyMessage?.let { message -> MessageText(text = message) }
        } else {
            // The left column of the pull-request page scrolls, so the description sizes to its content here.
            MarkdownDescription(markdown = markdown)
        }
        return
    }

    val input = remember(state.description.rawMarkdown, state.description.isEditing) { viewModel.descriptionInput() }
    val composerViewModel = remember(input) { CommentComposerViewModel(input = input, startsExpanded = true) }
    CommentComposerScreen(
        viewModel = composerViewModel,
        avatarIcon = viewModel.avatarIconFor(null),
        showsCollapsedField = false,
        showsDottedBorder = true,
        onCollapsed = viewModel::onCancelDescriptionEdit
    )
}

/**
 * The shared collapsible section chrome: a clickable chevron + title header with an optional status icon,
 * over the expandable body. Mirrors the old Swing CollapsibleSidebarSection.
 */
@Composable
private fun CollapsibleSection(
    title: String,
    isExpanded: Boolean,
    onToggle: () -> Unit,
    titleIcon: IconKey? = null,
    isTitleBold: Boolean = true,
    statusIcon: SectionStatusIcon = SectionStatusIcon.None,
    statusTooltip: String? = null,
    leading: (@Composable () -> Unit)? = null,
    titleSuffix: String? = null,
    body: @Composable () -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                key = if (isExpanded) AllIconsKeys.General.ChevronDown else AllIconsKeys.General.ChevronRight,
                contentDescription = if (isExpanded) "Collapse" else "Expand",
                modifier = Modifier.clickable(onClick = onToggle).pointerHoverIcon(PointerIcon.Hand)
            )
            leading?.invoke()
            titleIcon?.let { key ->
                Icon(key = key, contentDescription = null)
            }
            Text(
                text = htmlToPlain(title),
                modifier = Modifier
                    .weight(1f)
                    .clickable(onClick = onToggle)
                    .pointerHoverIcon(PointerIcon.Hand),
                fontWeight = if (isTitleBold) FontWeight.Bold else null,
                overflow = TextOverflow.Ellipsis,
                maxLines = 1
            )
            titleSuffix?.let { suffix -> MessageText(text = suffix) }
            SectionStatus(statusIcon = statusIcon, tooltip = statusTooltip)
        }
        if (isExpanded) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(start = 20.dp, top = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                body()
            }
        }
    }
}

@Composable
private fun SectionStatus(statusIcon: SectionStatusIcon, tooltip: String?) {
    val key = when (statusIcon) {
        SectionStatusIcon.None -> return
        SectionStatusIcon.Loading -> AllIconsKeys.Process.Step_1
        SectionStatusIcon.Error -> AllIconsKeys.General.Error
        SectionStatusIcon.Success -> AllIconsKeys.Status.Success
        SectionStatusIcon.NoVote -> AllIconsKeys.RunConfigurations.TestNotRan
    }
    if (tooltip != null) {
        DiffyTooltip(tooltip = { Text(text = tooltip) }) {
            Icon(key = key, contentDescription = tooltip)
        }
    } else {
        Icon(key = key, contentDescription = null)
    }
}

/** An inline icon-and-text link rendered as a clickable Row, since Jewel's Link has no icon slot. */
@Composable
private fun IconLink(text: String, icon: IconKey, enabled: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Icon(key = icon, contentDescription = null)
        Link(text = text, onClick = onClick, enabled = enabled)
    }
}

/** A standalone clickable icon used for remove/delete affordances (Jewel has no inline icon button). */
@Composable
private fun ClickableIcon(icon: IconKey, description: String, enabled: Boolean, onClick: () -> Unit) {
    val modifier = if (enabled) {
        Modifier.clickable(onClick = onClick).pointerHoverIcon(PointerIcon.Hand)
    } else {
        Modifier
    }
    Icon(key = icon, contentDescription = description, modifier = modifier)
}

@Composable
private fun MessageText(text: String) {
    Text(text = text, color = JewelTheme.globalColors.text.info)
}

// region Tickets

@Composable
private fun TicketsCard(viewModel: PullRequestOverviewViewModel) {
    val state by viewModel.state
    val tickets = state.tickets
    CollapsibleSection(
        title = tickets.title,
        isExpanded = tickets.isExpanded,
        onToggle = viewModel::onToggleTickets
    ) {
        tickets.rows.forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Top) {
                Text(text = "\u2022")
                Text(
                    text = row.id,
                    color = ActionButtonOutlines.green(),
                    textDecoration = TextDecoration.Underline,
                    modifier = Modifier
                        .clickable {
                            viewModel.onTicketOpened(row.id)
                            BrowserUtil.browse(row.url)
                        }
                        .pointerHoverIcon(PointerIcon.Hand)
                )
            }
        }
    }
}

// endregion

// region Builds

@Composable
private fun BuildsCard(viewModel: PullRequestOverviewViewModel) {
    val state by viewModel.state
    val builds = state.builds
    CollapsibleSection(
        title = builds.title,
        isExpanded = builds.isExpanded,
        onToggle = viewModel::onToggleBuilds
    ) {
        builds.message?.let { MessageText(text = it) }
        builds.rows.forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Top) {
                Icon(key = buildStateIconKey(row.state), contentDescription = null)
                Column {
                    Link(
                        text = row.name,
                        onClick = {
                            viewModel.onBuildOpened(row.key)
                            BrowserUtil.browse(row.url)
                        }
                    )
                    row.details?.let { MessageText(text = it) }
                }
            }
        }
    }
}

// endregion

// endregion
// region Checks

@Composable
private fun ChecksCard(viewModel: PullRequestOverviewViewModel) {
    val state by viewModel.state
    val checks = state.checks
    CollapsibleSection(
        title = checks.title,
        isExpanded = checks.isExpanded,
        onToggle = viewModel::onToggleChecks,
        titleIcon = AllIconsKeys.Actions.ListChanges,
        isTitleBold = false,
        statusIcon = checks.statusIcon,
        statusTooltip = checks.statusTooltip,
        titleSuffix = if (checks.isStale) DiffyBundle.message("main.branch.checks.stale") else null
    ) {
        checks.message?.let { MessageText(text = it) }
        if (checks.isRetryVisible) {
            RetryLink(tooltip = checks.retryTooltip, onClick = viewModel::onRetryChecks)
        }
        checks.rows.forEach { row ->
            CheckRow(row = row, viewModel = viewModel)
        }
    }
}

@Composable
private fun RetryLink(tooltip: String?, onClick: () -> Unit) {
    val link = @Composable { Link(text = DiffyBundle.message("main.branch.checks.retry"), onClick = onClick) }
    if (tooltip == null) {
        link()
    } else {
        DiffyTooltip(tooltip = { Text(text = tooltip) }) { link() }
    }
}

@Composable
private fun CheckRow(row: CheckRowState, viewModel: PullRequestOverviewViewModel) {
    DiffyTooltip(tooltip = { Text(text = row.tooltip) }) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Top) {
            Icon(key = checkStatusIconKey(row.iconKind), contentDescription = null)
            Column {
                val label = htmlToPlain(row.labelHtml)
                if (row.isMuted) {
                    MessageText(text = label)
                } else {
                    Text(text = label)
                }
                row.secondaryText?.let { text -> MessageText(text = htmlToPlain(text)) }
                if (row.actions.isNotEmpty()) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        row.actions.forEach { action ->
                            CheckActionLink(action = action, viewModel = viewModel)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CheckActionLink(action: CheckRowAction, viewModel: PullRequestOverviewViewModel) {
    val text = DiffyBundle.message(checkActionLabelKey(action))
    val onClick: () -> Unit = {
        viewModel.onCheckActionClicked(action)
        when (action) {
            is CheckRowAction.OpenConflictsInBrowser -> BrowserUtil.browse(action.url)
            is CheckRowAction.OpenInBitbucket -> BrowserUtil.browse(action.url)
            CheckRowAction.RebaseWithAi, is CheckRowAction.ScrollToSection -> Unit
        }
    }
    val icon = checkActionIconKey(action)
    if (icon == null) {
        Link(text = text, onClick = onClick)
    } else {
        IconLink(text = text, icon = icon, enabled = true, onClick = onClick)
    }
}

/** The icon drawn in front of a Checks card action link; only AI actions have one. */
internal fun checkActionIconKey(action: CheckRowAction): IconKey? {
    return when (action) {
        CheckRowAction.RebaseWithAi -> DiffyPluginIcons.aiSparkle
        is CheckRowAction.OpenConflictsInBrowser -> null
        is CheckRowAction.OpenInBitbucket -> null
        is CheckRowAction.ScrollToSection -> null
    }
}

private fun checkActionLabelKey(action: CheckRowAction): String {
    return when (action) {
        CheckRowAction.RebaseWithAi -> "main.branch.checks.action.rebaseWithAi"
        is CheckRowAction.OpenConflictsInBrowser -> "main.branch.checks.action.openConflicts"
        is CheckRowAction.OpenInBitbucket -> "main.branch.checks.action.openInBitbucket"
        is CheckRowAction.ScrollToSection -> "main.branch.checks.action.show"
    }
}

private fun checkStatusIconKey(kind: CheckRowIcon): IconKey {
    return when (kind) {
        CheckRowIcon.Passed -> AllIconsKeys.RunConfigurations.TestPassed
        CheckRowIcon.Blocking -> AllIconsKeys.RunConfigurations.TestFailed
        CheckRowIcon.Warning -> AllIconsKeys.General.BalloonWarning
        CheckRowIcon.Pending -> AllIconsKeys.Process.Step_1
        CheckRowIcon.Neutral -> AllIconsKeys.RunConfigurations.TestIgnored
    }
}

// endregion

// region Reviewers

@Composable
private fun ReviewersCard(viewModel: PullRequestOverviewViewModel) {
    val state by viewModel.state
    val reviewers = state.reviewers
    var addReviewerBounds by remember { mutableStateOf<Rect?>(null) }
    val density = LocalDensity.current
    CollapsibleSection(
        title = reviewers.title,
        isExpanded = reviewers.isExpanded,
        onToggle = viewModel::onToggleReviewers,
        titleIcon = AllIconsKeys.General.User,
        isTitleBold = false,
        statusIcon = reviewers.statusIcon,
        statusTooltip = reviewers.statusTooltip
    ) {
        reviewers.emptyMessage?.let { MessageText(text = it) }
        reviewers.reviewers.forEach { reviewer ->
            ReviewerRow(
                reviewer = reviewer,
                isEditable = reviewers.isEditable,
                isUpdating = reviewers.isUpdating,
                avatarRevision = state.avatarRevision,
                viewModel = viewModel
            )
        }
        if (reviewers.isEditable) {
            IconLink(
                text = DiffyBundle.message("main.branch.reviewers.add"),
                icon = AllIconsKeys.General.Add,
                enabled = !reviewers.isUpdating,
                onClick = {
                    viewModel.onAddReviewer(
                        anchor = addReviewerBounds?.let { bounds ->
                            reviewerSearchAnchor(boundsInRoot = bounds, density = density.density)
                        }
                    )
                },
                modifier = Modifier.onGloballyPositioned { coordinates -> addReviewerBounds = coordinates.boundsInRoot() }
            )
        }
    }
}

@Composable
private fun ReviewerRow(reviewer: PullRequestReviewer, isEditable: Boolean, isUpdating: Boolean, avatarRevision: Int, viewModel: PullRequestOverviewViewModel) {
    val bitmap = remember(reviewer.avatarUrl, avatarRevision) {
        viewModel.avatarIconFor(reviewer.avatarUrl).toComposeImageBitmap()
    }
    // Reuses the shared reviewer row so the page output stays pixel-identical to the new pull request form: the
    // status tooltip and icon slot, then the 20dp avatar, the name, and the remove affordance.
    ReviewerIdentityRow(
        displayName = reviewer.displayName,
        avatar = bitmap,
        statusIcon = {
            DiffyTooltip(tooltip = { Text(text = reviewerStatusTooltip(reviewer.status)) }) {
                Icon(key = reviewerStatusIconKey(reviewer.status), contentDescription = null)
            }
        },
        isRemovable = isEditable,
        isRemoveEnabled = !isUpdating,
        onRemove = { viewModel.onRemoveReviewer(reviewer) }
    )
}

private fun reviewerStatusIconKey(status: ReviewerStatus): IconKey {
    return when (status) {
        ReviewerStatus.Approved -> AllIconsKeys.RunConfigurations.TestPassed
        ReviewerStatus.ChangesRequested -> AllIconsKeys.General.BalloonWarning
        ReviewerStatus.None -> AllIconsKeys.RunConfigurations.TestNotRan
    }
}

internal fun reviewerStatusTooltip(status: ReviewerStatus): String {
    return when (status) {
        ReviewerStatus.Approved -> DiffyBundle.message("main.branch.reviewers.status.approved")
        ReviewerStatus.ChangesRequested -> DiffyBundle.message("main.branch.reviewers.status.changesRequested")
        ReviewerStatus.None -> DiffyBundle.message("main.branch.reviewers.status.none")
    }
}

// endregion

// region Tasks

@Composable
private fun TasksCard(viewModel: PullRequestOverviewViewModel) {
    val state by viewModel.state
    val tasks = state.tasks
    CollapsibleSection(
        title = tasks.title,
        isExpanded = tasks.isExpanded,
        onToggle = viewModel::onToggleTasks,
        isTitleBold = false,
        statusIcon = if (tasks.isUpdating) SectionStatusIcon.Loading else SectionStatusIcon.None,
        leading = if (tasks.headerCheckboxVisible) {
            {
                DiffyTooltip(tooltip = { Text(text = tasks.headerCheckboxTooltip) }) {
                    Checkbox(
                        checked = tasks.headerCheckboxSelected,
                        onCheckedChange = { viewModel.onHeaderCheckboxClicked() },
                        enabled = tasks.headerCheckboxEnabled
                    )
                }
            }
        } else {
            null
        }
    ) {
        when {
            tasks.isError -> MessageText(text = DiffyBundle.message("main.branch.tasks.error"))
            tasks.mode == TasksMode.Editing -> TasksEditContent(tasks = tasks, viewModel = viewModel)
            else -> TasksViewContent(tasks = tasks, viewModel = viewModel)
        }
    }
}

@Composable
private fun TasksViewContent(tasks: TasksSectionState, viewModel: PullRequestOverviewViewModel) {
    tasks.emptyMessage?.let { MessageText(text = it) }
    tasks.viewRows.forEach { row ->
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Checkbox(
                checked = row.resolved,
                onCheckedChange = { resolved -> viewModel.onTaskResolvedChanged(row.id, resolved) },
                enabled = row.enabled
            )
            Box(modifier = Modifier.weight(1f, fill = false)) {
                SelectableText(text = remember(row.content) { CommentEmojiResolver.resolveEmoji(body = row.content) })
            }
            if (row.commentId != null) {
                Link(
                    text = DiffyBundle.message("main.branch.tasks.showComment"),
                    onClick = { viewModel.onShowTaskComment(row.id) }
                )
            }
        }
    }
    if (!tasks.isEditable) {
        return
    }
    if (tasks.mode == TasksMode.Creating) {
        CreateTaskField(tasks = tasks, viewModel = viewModel)
    } else {
        IconLink(
            text = DiffyBundle.message("main.branch.tasks.create"),
            icon = AllIconsKeys.General.Add,
            enabled = !tasks.isUpdating,
            onClick = viewModel::onStartCreating
        )
    }
    if (tasks.viewRows.isNotEmpty() && tasks.mode == TasksMode.View) {
        Link(
            text = DiffyBundle.message("main.branch.tasks.edit"),
            onClick = viewModel::onStartEditing,
            enabled = !tasks.isUpdating
        )
    }
}

@Composable
private fun CreateTaskField(tasks: TasksSectionState, viewModel: PullRequestOverviewViewModel) {
    var fieldValue by remember { mutableStateOf(TextFieldValue(tasks.createFieldText)) }
    // Resync when the view model clears the field (after submit or cancel) without fighting local edits.
    LaunchedEffect(tasks.createFieldText) {
        if (tasks.createFieldText != fieldValue.text) {
            fieldValue = TextFieldValue(tasks.createFieldText)
        }
    }
    TextField(
        value = fieldValue,
        onValueChange = { value ->
            fieldValue = value
            viewModel.onCreateFieldChanged(value.text)
        },
        modifier = Modifier.fillMaxWidth(),
        enabled = !tasks.isUpdating,
        placeholder = { Text(text = tasks.createPlaceholder) },
        keyboardOptions = KeyboardOptions.Default
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Link(
            text = DiffyBundle.message("main.branch.tasks.save"),
            onClick = viewModel::onSubmitCreate,
            enabled = !tasks.isUpdating && fieldValue.text.isNotBlank()
        )
        Link(
            text = DiffyBundle.message("main.branch.tasks.cancel"),
            onClick = viewModel::onStopCreating,
            enabled = !tasks.isUpdating
        )
    }
}

@Composable
private fun TasksEditContent(tasks: TasksSectionState, viewModel: PullRequestOverviewViewModel) {
    tasks.editRows.forEach { row ->
        TaskEditRowView(row = row, isUpdating = tasks.isUpdating, viewModel = viewModel)
    }
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Link(
            text = DiffyBundle.message("main.branch.tasks.cancel"),
            onClick = viewModel::onStopEditing,
            enabled = !tasks.isUpdating
        )
        Spacer(modifier = Modifier.weight(1f))
        Link(
            text = DiffyBundle.message("main.branch.tasks.save"),
            onClick = viewModel::onSubmitEdits,
            enabled = tasks.saveEnabled
        )
    }
}

@Composable
private fun TaskEditRowView(row: TaskEditRow, isUpdating: Boolean, viewModel: PullRequestOverviewViewModel) {
    var fieldValue by remember(row.id) { mutableStateOf(TextFieldValue(row.content)) }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.Top
    ) {
        Checkbox(checked = row.resolved, onCheckedChange = {}, enabled = false)
        TextArea(
            value = fieldValue,
            onValueChange = { value ->
                fieldValue = value
                viewModel.onEditRowChanged(row.id, value.text)
            },
            modifier = Modifier.weight(1f),
            enabled = row.enabled
        )
        DiffyTooltip(tooltip = { Text(text = DiffyBundle.message("main.branch.tasks.delete")) }) {
            ClickableIcon(
                icon = AllIconsKeys.Actions.Close,
                description = "Delete task",
                enabled = !isUpdating,
                onClick = { viewModel.onDeleteEditRow(row.id) }
            )
        }
    }
}

// endregion

/**
 * The section titles reuse the Swing bundle keys that embed `<b>` tags (for example
 * `main.branch.checks.summary`). Jewel's [Text] renders plain strings, so the inline markup is stripped here.
 */
private fun htmlToPlain(text: String): String {
    return com.intellij.openapi.util.text.StringUtil.stripHtml(text, " ").trim()
}