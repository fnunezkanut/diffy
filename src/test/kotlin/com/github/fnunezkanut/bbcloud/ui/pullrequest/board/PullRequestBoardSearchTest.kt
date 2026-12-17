package com.github.fnunezkanut.bbcloud.ui.pullrequest.board

import com.github.fnunezkanut.bbcloud.ui.otherprojects.WorkspacePullRequestRow
import com.github.fnunezkanut.bbcloud.ui.pullrequests.PullRequestListingSource
import com.github.fnunezkanut.bbcloud.ui.pullrequests.listEntry
import com.github.fnunezkanut.bbcloud.ui.pullrequests.toWorkspaceRow
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class PullRequestBoardSearchTest {
    @Test
    fun `matchesBoardSearch - should match blank and every searchable text field ignoring case`() {
        // GIVEN a row with distinctive searchable values
        val row = boardRow()

        // WHEN each field is searched with different casing
        val blank = matchesBoardSearch(row = row, query = "   ")
        val title = matchesBoardSearch(row = row, query = "fix login")
        val sourceBranch = matchesBoardSearch(row = row, query = "FEATURE/LOGIN")
        val destinationBranch = matchesBoardSearch(row = row, query = "Main")
        val author = matchesBoardSearch(row = row, query = "jane")
        val repository = matchesBoardSearch(row = row, query = "Mobile-App")

        // THEN all of them match
        assertSoftly {
            blank shouldBe true
            title shouldBe true
            sourceBranch shouldBe true
            destinationBranch shouldBe true
            author shouldBe true
            repository shouldBe true
        }
    }

    @Test
    fun `matchesBoardSearch - should match an exact id with or without a hash`() {
        // GIVEN a card with id 123
        val row = boardRow(id = 123)

        // WHEN the id is searched in both forms
        val hash = matchesBoardSearch(row = row, query = "#123")
        val bare = matchesBoardSearch(row = row, query = "123")

        // THEN both match exactly
        assertSoftly {
            hash shouldBe true
            bare shouldBe true
        }
    }

    @Test
    fun `matchesBoardSearch - should not match a partial id or an unknown field`() {
        // GIVEN a card with id 123
        val row = boardRow(id = 123)

        // WHEN searching a partial id and an unrelated query
        val partial = matchesBoardSearch(row = row, query = "#12")
        val unrelated = matchesBoardSearch(row = row, query = "does not exist")

        // THEN neither matches
        assertSoftly {
            partial shouldBe false
            unrelated shouldBe false
        }
    }

    private fun boardRow(
        id: Long = 123,
        title: String = "Fix login",
        sourceBranch: String = "feature/login",
        destinationBranch: String = "main",
        authorDisplayName: String = "Jane Smith",
        repoSlug: String = "mobile-app"
    ): WorkspacePullRequestRow {
        val entry = listEntry(
            id = id,
            source = PullRequestListingSource.ProjectOpen,
            repoSlug = repoSlug
        )
        val customized = entry.copy(
            pullRequest = entry.pullRequest.copy(
                summary = entry.pullRequest.summary.copy(
                    title = title,
                    sourceBranch = sourceBranch,
                    destinationBranch = destinationBranch,
                    authorDisplayName = authorDisplayName
                )
            )
        )
        return customized.toWorkspaceRow(organizationUrl = null, currentUserUuid = null)
    }
}