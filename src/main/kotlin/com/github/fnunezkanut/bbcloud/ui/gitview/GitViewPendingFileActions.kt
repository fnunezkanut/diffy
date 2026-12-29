package com.github.fnunezkanut.bbcloud.ui.gitview

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.github.fnunezkanut.bbcloud.git.view.GitStageState
import com.github.fnunezkanut.bbcloud.git.view.GitStatusEntry

/** Width below which the pending file buttons drop the word "selected" from their labels. */
internal val PENDING_ACTIONS_COMPACT_BELOW = 460.dp

/** True when the pending file buttons have too little room for their full labels. */
internal fun pendingActionsCompact(availableWidth: Dp): Boolean {
    return availableWidth < PENDING_ACTIONS_COMPACT_BELOW
}

/** True when [entry] has changes that can be restored from HEAD without deleting a newly added file. */
fun canDiscard(entry: GitStatusEntry, isInitialRepository: Boolean): Boolean {
    return !isInitialRepository && !entry.isAdded && !entry.isConflicted && !entry.isSubmodule
}

/**
 * True when [entry] is a new file that can be removed. The execution-time check also verifies that the path is absent
 * from HEAD and the upstream branch.
 */
fun canRemove(entry: GitStatusEntry): Boolean {
    return entry.isAdded && !entry.isConflicted && !entry.isSubmodule && !entry.isRenamed
}

/** True when the file's stage checkbox is fully or partially checked, excluding conflicts. */
fun isChecked(entry: GitStatusEntry): Boolean {
    return entry.stageState != GitStageState.UNSTAGED && !entry.isConflicted
}

/** True when [entry] is checked and can be limited by a stash pathspec. Submodules are left out. */
fun canStash(entry: GitStatusEntry): Boolean {
    return isChecked(entry = entry) && !entry.isSubmodule
}

/** The new and original paths to restore; both are needed for a rename or copy. */
fun discardPaths(entries: List<GitStatusEntry>): List<String> {
    return entries.flatMap { entry -> listOfNotNull(entry.path, entry.originalPath) }.distinct()
}

/** The paths to pass to `git stash push`: each stashable path plus the original path of a rename or copy. */
fun stashPaths(state: GitViewUiState): List<String> {
    return discardPaths(entries = pendingFileSelection(state = state).stashable)
}

/** The checked files and the subsets that support each bulk action. */
data class PendingFileSelection(
    val checked: List<GitStatusEntry>,
    val discardable: List<GitStatusEntry>,
    val removable: List<GitStatusEntry>,
    val stashable: List<GitStatusEntry>
)

/** Splits the checked pending files by the actions they support. */
fun pendingFileSelection(state: GitViewUiState): PendingFileSelection {
    val checked = state.statusEntries.filter(::isChecked)
    val isInitialRepository = state.branchInfo?.isInitial == true
    return PendingFileSelection(
        checked = checked,
        discardable = checked.filter { entry -> canDiscard(entry = entry, isInitialRepository = isInitialRepository) },
        removable = checked.filter(::canRemove),
        stashable = checked.filter(::canStash)
    )
}

/** False while another index or working tree write is running. */
fun pendingFileActionsEnabled(state: GitViewUiState): Boolean {
    return !state.stagingInProgress && !state.commitInProgress
}

/** True when Stash selected can start: [stashAvailable] holds and no stash, staging or commit is running. */
fun stashSelectedEnabled(state: GitViewUiState): Boolean {
    return stashAvailable(state = state) && pendingFileActionsEnabled(state = state) && !state.stashInProgress
}