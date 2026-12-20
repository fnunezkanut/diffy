package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.git.view.GitLogCommit

/**
 * The commit rows selected in the table, in table order. A Shift+click range runs from
 * [GitViewUiState.commitSelectionAnchorHash] to [GitViewUiState.highlightedCommitHash] through the loaded commits;
 * without an anchor, or when the anchor is no longer loaded, only the highlighted commit is selected. The
 * Uncommitted changes row is never part of a range.
 */
fun selectedCommits(state: GitViewUiState): List<GitLogCommit> {
    if (state.workingTreeSelected) {
        return emptyList()
    }
    val leadHash = state.highlightedCommitHash ?: return emptyList()
    val anchorHash = state.commitSelectionAnchorHash
    if (anchorHash == null || anchorHash == leadHash) {
        return state.commits.filter { commit -> commit.hash == leadHash }
    }
    val anchorIndex = state.commits.indexOfFirst { commit -> commit.hash == anchorHash }
    val leadIndex = state.commits.indexOfFirst { commit -> commit.hash == leadHash }
    if (anchorIndex < 0 || leadIndex < 0) {
        return state.commits.filter { commit -> commit.hash == leadHash }
    }
    val from = minOf(anchorIndex, leadIndex)
    val to = maxOf(anchorIndex, leadIndex)
    return state.commits.subList(fromIndex = from, toIndex = to + 1)
}

/** The hashes of [selectedCommits]. */
fun selectedCommitHashes(state: GitViewUiState): Set<String> {
    return selectedCommits(state = state).map { commit -> commit.hash }.toSet()
}

/** True when the Shift+click range contains at least two commits. */
fun isMultiCommitSelection(state: GitViewUiState): Boolean {
    return selectedCommits(state = state).size >= 2
}