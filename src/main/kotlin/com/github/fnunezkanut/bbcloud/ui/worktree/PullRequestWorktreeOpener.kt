package com.github.fnunezkanut.bbcloud.ui.worktree

import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.auth.DiffyAccessTokenProvider
import com.github.fnunezkanut.bbcloud.bitbucket.BitbucketRepositoryUrls
import com.github.fnunezkanut.bbcloud.bitbucket.DiffyOpenPullRequestService
import com.github.fnunezkanut.bbcloud.bitbucket.OkHttpBitbucketPullRequestClient
import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestSummary
import com.github.fnunezkanut.bbcloud.cache.DiffyPullRequestCache
import com.github.fnunezkanut.bbcloud.config.DiffyConfigurationService
import com.github.fnunezkanut.bbcloud.external.DiffyOpenProgressTracker
import com.github.fnunezkanut.bbcloud.git.BitbucketGitRemoteReader
import com.github.fnunezkanut.bbcloud.git.DiffyWorktreeService
import com.github.fnunezkanut.bbcloud.git.WorktreeSetupResult
import com.github.fnunezkanut.bbcloud.project.LocalRepositoryProjectOpener
import com.github.fnunezkanut.bbcloud.project.PullRequestOpenCheck
import com.github.fnunezkanut.bbcloud.project.PullRequestOpenCheckResult
import com.github.fnunezkanut.bbcloud.project.PullRequestWorktreeResolution
import com.github.fnunezkanut.bbcloud.project.PullRequestWorktreeResolver
import com.github.fnunezkanut.bbcloud.settings.DiffySettings
import com.github.fnunezkanut.bbcloud.ui.pullrequest.editor.DiffyPendingEditorOpen
import com.github.fnunezkanut.bbcloud.ui.pullrequest.editor.DiffyPullRequestEditorOpenQueue
import com.intellij.ide.BrowserUtil
import com.intellij.ide.impl.ProjectUtil
import com.intellij.notification.NotificationAction
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.cancellation.CancellationException

/**
 * Opens a pull request in its own git work tree. This is the single implementation of the open flow:
 *
 * - The Workspace and Current Project panels call [resolve], [prepareWorktree] and [openProjectAndEditor] from their own
 *   modal and error handling, so the panel code keeps only UI concerns.
 * - The browser-triggered REST path calls [openInBackground], and the Git Worktrees tab's "Open Review" calls
 *   [openFromIde]. Both run the same notification-reporting flow on this service's scope.
 *
 * The only state held here is the set of work trees currently being opened, which keeps the panels and the REST path
 * from opening the same work tree twice.
 */
@Service(Service.Level.APP)
class PullRequestWorktreeOpener(private val coroutineScope: CoroutineScope) {
    private val openingWorktrees: MutableSet<Path> = ConcurrentHashMap.newKeySet<Path>()

    private val openPullRequestService: DiffyOpenPullRequestService by lazy {
        DiffyOpenPullRequestService(
            accessTokenProvider = ApplicationManager.getApplication().service<DiffyAccessTokenProvider>(),
            pullRequestClient = OkHttpBitbucketPullRequestClient(),
            pullRequestCache = DiffyPullRequestCache.getInstance()
        )
    }

    /** Finds the source clone and the work tree path for a pull request, using only the local disk. */
    fun resolve(workspace: String, repoSlug: String, prNumber: Long): PullRequestWorktreeResolution {
        val configuration = DiffyConfigurationService.getInstance()
        return PullRequestWorktreeResolver.resolve(
            mappings = configuration.watchedProjectsForCurrentWorkspaceWithLocalPaths(),
            workTreeDirectory = configuration.workTreeDirectoryOrNull(),
            projectsDirectory = configuration.projectsDirectoryOrNull(),
            workspace = workspace,
            repoSlug = repoSlug,
            prNumber = prNumber
        )
    }

