package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.git.MainBranchChooser
import com.github.fnunezkanut.bbcloud.git.view.GitRefEntry
import com.github.fnunezkanut.bbcloud.git.view.GitViewDataSource
import com.github.fnunezkanut.bbcloud.git.view.GitViewResult
import com.intellij.openapi.diagnostic.logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Finds the main branch of one Visual Git repository. A Bitbucket `mainbranch` wins when it exists as a local or
 * remote-tracking ref. Otherwise the branch whose first-parent history has the most merge commits of the last
 * [MERGE_HISTORY_DAYS] days wins; with no `main` / `master` every branch name is scored.
 */
internal class GitViewMainBranchResolver(
    private val repository: GitViewRepository,
    private val dataSource: GitViewDataSource,
    private val pullRequestSource: GitViewPullRequestSource
) {
    private val bitbucketMutex = Mutex()

    @Volatile
    private var bitbucketMainBranchName: String? = null

    suspend fun resolve(): MainBranchResolution {
        val remoteNames = when (val result = dataSource.loadRemoteNames()) {
            is GitViewResult.Failure -> {
                return MainBranchResolution.Failed(message = result.message)
            }
            is GitViewResult.Success -> {
                result.value
            }
        }
        val refs = when (val result = dataSource.loadRefs(remoteNames = remoteNames)) {
            is GitViewResult.Failure -> {
                return MainBranchResolution.Failed(message = result.message)
            }
            is GitViewResult.Success -> {
                result.value
            }
        }
        resolveFromBitbucket(refs = refs)?.let { return it }
        return resolveFromMergeHistory(refs = refs)
    }

    /** The Bitbucket answer is remembered only when it is non-null, so one successful call serves the whole pane. */
    private suspend fun resolveFromBitbucket(refs: List<GitRefEntry>): MainBranchResolution.Found? {
        val workspace = repository.workspace ?: return null
        val repoSlug = repository.repoSlug ?: return null
        val name = bitbucketMutex.withLock {
            bitbucketMainBranchName ?: loadBitbucketMainBranchName(workspace = workspace, repoSlug = repoSlug)
                .also { loaded -> bitbucketMainBranchName = loaded }
        }
        if (name == null) {
            return null
        }
        val ref = resolveMainRef(mainBranchName = name, refs = refs, preferredRemote = repository.remoteName)
        if (ref == null) {
            LOG.info("Visual Git compare with main: the Bitbucket main branch has no local ref, using the merge history")
            return null
        }
        LOG.debug("Visual Git compare with main: the main branch comes from Bitbucket")
        return MainBranchResolution.Found(name = name, ref = ref, source = MainBranchSource.BITBUCKET)
    }

    private suspend fun loadBitbucketMainBranchName(workspace: String, repoSlug: String): String? {
        return try {
            pullRequestSource.loadMainBranchName(workspace = workspace, repoSlug = repoSlug)
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            LOG.debug("Visual Git compare with main: the Bitbucket main branch lookup failed", exception)
            null
        }
    }

    private suspend fun resolveFromMergeHistory(refs: List<GitRefEntry>): MainBranchResolution {
        val candidates = mainBranchCandidates(refs = refs)
        if (candidates.isEmpty()) {
            return MainBranchResolution.NotFound
        }
        val chosen = chooseCandidate(candidates = candidates, refs = refs) ?: return MainBranchResolution.NotFound
        val ref = resolveMainRef(mainBranchName = chosen, refs = refs, preferredRemote = repository.remoteName)
            ?: return MainBranchResolution.NotFound
        LOG.debug("Visual Git compare with main: the main branch comes from the merge history, candidates=${candidates.size}")
        return MainBranchResolution.Found(name = chosen, ref = ref, source = MainBranchSource.MERGE_HISTORY)
    }

    /**
     * The candidate with the most first-parent merges. A `main` / `master` choice with no evidence at all falls back
     * to `main`, the first candidate of [MainBranchChooser.CANDIDATE_NAMES].
     */
    private suspend fun chooseCandidate(candidates: List<String>, refs: List<GitRefEntry>): String? {
        if (candidates.size == 1) {
            return candidates.first()
        }
        val counts = coroutineScope {
            candidates.map { candidate ->
                async {
                    candidate to mergeCount(candidate = candidate, refs = refs)
                }
            }.awaitAll()
        }.toMap()
        val chosen = chooseByMergeCounts(candidates = candidates, mergeCounts = counts)
        if (chosen != null) {
            return chosen
        }
        return if (candidates.all { name -> MainBranchChooser.isMainBranchName(branchName = name) }) {
            candidates.first()
        } else {
            null
        }
    }

    private suspend fun mergeCount(candidate: String, refs: List<GitRefEntry>): Int {
        val ref = resolveMainRef(mainBranchName = candidate, refs = refs, preferredRemote = repository.remoteName)
        if (ref == null) {
            return 0
        }
        return when (
            val result = dataSource.loadFirstParentMergeCount(
                refName = ref.fullName,
                sinceDays = MERGE_HISTORY_DAYS
            )
        ) {
            is GitViewResult.Failure -> {
                LOG.debug("Visual Git compare with main: a merge count failed")
                0
            }
            is GitViewResult.Success -> {
                result.value
            }
        }
    }

    companion object {
        private val LOG = logger<GitViewMainBranchResolver>()

        internal const val MERGE_HISTORY_DAYS = 365
    }
}