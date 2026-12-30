@file:Suppress("ktlint:standard:function-naming")

package com.github.fnunezkanut.bbcloud.ui.workthread

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.awtTransferable
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.kiro.KiroCliModel
import com.github.fnunezkanut.bbcloud.kiro.KiroCliSessionOptionsState
import com.github.fnunezkanut.bbcloud.ui.components.DiffyPluginIcons
import com.github.fnunezkanut.bbcloud.ui.components.DiffyTooltip
import com.github.fnunezkanut.bbcloud.ui.components.actionButtonHoverBackground
import com.github.fnunezkanut.bbcloud.ui.components.labelDisabledForeground
import com.github.fnunezkanut.bbcloud.ui.components.pluginPurple
import com.github.fnunezkanut.bbcloud.ui.components.rememberBorderedOutlinedButtonStyle
import com.github.fnunezkanut.bbcloud.ui.components.warningOrange
import com.github.fnunezkanut.bbcloud.workthread.SpecyPromptAttachmentPolicy
import com.github.fnunezkanut.bbcloud.workthread.WorkThreadPlanRunStatus
import com.github.fnunezkanut.bbcloud.workthread.WorkThreadTurnKind
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.fileChooser.FileChooser
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.openapi.keymap.KeymapUtil
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import org.jetbrains.jewel.foundation.ExperimentalJewelApi
import org.jetbrains.jewel.foundation.LocalComponent
import org.jetbrains.jewel.foundation.theme.JewelTheme
import org.jetbrains.jewel.ui.component.Icon
import org.jetbrains.jewel.ui.component.Link
import org.jetbrains.jewel.ui.component.MenuScope
import org.jetbrains.jewel.ui.component.OutlinedButton
import org.jetbrains.jewel.ui.component.PopupMenu
import org.jetbrains.jewel.ui.component.Text
import org.jetbrains.jewel.ui.component.TextArea
import org.jetbrains.jewel.ui.icons.AllIconsKeys
import org.jetbrains.jewel.ui.theme.defaultButtonStyle
import java.awt.Component
import java.awt.event.InputEvent
import java.nio.file.Path
import javax.swing.KeyStroke
import java.awt.event.KeyEvent as AwtKeyEvent

private const val DISABLED_SEND_ALPHA = 0.45f
private val PROMPT_BORDER_WIDTH = 1.dp
private val PROMPT_ACTIVE_BORDER_WIDTH = 2.dp

/** How the user sent the prompt, for the log. */
internal enum class PromptSendControl {
    EnterKey,
    SendButton
}

/**
 * The work thread's prompt, shown at every step and laid out like the JetBrains Air chat input: a bordered prompt with
 * a send button (Enter sends, Shift+Enter adds a line). The border turns into the IDE's blue focus ring while the
 * prompt has focus, and the placeholder's second line says how to add a new line ("Press ⇧⏎ for a new line", with the
 * shortcut written the way the OS shows it). While kiro-cli works, a full-width "Stop kiro-cli" button with an
 * orange border takes the prompt's place (disabled while the session is being restored or is already stopping). Below it
 * the Kiro icon with the kiro-cli version (the name "kiro-cli" shows on hover) and the choices for the session: the model, the
 * reasoning effort when the model has one, and a brain icon that turns memory reflection on or off when `kiro-cli`
 * offers it. The placeholder says what the prompt sends at the current step: the plan
 * prompt, an answer that clarifies the plan, or instructions for the implementation.
 *
 * A + button at the bottom left of the prompt adds files (a file chooser); files can also be dropped on the prompt or pasted
 * into it. Added files show as removable chips above the text and go to kiro-cli with the next prompt.
 *
 * Typing `/` as the first non-whitespace character opens the Kiro skill popup above the prompt ([SkillSuggestionPopup]),
 * like the JetBrains Air prompt: Up/Down choose, Enter or Tab put `/<skill> ` into the prompt without sending, Escape
 * closes it. When the sent prompt starts with a known skill, the turn goes to kiro-cli with `/<skill> ` in front, as a
 * kiro-cli slash command (see `WorkThreadTurnInstructions.withSkillCommand`).
 *
 * The prompt takes keyboard focus when it appears and whenever [focusRequests] emits, while [canTakeFocus] returns true.
 */
