package com.github.fnunezkanut.bbcloud.review

import androidx.compose.runtime.snapshotFlow
import com.github.fnunezkanut.bbcloud.bitbucket.ItemCount
import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestPathMatcher
import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestState
import com.github.fnunezkanut.bbcloud.git.DiffyPrBranchSyncService
import com.github.fnunezkanut.bbcloud.git.DiffyPullRequestBranchDiffService
import com.github.fnunezkanut.bbcloud.git.MergeConflictCheckResult
import com.github.fnunezkanut.bbcloud.git.ProjectGitRepositoryLookup
import com.github.fnunezkanut.bbcloud.git.SyncNowBlockReason
import com.github.fnunezkanut.bbcloud.git.SyncNowOutcome
import com.github.fnunezkanut.bbcloud.ui.air.AirPullRequestRebaser
import com.github.fnunezkanut.bbcloud.ui.pullrequest.editor.DiffyPullRequestReviewBarRefresh
import com.intellij.dvcs.repo.Repository
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.project.Project
import com.intellij.ui.EditorNotifications
import git4idea.repo.GitRepository
import git4idea.repo.GitRepositoryChangeListener
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.CoroutineContext
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Owns the state of the yellow "this pull request is N commits behind the destination branch" bar of a pull request
 * work tree, as a project-level service that every bar (editors and diffs) reads, so they all agree.
 *
 * The count comes from the Bitbucket overview that the `.pr` editor session loads, which calls [show] on every
 * result and [clear] when the session is disposed. The bar is visible while the pull request is proven open and
 * [state] is not null. Editors add and remove the bar through `EditorNotifications`; diffs follow [visible].
 *
 * When the remote-tracking source or destination branch moves in git, for example after a force push, the page is
 * reloaded after a short debounce so the count is read again. State changes happen on the EDT.
 *
 * The end of the bar follows [rebaseProgress]: while git reports a rebase, while the work tree branch has the latest
 * destination commits but is not pushed, and briefly after such a push while Bitbucket counts the commits again.
 */
@Service(Service.Level.PROJECT)
class WorktreeBehindDestinationBarViewModel(private val project: Project, private val coroutineScope: CoroutineScope) : Disposable {
    /** The collaborators of the view model, replaceable in unit tests. */
    internal class Dependencies(
        val bannerState: () -> WorktreeTodoBannerUiState,
        val refreshNotifications: () -> Unit,
        val rebaseWithAi: (BehindDestinationBarUiState) -> Unit,
        val isRedBarVisible: () -> Boolean,
        val readTips: (repository: GitRepository, sourceBranch: String, destinationBranch: String) -> ObservedBranchTips,
        val isRepositoryRebasing: (repository: GitRepository) -> Boolean,
        val isRebasing: (repository: GitRepository) -> Boolean,
        val isAncestor: (repository: GitRepository, ancestorRevision: String, descendantRevision: String) -> Boolean,
        val currentRepository: () -> GitRepository?,
        val requestReload: () -> Unit,
        val checkMergeConflicts: (oursRevision: String, theirsRevision: String) -> MergeConflictCheckResult,
        val syncNow: suspend (state: BehindDestinationBarUiState) -> SyncNowOutcome,
        val notifySyncOutcome: (state: BehindDestinationBarUiState, outcome: SyncNowOutcome) -> Unit,
        val hasUnsavedDocuments: () -> Boolean,
        val gitDispatcher: CoroutineDispatcher = Dispatchers.IO,
        val edtDispatcher: CoroutineContext? = null,
        val awaitingBitbucketTimeout: Duration = AWAITING_BITBUCKET_TIMEOUT,
        val reloadDebounce: Duration = REBASE_RELOAD_DEBOUNCE,
        val retryDelays: List<Duration> = RELOAD_RETRY_DELAYS
    )

    /** The revisions that decide a rebase phase. A repeated key runs git once. */
    private data class AncestryKey(val head: String?, val sourceRemote: String?, val destinationRemote: String?)

