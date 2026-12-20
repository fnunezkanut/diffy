package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestListResult
import com.github.fnunezkanut.bbcloud.cache.PullRequestCacheRefresh
import kotlinx.coroutines.CompletableDeferred

internal class FakeGitViewPullRequestSource : GitViewPullRequestSource {
    data class ListCall(val workspace: String, val repoSlug: String, val refresh: PullRequestCacheRefresh)

    data class OpenCall(val workspace: String, val repoSlug: String, val prNumber: Long)

    data class SourceBranchListCall(val workspace: String, val repoSlug: String, val sourceBranch: String)

    val listCalls = mutableListOf<ListCall>()
    val openCalls = mutableListOf<OpenCall>()
    val sourceBranchListCalls = mutableListOf<SourceBranchListCall>()

    /** One result per call, in order; calls without an entry use [listResult]. */
    val listResults = mutableListOf<GitViewPullRequestsResult>()

    /** One gate per call, awaited before the result is read; calls without an entry do not suspend. */
    val listGates = mutableListOf<CompletableDeferred<Unit>>()

    var listResult: GitViewPullRequestsResult = GitViewPullRequestsResult.Listed(
        result = PullRequestListResult.Success(pullRequests = emptyList())
    )
    var listFailure: Exception? = null
    var onListPullRequests: (() -> Unit)? = null

    /** One source-branch lookup result per call, in order; calls without an entry use [sourceBranchListResult]. */
    val sourceBranchListResults = mutableListOf<GitViewPullRequestsResult>()

    /** One gate per source-branch lookup, awaited before the result is read. */
    val sourceBranchListGates = mutableListOf<CompletableDeferred<Unit>>()

    var sourceBranchListResult: GitViewPullRequestsResult = GitViewPullRequestsResult.Listed(
        result = PullRequestListResult.Success(pullRequests = emptyList())
    )
    var sourceBranchListFailure: Exception? = null

    var mainBranchName: String? = null
    var mainBranchFailure: Exception? = null
    val mainBranchCalls = mutableListOf<Pair<String, String>>()

    override suspend fun listPullRequests(workspace: String, repoSlug: String, refresh: PullRequestCacheRefresh): GitViewPullRequestsResult {
        val callIndex = listCalls.size
        listCalls += ListCall(workspace = workspace, repoSlug = repoSlug, refresh = refresh)
        onListPullRequests?.invoke()
        listGates.getOrNull(index = callIndex)?.await()
        listFailure?.let { failure -> throw failure }
        return listResults.getOrNull(index = callIndex) ?: listResult
    }

    override suspend fun listOpenPullRequestsFromBranch(workspace: String, repoSlug: String, sourceBranch: String): GitViewPullRequestsResult {
        val callIndex = sourceBranchListCalls.size
        sourceBranchListCalls += SourceBranchListCall(
            workspace = workspace,
            repoSlug = repoSlug,
            sourceBranch = sourceBranch
        )
        sourceBranchListGates.getOrNull(index = callIndex)?.await()
        sourceBranchListFailure?.let { failure -> throw failure }
        return sourceBranchListResults.getOrNull(index = callIndex) ?: sourceBranchListResult
    }

    override suspend fun loadMainBranchName(workspace: String, repoSlug: String): String? {
        mainBranchCalls += workspace to repoSlug
        mainBranchFailure?.let { failure -> throw failure }
        return mainBranchName
    }

    override fun openPullRequest(workspace: String, repoSlug: String, prNumber: Long) {
        openCalls += OpenCall(workspace = workspace, repoSlug = repoSlug, prNumber = prNumber)
    }
}