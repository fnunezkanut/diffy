@file:Suppress("ktlint:standard:function-naming")
@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.github.fnunezkanut.bbcloud.ui.gitview

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.git.view.GitRefEntry
import com.github.fnunezkanut.bbcloud.ui.components.DiffyTooltip
import com.github.fnunezkanut.bbcloud.ui.components.contextHelpForeground
import com.github.fnunezkanut.bbcloud.ui.components.panelBackground
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.util.ui.JBUI
import org.jetbrains.jewel.bridge.compose
import org.jetbrains.jewel.bridge.retrieveColor
import org.jetbrains.jewel.ui.component.Checkbox
import org.jetbrains.jewel.ui.component.CheckboxRow
import org.jetbrains.jewel.ui.component.ListComboBox
import org.jetbrains.jewel.ui.component.Text
import org.jetbrains.jewel.ui.component.TriStateCheckboxRow
import java.awt.Dimension
import javax.swing.Action
import javax.swing.JComponent

/** The per-opening choices of the native Push dialog. Nothing is persisted between openings. */
private data class PushDialogState(val plan: PushPlan, val selected: Set<String>, val tracked: Set<String>, val showAll: Boolean, val pushAllTags: Boolean)

/**
 * Native Visual Git push dialog: one remote, the branches to push, optional upstream tracking and all tags. The rules
 * live in [GitViewPush.kt]; this class only holds the Compose state and returns a [GitViewPushRequest].
 */