    /** The revisions that decide whether the destination merges cleanly. A repeated key runs git once. */
    private data class MergeCheckKey(val head: String?, val destinationRemote: String?)

    private var dependencies: Dependencies = productionDependencies(project)
    private val mutableState = MutableStateFlow<BehindDestinationBarUiState?>(null)
    private val mutableVisible = MutableStateFlow(false)
    private val mutableRebaseProgress = MutableStateFlow(RebaseProgress.None)
    private val mutableMergeability = MutableStateFlow(MergeConflictCheckResult.Unknown)
    private val mutableSyncPhase = MutableStateFlow(SyncNowPhase.Idle)
    private val started = AtomicBoolean(false)
    private val reloadLock = Any()
    private val ancestryLock = Any()
    private val mergeCheckLock = Any()
    private val syncLock = Any()
    private var reloadJob: Job? = null
    private var ancestryJob: Job? = null
    private var awaitingJob: Job? = null
    private var mergeCheckJob: Job? = null
    private var syncAwaitingJob: Job? = null
    private var lastVisible = false

    /** Whether git reports a rebase in the work tree right now. */
    @Volatile
    private var rebasing = false

    /** Whether the work tree branch has the remote destination tip and `origin/<source>` does not. */
    @Volatile
    private var rebasedLocally = false

    /** Whether the branch was pushed and Bitbucket is expected to count the commits behind again. */
    @Volatile
    private var awaitingBitbucket = false

    @Volatile
    private var lastObservedRemoteTips: Pair<String?, String?>? = null

    /** The tips of the last ancestry check, so the same revisions do not run git again. */
    @Volatile
    private var lastAncestryKey: AncestryKey? = null

    /** The tips of the last merge check, so the same revisions do not run git again. */
    @Volatile
    private var lastMergeCheckKey: MergeCheckKey? = null

    /** Set when the remote tips moved while a git operation was running, so that the reload is not lost. */
    @Volatile
    private var reloadAfterRebase = false

    /** What the bar shows; null when nothing is behind. */
    val state: StateFlow<BehindDestinationBarUiState?> = mutableState.asStateFlow()

    /** Whether the bar is shown: the pull request is proven open and [state] is not null. */
    val visible: StateFlow<Boolean> = mutableVisible.asStateFlow()

    /**
     * What the end of the bar shows: a rebase is running, the rebased branch is not pushed yet, or Bitbucket is
     * counting the pushed commits again. [RebaseProgress.None] lets the bar offer the rebase link.
     */
    val rebaseProgress: StateFlow<RebaseProgress> = mutableRebaseProgress.asStateFlow()

    /**
     * Whether the local `<remote>/<destination>` merges into the work tree HEAD without conflicts. [Unknown] while the
     * `git merge-tree` check runs, so the "Sync now" link is only offered for a proven clean merge.
     */
    val destinationMergeability: StateFlow<MergeConflictCheckResult> = mutableMergeability.asStateFlow()

    /** Whether a sync runs or waits for Bitbucket to count the pushed merge. */
    val syncPhase: StateFlow<SyncNowPhase> = mutableSyncPhase.asStateFlow()

    /** Whether the bar is shown right now. */
    fun isVisible(): Boolean {
        val current = mutableState.value ?: return false
        val banner = dependencies.bannerState()
        return banner.isWorktree && banner.pullRequestId == current.pullRequestId
    }

    /** Subscribes to the triggers. Idempotent, and a no-op outside a PR work tree. */
    fun ensureStarted() {
        if (started.get()) {
            return
        }
        if (!DiffyPullRequestReviewBarRefresh.isPullRequestWorkTree(project.basePath)) {
            LOG.debug("Not starting the yellow bar: the project is not a pull request work tree")
            return
        }
        if (!started.compareAndSet(false, true)) {
            return
        }
        LOG.debug("Starting the yellow bar view model")
        seedRebaseState()
        project.messageBus.connect(this).subscribe(
            GitRepository.GIT_REPO_CHANGE,
            GitRepositoryChangeListener { repository -> onRepositoryChanged(repository) }
        )
        observeBanner()
    }

