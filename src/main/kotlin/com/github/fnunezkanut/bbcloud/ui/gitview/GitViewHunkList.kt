@file:Suppress("ktlint:standard:function-naming")

package com.github.fnunezkanut.bbcloud.ui.gitview

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.git.view.GitDiffHunk
import com.github.fnunezkanut.bbcloud.git.view.GitDiffLineKind
import com.github.fnunezkanut.bbcloud.git.view.GitFileDiff
import com.github.fnunezkanut.bbcloud.git.view.GitStatusEntry
import com.github.fnunezkanut.bbcloud.ui.components.DiffyTooltip
import com.github.fnunezkanut.bbcloud.ui.components.contextHelpForeground
import com.github.fnunezkanut.bbcloud.ui.components.panelBackground
import com.intellij.diff.util.TextDiffType
import com.intellij.openapi.diagnostic.logger
import org.jetbrains.jewel.foundation.theme.JewelTheme
import org.jetbrains.jewel.ui.Orientation
import org.jetbrains.jewel.ui.component.CircularProgressIndicator
import org.jetbrains.jewel.ui.component.Divider
import org.jetbrains.jewel.ui.component.Link
import org.jetbrains.jewel.ui.component.OutlinedButton
import org.jetbrains.jewel.ui.component.Text
import org.jetbrains.jewel.ui.component.VerticallyScrollableContainer
import java.awt.Color as AwtColor

private enum class HunkSide {
    UNSTAGED,
    STAGED
}

/**
 * The hunk panel next to the pending files: the selected file's unstaged hunks with Stage hunk / Discard hunk, and its
 * staged hunks with Unstage hunk. Files whose sides cannot be patched independently (new, deleted, binary, filtered,
 * symlinks and mode-only changes) show whole-file actions instead.
 */
@Composable
internal fun GitViewHunkList(viewModel: GitViewViewModel, actions: GitViewScreenActions) {
    val state = viewModel.state.value
    val entry = state.statusEntries.firstOrNull { candidate -> candidate.path == state.selectedStatusPath }
    Column(modifier = Modifier.fillMaxSize().background(color = panelBackground())) {
        if (entry == null) {
            CenteredMessage(text = DiffyBundle.message("gitView.hunks.noSelection"))
            return@Column
        }
        HunkHeader(entry = entry, actions = actions)
        Divider(orientation = Orientation.Horizontal)
        val fileHunks = state.fileHunks
        when {
            entry.isConflicted -> {
                ConflictedMessage(actions = actions)
            }
            entry.isSubmodule -> {
                CenteredMessage(text = DiffyBundle.message("gitView.hunks.submodule"))
            }
            fileHunks is FileHunksState.Failed -> {
                FailureMessage(message = fileHunks.message, onRetry = viewModel::retryHunks)
            }
            fileHunks is FileHunksState.Loaded && fileHunks.path == entry.path -> {
                HunkSections(
                    entry = entry,
                    fileHunks = fileHunks,
                    actionsEnabled = hunkActionsEnabled(state = state),
                    onStageHunk = { hunk -> actions.onStageHunkRequested(entry.path, hunk) },
                    onUnstageHunk = { hunk -> actions.onUnstageHunkRequested(entry.path, hunk) },
                    onDiscardHunk = { hunk -> actions.onDiscardHunkRequested(entry.path, hunk) },
                    onStageFile = { viewModel.stageFile(path = entry.path) },
                    onUnstageFile = { viewModel.unstageFile(path = entry.path) },
                    onShowDiff = { actions.onShowDiff(entry.path) }
                )
            }
            else -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
        }
    }
}

@Composable
private fun HunkHeader(entry: GitStatusEntry, actions: GitViewScreenActions) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(space = 6.dp)
    ) {
        FileKindIcon(kind = pendingFileIconKind(entry = entry))
        val text = if (entry.originalPath != null) "${entry.originalPath} → ${entry.path}" else entry.path
        MiddleEllipsisText(text = text, color = fileKindColor(kind = pendingFileIconKind(entry = entry)), modifier = Modifier.weight(1f))
        Link(
            text = DiffyBundle.message("gitView.hunks.openDiff"),
            onClick = {
                LOG.info("User opened the diff from the Visual Git hunk panel")
                actions.onShowDiff(entry.path)
            }
        )
    }
}

@Composable
private fun ConflictedMessage(actions: GitViewScreenActions) {
    Column(modifier = Modifier.fillMaxWidth().padding(all = 12.dp), verticalArrangement = Arrangement.spacedBy(space = 8.dp)) {
        Text(text = DiffyBundle.message("gitView.hunks.conflicted"), color = contextHelpForeground())
        if (GitViewPlatformAction.RESOLVE_CONFLICTS in actions.available) {
            Link(
                text = DiffyBundle.message("gitView.files.openMergeTool"),
                onClick = { actions.onPlatformAction(GitViewPlatformAction.RESOLVE_CONFLICTS) }
            )
        }
    }
}

