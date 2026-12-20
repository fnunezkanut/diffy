package com.github.fnunezkanut.bbcloud.git

import com.github.fnunezkanut.bbcloud.auth.DiffyAccessTokenProvider
import com.github.fnunezkanut.bbcloud.bitbucket.CachedBackupPullRequestLookup
import com.github.fnunezkanut.bbcloud.bitbucket.DiffyOpenPullRequestService
import com.github.fnunezkanut.bbcloud.bitbucket.OkHttpBitbucketPullRequestClient
import com.github.fnunezkanut.bbcloud.cache.DiffyPullRequestCache
import com.github.fnunezkanut.bbcloud.config.DiffyConfigurationService
import com.github.fnunezkanut.bbcloud.settings.DiffySettings
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.ProjectManager
import git4idea.repo.GitRepositoryManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.nio.file.Files
import java.nio.file.Path
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/**
 * Deletes rebase backups whose pull request is merged or declined, including clones no IDE window has open.
 *
 * It runs on the loop of [DiffyRebaseBackupPruneStartupActivity] every [interval], and Visual Git also hands it the
 * backup list it already read through [reconcile]. Both paths share one [RebaseBackupPruner], its 30-minute per pull
 * request throttle and its one-balloon-per-clone notification.
 *
 * The clones are the watched projects' clones and the roots of open projects. A pull request work tree shares the
 * common git directory of its source clone, so roots are deduplicated by [RebaseBackupPruner.commonDirOf].
 */
@Service(Service.Level.APP)
class DiffyRebaseBackupPruneService(private val coroutineScope: CoroutineScope) {
    internal var cloneResolver: WatchedCloneResolver = SettingsWatchedCloneResolver()
    internal var watchedSlugs: () -> List<String> = { watchedProjectSlugs() }
    internal var openRoots: () -> List<Path> = { openProjectRoots() }
    internal var startupDelay: Duration = STARTUP_DELAY
    internal var interval: Duration = INTERVAL
    internal var ioContext: CoroutineContext = Dispatchers.IO
    internal var prunerOverride: RebaseBackupPruner? = null

    private val passMutex = Mutex()
    private val loopLock = Any()
    private var loopJob: Job? = null
    private var prunerInstance: RebaseBackupPruner? = null
    private val pruned = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** Emits after a pass deleted backups, so open Visual Git windows reload their list. */
    val prunedEvents: SharedFlow<Unit> = pruned

    /** Starts the loop once. Safe to call from every open project. */
    fun ensureStarted() {
        synchronized(loopLock) {
            if (loopJob?.isActive == true) {
                return
            }
            LOG.info("Starting the rebase backup prune loop")
            loopJob = coroutineScope.launch { runLoop() }
        }
    }

    /** One pass over every known clone. Overlapping calls wait for each other. */
    internal suspend fun runPass() {
        passMutex.withLock {
            val roots = collectRoots()
            var prunedPullRequests = 0
            for (root in roots) {
                currentCoroutineContext().ensureActive()
                val outcome = pruneRootSafely(root = root, backups = null)
                prunedPullRequests += outcome.deletedPullRequestIds.size
            }
            if (prunedPullRequests > 0) {
                pruned.tryEmit(Unit)
            }
            LOG.info("Rebase backup prune pass finished: clones=${roots.size}, prunedPullRequests=$prunedPullRequests")
        }
    }

    /**
     * Prunes the backups of [root] that the caller already read. Used by Visual Git, which has no reason to run the
     * same git listing again.
     */
    suspend fun reconcile(root: Path, backups: List<RebaseBackupEntry>): RebaseBackupPruneOutcome {
        if (backups.isEmpty()) {
            return RebaseBackupPruneOutcome.EMPTY
        }
        val outcome = passMutex.withLock { pruneRootSafely(root = root, backups = backups) }
        if (outcome.deletedPullRequestIds.isNotEmpty()) {
            pruned.tryEmit(Unit)
        }
        return outcome
    }

    private suspend fun pruneRootSafely(root: Path, backups: List<RebaseBackupEntry>?): RebaseBackupPruneOutcome {
        return try {
            withContext(ioContext) { pruner().reconcile(root = root, backups = backups) }
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            LOG.warn("Pruning rebase backups failed for a clone", exception)
            RebaseBackupPruneOutcome.EMPTY
        }
    }

    private fun collectRoots(): List<Path> {
        val watchedRoots = watchedSlugs().mapNotNull { slug -> cloneResolver.resolve(slug) }
        val candidates = (watchedRoots + openRoots())
            .filter { root -> Files.isDirectory(root) }
            .distinctBy { root -> runCatching { root.toRealPath() }.getOrDefault(root) }
        val byCommonDir = linkedMapOf<Path, Path>()
        for (root in candidates) {
            val commonDir = pruner().commonDirOf(root = root) ?: continue
            byCommonDir.putIfAbsent(commonDir, root)
        }
        return byCommonDir.values.toList()
    }

    private fun pruner(): RebaseBackupPruner {
        prunerOverride?.let { override -> return override }
        prunerInstance?.let { instance -> return instance }
        val accessTokenProvider = ApplicationManager.getApplication().service<DiffyAccessTokenProvider>()
        val configurationService = DiffyConfigurationService.getInstance()
        val openPullRequestService = DiffyOpenPullRequestService(
            accessTokenProvider = accessTokenProvider,
            pullRequestClient = OkHttpBitbucketPullRequestClient(),
            configurationService = configurationService,
            pullRequestCache = DiffyPullRequestCache.getInstance()
        )
        val instance = RebaseBackupPruner(
            gitRunner = PlatformGitCommandRunner(),
            pullRequestLookup = CachedBackupPullRequestLookup(
                openPullRequestService = { openPullRequestService },
                pullRequestCache = { DiffyPullRequestCache.getInstance() },
                organizationUrl = { configurationService.organizationUrlOrNull() },
                hasCredential = { accessTokenProvider.bearerTokenOrNull() != null }
            ),
            notifier = BalloonRebaseBackupPruneNotifier()
        )
        prunerInstance = instance
        return instance
    }

    private suspend fun runLoop() {
        delay(startupDelay)
        while (currentCoroutineContext().isActive) {
            runPass()
            delay(interval)
        }
    }

    companion object {
        private val LOG = logger<DiffyRebaseBackupPruneService>()

        val STARTUP_DELAY = 2.minutes
        val INTERVAL = 30.minutes

        fun getInstance(): DiffyRebaseBackupPruneService {
            return service()
        }
    }
}

private fun watchedProjectSlugs(): List<String> {
    return DiffySettings.getInstance().watchedProjects
        .filter { mapping -> mapping.watched }
        .map { mapping -> mapping.remoteRepoSlug }
}

private fun openProjectRoots(): List<Path> {
    return ProjectManager.getInstance().openProjects
        .filter { project -> !project.isDisposed }
        .flatMap { project ->
            GitRepositoryManager.getInstance(project).repositories.map { repository -> repository.root.toNioPath() }
        }
}