    /**
     * Reads the repository state once, so a rebase that was already running when the bar started is shown, and checks
     * the branch tips so a branch that was rebased before the bar started is shown too.
     */
    internal fun seedRebaseState() {
        val repository = dependencies.currentRepository()
        rebasing = repository != null && dependencies.isRebasing(repository)
        publishRebaseProgress()
        if (repository != null) {
            refreshAncestry(repository = repository)
        }
    }

    /** Publishes the phase derived from the latest git facts, so the link can only be offered outside a rebase. */
    private fun publishRebaseProgress() {
        val progress = rebaseProgressOf(
            isRebasing = rebasing,
            isRebasedLocally = rebasedLocally,
            isAwaitingBitbucket = awaitingBitbucket
        )
        val previous = mutableRebaseProgress.value
        if (previous == progress) {
            return
        }
        mutableRebaseProgress.value = progress
        LOG.debug("The rebase progress of the work tree is now $progress")
        val wasAwaiting = previous == RebaseProgress.AwaitingPush || previous == RebaseProgress.AwaitingBitbucket
        val isSettled = progress == RebaseProgress.None || progress == RebaseProgress.Rebasing
        if (wasAwaiting && isSettled && mutableSyncPhase.value == SyncNowPhase.Synced) {
            setSyncPhase(SyncNowPhase.Idle)
        }
    }

    /** Calls [onBannerChanged] whenever the banner state changes, starting with its current value. */
    private fun observeBanner() {
        coroutineScope.launch(Dispatchers.EDT) {
            var previous = WorktreeTodoBannerUiState()
            snapshotFlow { dependencies.bannerState() }.collect { current ->
                onBannerChanged(previous = previous, current = current)
                previous = current
            }
        }
    }

    /**
     * Reacts to a change of the banner: new branches reset the observed tips and the rebase phase, and a new
     * visibility adds or removes the bar.
     */
    internal fun onBannerChanged(previous: WorktreeTodoBannerUiState, current: WorktreeTodoBannerUiState) {
        val branchesChanged = previous.sourceBranch != current.sourceBranch || previous.destinationBranch != current.destinationBranch
        if (branchesChanged) {
            lastObservedRemoteTips = null
            reloadAfterRebase = false
            cancelPendingReload()
            lastAncestryKey = null
            synchronized(ancestryLock) {
                ancestryJob?.cancel()
                ancestryJob = null
            }
            rebasedLocally = false
            stopAwaitingBitbucket()
            resetMergeCheck()
            if (mutableSyncPhase.value != SyncNowPhase.Running) {
                cancelSyncAwaiting()
                setSyncPhase(SyncNowPhase.Idle)
            }
            publishRebaseProgress()
            dependencies.currentRepository()?.let { repository -> refreshAncestry(repository = repository) }
        }
        refreshVisibility()
    }

    /**
     * Shows the bar for the overview that was just loaded, or hides it when the pull request is not open, the count is
     * unknown, or it is 0. Called on the EDT.
     */
    fun show(pullRequestId: Long, state: PullRequestState, commitsBehind: ItemCount?, sourceBranch: String, destinationBranch: String) {
        val newState = behindDestinationBarStateOf(
            pullRequestId = pullRequestId,
            state = state,
            commitsBehind = commitsBehind,
            sourceBranch = sourceBranch,
            destinationBranch = destinationBranch
        )
        setState(newState)
    }

    /** Hides the bar when it belongs to [pullRequestId]. Called on the EDT. */
    fun clear(pullRequestId: Long) {
        if (mutableState.value?.pullRequestId == pullRequestId) {
            setState(null)
        }
    }

