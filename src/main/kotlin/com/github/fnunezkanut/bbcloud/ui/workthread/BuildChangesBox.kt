@file:Suppress("ktlint:standard:function-naming")

package com.github.fnunezkanut.bbcloud.ui.workthread

import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.ui.components.DiffyTooltip
import com.github.fnunezkanut.bbcloud.ui.components.addedLinesColor
import com.github.fnunezkanut.bbcloud.ui.components.removedLinesColor
import com.github.fnunezkanut.bbcloud.ui.main.fileIconFor
import com.github.fnunezkanut.bbcloud.workthread.BuildChangedFile
import com.github.fnunezkanut.bbcloud.workthread.BuildChanges
import com.github.fnunezkanut.bbcloud.workthread.BuildFileStatus
import com.intellij.openapi.diagnostic.logger
import org.jetbrains.jewel.foundation.theme.JewelTheme
import org.jetbrains.jewel.ui.Orientation
import org.jetbrains.jewel.ui.component.Divider
import org.jetbrains.jewel.ui.component.Icon
import org.jetbrains.jewel.ui.component.Text
import org.jetbrains.jewel.ui.component.VerticallyScrollableContainer
import org.jetbrains.jewel.ui.icons.AllIconsKeys

/**
 * The files a Specy build added, edited or deleted, in a rounded box above the prompt: a header with the count and a
 * revert icon, then one row per file with its line counts. A click on a row opens that file's diff ([onOpenFile] gets
 * its index in [BuildChanges.files]); the revert icon calls [onRevert]. The list scrolls past [BUILD_CHANGES_MAX_HEIGHT].
 */
@Composable
internal fun BuildChangesBox(changes: BuildChanges, onOpenFile: (Int) -> Unit, onRevert: () -> Unit, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(8.dp)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape = shape)
            .border(width = 1.dp, color = JewelTheme.globalColors.borders.normal, shape = shape)
    ) {
        BuildChangesHeader(count = changes.files.size, onRevert = onRevert)
        Divider(orientation = Orientation.Horizontal, modifier = Modifier.fillMaxWidth())
        val listState = rememberLazyListState()
        val files = changes.files
        VerticallyScrollableContainer(
            scrollState = listState,
            modifier = Modifier.fillMaxWidth().heightIn(max = BUILD_CHANGES_MAX_HEIGHT)
        ) {
            LazyColumn(state = listState, modifier = Modifier.fillMaxWidth()) {
                items(
                    count = files.size,
                    key = { index -> "${files[index].repositoryRoot}:${files[index].path}" }
                ) { index ->
                    BuildChangedFileRow(file = files[index], onClick = { onOpenFile(index) })
                }
            }
        }
    }
}

@Composable
private fun BuildChangesHeader(count: Int, onRevert: () -> Unit) {
    val info = JewelTheme.globalColors.text.info
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(key = AllIconsKeys.Actions.ListFiles, contentDescription = null)
        Text(text = DiffyBundle.message("workThread.buildChanges.title", count))
        Text(text = DiffyBundle.message("workThread.buildChanges.scope"), color = info)
        Spacer(modifier = Modifier.weight(1f))
        DiffyTooltip(tooltip = { Text(text = DiffyBundle.message("workThread.buildChanges.revert.tooltip")) }) {
            Icon(
                key = AllIconsKeys.Actions.Rollback,
                contentDescription = DiffyBundle.message("workThread.buildChanges.revert.tooltip"),
                modifier = Modifier
                    .clickable { onRevert() }
                    .pointerHoverIcon(PointerIcon.Hand)
                    .padding(2.dp)
            )
        }
    }
}

@Composable
private fun BuildChangedFileRow(file: BuildChangedFile, onClick: () -> Unit) {
    val info = JewelTheme.globalColors.text.info
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable {
                LOG.info("User opened a build change diff from the Specy panel")
                onClick()
            }
            .pointerHoverIcon(PointerIcon.Hand)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        val fileIcon = remember(file.fileName) { fileIconFor(fileName = file.fileName) }
        if (fileIcon != null) {
            Image(bitmap = fileIcon, contentDescription = null, modifier = Modifier.size(16.dp), filterQuality = FilterQuality.High)
        } else {
            Icon(key = AllIconsKeys.FileTypes.Any_type, contentDescription = null)
        }
        Box(modifier = Modifier.weight(1f, fill = false)) {
            DiffyTooltip(tooltip = { Text(text = file.displayPath) }) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = file.fileName,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textDecoration = if (file.status == BuildFileStatus.Deleted) TextDecoration.LineThrough else null
                    )
                    if (file.folder.isNotEmpty()) {
                        Text(text = file.folder, color = info, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        BuildFileStatusLabel(status = file.status)
        Spacer(modifier = Modifier.weight(1f))
        BuildFileLineCounts(file = file)
    }
}

@Composable
private fun BuildFileStatusLabel(status: BuildFileStatus) {
    when (status) {
        BuildFileStatus.Deleted -> {
            Text(text = DiffyBundle.message("workThread.buildChanges.deleted"), color = removedLinesColor())
        }

        BuildFileStatus.Added -> {
            Text(text = DiffyBundle.message("workThread.buildChanges.added"), color = addedLinesColor())
        }

        BuildFileStatus.Modified -> {}
    }
}

@Composable
private fun BuildFileLineCounts(file: BuildChangedFile) {
    if (file.isBinary) {
        Text(text = DiffyBundle.message("workThread.buildChanges.binary"), color = JewelTheme.globalColors.text.info)
        return
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (file.linesAdded > 0) {
            Text(text = DiffyBundle.message("main.branch.header.linesAdded", file.linesAdded), color = addedLinesColor())
        }
        if (file.linesRemoved > 0) {
            Text(text = DiffyBundle.message("main.branch.header.linesRemoved", file.linesRemoved), color = removedLinesColor())
        }
    }
}

private val BUILD_CHANGES_MAX_HEIGHT = 240.dp

private val LOG = logger<BuildChangesBoxLogCategory>()

// Names the log category of this file's composables.
private class BuildChangesBoxLogCategory