    /**
     * Asks Bitbucket whether a pull request is still open, without opening anything. Returns null when no organization
     * URL is configured, so the state could not be checked at all. Call this from a coroutine.
     */
    suspend fun checkPullRequestOpen(workspace: String, repoSlug: String, prNumber: Long): PullRequestOpenCheckResult? {
        val organizationUrl = DiffyConfigurationService.getInstance().organizationUrlOrNull()
        if (organizationUrl == null) {
            LOG.debug("Cannot check the state of pull request #$prNumber: no organization URL configured")
            return null
        }
        val details = try {
            openPullRequestService.pullRequestDetailsFor(
                workspace = workspace,
                repoSlug = repoSlug,
                organizationUrl = organizationUrl,
                pullRequestId = prNumber
            )
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            LOG.debug("State check failed for pull request #$prNumber", exception)
            return PullRequestOpenCheckResult.Failed(cause = exception)
        }
        return PullRequestOpenCheck.evaluate(details = details)
    }

    /** Registers [worktreePath] as being opened. Returns false when another open of that work tree is still running. */
    fun tryBeginOpen(worktreePath: Path): Boolean {
        return openingWorktrees.add(normalized(worktreePath))
    }

    /** Clears the registration made by [tryBeginOpen]. Call it from a finally block so a failed open never stays registered. */
    fun endOpen(worktreePath: Path) {
        openingWorktrees.remove(normalized(worktreePath))
    }

    /** The work trees whose open is running now. Stale-worktree pruning skips these. */
    fun worktreesBeingOpened(): Set<Path> {
        return openingWorktrees.toSet()
    }

    /**
     * Re-checks with Bitbucket that the pull request is still open, then creates or reconciles the work tree on the
     * pull request branch. The git work runs on IO inside [DiffyWorktreeService.ensureWorktree]. Call this from a
     * coroutine. It shows no UI.
     */
    suspend fun prepareWorktree(
        workspace: String,
        repoSlug: String,
        prNumber: Long,
        organizationUrl: String,
        resolved: PullRequestWorktreeResolution.Resolved
    ): WorktreeOpenOutcome {
        val details = try {
            openPullRequestService.pullRequestDetailsFor(
                workspace = workspace,
                repoSlug = repoSlug,
                organizationUrl = organizationUrl,
                pullRequestId = prNumber
            )
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            LOG.warn("PR state check failed for pull request #$prNumber", exception)
            return WorktreeOpenMapping.stateCheckFailure(prNumber = prNumber)
        }

        val summary = when (val check = PullRequestOpenCheck.evaluate(details = details)) {
            is PullRequestOpenCheckResult.StillOpen -> {
                check.details.summary
            }
            is PullRequestOpenCheckResult.NotOpen -> {
                LOG.info("Cannot open pull request #$prNumber: it is ${check.state} (no longer open)")
                return WorktreeOpenMapping.notOpenFailure(prNumber = prNumber, state = check.state)
            }
            PullRequestOpenCheckResult.NotFound -> {
                LOG.info("Cannot open pull request #$prNumber: not found on Bitbucket")
                return WorktreeOpenMapping.notFoundFailure(prNumber = prNumber)
            }
            is PullRequestOpenCheckResult.Failed -> {
                LOG.warn("PR state check failed for pull request #$prNumber", check.cause)
                return WorktreeOpenMapping.stateCheckFailure(prNumber = prNumber)
            }
        }

        val remoteUrl = withContext(Dispatchers.IO) {
            BitbucketGitRemoteReader.readRemoteUrl(checkoutRoot = resolved.sourceCheckoutPath)
        }
        if (remoteUrl == null) {
            LOG.info("Cannot open pull request #$prNumber: source checkout is not a git repository or has no origin remote")
            return WorktreeOpenOutcome.Failed(content = DiffyBundle.message("otherProjects.worktree.failed.notAGitRepo"))
        }

        val separateLocalBranch = DiffySettings.getInstance().separatePullRequestWorktreeBranch
        LOG.debug("Opening pull request #$prNumber in its own work tree (separateLocalBranch=$separateLocalBranch)")
        val setup = DiffyWorktreeService.getInstance().ensureWorktree(
            sourceCheckoutRoot = resolved.sourceCheckoutPath,
            worktreePath = resolved.worktreePath,
            remoteUrl = remoteUrl,
            prNumber = prNumber,
            sourceBranch = summary.sourceBranch,
            destinationBranch = summary.destinationBranch,
            separateLocalBranch = separateLocalBranch
        )
        logSetupFailure(prNumber = prNumber, setup = setup)
        return WorktreeOpenMapping.setupOutcome(summary = summary, setup = setup)
    }

