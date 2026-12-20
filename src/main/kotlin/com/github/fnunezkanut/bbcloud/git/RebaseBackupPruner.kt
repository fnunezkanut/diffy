package com.github.fnunezkanut.bbcloud.git

import com.github.fnunezkanut.bbcloud.bitbucket.BitbucketRepositoryRemoteUrl
import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestState
import com.github.fnunezkanut.bbcloud.cache.PullRequestCacheKey
import com.intellij.openapi.diagnostic.logger
import git4idea.commands.GitCommand
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.nio.file.Path
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** The last Bitbucket state of one pull request, with the branch its backups were taken on. */
data class BackupPullRequestInfo(val state: PullRequestState, val sourceBranch: String)

/**
 * Reads the state and source branch of pull requests for [RebaseBackupPruner]. The implementation uses the pull
 * request cache first and Bitbucket only for [refetch] ids. Null means there is no Bitbucket credential.
 */
fun interface BackupPullRequestLookup {
    suspend fun lookup(workspace: String, repoSlug: String, pullRequestIds: Collection<Long>, refetch: Set<Long>): Map<Long, BackupPullRequestInfo>?
}

/** Tells the user that backup refs were deleted. One call per clone per prune pass. */
fun interface RebaseBackupPruneNotifier {
    fun notifyPruned(root: Path, repoSlug: String, pullRequestIds: List<Long>)
}

/** What one reconcile did. [openSourceBranches] feeds the rollback checkout rule. */
data class RebaseBackupPruneOutcome(val deletedPullRequestIds: List<Long>, val openSourceBranches: Map<Long, String>) {
    companion object {
        val EMPTY = RebaseBackupPruneOutcome(deletedPullRequestIds = emptyList(), openSourceBranches = emptyMap())
    }
}

/**
 * Deletes the backup refs of pull requests that Bitbucket reports as merged or declined. A pull request is looked up
 * at most once per [recheckInterval], at most [maxLookupsPerPass] ids per pass, and only when its refs exist.
 *
 * Backups are shared by every work tree of a clone, so [reconcile] can run from a clone's own Visual Git window and
 * from [DiffyRebaseBackupPruneService] for clones that have no window. It is safe to call both.
 */