@Composable
internal fun KiroPlanPrompt(
    state: WorkThreadPlanUiState,
    promptState: TextFieldState,
    onSend: (PromptSendControl) -> Unit,
    onStop: () -> Unit,
    onSelectModel: (String) -> Unit,
    onSelectEffort: (String) -> Unit,
    onSetMemoryReflection: (Boolean) -> Unit,
    onRetryOptions: () -> Unit,
    onAddFiles: (paths: List<Path>, source: String) -> Unit,
    onRemoveAttachment: (Path) -> Unit,
    skillSuggestions: SkillSuggestions,
    canTakeFocus: () -> Boolean,
    focusRequests: Flow<Unit>,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (state.isRunning) {
            StopKiroCliButton(status = state.run.status, onStop = onStop)
        } else {
            PromptBox(
                state = state,
                promptState = promptState,
                onSend = onSend,
                onAddFiles = onAddFiles,
                onRemoveAttachment = onRemoveAttachment,
                skillSuggestions = skillSuggestions,
                canTakeFocus = canTakeFocus,
                focusRequests = focusRequests
            )
            val notice = state.attachmentNotice
            if (notice != null) {
                Text(
                    text = notice,
                    color = JewelTheme.globalColors.text.warning,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
            }
        }
        PromptFooter(
            state = state,
            onSelectModel = onSelectModel,
            onSelectEffort = onSelectEffort,
            onSetMemoryReflection = onSetMemoryReflection,
            onRetryOptions = onRetryOptions
        )
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalComposeUiApi::class, ExperimentalLayoutApi::class)
@Composable
private fun PromptBox(
    state: WorkThreadPlanUiState,
    promptState: TextFieldState,
    onSend: (PromptSendControl) -> Unit,
    onAddFiles: (paths: List<Path>, source: String) -> Unit,
    onRemoveAttachment: (Path) -> Unit,
    skillSuggestions: SkillSuggestions,
    canTakeFocus: () -> Boolean,
    focusRequests: Flow<Unit>
) {
    val interactionSource = remember { MutableInteractionSource() }
    val focusRequester = remember { FocusRequester() }
    val currentCanTakeFocus by rememberUpdatedState(canTakeFocus)
    val focusedState = rememberUpdatedState(interactionSource.collectIsFocusedAsState().value)
    LaunchedEffect(Unit) {
        focusPromptWithRetry(
            focusRequester = focusRequester,
            canTakeFocus = { currentCanTakeFocus() },
            isFocused = { focusedState.value },
            reason = "prompt shown"
        )
    }
    LaunchedEffect(focusRequests) {
        focusRequests.collectLatest {
            focusPromptWithRetry(
                focusRequester = focusRequester,
                canTakeFocus = { currentCanTakeFocus() },
                isFocused = { focusedState.value },
                reason = "focus request"
            )
        }
    }
    var promptBounds by remember { mutableStateOf<Rect?>(null) }
    val suggestionScope = rememberCoroutineScope()
    LaunchedEffect(promptState, skillSuggestions) {
        snapshotFlow { Triple(promptState.text.toString(), promptState.selection, promptState.composition) }
            .collect { (text, selection, composition) ->
                // During IME composition the text is not final; the query is read once the composition ends.
                if (composition == null) {
                    skillSuggestions.onEditorChanged(
                        text = text,
                        selectionStart = selection.start,
                        selectionEnd = selection.end,
                        coroutineScope = suggestionScope
                    )
                }
            }
    }
    val send: (PromptSendControl) -> Unit = { control ->
        skillSuggestions.close()
        onSend(control)
    }
    val focused by interactionSource.collectIsFocusedAsState()
    var dragging by remember { mutableStateOf(false) }
    val currentOnAddFiles by rememberUpdatedState(onAddFiles)
    val dropTarget = remember {
        object : DragAndDropTarget {
            override fun onEntered(event: DragAndDropEvent) {
                dragging = true
            }

            override fun onExited(event: DragAndDropEvent) {
                dragging = false
            }

            override fun onEnded(event: DragAndDropEvent) {
                dragging = false
            }

            override fun onDrop(event: DragAndDropEvent): Boolean {
                dragging = false
                val paths = TransferredFiles.paths(transferable = event.awtTransferable)
                if (paths.isEmpty()) {
                    return false
                }
                currentOnAddFiles(paths, "drop")
                return true
            }
        }
    }
    val borders = JewelTheme.globalColors.borders
    val shape = RoundedCornerShape(8.dp)
    val canSend = state.canSend && promptState.text.isNotBlank()
    // Like the JetBrains Air chat input: the IDE's blue focus ring while the text area has focus.
    val borderColor = if (dragging) {
        pluginPurple()
    } else if (focused) {
        JewelTheme.globalColors.outlines.focused
    } else {
        borders.normal
    }
    val borderWidth = if (dragging || focused) PROMPT_ACTIVE_BORDER_WIDTH else PROMPT_BORDER_WIDTH
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .border(width = borderWidth, color = borderColor, shape = shape)
            .onGloballyPositioned { coordinates -> promptBounds = coordinates.boundsInRoot() }
            .dragAndDropTarget(
                shouldStartDragAndDrop = { event -> TransferredFiles.canAccept(transferable = event.awtTransferable) },
                target = dropTarget
            )
            .padding(6.dp)
    ) {
        if (dragging) {
            Text(
                text = DiffyBundle.message("workThread.plan.attach.dropHint"),
                color = pluginPurple(),
                modifier = Modifier.padding(bottom = 4.dp)
            )
        }
        if (state.attachments.isNotEmpty()) {
            FlowRow(
                modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                state.attachments.forEach { path ->
                    val name = path.fileName.toString()
                    PromptAttachmentChip(
                        name = name,
                        fullPath = path.toString(),
                        isImage = SpecyPromptAttachmentPolicy.mimeTypeOf(fileName = name) != null,
                        onRemove = { onRemoveAttachment(path) }
                    )
                }
            }
        }
        val placeholder = promptPlaceholder(state = state)
        val hasSkills = skillSuggestions.state.value.hasSkills
        val newLineHint = remember(hasSkills) {
            if (hasSkills) {
                newLineAndSkillsHintText(shortcut = newLineShortcutText())
            } else {
                newLineHintText(shortcut = newLineShortcutText())
            }
        }
        // At Clarify the hint also shows as a tooltip, so it stays visible once the user starts typing.
        DiffyTooltip(
            tooltip = { PromptPlaceholderLines(stepText = placeholder, newLineHint = newLineHint) },
            modifier = Modifier.fillMaxWidth(),
            enabled = state.promptPurpose == WorkThreadTurnKind.Clarify
        ) {
            TextArea(
                state = promptState,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 64.dp, max = 240.dp)
                    .focusRequester(focusRequester)
                    .onFocusChanged { focusState -> if (!focusState.isFocused) skillSuggestions.close() }
                    .onPreviewKeyEvent { event ->
                        if (handleSkillKeyEvent(event = event, promptState = promptState, suggestions = skillSuggestions)) {
                            return@onPreviewKeyEvent true
                        }
                        if (isPasteShortcut(event = event) && promptState.composition == null && pasteFiles(onAddFiles = currentOnAddFiles)) {
                            return@onPreviewKeyEvent true
                        }
                        val plainEnter = event.type == KeyEventType.KeyDown &&
                            (event.key == Key.Enter || event.key == Key.NumPadEnter) &&
                            !event.isShiftPressed && !event.isAltPressed && !event.isCtrlPressed && !event.isMetaPressed
                        // During IME composition Enter accepts the composed text, so the IME gets it.
                        if (!plainEnter || promptState.composition != null) {
                            return@onPreviewKeyEvent false
                        }
                        if (canSend) {
                            send(PromptSendControl.EnterKey)
                        }
                        true
                    },
                undecorated = true,
                interactionSource = interactionSource,
                placeholder = { PromptPlaceholderLines(stepText = placeholder, newLineHint = newLineHint) }
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            AddFilesButton(onAdd = { paths -> onAddFiles(paths, "Add files button") })
            SendButton(
                enabled = canSend,
                onSend = { send(PromptSendControl.SendButton) }
            )
        }
    }
    val chooseShortcut = remember { sendShortcutText() }
    SkillSuggestionPopupHost(
        suggestions = skillSuggestions,
        promptState = promptState,
        promptBounds = promptBounds,
        chooseShortcut = chooseShortcut,
        focusRequester = focusRequester
    )
}

