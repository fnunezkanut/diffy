@file:Suppress("ktlint:standard:function-naming")

package com.github.fnunezkanut.bbcloud.ui.otherprojects

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.auth.DiffyAccessTokenProvider
import com.github.fnunezkanut.bbcloud.bitbucket.AuthoredPullRequestListResult
import com.github.fnunezkanut.bbcloud.bitbucket.BitbucketRepositoryUrls
import com.github.fnunezkanut.bbcloud.bitbucket.DiffyAuthoredPullRequestService
import com.github.fnunezkanut.bbcloud.bitbucket.DiffyOpenPullRequestService
import com.github.fnunezkanut.bbcloud.bitbucket.DiffyWatchedProjectsPullRequestService
import com.github.fnunezkanut.bbcloud.bitbucket.DiffyWorkspaceRepositoryService
import com.github.fnunezkanut.bbcloud.bitbucket.OkHttpBitbucketPullRequestClient
import com.github.fnunezkanut.bbcloud.bitbucket.OkHttpBitbucketRepositoryClient
import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestAction
import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestActionResult
import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestState
import com.github.fnunezkanut.bbcloud.bitbucket.ReviewingPullRequest
import com.github.fnunezkanut.bbcloud.bitbucket.WatchedPullRequestListResult
import com.github.fnunezkanut.bbcloud.cache.DiffyPullRequestCache
import com.github.fnunezkanut.bbcloud.cache.DiffyWorkspaceRepositoryCache
import com.github.fnunezkanut.bbcloud.cache.PullRequestCacheRefresh
import com.github.fnunezkanut.bbcloud.config.DiffyConfigurationService
import com.github.fnunezkanut.bbcloud.git.DiffyBranchCheckoutService
import com.github.fnunezkanut.bbcloud.git.DiffyMainBranchAutoUpdateService
import com.github.fnunezkanut.bbcloud.git.DiffyProjectCloneService
import com.github.fnunezkanut.bbcloud.git.DiffyWorktreeService
import com.github.fnunezkanut.bbcloud.git.OpenProjectLocatorImpl
import com.github.fnunezkanut.bbcloud.git.PullRequestBranchCleanup
import com.github.fnunezkanut.bbcloud.git.WorktreeRemovalResult
import com.github.fnunezkanut.bbcloud.project.DiffyWatchedProjectsListener
import com.github.fnunezkanut.bbcloud.project.LocalRepositoryProjectOpener
import com.github.fnunezkanut.bbcloud.project.ProjectPruneOutcome
import com.github.fnunezkanut.bbcloud.project.PruneBranchAction
import com.github.fnunezkanut.bbcloud.project.PullRequestOpenCheck
import com.github.fnunezkanut.bbcloud.project.PullRequestOpenCheckResult
import com.github.fnunezkanut.bbcloud.project.PullRequestWorktreeListing
import com.github.fnunezkanut.bbcloud.project.PullRequestWorktreeResolution
import com.github.fnunezkanut.bbcloud.project.WatchedProjectMapping
import com.github.fnunezkanut.bbcloud.project.WatchedProjectWorktree
import com.github.fnunezkanut.bbcloud.project.WatchedProjectWorktreeRow
import com.github.fnunezkanut.bbcloud.project.WatchedProjectsDiscoveryResult
import com.github.fnunezkanut.bbcloud.project.WorkspaceRepositoryCheckout
import com.github.fnunezkanut.bbcloud.project.WorktreePruneAction
import com.github.fnunezkanut.bbcloud.project.WorktreePruneDecision
import com.github.fnunezkanut.bbcloud.project.WorktreePruneSummary
import com.github.fnunezkanut.bbcloud.project.pruneBranchAction
import com.github.fnunezkanut.bbcloud.review.DiffyKnownUsersCache
import com.github.fnunezkanut.bbcloud.ui.components.NotConfiguredContent
import com.github.fnunezkanut.bbcloud.ui.main.DiffyCurrentProjectCoordinator
import com.github.fnunezkanut.bbcloud.ui.pullrequest.board.BoardMoveDecision
import com.github.fnunezkanut.bbcloud.ui.pullrequest.board.BoardMoveResult
import com.github.fnunezkanut.bbcloud.ui.pullrequest.board.DiffyPullRequestBoardEditorOpener
import com.github.fnunezkanut.bbcloud.ui.pullrequest.board.boardMoveDecision
import com.github.fnunezkanut.bbcloud.ui.pullrequest.decline.IntelliJProjectCloser
import com.github.fnunezkanut.bbcloud.ui.pullrequest.help.DiffyWorktreesHelpEditorOpener
import com.github.fnunezkanut.bbcloud.ui.pullrequests.PullRequestExcludeCheckboxes
import com.github.fnunezkanut.bbcloud.ui.pullrequests.PullRequestListEntry
import com.github.fnunezkanut.bbcloud.ui.pullrequests.PullRequestListingSource
import com.github.fnunezkanut.bbcloud.ui.pullrequests.PullRequestsListingBody
import com.github.fnunezkanut.bbcloud.ui.pullrequests.PullRequestsUiState
import com.github.fnunezkanut.bbcloud.ui.pullrequests.PullRequestsViewModel
import com.github.fnunezkanut.bbcloud.ui.pullrequests.mentionPeopleByWorkspace
import com.github.fnunezkanut.bbcloud.ui.specy.DiffySpecyService
import com.github.fnunezkanut.bbcloud.ui.workthread.WorkThreadEntryPoint
import com.github.fnunezkanut.bbcloud.ui.worktree.PullRequestBranchCleaner
import com.github.fnunezkanut.bbcloud.ui.worktree.PullRequestWorktreeOpener
import com.github.fnunezkanut.bbcloud.ui.worktree.PullRequestWorktreeRemovalCheck
import com.github.fnunezkanut.bbcloud.ui.worktree.PullRequestWorktreeRemovalChecker
import com.github.fnunezkanut.bbcloud.ui.worktree.PullRequestWorktreeRemovalLauncher
import com.github.fnunezkanut.bbcloud.ui.worktree.PullRequestWorktreeRemovalRegistry
import com.github.fnunezkanut.bbcloud.ui.worktree.RemovalConfirmation
import com.github.fnunezkanut.bbcloud.ui.worktree.ResolvedWorktreeAutoCleanup
import com.github.fnunezkanut.bbcloud.ui.worktree.WorktreeBranchCollisionDialog
import com.github.fnunezkanut.bbcloud.ui.worktree.WorktreeBranchCollisionResolver
import com.github.fnunezkanut.bbcloud.ui.worktree.WorktreeOpenOutcome
import com.github.fnunezkanut.bbcloud.ui.worktree.bulkRemovalWarningLines
import com.intellij.ide.BrowserUtil
import com.intellij.notification.NotificationAction
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.MessageDialogBuilder
import com.intellij.openapi.ui.Messages
import com.intellij.platform.ide.progress.ModalTaskOwner
import com.intellij.platform.ide.progress.TaskCancellation
import com.intellij.platform.ide.progress.withBackgroundProgress
import com.intellij.platform.ide.progress.withModalProgress
import com.intellij.platform.util.progress.reportSequentialProgress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.jewel.bridge.compose
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicBoolean
import javax.swing.JComponent
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.coroutineScope as coroutineScopeBlock

/** One watched project's prune decision: the work trees whose PR is closed and the count that could not be verified. */
private data class PruneProjectPlan(val repoSlug: String, val candidates: List<PruneWorktreeCandidate>, val unverifiableCount: Int)

/** One work tree selected for pruning, with the data needed by the removal phase. */
private data class PruneWorktreeCandidate(val repoSlug: String, val sourceCheckoutRoot: Path, val organizationUrl: String, val worktree: WatchedProjectWorktree)

/** A prune candidate plus the branch/dirty facts read before the confirmation. */
private data class CheckedPruneWorktree(val candidate: PruneWorktreeCandidate, val check: PullRequestWorktreeRemovalCheck)

/** What one work tree contributed to the prune summary. */
private data class PruneWorktreeRemovalOutcome(val removed: Int = 0, val failed: Int = 0, val cleanup: PullRequestBranchCleanup? = null)

/**
 * Coordinator for the Workspace scope that owns the shared data and UI for:
 *   - The Pull Requests tab: one merged, de-duplicated listing of the recent pull requests of the current project, the
 *     open pull requests the user opened in the workspace, and the recent pull requests of the watched projects,
 *     driven by the reusable PullRequestsViewModel (all [PullRequestListingSource] entries).
 *   - The Workspace - Watched Projects tab: projects directory selection and the discovered project list.
 *
 * [onOpenCountChanged] receives the open pull request count the header pill shows, or null while the pill is hidden.
 */
