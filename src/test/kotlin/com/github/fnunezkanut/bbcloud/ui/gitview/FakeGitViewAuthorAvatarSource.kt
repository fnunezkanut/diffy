package com.github.fnunezkanut.bbcloud.ui.gitview

import javax.swing.Icon

internal class FakeGitViewAuthorAvatarSource : GitViewAuthorAvatarSource {
    data class MatchCall(val workspace: String?, val gitUserEmail: String?, val authors: List<GitViewAuthor>)

    val matchCalls = mutableListOf<MatchCall>()
    val prefetchCalls = mutableListOf<List<String>>()
    var matchResult: Map<GitViewAuthor, GitViewAuthorMatch> = emptyMap()
    var matchFailure: Exception? = null
    private val loadedCallbacks = mutableListOf<() -> Unit>()

    override suspend fun match(workspace: String?, gitUserEmail: String?, authors: Collection<GitViewAuthor>): Map<GitViewAuthor, GitViewAuthorMatch> {
        matchCalls += MatchCall(workspace = workspace, gitUserEmail = gitUserEmail, authors = authors.toList())
        matchFailure?.let { failure -> throw failure }
        return matchResult
    }

    override fun prefetch(urls: Collection<String>, onLoaded: () -> Unit) {
        prefetchCalls += urls.toList()
        loadedCallbacks += onLoaded
    }

    override fun loadedIconOrNull(url: String): Icon? {
        return null
    }

    fun fireLoaded() {
        loadedCallbacks.toList().forEach { callback -> callback() }
    }
}