/**
 * Routes a key event while the Kiro skill list is open: Up/Down move the selection, Enter or Tab put the selected skill
 * into the prompt (without sending), Escape closes the list. Other keys, and every key while the list is closed or an
 * IME composition is active, fall through.
 */
private fun handleSkillKeyEvent(event: KeyEvent, promptState: TextFieldState, suggestions: SkillSuggestions): Boolean {
    if (event.type != KeyEventType.KeyDown || !suggestions.state.value.isOpen || promptState.composition != null) {
        return false
    }
    if (event.isCtrlPressed || event.isMetaPressed || event.isAltPressed) {
        return false
    }
    return when (event.key) {
        Key.DirectionDown -> {
            suggestions.moveSelection(delta = 1)
            true
        }
        Key.DirectionUp -> {
            suggestions.moveSelection(delta = -1)
            true
        }
        Key.Enter, Key.NumPadEnter, Key.Tab -> {
            if (event.isShiftPressed) {
                return false
            }
            val skill = suggestions.selected() ?: return false
            insertPickedSkill(promptState = promptState, suggestions = suggestions, skill = skill, via = "keyboard")
            true
        }
        Key.Escape -> {
            suggestions.dismiss(byUser = true)
            true
        }
        else -> {
            false
        }
    }
}

/** The prompt's placeholder: what the prompt sends at this step, then how to add a new line. */
@Composable
private fun PromptPlaceholderLines(stepText: String, newLineHint: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(text = stepText)
        Text(text = newLineHint)
    }
}

