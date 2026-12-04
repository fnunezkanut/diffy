@file:Suppress("ktlint:standard:function-naming")
@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.github.fnunezkanut.bbcloud.ui.gitview

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.git.view.BranchWorktreeState
import com.github.fnunezkanut.bbcloud.git.view.GitRefEntry
import com.github.fnunezkanut.bbcloud.git.view.RemoteRefNode
import com.github.fnunezkanut.bbcloud.ui.components.contextHelpForeground
import org.jetbrains.jewel.foundation.theme.JewelTheme
import org.jetbrains.jewel.ui.component.Icon
import org.jetbrains.jewel.ui.component.Text
import org.jetbrains.jewel.ui.component.TextField
import org.jetbrains.jewel.ui.component.Tooltip
import org.jetbrains.jewel.ui.icon.IconKey
import org.jetbrains.jewel.ui.icons.AllIconsKeys

private val ROW_INDENT: Dp = 14.dp

/**
 * The sidebar: Branches, Tags, Remotes and Stashes, each collapsible, with a name filter at the bottom. A local
 * branch that another worktree has checked out shows a lock with the worktree in its tooltip. Clicking an entry
 * highlights its commit in the commit table.
 */
@Composable
internal fun GitViewSidebar(viewModel: GitViewViewModel) {
    val state = viewModel.state.value
    val content = filteredSidebar(state = state)
    val collapsed = state.collapsedSidebarSections
    Column(modifier = Modifier.fillMaxSize()) {
        LazyColumn(modifier = Modifier.weight(weight = 1f).fillMaxWidth().padding(vertical = 4.dp)) {
            section(
                section = SidebarSection.BRANCHES,
                titleKey = "gitView.sidebar.branches",
                icon = AllIconsKeys.Vcs.Branch,
                collapsed = SidebarSection.BRANCHES in collapsed,
                onToggle = viewModel::toggleSidebarSection
            ) {
                items(items = content.localBranches, key = { ref -> "local:${ref.fullName}" }) { ref ->
                    LocalBranchRow(ref = ref, worktreeState = state.branchWorktreeStates[ref.shortName], onClick = {
                        viewModel.jumpToCommit(hash = ref.targetHash)
                    })
                }
            }
            section(
                section = SidebarSection.TAGS,
                titleKey = "gitView.sidebar.tags",
                icon = AllIconsKeys.Nodes.Tag,
                collapsed = SidebarSection.TAGS in collapsed,
                onToggle = viewModel::toggleSidebarSection
            ) {
                items(items = content.tags, key = { ref -> "tag:${ref.fullName}" }) { ref ->
                    SidebarRow(depth = 1, text = ref.shortName, onClick = { viewModel.jumpToCommit(hash = ref.targetHash) })
                }
            }
            section(
                section = SidebarSection.REMOTES,
                titleKey = "gitView.sidebar.remotes",
                icon = AllIconsKeys.General.Web,
                collapsed = SidebarSection.REMOTES in collapsed,
                onToggle = viewModel::toggleSidebarSection
            ) {
                item(key = "remotes-tree") {
                    Column {
                        content.remoteTree.forEach { node ->
                            RemoteNode(node = node, depth = 1, onRefClick = { ref -> viewModel.jumpToCommit(hash = ref.targetHash) })
                        }
                    }
                }
            }
            section(
                section = SidebarSection.STASHES,
                titleKey = "gitView.sidebar.stashes",
                icon = AllIconsKeys.Vcs.ShelveSilent,
                collapsed = SidebarSection.STASHES in collapsed,
                onToggle = viewModel::toggleSidebarSection
            ) {
                items(items = content.stashes, key = { stash -> "stash:${stash.selector}" }) { stash ->
                    SidebarRow(depth = 1, text = stash.message, onClick = { viewModel.jumpToCommit(hash = stash.hash) })
                }
            }
        }
        SidebarFilter(value = state.sidebarFilter, onChange = viewModel::setSidebarFilter)
    }
}

private fun LazyListScope.section(
    section: SidebarSection,
    titleKey: String,
    icon: IconKey,
    collapsed: Boolean,
    onToggle: (SidebarSection) -> Unit,
    content: LazyListScope.() -> Unit
) {
    item(key = "header:$section") {
        Row(
            modifier = Modifier.fillMaxWidth().clickable { onToggle(section) }.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(space = 6.dp)
        ) {
            Icon(key = if (collapsed) AllIconsKeys.General.ChevronRight else AllIconsKeys.General.ChevronDown, contentDescription = null)
            Icon(key = icon, contentDescription = null)
            Text(text = DiffyBundle.message(titleKey), color = contextHelpForeground(), fontWeight = FontWeight.Bold)
        }
    }
    if (!collapsed) {
        content()
    }
}