internal class GitViewPushDialog(
    project: Project,
    private val refs: List<GitRefEntry>,
    private val remoteNames: List<String>,
    private val remoteUrls: Map<String, String>,
    initialPlan: PushPlan
) : DialogWrapper(project) {
    private val dialogState = mutableStateOf(defaultsFor(plan = initialPlan, showAll = false, pushAllTags = false))
    private val focusedIndex = mutableIntStateOf(0)
    private var centerPanel: JComponent? = null

    init {
        title = DiffyBundle.message("gitView.push.dialog.title")
        init()
        isOKActionEnabled = dialogState.value.selected.isNotEmpty() || dialogState.value.pushAllTags
    }

    override fun createCenterPanel(): JComponent {
        val host = compose {
            PushDialogContent(
                state = dialogState.value,
                focusedIndex = focusedIndex.intValue,
                remoteNames = remoteNames,
                remoteUrls = remoteUrls,
                onRemoteSelected = ::changeRemote,
                onRowToggle = ::toggleRow,
                onTrackToggle = ::toggleTracking,
                onSelectAll = ::toggleSelectAllRows,
                onShowAllChange = ::changeShowAll,
                onPushAllTagsChange = ::changePushAllTags,
                onFocusedIndexChange = { index -> focusedIndex.intValue = index }
            )
        }
        host.preferredSize = Dimension(JBUI.scale(PREFERRED_WIDTH), JBUI.scale(PREFERRED_HEIGHT))
        centerPanel = host
        return host
    }

    override fun getPreferredFocusedComponent(): JComponent? {
        return centerPanel
    }

    override fun createActions(): Array<Action> {
        return arrayOf(okAction, cancelAction)
    }

    override fun doOKAction() {
        val state = dialogState.value
        if (state.selected.isEmpty() && !state.pushAllTags) {
            return
        }
        super.doOKAction()
    }

    /** The confirmed choices to run, or null when the user cancelled. */
    fun showAndGetRequest(): GitViewPushRequest? {
        if (!showAndGet()) {
            LOG.info("User cancelled the Push dialog in the Visual Git")
            return null
        }
        val state = dialogState.value
        val request = buildPushRequest(
            remote = state.plan.remote,
            rows = state.plan.rows,
            selectedLocalBranches = state.selected,
            trackedLocalBranches = state.tracked,
            pushAllTags = state.pushAllTags
        )
        LOG.info(
            "User confirmed the Push dialog in the Visual Git: remote=${request.remote}, " +
                "branches=${request.branches.size}, tracked=${request.branches.count { branch -> branch.setUpstream }}, " +
                "tags=${request.pushAllTags}"
        )
        return request
    }

    private fun defaultsFor(plan: PushPlan, showAll: Boolean, pushAllTags: Boolean): PushDialogState {
        return PushDialogState(
            plan = plan,
            selected = plan.rows.filter { row -> row.selectedByDefault }.map { row -> row.localBranch }.toSet(),
            tracked = plan.rows
                .filter { row -> row.trackByDefault && !row.tracksRemote }
                .map { row -> row.localBranch }
                .toSet(),
            showAll = showAll,
            pushAllTags = pushAllTags
        )
    }

    private fun updateState(update: (PushDialogState) -> PushDialogState) {
        val next = update(dialogState.value)
        dialogState.value = next
        isOKActionEnabled = next.selected.isNotEmpty() || next.pushAllTags
    }

    private fun changeRemote(remote: String) {
        val current = dialogState.value
        if (remote == current.plan.remote) {
            return
        }
        val plan = pushPlan(refs = refs, remoteNames = remoteNames, remote = remote) ?: return
        LOG.info("User changed the remote in the Visual Git Push dialog: remote=$remote")
        updateState { state -> defaultsFor(plan = plan, showAll = state.showAll, pushAllTags = state.pushAllTags) }
        focusedIndex.intValue = 0
    }

    private fun toggleRow(localBranch: String) {
        val selected = dialogState.value.selected
        val selecting = localBranch !in selected
        LOG.info("User toggled a branch in the Visual Git Push dialog: selected=$selecting")
        updateState { state ->
            state.copy(selected = if (selecting) state.selected + localBranch else state.selected - localBranch)
        }
    }

    private fun toggleTracking(localBranch: String) {
        val state = dialogState.value
        if (localBranch !in state.selected) {
            return
        }
        val tracking = localBranch !in state.tracked
        LOG.info("User toggled tracking in the Visual Git Push dialog: tracked=$tracking")
        updateState { current ->
            current.copy(tracked = if (tracking) current.tracked + localBranch else current.tracked - localBranch)
        }
    }

    private fun toggleSelectAllRows() {
        val state = dialogState.value
        val visible = visibleRows(rows = state.plan.rows, showAll = state.showAll)
        val selected = toggleSelectAll(rows = visible, selected = state.selected)
        LOG.info("User toggled Select All in the Visual Git Push dialog: selected=${selected.size}")
        updateState { current -> current.copy(selected = selected) }
    }

    private fun changeShowAll(showAll: Boolean) {
        LOG.info("User toggled Show all branches in the Visual Git Push dialog: enabled=$showAll")
        updateState { current ->
            if (showAll) {
                current.copy(showAll = true)
            } else {
                val visible = visibleRows(rows = current.plan.rows, showAll = false)
                val (selected, tracked) = pruneHidden(
                    visible = visible,
                    selected = current.selected,
                    tracked = current.tracked
                )
                current.copy(showAll = false, selected = selected, tracked = tracked)
            }
        }
        val size = visibleRows(rows = dialogState.value.plan.rows, showAll = showAll).size
        focusedIndex.intValue = moveFocus(index = focusedIndex.intValue, delta = 0, size = size)
    }

    private fun changePushAllTags(pushAllTags: Boolean) {
        LOG.info("User toggled Push all tags in the Visual Git Push dialog: enabled=$pushAllTags")
        updateState { state -> state.copy(pushAllTags = pushAllTags) }
    }

    companion object {
        private val LOG = logger<GitViewPushDialog>()
        private const val PREFERRED_WIDTH = 640
        private const val PREFERRED_HEIGHT = 420
    }
}

