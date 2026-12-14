package com.github.fnunezkanut.bbcloud.git.view

import io.kotest.assertions.assertSoftly
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import kotlin.time.Instant

@Tag("unit")
class CommitGraphLayoutTest {
    private fun commit(hash: String, vararg parents: String, subject: String = hash, decorations: List<GitRefDecoration> = emptyList()): GitLogCommit {
        return GitLogCommit(
            hash = hash,
            parents = parents.toList(),
            authorName = "a",
            authorEmail = "a@example.com",
            authorTime = Instant.fromEpochSeconds(0),
            subject = subject,
            decorations = decorations
        )
    }

    private val pullRequestSubject = "Merged in feature/login (pull request #42)"
    private val originMain = GitRefDecoration.RemoteBranch(remote = "origin", name = "main")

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
                GraphEdge(
                    fromLane = 0,
                    toLane = 0,
                    colorIndex = rows[0].colorIndex,
                    segmentId = rows[0].segmentId
                ),
                GraphEdge(
                    fromLane = 0,
                    toLane = 1,
                    colorIndex = rows[1].colorIndex,
                    segmentId = rows[1].segmentId
                )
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
        rows.single().edgesBottom shouldContain GraphEdge(
            fromLane = 0,
            toLane = 0,
            colorIndex = rows.single().colorIndex,
            segmentId = rows.single().segmentId
        )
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

