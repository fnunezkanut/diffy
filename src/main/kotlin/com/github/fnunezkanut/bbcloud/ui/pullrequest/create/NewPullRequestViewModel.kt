package com.github.fnunezkanut.bbcloud.ui.pullrequest.create

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import com.github.fnunezkanut.bbcloud.bitbucket.CommentImageRejection
import com.github.fnunezkanut.bbcloud.bitbucket.CommentImageUploadResult
import com.github.fnunezkanut.bbcloud.bitbucket.CreatePullRequestResult
import com.github.fnunezkanut.bbcloud.bitbucket.ExistingPullRequestLookupResult
import com.github.fnunezkanut.bbcloud.bitbucket.NewPullRequest
import com.github.fnunezkanut.bbcloud.bitbucket.NewPullRequestBranchData
import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestSummary
import com.github.fnunezkanut.bbcloud.bitbucket.ReviewerCandidate
import com.github.fnunezkanut.bbcloud.bitbucket.ReviewerCandidates
import com.github.fnunezkanut.bbcloud.git.ParsedCommitMessage
import com.github.fnunezkanut.bbcloud.git.WorkingTreeStatus
import com.github.fnunezkanut.bbcloud.ui.main.AuthorAvatarCache
import com.github.fnunezkanut.bbcloud.ui.main.CommentComposerViewModel
import com.github.fnunezkanut.bbcloud.ui.main.CommentInput
import com.github.fnunezkanut.bbcloud.ui.main.ReviewerSearchAnchor
import com.github.fnunezkanut.bbcloud.ui.main.ReviewerSearchRequest
import com.intellij.openapi.diagnostic.logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.CoroutineContext
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Owns the state and the user interactions of the new pull request form. The service, modal, and navigation seams are
 * injected as lambdas so the view model is unit-testable without IntelliJ services; [CommentComposerViewModel] holds the
 * Markdown description draft.
 */