@Composable
private fun FailureMessage(message: String, onRetry: () -> Unit) {
    Column(modifier = Modifier.fillMaxWidth().padding(all = 12.dp), verticalArrangement = Arrangement.spacedBy(space = 8.dp)) {
        Text(text = message, color = contextHelpForeground())
        Link(text = DiffyBundle.message("gitView.hunks.retry"), onClick = onRetry)
    }
}

@Composable
private fun CenteredMessage(text: String) {
    Box(modifier = Modifier.fillMaxSize().padding(all = 12.dp), contentAlignment = Alignment.Center) {
        Text(text = text, color = contextHelpForeground())
    }
}

@Composable
private fun HunkSections(
    entry: GitStatusEntry,
    fileHunks: FileHunksState.Loaded,
    actionsEnabled: Boolean,
    onStageHunk: (GitDiffHunk) -> Unit,
    onUnstageHunk: (GitDiffHunk) -> Unit,
    onDiscardHunk: (GitDiffHunk) -> Unit,
    onStageFile: () -> Unit,
    onUnstageFile: () -> Unit,
    onShowDiff: () -> Unit
) {
    val listState = rememberLazyListState()
    VerticallyScrollableContainer(scrollState = listState, modifier = Modifier.fillMaxSize()) {
        LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
            if (fileHunks.unstaged != null) {
                hunkSide(
                    side = HunkSide.UNSTAGED,
                    entry = entry,
                    diff = fileHunks.unstaged,
                    hasFilter = fileHunks.hasFilter,
                    actionsEnabled = actionsEnabled,
                    onHunkAction = onStageHunk,
                    onDiscardHunk = onDiscardHunk,
                    onFileAction = onStageFile,
                    onShowDiff = onShowDiff
                )
            }
            if (fileHunks.staged != null) {
                hunkSide(
                    side = HunkSide.STAGED,
                    entry = entry,
                    diff = fileHunks.staged,
                    hasFilter = fileHunks.hasFilter,
                    actionsEnabled = actionsEnabled,
                    onHunkAction = onUnstageHunk,
                    onDiscardHunk = null,
                    onFileAction = onUnstageFile,
                    onShowDiff = onShowDiff
                )
            }
        }
    }
}

private fun LazyListScope.hunkSide(
    side: HunkSide,
    entry: GitStatusEntry,
    diff: GitFileDiff,
    hasFilter: Boolean,
    actionsEnabled: Boolean,
    onHunkAction: (GitDiffHunk) -> Unit,
    onDiscardHunk: ((GitDiffHunk) -> Unit)?,
    onFileAction: () -> Unit,
    onShowDiff: () -> Unit
) {
    val scope = hunkActionScope(entry = entry, diff = diff, hasFilter = hasFilter)
    item(key = "section-$side") {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(space = 8.dp)
        ) {
            Text(
                text = DiffyBundle.message(if (side == HunkSide.UNSTAGED) "gitView.hunks.unstaged" else "gitView.hunks.staged"),
                modifier = Modifier.weight(1f)
            )
            if (scope == HunkActionScope.FILE) {
                val label = DiffyBundle.message(if (side == HunkSide.UNSTAGED) "gitView.hunks.stageFile" else "gitView.hunks.unstageFile")
                HunkButton(label = label, enabled = actionsEnabled, onClick = onFileAction)
            }
        }
    }
    when {
        diff.isBinary -> {
            item(key = "binary-$side") { HunkMessage(text = DiffyBundle.message("gitView.hunks.binary"), onShowDiff = onShowDiff) }
        }
        diff.tooLarge -> {
            item(key = "large-$side") { HunkMessage(text = DiffyBundle.message("gitView.hunks.tooLarge"), onShowDiff = onShowDiff) }
        }
        diff.hunks.isEmpty() -> {
            val modeChanged = diff.oldMode != null && diff.newMode != null && diff.oldMode != diff.newMode
            val message = if (modeChanged) {
                DiffyBundle.message("gitView.hunks.modeChanged", diff.oldMode.orEmpty(), diff.newMode.orEmpty())
            } else {
                DiffyBundle.message("gitView.hunks.noLineChanges")
            }
            item(key = "empty-$side") { HunkMessage(text = message, onShowDiff = onShowDiff) }
        }
    }
    itemsIndexed(items = diff.hunks, key = { index, hunk -> "$side-$index-${hunk.oldStart}-${hunk.newStart}" }) { index, hunk ->
        HunkBlock(
            number = index + 1,
            side = side,
            hunk = hunk,
            scope = scope,
            actionsEnabled = actionsEnabled,
            onHunkAction = onHunkAction,
            onDiscardHunk = onDiscardHunk,
            onShowDiff = onShowDiff
        )
    }
}

@Composable
private fun HunkMessage(text: String, onShowDiff: () -> Unit) {
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
        Text(text = text, color = contextHelpForeground())
        Link(text = DiffyBundle.message("gitView.hunks.openDiff"), onClick = onShowDiff)
    }
}