private fun isPasteShortcut(event: KeyEvent): Boolean {
    return event.type == KeyEventType.KeyDown && event.key == Key.V && (event.isMetaPressed || event.isCtrlPressed) && !event.isAltPressed
}

/** Attaches the files or the image on the clipboard; false (nothing consumed) when it holds neither. */
private fun pasteFiles(onAddFiles: (List<Path>, String) -> Unit): Boolean {
    val contents = CopyPasteManager.getInstance().contents ?: return false
    if (!TransferredFiles.canAccept(transferable = contents)) {
        return false
    }
    val paths = TransferredFiles.paths(transferable = contents)
    if (paths.isEmpty()) {
        return false
    }
    onAddFiles(paths, "paste")
    return true
}

/** The + button at the bottom left of the prompt: opens the file chooser and passes the chosen files to [onAdd]. */
@OptIn(ExperimentalJewelApi::class)
@Composable
private fun AddFilesButton(onAdd: (List<Path>) -> Unit) {
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    val parentComponent = LocalComponent.current
    val tooltip = DiffyBundle.message("workThread.plan.attach")
    DiffyTooltip(tooltip = { Text(text = tooltip) }) {
        Box(
            modifier = Modifier
                .size(26.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(if (hovered) actionButtonHoverBackground() else Color.Transparent)
                .clickable(interactionSource = interactionSource, indication = null) {
                    LOG.info("User clicked Add files in the Specy prompt")
                    val paths = chooseAttachments(parentComponent = parentComponent)
                    if (paths.isNotEmpty()) {
                        onAdd(paths)
                    }
                }
                .pointerHoverIcon(PointerIcon.Hand),
            contentAlignment = Alignment.Center
        ) {
            Icon(key = AllIconsKeys.General.Add, contentDescription = tooltip)
        }
    }
}

/** Shows the multi-file chooser; empty when the user cancelled. Files that are not on the local disk are skipped. */
private fun chooseAttachments(parentComponent: Component): List<Path> {
    val descriptor = FileChooserDescriptorFactory.multiFiles()
        .withTitle(DiffyBundle.message("workThread.plan.attach.chooser.title"))
        .withDescription(DiffyBundle.message("workThread.plan.attach.chooser.description"))
    val chosen = FileChooser.chooseFiles(descriptor, parentComponent, null, null)
    if (chosen.isEmpty()) {
        LOG.info("User cancelled the Add files chooser")
        return emptyList()
    }
    var skippedRemote = false
    val paths = chosen.mapNotNull { file ->
        try {
            file.toNioPath()
        } catch (exception: UnsupportedOperationException) {
            LOG.debug("A chosen file is not on the local disk", exception)
            skippedRemote = true
            null
        }
    }
    if (skippedRemote) {
        LOG.info("Some chosen files are not on the local disk; they were not added")
    }
    return paths
}

@Composable
private fun SendButton(enabled: Boolean, onSend: () -> Unit) {
    val primary = JewelTheme.defaultButtonStyle.colors
    val tooltip = remember { sendTooltipText(shortcut = sendShortcutText()) }
    DiffyTooltip(tooltip = { Text(text = tooltip) }) {
        Box(
            modifier = Modifier
                .size(26.dp)
                .alpha(if (enabled) 1f else DISABLED_SEND_ALPHA)
                .clip(RoundedCornerShape(6.dp))
                .background(brush = primary.background)
                .then(
                    if (enabled) {
                        Modifier
                            .clickable { onSend() }
                            .pointerHoverIcon(PointerIcon.Hand)
                    } else {
                        Modifier
                    }
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(key = AllIconsKeys.Actions.MoveUp, contentDescription = tooltip, tint = primary.content)
        }
    }
}

/** True when the Stop kiro-cli button can stop the turn: not while the session is restored (no active run) or already stopping. */
internal fun stopKiroCliEnabled(status: WorkThreadPlanRunStatus): Boolean {
    return when (status) {
        WorkThreadPlanRunStatus.Starting, WorkThreadPlanRunStatus.Compacting, WorkThreadPlanRunStatus.Running -> {
            true
        }
        else -> {
            false
        }
    }
}

/** The label of the Stop kiro-cli button: "Stopping kiro-cli..." once the turn is being cancelled. */
internal fun stopKiroCliLabel(status: WorkThreadPlanRunStatus): String {
    return when (status) {
        WorkThreadPlanRunStatus.Cancelling -> {
            DiffyBundle.message("workThread.plan.stoppingKiroCli")
        }
        else -> {
            DiffyBundle.message("workThread.plan.stopKiroCli")
        }
    }
}

@Composable
private fun StopKiroCliButton(status: WorkThreadPlanRunStatus, onStop: () -> Unit) {
    val enabled = stopKiroCliEnabled(status = status)
    // Enabled: the theme's normal button text and the Stop icon's own red; disabled: both gray.
    val contentColor = if (enabled) Color.Unspecified else labelDisabledForeground()
    OutlinedButton(
        onClick = onStop,
        enabled = enabled,
        style = rememberBorderedOutlinedButtonStyle(color = warningOrange()),
        modifier = Modifier.fillMaxWidth().pointerHoverIcon(PointerIcon.Hand)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(space = 6.dp)) {
            Icon(key = AllIconsKeys.Run.Stop, contentDescription = null, tint = contentColor)
            Text(
                text = stopKiroCliLabel(status = status),
                color = contentColor,
                fontWeight = FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun PromptFooter(
    state: WorkThreadPlanUiState,
    onSelectModel: (String) -> Unit,
    onSelectEffort: (String) -> Unit,
    onSetMemoryReflection: (Boolean) -> Unit,
    onRetryOptions: () -> Unit
) {
    val info = JewelTheme.globalColors.text.info
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        KiroCliLabel(version = state.kiroCliVersion)
        val selectable = !state.isRunning
        // An expired login found by a turn leaves the options loaded; the selectors are of no use until a new login.
        if (state.isKiroNotLoggedIn) {
            Text(text = DiffyBundle.message("workThread.plan.options.notLoggedIn"), color = JewelTheme.globalColors.text.warning)
            return@Row
        }
        when (state.kiroOptions) {
            KiroCliSessionOptionsState.Loading -> {
                Text(text = DiffyBundle.message("workThread.plan.options.loading"), color = info)
            }
            KiroCliSessionOptionsState.NeedsUpdate -> {
                Text(
                    text = DiffyBundle.message("workThread.plan.options.updateKiroCli"),
                    color = JewelTheme.globalColors.text.warning
                )
            }
            KiroCliSessionOptionsState.NotLoggedIn -> {
                Text(text = DiffyBundle.message("workThread.plan.options.notLoggedIn"), color = JewelTheme.globalColors.text.warning)
            }
            KiroCliSessionOptionsState.Unavailable -> {
                Text(text = DiffyBundle.message("workThread.plan.options.unavailable"), color = info)
                Link(text = DiffyBundle.message("workThread.plan.options.retry"), onClick = onRetryOptions)
            }
            is KiroCliSessionOptionsState.Loaded -> {
                val model = state.selectedModel
                ModelSelector(models = state.models, selected = model, enabled = selectable, onSelect = onSelectModel)
                if (model != null && model.effortLevels.isNotEmpty()) {
                    EffortSelector(levels = model.effortLevels, selected = state.selectedEffort, enabled = selectable, onSelect = onSelectEffort)
                }
                val memoryReflection = state.memoryReflection
                if (memoryReflection != null) {
                    MemoryReflectionToggle(enabled = memoryReflection, selectable = selectable, onSelect = onSetMemoryReflection)
                }
            }
        }
    }
}

/** The Kiro icon with the kiro-cli version after it, or the icon alone when the version is not known; the name shows on hover. */
@Composable
private fun KiroCliLabel(version: String?) {
    DiffyTooltip(tooltip = { Text(text = kiroCliLabelTooltip(version = version)) }) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Icon(key = DiffyPluginIcons.kiro, contentDescription = DiffyBundle.message("workThread.plan.agent"))
            val text = kiroCliLabelText(version = version)
            if (text != null) {
                Text(text = text, color = JewelTheme.globalColors.text.info, maxLines = 1)
            }
        }
    }
}

/** The footer text next to the Kiro icon: the kiro-cli version, or null when it is not known. */
internal fun kiroCliLabelText(version: String?): String? {
    if (version == null) {
        return null
    }
    return DiffyBundle.message("workThread.plan.agent.version", version)
}

/** The hover text of the Kiro icon and version: "kiro-cli" with the version when it is known. */
internal fun kiroCliLabelTooltip(version: String?): String {
    if (version == null) {
        return DiffyBundle.message("workThread.plan.agent")
    }
    return DiffyBundle.message("workThread.plan.agent.tooltip", version)
}

@Composable
private fun ModelSelector(models: List<KiroCliModel>, selected: KiroCliModel?, enabled: Boolean, onSelect: (String) -> Unit) {
    FooterSelector(
        text = selected?.name ?: DiffyBundle.message("workThread.plan.model.none"),
        color = Color.Unspecified,
        tooltip = DiffyBundle.message("workThread.plan.model.tooltip"),
        enabled = enabled
    ) { close ->
        models.forEach { model ->
            selectableItem(
                selected = model.id == selected?.id,
                onClick = {
                    close()
                    onSelect(model.id)
                }
            ) {
                Text(text = model.name)
            }
        }
    }
}

@Composable
private fun EffortSelector(levels: List<String>, selected: String?, enabled: Boolean, onSelect: (String) -> Unit) {
    FooterSelector(
        text = effortLabel(level = selected ?: levels.first()),
        color = JewelTheme.globalColors.text.info,
        tooltip = DiffyBundle.message("workThread.plan.effort.tooltip"),
        enabled = enabled
    ) { close ->
        levels.forEach { level ->
            selectableItem(
                selected = level == selected,
                onClick = {
                    close()
                    onSelect(level)
                }
            ) {
                Text(text = effortLabel(level = level))
            }
        }
    }
}

/**
 * A brain icon that turns memory reflection on or off with one click: purple while on, gray with a slash while off. It
 * does not react and is dimmed while [selectable] is false (kiro-cli is working); its tooltip names the current state.
 */
@Composable
private fun MemoryReflectionToggle(enabled: Boolean, selectable: Boolean, onSelect: (Boolean) -> Unit) {
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    val label = memoryReflectionLabel(enabled = enabled)
    DiffyTooltip(
        tooltip = {
            Column {
                Text(text = label)
                Text(text = DiffyBundle.message("workThread.plan.memory.tooltip"), color = JewelTheme.globalColors.text.info)
            }
        }
    ) {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(4.dp))
                .background(if (selectable && hovered) actionButtonHoverBackground() else Color.Transparent)
                .then(
                    if (selectable) {
                        Modifier
                            .clickable(interactionSource = interactionSource, indication = null) { onSelect(!enabled) }
                            .pointerHoverIcon(PointerIcon.Hand)
                    } else {
                        Modifier.alpha(DISABLED_SEND_ALPHA)
                    }
                )
                .padding(horizontal = 4.dp, vertical = 2.dp)
        ) {
            Icon(
                key = if (enabled) DiffyPluginIcons.memoryReflectionOn else DiffyPluginIcons.memoryReflectionOff,
                contentDescription = label
            )
        }
    }
}

