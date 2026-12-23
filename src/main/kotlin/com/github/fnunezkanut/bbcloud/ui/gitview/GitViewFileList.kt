@file:Suppress("ktlint:standard:function-naming")
@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.github.fnunezkanut.bbcloud.ui.gitview

import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.git.view.GitStageState
import com.github.fnunezkanut.bbcloud.git.view.GitStatusEntry
import com.github.fnunezkanut.bbcloud.ui.components.DiffyTooltip
import com.github.fnunezkanut.bbcloud.ui.components.contextHelpForeground
import com.github.fnunezkanut.bbcloud.ui.components.panelBackground
import com.intellij.openapi.diagnostic.logger
import org.jetbrains.jewel.bridge.retrieveColor
import org.jetbrains.jewel.foundation.theme.JewelTheme
import org.jetbrains.jewel.ui.component.Icon
import org.jetbrains.jewel.ui.component.Link
import org.jetbrains.jewel.ui.component.OutlinedButton
import org.jetbrains.jewel.ui.component.Text
import org.jetbrains.jewel.ui.component.TriStateCheckbox
import org.jetbrains.jewel.ui.component.VerticallyScrollableContainer
import org.jetbrains.jewel.ui.component.styling.ButtonColors
import org.jetbrains.jewel.ui.component.styling.ButtonStyle
import org.jetbrains.jewel.ui.icon.IntelliJIconKey
import org.jetbrains.jewel.ui.icons.AllIconsKeys
import org.jetbrains.jewel.ui.theme.outlinedButtonStyle

/**
 * The pending files under the commit table: a master checkbox, then one row per file with a stage checkbox, a GitHub
 * style change icon and the path. The icon and the path are green for new, blue for modified, orange for deleted, purple
 * for renamed and red for conflicted files. Space toggles staging of the selected file, Enter opens it in an editor, and
 * a double click opens its diff (HEAD against the working tree) in the IntelliJ diff viewer. Conflicted files cannot
 * be staged here; an Open Merge Tool link opens the IntelliJ conflict resolver.
 *
 * Checked rows (fully or partially staged) are the selection for the Stash selected, Discard selected and Delete
 * selected actions. Stash selected is the only stash entry point and stashes only the checked files; the action buttons
 * sit right-aligned under the list. Right-clicking a row selects it and offers Discard changes, Remove file, Jump to source
 * and Show diff for that row only. Discard and Remove always ask for confirmation, and Remove only accepts new files.
 */
