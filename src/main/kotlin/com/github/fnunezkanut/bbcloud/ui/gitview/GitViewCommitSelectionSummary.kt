@file:Suppress("ktlint:standard:function-naming")

package com.github.fnunezkanut.bbcloud.ui.gitview

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.ui.components.contextHelpForeground
import org.jetbrains.jewel.ui.component.Text

/**
 * The bottom area while a Shift+click range has at least two commits: a count and the oldest and newest short hashes.
 * The commit detail panel is hidden for a range (see [multiCommitSelectionVisible]).
 */
@Composable
internal fun GitViewCommitSelectionSummary(viewModel: GitViewViewModel) {
    val commits = selectedCommits(state = viewModel.state.value)
    if (commits.isEmpty()) {
        return
    }
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Text(
            text = DiffyBundle.message("gitView.selection.count", commits.size),
            fontWeight = FontWeight.Bold
        )
        Text(
            text = DiffyBundle.message(
                "gitView.selection.range",
                commits.last().shortHash,
                commits.first().shortHash
            ),
            color = contextHelpForeground(),
            modifier = Modifier.padding(top = 4.dp)
        )
    }
}