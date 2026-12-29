@file:Suppress("ktlint:standard:function-naming")
@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.github.fnunezkanut.bbcloud.ui.gitview

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.git.view.GitLogCommit
import com.github.fnunezkanut.bbcloud.git.view.splitCommitMessage
import com.github.fnunezkanut.bbcloud.ui.components.contextHelpForeground
import com.github.fnunezkanut.bbcloud.ui.components.panelBackground
import com.github.fnunezkanut.bbcloud.ui.main.SelectableText
import kotlinx.datetime.TimeZone
import org.jetbrains.jewel.ui.component.Link
import org.jetbrains.jewel.ui.component.Text
import kotlin.time.Clock

private val AVATAR_SIZE = 40.dp
private val LABEL_WIDTH = 72.dp

/**
 * The details of the selected commit under its files: the author's identicon, the subject in bold, the message body
 * and a label and value grid with the hash, parents (links that jump to the parent), author, date, a summary of the files added, removed and edited, and ref labels.
 * Everything but the message body comes from the commit table row, so the grid shows at once while the body loads.
 */
@Composable
internal fun GitViewCommitDetailPanel(viewModel: GitViewViewModel) {
    val state = viewModel.state.value
    val commit = selectedCommit(state = state) ?: return
    val detail = state.commitDetail
    val message = (detail as? CommitDetailState.Loaded)?.detail?.message
    val parts = remember(message, commit.subject) { splitCommitMessage(message = message ?: commit.subject) }
    Row(
        modifier = Modifier
            .fillMaxSize()
            .background(color = panelBackground())
            .verticalScroll(state = rememberScrollState())
            .padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(space = 12.dp)
    ) {
        GitViewIdenticon(email = commit.authorEmail, size = AVATAR_SIZE)
        Column(modifier = Modifier.weight(weight = 1f), verticalArrangement = Arrangement.spacedBy(space = 4.dp)) {
            SelectableText(text = parts.subject.ifEmpty { commit.subject }, fontWeight = FontWeight.Bold)
            if (parts.body.isNotEmpty()) {
                SelectableText(text = parts.body)
            }
            when (detail) {
                is CommitDetailState.Loading -> {
                    Text(text = DiffyBundle.message("gitView.commitDetail.loadingMessage"), color = contextHelpForeground())
                }
                is CommitDetailState.Failed -> {
                    Text(
                        text = DiffyBundle.message("gitView.commitFiles.loadFailed", detail.message),
                        color = contextHelpForeground()
                    )
                }
                else -> {}
            }
            Spacer(modifier = Modifier.height(height = 12.dp))
            DetailGrid(commit = commit, state = state, onParentClicked = { hash -> viewModel.jumpToCommit(hash = hash) })
        }
    }
}

@Composable
private fun DetailGrid(commit: GitLogCommit, state: GitViewUiState, onParentClicked: (String) -> Unit) {
    val formatter = remember { GitViewDateFormatter() }
    val zone = remember { TimeZone.currentSystemDefault() }
    Column(verticalArrangement = Arrangement.spacedBy(space = 4.dp)) {
        DetailRow(labelKey = "gitView.commitDetail.commit") {
            SelectableText(text = "${commit.hash} [${commit.shortHash}]", fontFamily = FontFamily.Monospace)
        }
        if (commit.parents.isNotEmpty()) {
            DetailRow(labelKey = "gitView.commitDetail.parents") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(space = 8.dp)) {
                    commit.parents.forEach { parent ->
                        Link(text = parent.take(GitLogCommit.SHORT_HASH_LENGTH), onClick = { onParentClicked(parent) })
                    }
                }
            }
        }
        DetailRow(labelKey = "gitView.commitDetail.author") {
            SelectableText(text = "${commit.authorName} <${commit.authorEmail}>")
        }
        DetailRow(labelKey = "gitView.commitDetail.date") {
            SelectableText(text = formatter.format(instant = commit.authorTime, now = Clock.System.now(), timeZone = zone))
        }
        val loaded = state.commitDetail as? CommitDetailState.Loaded
        val counts = remember(loaded) {
            if (loaded != null && loaded.hash == commit.hash) commitFileCounts(files = loaded.detail.files) else null
        }
        if (counts != null && (counts.added + counts.removed + counts.edited) > 0) {
            DetailRow(labelKey = "gitView.commitDetail.files") {
                SelectableText(
                    text = DiffyBundle.message("gitView.commitDetail.files.summary", counts.added, counts.removed, counts.edited)
                )
            }
        }
        val rows = remember(
            state.commits,
            state.graphRows,
            state.highlightedCommitHash,
            state.statusEntries,
            state.unpushedHashes,
            state.graphHeadLead,
            state.branchInfo
        ) {
            tableRows(state = state)
        }
        val selectedSegment = remember(rows, state.highlightedCommitHash, state.graphHeadLead, state.branchInfo) {
            selectedSegment(state = state)
        }
        val row = rows.filterIsInstance<CommitTableRow.Commit>().firstOrNull { tableRow -> tableRow.commit.hash == commit.hash }
        val selected = row != null && row.graph.segmentId == selectedSegment
        val chips = refChipsFor(
            commit = commit,
            branchWorktreeStates = state.branchWorktreeStates,
            selected = selected
        )
        if (chips.isNotEmpty()) {
            DetailRow(labelKey = "gitView.commitDetail.labels") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(space = 4.dp), verticalArrangement = Arrangement.spacedBy(space = 4.dp)) {
                    chips.forEach { chip -> GitViewRefChip(chip = chip) }
                }
            }
        }
    }
}

@Composable
private fun DetailRow(labelKey: String, value: @Composable () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(space = 8.dp), verticalAlignment = Alignment.Top) {
        Text(text = DiffyBundle.message(labelKey), color = contextHelpForeground(), textAlign = TextAlign.End, modifier = Modifier.width(width = LABEL_WIDTH))
        value()
    }
}