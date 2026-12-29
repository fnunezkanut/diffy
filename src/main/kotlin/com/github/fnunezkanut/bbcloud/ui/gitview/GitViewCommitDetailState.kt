package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.git.view.GitCommitDetail
import com.github.fnunezkanut.bbcloud.git.view.GitCommitFile
import com.github.fnunezkanut.bbcloud.git.view.GitCommitFileStatus
import com.github.fnunezkanut.bbcloud.git.view.GitLogCommit

/** The files and message of the selected commit, as far as they are loaded. */
sealed interface CommitDetailState {
    data object None : CommitDetailState

    data class Loading(val hash: String) : CommitDetailState

    data class Loaded(val hash: String, val detail: GitCommitDetail) : CommitDetailState

    data class Failed(val hash: String, val message: String) : CommitDetailState
}

/** The bottom area shows the commit detail while exactly one commit is selected and the Uncommitted changes row is not. */
fun commitDetailVisible(state: GitViewUiState): Boolean {
    return !state.workingTreeSelected && state.highlightedCommitHash != null && !isMultiCommitSelection(state = state)
}

/** The bottom area shows a count instead of a commit detail while a Shift+click range selects at least two commits. */
fun multiCommitSelectionVisible(state: GitViewUiState): Boolean {
    return !state.workingTreeSelected && isMultiCommitSelection(state = state)
}

/** The selected commit row, or null when no commit is selected or it is not in the loaded list. */
fun selectedCommit(state: GitViewUiState): GitLogCommit? {
    val hash = state.highlightedCommitHash ?: return null
    return state.commits.firstOrNull { commit -> commit.hash == hash }
}

/** The icon kind of a committed file: renames and copies show the renamed arrow, type changes show as modified. */
fun committedFileIconKind(file: GitCommitFile): PendingFileIconKind {
    return when (file.status) {
        GitCommitFileStatus.ADDED -> PendingFileIconKind.ADDED
        GitCommitFileStatus.DELETED -> PendingFileIconKind.DELETED
        GitCommitFileStatus.RENAMED,
        GitCommitFileStatus.COPIED -> PendingFileIconKind.RENAMED
        GitCommitFileStatus.MODIFIED,
        GitCommitFileStatus.TYPE_CHANGED -> PendingFileIconKind.MODIFIED
    }
}

/** How many files a commit added, removed and edited; renamed, copied and type-changed files count as edited. */
data class CommitFileCounts(val added: Int, val removed: Int, val edited: Int)

/** Counts the files of a commit by what happened to them. */
fun commitFileCounts(files: List<GitCommitFile>): CommitFileCounts {
    var added = 0
    var removed = 0
    var edited = 0
    files.forEach { file ->
        when (file.status) {
            GitCommitFileStatus.ADDED -> added++
            GitCommitFileStatus.DELETED -> removed++
            GitCommitFileStatus.MODIFIED,
            GitCommitFileStatus.TYPE_CHANGED,
            GitCommitFileStatus.RENAMED,
            GitCommitFileStatus.COPIED -> edited++
        }
    }
    return CommitFileCounts(added = added, removed = removed, edited = edited)
}