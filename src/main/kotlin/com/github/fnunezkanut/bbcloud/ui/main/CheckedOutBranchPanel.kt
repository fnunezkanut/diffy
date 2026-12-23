package com.github.fnunezkanut.bbcloud.ui.main

import com.github.fnunezkanut.bbcloud.bitbucket.MergeChecksResult
import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestAction
import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestDetails
import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestOverview
import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestState
import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestSummary
import com.github.fnunezkanut.bbcloud.config.DiffyConfigurationService
import com.github.fnunezkanut.bbcloud.settings.DiffySettings
import com.github.fnunezkanut.bbcloud.ui.air.AirChatBridge
import com.github.fnunezkanut.bbcloud.ui.air.AirPullRequestExplainer
import com.github.fnunezkanut.bbcloud.ui.air.AirPullRequestReviewer
import com.intellij.openapi.Disposable
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.text.StringUtil
import com.intellij.util.ui.JBUI
import kotlinx.coroutines.CoroutineScope
import org.jetbrains.jewel.bridge.compose
import java.awt.BorderLayout
import javax.swing.JComponent
import javax.swing.JPanel
import kotlin.time.Duration

/**
 * Hosts the pull-request detail view inside a pull-request editor session.
 *
 * The view itself is one Compose tree (see [CheckedOutBranchScreen]); this class only keeps the state the session
 * pushes into it and forwards the user actions back.
 */
