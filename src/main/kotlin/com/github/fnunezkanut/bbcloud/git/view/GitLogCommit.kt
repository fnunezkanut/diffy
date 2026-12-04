package com.github.fnunezkanut.bbcloud.git.view

import kotlin.time.Instant

/** A ref that `git log --decorate=full` printed next to a commit. */
sealed interface GitRefDecoration {
    /** `HEAD` itself, when it is detached (otherwise it shows as `HEAD -> refs/heads/<branch>`). */
    data object Head : GitRefDecoration

    /** A local branch. [isHead] is true for the branch `HEAD` points at. */
    data class LocalBranch(val name: String, val isHead: Boolean) : GitRefDecoration

    data class RemoteBranch(val remote: String, val name: String) : GitRefDecoration

    data class Tag(val name: String) : GitRefDecoration

    /** `refs/remotes/<remote>/HEAD`. */
    data class RemoteHead(val remote: String) : GitRefDecoration

    data object Stash : GitRefDecoration
}

/** One commit row of the git view. */
data class GitLogCommit(
    val hash: String,
    val parents: List<String>,
    val authorName: String,
    val authorEmail: String,
    val authorTime: Instant,
    val subject: String,
    val decorations: List<GitRefDecoration>
) {
    val shortHash: String
        get() = hash.take(SHORT_HASH_LENGTH)

    companion object {
        const val SHORT_HASH_LENGTH = 7
    }
}