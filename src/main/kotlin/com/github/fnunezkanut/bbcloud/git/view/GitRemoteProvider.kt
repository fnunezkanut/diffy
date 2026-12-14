package com.github.fnunezkanut.bbcloud.git.view

/** The hosting service a git remote points at, used to pick the Remotes section icon of Visual Git. */
enum class GitRemoteProvider {
    BITBUCKET,
    GITHUB,
    GITLAB,
    OTHER
}