    /** Puts the rebase prompt into a new Air chat (the link of the bar). Called on the EDT. */
    fun rebaseWithAi() {
        val current = mutableState.value
        if (current == null) {
            LOG.info("Rebase onto latest with AI ignored: no behind-destination state")
            return
        }
        val phase = mutableSyncPhase.value
        if (phase != SyncNowPhase.Idle) {
            LOG.info("Rebase onto latest with AI ignored for pull request #${current.pullRequestId}: sync phase is $phase")
            return
        }
        val progress = mutableRebaseProgress.value
        if (progress != RebaseProgress.None) {
            LOG.info("Rebase onto latest with AI ignored for pull request #${current.pullRequestId}: rebase progress is $progress")
            return
        }
        if (dependencies.isRedBarVisible()) {
            LOG.info("Rebase onto latest with AI ignored for pull request #${current.pullRequestId}: the local branches are behind Bitbucket")
            return
        }
        LOG.info("Rebase onto latest with AI clicked for pull request #${current.pullRequestId}")
        dependencies.rebaseWithAi(current)
    }

    /**
     * Merges the latest remote destination branch into the work tree and pushes it (the "Sync now" link). Called on
     * the EDT. The work tree is checked again by the service, so a stale link cannot overwrite uncommitted work.
     */
    fun syncNow() {
        val current = mutableState.value
        if (current == null) {
            LOG.info("Sync now ignored: no behind-destination state")
            return
        }
        val phase = mutableSyncPhase.value
        if (phase != SyncNowPhase.Idle) {
            LOG.info("Sync now ignored for pull request #${current.pullRequestId}: sync phase is $phase")
            return
        }
        val progress = mutableRebaseProgress.value
        if (progress != RebaseProgress.None) {
            LOG.info("Sync now ignored for pull request #${current.pullRequestId}: rebase progress is $progress")
            return
        }
        if (dependencies.isRedBarVisible()) {
            LOG.info("Sync now ignored for pull request #${current.pullRequestId}: the local branches are behind Bitbucket")
            return
        }
        val mergeability = mutableMergeability.value
        if (mergeability != MergeConflictCheckResult.Clean) {
            LOG.info("Sync now ignored for pull request #${current.pullRequestId}: mergeability is $mergeability")
            return
        }
        if (dependencies.hasUnsavedDocuments()) {
            LOG.info("Sync now ignored for pull request #${current.pullRequestId}: the work tree has unsaved documents")
            dependencies.notifySyncOutcome(current, SyncNowOutcome.NotReady(SyncNowBlockReason.UnsavedDocuments))
            return
        }
        LOG.info("Sync now clicked for pull request #${current.pullRequestId}")
        setSyncPhase(SyncNowPhase.Running)
        coroutineScope.launch {
            try {
                val outcome = try {
                    dependencies.syncNow(current)
                } catch (exception: CancellationException) {
                    throw exception
                } catch (exception: Exception) {
                    LOG.warn("Sync now failed for pull request #${current.pullRequestId}", exception)
                    SyncNowOutcome.CheckFailed
                }
                withContext(dependencies.edtDispatcher ?: Dispatchers.EDT) {
                    completeSync(state = current, outcome = outcome)
                }
            } finally {
                if (mutableSyncPhase.value == SyncNowPhase.Running) {
                    setSyncPhase(SyncNowPhase.Idle)
                }
            }
        }
    }

    /** Applies the outcome of a finished sync, re-checks the revisions and tells the user. Called on the EDT. */
    private fun completeSync(state: BehindDestinationBarUiState, outcome: SyncNowOutcome) {
        val current = mutableState.value
        val isSamePullRequest = current != null &&
            current.pullRequestId == state.pullRequestId &&
            current.sourceBranch == state.sourceBranch &&
            current.destinationBranch == state.destinationBranch
        if (outcome is SyncNowOutcome.Pushed && isSamePullRequest) {
            setSyncPhase(SyncNowPhase.Synced)
            startSyncAwaitingTimeout()
            scheduleReload(pullRequestId = state.pullRequestId)
        } else {
            setSyncPhase(SyncNowPhase.Idle)
        }
        if (isSamePullRequest) {
            lastMergeCheckKey = null
            dependencies.currentRepository()?.let { repository -> refreshAncestry(repository = repository) }
        }
        dependencies.notifySyncOutcome(state, outcome)
    }