    @Nested
    inner class NodeKind {
        @Test
        fun `append - should mark a pull request merge decorated with origin main as a pull request merge`() {
            // GIVEN
            val commits = listOf(
                commit("m", "b", "f", subject = pullRequestSubject, decorations = listOf(originMain)),
                commit("f", "a"),
                commit("b", "a"),
                commit("a")
            )

            // WHEN
            val rows = GraphLayoutState().append(commits = commits)

            // THEN
            rows.map { row -> row.nodeKind } shouldContainExactly
                listOf(GraphNodeKind.PULL_REQUEST_MERGE, GraphNodeKind.COMMIT, GraphNodeKind.COMMIT, GraphNodeKind.COMMIT)
        }

        @Test
        fun `append - should mark a pull request merge deeper in the history of master as a pull request merge`() {
            // GIVEN
            val commits = listOf(
                commit("t", "m", decorations = listOf(GitRefDecoration.LocalBranch(name = "master", isHead = false))),
                commit("m", "b", "f", subject = pullRequestSubject),
                commit("f", "a"),
                commit("b", "a"),
                commit("a")
            )

            // WHEN
            val rows = GraphLayoutState().append(commits = commits)

            // THEN
            rows[1].nodeKind shouldBe GraphNodeKind.PULL_REQUEST_MERGE
        }

        @Test
        fun `append - should mark main merged into a feature branch as a branch merge`() {
            // GIVEN
            val commits = listOf(
                commit(
                    "x",
                    "fprev",
                    "mtip",
                    subject = "Merged main into feature/login",
                    decorations = listOf(GitRefDecoration.LocalBranch(name = "feature/login", isHead = true))
                ),
                commit("fprev", "base"),
                commit("mtip", "base", decorations = listOf(originMain)),
                commit("base")
            )

            // WHEN
            val rows = GraphLayoutState().append(commits = commits)

            // THEN
            rows[0].nodeKind shouldBe GraphNodeKind.BRANCH_MERGE
        }

        @Test
        fun `append - should mark a pull request merged into a release branch as a branch merge`() {
            // GIVEN
            val release = GitRefDecoration.RemoteBranch(remote = "origin", name = "release/1.0")
            val commits = listOf(
                commit("m", "b", "f", subject = pullRequestSubject, decorations = listOf(release)),
                commit("f", "a"),
                commit("b", "a"),
                commit("a")
            )

            // WHEN
            val rows = GraphLayoutState().append(commits = commits)

            // THEN
            rows[0].nodeKind shouldBe GraphNodeKind.BRANCH_MERGE
        }

        @Test
        fun `append - should mark a local merge on main as a branch merge`() {
            // GIVEN
            val commits = listOf(
                commit("m", "b", "f", subject = "Merge branch 'feature/login'", decorations = listOf(originMain)),
                commit("f", "a"),
                commit("b", "a"),
                commit("a")
            )

            // WHEN
            val rows = GraphLayoutState().append(commits = commits)

            // THEN
            rows[0].nodeKind shouldBe GraphNodeKind.BRANCH_MERGE
        }

        @Test
        fun `append - should not treat the second parent of a main merge as main`() {
            // GIVEN
            val commits = listOf(
                commit("m", "b", "f", subject = pullRequestSubject, decorations = listOf(originMain)),
                commit("b", "a"),
                commit("f", "f1", "f2", subject = pullRequestSubject),
                commit("f1", "a"),
                commit("f2", "a"),
                commit("a")
            )

            // WHEN
            val rows = GraphLayoutState().append(commits = commits)

            // THEN
            assertSoftly {
                rows[0].nodeKind shouldBe GraphNodeKind.PULL_REQUEST_MERGE
                rows[2].nodeKind shouldBe GraphNodeKind.BRANCH_MERGE
            }
        }

        @Test
        fun `append - should not treat feature slash main as main`() {
            // GIVEN
            val decoration = GitRefDecoration.LocalBranch(name = "feature/main", isHead = false)
            val commits = listOf(
                commit("m", "b", "f", subject = pullRequestSubject, decorations = listOf(decoration)),
                commit("f", "a"),
                commit("b", "a"),
                commit("a")
            )

            // WHEN
            val rows = GraphLayoutState().append(commits = commits)

            // THEN
            rows[0].nodeKind shouldBe GraphNodeKind.BRANCH_MERGE
        }

        @Test
        fun `append - should carry the main line across pages`() {
            // GIVEN
            val state = GraphLayoutState()
            val page1 = listOf(commit("t", "m", decorations = listOf(originMain)))
            val page2 = listOf(commit("m", "b", "f", subject = pullRequestSubject), commit("f", "a"), commit("b", "a"), commit("a"))

            // WHEN
            state.append(commits = page1)
            val rows = state.append(commits = page2)

            // THEN
            rows[0].nodeKind shouldBe GraphNodeKind.PULL_REQUEST_MERGE
        }

        @Test
        fun `append - should keep a squash merge on main as a plain commit`() {
            // GIVEN
            val commits = listOf(commit("s", "a", subject = pullRequestSubject, decorations = listOf(originMain)), commit("a"))

            // WHEN
            val rows = GraphLayoutState().append(commits = commits)

            // THEN
            rows[0].nodeKind shouldBe GraphNodeKind.COMMIT
        }

        @Test
        fun `append - should use the first-parent history of the trunk without any decoration`() {
            // GIVEN
            val trunk = GraphTrunk(tipHashes = emptySet(), historyHashes = setOf("m", "b", "a"))
            val commits = listOf(
                commit("x", "m"),
                commit("m", "b", "f", subject = pullRequestSubject),
                commit("f", "a"),
                commit("b", "a"),
                commit("a")
            )

            // WHEN
            val rows = GraphLayoutState(trunk = trunk).append(commits = commits)

            // THEN
            assertSoftly {
                rows[0].nodeKind shouldBe GraphNodeKind.COMMIT
                rows[1].nodeKind shouldBe GraphNodeKind.PULL_REQUEST_MERGE
            }
        }
    }