class NewPullRequestViewModel(
    private val coroutineScope: CoroutineScope,
    private val loadBranches: suspend () -> NewPullRequestBranchData?,
    private val loadReviewerCandidates: suspend () -> ReviewerCandidates?,
    // Loads only the default reviewers (fast); the full candidate list is for the reviewer search popup.
    private val loadDefaultReviewers: suspend () -> List<ReviewerCandidate>?,
    private val loadCurrentUserUuid: suspend () -> String?,
    private val findOpenPullRequest: suspend (source: String, destination: String) -> ExistingPullRequestLookupResult,
    private val createPullRequest: suspend (NewPullRequest) -> CreatePullRequestResult,
    // Uploads a description image to the repository Downloads; the pull request does not exist yet.
    private val uploadDescriptionImage: suspend (file: Path) -> CommentImageUploadResult = {
        CommentImageUploadResult.Rejected(reason = CommentImageRejection.NoRepository)
    },
    private val currentLocalBranch: String?,
    // The branch the form was opened from; it is preselected ahead of the current local branch when still an option.
    private val initialSourceBranch: String? = null,
    // The title and description the current checkout's last commit prefilled the form with.
    private val initialTitle: String = "",
    private val initialDescription: String = "",
    // Reads and parses the last commit of a selected source branch, or null when it cannot be read.
    private val loadLastCommitMessageForBranch: suspend (branchName: String) -> ParsedCommitMessage? = { null },
    private val openReviewerSearch: (ReviewerSearchRequest) -> Unit,
    private val loadWorkingTreeStatus: suspend () -> WorkingTreeStatus?,
    private val confirmExistingCheckRetry: () -> Boolean,
    private val confirmDiscardDraft: () -> Boolean,
    private val onCreated: (summary: PullRequestSummary, localMainBranch: String?) -> Unit,
    private val onCreateFailed: (CreatePullRequestResult.Failed) -> Unit,
    private val onCancel: () -> Unit,
    private val onOpenExistingPullRequest: (String) -> Unit,
    private val onEdtDispatcher: (() -> Unit) -> Unit,
    private val genericFailureMessage: String,
    // Shown when Bitbucket did not answer the create in time and no pull request was found afterwards.
    private val timeoutFailureMessage: String,
    private val descriptionPlaceholder: String,
    private val descriptionSubmitLabel: String,
    private val descriptionSubmitHint: String,
    private val descriptionFailureMessage: String,
    private val avatarCache: AuthorAvatarCache = AuthorAvatarCache(avatarSize = 20),
    private val popupAvatarCache: AuthorAvatarCache = AuthorAvatarCache(),
    // Injectable so tests can remove the debounce; the UI keeps the default.
    private val existingCheckDebounceMs: Long = EXISTING_CHECK_DEBOUNCE_MS,
    // Where the description composer runs its input callbacks; null means the EDT. Tests pass an unconfined dispatcher.
    descriptionCallbackContext: CoroutineContext? = null,
    // Writes a description from the branch changes ("Generate description with Kiro"); never writes one in tests.
    private val descriptionGenerator: PullRequestDescriptionGenerator = NoPullRequestDescriptionGenerator,
    private val descriptionGenerationMessages: NewPullRequestDescriptionGenerationMessages =
        NewPullRequestDescriptionGenerationMessages.DEFAULT,
    private val descriptionGenerationTimeout: Duration = DEFAULT_DESCRIPTION_GENERATION_TIMEOUT
) {
    val state: MutableState<NewPullRequestUiState> = mutableStateOf(NewPullRequestUiState(title = initialTitle))

    /** The source the form prefers: the branch it was opened from, then the current checkout's branch. */
    private val preferredSourceBranch: String? = initialSourceBranch?.takeIf { it.isNotBlank() } ?: currentLocalBranch

    /** The Markdown description editor, reused from the comment composer, expanded with no submit button. */
    val descriptionComposer: CommentComposerViewModel = CommentComposerViewModel(
        input = CommentInput(
            label = "new pull request description",
            placeholder = descriptionPlaceholder,
            submitLabel = descriptionSubmitLabel,
            submitHint = descriptionSubmitHint,
            failureMessage = descriptionFailureMessage,
            initialText = initialDescription,
            // The form has no composer submit button, so this is never invoked.
            submit = { _, onResult -> onResult(false) },
            uploadImage = { file, onResult ->
                coroutineScope.launch {
                    val result = uploadDescriptionImage(file)
                    onEdtDispatcher { onResult(result) }
                }
            }
        ),
        startsExpanded = true,
        callbackContext = descriptionCallbackContext
    )

    // The value the last prefill wrote into the title and description. A field that still holds it has not been
    // edited by the user, so a source change may replace it.
    private var prefilledTitle: String = initialTitle
    private var prefilledDescription: String = initialDescription

    private var branchNames: List<String> = emptyList()
    private var mainBranchName: String? = null
    private var currentUserUuid: String? = null
    private var reviewerCandidates: ReviewerCandidates? = null
    private var existingCheckJob: Job? = null
    private var defaultReviewersJob: Job? = null
    private var reviewerCandidatesPrefetch: Deferred<ReviewerCandidates?>? = null
    private var workingTreeJob: Job? = null
    private var lastFailurePromptKey: String? = null
    private var descriptionGenerationJob: Job? = null
    private val descriptionGeneration = AtomicInteger()

    /** Loads the branches, the current user with the default reviewers, and the popup candidates in parallel. */
    fun start() {
        state.value = state.value.copy(branchesLoad = BranchesLoad.Loading, reviewersLoad = ReviewersLoad.Loading)
        loadBranchesInternal()
        loadDefaultReviewersAndCurrentUser()
        prefetchReviewerCandidates()
    }

    private fun loadBranchesInternal() {
        coroutineScope.launch {
            val result = loadBranches()
            onEdtDispatcher {
                if (result == null) {
                    state.value = state.value.copy(branchesLoad = BranchesLoad.Failed)
                    return@onEdtDispatcher
                }
                applyBranchData(result)
            }
        }
    }

    private fun applyBranchData(data: NewPullRequestBranchData) {
        branchNames = data.branches.names
        mainBranchName = data.mainBranchName
        val destinationOptions = NewPullRequestBranchOptions.destinationOptions(branches = branchNames, mainBranchName = mainBranchName)
        val defaultDestination = NewPullRequestBranchOptions.defaultDestination(branches = branchNames, mainBranchName = mainBranchName)
        val sourceOptions = NewPullRequestBranchOptions.sourceOptions(
            branches = branchNames,
            mainBranchName = mainBranchName,
            destinationBranch = defaultDestination
        )
        val defaultSource = NewPullRequestBranchOptions.defaultSource(options = sourceOptions, currentLocalBranch = preferredSourceBranch)
        state.value = state.value.copy(
            branchesLoad = BranchesLoad.Loaded,
            destinationOptions = destinationOptions,
            selectedDestination = defaultDestination,
            sourceOptions = sourceOptions,
            selectedSource = defaultSource,
            isBranchListTruncated = data.branches.isTruncated
        )
        scheduleExistingCheck()
        recheckWorkingTree()
    }

    private fun loadDefaultReviewersAndCurrentUser() {
        defaultReviewersJob?.cancel()
        defaultReviewersJob = coroutineScope.launch {
            val uuid = async { loadCurrentUserUuid() }
            val defaults = async { loadDefaultReviewers() }
            val loadedUuid = uuid.await()
            val loadedDefaults = defaults.await()
            onEdtDispatcher {
                currentUserUuid = loadedUuid
                applyDefaultReviewers(defaults = loadedDefaults, currentUserUuid = loadedUuid)
            }
        }
    }

    private fun applyDefaultReviewers(defaults: List<ReviewerCandidate>?, currentUserUuid: String?) {
        if (defaults == null) {
            LOG.info("Could not load the default reviewers for the new pull request form")
            state.value = state.value.copy(reviewersLoad = ReviewersLoad.Failed)
            return
        }
        val existingUuids = state.value.reviewers.map { row -> row.uuid }.toSet()
        val appended = defaults.filter { reviewer ->
            reviewer.uuid != currentUserUuid && reviewer.uuid !in existingUuids
        }.map { reviewer ->
            NewPullRequestReviewerRow(uuid = reviewer.uuid, displayName = reviewer.displayName, avatarUrl = reviewer.avatarUrl)
        }
        state.value = state.value.copy(reviewers = state.value.reviewers + appended, reviewersLoad = ReviewersLoad.Loaded)
        LOG.debug("Applied ${appended.size} default reviewers to the new pull request form")
        prefetchReviewerAvatars(appended)
        if (currentUserUuid == null) {
            LOG.debug("Current user uuid unknown; default reviewers are applied without excluding the author")
        }
    }

    private fun prefetchReviewerCandidates() {
        val prefetch = coroutineScope.async { loadReviewerCandidates() }
        reviewerCandidatesPrefetch = prefetch
        coroutineScope.launch {
            val loaded = try {
                prefetch.await()
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                LOG.debug("Could not preload reviewer candidates for the new pull request form", exception)
                null
            }
            onEdtDispatcher {
                if (reviewerCandidates == null) {
                    reviewerCandidates = loaded
                }
            }
        }
    }

    private fun prefetchReviewerAvatars(rows: List<NewPullRequestReviewerRow>) {
        val urls = rows.mapNotNull { row -> row.avatarUrl }
        if (urls.isEmpty()) {
            return
        }
        avatarCache.prefetch(urls = urls, coroutineScope = coroutineScope) {
            state.value = state.value.copy(avatarRevision = state.value.avatarRevision + 1)
        }
    }

    fun onRetryBranchesClicked() {
        LOG.info("User retried loading the branches in the new pull request form")
        state.value = state.value.copy(branchesLoad = BranchesLoad.Loading)
        loadBranchesInternal()
    }

    fun onRetryDefaultReviewersClicked() {
        LOG.info("User retried loading the default reviewers in the new pull request form")
        state.value = state.value.copy(reviewersLoad = ReviewersLoad.Loading)
        loadDefaultReviewersAndCurrentUser()
    }

    fun onTitleChanged(value: String) {
        state.value = state.value.copy(title = value, descriptionGenerationError = null)
    }

    /** Shows or hides the Kiro button; hiding it while a description is being written stops that request. */
    fun setKiroDescriptionAvailable(available: Boolean) {
        if (state.value.kiroDescriptionAvailable == available) {
            return
        }
        if (!available) {
            cancelDescriptionGeneration()
        }
        state.value = state.value.copy(kiroDescriptionAvailable = available)
    }

    /** Starts writing a description, or stops the running request when one is already being written. */
    fun onGenerateDescriptionClicked() {
        if (state.value.descriptionGenerating) {
            cancelDescriptionGeneration()
            return
        }
        if (!NewPullRequestDescriptionGenerationRules.isGenerationEnabled(state.value)) {
            LOG.info("Ignoring Generate description with Kiro: the new pull request form is not ready for it")
            return
        }
        val source = state.value.selectedSource ?: return
        val destination = state.value.selectedDestination ?: return
        LOG.info("User clicked Generate description with Kiro in the new pull request form")
        val generation = descriptionGeneration.incrementAndGet()
        state.value = state.value.copy(descriptionGenerating = true, descriptionGenerationError = null)
        val request = PullRequestDescriptionRequest(title = state.value.title, sourceBranch = source, destinationBranch = destination)
        descriptionGenerationJob = coroutineScope.launch {
            val outcome = withTimeoutOrNull(descriptionGenerationTimeout) { descriptionGenerator.generate(request) }
            onEdtDispatcher { finishDescriptionGeneration(generation = generation, outcome = outcome) }
        }
    }

    private fun finishDescriptionGeneration(generation: Int, outcome: PullRequestDescriptionGeneration?) {
        if (generation != descriptionGeneration.get()) {
            LOG.debug("Ignoring a stale pull request description result")
            return
        }
        descriptionGenerationJob = null
        val error: String? = when (outcome) {
            is PullRequestDescriptionGeneration.Generated -> {
                descriptionComposer.replaceDraft(outcome.description)
                null
            }
            null -> {
                LOG.warn("Generating the pull request description with Kiro timed out")
                descriptionGenerationMessages.timedOut(descriptionGenerationTimeout.inWholeSeconds.toInt())
            }
            PullRequestDescriptionGeneration.NotLoggedIn -> {
                LOG.info("Generating the pull request description stopped: kiro-cli is not logged in")
                descriptionGenerationMessages.notLoggedIn()
            }
            PullRequestDescriptionGeneration.NoChanges -> {
                LOG.info("Generating the pull request description stopped: no changes between the branches")
                descriptionGenerationMessages.noChanges()
            }
            PullRequestDescriptionGeneration.Failed -> {
                LOG.warn("Generating the pull request description with Kiro failed")
                descriptionGenerationMessages.failed()
            }
        }
        state.value = state.value.copy(descriptionGenerating = false, descriptionGenerationError = error)
    }

    /** Stops a running description request; its late result is ignored. */
    fun cancelDescriptionGeneration() {
        val job = descriptionGenerationJob
        if (job == null && !state.value.descriptionGenerating && state.value.descriptionGenerationError == null) {
            return
        }
        LOG.info("Stopped writing the pull request description with Kiro")
        descriptionGeneration.incrementAndGet()
        descriptionGenerationJob = null
        job?.cancel()
        state.value = state.value.copy(descriptionGenerating = false, descriptionGenerationError = null)
    }

    fun onSourceSelected(index: Int) {
        LOG.info("User selected a source branch in the new pull request form")
        val source = state.value.sourceOptions.getOrNull(index) ?: return
        cancelDescriptionGeneration()
        val previousSource = state.value.selectedSource
        state.value = state.value.copy(selectedSource = source)
        if (source != previousSource) {
            applyBranchPrefill(source = source)
        }
        scheduleExistingCheck()
    }

    fun onDestinationSelected(index: Int) {
        LOG.info("User selected a destination branch in the new pull request form")
        val destination = state.value.destinationOptions.getOrNull(index) ?: return
        cancelDescriptionGeneration()
        val previousSource = state.value.selectedSource
        val sourceOptions = NewPullRequestBranchOptions.sourceOptions(
            branches = branchNames,
            mainBranchName = mainBranchName,
            destinationBranch = destination
        )
        val reconciledSource = NewPullRequestBranchOptions.reconcileSource(
            selectedSource = previousSource,
            options = sourceOptions,
            currentLocalBranch = preferredSourceBranch
        )
        state.value = state.value.copy(
            selectedDestination = destination,
            sourceOptions = sourceOptions,
            selectedSource = reconciledSource
        )
        if (reconciledSource != null && reconciledSource != previousSource) {
            applyBranchPrefill(source = reconciledSource)
        }
        scheduleExistingCheck()
    }

    /** Re-reads the last commit of [source] and prefills the title and description the user has not edited. */
    private fun applyBranchPrefill(source: String) {
        coroutineScope.launch {
            val prefill = loadLastCommitMessageForBranch(source)
            onEdtDispatcher {
                // Ignore a stale result: the source selection moved on while the commit was read.
                if (state.value.selectedSource != source) {
                    LOG.debug("Ignoring the commit prefill of a source branch that is no longer selected")
                    return@onEdtDispatcher
                }
                if (prefill == null) {
                    LOG.debug("No commit prefill for the selected source branch; keeping the current fields")
                    return@onEdtDispatcher
                }
                applyPrefill(prefill = prefill)
            }
        }
    }

    /** Writes [prefill] into each field the user has not edited since the last prefill. */
    private fun applyPrefill(prefill: ParsedCommitMessage) {
        if (state.value.title == prefilledTitle) {
            state.value = state.value.copy(title = prefill.title)
            prefilledTitle = prefill.title
        }
        if (descriptionComposer.currentDraft() == prefilledDescription) {
            descriptionComposer.replaceDraft(prefill.description)
            prefilledDescription = prefill.description
        }
        LOG.debug("Applied the commit prefill to the new pull request form")
    }

    private fun scheduleExistingCheck() {
        existingCheckJob?.cancel()
        val source = state.value.selectedSource
        val destination = state.value.selectedDestination
        if (source == null || destination == null) {
            state.value = state.value.copy(existingPullRequest = ExistingPullRequestCheck.Idle)
            return
        }
        state.value = state.value.copy(existingPullRequest = ExistingPullRequestCheck.Checking)
        existingCheckJob = coroutineScope.launch {
            delay(existingCheckDebounceMs)
            val result = findOpenPullRequest(source, destination)
            onEdtDispatcher {
                // Ignore a stale result: the selection changed since this request was launched.
                if (state.value.selectedSource != source || state.value.selectedDestination != destination) {
                    return@onEdtDispatcher
                }
                applyExistingCheckResult(result = result, source = source, destination = destination)
            }
        }
    }

    private fun applyExistingCheckResult(result: ExistingPullRequestLookupResult, source: String, destination: String) {
        when (result) {
            is ExistingPullRequestLookupResult.Found -> {
                state.value = state.value.copy(
                    existingPullRequest = ExistingPullRequestCheck.Found(
                        pullRequestId = result.summary.id,
                        webUrl = result.summary.webUrl
                    )
                )
                lastFailurePromptKey = null
            }
            ExistingPullRequestLookupResult.None -> {
                state.value = state.value.copy(existingPullRequest = ExistingPullRequestCheck.None)
                lastFailurePromptKey = null
            }
            is ExistingPullRequestLookupResult.Failed -> {
                // Keep the buttons usable (decision 6) and prompt at most once per failing branch pair.
                state.value = state.value.copy(existingPullRequest = ExistingPullRequestCheck.Failed)
                LOG.info("Existing pull request check failed")
                val key = "$source\u0000$destination"
                if (lastFailurePromptKey == key) {
                    return
                }
                lastFailurePromptKey = key
                if (confirmExistingCheckRetry()) {
                    LOG.info("User retried the existing pull request check")
                    lastFailurePromptKey = null
                    scheduleExistingCheck()
                } else {
                    LOG.info("User continued without rechecking for an existing pull request")
                }
            }
        }
    }

    fun onCloseSourceBranchChanged(checked: Boolean) {
        LOG.info("User set 'delete source branch after merge' to $checked in the new pull request form")
        state.value = state.value.copy(closeSourceBranch = checked)
    }

    fun onAddReviewerClicked(anchor: ReviewerSearchAnchor? = null) {
        LOG.info("User clicked Add reviewer in the new pull request form")
        val excludedUuids = state.value.reviewers.map { it.uuid }.toSet() + setOfNotNull(currentUserUuid)
        openReviewerSearch(
            ReviewerSearchRequest(
                excludedUuids = excludedUuids,
                avatarCache = popupAvatarCache,
                coroutineScope = coroutineScope,
                loadCandidates = { onLoaded ->
                    val cached = reviewerCandidates
                    if (cached != null) {
                        onLoaded(cached)
                    } else {
                        coroutineScope.launch {
                            val loaded = reviewerCandidatesPrefetch?.await() ?: loadReviewerCandidates()
                            onEdtDispatcher {
                                reviewerCandidates = loaded
                                onLoaded(loaded)
                            }
                        }
                    }
                },
                onSelected = { candidate -> onReviewerSelected(candidate) },
                anchor = anchor
            )
        )
    }

    private fun onReviewerSelected(candidate: ReviewerCandidate) {
        LOG.info("User added a reviewer in the new pull request form")
        if (state.value.reviewers.any { row -> row.uuid == candidate.uuid }) {
            return
        }
        val row = NewPullRequestReviewerRow(
            uuid = candidate.uuid,
            displayName = candidate.displayName,
            avatarUrl = candidate.avatarUrl
        )
        state.value = state.value.copy(reviewers = state.value.reviewers + row)
        prefetchReviewerAvatars(listOf(row))
    }

    fun onRemoveReviewerClicked(uuid: String) {
        LOG.info("User removed a reviewer in the new pull request form")
        state.value = state.value.copy(reviewers = state.value.reviewers.filterNot { row -> row.uuid == uuid })
    }

    fun avatarIconFor(url: String?): javax.swing.Icon {
        return avatarCache.iconFor(url)
    }

    fun onCancelClicked() {
        LOG.info("User clicked Cancel in the new pull request form")
        cancelDescriptionGeneration()
        if (NewPullRequestDraftRules.hasDraft(title = state.value.title, description = descriptionComposer.currentDraft())) {
            if (!confirmDiscardDraft()) {
                LOG.info("User kept the new pull request draft")
                return
            }
            LOG.info("User discarded the new pull request draft")
        }
        onCancel()
    }

    fun onCreateDraftClicked() {
        LOG.info("User clicked Create Draft in the new pull request form")
        submit(isDraft = true)
    }

    fun onCreatePullRequestClicked() {
        LOG.info("User clicked Create Pull Request in the new pull request form")
        submit(isDraft = false)
    }

    private fun submit(isDraft: Boolean) {
        if (!NewPullRequestSubmitRules.areCreateButtonsEnabled(state.value) ||
            state.value.existingPullRequest is ExistingPullRequestCheck.Found
        ) {
            LOG.debug("Ignoring create: the form is not in a submittable state")
            return
        }
        val source = state.value.selectedSource ?: return
        val destination = state.value.selectedDestination ?: return
        cancelDescriptionGeneration()
        state.value = state.value.copy(isSubmitting = true, failureMessage = null)
        coroutineScope.launch {
            // Re-check the working tree first: the user may have edited files since the form opened.
            val status = loadWorkingTreeStatus()
            val workingTree = NewPullRequestWorkingTreeRule.evaluate(
                status = status,
                mainBranchNames = NewPullRequestBranchOptions.mainBranchNames(mainBranchName)
            )
            if (workingTree is WorkingTreeCheck.BlockedUncommittedChanges) {
                onEdtDispatcher {
                    state.value = state.value.copy(workingTree = workingTree, isSubmitting = false)
                    LOG.info("Blocked pull request creation: uncommitted changes on a non-main branch")
                }
                return@launch
            }
            if (!reRunExistingCheck(source = source, destination = destination)) {
                return@launch
            }
            performCreate(source = source, destination = destination, isDraft = isDraft)
        }
    }

    /** Returns true to proceed to the create, false when a found PR or a declined retry stops it. */
    private suspend fun reRunExistingCheck(source: String, destination: String): Boolean {
        while (true) {
            when (val result = findOpenPullRequest(source, destination)) {
                is ExistingPullRequestLookupResult.Found -> {
                    onEdtDispatcher {
                        state.value = state.value.copy(
                            existingPullRequest = ExistingPullRequestCheck.Found(
                                pullRequestId = result.summary.id,
                                webUrl = result.summary.webUrl
                            ),
                            isSubmitting = false
                        )
                    }
                    return false
                }
                ExistingPullRequestLookupResult.None -> {
                    return true
                }
                is ExistingPullRequestLookupResult.Failed -> {
                    LOG.info("Existing pull request re-check failed before creating")
                    val retry = confirmRetryOnEdt()
                    if (retry) {
                        LOG.info("User retried the existing pull request re-check")
                        continue
                    }
                    LOG.info("User continued with creation despite the failed re-check")
                    return true
                }
            }
        }
    }

    private suspend fun confirmRetryOnEdt(): Boolean {
        val deferred = kotlinx.coroutines.CompletableDeferred<Boolean>()
        onEdtDispatcher {
            deferred.complete(confirmExistingCheckRetry())
        }
        return deferred.await()
    }

    private suspend fun performCreate(source: String, destination: String, isDraft: Boolean) {
        val request = NewPullRequest(
            title = state.value.title.trim(),
            description = descriptionComposer.currentDraft(),
            sourceBranch = source,
            destinationBranch = destination,
            reviewerUuids = state.value.reviewers.map { it.uuid },
            closeSourceBranch = state.value.closeSourceBranch,
            isDraft = isDraft
        )
        val result = createPullRequest(request)
        onEdtDispatcher {
            when (result) {
                is CreatePullRequestResult.Created -> {
                    val localMainBranch = NewPullRequestBranchOptions.localMainBranch(branches = branchNames, mainBranchName = mainBranchName)
                    onCreated(result.summary, localMainBranch)
                }
                is CreatePullRequestResult.Failed -> {
                    state.value = state.value.copy(
                        isSubmitting = false,
                        failureMessage = failureMessageFor(result)
                    )
                    onCreateFailed(result)
                }
            }
        }
    }

    /** Bitbucket's own message first, then the timeout message, then the generic one. */
    fun failureMessageFor(failure: CreatePullRequestResult.Failed): String {
        if (failure.message != null) {
            return failure.message
        }
        if (failure.isTimeout) {
            return timeoutFailureMessage
        }
        return genericFailureMessage
    }

    fun onExistingPullRequestLinkClicked() {
        val found = state.value.existingPullRequest as? ExistingPullRequestCheck.Found ?: return
        LOG.info("User opened existing pull request #${found.pullRequestId} in the browser from the new pull request form")
        onOpenExistingPullRequest(found.webUrl)
    }

    fun onRecheckWorkingTreeClicked() {
        LOG.info("User re-checked uncommitted changes in the new pull request form")
        recheckWorkingTree()
    }

    fun onEditorSelected() {
        if (state.value.isSubmitting) {
            return
        }
        LOG.debug("The new pull request form was re-selected; re-checking the working tree")
        recheckWorkingTree()
    }

    private fun recheckWorkingTree() {
        workingTreeJob?.cancel()
        state.value = state.value.copy(workingTree = WorkingTreeCheck.Checking)
        workingTreeJob = coroutineScope.launch {
            val status = loadWorkingTreeStatus()
            val result = NewPullRequestWorkingTreeRule.evaluate(
                status = status,
                mainBranchNames = NewPullRequestBranchOptions.mainBranchNames(mainBranchName)
            )
            onEdtDispatcher {
                when (result) {
                    WorkingTreeCheck.Unknown -> LOG.info("Could not read the working tree status; not blocking pull request creation")
                    is WorkingTreeCheck.BlockedUncommittedChanges -> LOG.info("Uncommitted changes on a non-main branch block pull request creation")
                    else -> Unit
                }
                state.value = state.value.copy(workingTree = result)
            }
        }
    }

    companion object {
        private val LOG = logger<NewPullRequestViewModel>()

        private const val EXISTING_CHECK_DEBOUNCE_MS = 300L
        private val DEFAULT_DESCRIPTION_GENERATION_TIMEOUT = 120.seconds
    }
}