class DiffyOtherProjectsPanel(
    private val project: Project,
    private val configurationService: DiffyConfigurationService,
    private val authoredPullRequestService: DiffyAuthoredPullRequestService,
    private val watchedPullRequestService: DiffyWatchedProjectsPullRequestService,
    private val currentProjectCoordinator: DiffyCurrentProjectCoordinator,
    private val coroutineScope: CoroutineScope,
    private val onGoToSettings: () -> Unit,
    private val onGoToWatchedProjects: () -> Unit,
    private val onGoToWorkspace: () -> Unit,
    private val onRefreshRequested: () -> Unit,
    private val onOpenCountChanged: (Int?) -> Unit = {}
) {
    /** The last count passed to [onOpenCountChanged]; volatile because the counts callback is not guaranteed to run on the EDT. */
    @Volatile
    private var lastTabOpenCount: Int? = null

    /** Prepares the per-pull-request git worktree the pull request is opened into, without mutating the shared clone. */
    private val worktreeService = DiffyWorktreeService.getInstance()

    /** Deletes the separate local branch of a pruned pull request work tree when it holds no unpublished commits. */
    private val branchCleaner = PullRequestBranchCleaner.platform(worktreeService = worktreeService)

    /** Finds and closes an IDE window on a work tree before prune removes its folder. */
    private val openProjectLocator = OpenProjectLocatorImpl()
    private val projectCloser = IntelliJProjectCloser()

    /** Re-checks with Bitbucket whether a pull request is still open at click time, keyed by the row's workspace and slug. */
    private val openPullRequestService = DiffyOpenPullRequestService(
        accessTokenProvider = ApplicationManager.getApplication().service<DiffyAccessTokenProvider>(),
        pullRequestClient = OkHttpBitbucketPullRequestClient(),
        pullRequestCache = DiffyPullRequestCache.getInstance()
    )

    /** Switches the current checkout off a colliding PR branch; used only when the colliding clone is this window's own. */
    private val branchCheckoutService = DiffyBranchCheckoutService()

    /** Shared resolution of a work-tree branch collision: switch this window to main, or warn, or fall back to the modal. */
    private val collisionResolver = WorktreeBranchCollisionResolver(
        branchCheckoutService = branchCheckoutService,
        openPullRequestService = openPullRequestService
    )

    /** Prevents repeated prune requests for all watched projects while the first request is running. */
    private val pruneAllInProgress = AtomicBoolean(false)

    /** The current project of the Pull Requests, as the footer shows it; null while it is being checked. */
    private val currentProjectStatus: MutableState<CurrentProjectLookup?> = mutableStateOf(null)

    // The one merged Pull Requests view model (all five sources).
    private val overviewPullRequestsViewModel = PullRequestsViewModel(
        logName = "Pull Requests",
        sourcesOfTab = PullRequestListingSource.entries.toSet(),
        initialFilter = configurationService.pullRequestsListFilter(),
        organizationUrl = { configurationService.organizationUrlOrNull() },
        onFilterChangedCallback = { filter -> configurationService.savePullRequestsListFilter(filter = filter) },
        onOpenTitleCallback = ::openOverviewTitle,
        onOpenPrOnWebCallback = { entry -> openPrOnWebForPullRequest(entry.pullRequest) },
        onOpenRepositoryCallback = { entry -> openRepositoryForPullRequest(entry.pullRequest) },
        onCountsChanged = { openCount, card ->
            workspaceHeaderViewModel.setOpenCount(openCount = openCount, card = card)
            val tabCount = tabOpenCount(openCount = openCount, card = card, previous = lastTabOpenCount)
            lastTabOpenCount = tabCount
            onOpenCountChanged(tabCount)
        },
        seedKnownUsers = { entries ->
            mentionPeopleByWorkspace(entries = entries).forEach { (workspace, people) ->
                DiffyKnownUsersCache.getInstance().record(workspace = workspace, candidates = people)
            }
        }
    )

    /** Live board-facing state of the shared listing. */
    val overviewListingState: State<PullRequestsUiState> = overviewPullRequestsViewModel.state

    private val watchedProjectsViewModel = WatchedProjectsViewModel(
        coroutineScope = coroutineScope,
        dataSource = ConfigurationWatchedProjectsDataSource(configurationService = configurationService),
        onShowContentCallback = { watchedProjectsCard.value = ViewCard.Content },
        onShowNotConfiguredCallback = ::showWatchedProjectsNotConfigured,
        onProjectsDirectoryUnreadableCallback = {
            Messages.showWarningDialog(
                watchedProjectsTabComponent,
                DiffyBundle.message("workspace.watchedProjects.sync.unreadable.message"),
                DiffyBundle.message("workspace.watchedProjects.sync.unreadable.title")
            )
        },
        onWatchedLimitReachedCallback = {
            Messages.showWarningDialog(
                watchedProjectsTabComponent,
                DiffyBundle.message(
                    "workspace.watchedProjects.limit.message",
                    WatchedProjectsViewModel.MAX_WATCHED_PROJECTS
                ),
                DiffyBundle.message("workspace.watchedProjects.limit.title")
            )
        },
        onOpenLocalProjectCallback = ::openLocalCheckoutProject,
        onOpenWorktreeCallback = ::openWatchedPrWorktree,
        onRemoveWorktreeCallback = ::confirmAndRemoveWatchedWorktree,
        onPruneWorktreesCallback = ::pruneAllWatchedWorktrees,
        onOpenWorktreesHelpCallback = ::openWorktreesHelp,
        onGoToWorkspaceCallback = onGoToWorkspace,
        onCheckoutProjectCallback = ::startWatchedProjectCheckout,
        mainBranchStatuses = DiffyMainBranchAutoUpdateService.getInstance().statusBySlug
    )

    /** Lists the workspace repositories (cached) and re-checks one against Bitbucket before it is cloned. */
    private val workspaceRepositoryService = DiffyWorkspaceRepositoryService(
        accessTokenProvider = ApplicationManager.getApplication().service<DiffyAccessTokenProvider>(),
        repositoryListClient = OkHttpBitbucketRepositoryClient(),
        repositoryCache = DiffyWorkspaceRepositoryCache.getInstance()
    )

    /** The Checkout Project flow of the Watched Projects tab. */
    private val watchedProjectCheckoutLauncher = WatchedProjectCheckoutLauncher(
        project = project,
        configurationService = configurationService,
        repositoryService = workspaceRepositoryService,
        checkout = WorkspaceRepositoryCheckout(
            repositoryService = workspaceRepositoryService,
            cloneService = DiffyProjectCloneService(),
            configurationService = configurationService
        ),
        coroutineScope = coroutineScope,
        onInProgressChanged = watchedProjectsViewModel::setCheckoutInProgress,
        onCheckedOut = watchedProjectsViewModel::onProjectCheckedOut
    )

    // One workspace header for the Pull Requests root.
    private val workspaceHeaderViewModel = WorkspaceHeaderViewModel(
        onRefreshRequested = onRefreshRequested,
        onCreatePullRequestRequested = { currentProjectCoordinator.openNewPullRequestEditor() }
    )

    /** Live workspace header state used by the board header. */
    val overviewHeaderState: State<WorkspaceHeaderState> = workspaceHeaderViewModel.state

    /** The two cards of each Workspace scope tab root, driven by Compose state instead of a Swing CardLayout. */
    private val overviewCard: MutableState<ViewCard> = mutableStateOf(ViewCard.Content)
    private val watchedProjectsCard: MutableState<ViewCard> = mutableStateOf(ViewCard.Content)

    /** True when the Pull Requests tab shows its not-configured card; the board follows the same source. */
    val isOverviewNotConfigured: State<Boolean> =
        derivedStateOf { overviewCard.value == ViewCard.NotConfigured }

    /** The shared open flow. It also guards against duplicate opens of the same worktree path. */
    private val worktreeOpener = PullRequestWorktreeOpener.getInstance()

    /** Removes the work trees of merged or declined pull requests of the current and the watched projects. */
    private val resolvedWorktreeAutoCleanup = ResolvedWorktreeAutoCleanup(
        configurationService = configurationService,
        openPullRequestService = openPullRequestService,
        worktreeService = worktreeService,
        worktreeOpener = worktreeOpener,
        coroutineScope = coroutineScope,
        isPruneAllInProgress = { pruneAllInProgress.get() }
    )

    private val overviewLoader = PullRequestsLoader(
        pullRequestsViewModel = overviewPullRequestsViewModel,
        headerViewModel = workspaceHeaderViewModel,
        dataSource = ServicePullRequestsDataSource(
            configurationService = configurationService,
            authoredPullRequestService = authoredPullRequestService,
            watchedPullRequestService = watchedPullRequestService,
            currentProjectCoordinator = currentProjectCoordinator
        ),
        onShowContentCallback = { overviewCard.value = ViewCard.Content },
        onShowNotConfiguredCallback = { overviewCard.value = ViewCard.NotConfigured },
        onCurrentProjectStatusChanged = { lookup ->
            currentProjectStatus.value = lookup
            workspaceHeaderViewModel.showCurrentProject(lookup = lookup)
        },
        onRepositoryListedLive = { workspace, repoSlug, resolvedPrNumbers ->
            resolvedWorktreeAutoCleanup.clean(workspace = workspace, repoSlug = repoSlug, resolvedPrNumbers = resolvedPrNumbers)
        }
    )

    val pullRequestsTabComponent: JComponent = compose {
        val specyState by DiffySpecyService.getInstance(project = project).state.collectAsState()
        WorkspaceRootContent(
            card = overviewCard.value,
            headerState = workspaceHeaderViewModel.state.value,
            onRefreshRequested = workspaceHeaderViewModel::onRefreshClicked,
            onGoToSettings = onGoToSettings,
            excludeContent = {
                PullRequestExcludeCheckboxes(
                    filter = overviewPullRequestsViewModel.state.value.filter,
                    viewModel = overviewPullRequestsViewModel,
                    isProjectScopeOffered = overviewPullRequestsViewModel.state.value.isProjectScopeOffered
                )
            },
            onOpenBoardRequested = {
                DiffyPullRequestBoardEditorOpener.getInstance(project).open()
            },
            // Specy is offered once a working kiro-cli is set up, in every kind of project.
            onOpenPlanToPrRequested = if (specyState.isAvailable) {
                { WorkThreadEntryPoint.open(project = project, source = "Pull Requests tab header") }
            } else {
                null
            },
            content = {
                PullRequestsListingBody(
                    viewModel = overviewPullRequestsViewModel,
                    emptyMessageKey = "pullRequests.overview.none",
                    errorMessageKey = "pullRequests.overview.loadFailed",
                    footer = { state ->
                        PullRequestsFooter(
                            state = state,
                            currentProject = currentProjectStatus.value,
                            projectFolder = projectFolderLabelOf(basePath = project.basePath, projectName = project.name),
                            isCreatePullRequestVisible = workspaceHeaderViewModel.state.value.isCreatePullRequestVisible,
                            onCreatePullRequest = workspaceHeaderViewModel::onCreatePullRequestClicked,
                            onGoToWatchedProjects = onGoToWatchedProjects
                        )
                    }
                )
            }
        )
    }

    val watchedProjectsTabComponent: JComponent = compose {
        WorkspaceRootContent(
            card = watchedProjectsCard.value,
            headerState = null,
            onRefreshRequested = {},
            onGoToSettings = onGoToSettings,
            content = { WatchedProjectsScreen(viewModel = watchedProjectsViewModel) }
        )
    }

    /** See [WatchedProjectsViewModel.bindWatchedProjects]. */
    fun bindWatchedProjects() {
        watchedProjectsViewModel.bindWatchedProjects()
    }

    /**
     * Reloads the Watched Projects list when a repository was cloned from the browser (see [DiffyWatchedProjectsListener]).
     * The Checkout Project dialog of this panel reloads through its own callback, so it never publishes the topic.
     */
    fun bind(parentDisposable: Disposable) {
        ApplicationManager.getApplication().messageBus.connect(parentDisposable).subscribe(
            DiffyWatchedProjectsListener.TOPIC,
            DiffyWatchedProjectsListener { repoSlug ->
                LOG.debug("A repository was cloned from the browser: $repoSlug")
                ApplicationManager.getApplication().invokeLater {
                    watchedProjectsViewModel.onProjectCheckedOut(repoSlug = repoSlug)
                }
            }
        )
    }

    /** True while "prune all work trees" runs; the Recent Projects tab refuses work tree removals meanwhile. */
    fun isPruneInProgress(): Boolean {
        return pruneAllInProgress.get() || resolvedWorktreeAutoCleanup.isRunning()
    }

    /**
     * Drops the in-memory decoded repository avatars on the Watched Projects tab. Called by the Reset Plugin flow after
     * [DiffyConfigurationService.resetAll] and [DiffyConfigurationService.clearProjectsDirectory] paths also
     * clear the persisted URL map; they need no in-memory wipe because the next bind replaces the slug->URL map, so any
     * leftover decoded icons are simply unreferenced.
     */
    fun resetWatchedProjectsAvatars() {
        watchedProjectsViewModel.clearAvatarCache()
    }

    /**
     * Public so the tool window can trigger the scan after the Settings projects directory is chosen, keeping the scan
     * and the Watched Projects UI update owned by this tab. See [WatchedProjectsViewModel.rescanWatchedProjects].
     */
    fun rescanWatchedProjects(clearFirst: Boolean = false) {
        watchedProjectsViewModel.rescanWatchedProjects(clearFirst = clearFirst)
    }

    fun showWatchedProjectsNotConfigured() {
        LOG.debug("Showing the Workspace - Watched Projects not-configured card")
        watchedProjectsCard.value = ViewCard.NotConfigured
    }

    fun showNotConfigured() {
        overviewLoader.showNotConfigured()
    }

    /** See [PullRequestsLoader.loadOverview]. */
    fun loadOverview(coroutineScope: CoroutineScope, refresh: PullRequestCacheRefresh = PullRequestCacheRefresh.IfStale) {
        overviewLoader.loadOverview(coroutineScope = coroutineScope, refresh = refresh)
    }

    /** See [PullRequestsLoader.reloadCurrentProject]. */
    fun reloadCurrentProject(reason: String) {
        overviewLoader.reloadCurrentProject(coroutineScope = coroutineScope, reason = reason)
    }

    /** Re-applies the last computed card of the Pull Requests without a reload. Used by the editor navigation. */
    fun showOverviewListing() {
        overviewCard.value = ViewCard.Content
        overviewPullRequestsViewModel.showListingCard()
    }

    /** Opens a board card through the same merged-entry routing as the Pull Requests tab. */
    fun openTitleFromBoard(pullRequest: ReviewingPullRequest) {
        overviewPullRequestsViewModel.onOpenTitle(pullRequest = pullRequest)
    }

    /** Opens a board card's repository through the shared merged-entry routing. */
    fun openRepositoryFromBoard(pullRequest: ReviewingPullRequest) {
        overviewPullRequestsViewModel.onOpenRepository(pullRequest = pullRequest)
    }

    /** Opens the same Create Pull Request editor as the workspace header. */
    fun createPullRequestFromBoard() {
        workspaceHeaderViewModel.onCreatePullRequestClicked()
    }

    /** Resolves an avatar from the shared listing's avatar cache. */
    fun avatarIconFor(url: String?, fallback: javax.swing.Icon): javax.swing.Icon {
        return overviewPullRequestsViewModel.avatarIconFor(url = url, fallback = fallback)
    }

    /**
     * Reads the fresh details of [pullRequest], then performs the board's Mark as ready / Mark as draft action. The
     * details read prevents the full-resource update from overwriting a newer title. Runs on the view model's IO
     * dispatcher.
     */
    suspend fun changeDraftStateFromBoard(pullRequest: ReviewingPullRequest, action: PullRequestAction): BoardMoveResult {
        val organizationUrl = configurationService.organizationUrlOrNull()
        if (organizationUrl == null) {
            LOG.info("Cannot change pull request #${pullRequest.summary.id} to $action: no organization URL")
            return BoardMoveResult.Failed(message = null)
        }
        val details = openPullRequestService.pullRequestDetailsFor(
            workspace = pullRequest.workspace,
            repoSlug = pullRequest.repoSlug,
            organizationUrl = organizationUrl,
            pullRequestId = pullRequest.summary.id
        )
        return when (val decision = boardMoveDecision(details = details, action = action)) {
            BoardMoveDecision.Failed -> {
                LOG.info("Cannot change pull request #${pullRequest.summary.id} to $action: details unavailable")
                BoardMoveResult.Failed(message = null)
            }
            BoardMoveDecision.NoLongerApplicable -> {
                LOG.info("Pull request #${pullRequest.summary.id} no longer needs $action")
                BoardMoveResult.NoLongerApplicable
            }
            is BoardMoveDecision.Proceed -> {
                when (
                    val result = openPullRequestService.performActionFor(
                        workspace = pullRequest.workspace,
                        repoSlug = pullRequest.repoSlug,
                        pullRequest = decision.summary,
                        action = action
                    )
                ) {
                    PullRequestActionResult.Success -> BoardMoveResult.Success
                    is PullRequestActionResult.Failed -> BoardMoveResult.Failed(message = result.message)
                }
            }
        }
    }

    /**
     * Routes a title click on a Pull Requests row: an open row opens its own work tree, a resolved row opens the browser.
     */
    private fun openOverviewTitle(entry: PullRequestListEntry) {
        val summary = entry.pullRequest.summary
        if (summary.state == PullRequestState.Open) {
            startOpenPullRequestInWorktree(pullRequest = entry.pullRequest)
            return
        }
        if (summary.webUrl.isBlank()) {
            LOG.info("Cannot open resolved pull request #${summary.id} in the browser: URL is blank")
            return
        }
        LOG.info("User opened resolved pull request #${summary.id} in the browser from the Pull Requests")
        BrowserUtil.browse(summary.webUrl)
    }

    /** The removal flow shared with the Recent Projects tab, including the application-wide in-progress guard. */
    private val worktreeRemovalLauncher = PullRequestWorktreeRemovalLauncher(
        project = project,
        configurationService = configurationService,
        coroutineScope = coroutineScope,
        worktreeOpener = worktreeOpener,
        isPruneInProgress = { pruneAllInProgress.get() }
    )

    private fun openPrOnWebForPullRequest(pullRequest: ReviewingPullRequest) {
        val url = pullRequest.summary.webUrl
        if (url.isBlank()) {
            LOG.info("Cannot open pull request #${pullRequest.summary.id} in the browser: URL is blank")
            return
        }
        LOG.info("User opened pull request #${pullRequest.summary.id} in the browser from the Pull Requests")
        BrowserUtil.browse(url)
    }

    /**
     * Handles a click on the Repository cell of the the Pull Requests: when a local checkout of the row's repository
     * exists under the configured projects directory, that project is opened in a new IDE window (or refocused if it is
     * already open); otherwise the repository's Bitbucket web page is opened in a browser. Resolution and URL building
     * run no Bitbucket API call; the project open runs on [coroutineScope] because it is a suspend operation.
     */
    private fun openRepositoryForPullRequest(pullRequest: ReviewingPullRequest) {
        val repoSlug = pullRequest.repoSlug
        val webUrl = configurationService.organizationUrlOrNull()?.let { orgUrl ->
            BitbucketRepositoryUrls.repositoryWebUrl(organizationUrl = orgUrl, repoSlug = repoSlug)
        }
        val localPath = configurationService.localCheckoutPathForRepo(repoSlug)
        if (localPath.isBlank()) {
            LOG.info("Opened Bitbucket repository $repoSlug from the Pull Requests (no local checkout)")
            webUrl?.let { url -> BrowserUtil.browse(url) }
            return
        }
        coroutineScope.launch {
            val opened = LocalRepositoryProjectOpener.openOrFocus(repoSlug = repoSlug, checkoutPath = Path.of(localPath))
            if (opened != null) {
                LOG.info("Opened local project $repoSlug from the Pull Requests")
            } else {
                LOG.warn("Could not open local project $repoSlug; falling back to the Bitbucket web page")
                ApplicationManager.getApplication().invokeLater {
                    webUrl?.let { url -> BrowserUtil.browse(url) }
                }
            }
        }
    }

    /**
     * Opens [pullRequest] in a dedicated git worktree rather than mutating the shared local clone. The whole operation
     * runs on [coroutineScope] so the EDT is not blocked:
     *   1. a modal re-checks with Bitbucket that the pull request is still open and prepares the worktree;
     *   2. once the modal closes, a new IDE window is opened for the worktree project;
     *   3. the pull request editor tab is opened in that NEW window after it is fully initialized.
     *
     * Every failure path (pull request no longer open, missing directories, worktree preparation failure, or an open
     * failure) STOPS and shows an error popup with a clickable link to the pull request on Bitbucket; nothing is
     * redirected automatically (decision D-2). User cancellation is the one exception: it shows no popup.
     */
    private fun startOpenPullRequestInWorktree(pullRequest: ReviewingPullRequest) {
        val summary = pullRequest.summary
        LOG.info("User requested to open pull request #${summary.id} of ${pullRequest.repoSlug} in its own work tree")

        val resolution = worktreeOpener.resolve(
            workspace = pullRequest.workspace,
            repoSlug = pullRequest.repoSlug,
            prNumber = summary.id
        )
        val resolved = when (resolution) {
            is PullRequestWorktreeResolution.Resolved -> {
                resolution
            }
            is PullRequestWorktreeResolution.WorkTreeDirMissing -> {
                LOG.info("Cannot open pull request #${summary.id}: work tree directory could not be derived (no projects directory configured)")
                showWorktreeErrorNotification(
                    pullRequest = pullRequest,
                    content = DiffyBundle.message("otherProjects.worktree.failed.workTreeDirMissing")
                )
                return
            }
            is PullRequestWorktreeResolution.SourceCheckoutMissing -> {
                LOG.info(
                    "Cannot open pull request #${summary.id}: local clone of ${pullRequest.repoSlug} not found under the watched mapping or the projects directory"
                )
                showWorktreeErrorNotification(
                    pullRequest = pullRequest,
                    content = DiffyBundle.message("otherProjects.worktree.failed.sourceCheckoutMissing", pullRequest.repoSlug)
                )
                return
            }
        }

        val worktreePath = resolved.worktreePath
        if (!worktreeOpener.tryBeginOpen(worktreePath = worktreePath)) {
            LOG.info("Opening pull request #${summary.id} is already in progress for $worktreePath")
            return
        }

        coroutineScope.launch {
            try {
                // Attempt 1. On a branch collision, try one automatic switch to the main branch and retry (decision
                // 8a). This tab can open PRs of the current repository too, so the auto-switch applies when the clone
                // on the PR branch is this window's checkout; otherwise the resolver falls back to the modal.
                val firstAttempt = runWorktreeModal(pullRequest = pullRequest, resolution = resolved)
                if (firstAttempt is WorktreeOpenOutcome.BranchCollision) {
                    val switched = resolveBranchCollision(pullRequest = pullRequest, preparation = firstAttempt)
                    if (switched) {
                        val secondAttempt = runWorktreeModal(pullRequest = pullRequest, resolution = resolved)
                        handleWorktreePreparation(pullRequest = pullRequest, preparation = secondAttempt)
                    }
                } else {
                    handleWorktreePreparation(pullRequest = pullRequest, preparation = firstAttempt)
                }
            } catch (exception: CancellationException) {
                // D-2: the user cancelled the modal mid-preparation; cleanup already ran in the worktree service, and
                // no popup is shown because the user chose to cancel.
                LOG.info("User cancelled work tree preparation for pull request #${summary.id}")
                throw exception
            } finally {
                ApplicationManager.getApplication().invokeLater {
                    worktreeOpener.endOpen(worktreePath = worktreePath)
                }
            }
        }
    }

    /**
     * Handles a [runWorktreeModal] result, shared by the first and the retried attempt: opens the work tree project,
     * shows the failure balloon, or shows the fallback collision modal. A [WorktreeOpenOutcome.BranchCollision]
     * here is a collision that could not be (or was already) auto-resolved, so it always shows the explanatory modal.
     */
    private suspend fun handleWorktreePreparation(pullRequest: ReviewingPullRequest, preparation: WorktreeOpenOutcome) {
        val summary = pullRequest.summary
        when (preparation) {
            is WorktreeOpenOutcome.Prepared -> {
                openWorktreeProjectAndEditor(pullRequest = pullRequest, prepared = preparation)
            }
            is WorktreeOpenOutcome.Failed -> {
                // D-2: every failure stops here and shows an error popup with a clickable Bitbucket link; it
                // never redirects automatically.
                showWorktreeErrorNotification(pullRequest = pullRequest, content = preparation.content)
            }
            is WorktreeOpenOutcome.BranchCollision -> {
                // The source clone is on the PR branch; show the explanatory modal rather than the raw git
                // balloon. The modal marshals to and blocks on the EDT itself, so call it directly here.
                val choice = WorktreeBranchCollisionDialog.show(
                    project = project,
                    prNumber = summary.id,
                    branchName = preparation.branchName,
                    sourceCheckoutPath = preparation.sourceCheckoutPath
                )
                if (choice == WorktreeBranchCollisionDialog.Choice.OPEN_IN_BITBUCKET) {
                    LOG.info("User opened Bitbucket PR #${summary.id} from the branch-collision modal")
                    BrowserUtil.browse(summary.webUrl)
                }
            }
            is WorktreeOpenOutcome.OpenInOtherWorktree -> {
                LOG.info(
                    "Pull request #${summary.id} branch '${preparation.branchName}' is already checked out in " +
                        "${preparation.existingWorktreePath}"
                )
                worktreeOpener.notifyBranchInOtherWorktree(
                    prNumber = summary.id,
                    summary = summary,
                    workspace = pullRequest.workspace,
                    repoSlug = pullRequest.repoSlug,
                    organizationUrl = configurationService.organizationUrlOrNull(),
                    branchName = preparation.branchName,
                    existingWorktreePath = preparation.existingWorktreePath
                )
            }
        }
    }

    /**
     * Tries to free the pull request branch by switching the current checkout to the main branch via the shared
     * [WorktreeBranchCollisionResolver]. Returns true when the switch succeeded (the caller retries the work tree),
     * false when the resolver already handled the collision or when the collision must fall back to the explanatory
     * modal, which this method shows itself.
     */
    private suspend fun resolveBranchCollision(pullRequest: ReviewingPullRequest, preparation: WorktreeOpenOutcome.BranchCollision): Boolean {
        val summary = pullRequest.summary
        val resolution = collisionResolver.resolve(
            project = project,
            workspace = pullRequest.workspace,
            repoSlug = pullRequest.repoSlug,
            summary = summary,
            branchName = preparation.branchName,
            sourceCheckoutPath = preparation.sourceCheckoutPath
        )
        return when (resolution) {
            WorktreeBranchCollisionResolver.CollisionResolution.Switched -> {
                ApplicationManager.getApplication().invokeLater {
                    onRefreshRequested()
                }
                true
            }
            WorktreeBranchCollisionResolver.CollisionResolution.Handled -> {
                false
            }
            WorktreeBranchCollisionResolver.CollisionResolution.ShowDialog -> {
                val choice = WorktreeBranchCollisionDialog.show(
                    project = project,
                    prNumber = summary.id,
                    branchName = preparation.branchName,
                    sourceCheckoutPath = preparation.sourceCheckoutPath
                )
                if (choice == WorktreeBranchCollisionDialog.Choice.OPEN_IN_BITBUCKET) {
                    LOG.info("User opened Bitbucket PR #${summary.id} from the branch-collision modal")
                    BrowserUtil.browse(summary.webUrl)
                }
                false
            }
        }
    }

    /**
     * Runs the "Loading PR in its own git work tree" modal, which re-checks the pull request state and prepares the
     * worktree through [PullRequestWorktreeOpener]. The modal uses an application-level owner because the worktree
     * project does not exist yet and the current project must not be blocked. The project window is opened AFTER this
     * returns, so the modal has already closed when the new frame appears (requirement #6).
     */
    private suspend fun runWorktreeModal(pullRequest: ReviewingPullRequest, resolution: PullRequestWorktreeResolution.Resolved): WorktreeOpenOutcome {
        val summary = pullRequest.summary
        val organizationUrl = configurationService.organizationUrlOrNull()
        if (organizationUrl == null) {
            LOG.info("Cannot open pull request #${summary.id}: no organization URL configured")
            return WorktreeOpenOutcome.Failed(content = DiffyBundle.message("otherProjects.worktree.failed.noOrgUrl"))
        }
        return withModalProgress(
            owner = ModalTaskOwner.guess(),
            title = DiffyBundle.message("otherProjects.worktree.modalTitle"),
            cancellation = TaskCancellation.cancellable()
        ) {
            worktreeOpener.prepareWorktree(
                workspace = pullRequest.workspace,
                repoSlug = pullRequest.repoSlug,
                prNumber = summary.id,
                organizationUrl = organizationUrl,
                resolved = resolution
            )
        }
    }

    /**
     * Opens (or focuses) the IDE window for the prepared worktree, then opens the pull request editor tab in that target
     * window. The returned project result identifies the target window; the tab is opened against it so it never lands in
     * the current window (the hard constraint, requirement #7).
     */
    private suspend fun openWorktreeProjectAndEditor(pullRequest: ReviewingPullRequest, prepared: WorktreeOpenOutcome.Prepared) {
        val openedProject = worktreeOpener.openProjectAndEditor(
            summary = prepared.summary,
            workspace = pullRequest.workspace,
            repoSlug = pullRequest.repoSlug,
            organizationUrl = configurationService.organizationUrlOrNull(),
            worktreePath = prepared.worktreePath
        )
        if (openedProject == null) {
            showWorktreeErrorNotification(
                pullRequest = pullRequest,
                content = DiffyBundle.message("otherProjects.worktree.failed.openProjectFailed")
            )
        }
    }

    /** Queues the pull request editor in the window [openedProject]; the editor logic lives in [PullRequestWorktreeOpener]. */
    private fun openPullRequestEditor(openedProject: LocalRepositoryProjectOpener.OpenedProject, pullRequest: ReviewingPullRequest) {
        worktreeOpener.queuePullRequestEditor(
            opened = openedProject,
            summary = pullRequest.summary,
            workspace = pullRequest.workspace,
            repoSlug = pullRequest.repoSlug,
            organizationUrl = configurationService.organizationUrlOrNull()
        )
    }

    /**
     * Shows an ERROR balloon (decision D-2) in the registered `Diffy` notification group describing a failed attempt
     * to open the pull request in its own work tree, then STOPS. The balloon's own close control is the only dismiss
     * (it does nothing else, no redirect); a single "Open PR in Bitbucket" action lets the user open the pull request
     * on Bitbucket in a browser when they choose to. [content] is the already-localized failure body: a bundle message
     * for precondition failures, or the real git output for a worktree-git failure. The git output contains no
     * credentials, tokens, Authorization headers, or raw HTTP bodies (git worktree output has none); very long output
     * is trimmed to keep the balloon readable, and a blank body falls back to a generic message. The `info`/`warn`
     * logs at the call sites already record the reason, so this popup is additive and does not escalate to an `error`.
     */
    private fun showWorktreeErrorNotification(pullRequest: ReviewingPullRequest, content: String) {
        val summary = pullRequest.summary
        val trimmed = content.trim()
        val balloonContent = if (trimmed.isBlank()) {
            DiffyBundle.message("otherProjects.worktree.failed.generic")
        } else if (trimmed.length > MAX_WORKTREE_FAILURE_POPUP_LENGTH) {
            trimmed.substring(0, MAX_WORKTREE_FAILURE_POPUP_LENGTH) + "\u2026"
        } else {
            trimmed
        }
        val notification = NotificationGroupManager.getInstance()
            .getNotificationGroup(NOTIFICATION_GROUP_ID)
            .createNotification(
                DiffyBundle.message("otherProjects.worktree.failed.title", summary.id),
                balloonContent,
                NotificationType.ERROR
            )
        notification.addAction(
            NotificationAction.createSimpleExpiring(DiffyBundle.message("otherProjects.worktree.openInBitbucket")) {
                LOG.info("User opened Bitbucket PR #${summary.id} from the work tree error popup")
                BrowserUtil.browse(summary.webUrl)
            }
        )
        notification.notify(project)
    }

    /** Starts the Checkout Project flow: pick a workspace repository, clone it over SSH, and watch it. */
    private fun startWatchedProjectCheckout() {
        watchedProjectCheckoutLauncher.start()
    }

    /**
     * Opens a watched project's local checkout as an IntelliJ project in a new IDE window. Unlike
     * [openRepositoryForPullRequest], this opens the plain checkout (not a PR) and does not launch the pull request
     * editor tab. Missing directories and open failures surface as `Diffy` error balloons and stay on the table.
     */
    private fun openLocalCheckoutProject(mapping: WatchedProjectMapping) {
        val checkoutPath = Path.of(mapping.localFolderPath)
        if (mapping.localFolderPath.isBlank() || !java.nio.file.Files.isDirectory(checkoutPath)) {
            LOG.info("Cannot open local project ${mapping.remoteRepoSlug}: checkout folder is missing")
            showLocalProjectError(
                slug = mapping.remoteRepoSlug,
                contentKey = "workspace.watchedProjects.local.open.failed.folderMissing",
                contentArgs = arrayOf(mapping.remoteRepoSlug)
            )
            return
        }
        coroutineScope.launch {
            val opened = LocalRepositoryProjectOpener.openOrFocus(
                repoSlug = mapping.remoteRepoSlug,
                checkoutPath = checkoutPath
            )
            if (opened == null) {
                LOG.warn("Could not open local project window for ${mapping.remoteRepoSlug}")
                ApplicationManager.getApplication().invokeLater {
                    showLocalProjectError(
                        slug = mapping.remoteRepoSlug,
                        contentKey = "workspace.watchedProjects.local.open.failed.openProjectFailed",
                        contentArgs = arrayOf(mapping.remoteRepoSlug)
                    )
                }
            } else {
                LOG.info("Opened local project ${mapping.remoteRepoSlug}")
            }
        }
    }

    /**
     * Opens a PR worktree that already exists on disk from the Watched Projects table. The flow mirrors the existing
     * My PRs / Assigned PRs worktree-open flow, but since the worktree folder already exists we skip creation and go
     * straight to the click-time PR state check:
     *   1. a modal re-checks with Bitbucket that the pull request is still open;
     *   2. the worktree folder is verified to still exist on disk;
     *   3. a new IDE window is opened for the existing worktree project;
     *   4. the Diffy PR editor tab is opened in that new window.
     *
     * Failures (PR no longer open, folder missing, IDE window open failure) show a `Diffy` error balloon and stay on
     * the table. The closed/merged/not-found balloons offer a "Remove work tree" action.
     */
    private fun openWatchedPrWorktree(mapping: WatchedProjectMapping, worktree: WatchedProjectWorktreeRow) {
        coroutineScope.launch {
            val result = withModalProgress(
                owner = ModalTaskOwner.guess(),
                title = DiffyBundle.message("workspace.watchedProjects.worktree.open.modalTitle"),
                cancellation = TaskCancellation.cancellable()
            ) {
                val organizationUrl = configurationService.organizationUrlOrNull()
                if (organizationUrl == null) {
                    LOG.info("Cannot open PR #${worktree.prNumber}: no organization URL configured")
                    return@withModalProgress WatchedWorktreeOpen.Failed(
                        failureKey = "workspace.watchedProjects.worktree.open.failed.noOrgUrl",
                        failureArgs = emptyArray()
                    )
                }
                val details = when (
                    val checkResult = checkWatchedPrStillOpen(
                        mapping = mapping,
                        organizationUrl = organizationUrl,
                        prNumber = worktree.prNumber
                    )
                ) {
                    is PullRequestOpenCheckResult.StillOpen -> {
                        checkResult.details
                    }
                    is PullRequestOpenCheckResult.NotOpen -> {
                        return@withModalProgress WatchedWorktreeOpen.Failed(
                            failureKey = "workspace.watchedProjects.worktree.open.failed.prNotOpen",
                            failureArgs = arrayOf(worktree.prNumber, checkResult.state)
                        )
                    }
                    PullRequestOpenCheckResult.NotFound -> {
                        return@withModalProgress WatchedWorktreeOpen.Failed(
                            failureKey = "workspace.watchedProjects.worktree.open.failed.prNotFound",
                            failureArgs = arrayOf(worktree.prNumber)
                        )
                    }
                    is PullRequestOpenCheckResult.Failed -> {
                        return@withModalProgress WatchedWorktreeOpen.Failed(
                            failureKey = "workspace.watchedProjects.worktree.open.failed.prStateCheckFailed",
                            failureArgs = arrayOf(worktree.prNumber)
                        )
                    }
                }

                if (!java.nio.file.Files.isDirectory(worktree.worktreePath)) {
                    LOG.info("Cannot open PR #${worktree.prNumber}: worktree folder ${worktree.worktreePath} no longer exists")
                    return@withModalProgress WatchedWorktreeOpen.Failed(
                        failureKey = "workspace.watchedProjects.worktree.open.failed.folderMissing",
                        failureArgs = arrayOf(worktree.prNumber)
                    )
                }

                val openedProject = withContext(Dispatchers.IO) {
                    LocalRepositoryProjectOpener.openOrFocus(
                        repoSlug = mapping.remoteRepoSlug,
                        checkoutPath = worktree.worktreePath
                    )
                }
                if (openedProject == null) {
                    LOG.info("Cannot open PR #${worktree.prNumber}: IDE could not open the worktree window")
                    return@withModalProgress WatchedWorktreeOpen.Failed(
                        failureKey = "workspace.watchedProjects.worktree.open.failed.openProjectFailed",
                        failureArgs = emptyArray()
                    )
                }

                val pullRequest = ReviewingPullRequest(
                    summary = details.summary,
                    workspace = mapping.workspace,
                    repoSlug = mapping.remoteRepoSlug
                )
                openPullRequestEditor(openedProject = openedProject, pullRequest = pullRequest)

                WatchedWorktreeOpen.Opened
            }
            when (result) {
                is WatchedWorktreeOpen.Opened -> {
                    LOG.info("Opened PR #${worktree.prNumber} worktree for ${mapping.remoteRepoSlug}")
                }
                is WatchedWorktreeOpen.Failed -> {
                    showWatchedWorktreeError(
                        mapping = mapping,
                        worktree = worktree,
                        prNumber = worktree.prNumber,
                        failureKey = result.failureKey,
                        failureArgs = result.failureArgs
                    )
                }
            }
        }
    }

    private sealed interface WatchedWorktreeOpen {
        data object Opened : WatchedWorktreeOpen

        data class Failed(val failureKey: String, val failureArgs: Array<Any>) : WatchedWorktreeOpen
    }

    /**
     * Re-checks whether the pull request is still open, preserving the distinct state-check outcome so the caller can
     * show the appropriate dedicated notification and use the fetched details when the PR remains open.
     */
    private suspend fun checkWatchedPrStillOpen(mapping: WatchedProjectMapping, organizationUrl: String, prNumber: Long): PullRequestOpenCheckResult {
        val details = try {
            openPullRequestService.pullRequestDetailsFor(
                workspace = mapping.workspace,
                repoSlug = mapping.remoteRepoSlug,
                organizationUrl = organizationUrl,
                pullRequestId = prNumber
            )
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            LOG.warn(
                "PR state check failed for pull request #$prNumber in ${mapping.workspace}/${mapping.remoteRepoSlug}",
                exception
            )
            return PullRequestOpenCheckResult.Failed(cause = exception)
        }
        return when (val checkResult = PullRequestOpenCheck.evaluate(details = details)) {
            is PullRequestOpenCheckResult.StillOpen -> {
                checkResult
            }
            is PullRequestOpenCheckResult.NotOpen -> {
                LOG.info("Cannot open pull request #$prNumber: it is ${checkResult.state} (no longer open)")
                checkResult
            }
            PullRequestOpenCheckResult.NotFound -> {
                LOG.info("Cannot open pull request #$prNumber: not found on Bitbucket")
                checkResult
            }
            is PullRequestOpenCheckResult.Failed -> {
                LOG.warn(
                    "PR state check failed for pull request #$prNumber in ${mapping.workspace}/${mapping.remoteRepoSlug}",
                    checkResult.cause
                )
                checkResult
            }
        }
    }

    /** Shows a `Diffy` error balloon for a local-checkout project-open failure (Step 9.1). */
    private fun showLocalProjectError(slug: String, contentKey: String, contentArgs: Array<Any>) {
        val notification = NotificationGroupManager.getInstance()
            .getNotificationGroup(NOTIFICATION_GROUP_ID)
            .createNotification(
                DiffyBundle.message("workspace.watchedProjects.local.open.failed.title", slug),
                DiffyBundle.message(contentKey, *contentArgs),
                NotificationType.ERROR
            )
        notification.notify(project)
    }

    /**
     * Shows a `Diffy` error balloon for a watched PR worktree open failure, with "Open PR in Bitbucket" (when the
     * Bitbucket web URL can be derived) and "Remove work tree" actions. The "Remove work tree" action is only offered on
     * the closed/merged/not-found failure paths.
     */
    private fun showWatchedWorktreeError(
        mapping: WatchedProjectMapping,
        worktree: WatchedProjectWorktreeRow,
        prNumber: Long,
        failureKey: String,
        failureArgs: Array<Any>
    ) {
        val title = DiffyBundle.message("workspace.watchedProjects.worktree.open.failed.title", prNumber)
        val content = DiffyBundle.message(failureKey, *failureArgs)

        val notification = NotificationGroupManager.getInstance()
            .getNotificationGroup(NOTIFICATION_GROUP_ID)
            .createNotification(title, content, NotificationType.ERROR)

        val organizationUrl = configurationService.organizationUrlOrNull()
        val prWebUrl = organizationUrl?.let { orgUrl ->
            BitbucketRepositoryUrls.pullRequestDiffUrl(organizationUrl = orgUrl, repoSlug = mapping.remoteRepoSlug, pullRequestId = prNumber)
        }
        prWebUrl?.let { url ->
            notification.addAction(
                NotificationAction.createSimpleExpiring(DiffyBundle.message("workspace.watchedProjects.worktree.open.openInBitbucket")) {
                    LOG.info("User opened Bitbucket PR #$prNumber from the watched worktree error popup")
                    BrowserUtil.browse(url)
                }
            )
        }

        val showRemoveAction = failureKey in setOf(
            "workspace.watchedProjects.worktree.open.failed.prNotOpen",
            "workspace.watchedProjects.worktree.open.failed.prNotFound"
        )
        if (showRemoveAction) {
            notification.addAction(
                NotificationAction.createSimpleExpiring(DiffyBundle.message("workspace.watchedProjects.worktree.open.removeWorkTree")) {
                    LOG.info("User requested to remove the work tree for PR #$prNumber")
                    removeWatchedWorktree(mapping = mapping, worktree = worktree, prNumber = prNumber)
                }
            )
        }
        notification.notify(project)
    }

    /** Opens the "What are Work Trees?" help page as a tab, or focuses the tab when it is already open. */
    private fun openWorktreesHelp() {
        project.service<DiffyWorktreesHelpEditorOpener>().open()
    }

    /**
     * Removes stale PR worktree folders of every watched project on the page, one project at a time, then notifies the
     * user once with the aggregated outcome and refreshes the Watched Projects table.
     */
    private fun pruneAllWatchedWorktrees() {
        val organizationUrl = configurationService.organizationUrlOrNull()
        if (organizationUrl == null) {
            LOG.info("Cannot prune PR worktrees: no organization URL")
            showPruneNotification(
                contentKey = "workspace.watchedProjects.prune.noOrgUrl",
                type = NotificationType.WARNING
            )
            return
        }
        val workTreeDirectoryString = configurationService.workTreeDirectoryOrNull()
        if (workTreeDirectoryString == null) {
            LOG.info("Cannot prune PR worktrees: no projects directory")
            return
        }
        if (PullRequestWorktreeRemovalRegistry.isBulkRemovalInProgress()) {
            LOG.info("Cannot prune PR worktrees: removing all PR work trees is running")
            showPruneNotification(
                contentKey = "recentProjects.removeAllWorktrees.busy",
                type = NotificationType.WARNING
            )
            return
        }
        if (!pruneAllInProgress.compareAndSet(false, true)) {
            LOG.info("Ignoring duplicate PR worktree prune for all watched projects")
            return
        }
        watchedProjectsViewModel.setPruneInProgress(inProgress = true)

        val workTreeDirectory = Path.of(workTreeDirectoryString)
        val mappings = configurationService.watchedProjectsForCurrentWorkspaceWithLocalPaths()
        LOG.debug("Pruning PR worktrees of ${mappings.size} watched project(s)")
        coroutineScope.launch {
            try {
                val hasLogin = configurationService.hasStoredOAuthTokens()
                val plans = mutableListOf<PruneProjectPlan>()
                for (mapping in mappings) {
                    plans += planPruneWorktreesOfProject(
                        mapping = mapping,
                        organizationUrl = organizationUrl,
                        workTreeDirectory = workTreeDirectory,
                        hasLogin = hasLogin
                    )
                }
                val checker = PullRequestWorktreeRemovalChecker.platform()
                val checkedWorktrees = withContext(Dispatchers.IO) {
                    plans.flatMap { plan ->
                        plan.candidates.map { candidate ->
                            val check = checker.check(
                                sourceCheckoutRoot = candidate.sourceCheckoutRoot,
                                worktreePath = candidate.worktree.worktreePath,
                                prNumber = candidate.worktree.prNumber,
                                closesHostingWindow = false
                            )
                            CheckedPruneWorktree(candidate = candidate, check = check)
                        }
                    }
                }
                val hasUnpublished = checkedWorktrees.any { checked ->
                    checked.check.aliasBranch != null && checked.check.unpublishedCommitCount > 0
                }
                val deleteUnpublished = if (hasUnpublished) {
                    withContext(Dispatchers.EDT) {
                        askPruneUnpublishedBranches(checks = checkedWorktrees.map { checked -> checked.check })
                    }
                } else {
                    true
                }
                LOG.info(
                    "PR worktree prune branch decision: unpublished=${if (hasUnpublished) deleteUnpublished else "none"}"
                )
                val (outcomes, cleanups) = removePruneWorktrees(
                    plans = plans,
                    targets = checkedWorktrees,
                    deleteUnpublished = deleteUnpublished,
                    workTreeDirectory = workTreeDirectory
                )
                branchCleaner.notifyKept(cleanups = cleanups)
                val summary = WorktreePruneSummary.from(outcomes = outcomes)
                ApplicationManager.getApplication().invokeLater {
                    showPruneSummary(summary = summary)
                    rescanWatchedProjects()
                }
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                LOG.warn("PR worktree pruning failed for all watched projects", exception)
                ApplicationManager.getApplication().invokeLater {
                    showPruneNotification(
                        contentKey = "workspace.watchedProjects.prune.failedCheck",
                        type = NotificationType.WARNING
                    )
                    rescanWatchedProjects()
                }
            } finally {
                pruneAllInProgress.set(false)
                ApplicationManager.getApplication().invokeLater {
                    watchedProjectsViewModel.setPruneInProgress(inProgress = false)
                }
            }
        }
    }

    /**
     * Decides which stale PR work trees of one watched project to prune: a pull request that is not open is a
     * candidate, a failed state check is unverifiable, and a work tree being opened right now is never a candidate.
     * Removal happens later, after all projects have been checked and the branch question was asked once.
     */
    private suspend fun planPruneWorktreesOfProject(
        mapping: WatchedProjectMapping,
        organizationUrl: String,
        workTreeDirectory: Path,
        hasLogin: Boolean
    ): PruneProjectPlan {
        val repoSlug = mapping.remoteRepoSlug
        if (mapping.localFolderPath.isBlank()) {
            LOG.info("Skipping PR worktree prune for $repoSlug: no local checkout path")
            return PruneProjectPlan(repoSlug = repoSlug, candidates = emptyList(), unverifiableCount = 0)
        }
        try {
            val sourceCheckoutPath = Path.of(mapping.localFolderPath)
            val worktrees = withContext(Dispatchers.IO) {
                PullRequestWorktreeListing.worktreesForRepo(
                    workTreeDirectory = workTreeDirectory,
                    repoSlug = repoSlug
                )
            }
            LOG.debug("Found ${worktrees.size} PR worktree(s) to inspect for $repoSlug")
            if (worktrees.isEmpty()) {
                return PruneProjectPlan(repoSlug = repoSlug, candidates = emptyList(), unverifiableCount = 0)
            }

            // A missing login also makes the PR service return null. Check login presence first so that missing
            // credentials are treated as unverifiable rather than as Bitbucket NotFound responses to prune.
            if (!hasLogin) {
                LOG.info("Cannot verify PR worktrees for $repoSlug: no stored OAuth login")
                return PruneProjectPlan(
                    repoSlug = repoSlug,
                    candidates = emptyList(),
                    unverifiableCount = worktrees.size
                )
            }

            val checkedWorktrees = withContext(Dispatchers.IO) {
                coroutineScopeBlock {
                    worktrees.map { worktree ->
                        async {
                            worktree to checkWatchedPrStillOpen(
                                mapping = mapping,
                                organizationUrl = organizationUrl,
                                prNumber = worktree.prNumber
                            )
                        }
                    }.awaitAll()
                }
            }
            // A work tree that is being opened right now is never pruned, even when its pull request is closed.
            val openingNow = worktreeOpener.worktreesBeingOpened()
            val worktreesToRemove = checkedWorktrees.filter { (worktree, result) ->
                WorktreePruneDecision.actionFor(result) == WorktreePruneAction.Remove && worktree.worktreePath !in openingNow
            }
            val skippedCount = checkedWorktrees.count { (_, result) ->
                WorktreePruneDecision.actionFor(result) == WorktreePruneAction.Skip
            }
            val candidates = worktreesToRemove.map { (worktree, _) ->
                PruneWorktreeCandidate(
                    repoSlug = repoSlug,
                    sourceCheckoutRoot = sourceCheckoutPath,
                    organizationUrl = organizationUrl,
                    worktree = worktree
                )
            }
            return PruneProjectPlan(
                repoSlug = repoSlug,
                candidates = candidates,
                unverifiableCount = skippedCount
            )
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            LOG.warn("PR worktree pruning failed for $repoSlug", exception)
            return PruneProjectPlan(repoSlug = repoSlug, candidates = emptyList(), unverifiableCount = 1)
        }
    }

    /**
     * Removes the checked work trees under one non-cancellable background progress. Each work tree is closed, removed
     * through the shared safe removal, and then has its branch action applied. The branch is deleted with `-D` only
     * when the dialog allowed it; with "Keep Those Branches" it goes through the conservative cleaner instead.
     */
    private suspend fun removePruneWorktrees(
        plans: List<PruneProjectPlan>,
        targets: List<CheckedPruneWorktree>,
        deleteUnpublished: Boolean,
        workTreeDirectory: Path
    ): Pair<List<ProjectPruneOutcome>, List<PullRequestBranchCleanup>> {
        val removedByRepo = plans.associate { plan -> plan.repoSlug to 0 }.toMutableMap()
        val failedByRepo = plans.associate { plan -> plan.repoSlug to 0 }.toMutableMap()
        val cleanups = mutableListOf<PullRequestBranchCleanup>()
        if (targets.isNotEmpty()) {
            withBackgroundProgress(
                project = project,
                title = DiffyBundle.message("workspace.watchedProjects.prune.title"),
                cancellation = TaskCancellation.nonCancellable()
            ) {
                reportSequentialProgress(size = targets.size) { reporter ->
                    targets.forEach { target ->
                        val label = target.candidate.worktree.worktreePath.fileName?.toString()
                            ?: target.candidate.worktree.worktreePath.toString()
                        reporter.itemStep("${DiffyBundle.message("workspace.watchedProjects.prune.title")}: $label") {
                            val outcome = removePruneWorktree(
                                target = target,
                                deleteUnpublished = deleteUnpublished,
                                workTreeDirectory = workTreeDirectory
                            )
                            if (outcome.removed > 0) {
                                val repoSlug = target.candidate.repoSlug
                                removedByRepo[repoSlug] = removedByRepo.getValue(repoSlug) + outcome.removed
                            }
                            if (outcome.failed > 0) {
                                val repoSlug = target.candidate.repoSlug
                                failedByRepo[repoSlug] = failedByRepo.getValue(repoSlug) + outcome.failed
                            }
                            outcome.cleanup?.let { cleanup -> cleanups += cleanup }
                        }
                    }
                }
            }
        }
        val outcomes = plans.map { plan ->
            ProjectPruneOutcome(
                repoSlug = plan.repoSlug,
                removedCount = removedByRepo.getValue(plan.repoSlug),
                failedRemovalCount = failedByRepo.getValue(plan.repoSlug),
                unverifiableCount = plan.unverifiableCount
            )
        }
        return outcomes to cleanups
    }

    private suspend fun removePruneWorktree(target: CheckedPruneWorktree, deleteUnpublished: Boolean, workTreeDirectory: Path): PruneWorktreeRemovalOutcome {
        val candidate = target.candidate
        val worktree = candidate.worktree
        val path = worktree.worktreePath
        if (path in worktreeOpener.worktreesBeingOpened()) {
            LOG.info("Skipping PR worktree prune for #${worktree.prNumber}: it is being opened")
            return PruneWorktreeRemovalOutcome()
        }
        if (!PullRequestWorktreeRemovalRegistry.tryMarkRemoving(path = path)) {
            LOG.info("Skipping PR worktree prune for #${worktree.prNumber}: it is already being removed")
            return PruneWorktreeRemovalOutcome()
        }
        try {
            val openProject = openProjectLocator.findOpenProjectForPath(path = path)
            if (openProject != null && !projectCloser.close(project = openProject)) {
                LOG.warn("Could not close the IDE window of PR #${worktree.prNumber}; its work tree was not pruned")
                return PruneWorktreeRemovalOutcome(failed = 1)
            }
            when (
                val result = worktreeService.removeLinkedWorktreeForCleanup(
                    sourceCheckoutRoot = candidate.sourceCheckoutRoot,
                    worktreePath = path,
                    workTreeDirectory = workTreeDirectory
                )
            ) {
                WorktreeRemovalResult.Success -> {}
                is WorktreeRemovalResult.Failed -> {
                    LOG.warn(
                        "Could not remove PR worktree #${worktree.prNumber} for ${candidate.repoSlug}: ${result.output}",
                        result.cause
                    )
                    return PruneWorktreeRemovalOutcome(failed = 1)
                }
            }

            var cleanup: PullRequestBranchCleanup? = null
            when (pruneBranchAction(check = target.check, deleteUnpublished = deleteUnpublished)) {
                PruneBranchAction.DELETE_WITH_FORCE -> {
                    val branch = target.check.aliasBranch
                    if (branch != null) {
                        when (
                            val deleted = worktreeService.deletePullRequestBranch(
                                sourceCheckoutRoot = candidate.sourceCheckoutRoot,
                                prNumber = worktree.prNumber,
                                branchName = branch
                            )
                        ) {
                            PullRequestBranchCleanup.AlreadyGone,
                            is PullRequestBranchCleanup.Deleted -> {
                                LOG.debug("Deleted branch '$branch' after pruning PR #${worktree.prNumber}")
                            }
                            else -> {
                                LOG.warn("Could not delete branch '$branch' after pruning PR #${worktree.prNumber}: $deleted")
                            }
                        }
                    }
                }
                PruneBranchAction.CONSERVATIVE_CLEANUP -> {
                    val branch = target.check.aliasBranch
                    if (branch != null) {
                        cleanup = branchCleaner.cleanup(
                            sourceCheckoutRoot = candidate.sourceCheckoutRoot,
                            prNumber = worktree.prNumber,
                            branchName = branch,
                            organizationUrl = candidate.organizationUrl
                        )
                    }
                }
                PruneBranchAction.NONE -> {}
            }
            return PruneWorktreeRemovalOutcome(removed = 1, cleanup = cleanup)
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            LOG.warn("Could not prune the work tree of PR #${worktree.prNumber}", exception)
            return PruneWorktreeRemovalOutcome(failed = 1)
        } finally {
            PullRequestWorktreeRemovalRegistry.unmarkRemoving(path = path)
        }
    }

    /** The one branch question of a prune batch. False means "Keep Those Branches" and uses the conservative cleaner. */
    private fun askPruneUnpublishedBranches(checks: List<PullRequestWorktreeRemovalCheck>): Boolean {
        val unpublishedChecks = checks
            .filter { check -> check.aliasBranch != null && check.unpublishedCommitCount > 0 }
            .map { check -> check.copy(hasUncommittedChanges = false) }
        val lines = bulkRemovalWarningLines(checks = unpublishedChecks)
        return MessageDialogBuilder.yesNo(
            title = DiffyBundle.message("worktree.removePullRequest.prune.confirm.title"),
            message = DiffyBundle.message(
                "worktree.removePullRequest.prune.confirm.message",
                lines.joinToString(separator = "\n")
            )
        )
            .yesText(DiffyBundle.message("worktree.removePullRequest.prune.confirm.delete"))
            .noText(DiffyBundle.message("worktree.removePullRequest.prune.confirm.keep"))
            .asWarning()
            .ask(project)
    }

    /** Shows the aggregated outcome of pruning all watched projects as at most two notifications. */
    private fun showPruneSummary(summary: WorktreePruneSummary) {
        val nothingRemoved = summary.removed == 0 && summary.failedRemovals == 0
        if (nothingRemoved) {
            if (summary.unverifiable == 0) {
                showPruneNotification(
                    contentKey = "workspace.watchedProjects.prune.none",
                    type = NotificationType.INFORMATION
                )
            }
        } else if (summary.failedRemovals > 0) {
            showPruneNotification(
                contentKey = "workspace.watchedProjects.prune.partial",
                type = NotificationType.WARNING,
                contentArgs = listOf(summary.removed, summary.failedRemovals)
            )
        } else {
            showPruneNotification(
                contentKey = "workspace.watchedProjects.prune.done",
                type = NotificationType.INFORMATION,
                contentArgs = listOf(summary.removed, summary.projectsWithRemovals)
            )
        }
        if (summary.unverifiable > 0) {
            showPruneNotification(
                contentKey = "workspace.watchedProjects.prune.failedCheck",
                type = NotificationType.WARNING
            )
        }
    }

    private fun showPruneNotification(contentKey: String, type: NotificationType, contentArgs: List<Any> = emptyList()) {
        NotificationGroupManager.getInstance()
            .getNotificationGroup(NOTIFICATION_GROUP_ID)
            .createNotification(
                title = DiffyBundle.message("workspace.watchedProjects.prune.title"),
                content = DiffyBundle.message(contentKey, *contentArgs.toTypedArray()),
                type = type
            ).notify(project)
    }

    /**
     * The "Remove work tree" action of a failed open balloon. The user already chose the action, so the shared dialog
     * appears only when the removal would lose uncommitted work or local-only commits.
     */
    private fun removeWatchedWorktree(mapping: WatchedProjectMapping, worktree: WatchedProjectWorktreeRow, prNumber: Long) {
        LOG.debug("Removing the work tree of PR #$prNumber from the failed open balloon")
        worktreeRemovalLauncher.remove(
            sourceCheckoutRoot = Path.of(mapping.localFolderPath),
            worktreePath = worktree.worktreePath,
            prNumber = prNumber,
            confirmation = RemovalConfirmation.ONLY_WHEN_LOSING_WORK,
            onFinished = watchedProjectsViewModel::reloadWorktrees
        )
    }

    /**
     * The remove button of a Watched Projects work tree row. It asks first, and warns when the work tree has uncommitted
     * or untracked changes, then removes the work tree like [removeWatchedWorktree].
     */
    private fun confirmAndRemoveWatchedWorktree(mapping: WatchedProjectMapping, worktree: WatchedProjectWorktreeRow) {
        worktreeRemovalLauncher.remove(
            sourceCheckoutRoot = Path.of(mapping.localFolderPath),
            worktreePath = worktree.worktreePath,
            prNumber = worktree.prNumber,
            confirmation = RemovalConfirmation.ALWAYS,
            onFinished = watchedProjectsViewModel::reloadWorktrees
        )
    }

    companion object {
        private val LOG = logger<DiffyOtherProjectsPanel>()

        /** The registered notification group id declared in plugin.xml; reused for the worktree failure balloon. */
        private const val NOTIFICATION_GROUP_ID = "Diffy"

        /** Upper bound on the git error text shown in the worktree failure balloon so it stays readable. */
        private const val MAX_WORKTREE_FAILURE_POPUP_LENGTH = 600
    }
}

