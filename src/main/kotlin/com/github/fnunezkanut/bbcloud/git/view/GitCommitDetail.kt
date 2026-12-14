package com.github.fnunezkanut.bbcloud.git.view

/** How a commit changed one file, from the status letter of `git show --name-status`. */
enum class GitCommitFileStatus {
    ADDED,
    MODIFIED,
    DELETED,
    RENAMED,
    COPIED,
    TYPE_CHANGED
}

/** One file changed by a commit. [originalPath] is set for renames and copies. */
data class GitCommitFile(val path: String, val originalPath: String?, val status: GitCommitFileStatus)

/**
 * What the git view reads about one commit beyond the row it already has: the full [message] (raw `%B` text, trailing
 * newlines trimmed) and the [files] the commit changed, in path order.
 */
data class GitCommitDetail(val message: String, val files: List<GitCommitFile>)