    /**
     * Opens or focuses the IDE window for [worktreePath] and queues the pull request editor tab in that window. Returns
     * the window, or null when the IDE could not open the project. Editor failures are logged and do not change the result.
     */
    suspend fun openProjectAndEditor(
        summary: PullRequestSummary,
        workspace: String,
        repoSlug: String,
        organizationUrl: String?,
        worktreePath: Path
    ): LocalRepositoryProjectOpener.OpenedProject? {
        val opened = LocalRepositoryProjectOpener.openOrFocus(repoSlug = repoSlug, checkoutPath = worktreePath)
        if (opened == null) {
            LOG.info("Cannot open pull request #${summary.id}: the IDE could not open the work tree project")
            return null
        }
        queuePullRequestEditor(
            opened = opened,
            summary = summary,
            workspace = workspace,
            repoSlug = repoSlug,
            organizationUrl = organizationUrl
        )
        return opened
    }

    /**
     * Opens a pull request from the Git Worktrees tab's "Open Review" action. Unlike [openInBackground], it does not
     * touch the browser progress tracker. The work runs on this service's scope, and failures, a missing configuration
     * and branch collisions become IDE notifications. It never switches the user's checkout.
     */
    fun openFromIde(workspace: String, repoSlug: String, prNumber: Long) {
        coroutineScope.launch {
            try {
                openWithNotifications(workspace = workspace, repoSlug = repoSlug, prNumber = prNumber)
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                LOG.warn("Opening pull request #$prNumber from the Git Worktrees tab failed", exception)
                val content = DiffyBundle.message("otherProjects.worktree.failed.generic")
                notifyFailure(
                    prNumber = prNumber,
                    content = content,
                    webUrl = pullRequestWebUrl(workspace = workspace, repoSlug = repoSlug, prNumber = prNumber)
                )
            }
        }
    }

    /**
     * Opens the pull request with no UI, for the browser-triggered REST path. The work runs on this service's scope.
     * Failures, a missing configuration, and a branch collision become IDE notifications. A collision never switches
     * the user's checkout from a browser request.
     */
    fun openInBackground(workspace: String, repoSlug: String, prNumber: Long) {
        val tracker = DiffyOpenProgressTracker.getInstance()
        // Marked before the launch, so the first status poll of the browser never sees an unknown open.
        tracker.markOpening(workspace = workspace, repoSlug = repoSlug, prNumber = prNumber)
        coroutineScope.launch {
            try {
                val result = openWithNotifications(workspace = workspace, repoSlug = repoSlug, prNumber = prNumber)
                recordProgress(tracker = tracker, workspace = workspace, repoSlug = repoSlug, prNumber = prNumber, result = result)
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                LOG.warn("Opening pull request #$prNumber from the browser failed", exception)
                val content = DiffyBundle.message("otherProjects.worktree.failed.generic")
                tracker.markFailed(workspace = workspace, repoSlug = repoSlug, prNumber = prNumber, message = content)
                notifyFailure(
                    prNumber = prNumber,
                    content = content,
                    webUrl = pullRequestWebUrl(workspace = workspace, repoSlug = repoSlug, prNumber = prNumber)
                )
            }
        }
    }

    private fun recordProgress(tracker: DiffyOpenProgressTracker, workspace: String, repoSlug: String, prNumber: Long, result: BrowserOpenResult) {
        when (result) {
            BrowserOpenResult.Opened -> {
                LOG.info("Pull request #$prNumber opened from the browser")
                tracker.markOpened(workspace = workspace, repoSlug = repoSlug, prNumber = prNumber)
            }
            is BrowserOpenResult.Failed -> {
                LOG.info("Pull request #$prNumber could not be opened from the browser")
                tracker.markFailed(workspace = workspace, repoSlug = repoSlug, prNumber = prNumber, message = result.message)
            }
            // The earlier open of the same work tree owns the progress entry.
            BrowserOpenResult.AlreadyInProgress -> {
                LOG.debug("Pull request #$prNumber is already being opened; keeping the progress of the earlier open")
            }
        }
    }