@Composable
internal fun GitViewFileList(viewModel: GitViewViewModel, actions: GitViewScreenActions) {
    val state = viewModel.state.value
    val entries = state.statusEntries
    val selection = pendingFileSelection(state = state)
    val actionsEnabled = pendingFileActionsEnabled(state = state)
    val stashEnabled = stashSelectedEnabled(state = state)
    val focusRequester = remember { FocusRequester() }
    val listState = rememberLazyListState()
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
            Text(
                text = DiffyBundle.message("gitView.files.header"),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(weight = 1f)
            )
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
        VerticallyScrollableContainer(
            scrollState = listState,
            modifier = Modifier.fillMaxWidth().weight(weight = 1f)
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .focusRequester(focusRequester)
                    .focusable()
                    .onKeyEvent { event ->
                        if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                        val current = entries.indexOfFirst { entry -> entry.path == state.selectedStatusPath }
                        when (event.key) {
                            Key.DirectionDown -> {
                                entries.getOrNull((current + 1).coerceAtMost(entries.lastIndex))?.let { entry ->
                                    viewModel.selectStatusFile(path = entry.path)
                                }
                            }
                            Key.DirectionUp -> {
                                entries.getOrNull((current - 1).coerceAtLeast(0))?.let { entry -> viewModel.selectStatusFile(path = entry.path) }
                            }
                            Key.Spacebar -> {
                                state.selectedStatusPath?.let { path -> viewModel.toggleStaged(path = path) }
                            }
                            Key.Enter -> {
                                state.selectedStatusPath?.let { path -> actions.onOpenFile(path) }
                            }
                            else -> {
                                return@onKeyEvent false
                            }
                        }
                        true
                    }
            ) {
                items(items = entries, key = { entry -> entry.path }) { entry ->
                    val selected = entry.path == state.selectedStatusPath
                    ContextMenuArea(
                        items = {
                            val current = viewModel.state.value
                            buildList {
                                if (canDiscard(entry = entry, isInitialRepository = current.branchInfo?.isInitial == true) &&
                                    pendingFileActionsEnabled(state = current)
                                ) {
                                    add(
                                        ContextMenuItem(label = DiffyBundle.message("gitView.files.menu.discard")) {
                                            LOG.info("User chose Discard changes from the Visual Git file menu")
                                            actions.onDiscardRequested(listOf(entry.path), 0)
                                        }
                                    )
                                }
                                if (canRemove(entry = entry) && pendingFileActionsEnabled(state = current)) {
                                    add(
                                        ContextMenuItem(label = DiffyBundle.message("gitView.files.menu.remove")) {
                                            LOG.info("User chose Remove file from the Visual Git file menu")
                                            actions.onRemoveRequested(listOf(entry.path), 0)
                                        }
                                    )
                                }
                                if (!entry.isDeleted) {
                                    add(
                                        ContextMenuItem(label = DiffyBundle.message("gitView.files.menu.jumpToSource")) {
                                            viewModel.selectStatusFile(path = entry.path)
                                            actions.onOpenFile(entry.path)
                                        }
                                    )
                                }
                                add(
                                    ContextMenuItem(label = DiffyBundle.message("gitView.files.menu.showDiff")) {
                                        viewModel.selectStatusFile(path = entry.path)
                                        actions.onShowDiff(entry.path)
                                    }
                                )
                            }
                        }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(color = if (selected) selectedBackground else panelBackground())
                                .pointerInput(entry.path) {
                                    awaitPointerEventScope {
                                        while (true) {
                                            val event = awaitPointerEvent(pass = PointerEventPass.Initial)
                                            if (event.type == PointerEventType.Press && event.buttons.isSecondaryPressed) {
                                                focusRequester.requestFocus()
                                                if (viewModel.state.value.selectedStatusPath != entry.path) {
                                                    viewModel.selectStatusFile(path = entry.path)
                                                }
                                            }
                                        }
                                    }
                                }
                                .combinedClickable(
                                    onClick = {
                                        focusRequester.requestFocus()
                                        viewModel.selectStatusFile(path = entry.path)
                                    },
                                    onDoubleClick = {
                                        viewModel.selectStatusFile(path = entry.path)
                                        actions.onShowDiff(entry.path)
                                    }
                                )
                                .padding(horizontal = 8.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(space = 6.dp)
                        ) {
                            StageCheckbox(entry = entry, enabled = !state.stagingInProgress, onToggle = { viewModel.toggleStaged(path = entry.path) })
                            FileKindIcon(kind = pendingFileIconKind(entry = entry))
                            val text = if (entry.originalPath != null) "${entry.originalPath} → ${entry.path}" else entry.path
                            MiddleEllipsisText(text = text, color = statusColor(entry = entry), modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }
        if (selection.checked.isNotEmpty()) {
            PendingFileActionsRow(
                selection = selection,
                actionsEnabled = actionsEnabled,
                stashEnabled = stashEnabled,
                actions = actions
            )
        }
    }
}

/** The Stash selected, Discard selected and Delete selected buttons, right-aligned under the pending files. */
@Composable
private fun PendingFileActionsRow(selection: PendingFileSelection, actionsEnabled: Boolean, stashEnabled: Boolean, actions: GitViewScreenActions) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(space = 6.dp, alignment = Alignment.End)
    ) {
        PendingFileActionButton(
            label = DiffyBundle.message("gitView.files.stashSelected"),
            iconKey = AllIconsKeys.Vcs.ShelveSilent,
            borderColor = fileKindColor(kind = PendingFileIconKind.MODIFIED),
            enabled = stashEnabled,
            disabledTooltip = if (selection.stashable.isEmpty()) {
                DiffyBundle.message("gitView.files.stashSelected.disabled")
            } else {
                null
            },
            onClick = {
                LOG.info("User clicked Stash selected in the Visual Git: count=${selection.stashable.size}")
                actions.onStashRequested()
            }
        )
        val discardEnabled = selection.discardable.isNotEmpty() && actionsEnabled
        PendingFileActionButton(
            label = DiffyBundle.message("gitView.files.discardSelected"),
            iconKey = AllIconsKeys.Actions.Rollback,
            borderColor = fileKindColor(kind = PendingFileIconKind.DELETED),
            enabled = discardEnabled,
            disabledTooltip = if (selection.discardable.isEmpty()) {
                DiffyBundle.message("gitView.files.discardSelected.disabled")
            } else {
                null
            },
            onClick = {
                LOG.info("User clicked Discard selected in the Visual Git: count=${selection.discardable.size}")
                actions.onDiscardRequested(
                    selection.discardable.map { entry -> entry.path },
                    selection.checked.size - selection.discardable.size
                )
            }
        )
        val deleteEnabled = selection.removable.isNotEmpty() && actionsEnabled
        PendingFileActionButton(
            label = DiffyBundle.message("gitView.files.deleteSelected"),
            iconKey = AllIconsKeys.Actions.GC,
            borderColor = fileKindColor(kind = PendingFileIconKind.CONFLICTED),
            enabled = deleteEnabled,
            disabledTooltip = if (selection.removable.isEmpty()) {
                DiffyBundle.message("gitView.files.deleteSelected.disabled")
            } else {
                null
            },
            onClick = {
                LOG.info("User clicked Delete selected in the Visual Git: count=${selection.removable.size}")
                actions.onRemoveRequested(
                    selection.removable.map { entry -> entry.path },
                    selection.checked.size - selection.removable.size
                )
            }
        )
    }
}

@Composable
private fun PendingFileActionButton(
    label: String,
    iconKey: IntelliJIconKey,
    borderColor: Color,
    enabled: Boolean,
    disabledTooltip: String?,
    onClick: () -> Unit
) {
    val button: @Composable () -> Unit = {
        OutlinedButton(
            onClick = onClick,
            enabled = enabled,
            style = rememberBorderedOutlinedButtonStyle(color = borderColor)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(space = 6.dp)
            ) {
                Icon(key = iconKey, contentDescription = label)
                Text(text = label)
            }
        }
    }
    if (!enabled && disabledTooltip != null) {
        DiffyTooltip(tooltip = { Text(text = disabledTooltip) }) { button() }
    } else {
        button()
    }
}

