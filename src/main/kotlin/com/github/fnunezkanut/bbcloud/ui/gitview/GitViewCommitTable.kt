@file:Suppress("ktlint:standard:function-naming")

package com.github.fnunezkanut.bbcloud.ui.gitview

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.ui.components.contextHelpForeground
import com.github.fnunezkanut.bbcloud.ui.components.panelBackground
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.datetime.TimeZone
import org.jetbrains.jewel.bridge.retrieveColor
import org.jetbrains.jewel.ui.Orientation
import org.jetbrains.jewel.ui.component.Divider
import org.jetbrains.jewel.ui.component.Link
import org.jetbrains.jewel.ui.component.Text
import kotlin.time.Clock

private val ROW_HEIGHT: Dp = 22.dp
private val DATE_WIDTH: Dp = 150.dp
private val COMMIT_WIDTH: Dp = 70.dp
private const val AUTHOR_WEIGHT = 0.25f
private const val DESCRIPTION_WEIGHT = 0.75f
private const val LOAD_MORE_KEY = "load-more"

/**
 * The commit table: Graph, Date, Author, Commit and Description, with the "Uncommitted changes" row first. Clicking a
 * row only highlights it. Up and Down move the highlight. The next page loads when the last row becomes visible.
 */
@Composable
internal fun GitViewCommitTable(viewModel: GitViewViewModel) {
    val state = viewModel.state.value
    val rows = tableRows(state = state)
    val graphWidth = graphColumnWidth(laneCount = rows.maxOfOrNull { row -> row.graph.laneCount } ?: 1)
    val listState = rememberLazyListState()
    val focusRequester = remember { FocusRequester() }
    val formatter = remember { GitViewDateFormatter() }
    val now = Clock.System.now()
    val zone = remember { TimeZone.currentSystemDefault() }
    val selectedBackground = retrieveColor(key = "List.selectionBackground", default = panelBackground())
    val background = panelBackground()

    LaunchedEffect(state.highlightedCommitHash, rows.size) {
        val index = rows.indexOfFirst { row -> row is CommitTableRow.Commit && row.commit.hash == state.highlightedCommitHash }
        val visible = listState.layoutInfo.visibleItemsInfo.map { item -> item.index }
        if (index >= 0 && index !in visible) {
            listState.animateScrollToItem(index = index)
        }
    }
    LaunchedEffect(listState, state.canLoadMore) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.key == LOAD_MORE_KEY }
            .distinctUntilChanged()
            .collect { atEnd ->
                if (atEnd && state.canLoadMore) {
                    viewModel.loadMore()
                }
            }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        HeaderRow(graphWidth = graphWidth)
        Divider(orientation = Orientation.Horizontal)
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .focusRequester(focusRequester)
                .focusable()
                .onKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                    val commitRows = rows.filterIsInstance<CommitTableRow.Commit>()
                    val current = commitRows.indexOfFirst { row -> row.commit.hash == state.highlightedCommitHash }
                    val next = when (event.key) {
                        Key.DirectionDown -> (current + 1).coerceAtMost(commitRows.lastIndex)
                        Key.DirectionUp -> (current - 1).coerceAtLeast(0)
                        else -> return@onKeyEvent false
                    }
                    commitRows.getOrNull(next)?.let { row -> viewModel.highlightCommit(hash = row.commit.hash) }
                    true
                }
        ) {
            itemsIndexed(items = rows, key = { _, row -> row.graph.commitHash }) { _, row ->
                val highlighted = row is CommitTableRow.Commit && row.commit.hash == state.highlightedCommitHash
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(height = ROW_HEIGHT)
                        .background(color = if (highlighted) selectedBackground else background)
                        .clickable {
                            focusRequester.requestFocus()
                            viewModel.highlightCommit(hash = (row as? CommitTableRow.Commit)?.commit?.hash)
                        },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CommitGraphCanvas(row = row.graph, width = graphWidth, background = if (highlighted) selectedBackground else background)
                    when (row) {
                        is CommitTableRow.WorkingTree -> WorkingTreeCells(pendingCount = row.pendingCount)
                        is CommitTableRow.Commit -> CommitCells(
                            row = row,
                            dateText = formatter.format(instant = row.commit.authorTime, now = now, timeZone = zone),
                            state = state
                        )
                    }
                }
            }
            if (state.canLoadMore) {
                item(key = LOAD_MORE_KEY) {
                    Box(modifier = Modifier.fillMaxWidth().padding(all = 6.dp), contentAlignment = Alignment.Center) {
                        if (state.loadingMore) {
                            Text(text = DiffyBundle.message("gitView.commits.loadingMore"), color = contextHelpForeground())
                        } else {
                            Link(text = DiffyBundle.message("gitView.commits.loadMore"), onClick = viewModel::loadMore)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HeaderRow(graphWidth: Dp) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        HeaderText(key = "gitView.column.graph", modifier = Modifier.width(width = graphWidth).padding(start = 4.dp))
        HeaderText(key = "gitView.column.date", modifier = Modifier.width(width = DATE_WIDTH))
        HeaderText(key = "gitView.column.author", modifier = Modifier.weight(weight = AUTHOR_WEIGHT))
        HeaderText(key = "gitView.column.commit", modifier = Modifier.width(width = COMMIT_WIDTH))
        HeaderText(key = "gitView.column.description", modifier = Modifier.weight(weight = DESCRIPTION_WEIGHT))
    }
}

@Composable
private fun HeaderText(key: String, modifier: Modifier) {
    Text(text = DiffyBundle.message(key), fontWeight = FontWeight.Bold, modifier = modifier, maxLines = 1)
}

@Composable
private fun RowScope.WorkingTreeCells(pendingCount: Int) {
    Text(text = "", modifier = Modifier.width(width = DATE_WIDTH))
    Text(text = "", modifier = Modifier.weight(weight = AUTHOR_WEIGHT))
    Text(text = "", modifier = Modifier.width(width = COMMIT_WIDTH))
    Text(
        text = DiffyBundle.message("gitView.commits.uncommitted", pendingCount),
        fontWeight = FontWeight.Bold,
        modifier = Modifier.weight(weight = DESCRIPTION_WEIGHT),
        maxLines = 1
    )
}

@Composable
private fun RowScope.CommitCells(row: CommitTableRow.Commit, dateText: String, state: GitViewUiState) {
    val commit = row.commit
    Text(text = dateText, modifier = Modifier.width(width = DATE_WIDTH), maxLines = 1, overflow = TextOverflow.Ellipsis)
    Text(
        text = "${commit.authorName} <${commit.authorEmail}>",
        modifier = Modifier.weight(weight = AUTHOR_WEIGHT).padding(end = 8.dp),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
    )
    Text(text = commit.shortHash, fontFamily = FontFamily.Monospace, modifier = Modifier.width(width = COMMIT_WIDTH), maxLines = 1)
    Row(
        modifier = Modifier.weight(weight = DESCRIPTION_WEIGHT),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(space = 4.dp)
    ) {
        refChipsFor(commit = commit, branchWorktreeStates = state.branchWorktreeStates).forEach { chip -> GitViewRefChip(chip = chip) }
        Text(text = commit.subject, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}