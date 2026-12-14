package com.github.fnunezkanut.bbcloud.git.view

/** The kind of a ref listed in the git view sidebar. */
enum class GitRefKind {
    LOCAL,
    REMOTE,
    TAG
}

/**
 * One branch or tag from `git for-each-ref`. [targetHash] is the commit (the peeled object of an annotated tag).
 * [ahead] and [behind] count commits against [upstream]; both are 0 when there is no upstream. [upstreamGone] is true
 * when the upstream branch was deleted on the remote. [upstreamRemote] and [upstreamBranch] are the structured parts of
 * the upstream (`%(upstream:remotename)` and `%(upstream:remoteref)`); unlike [upstream] they keep a remote name that
 * contains `/` unambiguous.
 */
data class GitRefEntry(
    val kind: GitRefKind,
    val fullName: String,
    val shortName: String,
    val remote: String?,
    val targetHash: String,
    val isHead: Boolean,
    val upstream: String?,
    val ahead: Int,
    val behind: Int,
    val upstreamGone: Boolean,
    val upstreamRemote: String? = null,
    val upstreamBranch: String? = null
)