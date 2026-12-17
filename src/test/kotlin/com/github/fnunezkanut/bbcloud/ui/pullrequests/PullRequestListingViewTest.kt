package com.github.fnunezkanut.bbcloud.ui.pullrequests

import com.github.fnunezkanut.bbcloud.settings.PullRequestListFilter
import com.github.fnunezkanut.bbcloud.settings.PullRequestProjectScope
import com.github.fnunezkanut.bbcloud.settings.PullRequestUserScope
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class PullRequestListingViewTest {
    @Test
    fun `filterPullRequestListing - should behave as AnyProject while the current project is pending`() {
        // GIVEN entries from two repositories and a saved current-project scope
        val entries = listOf(
            listEntry(id = 1, source = PullRequestListingSource.ProjectOpen, repoSlug = "current"),
            listEntry(id = 2, source = PullRequestListingSource.WatchedOpen, repoSlug = "other")
        )
        val sources = mapOf(
            PullRequestListingSource.ProjectOpen to loaded(entries = listOf(entries[0])),
            PullRequestListingSource.WatchedOpen to loaded(entries = listOf(entries[1]))
        )

        // WHEN the project lookup has not resolved
        val result = filterPullRequestListing(
            merged = entries,
            sources = sources,
            filter = PullRequestListFilter(
                userScope = PullRequestUserScope.Others,
                projectScope = PullRequestProjectScope.CurrentProject
            ),
            currentUserUuid = CURRENT_USER,
            currentProject = CurrentProjectRepositoryState.Pending
        )

        // THEN the saved scope behaves as AnyProject and the listing is shown
        assertSoftly {
            result.entries shouldContainExactly entries
            result.card shouldBe PullRequestsCard.Listing
            result.isUserFilterUnavailable shouldBe false
        }
    }

    @Test
    fun `filterPullRequestListing - should derive CurrentProjectUnavailable when the project cannot be resolved`() {
        // GIVEN a loaded entry and a saved current-project scope
        val entry = listEntry(id = 1, source = PullRequestListingSource.ProjectOpen)
        val sources = mapOf(PullRequestListingSource.ProjectOpen to loaded(entries = listOf(entry)))

        // WHEN the project is unavailable
        val result = filterPullRequestListing(
            merged = listOf(entry),
            sources = sources,
            filter = PullRequestListFilter(
                userScope = PullRequestUserScope.Others,
                projectScope = PullRequestProjectScope.CurrentProject
            ),
            currentUserUuid = CURRENT_USER,
            currentProject = CurrentProjectRepositoryState.Unavailable
        )

        // THEN no row can pass and the dedicated card is derived
        assertSoftly {
            result.entries shouldBe emptyList()
            result.card shouldBe PullRequestsCard.CurrentProjectUnavailable
        }
    }

    @Test
    fun `filterPullRequestListing - should derive FilteredEmpty when the user filters hide every loaded row`() {
        // GIVEN a loaded row authored by someone else
        val entry = listEntry(
            id = 1,
            source = PullRequestListingSource.ProjectOpen,
            authorUuid = "{other}"
        )
        val sources = mapOf(PullRequestListingSource.ProjectOpen to loaded(entries = listOf(entry)))

        // WHEN only the current user's rows are requested
        val result = filterPullRequestListing(
            merged = listOf(entry),
            sources = sources,
            filter = PullRequestListFilter(userScope = PullRequestUserScope.Me),
            currentUserUuid = CURRENT_USER,
            currentProject = CurrentProjectRepositoryState.Found(
                repository = PullRequestRepositoryKey.of(workspace = "acme", repoSlug = "repo")
            )
        )

        // THEN the card differs from an empty listing
        assertSoftly {
            result.entries shouldBe emptyList()
            result.card shouldBe PullRequestsCard.FilteredEmpty
        }
    }

    @Test
    fun `filterPullRequestListing - should flag an unevaluable Approved by me exclusion`() {
        // GIVEN a loaded row and no current-user uuid
        val entry = listEntry(id = 1, source = PullRequestListingSource.ProjectOpen)
        val sources = mapOf(PullRequestListingSource.ProjectOpen to loaded(entries = listOf(entry)))

        // WHEN Approved by me is excluded before the user is known
        val result = filterPullRequestListing(
            merged = listOf(entry),
            sources = sources,
            filter = PullRequestListFilter(
                userScope = PullRequestUserScope.Others,
                excludeApprovedByMe = true
            ),
            currentUserUuid = null,
            currentProject = CurrentProjectRepositoryState.Pending
        )

        // THEN the warning state is exposed
        result.isUserFilterUnavailable shouldBe true
    }

    @Test
    fun `toWorkspaceRow - should set ownership and reviewer-data availability from the entry`() {
        // GIVEN one project row authored by the current user and one workspace-authored row
        val mine = listEntry(
            id = 1,
            source = PullRequestListingSource.ProjectOpen,
            authorUuid = CURRENT_USER
        )
        val workspaceAuthored = listEntry(
            id = 2,
            source = PullRequestListingSource.WorkspaceAuthored,
            authorUuid = null
        )

        // WHEN both are mapped
        val mineRow = mine.toWorkspaceRow(organizationUrl = null, currentUserUuid = CURRENT_USER)
        val authoredRow = workspaceAuthored.toWorkspaceRow(organizationUrl = null, currentUserUuid = null)

        // THEN ownership follows the shared rule and the authored-only source has no reviewer data
        assertSoftly {
            mineRow.isMine shouldBe true
            mineRow.hasReviewerData shouldBe true
            authoredRow.isMine shouldBe true
            authoredRow.hasReviewerData shouldBe false
        }
    }

    private fun loaded(entries: List<PullRequestListEntry>): PullRequestSourceState.Loaded {
        return PullRequestSourceState.Loaded(entries = entries, isTruncated = false)
    }

    private companion object {
        const val CURRENT_USER = "{5b10ac8d}"
    }
}