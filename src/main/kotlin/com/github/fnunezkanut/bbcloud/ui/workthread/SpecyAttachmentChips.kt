@file:Suppress("ktlint:standard:function-naming")

package com.github.fnunezkanut.bbcloud.ui.workthread

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.unit.dp
import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.ui.components.DiffyTooltip
import com.github.fnunezkanut.bbcloud.ui.components.RoundedBadge
import com.github.fnunezkanut.bbcloud.ui.components.actionButtonHoverBackground
import com.github.fnunezkanut.bbcloud.ui.components.contextHelpForeground
import com.github.fnunezkanut.bbcloud.ui.gitview.middleEllipsis
import org.jetbrains.jewel.ui.component.Icon
import org.jetbrains.jewel.ui.component.Text
import org.jetbrains.jewel.ui.icons.AllIconsKeys

private const val CHIP_NAME_MAX_CHARS = 32
private const val CHIP_OUTLINE_ALPHA = 0.45f

/** A gray pill for a file attached to a prompt; removable in the prompt box, clickable in the transcript. */
@Composable
internal fun PromptAttachmentChip(name: String, fullPath: String, isImage: Boolean, onRemove: () -> Unit) {
    val shape = RoundedCornerShape(6.dp)
    val foreground = contextHelpForeground()
    Row(
        modifier = Modifier
            .clip(shape)
            .background(actionButtonHoverBackground())
            .border(width = 1.dp, color = foreground.copy(alpha = CHIP_OUTLINE_ALPHA), shape = shape)
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        DiffyTooltip(tooltip = { Text(text = fullPath) }) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Icon(key = if (isImage) AllIconsKeys.FileTypes.Image else AllIconsKeys.FileTypes.Any_type, contentDescription = null)
                Text(text = middleEllipsis(name = name, maxChars = CHIP_NAME_MAX_CHARS), color = foreground, maxLines = 1)
            }
        }
        val remove = DiffyBundle.message("workThread.plan.attach.remove", name)
        DiffyTooltip(tooltip = { Text(text = remove) }) {
            Icon(
                key = AllIconsKeys.Actions.Close,
                contentDescription = remove,
                modifier = Modifier.clickable { onRemove() }.pointerHoverIcon(PointerIcon.Hand)
            )
        }
    }
}

/** A gray pill under a sent prompt; a click opens the file. */
@Composable
internal fun TranscriptAttachmentChip(path: String, onOpen: () -> Unit) {
    val name = path.substringAfterLast(delimiter = "/").substringAfterLast(delimiter = "\\")
    val foreground = contextHelpForeground()
    DiffyTooltip(tooltip = { Text(text = path) }) {
        RoundedBadge(
            text = middleEllipsis(name = name, maxChars = CHIP_NAME_MAX_CHARS),
            fillColor = actionButtonHoverBackground(),
            outlineColor = foreground.copy(alpha = CHIP_OUTLINE_ALPHA),
            modifier = Modifier.clickable { onOpen() }.pointerHoverIcon(PointerIcon.Hand),
            leadingContent = {
                Icon(key = AllIconsKeys.FileTypes.Any_type, contentDescription = null)
            },
            contentColor = foreground,
            maxLines = 1
        )
    }
}