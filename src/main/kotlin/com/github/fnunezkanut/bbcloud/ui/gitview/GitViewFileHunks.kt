package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.git.view.GitDiffHunk
import com.github.fnunezkanut.bbcloud.git.view.GitFileDiff
import com.github.fnunezkanut.bbcloud.git.view.GitStatusEntry

/** The hunks of the selected pending file, on the unstaged and staged side. */
sealed interface FileHunksState {
    /** No file is selected, or the changes view is not visible. */
    data object None : FileHunksState

    data class Loading(val path: String) : FileHunksState

    /**
     * [unstaged] is null when the file has no unstaged side, [staged] null when nothing is staged. [hasFilter] means
     * git runs the file through a clean/smudge filter. [reloading] keeps the previous hunks visible while a refresh
     * reads them again; writes wait until it is false.
     */
    data class Loaded(val path: String, val unstaged: GitFileDiff?, val staged: GitFileDiff?, val hasFilter: Boolean, val reloading: Boolean = false) :
        FileHunksState

    data class Failed(val path: String, val message: String) : FileHunksState
}

/** Which actions one hunk block offers. [FILE] acts on the whole file; [NONE] shows no action. */
enum class HunkActionScope {
    HUNK,
    FILE,
    NONE
}

/**
 * The hunk action rule. Conflicted files and submodules get no action (they need their own tools). Files whose two
 * sides cannot be patched independently get whole-file actions: untracked and intent-to-add files, new and deleted
 * files, symlinks, files with a `filter` attribute, and mode-only or rename-only changes.
 */
fun hunkActionScope(entry: GitStatusEntry, diff: GitFileDiff, hasFilter: Boolean): HunkActionScope {
    if (entry.isConflicted || entry.isSubmodule) {
        return HunkActionScope.NONE
    }
    if (entry.isUntracked || entry.workTreeStatus == GitStatusEntry.ADDED) {
        return HunkActionScope.FILE
    }
    if (diff.isNewFile || diff.isDeletedFile || diff.isBinary || diff.tooLarge) {
        return HunkActionScope.FILE
    }
    if (hasFilter || diff.oldMode == SYMLINK_MODE || diff.newMode == SYMLINK_MODE) {
        return HunkActionScope.FILE
    }
    if (diff.hunks.isEmpty()) {
        return HunkActionScope.FILE
    }
    return HunkActionScope.HUNK
}

/** True while the changes view is visible and has pending files, which is when the hunk panel is worth showing. */
fun hunkPanelVisible(state: GitViewUiState): Boolean {
    return changesViewVisible(state = state) && state.statusEntries.isNotEmpty()
}

/** True when a hunk action may start: no other write runs, and the shown hunks are current. */
fun hunkActionsEnabled(state: GitViewUiState): Boolean {
    val hunks = state.fileHunks as? FileHunksState.Loaded ?: return false
    return pendingFileActionsEnabled(state = state) && !hunks.reloading
}

/** The line range shown in a hunk title: the new side, or the old side for a pure deletion. */
fun hunkTitleRange(hunk: GitDiffHunk): IntRange {
    return if (hunk.newCount == 0) {
        hunk.oldStart until hunk.oldStart + hunk.oldCount
    } else {
        hunk.newStart until hunk.newStart + hunk.newCount
    }
}

private const val SYMLINK_MODE = "120000"