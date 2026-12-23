package com.github.fnunezkanut.bbcloud.ui.pullrequest.board

import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestState
import com.github.fnunezkanut.bbcloud.settings.PullRequestListFilter
import com.github.fnunezkanut.bbcloud.settings.PullRequestProjectScope
import com.github.fnunezkanut.bbcloud.settings.PullRequestUserScope
import com.github.fnunezkanut.bbcloud.ui.pullrequests.CurrentProjectRepositoryState
import com.github.fnunezkanut.bbcloud.ui.pullrequests.PullRequestListEntry
import com.github.fnunezkanut.bbcloud.ui.pullrequests.PullRequestListKey
import com.github.fnunezkanut.bbcloud.ui.pullrequests.PullRequestListMerger
import com.github.fnunezkanut.bbcloud.ui.pullrequests.PullRequestListingSource
import com.github.fnunezkanut.bbcloud.ui.pullrequests.PullRequestSourceState
import com.github.fnunezkanut.bbcloud.ui.pullrequests.PullRequestsUiState
import com.github.fnunezkanut.bbcloud.ui.pullrequests.listEntry
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

@Tag("unit")
class PullRequestBoardUiStateTest {
    @Test
    fun `buildPullRequestBoard - should map every shared listing card`() {
        // GIVEN a listing in each possible shared card state
        val entry = listEntry(
            id = 1,
            source = PullRequestListingSource.ProjectOpen,
            authorUuid = "{other}"
        )
        val cases = mapOf(
            PullRequestBoardContent.Hidden to listingFor(sources = emptyMap()),
            PullRequestBoardContent.Loading to listingFor(
                sources = mapOf(PullRequestListingSource.ProjectOpen to PullRequestSourceState.Loading)
            ),
            PullRequestBoardContent.Board to listingFor(
                sources = mapOf(
                    PullRequestListingSource.ProjectOpen to loaded(entries = listOf(entry))
                )
            ),
            PullRequestBoardContent.Empty to listingFor(
                sources = mapOf(
                    PullRequestListingSource.ProjectOpen to loaded(entries = emptyList())
                )
            ),
            PullRequestBoardContent.FilteredEmpty to listingFor(
                sources = mapOf(
                    PullRequestListingSource.ProjectOpen to loaded(
                        entries = listOf(
                            listEntry(
                                id = 2,
                                source = PullRequestListingSource.ProjectOpen,
                                approverUuids = setOf(CURRENT_USER)
                            )
                        )
                    )
                ),
                filter = baseFilter().copy(excludeApprovedByMe = true)
            ),
            PullRequestBoardContent.CurrentProjectUnavailable to listingFor(
                sources = mapOf(
                    PullRequestListingSource.ProjectOpen to loaded(entries = listOf(entry))
                ),
                currentProject = CurrentProjectRepositoryState.Unavailable,
                filter = baseFilter().copy(projectScope = PullRequestProjectScope.CurrentProject)
            ),
            PullRequestBoardContent.Error to listingFor(
                sources = mapOf(PullRequestListingSource.ProjectOpen to PullRequestSourceState.Failed)
            )
        )

        // WHEN each listing is built with its paired filter
        val results = cases.mapValues { (content, listing) ->
            buildPullRequestBoard(
                listing = listing,
                isNotConfigured = false,
                filter = when (content) {
                    PullRequestBoardContent.FilteredEmpty -> {
                        baseFilter().copy(excludeApprovedByMe = true)
                    }
                    PullRequestBoardContent.CurrentProjectUnavailable -> {
                        baseFilter().copy(
                            projectScope = PullRequestProjectScope.CurrentProject
                        )
                    }
                    else -> {
                        baseFilter()
                    }
                },
                searchText = "",
                isShowingOlderResolved = false,
                pendingMoves = emptyMap(),
                organizationUrl = null,
                now = NOW
            ).content
        }

        // THEN every shared card has its board counterpart
        results shouldBe cases.keys.associateWith { it }
    }

    @Test
    fun `buildPullRequestBoard - should give NotConfigured precedence`() {
        // GIVEN a listing that would otherwise show an error
        val listing = listingFor(
            sources = mapOf(PullRequestListingSource.ProjectOpen to PullRequestSourceState.Failed)
        )

        // WHEN the plugin is not configured
        val state = buildPullRequestBoard(
            listing = listing,
            isNotConfigured = true,
            filter = baseFilter(),
            searchText = "",
            isShowingOlderResolved = false,
            pendingMoves = emptyMap(),
            organizationUrl = null,
            now = NOW
        )

        // THEN the board asks for setup first
        state.content shouldBe PullRequestBoardContent.NotConfigured
    }

