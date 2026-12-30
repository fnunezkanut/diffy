package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.git.WorktreeEntry
import com.github.fnunezkanut.bbcloud.git.view.BranchWorktreeState
import com.github.fnunezkanut.bbcloud.git.view.CurrentWorktreeInfo
import com.github.fnunezkanut.bbcloud.git.view.GitRefDecoration
import com.github.fnunezkanut.bbcloud.git.view.GitRefEntry
import com.github.fnunezkanut.bbcloud.git.view.GitRefKind
import com.github.fnunezkanut.bbcloud.git.view.GraphEdgeLineStyle
import com.github.fnunezkanut.bbcloud.git.view.GraphLayoutState
import com.github.fnunezkanut.bbcloud.git.view.GraphTrunk
import com.github.fnunezkanut.bbcloud.git.view.WorktreeLocation
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.kotest.matchers.types.shouldBeSameInstanceAs
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Path
import kotlin.time.Instant

@Tag("unit")
class GitViewUiStateTest {
    private val repository = GitViewRepository(root = Path.of("/nonexistent/repo"), workspace = "acme", repoSlug = "repo", remoteName = "origin")

    @Test
    fun `initial state - should not show automatic fetch progress`() {
        // WHEN
        val state = GitViewUiState(repository = repository)

        // THEN
        state.backgroundFetchInProgress shouldBe false
    }

    private fun ref(kind: GitRefKind, shortName: String): GitRefEntry {
        return GitRefEntry(
            kind = kind,
            fullName = "refs/x/$shortName",
            shortName = shortName,
            remote = if (kind == GitRefKind.REMOTE) shortName.substringBefore('/') else null,
            targetHash = "h",
            isHead = false,
            upstream = null,
            ahead = 0,
            behind = 0,
            upstreamGone = false
        )
    }

    private fun sidebarPullRequest(id: Long, title: String): SidebarPullRequest {
        return SidebarPullRequest(
            id = id,
            title = title,
            updatedOn = Instant.parse("2026-01-02T00:00:00Z"),
            isDraft = false,
            webUrl = "https://example.test/pull-requests/$id"
        )
    }

    @Nested
    inner class MasterCheckbox {
        @Test
        fun `masterCheckboxState - should be off for no entries or only unstaged entries`() {
            // THEN
            assertSoftly {
                masterCheckboxState(entries = emptyList()) shouldBe MasterCheckboxState.OFF
                masterCheckboxState(entries = listOf(testEntry("a"), testEntry("b", untracked = true))) shouldBe MasterCheckboxState.OFF
            }
        }

        @Test
        fun `masterCheckboxState - should be on when every file is staged and ignore conflicts`() {
            // GIVEN
            val entries = listOf(testEntry("a", index = 'M', workTree = '.'), testEntry("b", conflicted = true))

            // THEN
            masterCheckboxState(entries = entries) shouldBe MasterCheckboxState.ON
        }

        @Test
        fun `masterCheckboxState - should be indeterminate for a mix or a partially staged file`() {
            // THEN
            assertSoftly {
                masterCheckboxState(entries = listOf(testEntry("a", index = 'M', workTree = '.'), testEntry("b"))) shouldBe MasterCheckboxState.INDETERMINATE
                masterCheckboxState(entries = listOf(testEntry("a", index = 'M', workTree = 'M'))) shouldBe MasterCheckboxState.INDETERMINATE
            }
        }
    }

    @Test
    fun `refChipsFor - should order the HEAD branch first and mark branches locked by another worktree`() {
        // GIVEN
        val commit = testCommit("c0").copy(
            decorations = listOf(
                GitRefDecoration.RemoteHead(remote = "origin"),
                GitRefDecoration.RemoteBranch(remote = "origin", name = "main"),
                GitRefDecoration.Tag(name = "1.18.0"),
                GitRefDecoration.LocalBranch(name = "main", isHead = false),
                GitRefDecoration.LocalBranch(name = "1.19.0", isHead = true),
                GitRefDecoration.Stash
            )
        )
        val locked = BranchWorktreeState.LockedByOtherWorktree(
            worktrees = listOf(WorktreeLocation(path = Path.of("/wt"), isMainWorktree = true, pullRequestId = null, isMissing = false, isGitLocked = false))
        )

        // WHEN
        val chips = refChipsFor(commit = commit, branchWorktreeStates = mapOf("main" to locked))

        // THEN
        assertSoftly {
            chips.map { chip -> chip.label } shouldContainExactly listOf("1.19.0", "main", "1.18.0", "origin/main", "origin/HEAD")
            chips[0].isHead shouldBe true
            chips[1].isLockedByOtherWorktree shouldBe true
            chips[0].isLockedByOtherWorktree shouldBe false
        }
    }

