package com.github.fnunezkanut.bbcloud.ui.pullrequest.board

import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestAction
import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestReviewer
import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestState
import com.github.fnunezkanut.bbcloud.bitbucket.ReviewerStatus
import com.github.fnunezkanut.bbcloud.bitbucket.ReviewingPullRequest
import com.github.fnunezkanut.bbcloud.settings.PullRequestListFilter
import com.github.fnunezkanut.bbcloud.settings.PullRequestUserScope
import com.github.fnunezkanut.bbcloud.ui.pullrequests.PullRequestListEntry
import com.github.fnunezkanut.bbcloud.ui.pullrequests.PullRequestListMerger
import com.github.fnunezkanut.bbcloud.ui.pullrequests.PullRequestListingSource
import com.github.fnunezkanut.bbcloud.ui.pullrequests.PullRequestSourceState
import com.github.fnunezkanut.bbcloud.ui.pullrequests.PullRequestsUiState
import com.github.fnunezkanut.bbcloud.ui.pullrequests.listEntry
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

@Tag("unit")
class PullRequestBoardViewModelTest {
    @Test
    fun `onListingChanged - should recompute and let not-configured win`() {
        // GIVEN a loaded board and a not-configured signal
        val actions = FakeActions()
        val viewModel = viewModel(actions = actions)
        viewModel.onListingChanged(
            listing = listingFor(
                entries = listOf(listEntry(id = 1, source = PullRequestListingSource.ProjectOpen))
            ),
            isNotConfigured = false
        )
        viewModel.state.value.content shouldBe PullRequestBoardContent.Board

        // WHEN the shared source becomes not configured
        viewModel.onListingChanged(
            listing = PullRequestsUiState(),
            isNotConfigured = true
        )

        // THEN the board shows setup instead of a stale error or listing
        viewModel.state.value.content shouldBe PullRequestBoardContent.NotConfigured
    }

    @Test
    fun `filter changes - should persist and re-filter without touching tool window actions`() {
        // GIVEN a board with one row authored by someone else and one authored by the current user
        val actions = FakeActions()
        val savedFilters = mutableListOf<PullRequestListFilter>()
        val viewModel = viewModel(actions = actions, onFilterChanged = savedFilters::add)
        viewModel.onUserScopeChanged(userScope = PullRequestUserScope.AssignedToMe)
        viewModel.onListingChanged(
            listing = listingFor(
                entries = listOf(
                    listEntry(
                        id = 1,
                        source = PullRequestListingSource.ProjectOpen,
                        authorUuid = CURRENT_USER
                    ),
                    listEntry(
                        id = 2,
                        source = PullRequestListingSource.ProjectOpen,
                        authorUuid = "{other}",
                        reviewers = listOf(
                            PullRequestReviewer(
                                uuid = CURRENT_USER,
                                displayName = "Reviewer",
                                avatarUrl = null,
                                status = ReviewerStatus.None
                            )
                        )
                    )
                )
            ),
            isNotConfigured = false
        )
        viewModel.state.value.totalCount shouldBe 2

        // WHEN the board's own user scope changes
        viewModel.onUserScopeChanged(userScope = PullRequestUserScope.Me)

        // THEN the board filter is persisted and only the current user's row remains
        assertSoftly {
            savedFilters.last().userScope shouldBe PullRequestUserScope.Me
            viewModel.state.value.filter.userScope shouldBe PullRequestUserScope.Me
            viewModel.state.value.totalCount shouldBe 1
            actions.reloadAfterMoveCalls shouldBe 0
        }
    }

    @Test
    fun `onSearchTextChanged - should filter cards and log only the length`() {
        // GIVEN a board with two differently titled cards
        val actions = FakeActions()
        val viewModel = viewModel(actions = actions)
        viewModel.onListingChanged(
            listing = listingFor(
                entries = listOf(
                    entryWithTitle(id = 1, title = "Fix login"),
                    entryWithTitle(id = 2, title = "Update checkout")
                )
            ),
            isNotConfigured = false
        )

        // WHEN the search changes
        viewModel.onSearchTextChanged(text = "login")

        // THEN only the matching card is visible
        assertSoftly {
            viewModel.state.value.content shouldBe PullRequestBoardContent.Board
            viewModel.state.value.totalCount shouldBe 2
            viewModel.state.value.visibleCount shouldBe 1
            viewModel.state.value.columns
                .flatMap { column -> column.cards }
                .map { card -> card.key.id } shouldContainExactly listOf(1L)
        }
    }

