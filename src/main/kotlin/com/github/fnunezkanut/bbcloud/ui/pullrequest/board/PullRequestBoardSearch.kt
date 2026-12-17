package com.github.fnunezkanut.bbcloud.ui.pullrequest.board

import com.github.fnunezkanut.bbcloud.ui.otherprojects.WorkspacePullRequestRow

/**
 * Matches [query] against the card fields available without another request: title, branches, author, repository, and
 * the exact pull request id for "#123" or "123". Blank matches everything; the query is never logged.
 */
internal fun matchesBoardSearch(row: WorkspacePullRequestRow, query: String): Boolean {
    val needle = query.trim()
    if (needle.isEmpty()) {
        return true
    }
    val summary = row.pullRequest.summary
    if (needle.removePrefix("#").toLongOrNull() == summary.id) {
        return true
    }
    return listOf(
        row.title,
        row.sourceBranch,
        row.destinationBranch,
        row.authorDisplayName,
        row.repoSlug
    ).any { value -> value.contains(other = needle, ignoreCase = true) }
}