/** Reads the Watched Projects data from [configurationService]. */
private class ConfigurationWatchedProjectsDataSource(private val configurationService: DiffyConfigurationService) : WatchedProjectsDataSource {
    override fun organizationUrlOrNull(): String? {
        return configurationService.organizationUrlOrNull()
    }

    override fun isProjectsDirectorySet(): Boolean {
        return configurationService.projectsDirectoryOrNull() != null
    }

    override fun watchedProjectsWithLocalPaths(): List<WatchedProjectMapping> {
        return configurationService.watchedProjectsForCurrentWorkspaceWithLocalPaths()
    }

    override fun repoAvatarUrls(): Map<String, String> {
        return configurationService.repoAvatarUrlsForCurrentWorkspace()
    }

    override fun workTreeDirectoryOrNull(): Path? {
        return configurationService.workTreeDirectoryOrNull()?.let { directory -> Path.of(directory) }
    }

    override fun setWatched(mapping: WatchedProjectMapping, watched: Boolean) {
        configurationService.setWatched(mapping = mapping, watched = watched)
    }

    override fun setAllWatched(watched: Boolean) {
        configurationService.setAllWatched(watched = watched)
    }

    override fun showOnlyWatched(): Boolean {
        return configurationService.watchedProjectsShowOnlyWatched()
    }

