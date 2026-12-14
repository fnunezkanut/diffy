package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestListResult
import com.github.fnunezkanut.bbcloud.cache.PullRequestCacheRefresh
import kotlinx.coroutines.CompletableDeferred

internal class FakeGitViewPullRequestSource : GitViewPullRequestSource {
    data class ListCall(val workspace: String, val repoSlug: String, val refresh: PullRequestCacheRefresh)

    data class OpenCall(val workspace: String, val repoSlug: String, val prNumber: Long)

    val listCalls = mutableListOf<ListCall>()
    val openCalls = mutableListOf<OpenCall>()

    /** One result per call, in order; calls without an entry use [listResult]. */
    val listResults = mutableListOf<GitViewPullRequestsResult>()

    /** One gate per call, awaited before the result is read; calls without an entry do not suspend. */
    val listGates = mutableListOf<CompletableDeferred<Unit>>()

    var listResult: GitViewPullRequestsResult = GitViewPullRequestsResult.Listed(
        result = PullRequestListResult.Success(pullRequests = emptyList())
    )
    var listFailure: Exception? = null
    var onListPullRequests: (() -> Unit)? = null

    override suspend fun listPullRequests(workspace: String, repoSlug: String, refresh: PullRequestCacheRefresh): GitViewPullRequestsResult {
        val callIndex = listCalls.size
        listCalls += ListCall(workspace = workspace, repoSlug = repoSlug, refresh = refresh)
        onListPullRequests?.invoke()
        listGates.getOrNull(index = callIndex)?.await()
        listFailure?.let { failure -> throw failure }
        return listResults.getOrNull(index = callIndex) ?: listResult
    }

    override fun openPullRequest(workspace: String, repoSlug: String, prNumber: Long) {
        openCalls += OpenCall(workspace = workspace, repoSlug = repoSlug, prNumber = prNumber)
    }
}