@Composable
private fun PushDialogContent(
    state: PushDialogState,
    focusedIndex: Int,
    remoteNames: List<String>,
    remoteUrls: Map<String, String>,
    onRemoteSelected: (String) -> Unit,
    onRowToggle: (String) -> Unit,
    onTrackToggle: (String) -> Unit,
    onSelectAll: () -> Unit,
    onShowAllChange: (Boolean) -> Unit,
    onPushAllTagsChange: (Boolean) -> Unit,
    onFocusedIndexChange: (Int) -> Unit
) {
    val visible = visibleRows(rows = state.plan.rows, showAll = state.showAll)
    val listState = rememberLazyListState()
    val focusRequester = remember { FocusRequester() }
    val selectedBackground = retrieveColor(key = "List.selectionBackground", default = panelBackground())
    val rowBackground = panelBackground()
    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
    }
    LaunchedEffect(focusedIndex, visible.size) {
        if (visible.isNotEmpty()) {
            listState.animateScrollToItem(index = focusedIndex.coerceIn(0, visible.lastIndex))
        }
    }
    Column(
        modifier = Modifier.fillMaxWidth().padding(all = 12.dp),
        verticalArrangement = Arrangement.spacedBy(space = 8.dp)
    ) {
        Text(text = DiffyBundle.message("gitView.push.dialog.repository"))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(space = 8.dp)
        ) {
            if (remoteNames.size > 1) {
                ListComboBox(
                    items = remoteNames,
                    selectedIndex = remoteNames.indexOf(state.plan.remote).coerceAtLeast(0),
                    onSelectedItemChange = { index -> remoteNames.getOrNull(index)?.let(onRemoteSelected) },
                    modifier = Modifier.width(width = 180.dp).height(height = 28.dp)
                )
            } else {
                Text(text = state.plan.remote, fontWeight = FontWeight.Bold)
            }
            val url = remoteUrls[state.plan.remote]
            if (url != null) {
                Text(
                    text = url,
                    color = contextHelpForeground(),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(weight = 1f)
                )
            }
        }
        Text(text = DiffyBundle.message("gitView.push.dialog.branches"), fontWeight = FontWeight.Bold)
        BranchHeaderRow()
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = LIST_MAX_HEIGHT)
                .focusRequester(focusRequester)
                .focusable()
                .onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (event.key) {
                        Key.DirectionDown -> {
                            onFocusedIndexChange(moveFocus(index = focusedIndex, delta = 1, size = visible.size))
                            true
                        }
                        Key.DirectionUp -> {
                            onFocusedIndexChange(moveFocus(index = focusedIndex, delta = -1, size = visible.size))
                            true
                        }
                        Key.Spacebar -> {
                            visible.getOrNull(focusedIndex)?.let { row -> onRowToggle(row.localBranch) }
                            true
                        }
                        else -> {
                            false
                        }
                    }
                }
        ) {
            itemsIndexed(items = visible, key = { _, row -> row.localBranch }) { index, row ->
                BranchRow(
                    row = row,
                    remote = state.plan.remote,
                    selected = row.localBranch in state.selected,
                    tracked = row.localBranch in state.tracked,
                    background = if (index == focusedIndex) selectedBackground else rowBackground,
                    onRowToggle = {
                        onFocusedIndexChange(index)
                        onRowToggle(row.localBranch)
                    },
                    onTrackToggle = { onTrackToggle(row.localBranch) }
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(space = 12.dp)
        ) {
            TriStateCheckboxRow(
                text = DiffyBundle.message("gitView.push.dialog.selectAll"),
                state = selectAllState(rows = visible, selected = state.selected).toToggleableState(),
                onClick = onSelectAll,
                enabled = visible.isNotEmpty()
            )
            if (state.plan.rows.any { row -> !row.isCandidate }) {
                CheckboxRow(
                    text = DiffyBundle.message("gitView.push.dialog.showAll"),
                    checked = state.showAll,
                    onCheckedChange = onShowAllChange
                )
            }
            DiffyTooltip(tooltip = { Text(text = DiffyBundle.message("gitView.push.dialog.pushAllTags.tooltip")) }) {
                CheckboxRow(
                    text = DiffyBundle.message("gitView.push.dialog.pushAllTags"),
                    checked = state.pushAllTags,
                    onCheckedChange = onPushAllTagsChange
                )
            }
        }
    }
}

