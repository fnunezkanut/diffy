@file:Suppress("ktlint:standard:function-naming")

package com.github.fnunezkanut.bbcloud.ui.gitview

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.git.view.GitCommitAuthor
import com.github.fnunezkanut.bbcloud.ui.components.DiffyPluginIcons
import com.github.fnunezkanut.bbcloud.ui.components.DiffyTooltip
import com.github.fnunezkanut.bbcloud.ui.components.RoundedBadge
import com.github.fnunezkanut.bbcloud.ui.components.actionButtonHoverBackground
import com.github.fnunezkanut.bbcloud.ui.components.contextHelpForeground
import com.github.fnunezkanut.bbcloud.ui.components.panelBackground
import org.jetbrains.jewel.ui.component.Checkbox
import org.jetbrains.jewel.ui.component.CircularProgressIndicator
import org.jetbrains.jewel.ui.component.DefaultButton
import org.jetbrains.jewel.ui.component.Icon
import org.jetbrains.jewel.ui.component.IconButton
import org.jetbrains.jewel.ui.component.Text
import org.jetbrains.jewel.ui.component.TextArea
import org.jetbrains.jewel.ui.icons.AllIconsKeys

private val COMMIT_MESSAGE_MIN_HEIGHT = 40.dp

/**
 * The commit panel under the pending files: the author line, a multi-line message, and a bottom row with the push
 * checkbox and the Commit button. It commits what is staged and has no Cancel button.
 */
@Composable
internal fun GitViewCommitPanel(viewModel: GitViewViewModel, onAuthorSettings: () -> Unit) {
    val state = viewModel.state.value
    val field = remember { TextFieldState(initialText = state.commitMessage) }
    val sync = remember { CommitMessageFieldSync(initial = state.commitMessage) }
    LaunchedEffect(field) {
        snapshotFlow { field.text.toString() }.collect { text ->
            val message = sync.fromField(text = text)
            if (message != null) {
                viewModel.setCommitMessage(message = message)
            }
        }
    }
    LaunchedEffect(state.commitMessage) {
        val incoming = sync.fromState(message = state.commitMessage)
        if (incoming != null) {
            field.setTextAndPlaceCursorAtEnd(incoming)
        }
    }
    val onCommit: () -> Unit = {
        flushCommitMessage(field = field, sync = sync, viewModel = viewModel)
        viewModel.commit()
    }
    Column(
        modifier = Modifier.fillMaxSize().background(color = panelBackground()).padding(horizontal = 8.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(space = 6.dp)
    ) {
        AuthorRow(
            author = state.commitAuthor,
            settingsEnabled = commitAuthorSettingsAvailable(state = state),
            onAuthorSettings = onAuthorSettings
        )
        Box(modifier = Modifier.fillMaxWidth().weight(weight = 1f).heightIn(min = COMMIT_MESSAGE_MIN_HEIGHT)) {
            TextArea(
                state = field,
                modifier = Modifier
                    .fillMaxSize()
                    .onPreviewKeyEvent { event ->
                        commitShortcut(event = event, field = field, sync = sync, viewModel = viewModel)
                    },
                enabled = !state.commitInProgress && !state.commitMessageGenerating,
                placeholder = { Text(text = DiffyBundle.message("gitView.commit.message.placeholder")) }
            )
            if (state.kiroCommitMessageAvailable) {
                GenerateWithKiroButton(
                    generating = state.commitMessageGenerating,
                    enabled = commitMessageGenerationEnabled(state = state),
                    nothingStaged = stagedFileCount(state = state) == 0,
                    onClick = viewModel::generateCommitMessage,
                    modifier = Modifier.align(alignment = Alignment.TopEnd).padding(top = 4.dp, end = 4.dp)
                )
            }
        }
        BottomRow(viewModel = viewModel, onCommit = onCommit)
    }
}

/**
 * Sends the field's latest text to the view model before a commit. `snapshotFlow` emits asynchronously, so without
 * this a Cmd/Ctrl+Enter or Commit button press in the same frame as the last keystroke would commit a stale message.
 */
private fun flushCommitMessage(field: TextFieldState, sync: CommitMessageFieldSync, viewModel: GitViewViewModel) {
    val message = sync.fromField(text = field.text.toString())
    if (message != null) {
        viewModel.setCommitMessage(message = message)
    }
}

private fun commitShortcut(
    event: androidx.compose.ui.input.key.KeyEvent,
    field: TextFieldState,
    sync: CommitMessageFieldSync,
    viewModel: GitViewViewModel
): Boolean {
    val isCommitKey = event.type == KeyEventType.KeyDown && event.key == Key.Enter && (event.isMetaPressed || event.isCtrlPressed)
    if (isCommitKey) {
        flushCommitMessage(field = field, sync = sync, viewModel = viewModel)
        viewModel.commit()
    }
    return isCommitKey
}

/**
 * The icon-only "Generate commit message with Kiro" button in the message box's top-right corner. While Kiro writes,
 * it shows a spinner and a click stops the request.
 */
@Composable
private fun GenerateWithKiroButton(generating: Boolean, enabled: Boolean, nothingStaged: Boolean, onClick: () -> Unit, modifier: Modifier) {
    val label = when {
        generating -> DiffyBundle.message("gitView.commit.kiro.stop")
        !enabled && nothingStaged -> DiffyBundle.message("gitView.commit.kiro.nothingStaged")
        else -> DiffyBundle.message("gitView.commit.kiro.generate")
    }
    DiffyTooltip(tooltip = { Text(text = label) }, modifier = modifier) {
        IconButton(onClick = onClick, enabled = enabled) {
            if (generating) {
                CircularProgressIndicator()
            } else {
                Icon(key = DiffyPluginIcons.kiro, contentDescription = label)
            }
        }
    }
}

@Composable
private fun AuthorRow(author: GitCommitAuthor?, settingsEnabled: Boolean, onAuthorSettings: () -> Unit) {
    val label = commitAuthorLabel(author = author)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(space = 6.dp)) {
        Icon(key = AllIconsKeys.General.User, contentDescription = null)
        if (label != null) {
            Text(text = label, fontWeight = FontWeight.Bold)
            if (author?.repositoryOverride == true) {
                RepositoryOverridePill()
            }
        } else if (author != null) {
            Text(text = DiffyBundle.message("gitView.commit.author.missing"), color = contextHelpForeground())
        }
        if (author != null) {
            DiffyTooltip(tooltip = { Text(text = DiffyBundle.message("gitView.commit.author.settings.tooltip")) }) {
                IconButton(onClick = onAuthorSettings, enabled = settingsEnabled) {
                    Icon(
                        key = AllIconsKeys.General.Settings,
                        contentDescription = DiffyBundle.message("gitView.commit.author.settings.tooltip")
                    )
                }
            }
        }
    }
}