    @Nested
    inner class TrunkLane {
        private val featureAheadOfMain = listOf(
            commit("f2", "f1"),
            commit("f1", "m2"),
            commit("m2", "m1", decorations = listOf(originMain)),
            commit("m1")
        )

        @Test
        fun `append - should pin main to lane 0 when a feature branch is newer`() {
            // GIVEN
            val trunk = GraphTrunk(tipHashes = setOf("m2"), historyHashes = emptySet())

            // WHEN
            val rows = GraphLayoutState(trunk = trunk).append(commits = featureAheadOfMain)

            // THEN
            assertSoftly {
                rows.map { row -> row.nodeLane } shouldContainExactly listOf(1, 1, 0, 0)
                rows[0].laneCount shouldBe 2
                rows[2].edgesTop shouldContain GraphEdge(
                    fromLane = 1,
                    toLane = 0,
                    colorIndex = rows[1].colorIndex,
                    segmentId = rows[1].segmentId
                )
            }
        }

        @Test
        fun `append - should not pin anything without a known trunk`() {
            // WHEN
            val rows = GraphLayoutState().append(commits = featureAheadOfMain)

            // THEN
            rows.map { row -> row.nodeLane } shouldContainExactly listOf(0, 0, 0, 0)
        }

        @Test
        fun `append - should keep main in lane 0 when main was merged into the current branch`() {
            // GIVEN
            val trunk = GraphTrunk(tipHashes = emptySet(), historyHashes = setOf("m2", "m1"))
            val commits = listOf(
                commit("x", "f", "m2", subject = "Merged main into feature/login"),
                commit("m2", "m1"),
                commit("f", "m1"),
                commit("m1")
            )

            // WHEN
            val rows = GraphLayoutState(trunk = trunk).append(commits = commits)

            // THEN
            assertSoftly {
                rows[0].nodeLane shouldNotBe 0
                rows[2].nodeLane shouldNotBe 0
                rows[1].nodeLane shouldBe 0
                rows[3].nodeLane shouldBe 0
                rows[0].nodeKind shouldBe GraphNodeKind.BRANCH_MERGE
            }
        }

        @Test
        fun `append - should never open lane 0 for other branches while it is reserved`() {
            // GIVEN
            val trunk = GraphTrunk(tipHashes = emptySet(), historyHashes = setOf("p", "q"))
            val commits = listOf(commit("g1", "p"), commit("g2", "p"), commit("p", "q"), commit("q"))

            // WHEN
            val rows = GraphLayoutState(trunk = trunk).append(commits = commits)

            // THEN
            assertSoftly {
                rows[0].nodeLane shouldBe 1
                rows[1].nodeLane shouldBe 2
                rows[2].nodeLane shouldBe 0
            }
        }

        @Test
        fun `append - should join diverged main and master lanes into lane 0 at the shared ancestor`() {
            // GIVEN
            val trunk = GraphTrunk(tipHashes = setOf("mainTip", "masterTip"), historyHashes = emptySet())
            val commits = listOf(
                commit("mainTip", "s", decorations = listOf(originMain)),
                commit("masterTip", "s", decorations = listOf(GitRefDecoration.LocalBranch(name = "master", isHead = false))),
                commit("s", "r"),
                commit("r")
            )

            // WHEN
            val rows = GraphLayoutState(trunk = trunk).append(commits = commits)

            // THEN
            assertSoftly {
                rows.map { row -> row.nodeLane } shouldContainExactly listOf(0, 1, 0, 0)
                rows[2].edgesTop.map { edge -> edge.fromLane to edge.toLane } shouldContainExactlyInAnyOrder listOf(0 to 0, 1 to 0)
            }
        }

        @Test
        fun `append - should keep pinning main across pages`() {
            // GIVEN
            val trunk = GraphTrunk(tipHashes = setOf("m2"), historyHashes = emptySet())
            val state = GraphLayoutState(trunk = trunk)

            // WHEN
            val page1 = state.append(commits = featureAheadOfMain.take(2))
            val page2 = state.append(commits = featureAheadOfMain.drop(2))

            // THEN
            assertSoftly {
                page1.map { row -> row.nodeLane } shouldContainExactly listOf(1, 1)
                page2.map { row -> row.nodeLane } shouldContainExactly listOf(0, 0)
                page2[0].edgesTop shouldContain GraphEdge(
                    fromLane = 1,
                    toLane = 0,
                    colorIndex = page1[1].colorIndex,
                    segmentId = page1[1].segmentId
                )
            }
        }
    }