    /** Waits for Bitbucket to count the pushed merge, then lets the link be offered again if the bar is still shown. */
    private fun startSyncAwaitingTimeout() {
        synchronized(syncLock) {
            syncAwaitingJob?.cancel()
            syncAwaitingJob = coroutineScope.launch {
                delay(dependencies.awaitingBitbucketTimeout)
                if (mutableSyncPhase.value == SyncNowPhase.Synced) {
                    setSyncPhase(SyncNowPhase.Idle)
                }
            }
        }
        LOG.debug("The sync was pushed; waiting for Bitbucket to count the commits again")
    }

    /** Ends the wait for Bitbucket. The caller changes the phase. */
    private fun cancelSyncAwaiting() {
        synchronized(syncLock) {
            syncAwaitingJob?.cancel()
            syncAwaitingJob = null
        }
    }

    private fun setSyncPhase(phase: SyncNowPhase) {
        if (mutableSyncPhase.value == phase) {
            return
        }
        mutableSyncPhase.value = phase
        LOG.debug("The sync phase of the work tree is now $phase")
    }

    /**
     * Follows the git state of the work tree. It tracks whether a rebase is running, and reloads the page when the
     * remote-tracking source or destination branch moved. The first observation only records the tips. A move that is
     * seen while a git operation is running is remembered, and the reload runs on the first change after it ended.
     * May be called on any thread.
     */
    internal fun onRepositoryChanged(repository: GitRepository) {
        val current = dependencies.currentRepository()
        if (current != null && current != repository) {
            return
        }
        val isRebasing = dependencies.isRebasing(repository)
        val wasRebasing = rebasing
        rebasing = isRebasing
        if (wasRebasing != isRebasing) {
            LOG.debug("A rebase is now ${if (isRebasing) "in progress" else "finished"} in the work tree")
        }
        publishRebaseProgress()
        val banner = dependencies.bannerState()
        val source = banner.sourceBranch
        val destination = banner.destinationBranch
        if (source.isNullOrBlank() || destination.isNullOrBlank()) {
            return
        }
        val tips = dependencies.readTips(repository, source, destination)
        val remoteTips = Pair(tips.sourceRemote, tips.destinationRemote)
        val previous = lastObservedRemoteTips
        lastObservedRemoteTips = remoteTips
        val tipsMoved = previous != null && previous != remoteTips
        launchAncestryCheck(repository = repository, tips = tips)
        launchMergeCheck(tips = tips)
        if (dependencies.isRepositoryRebasing(repository)) {
            if (tipsMoved) {
                reloadAfterRebase = true
            }
            LOG.debug("Not reloading pull request #${banner.pullRequestId} yet: a git operation is in progress (tipsMoved=$tipsMoved)")
            return
        }
        if (!tipsMoved && !reloadAfterRebase) {
            return
        }
        reloadAfterRebase = false
        LOG.debug("The remote tips of pull request #${banner.pullRequestId} changed; scheduling a reload")
        scheduleReload(pullRequestId = banner.pullRequestId)
    }

    /** Reads the tips of the banner branches and checks whether they prove a rebase. */
    internal fun refreshAncestry(repository: GitRepository) {
        val banner = dependencies.bannerState()
        val source = banner.sourceBranch
        val destination = banner.destinationBranch
        if (source.isNullOrBlank() || destination.isNullOrBlank()) {
            return
        }
        val tips = dependencies.readTips(repository, source, destination)
        launchAncestryCheck(repository = repository, tips = tips)
        launchMergeCheck(tips = tips)
    }