    @Nested
    inner class TableRows {
        @Test
        fun `tableRows - should add a linked uncommitted changes row when HEAD is the first commit`() {
            // GIVEN
            val commits = listOf(testCommit("c0", "c1"), testCommit("c1"))
            val state = GitViewUiState(
                repository = repository,
                commits = commits,
                graphRows = GraphLayoutState().append(commits = commits),
                statusEntries = listOf(testEntry("a")),
                branchInfo = testBranchInfo(headHash = "c0")
            )

            // WHEN
            val rows = tableRows(state = state)

            // THEN
            rows shouldHaveSize 3
            val workingTree = rows.first().shouldBeInstanceOf<CommitTableRow.WorkingTree>()
            val workingEdge = workingTree.graph.edgesBottom.single()
            val headEdge = rows[1].graph.edgesTop.single()
            assertSoftly {
                workingTree.graph.isWorkingTree shouldBe true
                workingTree.graph.colorIndex shouldBe GraphLayoutState.SELECTED_COLOR_INDEX
                workingEdge.lineStyle shouldBe GraphEdgeLineStyle.DOTTED
                workingEdge.colorIndex shouldBe GraphLayoutState.SELECTED_COLOR_INDEX
                workingTree.pendingCount shouldBe 1
                headEdge.lineStyle shouldBe GraphEdgeLineStyle.DOTTED
                headEdge.colorIndex shouldBe GraphLayoutState.SELECTED_COLOR_INDEX
            }
        }

        @Test
        fun `tableRows - should not link the row without a head lead when HEAD is not the first commit`() {
            // GIVEN
            val commits = listOf(testCommit("other", "c0"), testCommit("c0"))
            val state = GitViewUiState(
                repository = repository,
                commits = commits,
                graphRows = GraphLayoutState().append(commits = commits),
                statusEntries = listOf(testEntry("a")),
                branchInfo = testBranchInfo(headHash = "c0")
            )

            // WHEN
            val rows = tableRows(state = state)

            // THEN
            assertSoftly {
                rows.first().graph.edgesBottom.shouldBeEmpty()
                rows[1].graph.edgesTop.shouldBeEmpty()
            }
        }

        @Test
        fun `tableRows - should mark commits in the unpushed set as unpushed`() {
            // GIVEN
            val commits = listOf(testCommit("c0", "c1"), testCommit("c1"))
            val state = GitViewUiState(
                repository = repository,
                commits = commits,
                graphRows = GraphLayoutState().append(commits = commits),
                unpushedHashes = setOf("c0")
            )

            // WHEN
            val rows = tableRows(state = state)

            // THEN
            rows.map { row -> row.graph.isUnpushed } shouldContainExactly listOf(true, false)
        }

        @Test
        fun `tableRows - should not mark any commit when the unpushed set is empty`() {
            // GIVEN
            val commits = listOf(testCommit("c0", "c1"), testCommit("c1"))
            val state = GitViewUiState(repository = repository, commits = commits, graphRows = GraphLayoutState().append(commits = commits))

            // THEN
            tableRows(state = state).map { row -> row.graph.isUnpushed } shouldContainExactly listOf(false, false)
        }

        @Test
        fun `tableRows - should preserve remote-only line styles when selection recolors the lane`() {
            // GIVEN
            val commits = listOf(
                testCommit("r0", "r1"),
                testCommit("r1", "m"),
                testCommit("m", "base"),
                testCommit("base")
            )
            val graphRows = GraphLayoutState(remoteOnlyHashes = setOf("r0", "r1")).append(commits = commits)
            val state = GitViewUiState(
                repository = repository,
                commits = commits,
                graphRows = graphRows,
                highlightedCommitHash = "r0"
            )

            // WHEN
            val rows = tableRows(state = state).filterIsInstance<CommitTableRow.Commit>()

            // THEN
            assertSoftly {
                rows[0].graph.edgesBottom.single().lineStyle shouldBe GraphEdgeLineStyle.DASHED
                rows[1].graph.edgesTop.single().lineStyle shouldBe GraphEdgeLineStyle.DASHED
                rows[1].graph.edgesBottom.single().lineStyle shouldBe GraphEdgeLineStyle.DASHED
                rows[2].graph.edgesTop.single().lineStyle shouldBe GraphEdgeLineStyle.DASHED
                rows[2].graph.edgesBottom.single().lineStyle shouldBe GraphEdgeLineStyle.SOLID
                rows[3].graph.edgesTop.single().lineStyle shouldBe GraphEdgeLineStyle.SOLID
            }
        }

        @Test
        fun `tableRows - should keep the unpushed flag on the first commit when the uncommitted changes link is added`() {
            // GIVEN
            val commits = listOf(testCommit("c0", "c1"), testCommit("c1"))
            val state = GitViewUiState(
                repository = repository,
                commits = commits,
                graphRows = GraphLayoutState().append(commits = commits),
                unpushedHashes = setOf("c0"),
                statusEntries = listOf(testEntry("a")),
                branchInfo = testBranchInfo(headHash = "c0")
            )

            // WHEN
            val rows = tableRows(state = state)

            // THEN
            assertSoftly {
                rows[0].graph.isUnpushed shouldBe false
                rows[1].graph.isUnpushed shouldBe true
                rows[1].graph.edgesTop.single().lineStyle shouldBe GraphEdgeLineStyle.DOTTED
                rows[2].graph.isUnpushed shouldBe false
            }
        }

        @Test
        fun `tableRows - should list only commits when nothing is pending`() {
            // GIVEN
            val commits = listOf(testCommit("c0"))
            val state = GitViewUiState(repository = repository, commits = commits, graphRows = GraphLayoutState().append(commits = commits))

            // THEN
            tableRows(state = state).single().shouldBeInstanceOf<CommitTableRow.Commit>()
        }

        @Test
        fun `tableRows - should place the uncommitted changes row on the head lead lane`() {
            // GIVEN
            val commits = listOf(testCommit("other", "c0"), testCommit("c0"))
            val layout = GraphLayoutState(headHash = "c0")
            val graphRows = layout.append(commits = commits)
            val lead = layout.headLead.shouldNotBeNull()
            val state = GitViewUiState(
                repository = repository,
                commits = commits,
                graphRows = graphRows,
                graphHeadLead = lead,
                statusEntries = listOf(testEntry("a")),
                branchInfo = testBranchInfo(headHash = "c0")
            )

            // WHEN
            val rows = tableRows(state = state)

            // THEN
            val workingTree = rows[0].shouldBeInstanceOf<CommitTableRow.WorkingTree>()
            val other = rows[1].graph
            val head = rows[2].graph
            val workingEdge = workingTree.graph.edgesBottom.single()
            val otherTop = other.edgesTop.single { edge -> edge.isHeadLead }
            val otherBottom = other.edgesBottom.single { edge -> edge.isHeadLead }
            val headTop = head.edgesTop.single { edge -> edge.isHeadLead }
            assertSoftly {
                workingTree.graph.nodeLane shouldBe lead.lane
                workingTree.graph.colorIndex shouldBe GraphLayoutState.SELECTED_COLOR_INDEX
                workingEdge.lineStyle shouldBe GraphEdgeLineStyle.DOTTED
                workingEdge.isHeadLead shouldBe true
                workingEdge.colorIndex shouldBe GraphLayoutState.SELECTED_COLOR_INDEX
                otherTop.colorIndex shouldBe GraphLayoutState.SELECTED_COLOR_INDEX
                otherBottom.colorIndex shouldBe GraphLayoutState.SELECTED_COLOR_INDEX
                headTop.colorIndex shouldBe GraphLayoutState.SELECTED_COLOR_INDEX
                head.colorIndex shouldBe GraphLayoutState.SELECTED_COLOR_INDEX
            }
        }

        @Test
        fun `tableRows - should remove the head lead edges when nothing is pending`() {
            // GIVEN
            val commits = listOf(testCommit("other", "c0"), testCommit("c0"))
            val layout = GraphLayoutState(headHash = "c0")
            val graphRows = layout.append(commits = commits)
            val state = GitViewUiState(
                repository = repository,
                commits = commits,
                graphRows = graphRows,
                graphHeadLead = layout.headLead,
                branchInfo = testBranchInfo(headHash = "c0")
            )

            // WHEN
            val rows = tableRows(state = state)

            // THEN
            assertSoftly {
                rows.shouldHaveSize(2)
                rows.filterIsInstance<CommitTableRow.WorkingTree>().shouldBeEmpty()
                rows.flatMap { row -> row.graph.edgesTop + row.graph.edgesBottom }
                    .none { edge -> edge.isHeadLead } shouldBe true
                rows.map { row -> row.graph.laneCount } shouldContainExactly graphRows.map { row -> row.laneCount }
            }
        }

        @Test
        fun `tableRows - should color the highlighted branch and not the checked-out branch`() {
            // GIVEN
            val commits = listOf(
                testCommit("d1", "m"),
                testCommit("d2", "m"),
                testCommit("h2", "h1"),
                testCommit("h1", "m"),
                testCommit("m")
            )
            val trunk = GraphTrunk(tipHashes = setOf("m"), historyHashes = emptySet())
            val layout = GraphLayoutState(trunk = trunk, headHash = "h2")
            val graphRows = layout.append(commits = commits)
            val lead = layout.headLead.shouldNotBeNull()
            val state = GitViewUiState(
                repository = repository,
                commits = commits,
                graphRows = graphRows,
                graphHeadLead = lead,
                statusEntries = listOf(testEntry("a")),
                highlightedCommitHash = "d1",
                branchInfo = testBranchInfo(head = "feature", headHash = "h2")
            )

            // WHEN
            val rows = tableRows(state = state)
            val byHash = rows.filterIsInstance<CommitTableRow.Commit>().associateBy { row -> row.commit.hash }
            val workingTree = rows.first().shouldBeInstanceOf<CommitTableRow.WorkingTree>()
            val highlighted = byHash.getValue("d1")
            val highlightedEdges = rows.flatMap { row -> row.graph.edgesTop + row.graph.edgesBottom }
                .filter { edge -> edge.segmentId == highlighted.graph.segmentId }

            // THEN
            assertSoftly {
                highlighted.graph.colorIndex shouldBe GraphLayoutState.SELECTED_COLOR_INDEX
                highlightedEdges.isEmpty() shouldBe false
                highlightedEdges.forEach { edge ->
                    edge.colorIndex shouldBe GraphLayoutState.SELECTED_COLOR_INDEX
                }
                byHash.getValue("h2").graph.colorIndex shouldBe lead.colorIndex
                byHash.getValue("h1").graph.colorIndex shouldBe lead.colorIndex
                workingTree.graph.colorIndex shouldBe lead.colorIndex
                workingTree.graph.edgesBottom.single().colorIndex shouldBe lead.colorIndex
                rows.flatMap { row -> row.graph.edgesTop + row.graph.edgesBottom }
                    .filter { edge -> edge.isHeadLead }
                    .forEach { edge -> edge.colorIndex shouldBe lead.colorIndex }
            }
        }

        @Test
        fun `tableRows - should keep the main line green when a main commit is highlighted`() {
            // GIVEN
            val commits = listOf(
                testCommit("f", "m"),
                testCommit("m", "m0"),
                testCommit("m0")
            )
            val trunk = GraphTrunk(tipHashes = setOf("m"), historyHashes = setOf("m", "m0"))
            val layout = GraphLayoutState(trunk = trunk, headHash = "f")
            val state = GitViewUiState(
                repository = repository,
                commits = commits,
                graphRows = layout.append(commits = commits),
                graphHeadLead = layout.headLead,
                highlightedCommitHash = "m",
                branchInfo = testBranchInfo(head = "feature", headHash = "f")
            )

            // WHEN
            val rows = tableRows(state = state)
            val byHash = rows.filterIsInstance<CommitTableRow.Commit>().associateBy { row -> row.commit.hash }

            // THEN
            assertSoftly {
                byHash.getValue("m").graph.colorIndex shouldBe GraphLayoutState.TRUNK_COLOR_INDEX
                byHash.getValue("m0").graph.colorIndex shouldBe GraphLayoutState.TRUNK_COLOR_INDEX
                val trunkEdges = rows.flatMap { row -> row.graph.edgesTop + row.graph.edgesBottom }
                    .filter { edge -> edge.isTrunk }
                trunkEdges.isEmpty() shouldBe false
                trunkEdges.forEach { edge ->
                    edge.colorIndex shouldBe GraphLayoutState.TRUNK_COLOR_INDEX
                    edge.colorIndex shouldNotBe GraphLayoutState.SELECTED_COLOR_INDEX
                }
            }
        }

        @Test
        fun `tableRows - should fall back to the checked-out branch when the highlighted commit is not loaded`() {
            // GIVEN
            val commits = listOf(testCommit("other", "c0"), testCommit("c0"))
            val layout = GraphLayoutState(headHash = "c0")
            val graphRows = layout.append(commits = commits)
            val state = GitViewUiState(
                repository = repository,
                commits = commits,
                graphRows = graphRows,
                graphHeadLead = layout.headLead,
                highlightedCommitHash = "not-loaded",
                branchInfo = testBranchInfo(headHash = "c0")
            )

            // WHEN
            val rows = tableRows(state = state)

            // THEN
            selectedSegment(state = state) shouldBe layout.headLead.shouldNotBeNull().segmentId
            rows.last().graph.colorIndex shouldBe GraphLayoutState.SELECTED_COLOR_INDEX
        }

        @Test
        fun `tableRows - should keep row instances without selected or lead edges unchanged`() {
            // GIVEN
            val commits = listOf(testCommit("c0", "c1"), testCommit("c1"))
            val graphRows = GraphLayoutState().append(commits = commits)
            val state = GitViewUiState(repository = repository, commits = commits, graphRows = graphRows)

            // WHEN
            val rows = tableRows(state = state)

            // THEN
            assertSoftly {
                rows[0].graph shouldBeSameInstanceAs graphRows[0]
                rows[1].graph shouldBeSameInstanceAs graphRows[1]
            }
        }
    }