class CheckedOutBranchPanel(
    private val configurationService: DiffyConfigurationService,
    private val coroutineScope: CoroutineScope,
    private val onRefreshRequested: () -> Unit,
    onActionRequested: (PullRequestAction) -> Unit,
    onRetryChecksRequested: () -> Unit = {},
    onRebaseWithAi: () -> Unit = {},
    isRebaseAvailable: () -> Boolean = { false },
    reviewerEditor: ReviewerEditor,
    taskEditor: TaskEditor,
    descriptionEditor: DescriptionEditor,
    commentEditor: CommentEditor,
    private val mentionSource: CommentMentionSource? = null,
    commentTaskEditor: CommentTaskEditor? = null
) {
    private var attachedProject: Project? = null
    private var displayedPullRequestId: Long? = null
    private var displayedPullRequestState: PullRequestState? = null
    private var infoRepositoryWebUrl = ""
    private var infoWorkspace = ""
    private var infoRepositorySlug = ""
    private var infoRepositoryAvatarUrl: String? = null
    private var displayedDestinationBranch = ""

    // The checks of the shown pull request, including the deferred Git check and the last result that loaded.
    private val checksTracker = MergeChecksTracker()

    private val overviewViewModel = PullRequestOverviewViewModel(
        showTaskComment = { commentId -> revealComment(commentId = commentId) },
        reviewerEditor = reviewerEditor,
        taskEditor = taskEditor,
        descriptionEditor = descriptionEditor,
        uploadImage = { file, onResult -> commentEditor.uploadCommentImage(file = file, onResult = onResult) },
        workspaceSlug = { DiffySettings.getInstance().workspaceSlug },
        openSearchPopup = { request -> openReviewerSearchPopup(request) },
        isAirAvailable = { AirChatBridge.isAvailable() },
        isRebaseAvailable = isRebaseAvailable,
        onRebaseWithAi = onRebaseWithAi,
        onRetryChecksRequested = onRetryChecksRequested,
        onExplainWithAi = { request ->
            AirPullRequestExplainer.explain(
                project = attachedProject,
                request = request
            )
        },
        onReviewWithAi = { request ->
            AirPullRequestReviewer.review(
                project = attachedProject,
                request = request,
                comments = reviewPromptComments()
            )
        }
    )
    private val infoViewModel = PullRequestInfoViewModel()
    private val detailViewModel = PullRequestDetailViewModel(
        onActionRequested = onActionRequested,
        onRefreshRequested = onRefreshRequested
    )

    // The Activity timeline of the pull-request page is Jewel/Compose content.
    private val historyViewModel = PullRequestHistoryViewModel(pullRequestId = { displayedPullRequestId })

    // The comment composer and the comment threads of the Activity timeline are Compose content.
    private val conversationViewModel = PullRequestConversationViewModel(
        pullRequestId = { displayedPullRequestId },
        commentEditor = commentEditor,
        taskEditor = commentTaskEditor,
        isPullRequestOpen = { displayedPullRequestState == PullRequestState.Open },
        mentionSource = mentionSource
    )

    /**
     * The compose host is wrapped in a BorderLayout panel so the ComposePanel fills a bounded area rather than being
     * sized against an unbounded height.
     *
     * The editor session adds this panel to a BorderLayout, and BorderLayout.preferredLayoutSize forwards straight to
     * the CENTER child, which would trigger ComposePanel.getPreferredSize. That actualizes the Compose content
     * against an unbounded maximum height and blows up the VerticallyScrollableContainer inside the tab content. We
     * short-circuit the wrapper's preferred/minimum size so the ComposePanel is never asked to actualize itself
     * outside a real (bounded) layout pass; the tab area still gives the panel its full bounds via setBounds, and the
     * ComposePanel fills that bounded space.
     *
     * The Compose tree no longer needs the other two workarounds the Swing shell needed: the `JBTabbedPane` is gone,
     * because there is no tab strip and the whole page is one Compose tree, and the info card is no longer pinned to a
     * width with `pinInfoCardWidth()`, because Compose lays the card out inside the real width of the column instead of
     * inside a Swing `BorderLayout` north band that only knew the preferred width of its children.
     */
    private val detailComposeComponent: JComponent = compose {
        CheckedOutBranchScreen(
            detailViewModel = detailViewModel,
            overviewViewModel = overviewViewModel,
            conversationViewModel = conversationViewModel,
            historyViewModel = historyViewModel,
            infoViewModel = infoViewModel,
            configurationService = configurationService,
            coroutineScope = coroutineScope
        )
    }

    private val detailHost = object : JPanel(BorderLayout()) {
        override fun getPreferredSize() = JBUI.emptySize()

        override fun getMinimumSize() = JBUI.emptySize()
    }.apply {
        isOpaque = false
        add(detailComposeComponent, BorderLayout.CENTER)
    }

    val component: JPanel = JPanel(BorderLayout()).apply {
        // Uniform 8px edge padding so the pull-request page content
        // gets the same gap from the editor tab edges (decision A1).
        border = JBUI.Borders.empty(JBUI.scale(8))
        add(detailHost, BorderLayout.CENTER)
    }

    /** The threads the Activity timeline shows now, including optimistic changes, for the review prompt. */
    private fun reviewPromptComments(): ReviewPromptComments {
        val state = conversationViewModel.state.value
        if (state.loadState != PullRequestConversationLoadState.Loaded) {
            return ReviewPromptComments.Unavailable
        }
        return ReviewPromptCommentMapper.fromThreads(
            threads = state.threads,
            isTruncated = state.isTruncated,
            toPlainText = { html -> StringUtil.stripHtml(html, " ").trim() }
        )
    }

    private fun openReviewerSearchPopup(request: ReviewerSearchRequest) {
        val popup = ReviewerSearchPopup(
            excludedUuids = request.excludedUuids,
            avatarCache = request.avatarCache,
            coroutineScope = request.coroutineScope,
            onSelected = request.onSelected
        )
        popup.show(host = detailComposeComponent, anchor = request.anchor)
        request.loadCandidates { candidates -> popup.showCandidates(candidates) }
    }

    fun attachProject(project: Project, parentDisposable: Disposable) {
        if (attachedProject != null) {
            return
        }
        LOG.debug("Attaching pull request detail view for project ${project.name}")
        attachedProject = project
        Disposer.register(
            parentDisposable,
            Disposable {
                LOG.debug("Shutting down the pull request detail view for project ${project.name}")
                attachedProject = null
                historyViewModel.reset()
                conversationViewModel.reset()
            }
        )
    }

    /** Binds a pull request and clears the state of the previous one. */
    fun bind(
        repositoryWebUrl: String,
        branchName: String,
        summary: PullRequestSummary,
        organizationUrl: String?,
        workspace: String = "",
        repositorySlug: String = "",
        repositoryAvatarUrl: String? = null,
        coroutineScope: CoroutineScope
    ) {
        infoRepositoryWebUrl = repositoryWebUrl
        infoWorkspace = workspace
        infoRepositorySlug = repositorySlug
        infoRepositoryAvatarUrl = repositoryAvatarUrl
        infoViewModel.reset()
        displayedPullRequestId = summary.id
        displayedPullRequestState = summary.state
        displayedDestinationBranch = summary.destinationBranch
        infoViewModel.bind(
            summary = summary,
            repositoryWebUrl = repositoryWebUrl,
            organizationUrl = organizationUrl,
            workspace = workspace,
            repositorySlug = repositorySlug,
            repositoryAvatarUrl = repositoryAvatarUrl,
            // The approval state is only known once the pull request details load; showPullRequestDetails adds it.
            isApprovedByMe = false,
            coroutineScope = coroutineScope
        )
        detailViewModel.bind(pullRequestId = summary.id)
        checksTracker.bind(summary.id)
        overviewViewModel.reset()
        conversationViewModel.reset()
        historyViewModel.reset()
    }

    /** Updates the pull-request information card after an action without resetting the overview. */
    fun showPullRequestDetails(details: PullRequestDetails, organizationUrl: String?, coroutineScope: CoroutineScope) {
        displayedPullRequestId = details.summary.id
        displayedPullRequestState = details.summary.state
        displayedDestinationBranch = details.summary.destinationBranch
        infoViewModel.bind(
            summary = details.summary,
            repositoryWebUrl = infoRepositoryWebUrl,
            organizationUrl = organizationUrl,
            workspace = infoWorkspace,
            repositorySlug = infoRepositorySlug,
            repositoryAvatarUrl = infoRepositoryAvatarUrl,
            isApprovedByMe = details.isApprovedByCurrentUser,
            coroutineScope = coroutineScope
        )
        detailViewModel.bind(pullRequestId = details.summary.id)
        detailViewModel.showActions(details)
    }

    fun showActions(details: PullRequestDetails) {
        detailViewModel.showActions(details)
    }

    fun setMergeChecksState(pullRequestId: Long, state: MergeChecksState) {
        detailViewModel.setMergeChecksState(pullRequestId = pullRequestId, state = state)
    }

    /** Shows checks re-read in the background; nothing is redrawn when they equal the ones already shown. Returns true when the card changed. */
    fun showRefreshedMergeChecks(pullRequestId: Long, result: MergeChecksResult): Boolean {
        val snapshot = checksTracker.onRefresh(pullRequestId = pullRequestId, result = result)
        if (snapshot == null) {
            LOG.debug("Merge checks of pull request #$pullRequestId are unchanged or belong to another pull request; keeping the card")
            return false
        }
        renderChecks(pullRequestId = pullRequestId, snapshot = snapshot)
        return true
    }

    /** Where the deferred Git request of the shown pull request stands. */
    fun gitMergeabilityStatus(): GitRowStatus {
        return checksTracker.gitStatus()
    }

    /** Shows the placeholder row of the deferred Git request. */
    fun setGitMergeabilityLoading(pullRequestId: Long) {
        checksTracker.onGitLoading(pullRequestId)?.let { snapshot -> renderChecks(pullRequestId = pullRequestId, snapshot = snapshot) }
    }

    /** Adds the Git check to the shown checks; a failed request hides the placeholder and leaves the Merge state alone. */
    fun showGitMergeability(pullRequestId: Long, result: MergeChecksResult) {
        val snapshot = checksTracker.onGit(pullRequestId = pullRequestId, result = result)
        if (snapshot == null) {
            LOG.debug("Ignoring the git mergeability of pull request #$pullRequestId; the view shows #$displayedPullRequestId")
            return
        }
        renderChecks(pullRequestId = pullRequestId, snapshot = snapshot)
    }

    /** True while a check can still change on its own, which is when a background re-read is worth a request. */
    fun hasPendingMergeCheck(): Boolean {
        return checksTracker.hasPendingCheck()
    }

    /** Tells the Retry link when Diffy tries again by itself; null after a successful read. */
    fun setNextChecksAttempt(delay: Duration?) {
        overviewViewModel.setNextChecksAttempt(delay)
    }

    private fun renderChecks(pullRequestId: Long, snapshot: MergeChecksSnapshot) {
        overviewViewModel.showChecks(result = snapshot.result, previous = snapshot.previous, gitStatus = snapshot.gitStatus)
        applyMergeChecksState(pullRequestId = pullRequestId, snapshot = snapshot)
    }

    private fun applyMergeChecksState(pullRequestId: Long, snapshot: MergeChecksSnapshot) {
        val mergeChecksState = MergeChecksStateResolver.resolve(
            result = snapshot.result,
            previous = snapshot.previous,
            destinationBranch = displayedDestinationBranch
        )
        LOG.debug("Merge checks resolve to ${mergeChecksState::class.simpleName} for pull request #$pullRequestId")
        detailViewModel.setMergeChecksState(pullRequestId = pullRequestId, state = mergeChecksState)
    }

    fun setActionsEnabled(enabled: Boolean) {
        detailViewModel.setActionsEnabled(enabled)
    }

    fun setRefreshEnabled(enabled: Boolean) {
        detailViewModel.setRefreshEnabled(enabled)
    }

    fun showOverview(
        pullRequestId: Long,
        overview: PullRequestOverview,
        coroutineScope: CoroutineScope,
        inPlaceRefresh: Boolean = false,
        revealNewestActivity: Boolean = false
    ) {
        val snapshot = checksTracker.onOverview(pullRequestId = pullRequestId, result = overview.mergeChecks)
        overviewViewModel.showOverview(
            pullRequestId = pullRequestId,
            overview = overview.copy(mergeChecks = snapshot.result),
            previousChecks = snapshot.previous,
            gitStatus = snapshot.gitStatus
        )
        // Unknown keeps Merge disabled until this overview supplies a loaded or failed merge-check result.
        applyMergeChecksState(pullRequestId = pullRequestId, snapshot = snapshot)
        // The conversation goes first, so its host state (current user, mentions, file existence) is in place when the
        // timeline recomposes with the threads. Mentions still pending show a placeholder until the editor session applies them.
        conversationViewModel.bind(coroutineScope = coroutineScope)
        conversationViewModel.showConversation(
            conversation = overview.conversation,
            coroutineScope = coroutineScope,
            inPlaceRefresh = inPlaceRefresh,
            forceScrollToTop = revealNewestActivity,
            tasks = overview.tasks
        )
        historyViewModel.bind(coroutineScope = coroutineScope)
        historyViewModel.showActivity(feed = overview.activityFeed, conversation = overview.conversation)
        // Comment tasks are hidden from the thread cards of closed pull requests, so their links would lead nowhere.
        val linkableCommentIds = if (displayedPullRequestState == PullRequestState.Open) conversationViewModel.shownCommentIds() else emptySet()
        overviewViewModel.setLinkableCommentIds(commentIds = linkableCommentIds)
    }

    /** Scrolls the Activity timeline to the thread of a task's comment; routed through a method because the view models are declared in order. */
    private fun revealComment(commentId: Long) {
        conversationViewModel.revealComment(commentId = commentId)
    }

    /** The state of the pull request this panel shows, or null before one is bound. */
    fun displayedPullRequestState(): PullRequestState? {
        return displayedPullRequestState
    }

    /** The current user's uuid, as carried by the shown Activity conversation; null until it has loaded. */
    fun currentUserUuid(): String? {
        return conversationViewModel.currentUserUuid
    }

    /** Builds the top-level Activity comment composer, wired with the mention source. */
    fun newTopLevelComposer(): CommentComposerViewModel {
        return conversationViewModel.newTopLevelComposer()
    }

    /** The revision of the conversation shown last; pass it back to [applyMentionNames]. */
    fun conversationRevision(): Int {
        return conversationViewModel.conversationRevision()
    }

    fun applyMentionNames(revision: Int, names: Map<String, String>) {
        conversationViewModel.applyMentionNames(revision = revision, names = names)
    }

    fun showReviewers(details: PullRequestDetails, coroutineScope: CoroutineScope) {
        displayedPullRequestState = details.summary.state
        overviewViewModel.showReviewers(details = details, coroutineScope = coroutineScope)
    }

    fun setReviewersUpdating(updating: Boolean) {
        overviewViewModel.setReviewersUpdating(updating)
    }

    fun setTasksUpdating(updating: Boolean) {
        overviewViewModel.setTasksUpdating(updating)
    }

    companion object {
        private val LOG = logger<CheckedOutBranchPanel>()
    }
}