internal class RebaseBackupPruner(
    private val gitRunner: GitCommandRunner,
    private val pullRequestLookup: BackupPullRequestLookup,
    private val notifier: RebaseBackupPruneNotifier,
    private val clock: () -> Instant = { Clock.System.now() },
    private val recheckInterval: Duration = 30.minutes,
    private val maxLookupsPerPass: Int = DEFAULT_MAX_LOOKUPS_PER_PASS
) {
    private val checkedAt = mutableMapOf<PullRequestCacheKey, Instant>()
    private val checkLock = Mutex()

    /**
     * Deletes the backups under [root] whose pull request is merged or declined. [backups] is the list the caller
     * already read (Visual Git), or null to list the refs here. Returns the deleted ids and the known open source
     * branches.
     */
    suspend fun reconcile(root: Path, backups: List<RebaseBackupEntry>? = null): RebaseBackupPruneOutcome {
        val entries = backups ?: listBackups(root = root)
        if (entries.isEmpty()) {
            return RebaseBackupPruneOutcome.EMPTY
        }
        val remoteUrl = BitbucketGitRemoteReader.readRemoteUrl(checkoutRoot = root)
        val repository = remoteUrl?.let { url -> BitbucketRepositoryRemoteUrl.parse(rawUrl = url) }
        if (repository == null) {
            LOG.debug("Rebase backup prune skipped: no Bitbucket origin remote")
            return RebaseBackupPruneOutcome.EMPTY
        }
        val ids = entries.map { entry -> entry.pullRequestId }.distinct()
        val refetch = idsToRefetch(workspace = repository.workspace, repoSlug = repository.repoSlug, pullRequestIds = ids)
        val infos = pullRequestLookup.lookup(
            workspace = repository.workspace,
            repoSlug = repository.repoSlug,
            pullRequestIds = ids,
            refetch = refetch
        ) ?: return RebaseBackupPruneOutcome.EMPTY
        val closedIds = infos.filterValues { info -> info.state != PullRequestState.Open }.keys
        val openSourceBranches = infos.filterValues { info -> info.state == PullRequestState.Open }
            .mapValues { (_, info) -> info.sourceBranch }
        val deleted = deleteBackups(root = root, entries = entries, pullRequestIds = closedIds)
        if (deleted.isNotEmpty()) {
            LOG.info("Pruned rebase backups of closed pull requests in ${repository.repoSlug}: ${deleted.sorted()}")
            notifier.notifyPruned(root = root, repoSlug = repository.repoSlug, pullRequestIds = deleted.sorted())
        }
        return RebaseBackupPruneOutcome(deletedPullRequestIds = deleted.sorted(), openSourceBranches = openSourceBranches)
    }

    /** The common git directory of [root], so a work tree and its source clone count once. */
    fun commonDirOf(root: Path): Path? {
        val result = gitRunner.run(
            project = null,
            workingDir = root,
            command = GitCommand.REV_PARSE,
            parameters = listOf("--path-format=absolute", "--git-common-dir")
        )
        if (!result.success) {
            return null
        }
        val path = GitCommandOutput.lastOutputLine(result.combinedOutput)?.let { line -> Path.of(line) } ?: return null
        return runCatching { path.toRealPath() }.getOrDefault(path)
    }

    private suspend fun idsToRefetch(workspace: String, repoSlug: String, pullRequestIds: List<Long>): Set<Long> {
        return checkLock.withLock { pruneCheckedIds(workspace = workspace, repoSlug = repoSlug, pullRequestIds = pullRequestIds) }
    }

    private fun pruneCheckedIds(workspace: String, repoSlug: String, pullRequestIds: List<Long>): Set<Long> {
        val now = clock()
        val staleBefore = now - recheckInterval
        val due = pullRequestIds
            .filter { id ->
                val key = PullRequestCacheKey.of(workspace = workspace, repoSlug = repoSlug, prNum = id)
                checkedAt[key]?.let { checked -> checked <= staleBefore } ?: true
            }
            .sortedBy { id ->
                checkedAt[PullRequestCacheKey.of(workspace = workspace, repoSlug = repoSlug, prNum = id)]
                    ?: Instant.DISTANT_PAST
            }
            .take(maxLookupsPerPass)
        due.forEach { id ->
            checkedAt[PullRequestCacheKey.of(workspace = workspace, repoSlug = repoSlug, prNum = id)] = now
        }
        return due.toSet()
    }

    private fun listBackups(root: Path): List<RebaseBackupEntry> {
        val result = gitRunner.run(
            project = null,
            workingDir = root,
            command = GitCommand.FOR_EACH_REF,
            parameters = listOf("--format=${RebaseBackupRefs.LIST_FORMAT}", RebaseBackupRefs.NAMESPACE + "/")
        )
        if (!result.success) {
            LOG.debug("Could not list rebase backups")
            return emptyList()
        }
        return RebaseBackupListParser.parse(output = GitCommandOutput.withoutCommandLine(result.combinedOutput))
    }

    private fun deleteBackups(root: Path, entries: List<RebaseBackupEntry>, pullRequestIds: Set<Long>): List<Long> {
        val deleted = mutableListOf<Long>()
        entries.filter { entry -> entry.pullRequestId in pullRequestIds }.forEach { entry ->
            val refs = listOfNotNull(entry.headRef to entry.headHash, entry.wipRef?.let { ref -> ref to entry.wipHash })
            var deletedAny = false
            refs.forEach { (ref, hash) ->
                if (deleteRef(root = root, ref = ref, expectedHash = hash)) {
                    deletedAny = true
                }
            }
            if (deletedAny) {
                deleted += entry.pullRequestId
            }
        }
        return deleted
    }

    private fun deleteRef(root: Path, ref: String, expectedHash: String?): Boolean {
        if (expectedHash == null || !RebaseBackupRefs.isBackupRefName(ref = ref) || !OBJECT_ID.matches(expectedHash)) {
            LOG.debug("Refusing to delete an invalid rebase backup ref")
            return false
        }
        val result = gitRunner.run(
            project = null,
            workingDir = root,
            command = GitCommand.UPDATE_REF,
            parameters = listOf("-d", ref, expectedHash)
        )
        if (!result.success) {
            LOG.debug("Could not delete rebase backup ref $ref")
        }
        return result.success
    }

    companion object {
        private val LOG = logger<RebaseBackupPruner>()

        const val DEFAULT_MAX_LOOKUPS_PER_PASS = 10

        private val OBJECT_ID = Regex("^[0-9a-f]{40}([0-9a-f]{24})?$")
    }
}