    @Test
    fun `refChipsFor - should tint main branches green and selected branches purple`() {
        // GIVEN
        val commit = testCommit("c0").copy(
            decorations = listOf(
                GitRefDecoration.LocalBranch(name = "main", isHead = false),
                GitRefDecoration.RemoteBranch(remote = "origin", name = "main"),
                GitRefDecoration.LocalBranch(name = "1.20.0", isHead = true),
                GitRefDecoration.Tag(name = "v1"),
                GitRefDecoration.RemoteHead(remote = "origin")
            )
        )

        // WHEN
        val selected = refChipsFor(commit = commit, branchWorktreeStates = emptyMap(), selected = true)
            .associateBy { chip -> chip.label }
        val unselected = refChipsFor(commit = commit, branchWorktreeStates = emptyMap(), selected = false)
            .associateBy { chip -> chip.label }

        // THEN
        assertSoftly {
            selected.getValue("main").tint shouldBe RefChipTint.TRUNK
            selected.getValue("origin/main").tint shouldBe RefChipTint.TRUNK
            selected.getValue("1.20.0").tint shouldBe RefChipTint.SELECTED
            selected.getValue("v1").tint shouldBe RefChipTint.DEFAULT
            selected.getValue("origin/HEAD").tint shouldBe RefChipTint.DEFAULT
            unselected.getValue("main").tint shouldBe RefChipTint.TRUNK
            unselected.getValue("origin/main").tint shouldBe RefChipTint.TRUNK
            unselected.getValue("1.20.0").tint shouldBe RefChipTint.DEFAULT
            unselected.getValue("v1").tint shouldBe RefChipTint.DEFAULT
            unselected.getValue("origin/HEAD").tint shouldBe RefChipTint.DEFAULT
        }
    }

