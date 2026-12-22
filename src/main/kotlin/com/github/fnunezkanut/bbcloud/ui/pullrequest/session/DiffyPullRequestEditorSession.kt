@file:Suppress("ktlint:standard:function-naming")
@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.github.fnunezkanut.bbcloud.ui.pullrequest.session

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.bitbucket.BitbucketRepositoryUrls
import com.github.fnunezkanut.bbcloud.bitbucket.BuildState
import com.github.fnunezkanut.bbcloud.bitbucket.CommentChange
import com.github.fnunezkanut.bbcloud.bitbucket.CommentImageRejection
import com.github.fnunezkanut.bbcloud.bitbucket.CommentImageUploadResult
import com.github.fnunezkanut.bbcloud.bitbucket.DiffyOpenPullRequestService
import com.github.fnunezkanut.bbcloud.bitbucket.ItemCount
import com.github.fnunezkanut.bbcloud.bitbucket.MentionNames
import com.github.fnunezkanut.bbcloud.bitbucket.MergeChecksBackoff
import com.github.fnunezkanut.bbcloud.bitbucket.MergeChecksFailure
import com.github.fnunezkanut.bbcloud.bitbucket.MergeChecksResult
import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestAction
import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestActionResult
import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestBuildStatus
import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestComment
import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestConversation
import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestDeclineDecision
import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestDetails
import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestInlineCommentIndex
import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestNotOpenCheck
import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestReviewer
import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestState
import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestSummary
import com.github.fnunezkanut.bbcloud.bitbucket.ReviewerCandidate
import com.github.fnunezkanut.bbcloud.bitbucket.ReviewerCandidates
import com.github.fnunezkanut.bbcloud.bitbucket.ReviewerChange
import com.github.fnunezkanut.bbcloud.bitbucket.TaskChange
import com.github.fnunezkanut.bbcloud.bitbucket.TaskEdits
import com.github.fnunezkanut.bbcloud.config.DiffyConfigurationService
import com.github.fnunezkanut.bbcloud.git.DiffyBranchCheckoutService
import com.github.fnunezkanut.bbcloud.git.DiffyPrBranchSyncService
import com.github.fnunezkanut.bbcloud.git.DiffyPullRequestBranchDiffService
import com.github.fnunezkanut.bbcloud.git.PrBranchSyncSnapshot
import com.github.fnunezkanut.bbcloud.git.PrBranchesSyncedListener
import com.github.fnunezkanut.bbcloud.project.PullRequestWorktreeMatch
import com.github.fnunezkanut.bbcloud.project.PullRequestWorktreeProject
import com.github.fnunezkanut.bbcloud.review.DiffyKnownUsersCache
import com.github.fnunezkanut.bbcloud.review.DiffyPullRequestReviewState
import com.github.fnunezkanut.bbcloud.review.DiffyWorktreePullRequestContext
import com.github.fnunezkanut.bbcloud.review.PageReloadRequest
import com.github.fnunezkanut.bbcloud.review.WorktreeBehindDestinationBarViewModel
import com.github.fnunezkanut.bbcloud.review.WorktreeLocalBehindRemoteBarViewModel
import com.github.fnunezkanut.bbcloud.review.WorktreePullRequestPageReloader
import com.github.fnunezkanut.bbcloud.review.WorktreeTodoBannerViewModel
import com.github.fnunezkanut.bbcloud.review.snapshotMatchesBranches
import com.github.fnunezkanut.bbcloud.ui.air.AirPullRequestRebaser
import com.github.fnunezkanut.bbcloud.ui.components.DiffyTooltip
import com.github.fnunezkanut.bbcloud.ui.diff.DiffyPullRequestDiffCommentService
import com.github.fnunezkanut.bbcloud.ui.main.CheckedOutBranchPanel
import com.github.fnunezkanut.bbcloud.ui.main.CommentEditor
import com.github.fnunezkanut.bbcloud.ui.main.CommentMentionSource
import com.github.fnunezkanut.bbcloud.ui.main.CommentTaskEditor
import com.github.fnunezkanut.bbcloud.ui.main.DefaultCommentMentionSource
import com.github.fnunezkanut.bbcloud.ui.main.DescriptionEditor
import com.github.fnunezkanut.bbcloud.ui.main.GitRowStatus
import com.github.fnunezkanut.bbcloud.ui.main.PullRequestActionVisibility
import com.github.fnunezkanut.bbcloud.ui.main.PullRequestMentionPeople
import com.github.fnunezkanut.bbcloud.ui.main.ReviewerEditor
import com.github.fnunezkanut.bbcloud.ui.main.TaskEditor
import com.github.fnunezkanut.bbcloud.ui.pullrequest.decline.ClosedPullRequestWorktreeCleanupCompletion
import com.github.fnunezkanut.bbcloud.ui.pullrequest.decline.ClosedPullRequestWorktreeCleanupRequest
import com.github.fnunezkanut.bbcloud.ui.pullrequest.decline.DiffyDeclineReasonDialog
import com.github.fnunezkanut.bbcloud.ui.pullrequest.decline.DiffyPullRequestDeclineCoordinator
import com.github.fnunezkanut.bbcloud.ui.pullrequest.decline.PullRequestDeclineCompletion
import com.github.fnunezkanut.bbcloud.ui.pullrequest.decline.PullRequestDeclineRequest
import com.github.fnunezkanut.bbcloud.ui.pullrequest.editor.DiffyPullRequestEditorActivation
import com.github.fnunezkanut.bbcloud.ui.pullrequest.editor.DiffyPullRequestEditorRestoration
import com.github.fnunezkanut.bbcloud.ui.pullrequest.editor.DiffyPullRequestEditorRestorationRequest
import com.github.fnunezkanut.bbcloud.ui.pullrequest.editor.DiffyPullRequestReviewBarRefresh
import com.github.fnunezkanut.bbcloud.ui.pullrequest.editor.DiffyPullRequestVirtualFile
import com.github.fnunezkanut.bbcloud.ui.pullrequest.editor.WorktreePullRequestChangedFilesToolWindowOpener
import com.github.fnunezkanut.bbcloud.ui.pullrequest.editor.selectedVirtualFile
import com.intellij.ide.BrowserUtil
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.serviceIfCreated
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.FileEditorManagerListener
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.ui.EditorNotifications
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.jewel.bridge.compose
import org.jetbrains.jewel.ui.component.Icon
import org.jetbrains.jewel.ui.component.Link
import org.jetbrains.jewel.ui.component.OutlinedButton
import org.jetbrains.jewel.ui.component.Text
import org.jetbrains.jewel.ui.icons.AllIconsKeys
import java.awt.BorderLayout
import java.nio.file.Path
import javax.swing.JComponent
import javax.swing.JPanel
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/** Owns the pull-request detail state and requests for one editor tab. */
class DiffyPullRequestEditorSession(
    private val project: Project,
    private val file: DiffyPullRequestVirtualFile,
    private val configurationService: DiffyConfigurationService,
    private val openPullRequestService: DiffyOpenPullRequestService,
    private val branchCheckoutService: DiffyBranchCheckoutService,
    private val branchDiffService: DiffyPullRequestBranchDiffService,
    parentDisposable: Disposable,
    private val selectedFileProvider: () -> DiffyPullRequestVirtualFile? = {
        FileEditorManager.getInstance(project).selectedVirtualFile() as? DiffyPullRequestVirtualFile
    },
    private val onEdtDispatcher: (() -> Unit) -> Unit = { action ->
        ApplicationManager.getApplication().invokeLater(action)
    },
    private val declineCoordinator: DiffyPullRequestDeclineCoordinator = DiffyPullRequestDeclineCoordinator.getInstance()
) : Disposable {
    val boundPullRequestId: Long = file.pullRequestPath.pullRequestId

    private val sessionDisposable = Disposer.newDisposable("DiffyPullRequestEditorSession")
    private val coroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var displayedSummary: PullRequestSummary? = file.getUserData(DiffyPullRequestVirtualFile.PULL_REQUEST_SUMMARY_KEY)
    private var displayedPullRequestId: Long? = null
    private var repositoryWebUrl: String = file.getUserData(DiffyPullRequestVirtualFile.REPOSITORY_WEB_URL_KEY).orEmpty()
    private var branchName: String = file.getUserData(DiffyPullRequestVirtualFile.BRANCH_NAME_KEY)
        ?: displayedSummary?.sourceBranch.orEmpty()
    private var organizationUrl: String? = file.getUserData(DiffyPullRequestVirtualFile.ORGANIZATION_URL_KEY)
        ?: file.pullRequestPath.workspaceUrl

    private var isActionInProgress = false
    private var isReloadInProgress = false
    private var isReviewerUpdateInProgress = false
    private var isTaskUpdateInProgress = false
    private var isCommentUpdateInProgress = false

    /** Counts started comment changes, so a reload that began before a change can tell its result may be older than the change. */
    private var commentChangeGeneration = 0
    private var overviewReloadQueuedDuringCommentChange = false
    private var inlineReloadQueuedDuringCommentChange = false
    private var isDescriptionUpdateInProgress = false
    private var loadedInlineCommentsPullRequestId: Long? = null
    private var loadedInlineComments: List<PullRequestComment>? = null
    private var inlineCommentIndex: PullRequestInlineCommentIndex? = null
    private val fileCommentCountsLoadState = PullRequestFileCommentCountsLoadState()
    private var disposed = false
    private var isTakenOver = false
    private var takeoverComponent: JComponent? = null
    private var takeoverCleanupViewModel: TakeoverCleanupViewModel? = null
    private var isCleanupInProgress = false
    private var pollerStarted = false
    private var pollerJob: Job? = null

    /** Spaces out the mergeability requests after an HTTP 429. Read from the EDT and from the poller. */
    private val mergeChecksBackoff = MergeChecksBackoff()

    /** The running request for the deferred Git check; a newer request cancels it. */
    private var gitMergeabilityJob: Job? = null

    /** Waits out the rate limit and then reads the merge checks again. */
    private var mergeChecksRetryJob: Job? = null

    /** The builds of the last overview; a build in progress is one reason to re-read the merge checks. Touched on the EDT only. */
    private var lastOverviewBuilds: List<PullRequestBuildStatus>? = null

    /** Background re-reads in a row that found nothing new, while only a build in progress asked for them. Touched on the EDT only. */
    private var unchangedBuildRefreshes = 0

    /** Looks up the Activity card mentions that the shown conversation could not name yet. */
    private var conversationMentionJob: Job? = null

    /** Looks up the inline comment mentions that the diff and file cards could not name yet. */
    private var inlineMentionJob: Job? = null

    /** The people on this pull request offered as the top mention tier. */
    private val mentionPeople = PullRequestMentionPeople()

    /** The @mention suggestion source for this PR page's comment composers. */
    private val mentionSource: CommentMentionSource = DefaultCommentMentionSource(
        pullRequestPeople = { mentionPeople.candidates() },
        recentlySeen = { DiffyKnownUsersCache.getInstance().candidates(workspace = currentMentionWorkspace()) },
        loadWorkspaceMembers = {
            val basePath = project.basePath
            val url = organizationUrl ?: configurationService.organizationUrlOrNull()
            if (basePath == null || url == null) {
                null
            } else {
                openPullRequestService.mentionWorkspaceMembers(projectBasePath = basePath, organizationUrl = url)
            }
        },
        currentUser = { checkedOutBranchPanel.currentUserUuid() }
    )

    private val checkedOutBranchPanel = CheckedOutBranchPanel(
        configurationService = configurationService,
        coroutineScope = coroutineScope,
        onRefreshRequested = { reloadPullRequestPage(syncBranches = true) },
        onActionRequested = { action -> performPullRequestAction(action) },
        onRetryChecksRequested = { retryMergeChecks() },
        onRebaseWithAi = { rebaseWithAi() },
        isRebaseAvailable = { AirPullRequestRebaser.isAvailableIn(project) },
        reviewerEditor = object : ReviewerEditor {
            override fun addReviewer(candidate: ReviewerCandidate) {
                updateReviewer(change = ReviewerChange.Add(candidate.uuid), displayName = candidate.displayName)
            }

            override fun removeReviewer(reviewer: PullRequestReviewer) {
                updateReviewer(change = ReviewerChange.Remove(reviewer.uuid), displayName = reviewer.displayName)
            }

            override fun loadCandidates(onLoaded: (ReviewerCandidates?) -> Unit) {
                loadReviewerCandidates(onLoaded)
            }
        },
        taskEditor = object : TaskEditor {
            override fun createTask(content: String) {
                updateTasks(TaskChange.Create(content))
            }

            override fun setTasksResolved(taskIds: List<Long>, resolved: Boolean) {
                updateTasks(TaskChange.SetResolved(taskIds = taskIds, resolved = resolved))
            }

            override fun saveTaskEdits(edits: TaskEdits) {
                updateTasks(TaskChange.Edit(edits))
            }
        },
        commentEditor = object : CommentEditor {
            override fun project(): Project {
                return this@DiffyPullRequestEditorSession.project
            }

            override fun addComment(content: String, onResult: (Boolean) -> Unit) {
                addPullRequestComment(content = content, onResult = onResult)
            }

            override fun applyCommentChange(change: CommentChange, onResult: (Boolean) -> Unit) {
                updateComment(change = change, onResult = onResult)
            }

            override fun uploadCommentImage(file: Path, onResult: (CommentImageUploadResult) -> Unit) {
                uploadPullRequestImage(file = file, onResult = onResult)
            }
        },
        descriptionEditor = object : DescriptionEditor {
            override fun updateDescription(content: String, onResult: (Boolean) -> Unit) {
                submitDescriptionUpdate(content = content, onResult = onResult)
            }
        },
        mentionSource = mentionSource,
        commentTaskEditor = CommentTaskEditor { change, onResult -> applyCommentTaskChange(change = change, onResult = onResult) }
    )

    val component: JPanel = JPanel(BorderLayout()).apply {
        add(checkedOutBranchPanel.component, BorderLayout.CENTER)
    }

    /**
     * The shared page-reload handler registered with [WorktreePullRequestPageReloader] so the work tree banner's
     * refresh button drives the same full-panel reload as the editor header did. Held as a field so dispose can
     * unregister exactly this handler.
     */
    private val reloadHandler: (PageReloadRequest) -> Unit = { request ->
        reloadPullRequestPage(revealNewestActivity = request.revealNewestActivity, syncBranches = request.syncBranches)
    }

    /**
     * Carries the "reveal the newest activity" flag of a reload that was skipped because [isReloadInProgress] was
     * already true, so the running reload applies it. Reset once consumed.
     */
    private var pendingRevealNewestActivity = false

    /** Like [pendingRevealNewestActivity], but for the request to sync the pull request branches. */
    private var pendingSyncBranches = false

    init {
        Disposer.register(parentDisposable, sessionDisposable)
        checkedOutBranchPanel.attachProject(project = project, parentDisposable = sessionDisposable)
        WorktreePullRequestPageReloader.getInstance(project).registerSessionReloadHandler(reloadHandler)
        subscribeToBranchSyncChanges()
        displayedSummary?.let { summary -> bind(summary = summary) } ?: loadRestoredPullRequest()
    }

    /**
     * Reloads the line totals whenever the sync service reports a change of the branch state, for example after the
     * window-open sync, because the destination tip may have moved.
     */
    private fun subscribeToBranchSyncChanges() {
        if (project.isDisposed) {
            return
        }
        project.messageBus.connect(sessionDisposable).subscribe(
            DiffyPrBranchSyncService.PR_BRANCHES_SYNCED,
            PrBranchesSyncedListener { snapshot -> onBranchesSynced(snapshot = snapshot) }
        )
    }

    private fun onBranchesSynced(snapshot: PrBranchSyncSnapshot) {
        invokeOnEdt {
            if (disposed) {
                return@invokeOnEdt
            }
            val summary = displayedSummary ?: return@invokeOnEdt
            val matches = snapshotMatchesBranches(
                snapshot = snapshot,
                sourceBranch = summary.sourceBranch,
                destinationBranch = summary.destinationBranch
            )
            if (!matches) {
                return@invokeOnEdt
            }
            loadPullRequestLineTotals(summary)
        }
    }

    private fun loadRestoredPullRequest() {
        val request = DiffyPullRequestEditorRestoration.request(
            projectBasePath = project.basePath,
            file = file
        ) ?: return
        loadRestoredPullRequestDetails(
            scope = coroutineScope,
            request = request,
            detailsLoader = { restorationRequest ->
                openPullRequestService.pullRequestDetails(
                    projectBasePath = restorationRequest.projectBasePath,
                    organizationUrl = restorationRequest.organizationUrl,
                    pullRequestId = restorationRequest.pullRequestId
                )
            },
            onHydrated = { details ->
                invokeOnEdt {
                    if (details == null) {
                        LOG.info("Cannot restore pull request editor for #${request.pullRequestId}: details are unavailable")
                        return@invokeOnEdt
                    }
                    val summary = details.summary
                    rememberRecentDetails(pullRequestId = summary.id, details = details)
                    file.setPullRequestSummary(summary)
                    file.putUserData(DiffyPullRequestVirtualFile.REPOSITORY_WEB_URL_KEY, summary.webUrl)
                    file.putUserData(DiffyPullRequestVirtualFile.BRANCH_NAME_KEY, summary.sourceBranch)
                    file.putUserData(DiffyPullRequestVirtualFile.ORGANIZATION_URL_KEY, request.organizationUrl)
                    repositoryWebUrl = summary.webUrl
                    branchName = summary.sourceBranch
                    organizationUrl = request.organizationUrl
                    bind(summary = summary)
                    activateRestoredSelectionIfNeeded()
                }
            }
        )
    }

    private fun activateRestoredSelectionIfNeeded() {
        val selectedFile = selectedFileProvider()
        activateRestoredPullRequestSelection(
            selectedFile = selectedFile,
            file = file,
            reviewState = DiffyPullRequestReviewState.getInstance(project),
            onReviewStateChanged = {
                DiffyPullRequestDiffCommentService.getInstance(project).refreshOpenEditors()
            }
        )
    }

    fun select() {
        if (disposed) {
            return
        }
        val pullRequestId = displayedPullRequestId ?: return
        val reviewState = DiffyPullRequestReviewState.getInstance(project)
        val wasBound = reviewState.activePullRequestId != pullRequestId
        reviewState.bindPullRequest(pullRequestId)
        if (wasBound) {
            EditorNotifications.getInstance(project).updateAllNotifications()
        }
        if (loadedInlineCommentsPullRequestId == pullRequestId) {
            reviewState.updateInlineComments(
                pullRequestId = pullRequestId,
                index = inlineCommentIndex
            )
            DiffyPullRequestDiffCommentService.getInstance(project).refreshOpenEditors()
        } else {
            loadPullRequestInlineComments(force = false)
        }
    }

    private fun bind(summary: PullRequestSummary, inPlaceRefresh: Boolean = false, revealNewestActivity: Boolean = false, branchesJustSynced: Boolean = false) {
        val previousPullRequestId = displayedPullRequestId
        displayedSummary = summary
        displayedPullRequestId = summary.id
        if (previousPullRequestId != summary.id && !project.isDisposed) {
            conversationMentionJob?.cancel()
            mentionPeople.clear()
            // Clear the banner's stale whole-PR line totals immediately on a PR switch (decision 3a).
            WorktreeTodoBannerViewModel.getInstance(project).clearLineTotals()
        }
        evaluatePullRequestState(summary)
        fileCommentCountsLoadState.bind(summary.id)
        branchName = summary.sourceBranch
        checkedOutBranchPanel.bind(
            repositoryWebUrl = repositoryWebUrl,
            branchName = branchName,
            summary = summary,
            organizationUrl = organizationUrl ?: configurationService.organizationUrlOrNull(),
            workspace = BitbucketRepositoryUrls.workspaceFromOrganizationUrl(file.pullRequestPath.workspaceUrl).orEmpty(),
            repositorySlug = file.pullRequestPath.repositorySlug,
            repositoryAvatarUrl = configurationService.repoAvatarUrlsForCurrentWorkspace()[file.pullRequestPath.repositorySlug],
            coroutineScope = coroutineScope
        )
        loadPullRequestLineTotals(summary)
        loadPullRequestOverview(
            summary = summary,
            inPlaceRefresh = inPlaceRefresh,
            revealNewestActivity = revealNewestActivity,
            loadGitMergeability = true
        )
        loadPullRequestInlineComments(force = true)
        loadPullRequestDetails(pullRequestId = summary.id, refresh = DetailsRefresh.Initial)
        startStatefulPoller()
        // A sync that just ran in this reload already fetched, so the evaluation does not fetch a second time.
        refreshLocalBehindRemote(fetch = !branchesJustSynced)
        // Open the PR Changes tool window on the left as if "Show Changes" had been clicked, but only when the page
        // first shows a PR (not on an in-place reload of the same PR), so a refresh does not re-activate the tool
        // window under the user. The opener no-ops safely when the project is disposed or the tool window is not
        // available (for example not a worktree).
        if (!inPlaceRefresh && previousPullRequestId != summary.id) {
            autoOpenChangedFiles(summary)
        }
    }

    /**
     * Shows and activates the plugin's PR Changes tool window for [summary]'s three-dot branch diff, mirroring the
     * worktree banner's "Show Changes" button. Dispatched on the EDT because the opener is [RequiresEdt]; it exits
     * quietly when the branch names are missing or the tool window is unavailable.
     */
    private fun autoOpenChangedFiles(summary: PullRequestSummary) {
        val destinationBranch = summary.destinationBranch
        val sourceBranch = summary.sourceBranch
        if (destinationBranch.isBlank() || sourceBranch.isBlank()) {
            LOG.info("Not auto-opening changed files for pull request #${summary.id}: branch names are not resolved")
            return
        }
        LOG.info("Auto-opening the changed files tool window for pull request #${summary.id}")
        invokeOnEdt {
            if (summary.id != displayedPullRequestId) {
                LOG.debug("Skipping auto-open of changed files for #${summary.id}; this editor now shows #$displayedPullRequestId")
                return@invokeOnEdt
            }
            // The session binds before the platform reports the PR file as opened. On 2026.3 the platform applies the
            // project's default tool window layout (the Agent Threads layout extension) between beforeFileOpened and
            // fileOpened, which hides a tool window activated earlier. So wait for the PR file to be opened first.
            if (FileEditorManager.getInstance(project).isFileOpen(file)) {
                activateChangedFilesAfterLayout(summary = summary, destinationBranch = destinationBranch, sourceBranch = sourceBranch)
                return@invokeOnEdt
            }
            val connection = project.messageBus.connect(sessionDisposable)
            connection.subscribe(
                FileEditorManagerListener.FILE_EDITOR_MANAGER,
                object : FileEditorManagerListener {
                    override fun fileOpened(source: FileEditorManager, openedFile: VirtualFile) {
                        if (openedFile != file) {
                            return
                        }
                        connection.disconnect()
                        activateChangedFilesAfterLayout(summary = summary, destinationBranch = destinationBranch, sourceBranch = sourceBranch)
                    }
                }
            )
        }
    }

    /**
     * Activates the PR Changes tool window through [ToolWindowManager.invokeLater], which runs after the tool window
     * manager has applied its layout, so a layout pass does not hide the window right after it is shown.
     */
    private fun activateChangedFilesAfterLayout(summary: PullRequestSummary, destinationBranch: String, sourceBranch: String) {
        ToolWindowManager.getInstance(project).invokeLater {
            if (disposed || project.isDisposed) {
                return@invokeLater
            }
            if (summary.id != displayedPullRequestId) {
                LOG.debug("Skipping auto-open of changed files for #${summary.id}; this editor now shows #$displayedPullRequestId")
                return@invokeLater
            }
            WorktreePullRequestChangedFilesToolWindowOpener.open(
                project = project,
                pullRequestId = summary.id,
                destinationBranch = destinationBranch,
                sourceBranch = sourceBranch
            )
        }
    }

    private fun reloadPullRequestPage(revealNewestActivity: Boolean = false, syncBranches: Boolean = false) {
        val pullRequestId = displayedPullRequestId ?: boundPullRequestId
        if (disposed) {
            LOG.debug("Skipping pull request page reload for #$pullRequestId; editor is disposed")
            return
        }
        if (isTakenOver) {
            LOG.debug("Skipping pull request page reload for #$pullRequestId; view was taken over")
            return
        }
        if (isReloadInProgress) {
            // Remember the reveal so the running reload applies it, instead of losing it to the overlap.
            pendingRevealNewestActivity = pendingRevealNewestActivity || revealNewestActivity
            pendingSyncBranches = pendingSyncBranches || syncBranches
            LOG.debug("Skipping pull request page reload for #$pullRequestId; reload is already in progress")
            return
        }
        val basePath = project.basePath
        val url = organizationUrl ?: configurationService.organizationUrlOrNull()
        if (basePath == null || url == null) {
            LOG.info("Cannot reload pull request page for #$pullRequestId: project base path or organization URL is unavailable")
            return
        }
        LOG.info("Reloading pull request page for #$pullRequestId")
        LOG.debug("Reloading pull request #$pullRequestId in place")
        val shouldSyncBranches = syncBranches || pendingSyncBranches
        pendingSyncBranches = false
        isReloadInProgress = true
        setReloadRefreshEnabled(false)
        resetReloadableState()
        coroutineScope.launch {
            val details = try {
                openPullRequestService.pullRequestDetails(
                    projectBasePath = basePath,
                    organizationUrl = url,
                    pullRequestId = pullRequestId
                )
            } catch (exception: Exception) {
                if (exception is CancellationException) {
                    throw exception
                }
                invokeOnEdt {
                    isReloadInProgress = false
                    setReloadRefreshEnabled(true)
                    LOG.warn("Failed to reload pull request #$pullRequestId", exception)
                }
                return@launch
            }
            // Sync before binding, so the bound page already reads the fast-forwarded refs. The refresh stays disabled
            // until the bind, so its spinner covers the sync.
            val branchesSynced = shouldSyncBranches && details != null && details.summary.state == PullRequestState.Open
            if (branchesSynced) {
                syncPullRequestBranchesQuietly(summary = details.summary)
            }
            invokeOnEdt {
                isReloadInProgress = false
                setReloadRefreshEnabled(true)
                if (details == null) {
                    LOG.warn("Reload of pull request #$pullRequestId returned no details; leaving the current view in place")
                    return@invokeOnEdt
                }
                val summary = details.summary
                file.setPullRequestSummary(summary)
                file.putUserData(DiffyPullRequestVirtualFile.REPOSITORY_WEB_URL_KEY, summary.webUrl)
                file.putUserData(DiffyPullRequestVirtualFile.BRANCH_NAME_KEY, summary.sourceBranch)
                file.putUserData(DiffyPullRequestVirtualFile.ORGANIZATION_URL_KEY, url)
                repositoryWebUrl = summary.webUrl
                branchName = summary.sourceBranch
                organizationUrl = url
                rememberRecentDetails(pullRequestId = summary.id, details = details)
                // Apply the reveal asked for by this reload, plus any reveal remembered from a reload that overlapped it.
                val revealActivity = revealNewestActivity || pendingRevealNewestActivity
                pendingRevealNewestActivity = false
                bind(
                    summary = summary,
                    inPlaceRefresh = true,
                    revealNewestActivity = revealActivity,
                    branchesJustSynced = branchesSynced
                )
                refreshWorkTreePullRequestContext(pullRequestId = summary.id)
            }
        }
    }

    /**
     * Toggles the refresh-enabled state on both the detail panel's header and the shared work tree banner, so the
     * banner's refresh button reflects an in-flight reload driven from the editor session. Called on the EDT.
     */
    private fun setReloadRefreshEnabled(enabled: Boolean) {
        checkedOutBranchPanel.setRefreshEnabled(enabled)
        if (!project.isDisposed) {
            WorktreeTodoBannerViewModel.getInstance(project).setRefreshEnabled(enabled)
        }
    }

    private fun resetReloadableState() {
        loadedInlineCommentsPullRequestId = null
        loadedInlineComments = null
        inlineCommentIndex = null
    }

    private fun buildTakeoverComponent(webUrl: String): JComponent {
        val cleanupViewModel = TakeoverCleanupViewModel(showCleanupButton = canCleanupClosedWorktree())
        takeoverCleanupViewModel = cleanupViewModel
        return compose {
            TakeoverContent(
                text = DiffyBundle.message("main.branch.closed.notOpen"),
                tooltip = DiffyBundle.message("main.branch.closed.openInBitbucket"),
                onOpenBitbucket = {
                    LOG.info("User opened closed pull request #$boundPullRequestId in Bitbucket")
                    BrowserUtil.browse(webUrl)
                },
                cleanupButtonLabel = DiffyBundle.message("main.branch.closed.cleanup.button"),
                viewModel = cleanupViewModel,
                onCleanupWorktree = { onCleanupClosedPullRequestWorktree() }
            )
        }
    }

    /**
     * Whether the closed-PR takeover should offer the "Cleanup this PR Work Tree" button (decisions 3a and 6a): the
     * project must be a pull-request work tree, a work tree directory must be configured, and the project base path
     * must be exactly the expected `$workTreeDirectory/$repoSlug--pr-$prNumber` path for this pull request. When any of
     * these does not hold the button is omitted entirely rather than shown only to error on click.
     */
    private fun canCleanupClosedWorktree(): Boolean {
        val basePath = project.basePath ?: return false
        if (!DiffyPullRequestReviewBarRefresh.isPullRequestWorkTree(basePath)) {
            return false
        }
        val workTreeDirectory = configurationService.workTreeDirectoryOrNull() ?: return false
        val expectedPath = PullRequestWorktreeMatch.expectedWorktreePath(
            projectBasePath = basePath,
            workTreeDirectory = workTreeDirectory,
            currentRepositorySlug = file.pullRequestPath.repositorySlug,
            currentPullRequestId = boundPullRequestId,
            declinedRepositorySlug = file.pullRequestPath.repositorySlug,
            declinedPullRequestId = boundPullRequestId
        )
        return expectedPath != null
    }

    private fun showTakeover(webUrl: String) {
        if (isTakenOver) {
            return
        }
        isTakenOver = true
        LOG.debug("Switching pull request #${displayedPullRequestId ?: boundPullRequestId} to the no longer Open view")
        component.remove(checkedOutBranchPanel.component)
        val takeover = takeoverComponent ?: buildTakeoverComponent(webUrl).also { takeoverComponent = it }
        component.add(takeover, BorderLayout.CENTER)
        component.revalidate()
        component.repaint()
        stopStatefulPoller()
        // The red bar hides itself: the closed pull request makes the banner state report that it is no longer a work tree.
        conversationMentionJob?.cancel()
        conversationMentionJob = null
    }

    /**
     * Cleans up the git work tree of this already-closed pull request: a project-scoped modal runs while the
     * application coordinator closes the IDE project (decision 1a) and removes the work tree. On a source-resolution
     * failure (decision 4a) the project is left open and a notification is shown; on a removal failure after close
     * (decision 5a) a warning notification is shown. The button is disabled for the duration (decision 8a).
     */
    private fun onCleanupClosedPullRequestWorktree() {
        if (isCleanupInProgress) {
            LOG.info("Ignored cleanup for closed pull request #$boundPullRequestId; cleanup is already in progress")
            return
        }
        val basePath = project.basePath
        val url = organizationUrl ?: configurationService.organizationUrlOrNull()
        if (basePath == null || url == null) {
            LOG.info("Cannot clean up closed pull request #$boundPullRequestId: project base path or organization URL is unavailable")
            return
        }
        if (!canCleanupClosedWorktree()) {
            LOG.info("Cannot clean up closed pull request #$boundPullRequestId: project is not its work tree")
            return
        }
        LOG.info("User requested work tree cleanup for closed pull request #$boundPullRequestId at $basePath")
        isCleanupInProgress = true
        takeoverCleanupViewModel?.setCleanupInProgress(true)
        val request = ClosedPullRequestWorktreeCleanupRequest(
            project = project,
            projectBasePath = basePath,
            organizationUrl = url,
            repositorySlug = file.pullRequestPath.repositorySlug,
            pullRequestId = boundPullRequestId,
            configurationService = configurationService
        )
        // The coordinator owns the modal and runs on the application scope, so it outlives this session when a
        // successful cleanup closes the project window. The completion only matters on the paths that leave the
        // project open (decisions 4a, 5a): it re-enables the button so the user can retry.
        declineCoordinator.launchClosedPullRequestWorktreeCleanup(
            request = request,
            onCompleted = { completion ->
                val staysOpen = completion !is ClosedPullRequestWorktreeCleanupCompletion.Success
                finishCleanup(reEnable = staysOpen)
            }
        )
    }

    private fun finishCleanup(reEnable: Boolean) {
        invokeOnEdt {
            isCleanupInProgress = false
            if (reEnable) {
                takeoverCleanupViewModel?.setCleanupInProgress(false)
            }
        }
    }

    private fun evaluatePullRequestState(summary: PullRequestSummary) {
        if (!PullRequestNotOpenCheck.check(summary)) {
            return
        }
        val alreadyTakenOver = isTakenOver
        val webUrl = summary.webUrl.ifBlank { repositoryWebUrl }
        showTakeover(webUrl = webUrl)
        if (!alreadyTakenOver) {
            // The pull request just became non-Open (for example a background poll caught the merge). Persist the
            // closed summary on the virtual file so the banner's synchronous resolve sees it, reload the work tree
            // context so its known-closed flag flips, then refresh the banner and all editor notifications so the
            // blue bar disappears on the code editors (decisions 1a, 5a).
            LOG.info("Pull request #${displayedPullRequestId ?: boundPullRequestId} is no longer open; hiding the blue bar")
            syncWorkTreeOnClosure(summary = summary)
        }
    }

    /**
     * Pushes the closed summary onto the virtual file, reloads the work tree pull request context, and refreshes the
     * banner and editor notifications so the blue bar is removed from the code editors of the work tree.
     */
    private fun syncWorkTreeOnClosure(summary: PullRequestSummary) {
        file.setPullRequestSummary(summary)
        if (DiffyPullRequestReviewBarRefresh.isPullRequestWorkTree(project.basePath)) {
            DiffyWorktreePullRequestContext.getInstance(project).reload(reason = "pull request no longer open")
        }
        invokeOnEdt {
            if (project.isDisposed) {
                return@invokeOnEdt
            }
            WorktreeTodoBannerViewModel.getInstance(project).refreshFromSources()
            EditorNotifications.getInstance(project).updateAllNotifications()
        }
    }

    private fun startStatefulPoller() {
        if (pollerStarted || disposed || isTakenOver) {
            return
        }
        pollerStarted = true
        LOG.debug("Started 30-second pull-request state poller for #${displayedPullRequestId ?: boundPullRequestId}")
        pollerJob = coroutineScope.launch {
            while (isActive && !isTakenOver) {
                delay(POLL_INTERVAL_MS)
                if (disposed || isTakenOver) {
                    break
                }
                pollPullRequestState()
            }
        }
    }

    /**
     * The details most recently read for this editor. A follow-up load of the same pull request within
     * [DETAILS_REUSE_WINDOW] reuses them instead of asking Bitbucket again. Touched on the EDT only.
     */
    private var recentDetails: RecentDetails? = null

    private data class RecentDetails(val pullRequestId: Long, val details: PullRequestDetails, val fetchedAt: TimeSource.Monotonic.ValueTimeMark)

    private fun rememberRecentDetails(pullRequestId: Long, details: PullRequestDetails) {
        recentDetails = RecentDetails(pullRequestId = pullRequestId, details = details, fetchedAt = TimeSource.Monotonic.markNow())
    }

    /**
     * Polls the pull request state, unless another path already read it within [POLL_SKIP_IF_REFRESHED_WITHIN]. Every
     * poll that runs goes through the service, which also refreshes the cache entry.
     */
    private suspend fun pollPullRequestState() {
        val pullRequestId = displayedPullRequestId ?: return
        val basePath = project.basePath
        val url = organizationUrl ?: configurationService.organizationUrlOrNull()
        if (basePath == null || url == null) {
            LOG.debug("Skipping pull-request state poll for #$pullRequestId; project base path or organization URL is unavailable")
            return
        }
        val age = cachedDetailsAgeOrNull(projectBasePath = basePath, organizationUrl = url, pullRequestId = pullRequestId)
        if (shouldSkipBackgroundPoll(age = age, window = POLL_SKIP_IF_REFRESHED_WITHIN)) {
            LOG.debug("Skipping pull-request state poll for #$pullRequestId; its details were read $age ago")
        } else {
            loadPullRequestDetails(pullRequestId = pullRequestId, refresh = DetailsRefresh.BackgroundPoll)
        }
        invokeOnEdt { refreshMergeChecksIfNeeded(basePath = basePath, organizationUrl = url) }
    }

    /**
     * Re-reads the merge checks (without the Git check) while one of them can still change: a check is pending or a build is
     * running. The card and the Merge button are redrawn only when the checks differ from the ones shown. Call it on the EDT.
     */
    private fun refreshMergeChecksIfNeeded(basePath: String, organizationUrl: String) {
        val summary = displayedSummary ?: return
        val hasPendingCheck = checkedOutBranchPanel.hasPendingMergeCheck()
        val hasBuildInProgress = lastOverviewBuilds.orEmpty().any { build -> build.state == BuildState.InProgress }
        if (!shouldRefreshMergeChecks(
                hasPendingCheck = hasPendingCheck,
                hasBuildInProgress = hasBuildInProgress,
                unchangedBuildRefreshes = unchangedBuildRefreshes
            )
        ) {
            LOG.debug("Skipping the merge checks refresh of pull request #${summary.id}: no check is pending and no build asks for one")
            return
        }
        if (!mergeChecksBackoff.isAllowed()) {
            LOG.debug("Skipping the merge checks refresh of pull request #${summary.id}: rate limited for ${mergeChecksBackoff.remaining()} more")
            return
        }
        LOG.debug("Refreshing the merge checks of pull request #${summary.id} (pending=$hasPendingCheck, buildInProgress=$hasBuildInProgress)")
        readMergeChecksInBackground(
            summary = summary,
            basePath = basePath,
            organizationUrl = organizationUrl,
            retriesGitMergeability = false
        ) { changed ->
            unchangedBuildRefreshes = if (hasPendingCheck || changed) 0 else unchangedBuildRefreshes + 1
        }
    }

    /** The Retry link of the Checks card. It waits for a pending rate limit instead of sending a request that would fail again. */
    private fun retryMergeChecks() {
        val summary = displayedSummary ?: return
        val basePath = project.basePath ?: return
        val url = organizationUrl ?: configurationService.organizationUrlOrNull() ?: return
        if (!mergeChecksBackoff.isAllowed()) {
            val remaining = mergeChecksBackoff.remaining()
            LOG.info("Retry of the merge checks of pull request #${summary.id} waits ${remaining.inWholeSeconds} s for the rate limit")
            scheduleMergeChecksRetry(delay = remaining)
            return
        }
        readMergeChecksInBackground(summary = summary, basePath = basePath, organizationUrl = url, retriesGitMergeability = true) { }
    }

    /**
     * Reads the merge checks without the Git check and shows them. With [retriesGitMergeability] a Git check that has not loaded
     * is requested again afterwards. [onFinished] gets whether the card changed. Call it on the EDT.
     */
    private fun readMergeChecksInBackground(
        summary: PullRequestSummary,
        basePath: String,
        organizationUrl: String,
        retriesGitMergeability: Boolean,
        onFinished: (changed: Boolean) -> Unit
    ) {
        coroutineScope.launch {
            val result = readMergeChecks {
                openPullRequestService.pullRequestMergeChecks(projectBasePath = basePath, organizationUrl = organizationUrl, summary = summary)
            }
            invokeOnEdt {
                if (summary.id != displayedPullRequestId) {
                    LOG.debug("Dropping the merge checks of pull request #${summary.id}; this editor shows #$displayedPullRequestId")
                    return@invokeOnEdt
                }
                recordMergeChecksOutcome(result = result, isOverviewChecks = true)
                val changed = checkedOutBranchPanel.showRefreshedMergeChecks(pullRequestId = summary.id, result = result)
                onFinished(changed)
                val gitIsMissing = checkedOutBranchPanel.gitMergeabilityStatus() != GitRowStatus.Loaded
                if (retriesGitMergeability && result is MergeChecksResult.Loaded && gitIsMissing) {
                    startGitMergeability(summary)
                }
            }
        }
    }

    /**
     * Requests the Git check of [summary] on its own, because Bitbucket computes it slowly. The overview is already on screen;
     * the card shows "Checking for conflicts" until the result arrives. It is never started from the poller. A newer request
     * cancels a running one. Call it on the EDT.
     */
    private fun startGitMergeability(summary: PullRequestSummary) {
        gitMergeabilityJob?.cancel()
        val basePath = project.basePath ?: return
        val url = organizationUrl ?: configurationService.organizationUrlOrNull() ?: return
        if (!mergeChecksBackoff.isAllowed()) {
            LOG.debug("Skipping the git mergeability request of pull request #${summary.id}: rate limited for ${mergeChecksBackoff.remaining()} more")
            checkedOutBranchPanel.showGitMergeability(pullRequestId = summary.id, result = MergeChecksResult.Unavailable(MergeChecksFailure.RateLimited))
            return
        }
        checkedOutBranchPanel.setGitMergeabilityLoading(pullRequestId = summary.id)
        gitMergeabilityJob = coroutineScope.launch {
            val result = readMergeChecks {
                openPullRequestService.pullRequestGitMergeability(projectBasePath = basePath, organizationUrl = url, summary = summary)
            }
            invokeOnEdt {
                if (summary.id != displayedPullRequestId) {
                    LOG.debug("Dropping the git mergeability of pull request #${summary.id}; this editor shows #$displayedPullRequestId")
                    return@invokeOnEdt
                }
                recordMergeChecksOutcome(result = result, isOverviewChecks = false)
                checkedOutBranchPanel.showGitMergeability(pullRequestId = summary.id, result = result)
            }
        }
    }

    /** The client reports failures as a result; this only guards against an unexpected exception so the Git row cannot stay in "Checking". */
    private suspend fun readMergeChecks(read: suspend () -> MergeChecksResult): MergeChecksResult {
        return try {
            read()
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            LOG.warn("Reading the merge checks failed", exception)
            MergeChecksResult.Unavailable(MergeChecksFailure.Other)
        }
    }

    /**
     * Feeds the rate-limit backoff. A 429 starts a wait and schedules the next read; a successful read of the checks ends the
     * wait. [isOverviewChecks] is false for the Git request: its success lifts the limit but does not repair stale checks.
     */
    private fun recordMergeChecksOutcome(result: MergeChecksResult, isOverviewChecks: Boolean) {
        when {
            result is MergeChecksResult.Loaded -> {
                mergeChecksBackoff.onSuccess()
                if (isOverviewChecks) {
                    mergeChecksRetryJob?.cancel()
                    checkedOutBranchPanel.setNextChecksAttempt(null)
                }
            }
            result is MergeChecksResult.Unavailable && result.reason == MergeChecksFailure.RateLimited -> {
                val delay = mergeChecksBackoff.onRateLimited()
                LOG.info("Merge checks are rate limited; the next attempt is in ${delay.inWholeSeconds} s")
                scheduleMergeChecksRetry(delay = delay)
            }
        }
    }

    private fun scheduleMergeChecksRetry(delay: Duration) {
        checkedOutBranchPanel.setNextChecksAttempt(delay)
        mergeChecksRetryJob?.cancel()
        mergeChecksRetryJob = coroutineScope.launch {
            delay(delay)
            invokeOnEdt { retryMergeChecks() }
        }
    }

    /** The "Rebase with AI" link of a conflicts row. */
    private fun rebaseWithAi() {
        val summary = displayedSummary ?: return
        AirPullRequestRebaser.rebase(
            project = project,
            pullRequestId = summary.id,
            sourceBranch = summary.sourceBranch,
            destinationBranch = summary.destinationBranch
        )
    }

    /** A failed age lookup only means the poll runs, so it is logged and treated as unknown. */
    private suspend fun cachedDetailsAgeOrNull(projectBasePath: String, organizationUrl: String, pullRequestId: Long): Duration? {
        return try {
            openPullRequestService.cachedDetailsAge(
                projectBasePath = projectBasePath,
                organizationUrl = organizationUrl,
                pullRequestId = pullRequestId
            )
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            LOG.debug("Could not read the cached age of pull request #$pullRequestId", exception)
            null
        }
    }

    private fun stopStatefulPoller() {
        if (!pollerStarted) {
            return
        }
        pollerJob?.cancel()
        pollerJob = null
        pollerStarted = false
        LOG.debug("Stopped pull-request state poller for #${displayedPullRequestId ?: boundPullRequestId}")
    }

    internal enum class DetailsRefresh {
        Initial,
        AfterAction,
        ReviewersOnly,
        BackgroundPoll
    }

    /**
     * Feeds the yellow "behind the destination branch" bar of the work tree with the count of the overview that was
     * just loaded. Outside a plugin-managed pull request work tree the bar does not exist, so nothing is created.
     */
    private fun showBehindDestinationBar(summary: PullRequestSummary, commitsBehind: ItemCount?) {
        val isManaged = PullRequestWorktreeProject.isPluginManagedWorktree(
            projectBasePath = project.basePath,
            workTreeDirectory = configurationService.workTreeDirectoryOrNull()
        )
        if (!isManaged) {
            LOG.debug("Yellow bar skipped for pull request #${summary.id}: the project is not a plugin-managed work tree")
            return
        }
        val barViewModel = WorktreeBehindDestinationBarViewModel.getInstance(project)
        barViewModel.ensureStarted()
        val state = checkedOutBranchPanel.displayedPullRequestState()
        if (state == null) {
            barViewModel.clear(pullRequestId = summary.id)
            return
        }
        barViewModel.show(
            pullRequestId = summary.id,
            state = state,
            commitsBehind = commitsBehind,
            sourceBranch = summary.sourceBranch,
            destinationBranch = summary.destinationBranch
        )
    }

    /**
     * Loads the overview of [summary]. The Git check is a separate, slower request, so [loadGitMergeability] starts it once the
     * overview is shown: on the first load, on a manual refresh and after an action, but not for the reloads that follow a
     * comment, task or reviewer change.
     */
    private fun loadPullRequestOverview(
        summary: PullRequestSummary,
        inPlaceRefresh: Boolean = false,
        revealNewestActivity: Boolean = false,
        loadGitMergeability: Boolean = false
    ) {
        val basePath = project.basePath ?: return
        val url = organizationUrl ?: configurationService.organizationUrlOrNull() ?: return
        if (isCommentUpdateInProgress) {
            LOG.debug("Postponing the overview reload of pull request #${summary.id} until the comment change finishes")
            overviewReloadQueuedDuringCommentChange = true
            return
        }
        val generation = commentChangeGeneration
        coroutineScope.launch {
            val overview = openPullRequestService.pullRequestOverview(
                projectBasePath = basePath,
                organizationUrl = url,
                summary = summary
            )
            invokeOnEdt {
                if (summary.id != displayedPullRequestId) {
                    LOG.debug("Ignoring overview for pull request #${summary.id}; this editor shows #$displayedPullRequestId")
                    return@invokeOnEdt
                }
                if (generation != commentChangeGeneration || isCommentUpdateInProgress) {
                    LOG.debug("Dropping the overview of pull request #${summary.id}; a comment change started after it was requested")
                    overviewReloadQueuedDuringCommentChange = true
                    return@invokeOnEdt
                }
                checkedOutBranchPanel.showOverview(
                    pullRequestId = summary.id,
                    overview = overview,
                    coroutineScope = coroutineScope,
                    inPlaceRefresh = inPlaceRefresh,
                    revealNewestActivity = revealNewestActivity
                )
                overview.tasks?.let { tasks ->
                    DiffyWorktreePullRequestContext.getInstance(project).publishTasks(pullRequestId = summary.id, tasks = tasks)
                }
                showBehindDestinationBar(summary = summary, commitsBehind = overview.commitsBehind)
                lastOverviewBuilds = overview.builds
                unchangedBuildRefreshes = 0
                overview.mergeChecks?.let { checks -> recordMergeChecksOutcome(result = checks, isOverviewChecks = true) }
                if (loadGitMergeability) {
                    startGitMergeability(summary)
                }
                val conversation = overview.conversation
                if (conversation != null) {
                    mentionPeople.updateComments(
                        comments = conversation.threads.flatMap { thread -> listOf(thread.root) + thread.replies }
                    )
                }
                if (conversation != null && conversation.mentionsPending) {
                    resolveConversationMentions(
                        pullRequestId = summary.id,
                        conversation = conversation,
                        revision = checkedOutBranchPanel.conversationRevision(),
                        basePath = basePath,
                        organizationUrl = url
                    )
                } else {
                    conversationMentionJob?.cancel()
                }
            }
        }
    }

    /**
     * Looks up the mentions that the shown conversation could not name yet, then applies the names to the comments already
     * on screen. The conversation view model drops the result when another conversation was shown in the meantime.
     */
    private fun resolveConversationMentions(
        pullRequestId: Long,
        conversation: PullRequestConversation,
        revision: Int,
        basePath: String,
        organizationUrl: String
    ) {
        conversationMentionJob?.cancel()
        conversationMentionJob = coroutineScope.launch {
            val started = TimeSource.Monotonic.markNow()
            val comments = conversation.threads.flatMap { thread -> listOf(thread.root) + thread.replies }
            val names = openPullRequestService.pullRequestMentionNames(
                projectBasePath = basePath,
                organizationUrl = organizationUrl,
                comments = comments
            )
            LOG.debug("Resolved ${names.size} mention name(s) for pull request #$pullRequestId in ${started.elapsedNow().inWholeMilliseconds} ms")
            invokeOnEdt {
                if (pullRequestId != displayedPullRequestId) {
                    LOG.debug("Ignoring mention names for pull request #$pullRequestId; this editor shows #$displayedPullRequestId")
                    return@invokeOnEdt
                }
                checkedOutBranchPanel.applyMentionNames(revision = revision, names = names)
            }
        }
    }

    private fun loadPullRequestInlineComments(force: Boolean) {
        val basePath = project.basePath ?: return
        val pullRequestId = displayedPullRequestId ?: return
        val url = organizationUrl ?: configurationService.organizationUrlOrNull() ?: return
        if (isCommentUpdateInProgress) {
            LOG.debug("Postponing the inline comment reload of pull request #$pullRequestId until the comment change finishes")
            inlineReloadQueuedDuringCommentChange = true
            return
        }
        when (fileCommentCountsLoadState.request(pullRequestId = pullRequestId, force = force)) {
            PullRequestFileCommentCountsLoadState.Request.AlreadyInProgress -> {
                LOG.debug("Skipping inline comment reload; request already in progress for pull request #$pullRequestId")
                return
            }
            PullRequestFileCommentCountsLoadState.Request.AlreadyLoaded -> {
                LOG.debug("Skipping inline comment reload; already loaded for pull request #$pullRequestId")
                return
            }
            PullRequestFileCommentCountsLoadState.Request.Started -> {
                // Proceed to load inline comments below.
            }
        }
        val generation = commentChangeGeneration
        coroutineScope.launch {
            val comments = openPullRequestService.listPullRequestComments(
                projectBasePath = basePath,
                organizationUrl = url,
                pullRequestId = pullRequestId
            )
            val userUuid = openPullRequestService.currentUserUuid(
                projectBasePath = basePath,
                organizationUrl = url
            )
            val commentItems = comments?.items
            // Names that need no lookup are published now; the rest follow in resolveInlineCommentMentions.
            val knownNames = commentItems?.let { items -> openPullRequestService.knownMentionNames(comments = items) } ?: MentionNames.NONE
            invokeOnEdt {
                val completion = fileCommentCountsLoadState.complete(
                    pullRequestId = pullRequestId,
                    comments = commentItems
                )
                if (!completion.isForDisplayedPullRequest) {
                    LOG.debug("Ignoring inline comments for pull request #$pullRequestId; this editor shows #$displayedPullRequestId")
                    return@invokeOnEdt
                }
                if (generation != commentChangeGeneration || isCommentUpdateInProgress) {
                    LOG.debug("Dropping the inline comments of pull request #$pullRequestId; a comment change started after they were requested")
                    inlineReloadQueuedDuringCommentChange = true
                    return@invokeOnEdt
                }
                val index = commentItems?.let { items -> PullRequestInlineCommentIndex.from(comments = items) }
                loadedInlineCommentsPullRequestId = pullRequestId
                loadedInlineComments = commentItems
                inlineCommentIndex = index
                commentItems?.let { items ->
                    DiffyWorktreePullRequestContext.getInstance(project).publishComments(
                        pullRequestId = pullRequestId,
                        comments = items,
                        userUuid = userUuid,
                        mentionNames = knownNames.names,
                        mentionsPending = !knownNames.isComplete
                    )
                    if (!knownNames.isComplete) {
                        resolveInlineCommentMentions(pullRequestId = pullRequestId, comments = items, basePath = basePath, organizationUrl = url)
                    }
                }
                val reviewState = DiffyPullRequestReviewState.getInstance(project)
                if (reviewState.updateInlineComments(pullRequestId = pullRequestId, index = index)) {
                    DiffyPullRequestDiffCommentService.getInstance(project).refreshOpenEditors()
                }
                if (completion.shouldReload) {
                    loadPullRequestInlineComments(force = true)
                }
            }
        }
    }

    /** Looks up the inline comment mentions that were not named from memory, then publishes them to the diff and file cards. */
    private fun resolveInlineCommentMentions(pullRequestId: Long, comments: List<PullRequestComment>, basePath: String, organizationUrl: String) {
        inlineMentionJob?.cancel()
        inlineMentionJob = coroutineScope.launch {
            val started = TimeSource.Monotonic.markNow()
            val names = openPullRequestService.pullRequestMentionNames(
                projectBasePath = basePath,
                organizationUrl = organizationUrl,
                comments = comments
            )
            LOG.debug("Resolved ${names.size} inline mention name(s) for pull request #$pullRequestId in ${started.elapsedNow().inWholeMilliseconds} ms")
            invokeOnEdt {
                if (project.isDisposed) {
                    return@invokeOnEdt
                }
                DiffyWorktreePullRequestContext.getInstance(project).publishMentionNames(
                    pullRequestId = pullRequestId,
                    comments = comments,
                    mentionNames = names
                )
            }
        }
    }

    private fun loadPullRequestLineTotals(summary: PullRequestSummary) {
        coroutineScope.launch {
            val totals = withContext(Dispatchers.IO) {
                branchDiffService.loadPullRequestLineTotals(
                    project = project,
                    destinationBranch = summary.destinationBranch,
                    sourceBranch = summary.sourceBranch
                )
            }
            invokeOnEdt {
                if (summary.id != displayedPullRequestId) {
                    LOG.debug("Ignoring line totals for pull request #${summary.id}; this editor shows #$displayedPullRequestId")
                    return@invokeOnEdt
                }
                if (!project.isDisposed) {
                    WorktreeTodoBannerViewModel.getInstance(project).showLineTotals(totals)
                }
            }
        }
    }

    /**
     * Syncs the pull request branches on a refresh. Best-effort: a failure is logged at debug and never blocks the
     * reload.
     */
    private suspend fun syncPullRequestBranchesQuietly(summary: PullRequestSummary) {
        try {
            DiffyPrBranchSyncService.getInstance(project).syncAutomatically(
                sourceBranch = summary.sourceBranch,
                destinationBranch = summary.destinationBranch,
                reason = "refresh"
            )
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            LOG.debug("Syncing the branches of pull request #${summary.id} failed", exception)
        }
    }

    /**
     * Asks the project-level red bar view model to evaluate the local branches again. It fetches when [fetch] is true
     * but never moves a ref. The view model also works while this editor is closed.
     */
    private fun refreshLocalBehindRemote(fetch: Boolean = true) {
        if (disposed || isTakenOver) {
            return
        }
        WorktreeLocalBehindRemoteBarViewModel.getInstance(project).requestEvaluation(fetch = fetch)
    }

    /**
     * Resolves the work tree pull request context again after the editor reloaded the pull request.
     *
     * A source-branch push the editor picks up changes the files the pull request changes, so the "Requires review"
     * bar of the work tree has to be resolved again. Only the pull request the work tree is bound to is refreshed, and
     * an ordinary project does no extra work at all.
     */
    private fun refreshWorkTreePullRequestContext(pullRequestId: Long) {
        if (!DiffyPullRequestReviewBarRefresh.isPullRequestWorkTree(project.basePath)) {
            return
        }
        val context = DiffyWorktreePullRequestContext.getInstance(project)
        val boundPullRequestId = context.binding?.pullRequestId
        if (boundPullRequestId != null && boundPullRequestId != pullRequestId) {
            return
        }
        context.reload(reason = "pull request editor refreshed")
    }

    private fun loadPullRequestDetails(pullRequestId: Long, refresh: DetailsRefresh): Boolean {
        val basePath = project.basePath ?: return false
        val url = organizationUrl ?: configurationService.organizationUrlOrNull() ?: return false
        val recent = recentDetails
        if (recent != null && canReuseRecentDetails(
                refresh = refresh,
                recentPullRequestId = recent.pullRequestId,
                pullRequestId = pullRequestId,
                elapsed = recent.fetchedAt.elapsedNow(),
                window = DETAILS_REUSE_WINDOW
            )
        ) {
            LOG.debug("Reusing the details of pull request #$pullRequestId read moments ago")
            applyPullRequestDetails(pullRequestId = pullRequestId, details = recent.details, refresh = refresh)
            return true
        }
        coroutineScope.launch {
            val details = openPullRequestService.pullRequestDetails(
                projectBasePath = basePath,
                organizationUrl = url,
                pullRequestId = pullRequestId
            )
            invokeOnEdt { applyPullRequestDetails(pullRequestId = pullRequestId, details = details, refresh = refresh) }
        }
        return true
    }

    private fun applyPullRequestDetails(pullRequestId: Long, details: PullRequestDetails?, refresh: DetailsRefresh) {
        if (pullRequestId != displayedPullRequestId) {
            return
        }
        if (details == null) {
            finishDetailUpdate(refresh)
            return
        }
        rememberRecentDetails(pullRequestId = pullRequestId, details = details)
        displayedSummary = details.summary
        evaluatePullRequestState(details.summary)
        if (isTakenOver) {
            finishDetailUpdate(refresh)
            return
        }
        when (refresh) {
            DetailsRefresh.Initial -> {
                checkedOutBranchPanel.showActions(details)
                isActionInProgress = false
            }
            DetailsRefresh.AfterAction -> {
                checkedOutBranchPanel.showPullRequestDetails(
                    details = details,
                    organizationUrl = organizationUrl ?: configurationService.organizationUrlOrNull(),
                    coroutineScope = coroutineScope
                )
                isActionInProgress = false
            }
            DetailsRefresh.ReviewersOnly -> {
                isReviewerUpdateInProgress = false
            }
            DetailsRefresh.BackgroundPoll -> {
                // A background poll only re-evaluates the pull-request state (see evaluatePullRequestState above).
                // The PR is still Open, so the normal view is left untouched to avoid flickering the UI. The one
                // extra thing the poll does is re-check whether the local branch fell behind the remote (decision 8b).
                refreshLocalBehindRemote()
            }
        }
        if (refresh != DetailsRefresh.BackgroundPoll) {
            checkedOutBranchPanel.showReviewers(details = details, coroutineScope = coroutineScope)
        }
        mentionPeople.updateDetails(details = details)
        recordPullRequestPeopleInKnownUsers()
    }

    /** The workspace used for the recently-seen mention tier, derived from the effective organization URL. */
    private fun currentMentionWorkspace(): String? {
        val url = organizationUrl ?: configurationService.organizationUrlOrNull() ?: return null
        return BitbucketRepositoryUrls.workspaceFromOrganizationUrl(url)
    }

    /** Remembers this PR's people as recently seen, so they are offered on other pull requests too. */
    private fun recordPullRequestPeopleInKnownUsers() {
        val workspace = currentMentionWorkspace() ?: return
        DiffyKnownUsersCache.getInstance().record(workspace = workspace, candidates = mentionPeople.candidates())
    }

    private fun finishDetailUpdate(refresh: DetailsRefresh) {
        when (refresh) {
            DetailsRefresh.BackgroundPoll -> {
                // No action to finish for a background poll.
            }
            DetailsRefresh.ReviewersOnly -> {
                isReviewerUpdateInProgress = false
                checkedOutBranchPanel.setReviewersUpdating(false)
            }
            DetailsRefresh.Initial, DetailsRefresh.AfterAction -> {
                isActionInProgress = false
                checkedOutBranchPanel.setActionsEnabled(true)
            }
        }
    }

    private fun loadReviewerCandidates(onLoaded: (ReviewerCandidates?) -> Unit) {
        val basePath = project.basePath
        val url = organizationUrl ?: configurationService.organizationUrlOrNull()
        if (basePath == null || url == null) {
            onLoaded(null)
            return
        }
        coroutineScope.launch {
            val candidates = openPullRequestService.reviewerCandidates(
                projectBasePath = basePath,
                organizationUrl = url
            )
            invokeOnEdt { onLoaded(candidates) }
        }
    }

    private fun updateReviewer(change: ReviewerChange, displayName: String) {
        if (isReviewerUpdateInProgress) {
            return
        }
        val summary = displayedSummary
        val basePath = project.basePath
        val url = organizationUrl ?: configurationService.organizationUrlOrNull()
        if (summary == null || basePath == null || url == null) {
            checkedOutBranchPanel.setReviewersUpdating(false)
            return
        }
        isReviewerUpdateInProgress = true
        coroutineScope.launch {
            val result = openPullRequestService.updateReviewer(
                projectBasePath = basePath,
                organizationUrl = url,
                pullRequestId = summary.id,
                change = change
            )
            invokeOnEdt {
                if (summary.id != displayedPullRequestId) {
                    isReviewerUpdateInProgress = false
                    return@invokeOnEdt
                }
                when (result) {
                    PullRequestActionResult.Success -> {
                        if (!loadPullRequestDetails(summary.id, DetailsRefresh.ReviewersOnly)) {
                            isReviewerUpdateInProgress = false
                        }
                        loadPullRequestOverview(summary)
                    }
                    is PullRequestActionResult.Failed -> {
                        isReviewerUpdateInProgress = false
                        checkedOutBranchPanel.setReviewersUpdating(false)
                        showFailureNotification(
                            title = reviewerFailureTitle(change = change, displayName = displayName, pullRequestId = summary.id),
                            message = result.message
                        )
                    }
                }
            }
        }
    }

    private fun reviewerFailureTitle(change: ReviewerChange, displayName: String, pullRequestId: Long): String {
        val key = when (change) {
            is ReviewerChange.Add -> "main.branch.reviewers.failed.add"
            is ReviewerChange.Remove -> "main.branch.reviewers.failed.remove"
        }
        return DiffyBundle.message(key, displayName, pullRequestId.toString())
    }

    /** A task change from a comment thread card; the Tasks section is disabled while it runs, as for its own changes. */
    private fun applyCommentTaskChange(change: TaskChange, onResult: (Boolean) -> Unit) {
        checkedOutBranchPanel.setTasksUpdating(true)
        updateTasks(change = change, onResult = onResult)
    }

    private fun updateTasks(change: TaskChange, onResult: (Boolean) -> Unit = {}) {
        if (isTaskUpdateInProgress) {
            LOG.debug("Ignoring a ${change::class.simpleName} task change; another task change is in progress")
            onResult(false)
            return
        }
        val summary = displayedSummary
        val basePath = project.basePath
        val url = organizationUrl ?: configurationService.organizationUrlOrNull()
        if (summary == null || basePath == null || url == null) {
            LOG.info("Cannot apply a ${change::class.simpleName} task change: the pull request, project path or organization URL is missing")
            checkedOutBranchPanel.setTasksUpdating(false)
            onResult(false)
            return
        }
        isTaskUpdateInProgress = true
        coroutineScope.launch {
            val result = openPullRequestService.applyTaskChange(
                projectBasePath = basePath,
                organizationUrl = url,
                pullRequestId = summary.id,
                change = change
            )
            invokeOnEdt {
                isTaskUpdateInProgress = false
                if (summary.id != displayedPullRequestId) {
                    onResult(false)
                    return@invokeOnEdt
                }
                when (result) {
                    PullRequestActionResult.Success -> {
                        onResult(true)
                        loadPullRequestOverview(summary)
                    }
                    is PullRequestActionResult.Failed -> {
                        checkedOutBranchPanel.setTasksUpdating(false)
                        showFailureNotification(
                            title = taskFailureTitle(change = change, pullRequestId = summary.id),
                            message = result.message
                        )
                        onResult(false)
                        loadPullRequestOverview(summary)
                    }
                }
            }
        }
    }

    private fun taskFailureTitle(change: TaskChange, pullRequestId: Long): String {
        if (change is TaskChange.Create && change.commentId != null) {
            return DiffyBundle.message("main.branch.tasks.failed.createOnComment", change.commentId.toString(), pullRequestId.toString())
        }
        val key = when (change) {
            is TaskChange.Create -> "main.branch.tasks.failed.create"
            is TaskChange.SetResolved, is TaskChange.Edit -> "main.branch.tasks.failed.update"
        }
        return DiffyBundle.message(key, pullRequestId.toString())
    }

    private fun addPullRequestComment(content: String, onResult: (Boolean) -> Unit) {
        submitCommentChange(CommentChange.Create(content), onResult = onResult)
    }

    /**
     * Uploads a comment or description image of the displayed pull request to its repository Downloads and calls
     * [onResult] on the EDT. A failed upload is logged here, the layer that decides what the user sees.
     */
    private fun uploadPullRequestImage(file: Path, onResult: (CommentImageUploadResult) -> Unit) {
        val pullRequestId = displayedSummary?.id ?: displayedPullRequestId
        val basePath = project.basePath
        val url = organizationUrl ?: configurationService.organizationUrlOrNull()
        if (pullRequestId == null || basePath == null || url == null) {
            LOG.info("Cannot upload a comment image: no pull request, project base path or organization URL")
            onResult(CommentImageUploadResult.Rejected(reason = CommentImageRejection.NoRepository))
            return
        }
        coroutineScope.launch {
            val result = openPullRequestService.uploadCommentImage(
                projectBasePath = basePath,
                organizationUrl = url,
                pullRequestId = pullRequestId,
                file = file
            )
            if (result is CommentImageUploadResult.Failed) {
                LOG.warn("Could not upload a comment image for pull request #$pullRequestId: ${result.reason}", result.cause)
            }
            invokeOnEdt { onResult(result) }
        }
    }

    private fun updateComment(change: CommentChange, onResult: (Boolean) -> Unit) {
        submitCommentChange(
            change = change,
            reloadsInlineComments = true,
            onResult = onResult
        )
    }

    private fun submitCommentChange(change: CommentChange, reloadsInlineComments: Boolean = false, onResult: (Boolean) -> Unit) {
        if (isCommentUpdateInProgress) {
            onResult(false)
            return
        }
        val summary = displayedSummary
        val basePath = project.basePath
        val url = organizationUrl ?: configurationService.organizationUrlOrNull()
        if (summary == null || basePath == null || url == null) {
            onResult(false)
            return
        }
        isCommentUpdateInProgress = true
        commentChangeGeneration++
        // The inlays in open editors follow the page at once; the page itself is updated by the conversation view model.
        val worktreeContext = DiffyWorktreePullRequestContext.getInstance(project)
        val optimisticInlays = worktreeContext.showOptimisticChange(pullRequestId = summary.id, change = change)
        coroutineScope.launch {
            val result = openPullRequestService.applyCommentChange(
                projectBasePath = basePath,
                organizationUrl = url,
                pullRequestId = summary.id,
                change = change
            )
            invokeOnEdt {
                isCommentUpdateInProgress = false
                val reloadsQueuedOverview = overviewReloadQueuedDuringCommentChange
                val reloadsQueuedInline = inlineReloadQueuedDuringCommentChange
                overviewReloadQueuedDuringCommentChange = false
                inlineReloadQueuedDuringCommentChange = false
                when (result) {
                    PullRequestActionResult.Success -> {
                        onResult(true)
                        if (summary.id == displayedPullRequestId) {
                            loadPullRequestOverview(summary)
                            if (reloadsInlineComments || reloadsQueuedInline) {
                                loadPullRequestInlineComments(force = true)
                            }
                        }
                    }
                    is PullRequestActionResult.Failed -> {
                        onResult(false)
                        if (optimisticInlays != null) {
                            worktreeContext.rollBackOptimisticChange(optimistic = optimisticInlays)
                        }
                        showFailureNotification(
                            title = commentChangeFailureTitle(change = change, pullRequestId = summary.id),
                            message = result.message
                        )
                        if (summary.id == displayedPullRequestId && (reloadsQueuedOverview || reloadsQueuedInline)) {
                            loadPullRequestOverview(summary)
                            loadPullRequestInlineComments(force = true)
                        }
                    }
                }
            }
        }
    }

    private fun submitDescriptionUpdate(content: String, onResult: (Boolean) -> Unit) {
        if (isDescriptionUpdateInProgress) {
            onResult(false)
            return
        }
        val summary = displayedSummary
        val basePath = project.basePath
        val url = organizationUrl ?: configurationService.organizationUrlOrNull()
        if (summary == null || basePath == null || url == null) {
            LOG.info("Cannot update pull request description: required metadata is missing")
            onResult(false)
            return
        }
        isDescriptionUpdateInProgress = true
        LOG.info("User submitted a description edit for pull request #${summary.id}")
        coroutineScope.launch {
            val result = openPullRequestService.updateDescription(
                projectBasePath = basePath,
                organizationUrl = url,
                pullRequestId = summary.id,
                title = summary.title,
                description = content
            )
            invokeOnEdt {
                isDescriptionUpdateInProgress = false
                when (result) {
                    PullRequestActionResult.Success -> {
                        onResult(true)
                        if (summary.id == displayedPullRequestId) {
                            // Re-run a details load so renderDescription() shows the new text (loadPullRequestOverview alone does not).
                            loadPullRequestDetails(summary.id, DetailsRefresh.AfterAction)
                        }
                    }
                    is PullRequestActionResult.Failed -> {
                        onResult(false)
                        showFailureNotification(
                            title = DiffyBundle.message("main.branch.overview.description.failed", summary.id.toString()),
                            message = result.message
                        )
                    }
                }
            }
        }
    }

    private fun commentChangeFailureTitle(change: CommentChange, pullRequestId: Long): String {
        val pullRequest = pullRequestId.toString()
        return when (change) {
            is CommentChange.Create -> DiffyBundle.message("main.branch.comments.failed.create", pullRequest)
            is CommentChange.CreateFileScoped -> DiffyBundle.message("main.branch.comments.failed.createFileScoped", pullRequest)
            is CommentChange.CreateInlineLine -> DiffyBundle.message("main.branch.comments.failed.createInlineLine", pullRequest)
            is CommentChange.Reply -> DiffyBundle.message("main.branch.comments.failed.reply", change.commentId.toString(), pullRequest)
            is CommentChange.Edit -> DiffyBundle.message("main.branch.comments.failed.edit", change.commentId.toString(), pullRequest)
            is CommentChange.Resolve -> DiffyBundle.message("main.branch.comments.failed.resolve", change.commentId.toString(), pullRequest)
            is CommentChange.Unresolve -> DiffyBundle.message("main.branch.comments.failed.unresolve", change.commentId.toString(), pullRequest)
            is CommentChange.Delete -> DiffyBundle.message("main.branch.comments.failed.delete", change.commentId.toString(), pullRequest)
        }
    }

    private fun performPullRequestAction(action: PullRequestAction) {
        if (isActionInProgress) {
            LOG.info("Ignored $action for pull request #$boundPullRequestId because another action is in progress")
            return
        }
        val summary = displayedSummary
        val basePath = project.basePath
        val url = organizationUrl ?: configurationService.organizationUrlOrNull()
        if (summary == null || basePath == null || url == null) {
            LOG.info("Cannot perform $action for pull request #$boundPullRequestId: required project metadata is missing")
            checkedOutBranchPanel.setActionsEnabled(true)
            return
        }
        val confirmation = confirmAction(action = action, summary = summary)
        if (confirmation is ActionConfirmation.Cancelled) {
            LOG.info("User cancelled $action for pull request #${summary.id}")
            checkedOutBranchPanel.setActionsEnabled(true)
            return
        }

        isActionInProgress = true
        if (action == PullRequestAction.Decline) {
            val reason = (confirmation as ActionConfirmation.Confirmed).reason
            LOG.info("User confirmed decline for pull request #${summary.id}")
            declineCoordinator.launch(
                request = PullRequestDeclineRequest(
                    project = project,
                    projectBasePath = basePath,
                    organizationUrl = url,
                    repositorySlug = file.pullRequestPath.repositorySlug,
                    pullRequest = summary,
                    reason = reason,
                    configurationService = configurationService,
                    openPullRequestService = openPullRequestService
                ),
                onCompleted = { result ->
                    invokeOnEdt {
                        applyDeclineCompletion(
                            pullRequestId = summary.id,
                            completion = result
                        )
                    }
                }
            )
            return
        }

        coroutineScope.launch {
            val result = openPullRequestService.performAction(
                projectBasePath = basePath,
                organizationUrl = url,
                pullRequest = summary,
                action = action
            )
            invokeOnEdt { applyPullRequestActionResult(pullRequestId = summary.id, action = action, result = result) }
        }
    }

    private fun confirmAction(action: PullRequestAction, summary: PullRequestSummary): ActionConfirmation {
        if (action == PullRequestAction.Decline) {
            return when (val decision = DiffyDeclineReasonDialog(project = project, pullRequest = summary).showAndGetDecision()) {
                PullRequestDeclineDecision.Cancel -> ActionConfirmation.Cancelled
                is PullRequestDeclineDecision.Confirmed -> ActionConfirmation.Confirmed(reason = decision.reason)
            }
        }
        if (action != PullRequestAction.Merge) {
            return ActionConfirmation.Confirmed(reason = "")
        }

        val answer = Messages.showYesNoDialog(
            project,
            DiffyBundle.message(
                "main.branch.action.confirm.merge",
                summary.id.toString(),
                summary.sourceBranch,
                summary.destinationBranch
            ),
            PullRequestActionVisibility.label(action),
            Messages.getQuestionIcon()
        )
        return if (answer == Messages.YES) {
            ActionConfirmation.Confirmed(reason = "")
        } else {
            ActionConfirmation.Cancelled
        }
    }

    private fun applyDeclineCompletion(pullRequestId: Long, completion: PullRequestDeclineCompletion) {
        when (completion) {
            is PullRequestDeclineCompletion.Failed -> {
                LOG.warn("Decline failed for pull request #$pullRequestId", completion.result.cause)
                applyPullRequestActionResult(
                    pullRequestId = pullRequestId,
                    action = PullRequestAction.Decline,
                    result = completion.result
                )
            }
            is PullRequestDeclineCompletion.Success -> {
                if (completion.projectWillClose) {
                    finishAction()
                } else {
                    applyPullRequestActionResult(
                        pullRequestId = pullRequestId,
                        action = PullRequestAction.Decline,
                        result = PullRequestActionResult.Success
                    )
                }
            }
        }
    }

    private sealed interface ActionConfirmation {
        data object Cancelled : ActionConfirmation

        data class Confirmed(val reason: String) : ActionConfirmation
    }

    private fun applyPullRequestActionResult(pullRequestId: Long, action: PullRequestAction, result: PullRequestActionResult) {
        when (result) {
            PullRequestActionResult.Success -> {
                val isRefreshing = pullRequestId == displayedPullRequestId &&
                    loadPullRequestDetails(pullRequestId = pullRequestId, refresh = DetailsRefresh.AfterAction)
                if (isRefreshing) {
                    displayedSummary?.let { summary -> loadPullRequestOverview(summary = summary, loadGitMergeability = true) }
                } else {
                    finishAction()
                }
            }
            is PullRequestActionResult.Failed -> {
                finishAction()
                showFailureNotification(
                    title = DiffyBundle.message(
                        "main.branch.action.failed.title",
                        PullRequestActionVisibility.label(action),
                        pullRequestId.toString()
                    ),
                    message = result.message
                )
            }
        }
    }

    private fun finishAction() {
        isActionInProgress = false
        checkedOutBranchPanel.setActionsEnabled(true)
    }

    private fun showFailureNotification(title: String, message: String?) {
        val content = message ?: DiffyBundle.message("main.branch.action.failed.generic")
        NotificationGroupManager.getInstance()
            .getNotificationGroup(NOTIFICATION_GROUP_ID)
            .createNotification(title, content, NotificationType.ERROR)
            .notify(project)
    }

    private fun invokeOnEdt(action: () -> Unit) {
        if (disposed) {
            return
        }
        onEdtDispatcher {
            if (!disposed) {
                action()
            }
        }
    }

    override fun dispose() {
        if (disposed) {
            return
        }
        disposed = true
        if (!project.isDisposed) {
            WorktreePullRequestPageReloader.getInstance(project).unregisterSessionReloadHandler(reloadHandler)
            // Only clears an existing bar; a project without one (not a work tree) does not get the service created.
            project.serviceIfCreated<WorktreeBehindDestinationBarViewModel>()?.clear(pullRequestId = displayedPullRequestId ?: boundPullRequestId)
        }
        coroutineScope.cancel()
        Disposer.dispose(sessionDisposable)
    }

    companion object {
        private val LOG = logger<DiffyPullRequestEditorSession>()
        private const val NOTIFICATION_GROUP_ID = "Diffy"
        private const val POLL_INTERVAL_MS = 30_000L

        /** A background poll is skipped when another path read the pull request this recently. */
        private val POLL_SKIP_IF_REFRESHED_WITHIN = 15.seconds

        /** A follow-up load of the same pull request within this window reuses the details already read. */
        private val DETAILS_REUSE_WINDOW = 2.seconds

        /** Whether a background poll can be skipped, because the cache entry was read less than [window] ago. Unknown or future ages never skip. */
        internal fun shouldSkipBackgroundPoll(age: Duration?, window: Duration): Boolean {
            return age != null && !age.isNegative() && age < window
        }

        /** A background re-read of the merge checks stops after this many in a row that found nothing new while only a build asked for it. */
        private const val MAX_UNCHANGED_BUILD_REFRESHES = 5

        /**
         * Whether the poller should re-read the merge checks: a pending check can still change, and so can the outcome of a
         * running build, but a build alone stops asking after [MAX_UNCHANGED_BUILD_REFRESHES] reads that found nothing new,
         * because the overview that reports builds is not re-read by the poller.
         */
        internal fun shouldRefreshMergeChecks(hasPendingCheck: Boolean, hasBuildInProgress: Boolean, unchangedBuildRefreshes: Int): Boolean {
            return hasPendingCheck || (hasBuildInProgress && unchangedBuildRefreshes < MAX_UNCHANGED_BUILD_REFRESHES)
        }

        /** Only an `Initial` load reuses details, and only for the same pull request read less than [window] ago. */
        internal fun canReuseRecentDetails(
            refresh: DetailsRefresh,
            recentPullRequestId: Long?,
            pullRequestId: Long,
            elapsed: Duration?,
            window: Duration
        ): Boolean {
            return refresh == DetailsRefresh.Initial &&
                recentPullRequestId == pullRequestId &&
                elapsed != null &&
                !elapsed.isNegative() &&
                elapsed < window
        }
    }
}

