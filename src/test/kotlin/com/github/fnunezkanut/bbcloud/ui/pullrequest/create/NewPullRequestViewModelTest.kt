package com.github.fnunezkanut.bbcloud.ui.pullrequest.create

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import com.github.fnunezkanut.bbcloud.bitbucket.CommentImageRejection
import com.github.fnunezkanut.bbcloud.bitbucket.CommentImageUploadResult
import com.github.fnunezkanut.bbcloud.bitbucket.CreatePullRequestResult
import com.github.fnunezkanut.bbcloud.bitbucket.ExistingPullRequestLookupResult
import com.github.fnunezkanut.bbcloud.bitbucket.NewPullRequest
import com.github.fnunezkanut.bbcloud.bitbucket.NewPullRequestBranchData
import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestState
import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestSummary
import com.github.fnunezkanut.bbcloud.bitbucket.RepositoryBranches
import com.github.fnunezkanut.bbcloud.bitbucket.ReviewerCandidate
import com.github.fnunezkanut.bbcloud.bitbucket.ReviewerCandidates
import com.github.fnunezkanut.bbcloud.git.ParsedCommitMessage
import com.github.fnunezkanut.bbcloud.git.WorkingTreeStatus
import com.github.fnunezkanut.bbcloud.ui.main.AuthorAvatarCache
import com.github.fnunezkanut.bbcloud.ui.main.ReviewerSearchAnchor
import com.github.fnunezkanut.bbcloud.ui.main.ReviewerSearchRequest
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Path
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

@Tag("unit")
class NewPullRequestViewModelTest {
    private val branchData = NewPullRequestBranchData(
        branches = RepositoryBranches(names = listOf("main", "feature/x", "feature/y"), isTruncated = false),
        mainBranchName = "main"
    )
    private val candidates = ReviewerCandidates(
        members = listOf(
            ReviewerCandidate(uuid = "{me}", displayName = "Me", nickname = null, avatarUrl = null),
            ReviewerCandidate(uuid = "{reviewer}", displayName = "Reviewer", nickname = null, avatarUrl = null)
        ),
        defaultReviewerUuids = setOf("{me}", "{reviewer}"),
        isTruncated = false
    )
    private val defaultReviewers = candidates.members

    /** Joins every child coroutine of [scope], repeatedly, so chains of launched work settle before assertions. */
    private suspend fun drain(scope: CoroutineScope) {
        val job = scope.coroutineContext[Job] ?: return
        var guard = 0
        while (guard < 100) {
            val children = job.children.toList()
            if (children.isEmpty()) {
                return
            }
            children.forEach { child -> child.join() }
            guard++
        }
    }

    private fun avatarCache(): AuthorAvatarCache {
        val cache = mockk<AuthorAvatarCache>(relaxed = true)
        every { cache.iconFor(any()) } returns mockk(relaxed = true)
        return cache
    }

    private fun summary(id: Long): PullRequestSummary {
        val instant = Instant.parse("2026-09-30T12:00:00Z")
        return PullRequestSummary(
            id = id,
            title = "PR $id",
            authorDisplayName = "Author",
            authorAvatarUrl = null,
            createdOn = instant,
            updatedOn = instant,
            sourceBranch = "feature/x",
            destinationBranch = "main",
            commentCount = 0,
            webUrl = "https://bitbucket.org/ws/repo/pull-requests/$id",
            state = PullRequestState.Open,
            isDraft = false
        )
    }