    @Test
    fun `buildPullRequestBoard - should apply board filters while always keeping drafts and resolved rows`() {
        // GIVEN a current-project draft, a current-project pull request approved by me, and another project's resolved row
        val draft = listEntry(
            id = 1,
            source = PullRequestListingSource.ProjectOpen,
            repoSlug = "current",
            isDraft = true,
            authorUuid = "{other}"
        )
        val approved = listEntry(
            id = 2,
            source = PullRequestListingSource.ProjectOpen,
            repoSlug = "current",
            authorUuid = "{other}",
            approverUuids = setOf(CURRENT_USER)
        )
        val resolved = listEntry(
            id = 3,
            source = PullRequestListingSource.ProjectResolved,
            repoSlug = "other",
            state = PullRequestState.Merged,
            authorUuid = "{other}"
        )
        val listing = listingFor(
            sources = mapOf(
                PullRequestListingSource.ProjectOpen to loaded(entries = listOf(draft, approved)),
                PullRequestListingSource.ProjectResolved to loaded(entries = listOf(resolved))
            ),
            currentProject = CurrentProjectRepositoryState.Found(
                repository = com.github.fnunezkanut.bbcloud.ui.pullrequests.PullRequestRepositoryKey.of(
                    workspace = "acme",
                    repoSlug = "current"
                )
            )
        )
        val allFilter = baseFilter()

        // WHEN the board keeps its draft and resolved rows
        val all = buildPullRequestBoard(
            listing = listing,
            isNotConfigured = false,
            filter = allFilter,
            searchText = "",
            isShowingOlderResolved = false,
            pendingMoves = emptyMap(),
            organizationUrl = null,
            now = Clock.System.now()
        )

        // THEN all three remain visible
        all.columns.flatMap { column -> column.cards.map { card -> card.key.id } }
            .sorted() shouldContainExactly listOf(1L, 2L, 3L)

        // WHEN the board excludes my approvals and restricts to the current project
        val narrowed = buildPullRequestBoard(
            listing = listing,
            isNotConfigured = false,
            filter = allFilter.copy(
                excludeApprovedByMe = true,
                projectScope = PullRequestProjectScope.CurrentProject
            ),
            searchText = "",
            isShowingOlderResolved = false,
            pendingMoves = emptyMap(),
            organizationUrl = null,
            now = Clock.System.now()
        )

        // THEN only the current project's draft remains
        narrowed.columns.flatMap { column -> column.cards.map { card -> card.key.id } }
            .shouldContainExactly(listOf(1L))
    }

    @Test
    fun `buildPullRequestBoard - should behave as AnyProject while the current project is pending`() {
        // GIVEN rows in two repositories and a saved current-project scope
        val listing = listingFor(
            sources = mapOf(
                PullRequestListingSource.ProjectOpen to loaded(
                    entries = listOf(
                        listEntry(id = 1, source = PullRequestListingSource.ProjectOpen, repoSlug = "one"),
                        listEntry(id = 2, source = PullRequestListingSource.ProjectOpen, repoSlug = "two")
                    )
                )
            ),
            currentProject = CurrentProjectRepositoryState.Pending
        )

        // WHEN the board is built
        val state = buildPullRequestBoard(
            listing = listing,
            isNotConfigured = false,
            filter = baseFilter().copy(projectScope = PullRequestProjectScope.CurrentProject),
            searchText = "",
            isShowingOlderResolved = false,
            pendingMoves = emptyMap(),
            organizationUrl = null,
            now = Clock.System.now()
        )

        // THEN both rows remain and the project scope is not offered yet
        assertSoftly {
            state.columns.flatMap { column -> column.cards }.size shouldBe 2
            state.isProjectScopeOffered shouldBe false
        }
    }

    @Test
    fun `buildPullRequestBoard - should derive SearchEmpty and keep total and visible counts distinct`() {
        // GIVEN two cards that both pass the board filter
        val listing = listingFor(
            sources = mapOf(
                PullRequestListingSource.ProjectOpen to loaded(
                    entries = listOf(
                        listEntry(id = 1, source = PullRequestListingSource.ProjectOpen),
                        listEntry(id = 2, source = PullRequestListingSource.ProjectOpen)
                    )
                )
            )
        )

        // WHEN the search matches nothing
        val state = buildPullRequestBoard(
            listing = listing,
            isNotConfigured = false,
            filter = baseFilter(),
            searchText = "no match",
            isShowingOlderResolved = false,
            pendingMoves = emptyMap(),
            organizationUrl = null,
            now = Clock.System.now()
        )

        // THEN the board shows the search-specific empty card
        assertSoftly {
            state.content shouldBe PullRequestBoardContent.SearchEmpty
            state.totalCount shouldBe 2
            state.visibleCount shouldBe 0
        }
    }

