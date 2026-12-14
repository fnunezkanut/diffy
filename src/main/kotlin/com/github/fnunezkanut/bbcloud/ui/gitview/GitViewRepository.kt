package com.github.fnunezkanut.bbcloud.ui.gitview

import java.nio.file.Path

/**
 * A git repository of the project that the Visual Git tab can show: its root and, when one of its remotes points at
 * Bitbucket Cloud, that Bitbucket repository. [workspace], [repoSlug] and [remoteName] are null without a Bitbucket remote.
 */
data class GitViewRepository(val root: Path, val workspace: String? = null, val repoSlug: String? = null, val remoteName: String? = null) {
    /** The Bitbucket repository slug, or the root folder name for a repository without a Bitbucket remote. */
    val displayName: String
        get() {
            return repoSlug ?: root.fileName?.toString() ?: root.toString()
        }

    val hasBitbucketRemote: Boolean
        get() {
            return repoSlug != null
        }
}