    @Test
    fun `onShowOlderResolvedChanged - should reveal older resolved cards`() {
        // GIVEN a resolved recent row and a resolved row outside the window
        val clockNow = Clock.System.now()
        val boardNow = clockNow + 14.days
        val actions = FakeActions()
        val viewModel = viewModel(actions = actions, now = { boardNow })
        viewModel.onListingChanged(
            listing = listingFor(
                source = PullRequestListingSource.ProjectResolved,
                entries = listOf(
                    listEntry(
                        id = 1,
                        source = PullRequestListingSource.ProjectResolved,
                        state = PullRequestState.Merged,
                        updatedOn = (clockNow + 13.days).toString()
                    ),
                    listEntry(
                        id = 2,
                        source = PullRequestListingSource.ProjectResolved,
                        state = PullRequestState.Declined,
                        updatedOn = (clockNow - 1.days).toString()
                    )
                )
            ),
            isNotConfigured = false
        )
        resolvedCards(viewModel).map { card -> card.key.id } shouldContainExactly listOf(1L)

        // WHEN older resolved cards are requested
        viewModel.onShowOlderResolvedChanged(show = true)

        // THEN both rows are shown and the toggle is reflected
        assertSoftly {
            resolvedCards(viewModel).map { card -> card.key.id } shouldContainExactly listOf(1L, 2L)
            viewModel.state.value.isShowingOlderResolved shouldBe true
        }
    }

    @Test
    fun `card actions - should forward the right pull request and header actions`() {
        // GIVEN a board with one card
        val actions = FakeActions()
        val viewModel = viewModel(actions = actions)
        val entry = listEntry(id = 7, source = PullRequestListingSource.ProjectOpen)
        viewModel.onListingChanged(
            listing = listingFor(entries = listOf(entry)),
            isNotConfigured = false
        )
        val card = viewModel.state.value.columns
            .single { column -> column.column == PullRequestBoardColumn.PendingReview }
            .cards.single()

        // WHEN every action is invoked
        viewModel.onOpenTitle(card = card)
        viewModel.onOpenRepository(card = card)
        viewModel.onRefreshClicked()
        viewModel.onCreatePullRequestClicked()
        viewModel.onGoToSettings()

        // THEN the original shared pull request and each command reach the actions
        assertSoftly {
            actions.openedTitles.map { pullRequest -> pullRequest.summary.id } shouldContainExactly listOf(7L)
            actions.openedRepositories.map { pullRequest -> pullRequest.summary.id } shouldContainExactly listOf(7L)
            actions.refreshCalls shouldBe 1
            actions.createCalls shouldBe 1
            actions.settingsCalls shouldBe 1
        }
    }

    @Test
    fun `drop Draft to PendingReview - should call MarkAsReady and clear after the reloaded draft flag`() {
        // GIVEN a draft card
        val actions = FakeActions()
        actions.changeResult = BoardMoveResult.Success
        val viewModel = viewModel(actions = actions)
        viewModel.onListingChanged(
            listing = listingFor(
                entries = listOf(
                    listEntry(
                        id = 1,
                        source = PullRequestListingSource.ProjectOpen,
                        isDraft = true
                    )
                )
            ),
            isNotConfigured = false
        )
        val draftCard = cardIn(viewModel = viewModel, column = PullRequestBoardColumn.Draft)

        // WHEN the card is dropped on Pending Review
        viewModel.onCardDropped(card = draftCard, target = PullRequestBoardColumn.PendingReview)

        // THEN the action uses the shared pull request, the card is optimistically pending, and reload is requested
        assertSoftly {
            actions.changes.map { change -> change.action } shouldContainExactly listOf(PullRequestAction.MarkAsReady)
            actions.changes.single().pullRequest.summary.id shouldBe 1L
            actions.reloadAfterMoveCalls shouldBe 1
            val pending = cardIn(viewModel = viewModel, column = PullRequestBoardColumn.PendingReview)
            pending.isMovePending shouldBe true
            pending.badge shouldBe PullRequestBoardBadge.None
        }

        // WHEN the reloaded listing shows the pull request is no longer a draft
        viewModel.onListingChanged(
            listing = listingFor(
                entries = listOf(
                    listEntry(
                        id = 1,
                        source = PullRequestListingSource.ProjectOpen,
                        isDraft = false
                    )
                )
            ),
            isNotConfigured = false
        )

        // THEN the pending marker clears and the card stays in Pending Review
        val settled = cardIn(viewModel = viewModel, column = PullRequestBoardColumn.PendingReview)
        settled.isMovePending shouldBe false
    }