    @Test
    fun `filteredSidebar - should filter every section by name`() {
        // GIVEN
        val state = GitViewUiState(
            repository = repository,
            refs = listOf(
                ref(GitRefKind.LOCAL, "main"),
                ref(GitRefKind.LOCAL, "feature/main-fix"),
                ref(GitRefKind.LOCAL, "other"),
                ref(GitRefKind.TAG, "1.18.0"),
                ref(GitRefKind.REMOTE, "origin/main")
            ),
            sidebarFilter = "MAIN"
        )

        // WHEN
        val sidebar = filteredSidebar(state = state)

        // THEN
        assertSoftly {
            sidebar.localWorktrees.flatMap { node -> node.branches }.map { branch -> branch.shortName } shouldContainExactly listOf("feature/main-fix", "main")
            sidebar.tags.shouldBeEmpty()
            sidebar.remoteTree shouldHaveSize 1
        }
    }

    @Test
    fun `filteredSidebar - should filter pull requests by number and title, ignoring case`() {
        // GIVEN
        val first = sidebarPullRequest(id = 839, title = "Add opportunities filter")
        val second = sidebarPullRequest(id = 840, title = "Other change")
        val loaded = GitViewUiState(
            repository = repository,
            pullRequests = SidebarPullRequestsState.Loaded(pullRequests = listOf(first, second))
        )

        // WHEN
        val byTitle = filteredSidebar(state = loaded.copy(sidebarFilter = "OPPORTUNITIES"))
        val byNumber = filteredSidebar(state = loaded.copy(sidebarFilter = "839"))

        // THEN
        assertSoftly {
            byTitle.pullRequests shouldContainExactly listOf(first)
            byNumber.pullRequests shouldContainExactly listOf(first)
        }
    }