    @Test
    fun `buildPullRequestBoard - should sort each column by updated time then id descending`() {
        // GIVEN three open rows with two sharing an update timestamp, recent enough that every label stays relative
        val clockNow = Clock.System.now()
        val newer = (clockNow - 1.hours).toString()
        val older = (clockNow - 2.hours).toString()
        val entries = listOf(
            listEntry(
                id = 1,
                source = PullRequestListingSource.ProjectOpen,
                updatedOn = newer
            ),
            listEntry(
                id = 2,
                source = PullRequestListingSource.ProjectOpen,
                updatedOn = newer
            ),
            listEntry(
                id = 3,
                source = PullRequestListingSource.ProjectOpen,
                updatedOn = older
            )
        )
        val listing = listingFor(
            sources = mapOf(
                PullRequestListingSource.ProjectOpen to loaded(entries = entries)
            )
        )

        // WHEN the board is built
        val state = buildPullRequestBoard(
            listing = listing,
            isNotConfigured = false,
            filter = baseFilter(),
            searchText = "",
            isShowingOlderResolved = false,
            pendingMoves = emptyMap(),
            organizationUrl = null,
            now = clockNow
        )

        // THEN the newer rows come first and the id breaks the tie
        state.columns
            .single { column -> column.column == PullRequestBoardColumn.PendingReview }
            .cards.map { card -> card.key.id } shouldContainExactly listOf(2L, 1L, 3L)
    }

    @Test
    fun `buildPullRequestBoard - should hide resolved rows outside the seven day window`() {
        // GIVEN one recent resolved row and one older resolved row, with a clock that keeps both labels relative
        val clockNow = Clock.System.now()
        val recent = listEntry(
            id = 1,
            source = PullRequestListingSource.ProjectResolved,
            state = PullRequestState.Merged,
            updatedOn = (clockNow + 13.days).toString()
        )
        val older = listEntry(
            id = 2,
            source = PullRequestListingSource.ProjectResolved,
            state = PullRequestState.Declined,
            updatedOn = (clockNow - 1.days).toString()
        )
        val listing = listingFor(
            sources = mapOf(
                PullRequestListingSource.ProjectResolved to loaded(entries = listOf(recent, older))
            )
        )
        val boardNow = clockNow + 14.days

        // WHEN the older window is collapsed
        val collapsed = buildPullRequestBoard(
            listing = listing,
            isNotConfigured = false,
            filter = baseFilter(),
            searchText = "",
            isShowingOlderResolved = false,
            pendingMoves = emptyMap(),
            organizationUrl = null,
            now = boardNow
        )

        // THEN only the recent row is visible and the old one is counted
        val collapsedResolved = collapsed.columns
            .single { column -> column.column == PullRequestBoardColumn.Resolved }
        assertSoftly {
            collapsedResolved.cards.map { card -> card.key.id } shouldContainExactly listOf(1L)
            collapsedResolved.hiddenOlderCount shouldBe 1
        }

        // WHEN the older window is expanded
        val expanded = buildPullRequestBoard(
            listing = listing,
            isNotConfigured = false,
            filter = baseFilter(),
            searchText = "",
            isShowingOlderResolved = true,
            pendingMoves = emptyMap(),
            organizationUrl = null,
            now = boardNow
        )

        // THEN both rows are visible and nothing is reported as hidden
        val expandedResolved = expanded.columns
            .single { column -> column.column == PullRequestBoardColumn.Resolved }
        assertSoftly {
            expandedResolved.cards.map { card -> card.key.id } shouldContainExactly listOf(1L, 2L)
            expandedResolved.hiddenOlderCount shouldBe 0
        }
    }