    private fun buildViewModel(
        scope: CoroutineScope,
        loadBranches: suspend () -> NewPullRequestBranchData? = { branchData },
        loadReviewerCandidates: suspend () -> ReviewerCandidates? = { candidates },
        loadDefaultReviewers: suspend () -> List<ReviewerCandidate>? = { defaultReviewers },
        loadCurrentUserUuid: suspend () -> String? = { "{me}" },
        findOpenPullRequest: suspend (String, String) -> ExistingPullRequestLookupResult = { _, _ -> ExistingPullRequestLookupResult.None },
        createPullRequest: suspend (NewPullRequest) -> CreatePullRequestResult = { CreatePullRequestResult.Created(summary(1)) },
        currentLocalBranch: String? = "feature/y",
        initialSourceBranch: String? = null,
        initialTitle: String = "",
        initialDescription: String = "",
        loadLastCommitMessageForBranch: suspend (String) -> ParsedCommitMessage? = { null },
        loadWorkingTreeStatus: suspend () -> WorkingTreeStatus? = { WorkingTreeStatus(currentBranch = "feature/y", hasUncommittedChanges = false) },
        confirmExistingCheckRetry: () -> Boolean = { false },
        confirmDiscardDraft: () -> Boolean = { true },
        onCreated: (PullRequestSummary, String?) -> Unit = { _, _ -> },
        onCreateFailed: (CreatePullRequestResult.Failed) -> Unit = {},
        onCancel: () -> Unit = {},
        openReviewerSearch: (ReviewerSearchRequest) -> Unit = {},
        uploadDescriptionImage: suspend (Path) -> CommentImageUploadResult = {
            CommentImageUploadResult.Rejected(reason = CommentImageRejection.NoRepository)
        },
        onEdtDispatcher: (() -> Unit) -> Unit = { it() },
        descriptionGenerator: PullRequestDescriptionGenerator = NoPullRequestDescriptionGenerator,
        descriptionGenerationTimeout: Duration = 120.seconds
    ): NewPullRequestViewModel {
        return NewPullRequestViewModel(
            coroutineScope = scope,
            loadBranches = loadBranches,
            loadReviewerCandidates = loadReviewerCandidates,
            loadDefaultReviewers = loadDefaultReviewers,
            loadCurrentUserUuid = loadCurrentUserUuid,
            findOpenPullRequest = findOpenPullRequest,
            createPullRequest = createPullRequest,
            uploadDescriptionImage = uploadDescriptionImage,
            currentLocalBranch = currentLocalBranch,
            initialSourceBranch = initialSourceBranch,
            initialTitle = initialTitle,
            initialDescription = initialDescription,
            loadLastCommitMessageForBranch = loadLastCommitMessageForBranch,
            openReviewerSearch = openReviewerSearch,
            loadWorkingTreeStatus = loadWorkingTreeStatus,
            confirmExistingCheckRetry = confirmExistingCheckRetry,
            confirmDiscardDraft = confirmDiscardDraft,
            onCreated = onCreated,
            onCreateFailed = onCreateFailed,
            onCancel = onCancel,
            onOpenExistingPullRequest = {},
            onEdtDispatcher = onEdtDispatcher,
            genericFailureMessage = "generic",
            timeoutFailureMessage = "timed out",
            descriptionPlaceholder = "placeholder",
            descriptionSubmitLabel = "submit",
            descriptionSubmitHint = "hint",
            descriptionFailureMessage = "failed",
            avatarCache = avatarCache(),
            popupAvatarCache = avatarCache(),
            existingCheckDebounceMs = 0,
            descriptionCallbackContext = Dispatchers.Unconfined,
            descriptionGenerator = descriptionGenerator,
            descriptionGenerationMessages = NewPullRequestDescriptionGenerationMessages(
                timedOut = { seconds -> "timed out $seconds" },
                failed = { "failed" },
                notLoggedIn = { "not logged in" },
                noChanges = { "no changes" }
            ),
            descriptionGenerationTimeout = descriptionGenerationTimeout
        )
    }

    private suspend fun readyViewModel(
        scope: CoroutineScope,
        generator: PullRequestDescriptionGenerator,
        timeout: Duration = 120.seconds
    ): NewPullRequestViewModel {
        val vm = buildViewModel(scope = scope, descriptionGenerator = generator, descriptionGenerationTimeout = timeout)
        vm.start()
        drain(scope)
        vm.setKiroDescriptionAvailable(true)
        return vm
    }

    @Test
    fun `descriptionComposer - should upload a description image and insert it through the EDT dispatcher`(): Unit =
        runBlocking {
            // GIVEN
            val url = "https://bitbucket.org/ws/my-repo/downloads/diffy-new-abc.png"
            val uploadedFiles = mutableListOf<Path>()
            var edtDispatches = 0
            val vm = buildViewModel(
                scope = this,
                uploadDescriptionImage = { file ->
                    uploadedFiles.add(file)
                    CommentImageUploadResult.Uploaded(markdownUrl = url, altText = "image")
                },
                onEdtDispatcher = { action ->
                    edtDispatches++
                    action()
                }
            )
            val file = Path.of("screenshot.png")

            // WHEN
            vm.descriptionComposer.uploadImage(file = file)

            // THEN
            assertSoftly {
                vm.descriptionComposer.canUploadImage shouldBe true
                uploadedFiles shouldBe listOf(file)
                edtDispatches shouldBe 1
                vm.descriptionComposer.currentDraft() shouldBe "![image]($url)"
            }
        }

    @Test
    fun `start - applies default branches and pre-populates default reviewers excluding the current user`(): Unit =
        runBlocking {
            // GIVEN
            val vm = buildViewModel(scope = this)

            // WHEN
            vm.start()
            drain(this)

            // THEN
            assertSoftly {
                vm.state.value.branchesLoad shouldBe BranchesLoad.Loaded
                vm.state.value.selectedDestination shouldBe "main"
                vm.state.value.selectedSource shouldBe "feature/y"
                vm.state.value.reviewers.map { it.uuid } shouldBe listOf("{reviewer}")
                vm.state.value.reviewersLoad shouldBe ReviewersLoad.Loaded
            }
        }