    /**
     * Checks the revisions on [dependencies.gitDispatcher], because `git merge-base` blocks. The same revisions run
     * git once, and the result of an older check is dropped when newer revisions arrived.
     */
    private fun launchAncestryCheck(repository: GitRepository, tips: ObservedBranchTips) {
        val key = AncestryKey(
            head = tips.headRevision,
            sourceRemote = tips.sourceRemote,
            destinationRemote = tips.destinationRemote
        )
        synchronized(ancestryLock) {
            if (lastAncestryKey == key) {
                return
            }
            val previousKey = lastAncestryKey
            lastAncestryKey = key
            ancestryJob?.cancel()
            ancestryJob = coroutineScope.launch(dependencies.gitDispatcher) {
                checkAncestry(
                    repository = repository,
                    tips = tips,
                    key = key,
                    previousKey = previousKey
                )
            }
        }
    }

    /** Runs `git merge-base --is-ancestor` for the tips of [key] and applies the result when it is still current. */
    private fun checkAncestry(repository: GitRepository, tips: ObservedBranchTips, key: AncestryKey, previousKey: AncestryKey?) {
        val ancestry = try {
            rebaseAncestryOf(tips = tips) { ancestorRevision, descendantRevision ->
                dependencies.isAncestor(repository, ancestorRevision, descendantRevision)
            }
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            LOG.debug("Could not check whether the work tree is rebased", exception)
            null
        }
        if (lastAncestryKey != key) {
            return
        }
        applyAncestry(
            ancestry = ancestry,
            remoteSourceMoved = previousKey != null && previousKey.sourceRemote != key.sourceRemote
        )
    }

    /**
     * Checks whether the remote destination merges into HEAD without conflicts, on [dependencies.gitDispatcher]
     * because `git merge-tree` blocks. The same revisions run git once, and a stale result is dropped.
     */
    private fun launchMergeCheck(tips: ObservedBranchTips) {
        if (mutableState.value == null) {
            return
        }
        val key = MergeCheckKey(head = tips.headRevision, destinationRemote = tips.destinationRemote)
        synchronized(mergeCheckLock) {
            if (lastMergeCheckKey == key) {
                return
            }
            lastMergeCheckKey = key
            mergeCheckJob?.cancel()
            mutableMergeability.value = MergeConflictCheckResult.Unknown
            mergeCheckJob = coroutineScope.launch(dependencies.gitDispatcher) {
                checkMergeability(key = key)
            }
        }
    }

    /** Runs the merge check for [key] and publishes it when those revisions are still current. */
    private fun checkMergeability(key: MergeCheckKey) {
        val head = key.head
        val destination = key.destinationRemote
        val result = if (head.isNullOrBlank() || destination.isNullOrBlank()) {
            MergeConflictCheckResult.Unknown
        } else {
            try {
                dependencies.checkMergeConflicts(head, destination)
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                LOG.debug("Could not check whether the destination merges cleanly", exception)
                MergeConflictCheckResult.Unknown
            }
        }
        if (lastMergeCheckKey != key) {
            return
        }
        mutableMergeability.value = result
        LOG.debug("The merge check of the work tree is now $result")
    }

    /** Cancels the merge check and clears its result, so a stale `Clean` cannot offer the link. */
    private fun resetMergeCheck() {
        synchronized(mergeCheckLock) {
            mergeCheckJob?.cancel()
            mergeCheckJob = null
            lastMergeCheckKey = null
        }
        mutableMergeability.value = MergeConflictCheckResult.Unknown
    }

    /** Applies a fresh ancestry result. A force push that dropped the destination ends the wait for Bitbucket. */
    private fun applyAncestry(ancestry: RebaseAncestry?, remoteSourceMoved: Boolean) {
        rebasedLocally = ancestry?.isRebasedLocally == true
        if (remoteSourceMoved && ancestry?.remoteSourceHasDestination == true) {
            startAwaitingBitbucket()
        }
        if (ancestry?.remoteSourceHasDestination != true) {
            stopAwaitingBitbucket()
        }
        publishRebaseProgress()
    }