    @Nested
    inner class TrunkColor {
        private val trunkIndex = GraphLayoutState.TRUNK_COLOR_INDEX

        // Two feature branches, the second one merged by a pull request into main, with main older than both tips.
        private val commits = listOf(
            commit("f2", "m3"),
            commit("g1", "m3"),
            commit("m3", "m2", "f1", subject = pullRequestSubject, decorations = listOf(originMain)),
            commit("f1", "m2"),
            commit("m2", "m1"),
            commit("m1")
        )
        private val trunk = GraphTrunk(tipHashes = setOf("m3"), historyHashes = setOf("m3", "m2", "m1"))

        @Test
        fun `append - should color the main line with the trunk color and mark its edges`() {
            // WHEN
            val rows = GraphLayoutState(trunk = trunk).append(commits = commits).associateBy { row -> row.commitHash }

            // THEN
            assertSoftly {
                listOf("m3", "m2", "m1").forEach { hash ->
                    rows.getValue(hash).colorIndex shouldBe trunkIndex
                }
                rows.getValue("m2").edgesBottom.filter { edge -> edge.fromLane == 0 && edge.toLane == 0 }.all { edge -> edge.isTrunk } shouldBe true
                rows.getValue("m2").edgesTop.filter { edge -> edge.toLane == 0 && edge.colorIndex == trunkIndex }.all { edge -> edge.isTrunk } shouldBe true
            }
        }

        @Test
        fun `append - should never give another lane the trunk color or a thick edge`() {
            // WHEN
            val rows = GraphLayoutState(trunk = trunk).append(commits = commits)
            val others = rows.filter { row -> row.commitHash !in setOf("m3", "m2", "m1") }

            // THEN
            assertSoftly {
                others.forEach { row ->
                    row.colorIndex shouldNotBe trunkIndex
                    (row.colorIndex in 0 until GraphLayoutState.DEFAULT_PALETTE_SIZE) shouldBe true
                }
                rows.flatMap { row -> row.edgesTop + row.edgesBottom }
                    .filter { edge -> edge.isTrunk }
                    .all { edge -> edge.colorIndex == trunkIndex } shouldBe true
            }
        }

        @Test
        fun `append - should keep the palette color on the branch that merges into main`() {
            // WHEN
            val rows = GraphLayoutState(trunk = trunk).append(commits = commits).associateBy { row -> row.commitHash }

            // THEN
            val merge = rows.getValue("m3")
            val incoming = merge.edgesTop.filter { edge -> edge.fromLane != edge.toLane }
            assertSoftly {
                incoming.isEmpty() shouldBe false
                incoming.forEach { edge ->
                    edge.isTrunk shouldBe false
                    edge.colorIndex shouldNotBe trunkIndex
                }
            }
        }

        @Test
        fun `append - should not spend palette colors on the main line`() {
            // GIVEN
            val linear = listOf(commit("m2", "m1", decorations = listOf(originMain)), commit("m1", "m0"), commit("m0"))

            // WHEN
            val state = GraphLayoutState(trunk = GraphTrunk(tipHashes = setOf("m2"), historyHashes = emptySet()))
            val rows = state.append(commits = linear + listOf(commit("x1", "x0"), commit("x0")))

            // THEN
            rows.first { row -> row.commitHash == "x1" }.colorIndex shouldBe 0
        }

        @Test
        fun `append - should give the same colors and flags when paged`() {
            // GIVEN
            val whole = GraphLayoutState(trunk = trunk).append(commits = commits)

            // WHEN
            val state = GraphLayoutState(trunk = trunk)
            val paged = state.append(commits = commits.take(3)) + state.append(commits = commits.drop(3))

            // THEN
            paged shouldBe whole
        }

        @Test
        fun `append - should not use the trunk color without any main branch information`() {
            // WHEN
            val rows = GraphLayoutState().append(commits = commits.map { commit -> commit.copy(decorations = emptyList()) })

            // THEN
            rows.flatMap { row -> listOf(row.colorIndex) + (row.edgesTop + row.edgesBottom).map { edge -> edge.colorIndex } }
                .none { index -> index == trunkIndex } shouldBe true
        }
    }