internal fun loadRestoredPullRequestDetails(
    scope: CoroutineScope,
    request: DiffyPullRequestEditorRestorationRequest,
    detailsLoader: suspend (DiffyPullRequestEditorRestorationRequest) -> PullRequestDetails?,
    onHydrated: (PullRequestDetails?) -> Unit
) {
    scope.launch {
        onHydrated(detailsLoader(request))
    }
}

/** Activates a restored editor only if hydration completed while its file remained selected. */
internal fun activateRestoredPullRequestSelection(
    selectedFile: DiffyPullRequestVirtualFile?,
    file: DiffyPullRequestVirtualFile,
    reviewState: DiffyPullRequestReviewState,
    onReviewStateChanged: () -> Unit
): Boolean {
    return DiffyPullRequestEditorActivation.activateSelectedPullRequest(
        selectedFile = selectedFile,
        file = file,
        reviewState = reviewState,
        onReviewStateChanged = onReviewStateChanged
    )
}

/**
 * Holds the mutable Compose state the closed-PR takeover reads: whether to offer the cleanup button at all (decided
 * once at build time per decisions 3a and 6a) and whether a cleanup is currently running (so the button disables while
 * it works, decision 8a). The editor session mutates [cleanupInProgress] from the EDT.
 */
internal class TakeoverCleanupViewModel(val showCleanupButton: Boolean) {
    private val cleanupInProgressState = mutableStateOf(false)
    val cleanupInProgress: Boolean by cleanupInProgressState

    fun setCleanupInProgress(inProgress: Boolean) {
        cleanupInProgressState.value = inProgress
    }
}

/**
 * The view that replaces the pull-request detail once the pull request is no longer Open: a link that opens the pull
 * request in Bitbucket and, when the project is the pull request's git work tree, a "Cleanup this PR Work Tree" button
 * beside it (decision 2c).
 */
@Composable
private fun TakeoverContent(
    text: String,
    tooltip: String,
    onOpenBitbucket: () -> Unit,
    cleanupButtonLabel: String,
    viewModel: TakeoverCleanupViewModel,
    onCleanupWorktree: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        DiffyTooltip(tooltip = { Text(text = tooltip) }) {
            Link(text = text, onClick = onOpenBitbucket)
        }
        if (viewModel.showCleanupButton) {
            OutlinedButton(
                onClick = onCleanupWorktree,
                enabled = !viewModel.cleanupInProgress
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        key = AllIconsKeys.Actions.GC,
                        contentDescription = cleanupButtonLabel
                    )
                    Text(text = cleanupButtonLabel)
                }
            }
        }
    }
}