    /** Waits [Dependencies.awaitingBitbucketTimeout] for Bitbucket to count the pushed commits again. */
    private fun startAwaitingBitbucket() {
        synchronized(ancestryLock) {
            awaitingBitbucket = true
            awaitingJob?.cancel()
            awaitingJob = coroutineScope.launch {
                delay(dependencies.awaitingBitbucketTimeout)
                awaitingBitbucket = false
                publishRebaseProgress()
            }
        }
        LOG.debug("The work tree branch was pushed; waiting for Bitbucket to count the commits again")
    }

    /** Ends the wait for Bitbucket. The caller publishes the new progress. */
    private fun stopAwaitingBitbucket() {
        synchronized(ancestryLock) {
            awaitingJob?.cancel()
            awaitingJob = null
            awaitingBitbucket = false
        }
    }

    private fun scheduleReload(pullRequestId: Long) {
        synchronized(reloadLock) {
            val pending = reloadJob?.isActive == true
            if (mutableState.value == null && !pending) {
                return
            }
            reloadJob?.cancel()
            reloadJob = coroutineScope.launch {
                delay(dependencies.reloadDebounce)
                LOG.debug("Reloading pull request #$pullRequestId after its branch tips changed")
                dependencies.requestReload()
                reloadWhileStillBehind(pullRequestId = pullRequestId)
            }
        }
    }

    /**
     * Bitbucket can take a moment to count the new commits after a push, so the page is read again after each of the
     * [Dependencies.retryDelays] while the bar is still shown. The job is cancelled as soon as the bar hides.
     */
    private suspend fun reloadWhileStillBehind(pullRequestId: Long) {
        for ((index, wait) in dependencies.retryDelays.withIndex()) {
            delay(wait)
            if (mutableState.value == null) {
                return
            }
            LOG.debug("Pull request #$pullRequestId is still behind; reloading again (retry ${index + 1})")
            dependencies.requestReload()
        }
    }

    private fun cancelPendingReload() {
        synchronized(reloadLock) {
            reloadJob?.cancel()
            reloadJob = null
        }
    }

    private fun setState(newState: BehindDestinationBarUiState?) {
        if (mutableState.value == newState) {
            return
        }
        val previous = mutableState.value
        mutableState.value = newState
        if (newState == null) {
            cancelPendingReload()
            stopAwaitingBitbucket()
            resetMergeCheck()
            if (mutableSyncPhase.value != SyncNowPhase.Running) {
                cancelSyncAwaiting()
                setSyncPhase(SyncNowPhase.Idle)
            }
            publishRebaseProgress()
        } else if (previous == null || previous.pullRequestId != newState.pullRequestId) {
            resetMergeCheck()
            dependencies.currentRepository()?.let { repository -> refreshAncestry(repository = repository) }
        }
        refreshVisibility()
    }

    /** Tells the editors to add or remove the bar when its visibility changed since the last call. */
    private fun refreshVisibility() {
        val now = isVisible()
        if (now == lastVisible) {
            return
        }
        lastVisible = now
        mutableVisible.value = now
        LOG.debug("The yellow bar is now ${if (now) "visible" else "hidden"}")
        dependencies.refreshNotifications()
    }

    override fun dispose() {
        cancelPendingReload()
        resetMergeCheck()
        cancelSyncAwaiting()
        lastAncestryKey = null
        synchronized(ancestryLock) {
            ancestryJob?.cancel()
            ancestryJob = null
            awaitingJob?.cancel()
            awaitingJob = null
        }
    }

