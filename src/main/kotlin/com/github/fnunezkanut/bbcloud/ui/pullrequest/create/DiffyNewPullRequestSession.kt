package com.github.fnunezkanut.bbcloud.ui.pullrequest.create

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.awt.ComposePanel
import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.bitbucket.CommentImageRejection
import com.github.fnunezkanut.bbcloud.bitbucket.CommentImageUploadResult
import com.github.fnunezkanut.bbcloud.bitbucket.CreatePullRequestResult
import com.github.fnunezkanut.bbcloud.bitbucket.DiffyOpenPullRequestService
import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestSummary
import com.github.fnunezkanut.bbcloud.git.CommitMessageParser
import com.github.fnunezkanut.bbcloud.git.DiffyBranchCheckoutService
import com.github.fnunezkanut.bbcloud.git.LastCommitMessageReader
import com.github.fnunezkanut.bbcloud.git.ParsedCommitMessage
import com.github.fnunezkanut.bbcloud.kiro.DiffyKiroCliStatusService
import com.github.fnunezkanut.bbcloud.kiro.KiroCliLoginStatus
import com.github.fnunezkanut.bbcloud.kiro.KiroCliMinimumVersion
import com.github.fnunezkanut.bbcloud.ui.DiffyToolWindowPanel
import com.github.fnunezkanut.bbcloud.ui.main.ReviewerSearchPopup
import com.github.fnunezkanut.bbcloud.ui.main.ReviewerSearchRequest
import com.intellij.ide.BrowserUtil
import com.intellij.notification.NotificationAction
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.util.Disposer
import com.intellij.util.ui.JBUI
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.jewel.bridge.compose
import java.awt.BorderLayout
import java.nio.file.Path
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.SwingUtilities