/** A gray marker that the author comes from this repository's config rather than the global git identity. */
@Composable
private fun RepositoryOverridePill() {
    val muted = contextHelpForeground()
    RoundedBadge(
        text = DiffyBundle.message("gitView.commit.author.repositoryOverride"),
        fillColor = actionButtonHoverBackground(),
        outlineColor = muted.copy(alpha = 0.45f),
        contentColor = muted,
        maxLines = 1
    )
}

@Composable
private fun BottomRow(viewModel: GitViewViewModel, onCommit: () -> Unit) {
    val state = viewModel.state.value
    val target = pushTarget(state = state)
    val pushAllowed = pushAllowed(state = state)
    val blocker = commitBlocker(state = state)
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(space = 12.dp)
    ) {
        if (target != null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(space = 6.dp)) {
                Checkbox(
                    checked = state.pushAfterCommit && pushAllowed,
                    onCheckedChange = viewModel::setPushAfterCommit,
                    enabled = pushAllowed && !state.commitInProgress
                )
                Text(text = DiffyBundle.message("gitView.commit.push", target.label))
            }
        }
        Spacer(modifier = Modifier.weight(weight = 1f))
        val hint = commitHint(blocker = blocker, stagedCount = stagedFileCount(state = state))
        if (hint != null) {
            Text(text = hint, color = contextHelpForeground())
        }
        if (state.commitInProgress) {
            CircularProgressIndicator()
        }
        DefaultButton(onClick = onCommit, enabled = blocker == null) {
            Text(text = DiffyBundle.message("gitView.commit.button"))
        }
    }
}

/** The text left of the Commit button: the blocking reason, else the number of staged files when there are any. */
private fun commitHint(blocker: CommitBlocker?, stagedCount: Int): String? {
    val key = hintKey(blocker = blocker)
    return when {
        key != null -> DiffyBundle.message(key)
        stagedCount > 0 -> DiffyBundle.message("gitView.commit.hint.staged", stagedCount)
        else -> null
    }
}

private fun hintKey(blocker: CommitBlocker?): String? {
    return when (blocker) {
        CommitBlocker.NOTHING_STAGED -> "gitView.commit.hint.nothingStaged"
        CommitBlocker.CONFLICTS -> "gitView.commit.hint.conflicts"
        CommitBlocker.REBASING -> "gitView.commit.hint.rebasing"
        CommitBlocker.NO_AUTHOR -> "gitView.commit.hint.noAuthor"
        CommitBlocker.IN_PROGRESS, CommitBlocker.EMPTY_MESSAGE, null -> null
    }
}