@file:Suppress("ktlint:standard:function-naming")

package com.github.fnunezkanut.bbcloud.ui.gitview

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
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
import com.github.fnunezkanut.bbcloud.ui.components.DiffyTooltip
import com.github.fnunezkanut.bbcloud.ui.components.contextHelpForeground
import com.github.fnunezkanut.bbcloud.ui.components.panelBackground
import org.jetbrains.jewel.ui.component.Checkbox
import org.jetbrains.jewel.ui.component.CircularProgressIndicator
import org.jetbrains.jewel.ui.component.DefaultButton
import org.jetbrains.jewel.ui.component.Icon
import org.jetbrains.jewel.ui.component.Text
import org.jetbrains.jewel.ui.component.TextArea
import org.jetbrains.jewel.ui.icons.AllIconsKeys

private val COMMIT_MESSAGE_MIN_HEIGHT = 40.dp

/**
 * The commit panel under the pending files: the author line, a multi-line message, and a bottom row with
 * the push and amend checkboxes and the Commit button. It commits what is staged and has no Cancel button.
 */
@Composable
internal fun GitViewCommitPanel(viewModel: GitViewViewModel) {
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
        AuthorRow(label = commitAuthorLabel(author = state.commitAuthor), known = state.commitAuthor != null)
        TextArea(
            state = field,
            modifier = Modifier
                .fillMaxWidth()
                .weight(weight = 1f)
                .heightIn(min = COMMIT_MESSAGE_MIN_HEIGHT)
                .onPreviewKeyEvent { event ->
                    commitShortcut(event = event, field = field, sync = sync, viewModel = viewModel)
                },
            enabled = !state.commitInProgress,
            placeholder = { Text(text = DiffyBundle.message("gitView.commit.message.placeholder")) }
        )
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

@Composable
private fun AuthorRow(label: String?, known: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(space = 6.dp)) {
        Icon(key = AllIconsKeys.General.User, contentDescription = null)
        if (label != null) {
            Text(text = label, fontWeight = FontWeight.Bold)
        } else if (known) {
            Text(text = DiffyBundle.message("gitView.commit.author.missing"), color = contextHelpForeground())
        }
    }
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
            val push: @Composable () -> Unit = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(space = 6.dp)) {
                    Checkbox(
                        checked = state.pushAfterCommit && pushAllowed,
                        onCheckedChange = viewModel::setPushAfterCommit,
                        enabled = pushAllowed && !state.commitInProgress
                    )
                    Text(text = DiffyBundle.message("gitView.commit.push", target.label))
                }
            }
            if (pushAllowed) {
                push()
            } else {
                DiffyTooltip(tooltip = { Text(text = DiffyBundle.message("gitView.commit.push.amendPushed.tooltip")) }) { push() }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(space = 6.dp)) {
            Checkbox(
                checked = state.amendLastCommit,
                onCheckedChange = viewModel::setAmendLastCommit,
                enabled = amendAllowed(state = state) && !state.commitInProgress
            )
            Text(text = DiffyBundle.message("gitView.commit.amend"))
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