    @Test
    fun `filteredSidebar - should list no pull requests unless Loaded`() {
        // GIVEN
        val states = listOf(
            SidebarPullRequestsState.Hidden,
            SidebarPullRequestsState.NotLoaded,
            SidebarPullRequestsState.Loading,
            SidebarPullRequestsState.NotConfigured,
            SidebarPullRequestsState.Failed
        )

        // THEN
        assertSoftly {
            states.forEach { pullRequestsState ->
                val state = GitViewUiState(repository = repository, pullRequests = pullRequestsState)
                filteredSidebar(state = state).pullRequests.shouldBeEmpty()
            }
        }
    }

    @Test
    fun `pullRequestsSectionVisible - should be false only for Hidden`() {
        // GIVEN
        val base = GitViewUiState(repository = repository)
        val nonHidden = listOf(
            SidebarPullRequestsState.NotLoaded,
            SidebarPullRequestsState.Loading,
            SidebarPullRequestsState.NotConfigured,
            SidebarPullRequestsState.Loaded(pullRequests = emptyList()),
            SidebarPullRequestsState.Failed
        )

        // THEN
        assertSoftly {
            pullRequestsSectionVisible(state = base.copy(pullRequests = SidebarPullRequestsState.Hidden)) shouldBe false
            nonHidden.forEach { pullRequestsState ->
                pullRequestsSectionVisible(state = base.copy(pullRequests = pullRequestsState)) shouldBe true
            }
        }
    }

    @Test
    fun `collapsedSidebarSections - should start with Pull Requests, Tags and Remotes collapsed`() {
        // WHEN
        val state = GitViewUiState(repository = repository)

        // THEN
        state.collapsedSidebarSections shouldBe setOf(SidebarSection.PULL_REQUESTS, SidebarSection.TAGS, SidebarSection.REMOTES)
    }

    @Test
    fun `localBranchesMissingOnRemote - should list branches without a remote branch`() {
        // GIVEN
        val refs = listOf(
            ref(GitRefKind.LOCAL, "pushed").copy(upstream = "origin/pushed"),
            ref(GitRefKind.LOCAL, "same-name"),
            ref(GitRefKind.LOCAL, "gone-upstream").copy(upstream = "origin/gone-upstream", upstreamGone = true),
            ref(GitRefKind.LOCAL, "local-only"),
            ref(GitRefKind.REMOTE, "origin/pushed"),
            ref(GitRefKind.REMOTE, "origin/same-name")
        )

        // WHEN
        val missing = localBranchesMissingOnRemote(refs = refs)

        // THEN
        missing shouldBe setOf("gone-upstream", "local-only")
    }

    @Test
    fun `changesViewVisible - should follow workingTreeSelected`() {
        // GIVEN
        val state = GitViewUiState(repository = repository)

        // THEN
        assertSoftly {
            changesViewVisible(state = state) shouldBe false
            changesViewVisible(state = state.copy(workingTreeSelected = true)) shouldBe true
        }
    }

    @Test
    fun `bottomAreaVisible - should hide when there is no useful bottom content`() {
        // GIVEN
        val clean = GitViewUiState(repository = repository)
        val pending = clean.copy(statusEntries = listOf(testEntry("a.txt")))

        // THEN
        assertSoftly {
            bottomAreaVisible(state = clean) shouldBe false
            bottomAreaVisible(state = clean.copy(workingTreeSelected = true)) shouldBe false
            bottomAreaVisible(state = pending) shouldBe false
        }
    }

    @Test
    fun `bottomAreaVisible - should show selected pending changes or commit detail`() {
        // GIVEN
        val clean = GitViewUiState(repository = repository)
        val pending = clean.copy(statusEntries = listOf(testEntry("a.txt")))

        // THEN
        assertSoftly {
            bottomAreaVisible(state = pending.copy(workingTreeSelected = true)) shouldBe true
            bottomAreaVisible(state = clean.copy(highlightedCommitHash = "c1")) shouldBe true
            bottomAreaVisible(state = pending.copy(highlightedCommitHash = "c1")) shouldBe true
        }
    }

    @Test
    fun `pendingDiffChain - should keep list order and point at the selected file`() {
        // GIVEN
        val entries = listOf(testEntry("a.txt"), testEntry("b.txt"), testEntry("c.txt"))

        // WHEN
        val chain = pendingDiffChain(entries = entries, selectedPath = "b.txt", itemFor = { entry -> entry.path })

        // THEN
        assertSoftly {
            chain?.items shouldBe listOf("a.txt", "b.txt", "c.txt")
            chain?.selectedIndex shouldBe 1
        }
    }

    @Test
    fun `pendingDiffChain - should skip files without a diff item and adjust the index`() {
        // GIVEN
        val entries = listOf(testEntry("a.txt"), testEntry("b.txt"), testEntry("c.txt"))

        // WHEN
        val chain = pendingDiffChain(entries = entries, selectedPath = "c.txt", itemFor = { entry -> entry.path.takeUnless { path -> path == "a.txt" } })

        // THEN
        assertSoftly {
            chain?.items shouldBe listOf("b.txt", "c.txt")
            chain?.selectedIndex shouldBe 1
        }
    }

    @Test
    fun `pendingDiffChain - should be null when the selected file has no diff item`() {
        // GIVEN
        val entries = listOf(testEntry("a.txt"), testEntry("b.txt"))

        // WHEN
        val chain = pendingDiffChain(entries = entries, selectedPath = "a.txt", itemFor = { entry -> entry.path.takeUnless { path -> path == "a.txt" } })

        // THEN
        chain.shouldBeNull()
    }