    @Nested
    inner class HeadLead {
        private val newerBranches = listOf(
            commit("d1", "m"),
            commit("d2", "m"),
            commit("h2", "h1"),
            commit("h1", "m"),
            commit("m")
        )
        private val newerBranchesTrunk = GraphTrunk(tipHashes = setOf("m"), historyHashes = emptySet())

        @Test
        fun `append - should open no head lead without a head hash`() {
            // GIVEN
            val commits = listOf(commit("c0", "c1"), commit("c1"))

            // WHEN
            val state = GraphLayoutState()
            val rows = state.append(commits = commits)

            // THEN
            assertSoftly {
                state.headLead shouldBe null
                rows.flatMap { row -> row.edgesTop + row.edgesBottom }.none { edge -> edge.isHeadLead } shouldBe true
            }
        }

        @Test
        fun `append - should keep the head branch next to the main line when newer branches come first`() {
            // GIVEN
            val state = GraphLayoutState(trunk = newerBranchesTrunk, headHash = "h2")

            // WHEN
            val rows = state.append(commits = newerBranches)
            val lead = state.headLead.shouldNotBeNull()
            val byHash = rows.associateBy { row -> row.commitHash }

            // THEN
            assertSoftly {
                lead.lane shouldBe 1
                listOf("d1", "d2").forEach { hash ->
                    val row = byHash.getValue(hash)
                    (row.nodeLane >= 2) shouldBe true
                    val top = row.edgesTop.single { edge -> edge.fromLane == 1 && edge.toLane == 1 }
                    val bottom = row.edgesBottom.single { edge -> edge.fromLane == 1 && edge.toLane == 1 }
                    listOf(top, bottom).forEach { edge ->
                        edge.lineStyle shouldBe GraphEdgeLineStyle.DOTTED
                        edge.isHeadLead shouldBe true
                        edge.isTrunk shouldBe false
                    }
                }
                byHash.getValue("h2").nodeLane shouldBe 1
                byHash.getValue("h1").nodeLane shouldBe 1
                byHash.getValue("m").nodeLane shouldBe 0
            }
        }

        @Test
        fun `append - should never emit the selected color`() {
            // GIVEN
            val state = GraphLayoutState(trunk = newerBranchesTrunk, headHash = "h2")

            // WHEN
            val rows = state.append(commits = newerBranches)

            // THEN
            assertSoftly {
                rows.forEach { row ->
                    row.colorIndex shouldNotBe GraphLayoutState.SELECTED_COLOR_INDEX
                    if (row.commitHash == "m") {
                        row.colorIndex shouldBe GraphLayoutState.TRUNK_COLOR_INDEX
                    } else {
                        (row.colorIndex in 0 until GraphLayoutState.DEFAULT_PALETTE_SIZE) shouldBe true
                    }
                }
                rows.flatMap { row -> row.edgesTop + row.edgesBottom }.forEach { edge ->
                    edge.colorIndex shouldNotBe GraphLayoutState.SELECTED_COLOR_INDEX
                    if (edge.isTrunk) {
                        edge.colorIndex shouldBe GraphLayoutState.TRUNK_COLOR_INDEX
                    } else {
                        (edge.colorIndex in 0 until GraphLayoutState.DEFAULT_PALETTE_SIZE) shouldBe true
                    }
                }
            }
        }

        @Test
        fun `append - should put the lead on lane 0 when HEAD is the newest main line commit`() {
            // GIVEN
            val trunk = GraphTrunk(tipHashes = setOf("m2"), historyHashes = emptySet())
            val commits = listOf(commit("f", "m1"), commit("m2", "m1"), commit("m1"))
            val state = GraphLayoutState(trunk = trunk, headHash = "m2")

            // WHEN
            val rows = state.append(commits = commits)
            val lead = state.headLead.shouldNotBeNull()
            val byHash = rows.associateBy { row -> row.commitHash }

            // THEN
            assertSoftly {
                lead.lane shouldBe 0
                lead.colorIndex shouldBe GraphLayoutState.TRUNK_COLOR_INDEX
                byHash.getValue("m2").nodeLane shouldBe 0
                byHash.getValue("f").nodeLane shouldBe 1
                val top = byHash.getValue("f").edgesTop.single { edge -> edge.fromLane == 0 && edge.toLane == 0 }
                top.lineStyle shouldBe GraphEdgeLineStyle.DOTTED
                top.isHeadLead shouldBe true
                top.isTrunk shouldBe false
            }
        }

        @Test
        fun `append - should end the lead with an elbow when the main line is ahead of HEAD`() {
            // GIVEN
            val trunk = GraphTrunk(tipHashes = setOf("o", "l"), historyHashes = emptySet())
            val commits = listOf(commit("o", "l"), commit("l"))
            val state = GraphLayoutState(trunk = trunk, headHash = "l")

            // WHEN
            val rows = state.append(commits = commits)
            val lead = state.headLead.shouldNotBeNull()
            val byHash = rows.associateBy { row -> row.commitHash }

            // THEN
            assertSoftly {
                lead.lane shouldBe 1
                val head = byHash.getValue("l")
                head.nodeLane shouldBe 0
                val elbow = head.edgesTop.single { edge -> edge.fromLane == 1 && edge.toLane == 0 }
                elbow.isHeadLead shouldBe true
                head.edgesBottom.none { edge -> edge.isHeadLead } shouldBe true
            }
        }

        @Test
        fun `append - should open no lead when HEAD is not in the first page`() {
            // GIVEN
            val state = GraphLayoutState(headHash = "c")

            // WHEN
            val firstPage = state.append(commits = listOf(commit("a")))
            val secondPage = state.append(commits = listOf(commit("c")))

            // THEN
            assertSoftly {
                state.headLead shouldBe null
                (firstPage + secondPage).flatMap { row -> row.edgesTop + row.edgesBottom }
                    .none { edge -> edge.isHeadLead } shouldBe true
            }
        }

        @Test
        fun `append - should keep paged rows equal to a single append with a head lead`() {
            // GIVEN
            val whole = GraphLayoutState(trunk = newerBranchesTrunk, headHash = "h2").append(commits = newerBranches)
            val state = GraphLayoutState(trunk = newerBranchesTrunk, headHash = "h2")

            // WHEN
            val paged = state.append(commits = newerBranches.take(4)) + state.append(commits = newerBranches.drop(4))

            // THEN
            paged shouldContainExactly whole
        }

        @Test
        fun `append - should not reserve lane 0 for the lead without a trunk`() {
            // GIVEN
            val state = GraphLayoutState(reserveTrunkLane = false, headHash = "h")

            // WHEN
            state.append(commits = listOf(commit("h")))

            // THEN
            state.headLead.shouldNotBeNull().lane shouldBe 0
        }
    }