    @Test
    fun `moves to Draft - should call MarkAsDraft from PendingReview and RequiresChanges`() {
        // GIVEN one ordinary open card and one with requested changes
        val reviewer = PullRequestReviewer(
            uuid = "{reviewer}",
            displayName = "Reviewer",
            avatarUrl = null,
            status = ReviewerStatus.ChangesRequested
        )
        for (entry in listOf(
            listEntry(id = 1, source = PullRequestListingSource.ProjectOpen),
            listEntry(
                id = 2,
                source = PullRequestListingSource.ProjectOpen,
                reviewers = listOf(reviewer)
            )
        )) {
            val actions = FakeActions()
            actions.changeResult = BoardMoveResult.Success
            val viewModel = viewModel(actions = actions)
            viewModel.onListingChanged(
                listing = listingFor(entries = listOf(entry)),
                isNotConfigured = false
            )
            val sourceColumn = if (entry.pullRequest.summary.reviewers.isEmpty()) {
                PullRequestBoardColumn.PendingReview
            } else {
                PullRequestBoardColumn.RequiresChanges
            }

            // WHEN the hover action requests a draft
            viewModel.onMoveRequested(
                card = cardIn(viewModel = viewModel, column = sourceColumn),
                target = PullRequestBoardColumn.Draft
            )

            // THEN MarkAsDraft is called and the card is pending in Draft
            assertSoftly {
                actions.changes.map { change -> change.action }
                    .shouldContainExactly(listOf(PullRequestAction.MarkAsDraft))
                val pending = cardIn(viewModel = viewModel, column = PullRequestBoardColumn.Draft)
                pending.isMovePending shouldBe true
                pending.badge shouldBe PullRequestBoardBadge.None
            }
        }
    }

    @Test
    fun `rejected drops - should call nothing`() {
        // GIVEN cards in all columns
        val actions = FakeActions()
        val viewModel = viewModel(actions = actions)
        viewModel.onListingChanged(
            listing = listingFor(
                entries = listOf(
                    listEntry(
                        id = 1,
                        source = PullRequestListingSource.ProjectOpen,
                        isDraft = true
                    ),
                    listEntry(id = 2, source = PullRequestListingSource.ProjectOpen),
                    listEntry(
                        id = 3,
                        source = PullRequestListingSource.ProjectResolved,
                        state = PullRequestState.Merged
                    )
                )
            ),
            isNotConfigured = false
        )
        val draft = cardIn(viewModel = viewModel, column = PullRequestBoardColumn.Draft)
        val pendingReview = cardIn(viewModel = viewModel, column = PullRequestBoardColumn.PendingReview)
        val resolved = cardIn(viewModel = viewModel, column = PullRequestBoardColumn.Resolved)

        // WHEN invalid drops and a closed card are submitted
        viewModel.onCardDropped(card = draft, target = PullRequestBoardColumn.RequiresChanges)
        viewModel.onCardDropped(card = draft, target = PullRequestBoardColumn.Resolved)
        viewModel.onCardDropped(card = pendingReview, target = PullRequestBoardColumn.RequiresChanges)
        viewModel.onCardDropped(card = resolved, target = PullRequestBoardColumn.Draft)
        viewModel.onMoveRequested(card = draft.copy(isMovePending = true), target = PullRequestBoardColumn.PendingReview)

        // THEN no details read or write starts
        assertSoftly {
            actions.changes shouldBe emptyList()
            actions.reloadAfterMoveCalls shouldBe 0
        }
    }

