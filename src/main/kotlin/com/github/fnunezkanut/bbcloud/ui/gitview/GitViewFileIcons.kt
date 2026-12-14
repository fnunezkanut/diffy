@file:Suppress("ktlint:standard:function-naming")

package com.github.fnunezkanut.bbcloud.ui.gitview

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.github.fnunezkanut.bbcloud.ui.components.DiffyPluginIcons
import com.intellij.ui.JBColor
import org.jetbrains.jewel.bridge.toComposeColor
import org.jetbrains.jewel.ui.component.Icon
import org.jetbrains.jewel.ui.icon.IntelliJIconKey

/**
 * The GitHub style change glyph of [kind]: green added, blue modified, orange deleted, purple renamed, red conflicted.
 * Shared by the pending and the committed file lists. The SVG carries its own color, so the icon has no tint.
 */
@Composable
internal fun FileKindIcon(kind: PendingFileIconKind) {
    Icon(key = fileKindIconKey(kind = kind), contentDescription = null)
}

internal fun fileKindIconKey(kind: PendingFileIconKind): IntelliJIconKey {
    return when (kind) {
        PendingFileIconKind.ADDED -> DiffyPluginIcons.fileAdded
        PendingFileIconKind.MODIFIED -> DiffyPluginIcons.fileModified
        PendingFileIconKind.DELETED -> DiffyPluginIcons.fileDeleted
        PendingFileIconKind.RENAMED -> DiffyPluginIcons.fileRenamed
        PendingFileIconKind.CONFLICTED -> DiffyPluginIcons.fileConflicted
    }
}

/**
 * The text color of a file row, the same hue as its icon (light and dark theme variants as in the SVGs). It is resolved
 * on each call, so a theme switch is picked up on the next recomposition.
 */
internal fun fileKindColor(kind: PendingFileIconKind): Color {
    val color = when (kind) {
        PendingFileIconKind.ADDED -> JBColor(0xFF1A7F37.toInt(), 0xFF3FB950.toInt())
        PendingFileIconKind.MODIFIED -> JBColor(0xFF0969DA.toInt(), 0xFF4493F8.toInt())
        PendingFileIconKind.DELETED -> JBColor(0xFFBC4C00.toInt(), 0xFFF0883E.toInt())
        PendingFileIconKind.RENAMED -> JBColor(0xFF8250DF.toInt(), 0xFFA371F7.toInt())
        PendingFileIconKind.CONFLICTED -> JBColor(0xFFCF222E.toInt(), 0xFFF85149.toInt())
    }
    return color.toComposeColor()
}