    @Nested
    inner class Segments {
        private val commits = listOf(
            commit("d1", "m"),
            commit("d2", "m"),
            commit("h2", "h1"),
            commit("h1", "m"),
            commit("m")
        )
        private val trunk = GraphTrunk(tipHashes = setOf("m"), historyHashes = emptySet())

        private fun segmentRows(): Pair<GraphLayoutState, List<GraphRow>> {
            val state = GraphLayoutState(trunk = trunk, headHash = "h2")
            return state to state.append(commits = commits)
        }

        @Test
        fun `append - should keep one segment along a linear branch`() {
            // GIVEN
            val (state, rows) = segmentRows()
            val lead = state.headLead.shouldNotBeNull()
            val byHash = rows.associateBy { row -> row.commitHash }

            // THEN
            assertSoftly {
                byHash.getValue("h2").segmentId shouldBe lead.segmentId
                byHash.getValue("h1").segmentId shouldBe lead.segmentId
                listOf("d1", "d2", "h2", "h1").forEach { hash ->
                    val laneEdges = (byHash.getValue(hash).edgesTop + byHash.getValue(hash).edgesBottom)
                        .filter { edge -> edge.fromLane == 1 || edge.toLane == 1 }
                    laneEdges.isEmpty() shouldBe false
                    laneEdges.forEach { edge -> edge.segmentId shouldBe lead.segmentId }
                }
                val intoMain = byHash.getValue("m").edgesTop.single { edge -> edge.fromLane == 1 && edge.toLane == 0 }
                intoMain.segmentId shouldBe lead.segmentId
            }
        }

        @Test
        fun `append - should start a new segment at a branch tip`() {
            // GIVEN
            val (_, rows) = segmentRows()
            val byHash = rows.associateBy { row -> row.commitHash }

            // THEN
            assertSoftly {
                val first = byHash.getValue("d1")
                val second = byHash.getValue("d2")
                first.segmentId shouldNotBe second.segmentId
                first.segmentId shouldNotBe byHash.getValue("h2").segmentId
                second.segmentId shouldNotBe byHash.getValue("h2").segmentId
                first.segmentId shouldNotBe byHash.getValue("m").segmentId
                second.segmentId shouldNotBe byHash.getValue("m").segmentId
            }
        }

        @Test
        fun `append - should give a merged branch its own segment`() {
            // GIVEN
            val trunk = GraphTrunk(tipHashes = setOf("m2"), historyHashes = setOf("m1"))
            val commits = listOf(
                commit("m2", "m1", "f1"),
                commit("f1", "m1"),
                commit("m1")
            )

            // WHEN
            val rows = GraphLayoutState(trunk = trunk).append(commits = commits)

            // THEN
            val merge = rows[0]
            val branch = rows[1]
            val base = rows[2]
            assertSoftly {
                val created = merge.edgesBottom.single { edge -> edge.toLane == 1 }
                created.segmentId shouldBe branch.segmentId
                branch.segmentId shouldNotBe merge.segmentId
                base.edgesTop.single { edge -> edge.fromLane == 1 }.segmentId shouldBe branch.segmentId
            }
        }

        @Test
        fun `append - should end a segment at the fork point`() {
            // GIVEN
            val (_, rows) = segmentRows()
            val byHash = rows.associateBy { row -> row.commitHash }
            val fork = byHash.getValue("m")

            // THEN
            assertSoftly {
                val continuing = fork.edgesTop.single { edge -> edge.fromLane == 1 }
                val ending = fork.edgesTop.single { edge -> edge.fromLane == 2 }
                continuing.segmentId shouldBe fork.segmentId
                ending.segmentId shouldNotBe fork.segmentId
                ending.segmentId shouldBe byHash.getValue("d1").segmentId
            }
        }
    }