    @Test
    fun `start - shows the reviewers as loading until the default reviewers resolve`(): Unit =
        runBlocking {
            // GIVEN
            val gate = CompletableDeferred<List<ReviewerCandidate>?>()
            val vm = buildViewModel(
                scope = this,
                initialTitle = "t",
                loadDefaultReviewers = { gate.await() }
            )

            // WHEN
            vm.start()
            repeat(START_SETTLE_YIELDS) { yield() }

            // THEN the rest of the form settles while the default reviewers are held back
            assertSoftly {
                vm.state.value.reviewersLoad shouldBe ReviewersLoad.Loading
                vm.state.value.reviewers shouldBe emptyList()
                NewPullRequestSubmitRules.areCreateButtonsEnabled(vm.state.value) shouldBe false
            }

            gate.complete(defaultReviewers)
            drain(this)

            assertSoftly {
                vm.state.value.reviewersLoad shouldBe ReviewersLoad.Loaded
                vm.state.value.reviewers.map { it.uuid } shouldBe listOf("{reviewer}")
            }
        }

    @Test
    fun `start - shows the default reviewers without waiting for the workspace members`(): Unit =
        runBlocking {
            // GIVEN
            val gate = CompletableDeferred<ReviewerCandidates?>()
            val vm = buildViewModel(
                scope = this,
                loadReviewerCandidates = { gate.await() }
            )

            // WHEN
            vm.start()
            repeat(START_SETTLE_YIELDS) { yield() }

            // THEN the default reviewers arrive independently of the popup candidates
            assertSoftly {
                vm.state.value.reviewersLoad shouldBe ReviewersLoad.Loaded
                vm.state.value.reviewers.map { it.uuid } shouldBe listOf("{reviewer}")
            }

            gate.complete(candidates)
            drain(this)
        }

    @Test
    fun `start - loads the current user and the default reviewers in parallel`(): Unit =
        runBlocking {
            // GIVEN
            val currentUserGate = CompletableDeferred<String?>()
            var defaultsInvoked = false
            val vm = buildViewModel(
                scope = this,
                loadCurrentUserUuid = { currentUserGate.await() },
                loadDefaultReviewers = {
                    defaultsInvoked = true
                    defaultReviewers
                }
            )

            // WHEN
            vm.start()
            repeat(START_SETTLE_YIELDS) { yield() }

            // THEN the defaults started while the current user is still loading
            defaultsInvoked shouldBe true

            currentUserGate.complete("{me}")
            drain(this)
        }

    @Test
    fun `start - marks the default reviewers as failed and keeps the list when they cannot be loaded`(): Unit =
        runBlocking {
            // GIVEN
            val vm = buildViewModel(
                scope = this,
                initialTitle = "a title",
                loadDefaultReviewers = { null }
            )

            // WHEN
            vm.start()
            drain(this)

            // THEN a failed load is visible and does not block creation
            assertSoftly {
                vm.state.value.reviewersLoad shouldBe ReviewersLoad.Failed
                vm.state.value.reviewers shouldBe emptyList()
                NewPullRequestSubmitRules.areCreateButtonsEnabled(vm.state.value) shouldBe true
            }
        }

    @Test
    fun `onRetryDefaultReviewersClicked - reloads the default reviewers after a failure`(): Unit =
        runBlocking {
            // GIVEN
            var calls = 0
            val vm = buildViewModel(
                scope = this,
                loadDefaultReviewers = {
                    calls++
                    if (calls == 1) null else defaultReviewers
                }
            )
            vm.start()
            drain(this)

            // WHEN
            vm.onRetryDefaultReviewersClicked()
            drain(this)

            // THEN
            assertSoftly {
                vm.state.value.reviewersLoad shouldBe ReviewersLoad.Loaded
                vm.state.value.reviewers.map { it.uuid } shouldBe listOf("{reviewer}")
                calls shouldBe 2
            }
        }

