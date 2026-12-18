package com.github.fnunezkanut.bbcloud.git

/**
 * The refs that may hold the source side of a pull request in a work tree that uses a separate local branch.
 *
 * The user's own local branch named like the pull request source branch must never be used in that case: it can hold
 * unrelated work. Only the local `diffy/pr<N>__<branch>` alias and the remote-tracking ref are candidates. An empty
 * list means the work tree uses the legacy naming, so the caller keeps its normal resolution.
 */
object PrSourceRefCandidates {
    /**
     * The ordered candidates for [localSource] in a work tree whose pull request source is [sourceBranch], or an
     * empty list when [localSource] is the source branch itself (the legacy naming).
     */
    fun forWorktree(localSource: String, sourceBranch: String, remoteName: String): List<String> {
        val source = sourceBranch.trim()
        if (localSource == source) {
            return emptyList()
        }
        return listOf(localSource, "$remoteName/$source").distinct()
    }
}