    @Test
    fun `pendingDiffChain - should be null when the selected file is not pending`() {
        // GIVEN
        val entries = listOf(testEntry("a.txt"))

        // WHEN
        val chain = pendingDiffChain(entries = entries, selectedPath = "missing.txt", itemFor = { entry -> entry.path })

        // THEN
        chain.shouldBeNull()
    }

    @Test
    fun `currentBranchWorktreeLabel - should report also checked out, and none otherwise`() {
        // GIVEN
        val elsewhere = WorktreeLocation(path = Path.of("/copy"), isMainWorktree = false, pullRequestId = null, isMissing = false, isGitLocked = false)
        val base = GitViewUiState(repository = repository, branchInfo = testBranchInfo(head = "main"))

        // THEN
        assertSoftly {
            currentBranchWorktreeLabel(state = base.copy(branchWorktreeStates = mapOf("main" to BranchWorktreeState.CheckedOutHereOnly))) shouldBe
                CurrentBranchWorktreeLabel.None
            currentBranchWorktreeLabel(
                state = base.copy(branchWorktreeStates = mapOf("main" to BranchWorktreeState.CheckedOutHereAndElsewhere(others = listOf(elsewhere))))
            ) shouldBe CurrentBranchWorktreeLabel.AlsoCheckedOut(others = listOf(elsewhere))
            currentBranchWorktreeLabel(state = base.copy(branchInfo = testBranchInfo(initial = true))) shouldBe CurrentBranchWorktreeLabel.None
        }
    }

    @Test
    fun `branchHeaderVisible - should show the row only for an operation, another checkout or a missing worktree`() {
        // GIVEN
        val elsewhere = WorktreeLocation(path = Path.of("/copy"), isMainWorktree = false, pullRequestId = null, isMissing = false, isGitLocked = false)
        val base = GitViewUiState(
            repository = repository,
            branchInfo = testBranchInfo(head = "main"),
            branchWorktreeStates = mapOf("main" to BranchWorktreeState.CheckedOutHereOnly)
        )
        val alsoElsewhere = base.copy(
            branchWorktreeStates = mapOf("main" to BranchWorktreeState.CheckedOutHereAndElsewhere(others = listOf(elsewhere)))
        )
        val prunable = WorktreeEntry(
            path = Path.of("/nonexistent/gone"),
            head = "a",
            branchName = "feature",
            isBare = false,
            isDetached = false,
            isLocked = false,
            lockReason = null,
            isPrunable = true
        )

        // THEN
        assertSoftly {
            branchHeaderVisible(state = base) shouldBe false
            branchHeaderVisible(state = base.copy(operationState = GitOperationState.REBASING)) shouldBe true
            branchHeaderVisible(state = alsoElsewhere) shouldBe true
            branchHeaderVisible(
                state = base.copy(currentWorktree = CurrentWorktreeInfo(pullRequestId = 7, isLinkedWorktree = true, mainWorktreePath = null))
            ) shouldBe false
            branchHeaderVisible(
                state = base.copy(
                    currentWorktree = CurrentWorktreeInfo(pullRequestId = null, isLinkedWorktree = true, mainWorktreePath = Path.of("/main"))
                )
            ) shouldBe false
            branchHeaderVisible(
                state = base.copy(
                    operationState = GitOperationState.REBASING,
                    currentWorktree = CurrentWorktreeInfo(pullRequestId = 7, isLinkedWorktree = true, mainWorktreePath = null)
                )
            ) shouldBe true
            branchHeaderVisible(state = base.copy(worktrees = listOf(prunable))) shouldBe true
        }
    }

    @Test
    fun `otherWorktrees - should list every worktree except the current one`() {
        // GIVEN
        val state = GitViewUiState(
            repository = repository,
            worktrees = listOf(
                WorktreeEntry(
                    path = Path.of("/nonexistent/repo"),
                    head = "a",
                    branchName = "main",
                    isBare = false,
                    isDetached = false,
                    isLocked = false,
                    lockReason = null,
                    isPrunable = false
                ),
                WorktreeEntry(
                    path = Path.of("/nonexistent/gone"),
                    head = "b",
                    branchName = "old",
                    isBare = false,
                    isDetached = false,
                    isLocked = false,
                    lockReason = null,
                    isPrunable = true
                )
            )
        )

        // WHEN
        val others = otherWorktrees(state = state)

        // THEN
        assertSoftly {
            others.single().path shouldBe Path.of("/nonexistent/gone")
            others.single().isMissing shouldBe true
            hasPrunableWorktrees(state = state) shouldBe true
        }
    }

    @Test
    fun `middleEllipsis - should shorten long names in the middle and keep short names`() {
        // THEN
        assertSoftly {
            middleEllipsis(name = "origin/dependabot/gradle/org.jetbrains.compose.runtime-runtime-1.12.2", maxChars = 40).length shouldBe 40
            middleEllipsis(name = "origin/dependabot/gradle/org.jetbrains.compose.runtime-runtime-1.12.2", maxChars = 40) shouldBe
                "origin/dependabot/g…ntime-runtime-1.12.2"
            middleEllipsis(name = "main", maxChars = 40) shouldBe "main"
        }
    }

    private fun commitState(
        entries: List<com.github.fnunezkanut.bbcloud.git.view.GitStatusEntry> = listOf(testEntry("a", index = 'M', workTree = '.')),
        message: String = "msg",
        author: com.github.fnunezkanut.bbcloud.git.view.GitCommitAuthor? = com.github.fnunezkanut.bbcloud.git.view.GitCommitAuthor(
            name = "N",
            email = "n@example.com"
        ),
        init: GitViewUiState.() -> GitViewUiState = { this }
    ): GitViewUiState {
        return GitViewUiState(repository = repository, statusEntries = entries, commitMessage = message, commitAuthor = author).init()
    }