/** The memory reflection state for the brain's tooltip and screen readers, such as "Memory reflection: On". */
internal fun memoryReflectionLabel(enabled: Boolean): String {
    val value = DiffyBundle.message(if (enabled) "workThread.plan.memory.on" else "workThread.plan.memory.off")
    return DiffyBundle.message("workThread.plan.memory.label", value)
}

/**
 * A text in the prompt footer that opens [menu] in a popup below it, like the selectors under the Air chat input. It
 * does not open while [enabled] is false (kiro-cli is working).
 */
@Composable
private fun FooterSelector(text: String, color: Color, tooltip: String, enabled: Boolean, menu: MenuScope.(close: () -> Unit) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    Box {
        DiffyTooltip(tooltip = { Text(text = tooltip) }, enabled = !open) {
            Text(
                text = text,
                color = color,
                maxLines = 1,
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(if (enabled && (hovered || open)) actionButtonHoverBackground() else Color.Transparent)
                    .then(
                        if (enabled) {
                            Modifier
                                .clickable(interactionSource = interactionSource, indication = null) { open = !open }
                                .pointerHoverIcon(PointerIcon.Hand)
                        } else {
                            Modifier.alpha(DISABLED_SEND_ALPHA)
                        }
                    )
                    .padding(horizontal = 4.dp, vertical = 2.dp)
            )
        }
        if (open && enabled) {
            PopupMenu(
                onDismissRequest = { _ ->
                    open = false
                    true
                },
                horizontalAlignment = Alignment.Start
            ) {
                menu { open = false }
            }
        }
    }
}