    override fun setShowOnlyWatched(showOnlyWatched: Boolean) {
        configurationService.saveWatchedProjectsShowOnlyWatched(showOnlyWatched = showOnlyWatched)
    }

    override suspend fun rescan(clearFirst: Boolean): WatchedProjectsDiscoveryResult {
        return configurationService.rescanWatchedProjects(clearFirst = clearFirst)
    }
}

/** Reads the Pull Requests configuration and listings from the configuration, current project, authored-PR, and watched-projects services. */
private class ServicePullRequestsDataSource(
    private val configurationService: DiffyConfigurationService,
    private val authoredPullRequestService: DiffyAuthoredPullRequestService,
    private val watchedPullRequestService: DiffyWatchedProjectsPullRequestService,
    private val currentProjectCoordinator: DiffyCurrentProjectCoordinator
) : PullRequestsDataSource {
    override fun organizationUrlOrNull(): String? {
        return configurationService.organizationUrlOrNull()
    }

    override fun projectsDirectoryOrNull(): String? {
        return configurationService.projectsDirectoryOrNull()
    }

    override fun watchedRepoSlugs(): List<String> {
        return configurationService.watchedRepoSlugsForCurrentWorkspace()
    }

    override fun repoAvatarUrls(): Map<String, String> {
        return configurationService.repoAvatarUrlsForCurrentWorkspace()
    }

    override suspend fun lookupCurrentProject(refresh: PullRequestCacheRefresh): CurrentProjectLookup {
        return currentProjectCoordinator.lookupCurrentProject(refresh = refresh)
    }

    override suspend fun listCurrentProject(refresh: PullRequestCacheRefresh): CurrentProjectListing {
        return currentProjectCoordinator.listCurrentProject(refresh = refresh)
    }

    override suspend fun listAuthored(organizationUrl: String, refresh: PullRequestCacheRefresh): AuthoredPullRequestListResult {
        // The Pull Requests de-duplicates against the repository listings, so no repository is excluded here.
        return authoredPullRequestService.listAuthoredPullRequests(
            organizationUrl = organizationUrl,
            excludedRepoSlug = null,
            refresh = refresh
        )
    }

    override suspend fun listWatched(
        organizationUrl: String,
        repoSlugs: List<String>,
        excludedRepoSlug: String?,
        refresh: PullRequestCacheRefresh
    ): WatchedPullRequestListResult {
        return watchedPullRequestService.listWatchedPullRequests(
            organizationUrl = organizationUrl,
            repoSlugs = repoSlugs,
            excludedRepoSlug = excludedRepoSlug,
            refresh = refresh
        )
    }

    /**
     * The Pull Requests Refresh re-scan: carries over the watched choices and only re-checks what the scan finds. Failures are
     * logged and the stored set stays in use, so the pull request load goes on.
     */
    override suspend fun recheckWatchedProjects() {
        LOG.info("User requested Pull Requests refresh; re-checking watched projects")
        val result = configurationService.rescanWatchedProjects(clearFirst = false)
        LOG.info(
            "Watched projects re-check finished: ${result::class.simpleName}, " +
                "${configurationService.watchedRepoSlugsForCurrentWorkspace().size} watched"
        )
    }

    private companion object {
        private val LOG = logger<ServicePullRequestsDataSource>()
    }
}