    @Test
    fun `start - keeps a reviewer added while the default reviewers were loading`(): Unit =
        runBlocking {
            // GIVEN
            val gate = CompletableDeferred<List<ReviewerCandidate>?>()
            var searchRequest: ReviewerSearchRequest? = null
            val vm = buildViewModel(
                scope = this,
                loadDefaultReviewers = { gate.await() },
                openReviewerSearch = { searchRequest = it }
            )
            vm.start()
            vm.onAddReviewerClicked()

            // WHEN the user adds a reviewer before the defaults arrive
            searchRequest?.onSelected(
                ReviewerCandidate(uuid = "{other}", displayName = "Other", nickname = null, avatarUrl = null)
            )
            gate.complete(defaultReviewers)
            drain(this)

            // THEN the user's reviewer stays first and the missing defaults are appended
            vm.state.value.reviewers.map { it.uuid } shouldBe listOf("{other}", "{reviewer}")
        }

    @Test
    fun `start - does not duplicate a default reviewer the user already added while loading`(): Unit =
        runBlocking {
            // GIVEN
            val gate = CompletableDeferred<List<ReviewerCandidate>?>()
            var searchRequest: ReviewerSearchRequest? = null
            val vm = buildViewModel(
                scope = this,
                loadDefaultReviewers = { gate.await() },
                openReviewerSearch = { searchRequest = it }
            )
            vm.start()
            vm.onAddReviewerClicked()

            // WHEN the user adds a reviewer who is also a default
            searchRequest?.onSelected(defaultReviewers.first { reviewer -> reviewer.uuid == "{reviewer}" })
            gate.complete(defaultReviewers)
            drain(this)

            // THEN
            vm.state.value.reviewers.map { it.uuid } shouldBe listOf("{reviewer}")
        }

    @Test
    fun `onAddReviewerClicked - reuses the prefetched reviewer candidates instead of loading them again`(): Unit =
        runBlocking {
            // GIVEN
            var loadCount = 0
            var searchRequest: ReviewerSearchRequest? = null
            var loaded: ReviewerCandidates? = null
            val vm = buildViewModel(
                scope = this,
                loadReviewerCandidates = {
                    loadCount++
                    candidates
                },
                openReviewerSearch = { searchRequest = it }
            )
            vm.start()
            drain(this)
            vm.onAddReviewerClicked()

            // WHEN
            searchRequest?.loadCandidates { loaded = it }
            drain(this)

            // THEN
            assertSoftly {
                loadCount shouldBe 1
                loaded shouldBe candidates
            }
        }

    @Test
    fun `onAddReviewerClicked - passes the link anchor to the reviewer search request`(): Unit =
        runBlocking {
            // GIVEN
            var searchRequest: ReviewerSearchRequest? = null
            val vm = buildViewModel(
                scope = this,
                openReviewerSearch = { searchRequest = it }
            )
            val anchor = ReviewerSearchAnchor(x = 10, top = 20, bottom = 40)

            // WHEN
            vm.onAddReviewerClicked(anchor = anchor)

            // THEN
            searchRequest?.anchor shouldBe anchor
        }

    @Test
    fun `onAddReviewerClicked - leaves the anchor null without a link position`(): Unit =
        runBlocking {
            // GIVEN
            var searchRequest: ReviewerSearchRequest? = null
            val vm = buildViewModel(
                scope = this,
                openReviewerSearch = { searchRequest = it }
            )

            // WHEN
            vm.onAddReviewerClicked()

            // THEN
            searchRequest?.anchor shouldBe null
        }

    @Test
    fun `start - applies the default reviewers without excluding the author when the current user is unknown`(): Unit =
        runBlocking {
            // GIVEN
            val vm = buildViewModel(
                scope = this,
                loadCurrentUserUuid = { null }
            )

            // WHEN
            vm.start()
            drain(this)

            // THEN
            assertSoftly {
                vm.state.value.reviewersLoad shouldBe ReviewersLoad.Loaded
                vm.state.value.reviewers.map { it.uuid } shouldBe listOf("{me}", "{reviewer}")
            }
        }

    @Test
    fun `start - prefers the branch the form was opened from over the current local branch`(): Unit =
        runBlocking {
            // GIVEN
            val vm = buildViewModel(
                scope = this,
                currentLocalBranch = "feature/y",
                initialSourceBranch = "feature/x"
            )

            // WHEN
            vm.start()
            drain(this)

            // THEN
            vm.state.value.selectedSource shouldBe "feature/x"
        }

    @Test
    fun `onDestinationSelected - reconciles the source when it becomes the destination`(): Unit =
        runBlocking {
            // GIVEN
            val vm = buildViewModel(scope = this)
            vm.start()
            drain(this)

            // WHEN the destination is set to feature/y which is the current source
            val destinationIndex = vm.state.value.destinationOptions.indexOf("feature/y")
            vm.onDestinationSelected(destinationIndex)
            drain(this)

            // THEN the source no longer equals the destination
            assertSoftly {
                vm.state.value.selectedDestination shouldBe "feature/y"
                (vm.state.value.selectedSource != "feature/y") shouldBe true
            }
        }

