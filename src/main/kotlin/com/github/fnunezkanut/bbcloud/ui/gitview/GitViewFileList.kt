@file:Suppress("ktlint:standard:function-naming")
@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.github.fnunezkanut.bbcloud.ui.gitview

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.git.view.GitStageState
import com.github.fnunezkanut.bbcloud.git.view.GitStatusEntry
import com.github.fnunezkanut.bbcloud.ui.components.contextHelpForeground
import com.github.fnunezkanut.bbcloud.ui.components.labelForeground
import com.github.fnunezkanut.bbcloud.ui.components.panelBackground
import com.intellij.openapi.vcs.FileStatus
import org.jetbrains.jewel.bridge.retrieveColor
import org.jetbrains.jewel.bridge.toComposeColor
import org.jetbrains.jewel.ui.component.Icon
import org.jetbrains.jewel.ui.component.Link
import org.jetbrains.jewel.ui.component.Text
import org.jetbrains.jewel.ui.component.Tooltip
import org.jetbrains.jewel.ui.component.TriStateCheckbox
import org.jetbrains.jewel.ui.icons.AllIconsKeys

/**
 * The pending files under the commit table: a master checkbox, then one row per file with a stage checkbox, a status
 * icon and the path. Space toggles staging of the selected file, Enter opens it in an editor. Conflicted files cannot
 * be staged here; an Open Merge Tool link opens the IntelliJ conflict resolver.
 */
@Composable
internal fun GitViewFileList(viewModel: GitViewViewModel, actions: GitViewScreenActions) {
    val state = viewModel.state.value
    val entries = state.statusEntries
    val focusRequester = remember { FocusRequester() }
    val selectedBackground = retrieveColor(key = "List.selectionBackground", default = panelBackground())
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(space = 6.dp)
        ) {
            TriStateCheckbox(
                state = toToggleable(state = masterCheckboxState(entries = entries)),
                onClick = viewModel::toggleAllStaged,
                enabled = entries.any { entry -> !entry.isConflicted } && !state.stagingInProgress
            )
            Text(text = DiffyBundle.message("gitView.files.header"))
            Spacer(modifier = Modifier.weight(weight = 1f))
            if (entries.any { entry -> entry.isConflicted } && GitViewPlatformAction.RESOLVE_CONFLICTS in actions.available) {
                Link(
                    text = DiffyBundle.message("gitView.files.openMergeTool"),
                    onClick = { actions.onPlatformAction(GitViewPlatformAction.RESOLVE_CONFLICTS) }
                )
            }
        }
        if (entries.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(text = DiffyBundle.message("gitView.files.empty"), color = contextHelpForeground())
            }
            return@Column
        }
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .focusRequester(focusRequester)
                .focusable()
                .onKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                    val current = entries.indexOfFirst { entry -> entry.path == state.selectedStatusPath }
                    when (event.key) {
                        Key.DirectionDown -> entries.getOrNull((current + 1).coerceAtMost(entries.lastIndex))?.let { entry ->
                            viewModel.selectStatusFile(path = entry.path)
                        }
                        Key.DirectionUp -> entries.getOrNull((current - 1).coerceAtLeast(0))?.let { entry -> viewModel.selectStatusFile(path = entry.path) }
                        Key.Spacebar -> state.selectedStatusPath?.let { path -> viewModel.toggleStaged(path = path) }
                        Key.Enter -> state.selectedStatusPath?.let { path -> actions.onOpenFile(path) }
                        else -> return@onKeyEvent false
                    }
                    true
                }
        ) {
            items(items = entries, key = { entry -> entry.path }) { entry ->
                val selected = entry.path == state.selectedStatusPath
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(color = if (selected) selectedBackground else panelBackground())
                        .clickable {
                            focusRequester.requestFocus()
                            viewModel.selectStatusFile(path = entry.path)
                        }
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(space = 6.dp)
                ) {
                    StageCheckbox(entry = entry, enabled = !state.stagingInProgress, onToggle = { viewModel.toggleStaged(path = entry.path) })
                    StatusIcon(entry = entry)
                    val text = if (entry.originalPath != null) "${entry.originalPath} → ${entry.path}" else entry.path
                    Text(text = text, maxLines = 1, overflow = TextOverflow.Ellipsis, color = statusColor(entry = entry))
                }
            }
        }
    }
}

private fun toToggleable(state: MasterCheckboxState): ToggleableState {
    return when (state) {
        MasterCheckboxState.ON -> ToggleableState.On
        MasterCheckboxState.OFF -> ToggleableState.Off
        MasterCheckboxState.INDETERMINATE -> ToggleableState.Indeterminate
    }
}

@Composable
private fun StageCheckbox(entry: GitStatusEntry, enabled: Boolean, onToggle: () -> Unit) {
    val toggleable = when (entry.stageState) {
        GitStageState.STAGED -> ToggleableState.On
        GitStageState.UNSTAGED -> ToggleableState.Off
        GitStageState.PARTIAL -> ToggleableState.Indeterminate
    }
    if (entry.isConflicted) {
        Tooltip(tooltip = { Text(text = DiffyBundle.message("gitView.files.conflict.tooltip")) }) {
            TriStateCheckbox(state = toggleable, onClick = {}, enabled = false)
        }
    } else {
        TriStateCheckbox(state = toggleable, onClick = onToggle, enabled = enabled)
    }
}

@Composable
private fun StatusIcon(entry: GitStatusEntry) {
    val icon = when {
        entry.isConflicted -> AllIconsKeys.General.Error
        entry.isUntracked -> AllIconsKeys.Nodes.Unknown
        entry.isDeleted -> AllIconsKeys.General.Remove
        entry.isAdded -> AllIconsKeys.General.Add
        entry.isRenamed -> AllIconsKeys.Actions.Forward
        else -> AllIconsKeys.Actions.Edit
    }
    Icon(key = icon, contentDescription = null)
}

@Composable
private fun statusColor(entry: GitStatusEntry): Color {
    val status = when {
        entry.isConflicted -> FileStatus.MERGED_WITH_CONFLICTS
        entry.isUntracked -> FileStatus.UNKNOWN
        entry.isDeleted -> FileStatus.DELETED
        entry.isAdded -> FileStatus.ADDED
        else -> FileStatus.MODIFIED
    }
    return status.color?.toComposeColor() ?: labelForeground()
}