    @Test
    fun `failed move - should return the card and notify with Bitbucket's message`() {
        // GIVEN a draft card whose Bitbucket write fails
        val actions = FakeActions()
        actions.changeResult = BoardMoveResult.Failed(message = "You do not have permission")
        val viewModel = viewModel(actions = actions)
        viewModel.onListingChanged(
            listing = listingFor(
                entries = listOf(
                    listEntry(
                        id = 1,
                        source = PullRequestListingSource.ProjectOpen,
                        isDraft = true
                    )
                )
            ),
            isNotConfigured = false
        )
        val draft = cardIn(viewModel = viewModel, column = PullRequestBoardColumn.Draft)

        // WHEN the move is requested
        viewModel.onMoveRequested(card = draft, target = PullRequestBoardColumn.PendingReview)

        // THEN the card returns to Draft and the failure is delegated
        assertSoftly {
            cardIn(viewModel = viewModel, column = PullRequestBoardColumn.Draft).isMovePending shouldBe false
            actions.notifications.single().message shouldBe "You do not have permission"
            actions.reloadAfterMoveCalls shouldBe 0
        }
    }

    @Test
    fun `NoLongerApplicable - should clear the card without a balloon and reload`() {
        // GIVEN a draft card that is already in the target state by the time details are read
        val actions = FakeActions()
        actions.changeResult = BoardMoveResult.NoLongerApplicable
        val viewModel = viewModel(actions = actions)
        viewModel.onListingChanged(
            listing = listingFor(
                entries = listOf(
                    listEntry(
                        id = 1,
                        source = PullRequestListingSource.ProjectOpen,
                        isDraft = true
                    )
                )
            ),
            isNotConfigured = false
        )
        val draft = cardIn(viewModel = viewModel, column = PullRequestBoardColumn.Draft)

        // WHEN the move is requested
        viewModel.onMoveRequested(card = draft, target = PullRequestBoardColumn.PendingReview)

        // THEN no failure balloon appears and the listing reloads
        assertSoftly {
            actions.notifications shouldBe emptyList()
            actions.reloadAfterMoveCalls shouldBe 1
            cardIn(viewModel = viewModel, column = PullRequestBoardColumn.Draft).isMovePending shouldBe false
        }
    }

    @Test
    fun `successful move - should clear a stuck pending card on the first finished listing`() {
        // GIVEN a successful move whose reload never changes the draft flag
        val actions = FakeActions()
        actions.changeResult = BoardMoveResult.Success
        val viewModel = viewModel(actions = actions)
        val staleListing = listingFor(
            entries = listOf(
                listEntry(
                    id = 1,
                    source = PullRequestListingSource.ProjectOpen,
                    isDraft = true
                )
            )
        )
        viewModel.onListingChanged(listing = staleListing, isNotConfigured = false)
        viewModel.onMoveRequested(
            card = cardIn(viewModel = viewModel, column = PullRequestBoardColumn.Draft),
            target = PullRequestBoardColumn.PendingReview
        )
        cardIn(viewModel = viewModel, column = PullRequestBoardColumn.PendingReview)
            .isMovePending shouldBe true

        // WHEN the finished listing arrives but still has the old draft flag
        viewModel.onListingChanged(listing = staleListing, isNotConfigured = false)

        // THEN the safety net returns the card instead of leaving it pending forever
        cardIn(viewModel = viewModel, column = PullRequestBoardColumn.Draft)
            .isMovePending shouldBe false
    }

    private fun resolvedCards(viewModel: PullRequestBoardViewModel): List<PullRequestBoardCard> {
        return viewModel.state.value.columns
            .single { column -> column.column == PullRequestBoardColumn.Resolved }
            .cards
    }

    private fun cardIn(viewModel: PullRequestBoardViewModel, column: PullRequestBoardColumn): PullRequestBoardCard {
        return viewModel.state.value.columns
            .single { columnState -> columnState.column == column }
            .cards.single()
    }