    @Test
    fun `existing check Found - hides the buttons`(): Unit =
        runBlocking {
            // GIVEN
            val vm = buildViewModel(
                scope = this,
                findOpenPullRequest = { _, _ -> ExistingPullRequestLookupResult.Found(summary(55)) }
            )

            // WHEN
            vm.start()
            drain(this)

            // THEN
            val existing = vm.state.value.existingPullRequest
            existing.shouldBeInstanceOf<ExistingPullRequestCheck.Found>()
            existing.pullRequestId shouldBe 55L
        }

    @Test
    fun `submit draft - sends isDraft true and default closeSourceBranch true and calls onCreated`(): Unit =
        runBlocking {
            // GIVEN
            var createdLocalMain: String? = "unset"
            var createdSummaryId = -1L
            val requests = mutableListOf<NewPullRequest>()
            val vm = buildViewModel(
                scope = this,
                createPullRequest = { request ->
                    requests += request
                    CreatePullRequestResult.Created(summary(77))
                },
                onCreated = { createdSummary, localMain ->
                    createdSummaryId = createdSummary.id
                    createdLocalMain = localMain
                }
            )
            vm.start()
            drain(this)
            vm.onTitleChanged("a title")

            // WHEN
            vm.onCreateDraftClicked()
            drain(this)

            // THEN
            assertSoftly {
                requests.single().isDraft shouldBe true
                requests.single().closeSourceBranch shouldBe true
                createdSummaryId shouldBe 77L
                createdLocalMain shouldBe "main"
            }
        }

    @Test
    fun `submit - re-checks for an existing pull request before creating`(): Unit =
        runBlocking {
            // GIVEN a PR appears on the pre-submit re-check
            var created = false
            val vm = buildViewModel(
                scope = this,
                findOpenPullRequest = { _, _ -> ExistingPullRequestLookupResult.Found(summary(9)) },
                createPullRequest = {
                    created = true
                    CreatePullRequestResult.Created(summary(9))
                }
            )
            vm.start()
            drain(this)
            vm.onTitleChanged("a title")

            // WHEN
            vm.onCreatePullRequestClicked()
            drain(this)

            // THEN the existing-PR state blocks the create
            assertSoftly {
                created shouldBe false
                vm.state.value.existingPullRequest.shouldBeInstanceOf<ExistingPullRequestCheck.Found>()
                vm.state.value.isSubmitting shouldBe false
            }
        }

    @Test
    fun `create Failed - sets the failure message and calls onCreateFailed`(): Unit =
        runBlocking {
            // GIVEN
            var failedCalled = false
            val vm = buildViewModel(
                scope = this,
                createPullRequest = { CreatePullRequestResult.Failed(message = "no changes") },
                onCreateFailed = { failedCalled = true }
            )
            vm.start()
            drain(this)
            vm.onTitleChanged("a title")

            // WHEN
            vm.onCreatePullRequestClicked()
            drain(this)

            // THEN
            assertSoftly {
                failedCalled shouldBe true
                vm.state.value.failureMessage shouldBe "no changes"
                vm.state.value.isSubmitting shouldBe false
            }
        }

    @Test
    fun `create Failed - shows the timeout message when Bitbucket did not answer in time`(): Unit =
        runBlocking {
            // GIVEN
            val vm = buildViewModel(
                scope = this,
                createPullRequest = { CreatePullRequestResult.Failed(isTimeout = true) }
            )
            vm.start()
            drain(this)
            vm.onTitleChanged("a title")

            // WHEN
            vm.onCreatePullRequestClicked()
            drain(this)

            // THEN
            assertSoftly {
                vm.state.value.failureMessage shouldBe "timed out"
                vm.state.value.isSubmitting shouldBe false
            }
        }

    @Test
    fun `failureMessageFor - prefers the Bitbucket message, then the timeout message, then the generic one`(): Unit =
        runBlocking {
            // GIVEN
            val vm = buildViewModel(scope = this)

            // WHEN / THEN
            assertSoftly {
                vm.failureMessageFor(CreatePullRequestResult.Failed(message = "no changes", isTimeout = true)) shouldBe "no changes"
                vm.failureMessageFor(CreatePullRequestResult.Failed(isTimeout = true)) shouldBe "timed out"
                vm.failureMessageFor(CreatePullRequestResult.Failed()) shouldBe "generic"
            }
        }