    private suspend fun openWithNotifications(workspace: String, repoSlug: String, prNumber: Long): BrowserOpenResult {
        val webUrl = pullRequestWebUrl(workspace = workspace, repoSlug = repoSlug, prNumber = prNumber)
        val organizationUrl = DiffyConfigurationService.getInstance().organizationUrlOrNull()
        if (organizationUrl == null) {
            LOG.info("Cannot open pull request #$prNumber: no organization URL configured")
            val content = DiffyBundle.message("otherProjects.worktree.failed.noOrgUrl")
            notifyFailure(prNumber = prNumber, content = content, webUrl = webUrl)
            return BrowserOpenResult.Failed(message = content)
        }
        val resolved = when (val resolution = resolve(workspace = workspace, repoSlug = repoSlug, prNumber = prNumber)) {
            is PullRequestWorktreeResolution.Resolved -> {
                resolution
            }
            PullRequestWorktreeResolution.WorkTreeDirMissing -> {
                LOG.info("Cannot open pull request #$prNumber: work tree directory is unavailable")
                val content = DiffyBundle.message("otherProjects.worktree.failed.workTreeDirMissing")
                notifyFailure(prNumber = prNumber, content = content, webUrl = webUrl)
                return BrowserOpenResult.Failed(message = content)
            }
            PullRequestWorktreeResolution.SourceCheckoutMissing -> {
                LOG.info("Cannot open pull request #$prNumber: no local clone of $repoSlug")
                val content = DiffyBundle.message("otherProjects.worktree.failed.sourceCheckoutMissing", repoSlug)
                notifyFailure(prNumber = prNumber, content = content, webUrl = webUrl)
                return BrowserOpenResult.Failed(message = content)
            }
        }
        if (!tryBeginOpen(worktreePath = resolved.worktreePath)) {
            LOG.info("Opening pull request #$prNumber is already in progress")
            return BrowserOpenResult.AlreadyInProgress
        }
        try {
            return when (
                val outcome = prepareWorktree(
                    workspace = workspace,
                    repoSlug = repoSlug,
                    prNumber = prNumber,
                    organizationUrl = organizationUrl,
                    resolved = resolved
                )
            ) {
                is WorktreeOpenOutcome.Prepared -> {
                    val opened = openProjectAndEditor(
                        summary = outcome.summary,
                        workspace = workspace,
                        repoSlug = repoSlug,
                        organizationUrl = organizationUrl,
                        worktreePath = outcome.worktreePath
                    )
                    if (opened == null) {
                        val content = DiffyBundle.message("otherProjects.worktree.failed.openProjectFailed")
                        notifyFailure(prNumber = prNumber, content = content, webUrl = outcome.summary.webUrl)
                        BrowserOpenResult.Failed(message = content)
                    } else {
                        focusProject(project = opened.project)
                        BrowserOpenResult.Opened
                    }
                }
                is WorktreeOpenOutcome.Failed -> {
                    notifyFailure(prNumber = prNumber, content = outcome.content, webUrl = webUrl)
                    BrowserOpenResult.Failed(message = outcome.content)
                }
                is WorktreeOpenOutcome.OpenInOtherWorktree -> {
                    LOG.info(
                        "Pull request #$prNumber is already checked out in " +
                            "${outcome.existingWorktreePath}; reporting only"
                    )
                    notifyBranchInOtherWorktree(
                        prNumber = prNumber,
                        summary = outcome.summary,
                        workspace = workspace,
                        repoSlug = repoSlug,
                        organizationUrl = organizationUrl,
                        branchName = outcome.branchName,
                        existingWorktreePath = outcome.existingWorktreePath
                    )
                    BrowserOpenResult.Failed(
                        message = DiffyBundle.message(
                            "otherProjects.worktree.otherWorktree.content",
                            outcome.branchName,
                            outcome.existingWorktreePath.toString()
                        )
                    )
                }
                is WorktreeOpenOutcome.BranchCollision -> {
                    LOG.info("Pull request #$prNumber needs its branch off the source clone; reporting only")
                    notifyBranchCollision(prNumber = prNumber, outcome = outcome, webUrl = webUrl)
                    BrowserOpenResult.Failed(message = branchCollisionMessage(outcome = outcome))
                }
            }
        } finally {
            endOpen(worktreePath = resolved.worktreePath)
        }
    }