/** The prompt's placeholder for the current step. */
private fun promptPlaceholder(state: WorkThreadPlanUiState): String {
    val key = when (state.promptPurpose) {
        WorkThreadTurnKind.Plan -> {
            "workThread.plan.prompt.placeholder"
        }
        WorkThreadTurnKind.Clarify -> {
            "workThread.clarify.prompt.placeholder"
        }
        WorkThreadTurnKind.Implement -> {
            if (state.isImplemented || state.allStepsImplemented) {
                "workThread.implemented.prompt.placeholder"
            } else {
                "workThread.implement.prompt.placeholder"
            }
        }
    }
    return DiffyBundle.message(key)
}

/** The prompt's second placeholder line, "Press <shortcut> for a new line". */
internal fun newLineHintText(shortcut: String): String {
    return DiffyBundle.message("workThread.plan.prompt.newLineHint", shortcut)
}

/** The prompt's second placeholder line when Kiro skills exist, "Press <shortcut> for a new line, / for Kiro skills". */
internal fun newLineAndSkillsHintText(shortcut: String): String {
    return DiffyBundle.message("workThread.plan.prompt.newLineAndSkillsHint", shortcut)
}

/** The Send button's tooltip, "Send (<shortcut>)". */
internal fun sendTooltipText(shortcut: String): String {
    return DiffyBundle.message("workThread.plan.send", shortcut)
}