    @Test
    fun `submit - stops before creating when the working tree is blocked`(): Unit =
        runBlocking {
            // GIVEN uncommitted changes on a feature branch
            var created = false
            val vm = buildViewModel(
                scope = this,
                loadWorkingTreeStatus = { WorkingTreeStatus(currentBranch = "feature/x", hasUncommittedChanges = true) },
                createPullRequest = {
                    created = true
                    CreatePullRequestResult.Created(summary(1))
                }
            )
            vm.start()
            drain(this)
            vm.onTitleChanged("a title")

            // WHEN
            vm.onCreatePullRequestClicked()
            drain(this)

            // THEN
            assertSoftly {
                created shouldBe false
                vm.state.value.workingTree.shouldBeInstanceOf<WorkingTreeCheck.BlockedUncommittedChanges>()
                vm.state.value.isSubmitting shouldBe false
            }
        }

    @Test
    fun `cancel with a draft - calls onCancel only when the user confirms discarding`(): Unit =
        runBlocking {
            // GIVEN a kept draft
            var cancelledKeep = false
            val vmKeep = buildViewModel(scope = this, confirmDiscardDraft = { false }, onCancel = { cancelledKeep = true })
            vmKeep.start()
            drain(this)
            vmKeep.onTitleChanged("a title")

            // WHEN
            vmKeep.onCancelClicked()

            // THEN keeping the draft does not cancel
            cancelledKeep shouldBe false

            // GIVEN a discarded draft
            var cancelledDiscard = false
            val vmDiscard = buildViewModel(scope = this, confirmDiscardDraft = { true }, onCancel = { cancelledDiscard = true })
            vmDiscard.start()
            drain(this)
            vmDiscard.onTitleChanged("a title")

            // WHEN
            vmDiscard.onCancelClicked()

            // THEN discarding cancels
            cancelledDiscard shouldBe true
        }

    @Test
    fun `cancel without a draft - cancels without prompting`(): Unit =
        runBlocking {
            // GIVEN no draft
            var prompted = false
            var cancelled = false
            val vm = buildViewModel(
                scope = this,
                confirmDiscardDraft = {
                    prompted = true
                    false
                },
                onCancel = { cancelled = true }
            )
            vm.start()
            drain(this)

            // WHEN
            vm.onCancelClicked()

            // THEN
            assertSoftly {
                prompted shouldBe false
                cancelled shouldBe true
            }
        }

    @Test
    fun `remove reviewer - updates the list without duplicates`(): Unit =
        runBlocking {
            // GIVEN
            val vm = buildViewModel(scope = this)
            vm.start()
            drain(this)

            // WHEN
            vm.onRemoveReviewerClicked("{reviewer}")

            // THEN
            vm.state.value.reviewers shouldBe emptyList()
        }

    @Test
    fun `initial prefill - seeds the title and description before the form starts`(): Unit =
        runBlocking {
            // GIVEN
            val vm = buildViewModel(scope = this, initialTitle = "Commit subject", initialDescription = "Commit body")

            // THEN
            assertSoftly {
                vm.state.value.title shouldBe "Commit subject"
                vm.descriptionComposer.currentDraft() shouldBe "Commit body"
            }
        }

    @Test
    fun `start - keeps the seeded title and description when the branches load`(): Unit =
        runBlocking {
            // GIVEN
            val vm = buildViewModel(scope = this, initialTitle = "Commit subject", initialDescription = "Commit body")

            // WHEN
            vm.start()
            drain(this)

            // THEN
            assertSoftly {
                vm.state.value.branchesLoad shouldBe BranchesLoad.Loaded
                vm.state.value.title shouldBe "Commit subject"
                vm.descriptionComposer.currentDraft() shouldBe "Commit body"
            }
        }

    @Test
    fun `onSourceSelected - replaces an untouched title and description with the new source's last commit`(): Unit =
        runBlocking {
            // GIVEN a form prefilled from the current checkout
            val vm = buildViewModel(
                scope = this,
                initialTitle = "Open commit",
                initialDescription = "Open body",
                loadLastCommitMessageForBranch = { branchName ->
                    ParsedCommitMessage(title = "Commit of $branchName", description = "Body of $branchName")
                }
            )
            vm.start()
            drain(this)

            // WHEN
            vm.onSourceSelected(vm.state.value.sourceOptions.indexOf("feature/x"))
            drain(this)

            // THEN
            assertSoftly {
                vm.state.value.selectedSource shouldBe "feature/x"
                vm.state.value.title shouldBe "Commit of feature/x"
                vm.descriptionComposer.currentDraft() shouldBe "Body of feature/x"
            }
        }