/** The two cards a Workspace scope tab root can show. */
private enum class ViewCard {
    Content,
    NotConfigured
}

/**
 * The Compose body of one Workspace scope tab root (the Pull Requests or Watched Projects).
 *
 * It switches between the not-configured card and the content card, which carries the [WorkspaceHeader] of the PR
 * Overview root, driven by Compose state instead of the Swing CardLayout the panel used before. The optional
 * [excludeContent] slot carries the Exclude: checkboxes inline into the header row; the Watched Projects tab passes
 * nothing, so it shows no header and no checkboxes.
 */
@Composable
private fun WorkspaceRootContent(
    card: ViewCard,
    headerState: WorkspaceHeaderState?,
    onRefreshRequested: () -> Unit,
    onGoToSettings: () -> Unit,
    onOpenBoardRequested: (() -> Unit)? = null,
    onOpenPlanToPrRequested: (() -> Unit)? = null,
    excludeContent: (@Composable androidx.compose.foundation.layout.RowScope.() -> Unit)? = null,
    content: @Composable () -> Unit
) {
    Box(modifier = Modifier.fillMaxSize().padding(8.dp)) {
        when (card) {
            ViewCard.NotConfigured -> {
                NotConfiguredContent(onGoToSettings = onGoToSettings)
            }
            ViewCard.Content -> {
                Column(modifier = Modifier.fillMaxSize()) {
                    if (headerState != null) {
                        WorkspaceHeader(
                            state = headerState,
                            onRefreshRequested = onRefreshRequested,
                            excludeContent = excludeContent ?: {},
                            onOpenBoardRequested = onOpenBoardRequested,
                            onOpenPlanToPrRequested = onOpenPlanToPrRequested
                        )
                    }
                    Box(modifier = Modifier.weight(1f)) {
                        content()
                    }
                }
            }
        }
    }
}