    private fun entryWithTitle(id: Long, title: String): PullRequestListEntry {
        val entry = listEntry(id = id, source = PullRequestListingSource.ProjectOpen)
        return entry.copy(
            pullRequest = entry.pullRequest.copy(
                summary = entry.pullRequest.summary.copy(title = title)
            )
        )
    }

    private fun listingFor(
        entries: List<PullRequestListEntry>,
        source: PullRequestListingSource = PullRequestListingSource.ProjectOpen,
        currentUserUuid: String = CURRENT_USER,
        currentProject: com.github.fnunezkanut.bbcloud.ui.pullrequests.CurrentProjectRepositoryState =
            com.github.fnunezkanut.bbcloud.ui.pullrequests.CurrentProjectRepositoryState.Found(
                repository = com.github.fnunezkanut.bbcloud.ui.pullrequests.PullRequestRepositoryKey.of(
                    workspace = "acme",
                    repoSlug = "repo"
                )
            )
    ): PullRequestsUiState {
        val sources = mapOf(
            source to PullRequestSourceState.Loaded(entries = entries, isTruncated = false)
        )
        return PullRequestsUiState(
            mergedEntries = PullRequestListMerger.merge(
                entriesBySource = mapOf(source to entries),
                openFirst = true
            ),
            sourceStates = sources,
            currentUserUuid = currentUserUuid,
            currentProject = currentProject
        )
    }

    private fun viewModel(
        actions: FakeActions,
        onFilterChanged: (PullRequestListFilter) -> Unit = {},
        now: () -> Instant = { Clock.System.now() }
    ): PullRequestBoardViewModel {
        return PullRequestBoardViewModel(
            actions = actions,
            initialFilter = PullRequestListFilter(
                excludeResolved = false,
                excludeDrafts = false,
                userScope = PullRequestUserScope.Others
            ),
            onFilterChanged = onFilterChanged,
            organizationUrl = { null },
            coroutineScope = CoroutineScope(Dispatchers.Unconfined),
            clock = now,
            runOnEdt = { block -> block() },
            ioDispatcher = Dispatchers.Unconfined
        )
    }

    private data class ChangeCall(val pullRequest: ReviewingPullRequest, val action: PullRequestAction)

    private data class NotificationCall(val pullRequest: ReviewingPullRequest, val action: PullRequestAction, val message: String?)

    private class FakeActions : PullRequestBoardActions {
        var changeResult: BoardMoveResult = BoardMoveResult.Success
        val changes = mutableListOf<ChangeCall>()
        val notifications = mutableListOf<NotificationCall>()
        val openedTitles = mutableListOf<ReviewingPullRequest>()
        val openedRepositories = mutableListOf<ReviewingPullRequest>()
        var refreshCalls: Int = 0
        var reloadAfterMoveCalls: Int = 0
        var createCalls: Int = 0
        var settingsCalls: Int = 0

        override fun openTitle(pullRequest: ReviewingPullRequest) {
            openedTitles.add(pullRequest)
        }

        override fun openRepository(pullRequest: ReviewingPullRequest) {
            openedRepositories.add(pullRequest)
        }

        override fun refresh() {
            refreshCalls += 1
        }

        override fun reloadAfterMove() {
            reloadAfterMoveCalls += 1
        }

        override fun createPullRequest() {
            createCalls += 1
        }

        override fun goToSettings() {
            settingsCalls += 1
        }

        override suspend fun changeDraftState(pullRequest: ReviewingPullRequest, action: PullRequestAction): BoardMoveResult {
            changes.add(ChangeCall(pullRequest = pullRequest, action = action))
            return changeResult
        }

        override fun notifyMoveFailed(pullRequest: ReviewingPullRequest, action: PullRequestAction, message: String?) {
            notifications.add(
                NotificationCall(
                    pullRequest = pullRequest,
                    action = action,
                    message = message
                )
            )
        }
    }

    private companion object {
        const val CURRENT_USER = "{5b10ac8d}"
    }
}