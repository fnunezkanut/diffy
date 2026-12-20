@file:Suppress("ktlint:standard:function-naming")

package com.github.fnunezkanut.bbcloud.ui.gitview

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.ui.components.DiffyTooltip
import com.github.fnunezkanut.bbcloud.ui.main.PullRequestChangesScreen
import org.jetbrains.jewel.ui.component.Icon
import org.jetbrains.jewel.ui.component.OutlinedButton
import org.jetbrains.jewel.ui.component.Text
import org.jetbrains.jewel.ui.icons.AllIconsKeys

/**
 * The Branch Comparison tool window: a header line with the Refresh Branch Comparison button, and below it the same
 * file tree as the PR Changes tool window.
 */
@Composable
internal fun GitViewBranchComparisonScreen(service: GitViewBranchComparisonToolWindowService) {
    val header by service.header
    val refreshing by service.refreshing
    Column(modifier = Modifier.fillMaxSize()) {
        if (header != null) {
            BranchComparisonHeader(header = header.orEmpty(), refreshing = refreshing, onRefresh = service::refresh)
        }
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            PullRequestChangesScreen(filesViewModel = service.viewModel)
        }
    }
}

@Composable
private fun BranchComparisonHeader(header: String, refreshing: Boolean, onRefresh: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        DiffyTooltip(
            tooltip = { Text(text = header) },
            modifier = Modifier.weight(1f)
        ) {
            Text(
                text = header,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        OutlinedButton(onClick = onRefresh, enabled = !refreshing) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(key = AllIconsKeys.Actions.Refresh, contentDescription = null)
                Text(text = DiffyBundle.message("gitView.compareMain.toolWindow.refresh"))
            }
        }
    }
}