@Composable
private fun BranchHeaderRow() {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(space = 8.dp)
    ) {
        Spacer(modifier = Modifier.width(width = CHECKBOX_COLUMN_WIDTH))
        Text(
            text = DiffyBundle.message("gitView.push.dialog.localBranch"),
            fontWeight = FontWeight.Bold,
            modifier = Modifier.weight(weight = 1f)
        )
        Text(
            text = DiffyBundle.message("gitView.push.dialog.remoteBranch"),
            fontWeight = FontWeight.Bold,
            modifier = Modifier.weight(weight = 1f)
        )
        Text(
            text = DiffyBundle.message("gitView.push.dialog.track"),
            fontWeight = FontWeight.Bold,
            modifier = Modifier.width(width = TRACK_COLUMN_WIDTH)
        )
    }
}

@Composable
private fun BranchRow(
    row: PushBranchRow,
    remote: String,
    selected: Boolean,
    tracked: Boolean,
    background: androidx.compose.ui.graphics.Color,
    onRowToggle: () -> Unit,
    onTrackToggle: () -> Unit
) {
    val content: @Composable () -> Unit = {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(height = ROW_HEIGHT)
                .background(color = background)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(space = 8.dp)
        ) {
            Checkbox(
                checked = selected,
                onCheckedChange = { onRowToggle() },
                modifier = Modifier.width(width = CHECKBOX_COLUMN_WIDTH)
            )
            Row(
                modifier = Modifier.weight(weight = 1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(space = 6.dp)
            ) {
                Text(
                    text = row.localBranch,
                    fontWeight = if (row.isCurrent) FontWeight.Bold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(weight = 1f)
                )
                val counts = aheadBehindText(row = row)
                if (counts.isNotEmpty()) {
                    Text(text = counts, color = contextHelpForeground(), maxLines = 1)
                }
            }
            Text(
                text = row.remoteBranch,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(weight = 1f)
            )
            TrackCell(
                row = row,
                remote = remote,
                selected = selected,
                tracked = tracked,
                onTrackToggle = onTrackToggle
            )
        }
    }
    if (row.diverged) {
        DiffyTooltip(tooltip = { Text(text = DiffyBundle.message("gitView.push.dialog.diverged.tooltip")) }) {
            content()
        }
    } else {
        content()
    }
}

@Composable
private fun TrackCell(row: PushBranchRow, remote: String, selected: Boolean, tracked: Boolean, onTrackToggle: () -> Unit) {
    val description = DiffyBundle.message("gitView.push.dialog.track")
    if (row.tracksRemote) {
        val upstream = row.existingUpstream ?: "$remote/${row.remoteBranch}"
        DiffyTooltip(tooltip = { Text(text = DiffyBundle.message("gitView.push.dialog.track.existing", upstream)) }) {
            Checkbox(
                checked = true,
                onCheckedChange = {},
                enabled = false,
                modifier = Modifier.width(width = TRACK_COLUMN_WIDTH).semantics { contentDescription = description }
            )
        }
        return
    }
    val checkbox: @Composable () -> Unit = {
        Checkbox(
            checked = tracked,
            onCheckedChange = { onTrackToggle() },
            enabled = selected,
            modifier = Modifier.width(width = TRACK_COLUMN_WIDTH).semantics { contentDescription = description }
        )
    }
    val existing = row.existingUpstream
    if (existing != null) {
        val target = "$remote/${row.remoteBranch}"
        DiffyTooltip(tooltip = { Text(text = DiffyBundle.message("gitView.push.dialog.track.move", existing, target)) }) {
            checkbox()
        }
    } else {
        checkbox()
    }
}

private fun aheadBehindText(row: PushBranchRow): String {
    val ahead = if (row.ahead > 0) "↑${row.ahead}" else ""
    val behind = if (row.behind > 0) "↓${row.behind}" else ""
    return listOf(ahead, behind).filter { part -> part.isNotEmpty() }.joinToString(separator = " ")
}

private fun SelectAllState.toToggleableState(): ToggleableState {
    return when (this) {
        SelectAllState.ALL -> ToggleableState.On
        SelectAllState.NONE -> ToggleableState.Off
        SelectAllState.SOME -> ToggleableState.Indeterminate
    }
}

private val CHECKBOX_COLUMN_WIDTH = 32.dp
private val TRACK_COLUMN_WIDTH = 64.dp
private val ROW_HEIGHT = 28.dp
private val LIST_MAX_HEIGHT = 260.dp