/** Shift+Enter written the way the IDE shows shortcuts on this OS (`⇧⏎` on macOS, `Shift+Enter` elsewhere). */
private fun newLineShortcutText(): String {
    return KeymapUtil.getKeystrokeText(KeyStroke.getKeyStroke(AwtKeyEvent.VK_ENTER, InputEvent.SHIFT_DOWN_MASK))
}

/** Enter written the way the IDE shows shortcuts on this OS (`⏎` on macOS, `Enter` elsewhere). */
internal fun sendShortcutText(): String {
    return KeymapUtil.getKeystrokeText(KeyStroke.getKeyStroke(AwtKeyEvent.VK_ENTER, 0))
}

/** The label of a `kiro-cli` effort level: the known levels have names, others are shown as they are. */
internal fun effortLabel(level: String): String {
    return when (level) {
        "none" -> DiffyBundle.message("workThread.plan.effort.none")
        "low" -> DiffyBundle.message("workThread.plan.effort.low")
        "medium" -> DiffyBundle.message("workThread.plan.effort.medium")
        "high" -> DiffyBundle.message("workThread.plan.effort.high")
        "xhigh" -> DiffyBundle.message("workThread.plan.effort.xhigh")
        "max" -> DiffyBundle.message("workThread.plan.effort.max")
        else -> level
    }
}