    @Test
    fun `buildPullRequestBoard - should let a pending move override placement and badge`() {
        // GIVEN a draft card and a pending Mark as ready move
        val draft = listEntry(
            id = 1,
            source = PullRequestListingSource.ProjectOpen,
            isDraft = true
        )
        val listing = listingFor(
            sources = mapOf(
                PullRequestListingSource.ProjectOpen to loaded(entries = listOf(draft))
            )
        )
        val key = PullRequestListKey(workspace = "acme", repoSlug = "repo", id = 1)
        val pending = PendingBoardMove(
            key = key,
            targetColumn = PullRequestBoardColumn.PendingReview,
            expectsDraft = false
        )

        // WHEN the board is built
        val state = buildPullRequestBoard(
            listing = listing,
            isNotConfigured = false,
            filter = baseFilter(),
            searchText = "",
            isShowingOlderResolved = false,
            pendingMoves = mapOf(key to pending),
            organizationUrl = null,
            now = Clock.System.now()
        )

        // THEN the optimistic card is pending in the target column
        val card = state.columns
            .single { column -> column.column == PullRequestBoardColumn.PendingReview }
            .cards.single()
        assertSoftly {
            card.column shouldBe PullRequestBoardColumn.PendingReview
            card.badge shouldBe PullRequestBoardBadge.None
            card.isMovePending shouldBe true
        }
    }

    @Test
    fun `buildPullRequestBoard - should always expose four columns in enum order`() {
        // GIVEN an empty listing
        val listing = listingFor(sources = emptyMap())

        // WHEN the board is built
        val state = buildPullRequestBoard(
            listing = listing,
            isNotConfigured = false,
            filter = baseFilter(),
            searchText = "",
            isShowingOlderResolved = false,
            pendingMoves = emptyMap(),
            organizationUrl = null,
            now = NOW
        )

        // THEN every column exists in display order
        state.columns.map { column -> column.column } shouldContainExactly PullRequestBoardColumn.entries
    }

    @Test
    fun `resolvePendingMoves - should clear matching, closed and missing entries and keep unresolved moves`() {
        // GIVEN pending moves for four pull requests
        val matching = pendingMove(id = 1, expectsDraft = false)
        val stillDraft = pendingMove(id = 2, expectsDraft = false)
        val closed = pendingMove(id = 3, expectsDraft = false)
        val missing = pendingMove(id = 4, expectsDraft = false)
        val listing = PullRequestsUiState(
            mergedEntries = listOf(
                listEntry(id = 1, source = PullRequestListingSource.ProjectOpen, isDraft = false),
                listEntry(id = 2, source = PullRequestListingSource.ProjectOpen, isDraft = true),
                listEntry(
                    id = 3,
                    source = PullRequestListingSource.ProjectResolved,
                    state = PullRequestState.Merged,
                    isDraft = false
                )
            )
        )
        val pendingMoves = listOf(matching, stillDraft, closed, missing).associateBy { move -> move.key }

        // WHEN pending moves are reconciled against the listing
        val remaining = resolvePendingMoves(pendingMoves = pendingMoves, listing = listing)

        // THEN only the move whose draft flag still differs remains
        remaining.keys shouldContainExactly setOf(stillDraft.key)
    }

    private fun baseFilter(): PullRequestListFilter {
        return PullRequestListFilter(
            excludeResolved = false,
            excludeDrafts = false,
            userScope = PullRequestUserScope.Others
        )
    }

    private fun loaded(entries: List<PullRequestListEntry>): PullRequestSourceState.Loaded {
        return PullRequestSourceState.Loaded(entries = entries, isTruncated = false)
    }

    private fun listingFor(
        sources: Map<PullRequestListingSource, PullRequestSourceState>,
        currentProject: CurrentProjectRepositoryState = CurrentProjectRepositoryState.Found(
            repository = com.github.fnunezkanut.bbcloud.ui.pullrequests.PullRequestRepositoryKey.of(
                workspace = "acme",
                repoSlug = "repo"
            )
        ),
        currentUserUuid: String? = CURRENT_USER,
        filter: PullRequestListFilter = baseFilter()
    ): PullRequestsUiState {
        val entriesBySource = sources.mapNotNull { (source, sourceState) ->
            (sourceState as? PullRequestSourceState.Loaded)?.let { loaded ->
                source to loaded.entries
            }
        }.toMap()
        return PullRequestsUiState(
            filter = filter,
            mergedEntries = PullRequestListMerger.merge(
                entriesBySource = entriesBySource,
                openFirst = true
            ),
            sourceStates = sources,
            currentUserUuid = currentUserUuid,
            currentProject = currentProject
        )
    }

    private fun pendingMove(id: Long, expectsDraft: Boolean): PendingBoardMove {
        return PendingBoardMove(
            key = PullRequestListKey(workspace = "acme", repoSlug = "repo", id = id),
            targetColumn = if (expectsDraft) {
                PullRequestBoardColumn.Draft
            } else {
                PullRequestBoardColumn.PendingReview
            },
            expectsDraft = expectsDraft
        )
    }

    private companion object {
        const val CURRENT_USER = "{5b10ac8d}"
        val NOW: Instant = Instant.parse("2026-12-16T10:00:00Z")
    }
}