@file:Suppress("ktlint:standard:function-naming")

package com.github.fnunezkanut.bbcloud.ui.gitview

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.intellij.ui.JBColor
import org.jetbrains.jewel.bridge.toComposeColor
import org.jetbrains.jewel.ui.component.Text

/** The text of the Commit badge: the exact count, or null when there is nothing to commit. */
internal fun commitBadgeText(uncommittedCount: Int): String? {
    if (uncommittedCount <= 0) {
        return null
    }
    return uncommittedCount.toString()
}

/** The fill of the Commit badge: the same blue as the circled-plus glyph (`#3574F0` light, `#548AF7` dark). */
internal fun commitBadgeBackground(): Color {
    return JBColor(0x3574F0, 0x548AF7).toComposeColor()
}

/** The text color of the Commit badge. */
internal fun commitBadgeForeground(): Color {
    return Color.White
}

/** A small blue pill with the number of uncommitted files. It grows horizontally for longer numbers. */
@Composable
internal fun CommitBadge(text: String, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .clip(shape = RoundedCornerShape(percent = 50))
            .background(color = commitBadgeBackground())
            .defaultMinSize(minWidth = 14.dp, minHeight = 14.dp)
            .padding(horizontal = 3.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text = text, color = commitBadgeForeground(), fontSize = 10.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}