    companion object {
        private val LOG = logger<WorktreeBehindDestinationBarViewModel>()

        /**
         * How long the bar keeps saying that a pushed rebase is waiting for Bitbucket. It is longer than
         * [REBASE_RELOAD_DEBOUNCE] plus the sum of [RELOAD_RETRY_DELAYS], so the text covers every reload of the retry
         * cycle.
         */
        internal val AWAITING_BITBUCKET_TIMEOUT = 30.seconds

        /** How long the branch tips must stay unchanged before the page is reloaded. */
        internal val REBASE_RELOAD_DEBOUNCE = 2.seconds

        /** The waits before the page is read again while the bar is still shown after a reload, each after the previous read. */
        internal val RELOAD_RETRY_DELAYS = listOf(5.seconds, 15.seconds)

        fun getInstance(project: Project): WorktreeBehindDestinationBarViewModel {
            return project.service()
        }

        /** Builds an instance with stubbed [dependencies], for unit tests only. */
        internal fun forTesting(project: Project, coroutineScope: CoroutineScope, dependencies: Dependencies): WorktreeBehindDestinationBarViewModel {
            return WorktreeBehindDestinationBarViewModel(project, coroutineScope).apply {
                this.dependencies = dependencies
            }
        }

        private fun productionDependencies(project: Project): Dependencies {
            val branchDiffService = DiffyPullRequestBranchDiffService()
            return Dependencies(
                bannerState = { WorktreeTodoBannerViewModel.getInstance(project).state.value },
                refreshNotifications = { refreshEditorNotifications(project) },
                rebaseWithAi = { state -> AirPullRequestRebaser.rebase(project = project, state = state) },
                isRedBarVisible = { WorktreeLocalBehindRemoteBarViewModel.getInstance(project).isVisible() },
                readTips = { repository, source, destination ->
                    ObservedBranchTips.read(repository = repository, sourceBranch = source, destinationBranch = destination)
                },
                isRepositoryRebasing = { repository -> repository.state != Repository.State.NORMAL },
                isRebasing = { repository -> repository.state == Repository.State.REBASING },
                isAncestor = { _, ancestorRevision, descendantRevision ->
                    branchDiffService.isAncestor(
                        project = project,
                        ancestorRevision = ancestorRevision,
                        descendantRevision = descendantRevision
                    )
                },
                currentRepository = { ProjectGitRepositoryLookup.findRepository(project) },
                requestReload = {
                    ApplicationManager.getApplication().invokeLater {
                        if (!project.isDisposed) {
                            WorktreePullRequestPageReloader.getInstance(project).requestReload()
                        }
                    }
                },
                checkMergeConflicts = { oursRevision, theirsRevision ->
                    DiffyPrBranchSyncService.getInstance(project).checkDestinationConflicts(
                        oursRevision = oursRevision,
                        theirsRevision = theirsRevision
                    )
                },
                syncNow = { state ->
                    DiffyPrBranchSyncService.getInstance(project).mergeDestinationOnUserRequest(
                        sourceBranch = state.sourceBranch,
                        destinationBranch = state.destinationBranch
                    )
                },
                notifySyncOutcome = { state, outcome ->
                    SyncNowNotifier.notify(project = project, state = state, outcome = outcome)
                },
                hasUnsavedDocuments = { projectHasUnsavedDocuments(project) }
            )
        }

        /** Whether any unsaved document belongs to [project]. Read on the EDT. */
        private fun projectHasUnsavedDocuments(project: Project): Boolean {
            val basePath = project.basePath ?: return false
            val normalizedBase = PullRequestPathMatcher.normalize(basePath)
            val documentManager = FileDocumentManager.getInstance()
            return documentManager.unsavedDocuments.any { document ->
                val path = documentManager.getFile(document)?.path ?: return@any false
                val normalized = PullRequestPathMatcher.normalize(path)
                normalized == normalizedBase || normalized.startsWith("$normalizedBase/")
            }
        }

        /** Re-collects the editor notifications, because the platform no longer refreshes a single provider. */
        private fun refreshEditorNotifications(project: Project) {
            ApplicationManager.getApplication().invokeLater {
                if (project.isDisposed) {
                    return@invokeLater
                }
                EditorNotifications.getInstance(project).updateAllNotifications()
            }
        }
    }
}