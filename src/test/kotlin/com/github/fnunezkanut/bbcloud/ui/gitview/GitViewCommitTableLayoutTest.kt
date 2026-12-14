package com.github.fnunezkanut.bbcloud.ui.gitview

import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class GitViewCommitTableLayoutTest {
    @Test
    fun `defaults - should use narrower author and automatic description`() {
        // GIVEN
        val layout = GitViewCommitTableLayout()

        // THEN
        assertSoftly {
            layout.graphWidthDp shouldBe 22
            layout.dateWidthDp shouldBe 150
            layout.authorWidthDp shouldBe 180
            layout.commitWidthDp shouldBe 70
            layout.descriptionWidthDp shouldBe GitViewCommitTableLayout.DESCRIPTION_WIDTH_AUTOMATIC
        }
    }

    @Test
    fun `withWidthDp - should clamp every column independently`() {
        // GIVEN
        val original = GitViewCommitTableLayout()

        // WHEN
        val graph = original.withWidthDp(column = GitViewCommitColumn.GRAPH, widthDp = 1)
        val date = original.withWidthDp(column = GitViewCommitColumn.DATE, widthDp = 10_000)
        val author = original.withWidthDp(column = GitViewCommitColumn.AUTHOR, widthDp = 240)
        val commit = original.withWidthDp(column = GitViewCommitColumn.COMMIT, widthDp = 1)
        val description = original.withWidthDp(column = GitViewCommitColumn.DESCRIPTION, widthDp = 500)

        // THEN
        assertSoftly {
            graph.graphWidthDp shouldBe GitViewCommitTableLayout.MIN_GRAPH_WIDTH_DP
            graph.copy(graphWidthDp = original.graphWidthDp) shouldBe original
            date.dateWidthDp shouldBe GitViewCommitTableLayout.MAX_DATE_WIDTH_DP
            date.copy(dateWidthDp = original.dateWidthDp) shouldBe original
            author.authorWidthDp shouldBe 240
            author.copy(authorWidthDp = original.authorWidthDp) shouldBe original
            commit.commitWidthDp shouldBe GitViewCommitTableLayout.MIN_COMMIT_WIDTH_DP
            commit.copy(commitWidthDp = original.commitWidthDp) shouldBe original
            description.descriptionWidthDp shouldBe 500
            description.copy(descriptionWidthDp = original.descriptionWidthDp) shouldBe original
        }
    }

    @Test
    fun `resizedByDp - should move only the selected column in either direction`() {
        // GIVEN
        val original = GitViewCommitTableLayout(
            graphWidthDp = 50,
            dateWidthDp = 150,
            authorWidthDp = 180,
            commitWidthDp = 70,
            descriptionWidthDp = 400
        )

        // WHEN / THEN
        GitViewCommitColumn.entries.forEach { column ->
            val narrower = original.resizedByDp(column = column, deltaDp = -10)
            val wider = original.resizedByDp(column = column, deltaDp = 10)
            assertSoftly {
                narrower.widthDp(column = column) shouldBe original.widthDp(column = column) - 10
                wider.widthDp(column = column) shouldBe original.widthDp(column = column) + 10
                GitViewCommitColumn.entries.filter { it != column }.forEach { other ->
                    narrower.widthDp(column = other) shouldBe original.widthDp(column = other)
                    wider.widthDp(column = other) shouldBe original.widthDp(column = other)
                }
            }
        }
    }

    @Test
    fun `resizedByDp - should make an automatic description explicit`() {
        // GIVEN
        val layout = GitViewCommitTableLayout()

        // WHEN
        val resized = layout.resizedByDp(column = GitViewCommitColumn.DESCRIPTION, deltaDp = 10)

        // THEN
        resized.descriptionWidthDp shouldBe GitViewCommitTableLayout.DEFAULT_DESCRIPTION_WIDTH_DP + 10
    }

    @Test
    fun `sanitized - should clamp invalid persisted values and preserve automatic description`() {
        // GIVEN
        val invalid = GitViewCommitTableLayout(
            graphWidthDp = 0,
            dateWidthDp = -1,
            authorWidthDp = 10_000,
            commitWidthDp = 0,
            descriptionWidthDp = -1
        )
        val automatic = GitViewCommitTableLayout(descriptionWidthDp = GitViewCommitTableLayout.DESCRIPTION_WIDTH_AUTOMATIC)

        // WHEN
        val sanitized = invalid.sanitized()

        // THEN
        assertSoftly {
            sanitized.graphWidthDp shouldBe GitViewCommitTableLayout.MIN_GRAPH_WIDTH_DP
            sanitized.dateWidthDp shouldBe GitViewCommitTableLayout.MIN_DATE_WIDTH_DP
            sanitized.authorWidthDp shouldBe GitViewCommitTableLayout.MAX_AUTHOR_WIDTH_DP
            sanitized.commitWidthDp shouldBe GitViewCommitTableLayout.MIN_COMMIT_WIDTH_DP
            sanitized.descriptionWidthDp shouldBe GitViewCommitTableLayout.MIN_DESCRIPTION_WIDTH_DP
            sanitized.sanitized() shouldBe sanitized
            automatic.sanitized() shouldBe automatic
        }
    }

    @Test
    fun `resolvedGraphWidthDp - should never be below the lane minimum`() {
        // GIVEN
        val layout = GitViewCommitTableLayout(graphWidthDp = 80)

        // WHEN / THEN
        assertSoftly {
            layout.resolvedGraphWidthDp(laneMinimumWidthDp = 36) shouldBe 80
            layout.resolvedGraphWidthDp(laneMinimumWidthDp = 80) shouldBe 80
            layout.resolvedGraphWidthDp(laneMinimumWidthDp = 120) shouldBe 120
            layout.copy(graphWidthDp = 22).resolvedGraphWidthDp(laneMinimumWidthDp = 36) shouldBe 36
        }
    }

    @Test
    fun `visibleWidthDp - should fill the viewport with an automatic description`() {
        // GIVEN
        val layout = GitViewCommitTableLayout()

        // WHEN
        val withCommit = layout.visibleWidthDp(
            availableWidthDp = 1_000,
            graphLaneMinimumWidthDp = 22,
            showCommitHashes = true
        )
        val withoutCommit = layout.visibleWidthDp(
            availableWidthDp = 1_000,
            graphLaneMinimumWidthDp = 22,
            showCommitHashes = false
        )

        // THEN
        assertSoftly {
            withCommit shouldBe 1_000
            withoutCommit shouldBe 1_000
            layout.resolvedDescriptionWidthDp(
                availableWidthDp = 1_000,
                graphWidthDp = 22,
                showCommitHashes = true
            ) shouldBe 578
            layout.resolvedDescriptionWidthDp(
                availableWidthDp = 1_000,
                graphWidthDp = 22,
                showCommitHashes = false
            ) shouldBe 648
        }
    }

    @Test
    fun `visibleWidthDp - should preserve an explicit description and allow horizontal overflow`() {
        // GIVEN
        val layout = GitViewCommitTableLayout(descriptionWidthDp = 400)

        // WHEN
        val wide = layout.visibleWidthDp(
            availableWidthDp = 2_000,
            graphLaneMinimumWidthDp = 22,
            showCommitHashes = true
        )
        val narrow = layout.visibleWidthDp(
            availableWidthDp = 500,
            graphLaneMinimumWidthDp = 22,
            showCommitHashes = true
        )
        val commitHidden = layout.visibleWidthDp(
            availableWidthDp = 500,
            graphLaneMinimumWidthDp = 22,
            showCommitHashes = false
        )

        // THEN
        assertSoftly {
            wide shouldBe 822
            narrow shouldBe 822
            commitHidden shouldBe 752
        }
    }

    @Test
    fun `visibleWidthDp - should use the graph lane minimum in the total`() {
        // GIVEN
        val layout = GitViewCommitTableLayout(descriptionWidthDp = 400)

        // WHEN
        val total = layout.visibleWidthDp(
            availableWidthDp = 2_000,
            graphLaneMinimumWidthDp = 100,
            showCommitHashes = true
        )

        // THEN
        total shouldBe 900
    }
}