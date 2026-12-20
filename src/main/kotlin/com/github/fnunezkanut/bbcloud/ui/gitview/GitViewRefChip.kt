@file:Suppress("ktlint:standard:function-naming")

package com.github.fnunezkanut.bbcloud.ui.gitview

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.jetbrains.jewel.foundation.theme.JewelTheme
import org.jetbrains.jewel.ui.component.Icon
import org.jetbrains.jewel.ui.component.Text
import org.jetbrains.jewel.ui.icons.AllIconsKeys

private const val MAX_CHIP_CHARS = 40

/**
 * The fill of a ref chip: green for main branches, purple for the selected branch, otherwise blue for local branches
 * and tags, teal for remote branches, and grey for remote HEADs.
 */
@Composable
private fun chipColor(chip: RefChip): Color {
    val dark = JewelTheme.isDark
    return when (chip.tint) {
        RefChipTint.TRUNK -> {
            if (dark) Color(0xFF2E5A37) else Color(0xFFDDF0E1)
        }
        RefChipTint.SELECTED -> {
            if (dark) Color(0xFF4E2D5E) else Color(0xFFEADCF2)
        }
        RefChipTint.DEFAULT -> {
            when (chip.kind) {
                RefChipKind.HEAD, RefChipKind.LOCAL_BRANCH -> if (dark) Color(0xFF2B4F8F) else Color(0xFFD4E2FA)
                RefChipKind.TAG -> if (dark) Color(0xFF3A4A6B) else Color(0xFFE1E6F2)
                RefChipKind.REMOTE_BRANCH -> if (dark) Color(0xFF1F5A5F) else Color(0xFFD2EFF0)
                RefChipKind.REMOTE_HEAD -> if (dark) Color(0xFF45484D) else Color(0xFFE6E6E6)
            }
        }
    }
}

/** One ref label in the Description column, with a lock when another worktree has the branch checked out. */
@Composable
internal fun GitViewRefChip(chip: RefChip) {
    Row(
        modifier = Modifier
            .background(color = chipColor(chip = chip), shape = RoundedCornerShape(size = 3.dp))
            .padding(horizontal = 4.dp, vertical = 1.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(space = 2.dp)
    ) {
        val icon = when (chip.kind) {
            RefChipKind.TAG -> AllIconsKeys.Nodes.Tag
            else -> AllIconsKeys.Vcs.Branch
        }
        Icon(key = icon, contentDescription = null, modifier = Modifier.size(size = 12.dp))
        Text(
            text = middleEllipsis(name = chip.label, maxChars = MAX_CHIP_CHARS),
            fontWeight = if (chip.isHead) FontWeight.Bold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (chip.isLockedByOtherWorktree) {
            Icon(key = AllIconsKeys.Nodes.Locked, contentDescription = null, modifier = Modifier.size(size = 12.dp))
        }
    }
}