// Focuses the prompt only while Specy is the active tool window, so focus is never taken from an editor.
// Returns true when the request was made.
private fun focusPromptIfAllowed(focusRequester: FocusRequester, allowed: Boolean, reason: String): Boolean {
    if (!allowed) {
        LOG.debug("Specy is not the active tool window; the prompt was not focused ($reason)")
        return false
    }
    return runCatching { focusRequester.requestFocus() }
        .onSuccess { LOG.debug("Focused the Specy prompt: $reason") }
        .onFailure { failure -> LOG.debug("Could not focus the Specy prompt ($reason): ${failure.message}") }
        .isSuccess
}

// The tool window or the Swing host may not be ready when the prompt appears, so the request is retried briefly.
private suspend fun focusPromptWithRetry(focusRequester: FocusRequester, canTakeFocus: () -> Boolean, isFocused: () -> Boolean, reason: String) {
    var attempt = 0
    while (true) {
        val delayMillis = nextFocusAttemptDelayMillis(attempt = attempt) ?: break
        delay(delayMillis)
        attempt++
        val requested = focusPromptIfAllowed(focusRequester = focusRequester, allowed = canTakeFocus(), reason = reason)
        if (requested) {
            // Give Compose a moment to report the focus before deciding whether to retry.
            delay(FOCUS_SETTLE_MILLIS)
            if (isFocused()) {
                LOG.debug("The Specy prompt is focused after $attempt attempt(s): $reason")
                return
            }
        }
    }
    LOG.info("The Specy prompt was not focused after $attempt attempt(s): $reason")
}

private const val FOCUS_SETTLE_MILLIS = 20L

private val LOG = logger<KiroPlanPromptLogCategory>()

// Names the log category of this file's composables.
private class KiroPlanPromptLogCategory