/** Owns the new pull request form state and the service, modal and navigation seams for one `new.pr` editor tab. */
class DiffyNewPullRequestSession(
    private val project: Project,
    private val file: DiffyNewPullRequestVirtualFile,
    openPullRequestService: DiffyOpenPullRequestService,
    parentDisposable: Disposable,
    branchCheckoutService: DiffyBranchCheckoutService = DiffyBranchCheckoutService(),
    private val onEdtDispatcher: (() -> Unit) -> Unit = { action ->
        ApplicationManager.getApplication().invokeLater(action)
    }
) : Disposable {
    private val sessionDisposable = Disposer.newDisposable("DiffyNewPullRequestSession")
    private val coroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var disposed = false
    private var composePanel: ComposePanel? = null

    // Visual Git opens the form for a repository that may not be the IDE project root; its context carries the root.
    private val repositoryBasePath: String? = file.context.worktreePath ?: project.basePath

    // The view model is declared before the Compose host so it is initialized first; the compose { } block captures it
    // by reference and is not invoked until the panel is shown.
    private val viewModel: NewPullRequestViewModel = NewPullRequestViewModel(
        coroutineScope = coroutineScope,
        loadBranches = {
            openPullRequestService.repositoryBranches(
                projectBasePath = repositoryBasePath,
                organizationUrl = file.context.organizationUrl
            )
        },
        loadReviewerCandidates = {
            openPullRequestService.reviewerCandidates(
                projectBasePath = repositoryBasePath,
                organizationUrl = file.context.organizationUrl
            )
        },
        loadDefaultReviewers = {
            openPullRequestService.defaultReviewers(
                projectBasePath = repositoryBasePath,
                organizationUrl = file.context.organizationUrl
            )
        },
        loadCurrentUserUuid = {
            openPullRequestService.currentUserUuid(
                projectBasePath = repositoryBasePath,
                organizationUrl = file.context.organizationUrl
            )
        },
        findOpenPullRequest = { source, destination ->
            openPullRequestService.findOpenPullRequest(
                projectBasePath = repositoryBasePath,
                organizationUrl = file.context.organizationUrl,
                sourceBranch = source,
                destinationBranch = destination
            )
        },
        createPullRequest = { request ->
            openPullRequestService.createPullRequest(
                projectBasePath = repositoryBasePath,
                organizationUrl = file.context.organizationUrl,
                request = request
            )
        },
        uploadDescriptionImage = { imageFile ->
            val basePath = repositoryBasePath
            if (basePath == null) {
                LOG.info("Cannot upload a description image: the new pull request form has no repository path")
                CommentImageUploadResult.Rejected(reason = CommentImageRejection.NoRepository)
            } else {
                // No pull request exists yet, so the image is named diffy-new-<uuid>.<ext>.
                val result = openPullRequestService.uploadCommentImage(
                    projectBasePath = basePath,
                    organizationUrl = file.context.organizationUrl,
                    pullRequestId = null,
                    file = imageFile
                )
                if (result is CommentImageUploadResult.Failed) {
                    LOG.warn("Could not upload a description image for a new pull request: ${result.reason}", result.cause)
                }
                result
            }
        },
        currentLocalBranch = file.context.currentLocalBranch,
        initialSourceBranch = file.context.initialSourceBranch,
        initialTitle = file.context.prefilledTitle,
        initialDescription = file.context.prefilledDescription,
        loadLastCommitMessageForBranch = { branchName -> loadLastCommitMessageForBranch(branchName = branchName) },
        openReviewerSearch = { request -> openReviewerSearch(request) },
        loadWorkingTreeStatus = { branchCheckoutService.workingTreeStatus(project) },
        confirmExistingCheckRetry = { confirmExistingCheckRetry() },
        confirmDiscardDraft = { confirmDiscardDraft() },
        onCreated = { summary, localMainBranch -> onCreated(summary = summary, localMainBranch = localMainBranch) },
        onCreateFailed = { failure -> onCreateFailed(failure) },
        onCancel = { closeTab() },
        onOpenExistingPullRequest = { url -> BrowserUtil.browse(url) },
        onEdtDispatcher = { action -> invokeOnEdt(action) },
        genericFailureMessage = DiffyBundle.message("newPr.create.failed.generic"),
        timeoutFailureMessage = DiffyBundle.message("newPr.create.failed.timeout"),
        descriptionPlaceholder = DiffyBundle.message("newPr.description.placeholder"),
        descriptionSubmitLabel = DiffyBundle.message("newPr.description.submit"),
        descriptionSubmitHint = DiffyBundle.message("newPr.description.submitHint"),
        descriptionFailureMessage = DiffyBundle.message("newPr.description.failed"),
        descriptionGenerator = KiroPullRequestDescriptionGenerator(
            scope = coroutineScope,
            worktreePath = repositoryBasePath?.let(Path::of)
        ),
        descriptionGenerationMessages = NewPullRequestDescriptionGenerationMessages(
            timedOut = { seconds -> DiffyBundle.message("newPr.description.kiro.timedOut", seconds) },
            failed = { DiffyBundle.message("newPr.description.kiro.failed") },
            notLoggedIn = { DiffyBundle.message("newPr.description.kiro.notLoggedIn") },
            noChanges = { DiffyBundle.message("newPr.description.kiro.noChanges") }
        )
    )

    // The ComposePanel must never be asked to size against unbounded height, or the VerticallyScrollableContainer
    // inside blows up; the empty preferred and minimum sizes force BorderLayout to give it the available area instead.
    private val composeComponent: JComponent = compose(config = { composePanel = this }) {
        NewPullRequestScreen(viewModel = viewModel, repositorySlug = file.context.repositorySlug)
    }
    private val composeHost = object : JPanel(BorderLayout()) {
        override fun getPreferredSize() = JBUI.emptySize()

        override fun getMinimumSize() = JBUI.emptySize()
    }.apply {
        isOpaque = false
        add(composeComponent, BorderLayout.CENTER)
    }

    val component: JPanel = JPanel(BorderLayout()).apply {
        border = JBUI.Borders.empty(JBUI.scale(8))
        add(composeHost, BorderLayout.CENTER)
    }

    init {
        Disposer.register(parentDisposable, sessionDisposable)
        LOG.debug("Created new pull request session")
        val kiroStatus = DiffyKiroCliStatusService.getInstance()
        kiroStatus.isConfigured()
        kiroStatus.refreshLogin()
        coroutineScope.launch(Dispatchers.EDT) {
            combine(kiroStatus.status, kiroStatus.login) { status, login ->
                KiroCliMinimumVersion.isSupported(status = status) && login is KiroCliLoginStatus.LoggedIn
            }
                .distinctUntilChanged()
                .collect { available -> viewModel.setKiroDescriptionAvailable(available = available) }
        }
        viewModel.start()
    }

    /** Called from the file editor when its tab is (re)selected, so a commit made elsewhere clears the warning. */
    fun onEditorSelected() {
        viewModel.onEditorSelected()
    }

    /** Reads the last commit of [branchName] in the project checkout and parses it; null when it cannot be read. */
    private suspend fun loadLastCommitMessageForBranch(branchName: String): ParsedCommitMessage? {
        val basePath = file.context.worktreePath ?: return null
        val rawMessage = withContext(Dispatchers.IO) {
            LastCommitMessageReader.readLastCommitMessageForBranch(
                worktreePath = Path.of(basePath),
                branchName = branchName
            )
        }
        return rawMessage?.let { raw -> CommitMessageParser.parse(rawMessage = raw) }
    }

    private fun openReviewerSearch(request: ReviewerSearchRequest) {
        val popup = ReviewerSearchPopup(
            excludedUuids = request.excludedUuids,
            avatarCache = request.avatarCache,
            coroutineScope = request.coroutineScope,
            onSelected = request.onSelected
        )
        popup.show(host = composeComponent, anchor = request.anchor)
        request.loadCandidates { candidates -> popup.showCandidates(candidates) }
    }

    private fun confirmExistingCheckRetry(): Boolean {
        return runOnEdtAndWait {
            Messages.showYesNoDialog(
                project,
                DiffyBundle.message("newPr.existing.failed.message"),
                DiffyBundle.message("newPr.existing.failed.title"),
                DiffyBundle.message("newPr.existing.failed.retry"),
                DiffyBundle.message("newPr.existing.failed.continue"),
                Messages.getErrorIcon()
            ) == Messages.YES
        }
    }

    private fun confirmDiscardDraft(): Boolean {
        return runOnEdtAndWait {
            Messages.showYesNoDialog(
                project,
                DiffyBundle.message("newPr.discard.message"),
                DiffyBundle.message("newPr.discard.title"),
                DiffyBundle.message("newPr.discard.confirm"),
                DiffyBundle.message("newPr.discard.keep"),
                Messages.getWarningIcon()
            ) == Messages.YES
        }
    }

    private fun onCreated(summary: PullRequestSummary, localMainBranch: String?) {
        LOG.info("Created pull request #${summary.id} from the new pull request form")
        val handedOff = project.service<DiffyToolWindowPanel>().openCreatedPullRequest(
            summary = summary,
            localMainBranch = localMainBranch
        )
        if (!handedOff) {
            LOG.info("The main panel is not bound; showing a notification for the created pull request #${summary.id}")
            val notification = NotificationGroupManager.getInstance()
                .getNotificationGroup(NOTIFICATION_GROUP_ID)
                .createNotification(
                    DiffyBundle.message("newPr.created.title", summary.id),
                    "",
                    NotificationType.INFORMATION
                )
            notification.addAction(
                NotificationAction.createSimpleExpiring(DiffyBundle.message("newPr.created.openInBitbucket")) {
                    BrowserUtil.browse(summary.webUrl)
                }
            )
            notification.notify(project)
        }
        closeTab()
    }

    private fun onCreateFailed(failure: CreatePullRequestResult.Failed) {
        LOG.warn("Could not create a pull request", failure.cause)
        NotificationGroupManager.getInstance()
            .getNotificationGroup(NOTIFICATION_GROUP_ID)
            .createNotification(
                DiffyBundle.message("newPr.create.failed.title"),
                viewModel.failureMessageFor(failure),
                NotificationType.ERROR
            )
            .notify(project)
    }

    private fun closeTab() {
        invokeOnEdt {
            if (!project.isDisposed) {
                FileEditorManager.getInstance(project).closeFile(file)
            }
        }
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

    private fun <T> runOnEdtAndWait(action: () -> T): T {
        if (SwingUtilities.isEventDispatchThread()) {
            return action()
        }
        var result: T? = null
        ApplicationManager.getApplication().invokeAndWait {
            result = action()
        }
        @Suppress("UNCHECKED_CAST")
        return result as T
    }

    @OptIn(ExperimentalComposeUiApi::class)
    override fun dispose() {
        disposed = true
        coroutineScope.cancel()
        composePanel?.dispose()
        Disposer.dispose(sessionDisposable)
        LOG.debug("Disposed new pull request session")
    }

    companion object {
        private val LOG = logger<DiffyNewPullRequestSession>()
        private const val NOTIFICATION_GROUP_ID = "Diffy"
    }
}