    @Test
    fun `onSourceSelected - fills an empty untouched description from the new source's commit body`(): Unit =
        runBlocking {
            // GIVEN a form whose checkout commit has no body
            val vm = buildViewModel(
                scope = this,
                loadLastCommitMessageForBranch = { branchName ->
                    ParsedCommitMessage(title = "Commit of $branchName", description = "Body of $branchName")
                }
            )
            vm.start()
            drain(this)

            // WHEN
            vm.onSourceSelected(vm.state.value.sourceOptions.indexOf("feature/x"))
            drain(this)

            // THEN
            vm.descriptionComposer.currentDraft() shouldBe "Body of feature/x"
        }

    @Test
    fun `onSourceSelected - keeps a title and description the user edited`(): Unit =
        runBlocking {
            // GIVEN a prefilled form the user has edited
            val vm = buildViewModel(
                scope = this,
                initialTitle = "Open commit",
                initialDescription = "Open body",
                loadLastCommitMessageForBranch = { ParsedCommitMessage(title = "Other", description = "Other body") }
            )
            vm.start()
            drain(this)
            vm.onTitleChanged("mine")
            vm.descriptionComposer.editorState.setTextAndPlaceCursorAtEnd("my body")

            // WHEN
            vm.onSourceSelected(vm.state.value.sourceOptions.indexOf("feature/x"))
            drain(this)

            // THEN
            assertSoftly {
                vm.state.value.title shouldBe "mine"
                vm.descriptionComposer.currentDraft() shouldBe "my body"
            }
        }

    @Test
    fun `onSourceSelected - keeps the current fields when the new source's commit cannot be read`(): Unit =
        runBlocking {
            // GIVEN a prefilled form and a source whose commit cannot be read
            val vm = buildViewModel(
                scope = this,
                initialTitle = "Open commit",
                initialDescription = "Open body",
                loadLastCommitMessageForBranch = { null }
            )
            vm.start()
            drain(this)

            // WHEN
            vm.onSourceSelected(vm.state.value.sourceOptions.indexOf("feature/x"))
            drain(this)

            // THEN
            assertSoftly {
                vm.state.value.title shouldBe "Open commit"
                vm.descriptionComposer.currentDraft() shouldBe "Open body"
            }
        }

    @Test
    fun `onSourceSelected - ignores a commit read that resolves after the source moved on`(): Unit =
        runBlocking {
            // GIVEN the commit read of feature/x is held back until the test releases it
            val gate = CompletableDeferred<Unit>()
            val vm = buildViewModel(
                scope = this,
                loadLastCommitMessageForBranch = { branchName ->
                    if (branchName == "feature/x") {
                        gate.await()
                    }
                    ParsedCommitMessage(title = "Commit of $branchName", description = "")
                }
            )
            vm.start()
            drain(this)

            // WHEN feature/x is selected, then feature/y before the feature/x read resolves
            vm.onSourceSelected(vm.state.value.sourceOptions.indexOf("feature/x"))
            vm.onSourceSelected(vm.state.value.sourceOptions.indexOf("feature/y"))
            repeat(STALE_READ_YIELDS) { yield() }
            gate.complete(Unit)
            drain(this)

            // THEN the late feature/x result does not replace the feature/y prefill
            assertSoftly {
                vm.state.value.selectedSource shouldBe "feature/y"
                vm.state.value.title shouldBe "Commit of feature/y"
            }
        }

    @Test
    fun `onGenerateDescriptionClicked - replaces the draft with the generated description`(): Unit =
        runBlocking {
            // GIVEN
            val requests = mutableListOf<PullRequestDescriptionRequest>()
            val vm = readyViewModel(
                scope = this,
                generator = { request ->
                    requests.add(request)
                    PullRequestDescriptionGeneration.Generated(description = "Generated body")
                }
            )
            vm.descriptionComposer.replaceDraft("old")

            // WHEN
            vm.onGenerateDescriptionClicked()
            drain(this)

            // THEN
            assertSoftly {
                vm.descriptionComposer.currentDraft() shouldBe "Generated body"
                vm.state.value.descriptionGenerating shouldBe false
                vm.state.value.descriptionGenerationError shouldBe null
                requests.single().sourceBranch shouldBe "feature/y"
                requests.single().destinationBranch shouldBe "main"
            }
        }

    @Test
    fun `onGenerateDescriptionClicked - a second click stops the request and ignores its late result`(): Unit =
        runBlocking {
            // GIVEN
            val gate = CompletableDeferred<Unit>()
            val vm = readyViewModel(
                scope = this,
                generator = {
                    gate.await()
                    PullRequestDescriptionGeneration.Generated(description = "late")
                }
            )
            vm.onGenerateDescriptionClicked()
            val generatingAfterFirstClick = vm.state.value.descriptionGenerating

            // WHEN
            vm.onGenerateDescriptionClicked()
            gate.complete(Unit)
            drain(this)

            // THEN
            assertSoftly {
                generatingAfterFirstClick shouldBe true
                vm.state.value.descriptionGenerating shouldBe false
                vm.descriptionComposer.currentDraft() shouldBe ""
            }
        }