@Composable
private fun rememberBorderedOutlinedButtonStyle(color: Color): ButtonStyle {
    val base = JewelTheme.outlinedButtonStyle
    return remember(base, color) {
        val brush = SolidColor(color)
        ButtonStyle(
            colors = ButtonColors(
                background = base.colors.background,
                backgroundDisabled = base.colors.backgroundDisabled,
                backgroundFocused = base.colors.backgroundFocused,
                backgroundPressed = base.colors.backgroundPressed,
                backgroundHovered = base.colors.backgroundHovered,
                content = base.colors.content,
                contentDisabled = base.colors.contentDisabled,
                contentFocused = base.colors.contentFocused,
                contentPressed = base.colors.contentPressed,
                contentHovered = base.colors.contentHovered,
                border = brush,
                borderDisabled = base.colors.borderDisabled,
                borderFocused = brush,
                borderPressed = brush,
                borderHovered = brush
            ),
            metrics = base.metrics,
            focusOutlineAlignment = base.focusOutlineAlignment
        )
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
        DiffyTooltip(tooltip = { Text(text = DiffyBundle.message("gitView.files.conflict.tooltip")) }) {
            TriStateCheckbox(state = toggleable, onClick = {}, enabled = false)
        }
    } else {
        TriStateCheckbox(state = toggleable, onClick = onToggle, enabled = enabled)
    }
}

private fun statusColor(entry: GitStatusEntry): Color {
    return fileKindColor(kind = pendingFileIconKind(entry = entry))
}

private object GitViewFileListLogCategory

private val LOG = logger<GitViewFileListLogCategory>()