    @Nested
    inner class CommitPanel {
        @Test
        fun `commitPanelVisible - should follow pending files and a running commit`() {
            assertSoftly {
                commitPanelVisible(commitState(entries = emptyList())) shouldBe false
                commitPanelVisible(commitState()) shouldBe true
                commitPanelVisible(commitState(entries = emptyList()) { copy(commitInProgress = true) }) shouldBe true
            }
        }

        @Test
        fun `commitBlocker - should be null for a staged file with a message and an author`() {
            commitBlocker(commitState()).shouldBeNull()
        }

        @Test
        fun `commitBlocker - should report each blocker`() {
            assertSoftly {
                commitBlocker(commitState { copy(commitInProgress = true) }) shouldBe CommitBlocker.IN_PROGRESS
                commitBlocker(commitState { copy(stagingInProgress = true) }) shouldBe CommitBlocker.IN_PROGRESS
                commitBlocker(commitState { copy(commitAuthorUpdateInProgress = true) }) shouldBe CommitBlocker.IN_PROGRESS
                commitBlocker(commitState(entries = listOf(testEntry("c", conflicted = true)))) shouldBe CommitBlocker.CONFLICTS
                commitBlocker(commitState { copy(operationState = GitOperationState.REBASING) }) shouldBe CommitBlocker.REBASING
                commitBlocker(commitState(entries = listOf(testEntry("a")))) shouldBe CommitBlocker.NOTHING_STAGED
                commitBlocker(commitState(message = "  ")) shouldBe CommitBlocker.EMPTY_MESSAGE
                commitBlocker(commitState(author = com.github.fnunezkanut.bbcloud.git.view.GitCommitAuthor(name = "", email = "x"))) shouldBe
                    CommitBlocker.NO_AUTHOR
            }
        }

        @Test
        fun `commitBlocker - should report in progress while Kiro writes the message`() {
            commitBlocker(commitState { copy(commitMessageGenerating = true) }) shouldBe CommitBlocker.IN_PROGRESS
        }

        @Test
        fun `commitMessageGenerationEnabled - should need Kiro, a staged file and no running commit`() {
            assertSoftly {
                commitMessageGenerationEnabled(commitState { copy(kiroCommitMessageAvailable = true) }) shouldBe true
                commitMessageGenerationEnabled(commitState { copy(kiroCommitMessageAvailable = true, commitMessageGenerating = true) }) shouldBe true
                commitMessageGenerationEnabled(commitState()) shouldBe false
                commitMessageGenerationEnabled(commitState(entries = listOf(testEntry("a"))) { copy(kiroCommitMessageAvailable = true) }) shouldBe false
                commitMessageGenerationEnabled(commitState { copy(kiroCommitMessageAvailable = true, commitInProgress = true) }) shouldBe false
            }
        }

        @Test
        fun `commitAuthorSettingsAvailable - should require a loaded author and no running writes`() {
            assertSoftly {
                commitAuthorSettingsAvailable(commitState(author = null)) shouldBe false
                commitAuthorSettingsAvailable(commitState()) shouldBe true
                commitAuthorSettingsAvailable(commitState { copy(commitInProgress = true) }) shouldBe false
                commitAuthorSettingsAvailable(commitState { copy(commitAuthorUpdateInProgress = true) }) shouldBe false
            }
        }

        @Test
        fun `stagedFileCount - should count staged and partially staged files only`() {
            val entries = listOf(
                testEntry("a", index = 'M', workTree = '.'),
                testEntry("b", index = 'M', workTree = 'M'),
                testEntry("c", index = '.', workTree = 'M')
            )

            stagedFileCount(commitState(entries = entries)) shouldBe 2
        }

        @Test
        fun `commitAuthorLabel - should be null when a part is missing`() {
            assertSoftly {
                commitAuthorLabel(com.github.fnunezkanut.bbcloud.git.view.GitCommitAuthor(name = "N", email = "e@x")) shouldBe "N <e@x>"
                commitAuthorLabel(com.github.fnunezkanut.bbcloud.git.view.GitCommitAuthor(name = "N", email = "")).shouldBeNull()
                commitAuthorLabel(null).shouldBeNull()
            }
        }
    }