    @Test
    fun `onSourceSelected - stops a running description request`(): Unit =
        runBlocking {
            // GIVEN
            val gate = CompletableDeferred<Unit>()
            val vm = readyViewModel(
                scope = this,
                generator = {
                    gate.await()
                    PullRequestDescriptionGeneration.Generated(description = "late")
                }
            )
            vm.onGenerateDescriptionClicked()

            // WHEN
            vm.onSourceSelected(vm.state.value.sourceOptions.indexOf("feature/x"))
            gate.complete(Unit)
            drain(this)

            // THEN
            assertSoftly {
                vm.state.value.descriptionGenerating shouldBe false
                vm.descriptionComposer.currentDraft() shouldBe ""
            }
        }

    @Test
    fun `onGenerateDescriptionClicked - shows the timed out message`(): Unit =
        runBlocking {
            // GIVEN
            val vm = readyViewModel(
                scope = this,
                generator = {
                    CompletableDeferred<Unit>().await()
                    PullRequestDescriptionGeneration.Failed
                },
                timeout = 50.milliseconds
            )

            // WHEN
            vm.onGenerateDescriptionClicked()
            drain(this)

            // THEN
            assertSoftly {
                vm.state.value.descriptionGenerating shouldBe false
                vm.state.value.descriptionGenerationError shouldBe "timed out 0"
            }
        }

    @Test
    fun `onGenerateDescriptionClicked - shows a message for each failed outcome`(): Unit =
        runBlocking {
            // GIVEN
            val outcomes = listOf(
                PullRequestDescriptionGeneration.NotLoggedIn to "not logged in",
                PullRequestDescriptionGeneration.NoChanges to "no changes",
                PullRequestDescriptionGeneration.Failed to "failed"
            )
            outcomes.forEach { (outcome, message) ->
                val vm = readyViewModel(scope = this, generator = { outcome })

                // WHEN
                vm.onGenerateDescriptionClicked()
                drain(this)

                // THEN
                vm.state.value.descriptionGenerationError shouldBe message
            }
        }

    @Test
    fun `onGenerateDescriptionClicked - does nothing when Kiro is unavailable or the branches are not loaded`(): Unit =
        runBlocking {
            // GIVEN
            var calls = 0
            val generator = PullRequestDescriptionGenerator {
                calls++
                PullRequestDescriptionGeneration.Failed
            }
            val unavailable = buildViewModel(scope = this, descriptionGenerator = generator)
            unavailable.start()
            drain(this)
            val notLoaded = buildViewModel(scope = this, loadBranches = { null }, descriptionGenerator = generator)
            notLoaded.setKiroDescriptionAvailable(true)
            notLoaded.start()
            drain(this)

            // WHEN
            unavailable.onGenerateDescriptionClicked()
            notLoaded.onGenerateDescriptionClicked()
            drain(this)

            // THEN
            calls shouldBe 0
        }

    @Test
    fun `setKiroDescriptionAvailable - false stops a running request`(): Unit =
        runBlocking {
            // GIVEN
            val gate = CompletableDeferred<Unit>()
            val vm = readyViewModel(
                scope = this,
                generator = {
                    gate.await()
                    PullRequestDescriptionGeneration.Generated(description = "late")
                }
            )
            vm.onGenerateDescriptionClicked()

            // WHEN
            vm.setKiroDescriptionAvailable(false)
            gate.complete(Unit)
            drain(this)

            // THEN
            assertSoftly {
                vm.state.value.kiroDescriptionAvailable shouldBe false
                vm.state.value.descriptionGenerating shouldBe false
                vm.descriptionComposer.currentDraft() shouldBe ""
            }
        }

    @Test
    fun `onCreatePullRequestClicked - stops a running description request`(): Unit =
        runBlocking {
            // GIVEN
            val gate = CompletableDeferred<Unit>()
            val vm = readyViewModel(
                scope = this,
                generator = {
                    gate.await()
                    PullRequestDescriptionGeneration.Generated(description = "late")
                }
            )
            vm.onTitleChanged("Title")
            drain(this)
            vm.onGenerateDescriptionClicked()

            // WHEN
            vm.onCreatePullRequestClicked()
            gate.complete(Unit)
            drain(this)

            // THEN
            assertSoftly {
                vm.state.value.descriptionGenerating shouldBe false
                vm.descriptionComposer.currentDraft() shouldBe ""
            }
        }

    private companion object {
        const val STALE_READ_YIELDS = 5
        const val START_SETTLE_YIELDS = 10
    }
}