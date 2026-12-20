package com.github.fnunezkanut.bbcloud.bitbucket

import com.github.fnunezkanut.bbcloud.cache.PullRequestCacheKey
import com.github.fnunezkanut.bbcloud.cache.PullRequestCacheStore
import com.github.fnunezkanut.bbcloud.git.BackupPullRequestInfo
import com.github.fnunezkanut.bbcloud.git.BackupPullRequestLookup
import com.intellij.openapi.diagnostic.logger

/**
 * The production [BackupPullRequestLookup]. It reads the last known state from [pullRequestCache] and asks Bitbucket
 * only about the ids [DiffyOpenPullRequestService] does not already know to be closed. A closed state is final, so a
 * merged or declined pull request never costs a request again.
 */
internal class CachedBackupPullRequestLookup(
    private val openPullRequestService: () -> DiffyOpenPullRequestService,
    private val pullRequestCache: () -> PullRequestCacheStore,
    private val organizationUrl: () -> String?,
    private val hasCredential: suspend () -> Boolean = { true }
) : BackupPullRequestLookup {
    override suspend fun lookup(workspace: String, repoSlug: String, pullRequestIds: Collection<Long>, refetch: Set<Long>): Map<Long, BackupPullRequestInfo>? {
        val organization = organizationUrl()
        if (organization == null) {
            LOG.debug("Rebase backup prune skipped: no Bitbucket organization URL")
            return null
        }
        if (!hasCredential()) {
            LOG.debug("Rebase backup prune skipped: no Bitbucket credential")
            return null
        }
        val cache = pullRequestCache()
        val infos = mutableMapOf<Long, BackupPullRequestInfo>()
        val toFetch = mutableListOf<Long>()
        for (id in pullRequestIds) {
            val cached = cache.get(key = PullRequestCacheKey.of(workspace = workspace, repoSlug = repoSlug, prNum = id))
            if (cached != null) {
                infos[id] = BackupPullRequestInfo(state = cached.state, sourceBranch = cached.sourceBranch)
            }
            val closed = cached?.state == PullRequestState.Merged || cached?.state == PullRequestState.Declined
            if (id in refetch && !closed) {
                toFetch += id
            }
        }
        var fetched = 0
        for (id in toFetch) {
            val details = openPullRequestService().pullRequestDetailsFor(
                workspace = workspace,
                repoSlug = repoSlug,
                organizationUrl = organization,
                pullRequestId = id
            )
            val summary = details?.summary
            if (summary != null) {
                infos[id] = BackupPullRequestInfo(state = summary.state, sourceBranch = summary.sourceBranch)
                fetched++
            }
        }
        LOG.debug("Rebase backup prune lookup: cached=${infos.size}, fetched=$fetched")
        return infos
    }

    companion object {
        private val LOG = logger<CachedBackupPullRequestLookup>()
    }
}