    @Nested
    inner class PushTargetRules {
        private fun pushState(
            info: com.github.fnunezkanut.bbcloud.git.view.GitStatusBranchInfo?,
            remotes: List<String>,
            refs: List<GitRefEntry> = emptyList()
        ): GitViewUiState {
            return GitViewUiState(
                repository = repository,
                branchInfo = info,
                remoteNames = remotes,
                refs = refs
            )
        }

        @Test
        fun `pushTarget - should use structured upstream fields when a remote name contains a slash`() {
            // GIVEN
            val head = GitRefEntry(
                kind = GitRefKind.LOCAL,
                fullName = "refs/heads/topic",
                shortName = "topic",
                remote = null,
                targetHash = "h",
                isHead = true,
                upstream = "a/b/feature/x",
                ahead = 1,
                behind = 0,
                upstreamGone = false,
                upstreamRemote = "a/b",
                upstreamBranch = "feature/x"
            )

            // WHEN
            val target = pushTarget(
                pushState(
                    info = testBranchInfo(head = "topic", upstream = "a/b/feature/x"),
                    remotes = listOf("a", "a/b"),
                    refs = listOf(head)
                )
            )

            // THEN
            target shouldBe PushTarget(remote = "a/b", branch = "feature/x", setUpstream = false)
        }

        @Test
        fun `pushTarget - should use the upstream and keep slashes in the branch`() {
            // WHEN
            val target = pushTarget(pushState(info = testBranchInfo(head = "x", upstream = "origin/feature/x"), remotes = listOf("origin")))

            // THEN
            target shouldBe PushTarget(remote = "origin", branch = "feature/x", setUpstream = false)
        }

        @Test
        fun `pushTarget - should fall back to origin with set upstream`() {
            assertSoftly {
                pushTarget(pushState(info = testBranchInfo(head = "dev"), remotes = listOf("fork", "origin"))) shouldBe
                    PushTarget(remote = "origin", branch = "dev", setUpstream = true)
                pushTarget(pushState(info = testBranchInfo(head = "dev"), remotes = listOf("fork"))) shouldBe
                    PushTarget(remote = "fork", branch = "dev", setUpstream = true)
                pushTarget(pushState(info = testBranchInfo(head = "dev"), remotes = listOf("origin"))).shouldNotBeNull().label shouldBe "origin/dev"
            }
        }

        @Test
        fun `pushTarget - should be null for a separate local review branch`() {
            // WHEN
            val withoutUpstream = pushTarget(
                pushState(info = testBranchInfo(head = "diffy/pr9__feature"), remotes = listOf("origin"))
            )
            val withAliasUpstream = pushTarget(
                pushState(
                    info = testBranchInfo(head = "diffy/pr9__feature", upstream = "origin/diffy/pr9__feature"),
                    remotes = listOf("origin")
                )
            )

            // THEN
            assertSoftly {
                withoutUpstream.shouldBeNull()
                withAliasUpstream.shouldBeNull()
            }
        }

        @Test
        fun `pushTarget - should push a separate local review branch to the pull request branch`() {
            // WHEN
            val target = pushTarget(
                pushState(
                    info = testBranchInfo(head = "diffy/pr9__feature", upstream = "origin/feature"),
                    remotes = listOf("origin")
                )
            )

            // THEN
            target shouldBe PushTarget(remote = "origin", branch = "feature", setUpstream = false)
        }

        @Test
        fun `pushTarget - should be null for a detached HEAD and without remotes`() {
            assertSoftly {
                pushTarget(pushState(info = testBranchInfo().copy(isDetached = true, head = null), remotes = listOf("origin"))).shouldBeNull()
                pushTarget(pushState(info = testBranchInfo(), remotes = emptyList())).shouldBeNull()
                pushTarget(pushState(info = null, remotes = listOf("origin"))).shouldBeNull()
            }
        }

        @Test
        fun `pushAvailable - should require a remote, a local branch and no running push`() {
            assertSoftly {
                pushAvailable(pushState(info = testBranchInfo(), remotes = emptyList(), refs = listOf(ref(GitRefKind.LOCAL, "main")))) shouldBe false
                pushAvailable(pushState(info = testBranchInfo(), remotes = listOf("origin"))) shouldBe false
                pushAvailable(
                    pushState(info = testBranchInfo(), remotes = listOf("origin"), refs = listOf(ref(GitRefKind.LOCAL, "main")))
                        .copy(pushInProgress = true)
                ) shouldBe false
                pushAvailable(
                    pushState(info = testBranchInfo(), remotes = listOf("origin"), refs = listOf(ref(GitRefKind.LOCAL, "main")))
                        .copy(branchRenameInProgress = true)
                ) shouldBe false
                pushAvailable(
                    pushState(info = testBranchInfo(), remotes = listOf("origin"), refs = listOf(ref(GitRefKind.LOCAL, "main")))
                ) shouldBe true
            }
        }

        @Test
        fun `pushAllowed - should follow the push target`() {
            assertSoftly {
                pushAllowed(pushState(info = testBranchInfo(), remotes = emptyList())) shouldBe false
                pushAllowed(pushState(info = testBranchInfo(), remotes = listOf("origin"))) shouldBe true
            }
        }
    }

    @Nested
    inner class PendingFileIcons {
        @Test
        fun `pendingFileIconKind - should map each status to its icon kind`() {
            assertSoftly {
                pendingFileIconKind(testEntry("a", untracked = true)) shouldBe PendingFileIconKind.ADDED
                pendingFileIconKind(testEntry("a", index = 'A', workTree = '.')) shouldBe PendingFileIconKind.ADDED
                pendingFileIconKind(testEntry("a", index = '.', workTree = 'M')) shouldBe PendingFileIconKind.MODIFIED
                pendingFileIconKind(testEntry("a", index = 'R', workTree = '.')) shouldBe PendingFileIconKind.RENAMED
                pendingFileIconKind(testEntry("a", index = 'C', workTree = '.')) shouldBe PendingFileIconKind.RENAMED
                pendingFileIconKind(testEntry("a", index = 'R', workTree = 'M')) shouldBe PendingFileIconKind.RENAMED
                pendingFileIconKind(testEntry("a", index = 'R', workTree = 'D')) shouldBe PendingFileIconKind.DELETED
                pendingFileIconKind(testEntry("a", index = 'R', workTree = '.', conflicted = true)) shouldBe PendingFileIconKind.CONFLICTED
                pendingFileIconKind(testEntry("a", index = '.', workTree = 'D')) shouldBe PendingFileIconKind.DELETED
                pendingFileIconKind(testEntry("a", index = 'D', workTree = '.')) shouldBe PendingFileIconKind.DELETED
                pendingFileIconKind(testEntry("a", index = 'A', workTree = 'D')) shouldBe PendingFileIconKind.DELETED
                pendingFileIconKind(testEntry("a", conflicted = true)) shouldBe PendingFileIconKind.CONFLICTED
            }
        }
    }
}