@Composable
private fun SidebarRow(
    depth: Int,
    text: String,
    onClick: () -> Unit,
    bold: Boolean = false,
    leading: @Composable () -> Unit = {},
    trailing: @Composable () -> Unit = {}
) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = ROW_INDENT * depth + 8.dp, end = 8.dp, top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(space = 6.dp)
    ) {
        leading()
        Text(
            text = text,
            fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(weight = 1f, fill = false)
        )
        trailing()
    }
}

@Composable
private fun LocalBranchRow(ref: GitRefEntry, worktreeState: BranchWorktreeState?, onClick: () -> Unit) {
    SidebarRow(
        depth = 1,
        text = ref.shortName,
        bold = ref.isHead,
        onClick = onClick,
        leading = {
            Box(modifier = Modifier.size(size = 8.dp)) {
                if (ref.isHead) {
                    Box(modifier = Modifier.fillMaxSize().background(color = JewelTheme.globalColors.outlines.focused, shape = CircleShape))
                }
            }
        },
        trailing = {
            if (ref.ahead > 0 || ref.behind > 0) {
                Text(text = "↑${ref.ahead} ↓${ref.behind}", color = contextHelpForeground())
            }
            if (ref.upstreamGone) {
                Text(text = DiffyBundle.message("gitView.sidebar.upstreamGone"), color = contextHelpForeground())
            }
            BranchLock(state = worktreeState)
        }
    )
}

/** The lock of a branch that another worktree has checked out, with every such worktree in the tooltip. */
@Composable
private fun BranchLock(state: BranchWorktreeState?) {
    val locations = when (state) {
        is BranchWorktreeState.LockedByOtherWorktree -> state.worktrees
        is BranchWorktreeState.CheckedOutHereAndElsewhere -> state.others
        else -> return
    }
    Tooltip(
        tooltip = {
            Column {
                locations.forEach { location ->
                    val name = worktreeDisplayName(location = location)
                    Text(text = DiffyBundle.message("gitView.worktree.lockedBy", "$name — ${worktreeTooltipLine(location = location)}"))
                }
            }
        }
    ) {
        Icon(
            key = AllIconsKeys.Nodes.Locked,
            contentDescription = DiffyBundle.message("gitView.worktree.lockedBy", worktreeDisplayName(location = locations.first()))
        )
    }
}

@Composable
private fun RemoteNode(node: RemoteRefNode, depth: Int, onRefClick: (GitRefEntry) -> Unit) {
    when (node) {
        is RemoteRefNode.Leaf -> {
            SidebarRow(depth = depth + 1, text = node.name, onClick = { onRefClick(node.ref) })
        }
        is RemoteRefNode.Folder -> {
            var expanded by remember(node.path) { mutableStateOf(depth == 1) }
            SidebarRow(
                depth = depth,
                text = node.name,
                onClick = { expanded = !expanded },
                leading = {
                    Icon(key = if (expanded) AllIconsKeys.General.ChevronDown else AllIconsKeys.General.ChevronRight, contentDescription = null)
                    Icon(key = AllIconsKeys.Nodes.Folder, contentDescription = null)
                }
            )
            if (expanded) {
                node.children.forEach { child -> RemoteNode(node = child, depth = depth + 1, onRefClick = onRefClick) }
            }
        }
    }
}

@Composable
private fun SidebarFilter(value: String, onChange: (String) -> Unit) {
    var fieldValue by remember { mutableStateOf(TextFieldValue(text = value)) }
    Row(modifier = Modifier.fillMaxWidth().padding(all = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(key = AllIconsKeys.Actions.Search, contentDescription = null)
        Spacer(modifier = Modifier.width(width = 4.dp))
        TextField(
            value = fieldValue,
            onValueChange = { newValue ->
                fieldValue = newValue
                onChange(newValue.text)
            },
            placeholder = { Text(text = DiffyBundle.message("gitView.sidebar.filter")) },
            modifier = Modifier.weight(weight = 1f)
        )
    }
}