    @Nested
    inner class RemoteOnlyLines {
        private val remoteChain = listOf(
            commit("r0", "r1"),
            commit("r1", "m"),
            commit("m", "base"),
            commit("base")
        )

        @Test
        fun `append - should use long dashed edges for a linear remote-only chain`() {
            // GIVEN
            val commits = listOf(commit("r0", "r1"), commit("r1"))
            val state = GraphLayoutState(remoteOnlyHashes = setOf("r0", "r1"))

            // WHEN
            val rows = state.append(commits = commits)

            // THEN
            assertSoftly {
                rows[0].edgesBottom.single().lineStyle shouldBe GraphEdgeLineStyle.DASHED
                rows[1].edgesTop.single().lineStyle shouldBe GraphEdgeLineStyle.DASHED
            }
        }

        @Test
        fun `append - should stop the dashed style at the shared local commit`() {
            // GIVEN
            val state = GraphLayoutState(remoteOnlyHashes = setOf("r0", "r1"))

            // WHEN
            val rows = state.append(commits = remoteChain)

            // THEN
            assertSoftly {
                rows[0].edgesBottom.single().lineStyle shouldBe GraphEdgeLineStyle.DASHED
                rows[1].edgesTop.single().lineStyle shouldBe GraphEdgeLineStyle.DASHED
                rows[1].edgesBottom.single().lineStyle shouldBe GraphEdgeLineStyle.DASHED
                rows[2].edgesTop.single().lineStyle shouldBe GraphEdgeLineStyle.DASHED
                rows[2].edgesBottom.single().lineStyle shouldBe GraphEdgeLineStyle.SOLID
                rows[3].edgesTop.single().lineStyle shouldBe GraphEdgeLineStyle.SOLID
            }
        }

        @Test
        fun `append - should keep ordinary local edges solid`() {
            // GIVEN
            val commits = listOf(commit("c0", "c1"), commit("c1"))

            // WHEN
            val rows = GraphLayoutState(remoteOnlyHashes = emptySet()).append(commits = commits)

            // THEN
            rows.flatMap { row -> row.edgesTop + row.edgesBottom }.forEach { edge ->
                edge.lineStyle shouldBe GraphEdgeLineStyle.SOLID
            }
        }

        @Test
        fun `append - should keep the head lead dotted even when its commit is remote-only`() {
            // GIVEN
            val commits = listOf(commit("other", "c0"), commit("c0"))
            val state = GraphLayoutState(headHash = "c0", remoteOnlyHashes = setOf("other", "c0"))

            // WHEN
            val rows = state.append(commits = commits)
            val lead = rows[0].edgesBottom.single { edge -> edge.isHeadLead }

            // THEN
            lead.lineStyle shouldBe GraphEdgeLineStyle.DOTTED
        }

        @Test
        fun `append - should dash extra-parent lanes that lead to a remote-only commit`() {
            // GIVEN
            val commits = listOf(
                commit("m", "base", "f"),
                commit("f", "base"),
                commit("base")
            )
            val state = GraphLayoutState(remoteOnlyHashes = setOf("f"))

            // WHEN
            val rows = state.append(commits = commits)

            // THEN
            assertSoftly {
                val merge = rows[0]
                merge.edgesBottom.single { edge -> edge.toLane == 0 }.lineStyle shouldBe GraphEdgeLineStyle.SOLID
                merge.edgesBottom.single { edge -> edge.toLane == 1 }.lineStyle shouldBe GraphEdgeLineStyle.DASHED
                rows[1].edgesTop.single { edge -> edge.fromLane == 1 }.lineStyle shouldBe GraphEdgeLineStyle.DASHED
                rows[1].edgesBottom.single { edge -> edge.fromLane == 1 }.lineStyle shouldBe GraphEdgeLineStyle.DASHED
                rows[2].edgesTop.single { edge -> edge.fromLane == 1 }.lineStyle shouldBe GraphEdgeLineStyle.DASHED
                rows[2].edgesTop.single { edge -> edge.fromLane == 0 }.lineStyle shouldBe GraphEdgeLineStyle.SOLID
            }
        }

        @Test
        fun `append - should preserve remote-only line styles across pages`() {
            // GIVEN
            val state = GraphLayoutState(remoteOnlyHashes = setOf("r0", "r1"))
            val whole = GraphLayoutState(remoteOnlyHashes = setOf("r0", "r1")).append(commits = remoteChain)

            // WHEN
            val paged = state.append(commits = remoteChain.take(2)) + state.append(commits = remoteChain.drop(2))

            // THEN
            paged shouldContainExactly whole
        }
    }
}