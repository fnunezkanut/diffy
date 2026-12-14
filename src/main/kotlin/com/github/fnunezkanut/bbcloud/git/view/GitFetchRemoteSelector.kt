package com.github.fnunezkanut.bbcloud.git.view

/** Selects the remote an automatic Visual Git fetch should use, preferring `origin` like the rest of the plugin. */
internal object GitFetchRemoteSelector {
    fun select(remoteNames: List<String>): String? {
        val usable = remoteNames.filter { remote -> remote.isNotBlank() }
        return usable.firstOrNull { remote -> remote == "origin" } ?: usable.firstOrNull()
    }

    /** False for names that must not be passed as a git positional argument. */
    fun isSafeArgument(remoteName: String): Boolean {
        return remoteName.isNotBlank() && !remoteName.startsWith("-")
    }
}