    /**
     * Queues the pull request editor tab for [summary] in the window [opened]. The queue waits until the window is ready,
     * so the tab lands in the new window and not in the current one. When the window was already open, the tab opens
     * right away. Failures are logged only, because the user keeps working in the checkout.
     */
    fun queuePullRequestEditor(
        opened: LocalRepositoryProjectOpener.OpenedProject,
        summary: PullRequestSummary,
        workspace: String,
        repoSlug: String,
        organizationUrl: String?
    ) {
        val project = opened.project
        if (project.isDisposed) {
            LOG.info("The project was disposed before the pull request editor could be opened")
            return
        }
        // The Pull Requests and the REST path both pass the workspace of the pull request, so the URL follows it.
        val webUrl = BitbucketRepositoryUrls.repositoryWebUrlForWorkspace(workspace = workspace, repoSlug = repoSlug)
            ?: organizationUrl?.let { url -> BitbucketRepositoryUrls.repositoryWebUrl(organizationUrl = url, repoSlug = repoSlug) }
        if (webUrl == null) {
            LOG.info("Cannot open pull request #${summary.id}: no repository web URL")
            return
        }
        val queue = project.service<DiffyPullRequestEditorOpenQueue>()
        queue.enqueue(
            DiffyPendingEditorOpen(
                summary = summary,
                branchName = summary.sourceBranch,
                repositoryWebUrl = webUrl,
                repositorySlug = repoSlug
            )
        )
        if (opened.wasAlreadyOpen) {
            queue.drainAndOpen(project)
        }
    }

    /** Brings the window of [project] to the front on the EDT. Safe to call from any thread. */
    fun focusProject(project: Project) {
        ApplicationManager.getApplication().invokeLater {
            if (!project.isDisposed) {
                // macOS may only bounce the Dock icon when the app is inactive; the sandbox check covers this.
                ProjectUtil.focusProjectWindow(project = project, stealFocusIfAppInactive = true)
            }
        }
    }

    private fun logSetupFailure(prNumber: Long, setup: WorktreeSetupResult) {
        when (setup) {
            is WorktreeSetupResult.Failed -> {
                LOG.warn("Could not prepare the work tree for pull request #$prNumber: ${setup.output}", setup.cause)
            }
            is WorktreeSetupResult.BranchCheckedOutInSource -> {
                LOG.info(
                    "Cannot open pull request #$prNumber in its own work tree: the current checkout is on the PR branch '${setup.branchName}'"
                )
            }
            is WorktreeSetupResult.BranchCheckedOutInOtherWorktree -> {
                LOG.info(
                    "Cannot open pull request #$prNumber in its own work tree: '${setup.branchName}' is checked out in " +
                        setup.existingWorktreePath
                )
            }
            is WorktreeSetupResult.Success -> {
                LOG.debug("Work tree for pull request #$prNumber is ready")
            }
        }
    }

    private fun notifyFailure(prNumber: Long, content: String, webUrl: String?) {
        notify(
            title = DiffyBundle.message("otherProjects.worktree.failed.title", prNumber),
            content = content,
            webUrl = webUrl,
            prNumber = prNumber
        )
    }

    private fun branchCollisionMessage(outcome: WorktreeOpenOutcome.BranchCollision): String {
        return DiffyBundle.message(
            "rest.open.branchCollision",
            outcome.branchName,
            outcome.sourceCheckoutPath.toString()
        )
    }