@Composable
private fun HunkBlock(
    number: Int,
    side: HunkSide,
    hunk: GitDiffHunk,
    scope: HunkActionScope,
    actionsEnabled: Boolean,
    onHunkAction: (GitDiffHunk) -> Unit,
    onDiscardHunk: ((GitDiffHunk) -> Unit)?,
    onShowDiff: () -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().background(color = actionHunkHeaderBackground()).padding(horizontal = 8.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(space = 8.dp)
        ) {
            val range = hunkTitleRange(hunk = hunk)
            Text(
                text = DiffyBundle.message("gitView.hunks.title", number, range.first, range.last),
                color = contextHelpForeground(),
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (scope == HunkActionScope.HUNK) {
                HunkButton(
                    label = DiffyBundle.message(if (side == HunkSide.UNSTAGED) "gitView.hunks.stage" else "gitView.hunks.unstage"),
                    enabled = actionsEnabled,
                    onClick = { onHunkAction(hunk) }
                )
                if (onDiscardHunk != null) {
                    HunkButton(
                        label = DiffyBundle.message("gitView.hunks.discard"),
                        enabled = actionsEnabled,
                        onClick = { onDiscardHunk(hunk) }
                    )
                }
            }
        }
        val scrollState = rememberScrollState()
        val shown = hunk.lines.take(MAX_RENDERED_LINES_PER_HUNK)
        HunkLines(hunk = hunk, lines = shown, scrollState = scrollState)
        if (hunk.lines.size > shown.size) {
            Text(
                text = DiffyBundle.message("gitView.hunks.moreLines", hunk.lines.size - shown.size),
                color = contextHelpForeground(),
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
            )
        }
    }
}

@Composable
private fun HunkLines(
    hunk: GitDiffHunk,
    lines: List<com.github.fnunezkanut.bbcloud.git.view.GitDiffLine>,
    scrollState: androidx.compose.foundation.ScrollState
) {
    val colors = rememberHunkColors()
    val textStyle = JewelTheme.editorTextStyle
    var oldLine = hunk.oldStart
    var newLine = hunk.newStart
    Column(modifier = Modifier.fillMaxWidth()) {
        for (line in lines) {
            val oldNumber = when (line.kind) {
                GitDiffLineKind.ADDED -> ""
                else -> oldLine++.toString()
            }
            val newNumber = when (line.kind) {
                GitDiffLineKind.REMOVED -> ""
                else -> newLine++.toString()
            }
            val background = when (line.kind) {
                GitDiffLineKind.ADDED -> colors.added
                GitDiffLineKind.REMOVED -> colors.removed
                GitDiffLineKind.CONTEXT -> Color.Transparent
            }
            val marker = when (line.kind) {
                GitDiffLineKind.ADDED -> "+"
                GitDiffLineKind.REMOVED -> "-"
                GitDiffLineKind.CONTEXT -> " "
            }
            Row(
                modifier = Modifier.fillMaxWidth().background(color = background).padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                LineNumber(text = oldNumber, style = textStyle)
                LineNumber(text = newNumber, style = textStyle)
                Box(modifier = Modifier.weight(1f).horizontalScroll(state = scrollState)) {
                    Text(
                        text = "$marker ${line.text.replace("\t", "    ")}",
                        style = textStyle,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
    }
}

@Composable
private fun LineNumber(text: String, style: androidx.compose.ui.text.TextStyle) {
    Text(
        text = text,
        style = style,
        color = contextHelpForeground(),
        textAlign = TextAlign.End,
        maxLines = 1,
        modifier = Modifier.width(44.dp).padding(end = 8.dp)
    )
}

@Composable
private fun HunkButton(label: String, enabled: Boolean, onClick: () -> Unit) {
    val button: @Composable () -> Unit = {
        OutlinedButton(onClick = onClick, enabled = enabled) {
            Text(text = label)
        }
    }
    if (enabled) {
        button()
    } else {
        DiffyTooltip(tooltip = { Text(text = DiffyBundle.message("gitView.hunks.disabled.busy")) }) { button() }
    }
}

@Composable
private fun actionHunkHeaderBackground(): Color {
    return com.github.fnunezkanut.bbcloud.ui.components.actionButtonHoverBackground()
}

private data class HunkColors(val added: Color, val removed: Color)

@Composable
private fun rememberHunkColors(): HunkColors {
    return remember(JewelTheme.instanceUuid) {
        val added = TextDiffType.INSERTED.getColor(null).toCompose(alpha = BLOCK_ALPHA)
        val removed = TextDiffType.DELETED.getColor(null).toCompose(alpha = BLOCK_ALPHA)
        HunkColors(added = added, removed = removed)
    }
}

private fun AwtColor.toCompose(alpha: Float): Color {
    return Color(red = red, green = green, blue = blue, alpha = (alpha * 255).toInt())
}

private object GitViewHunkListLogCategory

private val LOG = logger<GitViewHunkListLogCategory>()

private const val BLOCK_ALPHA = 0.55f
private const val MAX_RENDERED_LINES_PER_HUNK = 1_000