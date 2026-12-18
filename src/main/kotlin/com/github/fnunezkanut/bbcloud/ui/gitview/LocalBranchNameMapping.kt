@file:Suppress("ktlint:standard:function-naming")

package com.github.fnunezkanut.bbcloud.ui.gitview

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.git.view.GitRefEntry
import com.github.fnunezkanut.bbcloud.git.view.GitRefKind
import com.github.fnunezkanut.bbcloud.ui.components.DiffyPluginIcons
import com.github.fnunezkanut.bbcloud.ui.components.actionButtonHoverBackground
import com.github.fnunezkanut.bbcloud.ui.components.labelForeground
import org.jetbrains.jewel.ui.component.Icon
import org.jetbrains.jewel.ui.component.Text
import org.jetbrains.jewel.ui.icons.AllIconsKeys

/** The local and configured upstream remote-branch names to show when they differ. */
internal data class LocalBranchNameMapping(val localName: String, val remoteName: String)

/**
 * Returns the local-to-remote name mapping for [ref], or null when both names match, no remote upstream is configured,
 * or the configured upstream has disappeared. The upstream remote name is only validated; the displayed remote name is
 * the branch path on that remote, without the `remote/` prefix.
 */
internal fun localBranchNameMapping(ref: GitRefEntry): LocalBranchNameMapping? {
    if (ref.kind != GitRefKind.LOCAL || ref.upstreamGone) {
        return null
    }
    if (ref.upstreamRemote.isNullOrBlank() || ref.upstreamRemote == ".") {
        return null
    }
    val upstreamBranch = ref.upstreamBranch?.takeIf { branch -> branch.isNotBlank() } ?: return null
    if (upstreamBranch == ref.shortName) {
        return null
    }
    return LocalBranchNameMapping(localName = ref.shortName, remoteName = upstreamBranch)
}

/**
 * The name mapping of the branch checked out in this repository, or null when HEAD is detached or the current branch
 * has no differently named remote upstream (see [localBranchNameMapping]).
 */
internal fun currentBranchNameMapping(state: GitViewUiState): LocalBranchNameMapping? {
    val current = state.refs.firstOrNull { ref -> ref.kind == GitRefKind.LOCAL && ref.isHead } ?: return null
    return localBranchNameMapping(ref = current)
}

/**
 * The gray, non-interactive full-width banner at the top of the `visual.git` header, above the toolbar. It names the
 * local branch alias that is checked out and the `origin/` remote branch it tracks.
 */
@Composable
internal fun LocalBranchNameMappingBanner(mapping: LocalBranchNameMapping) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(color = actionButtonHoverBackground())
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(space = 4.dp)
    ) {
        Icon(key = AllIconsKeys.General.Information, contentDescription = null)
        Text(
            text = DiffyBundle.message("gitView.header.branch.alias", mapping.localName),
            color = labelForeground(),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(weight = 1f, fill = false)
        )
        Icon(
            key = DiffyPluginIcons.linkChain,
            contentDescription = null,
            modifier = Modifier.size(size = 14.dp)
        )
        Text(
            text = DiffyBundle.message("gitView.header.branch.alias.remote", mapping.remoteName),
            color = labelForeground(),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(weight = 1f, fill = false)
        )
    }
}