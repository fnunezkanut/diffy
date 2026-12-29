@file:Suppress("ktlint:standard:function-naming")
@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.github.fnunezkanut.bbcloud.ui.gitview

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
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.git.view.GitCommitFile
import com.github.fnunezkanut.bbcloud.ui.components.contextHelpForeground
import com.github.fnunezkanut.bbcloud.ui.components.panelBackground
import org.jetbrains.jewel.bridge.retrieveColor
import org.jetbrains.jewel.ui.component.CircularProgressIndicator
import org.jetbrains.jewel.ui.component.Link
import org.jetbrains.jewel.ui.component.Text
import org.jetbrains.jewel.ui.component.VerticallyScrollableContainer

/**
 * The files of the selected commit: a GitHub style change icon and the path, both in the color of the change, one row per file, like the
 * pending files list but without checkboxes. Up and Down move the selection, Enter and a double click open the commit
 * diff of the file.
 */
@Composable
internal fun GitViewCommitFileList(viewModel: GitViewViewModel, actions: GitViewScreenActions) {
    val state = viewModel.state.value
    when (val detail = state.commitDetail) {
        CommitDetailState.None -> {
            Box(modifier = Modifier.fillMaxSize())
        }
        is CommitDetailState.Loading -> {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        }
        is CommitDetailState.Failed -> {
            FailedMessage(message = detail.message, onRetry = viewModel::retryCommitDetail)
        }
        is CommitDetailState.Loaded -> {
            if (detail.detail.files.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(text = DiffyBundle.message("gitView.commitFiles.empty"), color = contextHelpForeground())
                }
            } else {
                CommitFileRows(files = detail.detail.files, selectedPath = state.selectedCommitFilePath, viewModel = viewModel, actions = actions)
            }
        }
    }
}

@Composable
private fun FailedMessage(message: String, onRetry: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(all = 8.dp),
        verticalArrangement = Arrangement.spacedBy(space = 6.dp, alignment = Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(text = DiffyBundle.message("gitView.commitFiles.loadFailed", message), color = contextHelpForeground())
        Link(text = DiffyBundle.message("gitView.commitFiles.retry"), onClick = onRetry)
    }
}

@Composable
private fun CommitFileRows(files: List<GitCommitFile>, selectedPath: String?, viewModel: GitViewViewModel, actions: GitViewScreenActions) {
    val focusRequester = remember { FocusRequester() }
    val selectedBackground = retrieveColor(key = "List.selectionBackground", default = panelBackground())
    val listState = rememberLazyListState()
    VerticallyScrollableContainer(scrollState = listState, modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .focusRequester(focusRequester)
                .focusable()
                .onKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                    val current = files.indexOfFirst { file -> file.path == selectedPath }
                    when (event.key) {
                        Key.DirectionDown -> {
                            files.getOrNull((current + 1).coerceAtMost(files.lastIndex))?.let { file ->
                                viewModel.selectCommitFile(path = file.path)
                            }
                        }
                        Key.DirectionUp -> {
                            files.getOrNull((current - 1).coerceAtLeast(0))?.let { file -> viewModel.selectCommitFile(path = file.path) }
                        }
                        Key.Enter -> {
                            selectedPath?.let { path -> actions.onShowCommitDiff(path) }
                        }
                        else -> {
                            return@onKeyEvent false
                        }
                    }
                    true
                }
        ) {
            items(items = files, key = { file -> file.path }) { file ->
                val selected = file.path == selectedPath
                val kind = committedFileIconKind(file = file)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(color = if (selected) selectedBackground else panelBackground())
                        .combinedClickable(
                            onClick = {
                                focusRequester.requestFocus()
                                viewModel.selectCommitFile(path = file.path)
                            },
                            onDoubleClick = {
                                viewModel.selectCommitFile(path = file.path)
                                actions.onShowCommitDiff(file.path)
                            }
                        )
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(space = 6.dp)
                ) {
                    FileKindIcon(kind = kind)
                    val text = if (file.originalPath != null) "${file.originalPath} → ${file.path}" else file.path
                    MiddleEllipsisText(text = text, color = fileKindColor(kind = kind), modifier = Modifier.weight(1f))
                }
            }
        }
    }
}