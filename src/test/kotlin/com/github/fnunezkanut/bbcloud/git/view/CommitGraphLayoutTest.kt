package com.github.fnunezkanut.bbcloud.git.view

import io.kotest.assertions.assertSoftly
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import kotlin.time.Instant

@Tag("unit")
class CommitGraphLayoutTest {
    private fun commit(hash: String, vararg parents: String): GitLogCommit {
        return GitLogCommit(
            hash = hash,
            parents = parents.toList(),
            authorName = "a",
            authorEmail = "a@example.com",
            authorTime = Instant.fromEpochSeconds(0),
            subject = hash,
            decorations = emptyList()
        )
    }

    @Test
    fun `append - should keep a linear history in one lane`() {
        // GIVEN
        val commits = listOf(commit("c", "b"), commit("b", "a"), commit("a"))

        // WHEN
        val rows = GraphLayoutState().append(commits = commits)

        // THEN
        assertSoftly {
            rows.map { row -> row.nodeLane } shouldContainExactly listOf(0, 0, 0)
            rows.map { row -> row.laneCount } shouldContainExactly listOf(1, 1, 1)
            rows.first().edgesTop.shouldBeEmpty()
            rows.last().edgesBottom.shouldBeEmpty()
            rows.map { row -> row.colorIndex }.toSet() shouldBe setOf(rows.first().colorIndex)
        }
    }

    @Test
    fun `append - should open a lane for a merged branch and join it at the fork point`() {
        // GIVEN: m merges f into main; f and b both descend from a
        val commits = listOf(commit("m", "b", "f"), commit("f", "a"), commit("b", "a"), commit("a"))

        // WHEN
        val rows = GraphLayoutState().append(commits = commits)

        // THEN
        assertSoftly {
            rows[0].edgesBottom shouldContainExactlyInAnyOrder listOf(
                GraphEdge(fromLane = 0, toLane = 0, colorIndex = rows[0].colorIndex),
                GraphEdge(fromLane = 0, toLane = 1, colorIndex = rows[1].colorIndex)
            )
            rows[1].nodeLane shouldBe 1
            rows[2].nodeLane shouldBe 0
            rows[3].nodeLane shouldBe 0
            rows[3].edgesTop.map { edge -> edge.fromLane to edge.toLane } shouldContainExactlyInAnyOrder listOf(0 to 0, 1 to 0)
            rows[3].laneCount shouldBe 2
        }
    }

    @Test
    fun `append - should open two lanes for an octopus merge`() {
        // GIVEN
        val commits = listOf(commit("m", "a", "b", "c"), commit("c", "a"), commit("b", "a"), commit("a"))

        // WHEN
        val rows = GraphLayoutState().append(commits = commits)

        // THEN
        assertSoftly {
            rows[0].edgesBottom.map { edge -> edge.toLane }.toSet() shouldBe setOf(0, 1, 2)
            rows[0].laneCount shouldBe 3
            rows[3].edgesTop.map { edge -> edge.fromLane }.toSet() shouldBe setOf(0, 1, 2)
        }
    }

    @Test
    fun `append - should give several branch tips on the same parent their own lanes`() {
        // GIVEN: the dependabot shape: three tips whose parent is the main commit p
        val commits = listOf(commit("main", "p"), commit("dep1", "p"), commit("dep2", "p"), commit("dep3", "p"), commit("p"))

        // WHEN
        val rows = GraphLayoutState().append(commits = commits)

        // THEN
        assertSoftly {
            rows.take(4).map { row -> row.nodeLane } shouldContainExactly listOf(0, 1, 2, 3)
            rows.take(4).map { row -> row.colorIndex }.toSet().size shouldBe 4
            rows[4].nodeLane shouldBe 0
            rows[4].edgesTop.map { edge -> edge.toLane }.toSet() shouldBe setOf(0)
        }
    }

    @Test
    fun `append - should keep the lane of a parent that is not loaded open`() {
        // GIVEN
        val state = GraphLayoutState()

        // WHEN
        val rows = state.append(commits = listOf(commit("b", "a")))

        // THEN
        rows.single().edgesBottom shouldContain GraphEdge(fromLane = 0, toLane = 0, colorIndex = rows.single().colorIndex)
    }

    @Test
    fun `append - should continue lanes and colors across pages`() {
        // GIVEN
        val all = listOf(commit("m", "b", "f"), commit("f", "a"), commit("b", "a"), commit("a"))
        val whole = GraphLayoutState().append(commits = all)
        val paged = GraphLayoutState()

        // WHEN
        val firstPage = paged.append(commits = all.take(2))
        val secondPage = paged.append(commits = all.drop(2))

        // THEN
        (firstPage + secondPage) shouldContainExactly whole
    }

    @Test
    fun `append - should reuse a freed lane after a branch closes`() {
        // GIVEN: x is merged into m1 and closes; later y starts a new branch tip
        val commits = listOf(
            commit("m1", "a", "x"),
            commit("x", "a"),
            commit("a", "r"),
            commit("y", "r"),
            commit("r")
        )

        // WHEN
        val rows = GraphLayoutState().append(commits = commits)

        // THEN
        assertSoftly {
            rows[1].nodeLane shouldBe 1
            rows[3].nodeLane shouldBe 1
            rows[2].laneCount shouldBe 2
        }
    }

    @Test
    fun `append - should place an orphan root in a free lane`() {
        // GIVEN
        val commits = listOf(commit("b", "a"), commit("orphan"), commit("a"))

        // WHEN
        val rows = GraphLayoutState().append(commits = commits)

        // THEN
        assertSoftly {
            rows[1].nodeLane shouldBe 1
            rows[1].edgesBottom.map { edge -> edge.fromLane to edge.toLane } shouldContainExactly listOf(0 to 0)
            rows[2].nodeLane shouldBe 0
        }
    }
}