    private fun notifyBranchCollision(prNumber: Long, outcome: WorktreeOpenOutcome.BranchCollision, webUrl: String?) {
        notify(
            title = DiffyBundle.message("otherProjects.worktree.branchCheckedOut.title", prNumber),
            content = branchCollisionMessage(outcome = outcome),
            webUrl = webUrl,
            prNumber = prNumber
        )
    }

    /**
     * Reports that the local pull request branch is checked out in [existingWorktreePath], with an action that opens
     * that work tree (focusing it when its window is already open) and queues the pull request editor in it.
     * Shared by the Worktree, Current Project and browser-triggered open paths.
     */
    fun notifyBranchInOtherWorktree(
        prNumber: Long,
        summary: PullRequestSummary,
        workspace: String,
        repoSlug: String,
        organizationUrl: String?,
        branchName: String,
        existingWorktreePath: Path
    ) {
        val notification = NotificationGroupManager.getInstance()
            .getNotificationGroup(NOTIFICATION_GROUP_ID)
            .createNotification(
                DiffyBundle.message("otherProjects.worktree.otherWorktree.title", prNumber),
                DiffyBundle.message(
                    "otherProjects.worktree.otherWorktree.content",
                    branchName,
                    existingWorktreePath.toString()
                ),
                NotificationType.WARNING
            )
        notification.addAction(
            NotificationAction.createSimpleExpiring(DiffyBundle.message("otherProjects.worktree.otherWorktree.open")) {
                LOG.info("User chose to open the work tree holding '$branchName' for pull request #$prNumber")
                coroutineScope.launch {
                    val opened = openProjectAndEditor(
                        summary = summary,
                        workspace = workspace,
                        repoSlug = repoSlug,
                        organizationUrl = organizationUrl,
                        worktreePath = existingWorktreePath
                    )
                    if (opened != null) {
                        focusProject(project = opened.project)
                    }
                }
            }
        )
        notification.notify(null)
    }

    private fun notify(title: String, content: String, webUrl: String?, prNumber: Long) {
        val trimmed = content.trim().ifBlank { DiffyBundle.message("otherProjects.worktree.failed.generic") }
        val body = if (trimmed.length > MAX_NOTIFICATION_CONTENT_LENGTH) {
            trimmed.substring(0, MAX_NOTIFICATION_CONTENT_LENGTH) + "\u2026"
        } else {
            trimmed
        }
        val notification = NotificationGroupManager.getInstance()
            .getNotificationGroup(NOTIFICATION_GROUP_ID)
            .createNotification(title, body, NotificationType.ERROR)
        if (webUrl != null) {
            notification.addAction(
                NotificationAction.createSimpleExpiring(DiffyBundle.message("otherProjects.worktree.openInBitbucket")) {
                    LOG.info("User opened Bitbucket PR #$prNumber from a work tree notification")
                    BrowserUtil.browse(webUrl)
                }
            )
        }
        notification.notify(null)
    }

    private fun pullRequestWebUrl(workspace: String, repoSlug: String, prNumber: Long): String? {
        val repositoryUrl = BitbucketRepositoryUrls.repositoryWebUrlForWorkspace(workspace = workspace, repoSlug = repoSlug)
            ?: return null
        return "$repositoryUrl/pull-requests/$prNumber"
    }

    private fun normalized(path: Path): Path {
        return path.toAbsolutePath().normalize()
    }

    /** How a browser-triggered open ended, for the progress the extension polls. */
    private sealed interface BrowserOpenResult {
        data object Opened : BrowserOpenResult

        data class Failed(val message: String) : BrowserOpenResult

        data object AlreadyInProgress : BrowserOpenResult
    }

    companion object {
        private val LOG = logger<PullRequestWorktreeOpener>()
        private const val NOTIFICATION_GROUP_ID = "Diffy"
        private const val MAX_NOTIFICATION_CONTENT_LENGTH = 2_000

        fun getInstance(): PullRequestWorktreeOpener {
            return ApplicationManager.getApplication().service()
        }
    }
}