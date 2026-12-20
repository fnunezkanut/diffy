package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.git.view.GitLogCommit
import com.github.fnunezkanut.bbcloud.git.view.GitRefEntry
import com.github.fnunezkanut.bbcloud.git.view.GitRefKind
import com.github.fnunezkanut.bbcloud.git.view.GitStatusBranchInfo
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Path

@Tag("unit")
class GitViewSquashTest {
    private val repository = GitViewRepository(
        root = Path.of("/nonexistent/repo"),
        workspace = "workspace",
        repoSlug = "repo",
        remoteName = "origin"
    )

    @Nested
    inner class Availability {
        @Test
        fun `squashAvailability - should be hidden for fewer than two selected commits`() {
            // GIVEN
            val state = state(
                commits = chain(count = 4),
                headHash = "c0",
                highlighted = "c1",
                anchor = "c1"
            )

            // WHEN
            val availability = squashAvailability(state = state)

            // THEN
            availability shouldBe SquashAvailability.Hidden
        }

        @Test
        fun `squashAvailability - should accept a run below the tip and list its descendants`() {
            // GIVEN
            val state = state(commits = chain(count = 5), headHash = "c0", highlighted = "c3", anchor = "c1")

            // WHEN
            val availability = squashAvailability(state = state)

            // THEN
            val plan = (availability as SquashAvailability.Ready).plan
            plan.branch shouldBe "feature/x"
            plan.tipHash shouldBe "c0"
            plan.baseHash shouldBe "c4"
            plan.commits.map { commit -> commit.hash } shouldContainExactly listOf("c1", "c2", "c3")
            plan.descendants.map { commit -> commit.hash } shouldContainExactly listOf("c0")
        }

        @Test
        fun `squashAvailability - should accept a run that includes the tip`() {
            // GIVEN
            val state = state(commits = chain(count = 5), headHash = "c0", highlighted = "c2", anchor = "c0")

            // WHEN
            val availability = squashAvailability(state = state)

            // THEN
            val plan = (availability as SquashAvailability.Ready).plan
            plan.commits.map { commit -> commit.hash } shouldContainExactly listOf("c0", "c1", "c2")
            plan.descendants shouldContainExactly emptyList()
            plan.baseHash shouldBe "c3"
        }

        @Test
        fun `squashAvailability - should block while busy or in a git operation`() {
            // GIVEN
            val selected = state(commits = chain(count = 4), headHash = "c0", highlighted = "c2", anchor = "c0")

            // THEN
            squashAvailability(state = selected.copy(squashInProgress = true)) shouldBe
                SquashAvailability.Blocked(blocker = SquashBlocker.BUSY)
            squashAvailability(state = selected.copy(operationState = GitOperationState.REBASING)) shouldBe
                SquashAvailability.Blocked(blocker = SquashBlocker.OPERATION_IN_PROGRESS)
        }

        @Test
        fun `squashAvailability - should block a detached head`() {
            // GIVEN
            val selected = state(commits = chain(count = 4), headHash = "c0", highlighted = "c2", anchor = "c0")
            val detached = selected.copy(branchInfo = selected.branchInfo?.copy(isDetached = true))

            // WHEN
            val availability = squashAvailability(state = detached)

            // THEN
            availability shouldBe SquashAvailability.Blocked(blocker = SquashBlocker.DETACHED_HEAD)
        }

        @Test
        fun `squashAvailability - should block commits that are not on the current branch`() {
            // GIVEN
            val commits = listOf(
                testCommit("c0", "c1"),
                testCommit("c1", "c2"),
                testCommit("x", "c2"),
                testCommit("c2", "c3"),
                testCommit("c3")
            )
            val state = state(commits = commits, headHash = "c0", highlighted = "x", anchor = "c1")

            // WHEN
            val availability = squashAvailability(state = state)

            // THEN
            availability shouldBe SquashAvailability.Blocked(blocker = SquashBlocker.NOT_ON_CURRENT_BRANCH)
        }

        @Test
        fun `squashAvailability - should block a selection with a gap in first-parent history`() {
            // GIVEN
            val commits = listOf(
                testCommit("c0", "c1"),
                testCommit("c1", "c2"),
                testCommit("c2", "c3"),
                testCommit("c3")
            )
            val state = state(commits = commits, headHash = "c0", highlighted = "c2", anchor = "c0")
                .copy(commits = listOf(commits[0], commits[2], commits[1], commits[3]))

            // WHEN
            val availability = squashAvailability(state = state)

            // THEN
            availability shouldBe SquashAvailability.Blocked(blocker = SquashBlocker.NOT_CONTIGUOUS)
        }

        @Test
        fun `squashAvailability - should block merge commits`() {
            // GIVEN
            val inSelection = listOf(
                testCommit("c0", "c1"),
                testCommit("c1", "c2", "side"),
                testCommit("c2", "c3"),
                testCommit("c3")
            )
            val aboveSelection = listOf(
                testCommit("c0", "c1", "side"),
                testCommit("c1", "c2"),
                testCommit("c2", "c3"),
                testCommit("c3")
            )

            // THEN
            squashAvailability(
                state = state(commits = inSelection, headHash = "c0", highlighted = "c2", anchor = "c1")
            ) shouldBe SquashAvailability.Blocked(blocker = SquashBlocker.MERGE_COMMIT)
            squashAvailability(
                state = state(commits = aboveSelection, headHash = "c0", highlighted = "c2", anchor = "c1")
            ) shouldBe SquashAvailability.Blocked(blocker = SquashBlocker.MERGE_COMMIT)
        }

        @Test
        fun `squashAvailability - should block the root commit`() {
            // GIVEN
            val state = state(commits = chain(count = 4), headHash = "c0", highlighted = "c3", anchor = "c2")

            // WHEN
            val availability = squashAvailability(state = state)

            // THEN
            availability shouldBe SquashAvailability.Blocked(blocker = SquashBlocker.ROOT_COMMIT)
        }

        @Test
        fun `squashAvailability - should block a missing history page`() {
            // GIVEN
            val commits = listOf(
                testCommit("c0", "c1"),
                testCommit("c2", "c3"),
                testCommit("c3")
            )
            val state = state(commits = commits, headHash = "c0", highlighted = "c3", anchor = "c2")

            // WHEN
            val availability = squashAvailability(state = state)

            // THEN
            availability shouldBe SquashAvailability.Blocked(blocker = SquashBlocker.HISTORY_NOT_LOADED)
        }

        @Test
        fun `squashAvailability - should block too many recreated descendants`() {
            // GIVEN
            val commits = (0..204).map { index ->
                if (index == 204) testCommit("c$index") else testCommit("c$index", "c${index + 1}")
            }
            val state = state(commits = commits, headHash = "c0", highlighted = "c203", anchor = "c202")

            // WHEN
            val availability = squashAvailability(state = state)

            // THEN
            availability shouldBe SquashAvailability.Blocked(blocker = SquashBlocker.TOO_MANY_DESCENDANTS)
        }
    }

    @Nested
    inner class CombinedMessage {
        @Test
        fun `combinedSquashMessage - should keep one copy of repeated messages oldest first`() {
            // GIVEN
            val messages = listOf("wip", "wip", "wip")

            // WHEN
            val combined = combinedSquashMessage(messagesOldestFirst = messages)

            // THEN
            combined shouldBe "wip"
        }

        @Test
        fun `combinedSquashMessage - should join distinct messages with a blank line`() {
            // GIVEN
            val messages = listOf("Add the screen", "Add tests", "Fix the layout")

            // WHEN
            val combined = combinedSquashMessage(messagesOldestFirst = messages)

            // THEN
            combined shouldBe "Add the screen\n\nAdd tests\n\nFix the layout"
        }

        @Test
        fun `combinedSquashMessage - should drop a fixup and keep its target`() {
            // GIVEN
            val messages = listOf("Add the screen", "fixup! Add the screen")

            // WHEN
            val combined = combinedSquashMessage(messagesOldestFirst = messages)

            // THEN
            combined shouldBe "Add the screen"
        }

        @Test
        fun `combinedSquashMessage - should keep a fixup whose target is not selected`() {
            // GIVEN
            val messages = listOf("fixup! Another change", "Add the screen")

            // WHEN
            val combined = combinedSquashMessage(messagesOldestFirst = messages)

            // THEN
            combined shouldBe "fixup! Another change\n\nAdd the screen"
        }

        @Test
        fun `combinedSquashMessage - should keep the body of a squash message and drop its subject`() {
            // GIVEN
            val messages = listOf("Add the screen", "squash! Add the screen\n\nMore detail")

            // WHEN
            val combined = combinedSquashMessage(messagesOldestFirst = messages)

            // THEN
            combined shouldBe "Add the screen\n\nMore detail"
        }

        @Test
        fun `combinedSquashMessage - should drop blank messages`() {
            // GIVEN
            val messages = listOf("Add the screen", "  ", "Add tests")

            // WHEN
            val combined = combinedSquashMessage(messagesOldestFirst = messages)

            // THEN
            combined shouldBe "Add the screen\n\nAdd tests"
        }
    }

    @Nested
    inner class RefImpact {
        @Test
        fun `squashRefImpact - should offer no force push for local-only commits`() {
            // GIVEN
            val plan = plan()
            val state = state(
                commits = chain(count = 4),
                headHash = "c0",
                highlighted = "c2",
                anchor = "c0",
                branchInfo = branchInfo(upstream = "origin/feature/x"),
                refs = listOf(localRef(name = "feature/x", isHead = true, upstreamRemote = "origin", upstreamBranch = "feature/x"))
            )

            // WHEN
            val impact = squashRefImpact(
                containingRefs = listOf(SquashContainingRef("refs/heads/feature/x", "c0", false)),
                state = state,
                plan = plan,
                isBranchProtected = { false }
            )

            // THEN
            impact.upstream?.label shouldBe "origin/feature/x"
            impact.upstreamContainsCommits shouldBe false
            impact.blocked shouldBe false
        }

        @Test
        fun `squashRefImpact - should offer force push when the upstream contains the commits`() {
            // GIVEN
            val state = state(
                commits = chain(count = 4),
                headHash = "c0",
                highlighted = "c2",
                anchor = "c0",
                branchInfo = branchInfo(upstream = "origin/feature/x"),
                refs = listOf(localRef(name = "feature/x", isHead = true, upstreamRemote = "origin", upstreamBranch = "feature/x"))
            )

            // WHEN
            val impact = squashRefImpact(
                containingRefs = listOf(
                    SquashContainingRef("refs/heads/feature/x", "c0", false),
                    SquashContainingRef("refs/remotes/origin/feature/x", "c2", false)
                ),
                state = state,
                plan = plan(),
                isBranchProtected = { false }
            )

            // THEN
            impact.upstream?.label shouldBe "origin/feature/x"
            impact.upstreamContainsCommits shouldBe true
            impact.blocked shouldBe false
        }

        @Test
        fun `squashRefImpact - should block when a trunk or protected remote branch contains the commits`() {
            // GIVEN
            val state = state(
                commits = chain(count = 4),
                headHash = "c0",
                highlighted = "c2",
                anchor = "c0",
                branchInfo = branchInfo(upstream = "origin/feature/x"),
                refs = listOf(localRef(name = "feature/x", isHead = true, upstreamRemote = "origin", upstreamBranch = "feature/x"))
            )

            // THEN
            val trunk = squashRefImpact(
                containingRefs = listOf(SquashContainingRef("refs/remotes/origin/main", "c2", false)),
                state = state,
                plan = plan(),
                isBranchProtected = { false }
            )
            trunk.blockingRefs shouldContainExactly listOf("origin/main")

            val protected = squashRefImpact(
                containingRefs = listOf(SquashContainingRef("refs/remotes/origin/release/1", "c2", false)),
                state = state,
                plan = plan(),
                isBranchProtected = { branch -> branch == "release/1" }
            )
            protected.blockingRefs shouldContainExactly listOf("origin/release/1")
        }

        @Test
        fun `squashRefImpact - should allow local-only commits on a local main branch`() {
            // GIVEN
            val state = state(
                commits = chain(count = 4),
                headHash = "c0",
                highlighted = "c2",
                anchor = "c0",
                branchInfo = branchInfo(head = "main", upstream = null),
                refs = listOf(localRef(name = "main", isHead = true))
            )

            // WHEN
            val impact = squashRefImpact(
                containingRefs = listOf(SquashContainingRef("refs/heads/main", "c0", false)),
                state = state,
                plan = plan(branch = "main"),
                isBranchProtected = { false }
            )

            // THEN
            impact.blocked shouldBe false
            impact.upstream shouldBe null
        }

        @Test
        fun `squashRefImpact - should ignore the remote HEAD and split remote names containing a slash`() {
            // GIVEN
            val state = state(
                commits = chain(count = 4),
                headHash = "c0",
                highlighted = "c2",
                anchor = "c0",
                remoteNames = listOf("origin", "upstream/team"),
                branchInfo = branchInfo(upstream = null),
                refs = emptyList()
            )

            // WHEN
            val impact = squashRefImpact(
                containingRefs = listOf(
                    SquashContainingRef("refs/remotes/origin/HEAD", "c0", false),
                    SquashContainingRef("refs/remotes/upstream/team/feature/x", "c2", false)
                ),
                state = state,
                plan = plan(),
                isBranchProtected = { false }
            )

            // THEN
            impact.otherRemoteBranches shouldContainExactly listOf("upstream/team/feature/x")
        }

        @Test
        fun `squashRefImpact - should classify tags and other refs`() {
            // GIVEN
            val plan = plan()
            val state = state(
                commits = chain(count = 4),
                headHash = "c0",
                highlighted = "c2",
                anchor = "c0",
                remoteNames = listOf("origin"),
                branchInfo = branchInfo(upstream = "origin/feature/x"),
                refs = listOf(localRef(name = "feature/x", isHead = true, upstreamRemote = "origin", upstreamBranch = "feature/x"))
            )

            // WHEN
            val impact = squashRefImpact(
                containingRefs = listOf(
                    SquashContainingRef("refs/tags/v1", "c1", false),
                    SquashContainingRef("refs/tags/v2", "c1", true),
                    SquashContainingRef("refs/tags/v3", "fffffff", false),
                    SquashContainingRef("refs/heads/other", "c2", false),
                    SquashContainingRef("refs/remotes/origin/other", "c2", false)
                ),
                state = state,
                plan = plan,
                isBranchProtected = { false }
            )

            // THEN
            impact.movableTags shouldContainExactly listOf("v1")
            impact.keptTags shouldContainExactly listOf("v2")
            impact.otherTags shouldContainExactly listOf("v3")
            impact.otherLocalBranches shouldContainExactly listOf("other")
            impact.otherRemoteBranches shouldContainExactly listOf("origin/other")
        }

        @Test
        fun `squashRefImpact - should not offer a pull request alias upstream`() {
            // GIVEN
            val state = state(
                commits = chain(count = 4),
                headHash = "c0",
                highlighted = "c2",
                anchor = "c0",
                branchInfo = branchInfo(upstream = "origin/diffy/pr1"),
                refs = listOf(
                    localRef(
                        name = "feature/x",
                        isHead = true,
                        upstreamRemote = "origin",
                        upstreamBranch = "diffy/pr1"
                    )
                )
            )

            // WHEN
            val impact = squashRefImpact(
                containingRefs = listOf(SquashContainingRef("refs/remotes/origin/diffy/pr1", "c2", false)),
                state = state,
                plan = plan(),
                isBranchProtected = { false }
            )

            // THEN
            impact.upstream shouldBe null
        }

        @Test
        fun `squashRefImpact - should not offer a gone upstream`() {
            // GIVEN
            val state = state(
                commits = chain(count = 4),
                headHash = "c0",
                highlighted = "c2",
                anchor = "c0",
                branchInfo = branchInfo(upstream = "origin/feature/x"),
                refs = listOf(
                    localRef(
                        name = "feature/x",
                        isHead = true,
                        upstreamRemote = "origin",
                        upstreamBranch = "feature/x",
                        upstreamGone = true
                    )
                )
            )

            // WHEN
            val impact = squashRefImpact(
                containingRefs = listOf(SquashContainingRef("refs/remotes/origin/feature/x", "c2", false)),
                state = state,
                plan = plan(),
                isBranchProtected = { false }
            )

            // THEN
            impact.upstream shouldBe null
            impact.upstreamContainsCommits shouldBe false
        }
    }

    @Nested
    inner class UndoAvailability {
        @Test
        fun `squashUndoAvailable - should require the matching banner and an idle repository`() {
            // GIVEN
            val undo = SquashUndo(
                branch = "main",
                previousTipHash = "old",
                newTipHash = "new",
                movedTags = emptyList(),
                pushedTo = null,
                pushedHash = null,
                previousRemoteHash = null,
                bannerText = "squashed"
            )
            val base = state(commits = chain(count = 4), headHash = "c0", highlighted = "c1", anchor = "c0")

            // THEN
            squashUndoAvailable(state = base.copy(squashUndo = undo, infoMessage = "squashed")) shouldBe true
            squashUndoAvailable(state = base.copy(squashUndo = undo, infoMessage = "other")) shouldBe false
            squashUndoAvailable(
                state = base.copy(squashUndo = undo, infoMessage = "squashed", squashUndoInProgress = true)
            ) shouldBe false
            squashUndoAvailable(
                state = base.copy(squashUndo = undo, infoMessage = "squashed", operationState = GitOperationState.MERGING)
            ) shouldBe false
            squashUndoAvailable(state = base.copy(squashUndo = null, infoMessage = "squashed")) shouldBe false
        }
    }

    private fun plan(branch: String = "feature/x"): SquashPlan {
        return SquashPlan(
            branch = branch,
            tipHash = "c0",
            baseHash = "c3",
            commits = listOf(commit("c0", "c1"), commit("c1", "c2"), commit("c2", "c3")),
            descendants = emptyList()
        )
    }

    private fun chain(count: Int): List<GitLogCommit> {
        return (0 until count).map { index ->
            if (index == count - 1) testCommit("c$index") else testCommit("c$index", "c${index + 1}")
        }
    }

    private fun commit(hash: String, parent: String): GitLogCommit {
        return testCommit(hash, parent)
    }

    private fun branchInfo(head: String = "feature/x", upstream: String? = null): GitStatusBranchInfo {
        return GitStatusBranchInfo(
            head = head,
            headHash = "c0",
            isDetached = false,
            isInitial = false,
            upstream = upstream,
            ahead = 0,
            behind = 0
        )
    }

    private fun localRef(
        name: String,
        isHead: Boolean,
        upstreamRemote: String? = null,
        upstreamBranch: String? = null,
        upstreamGone: Boolean = false
    ): GitRefEntry {
        return GitRefEntry(
            kind = GitRefKind.LOCAL,
            fullName = "refs/heads/$name",
            shortName = name,
            remote = null,
            targetHash = "c0",
            isHead = isHead,
            upstream = upstreamBranch?.let { "${upstreamRemote ?: "origin"}/$it" },
            ahead = 0,
            behind = 0,
            upstreamGone = upstreamGone,
            upstreamRemote = upstreamRemote,
            upstreamBranch = upstreamBranch
        )
    }

    private fun state(
        commits: List<GitLogCommit>,
        headHash: String,
        highlighted: String,
        anchor: String?,
        remoteNames: List<String> = listOf("origin"),
        branchInfo: GitStatusBranchInfo = branchInfo(),
        refs: List<GitRefEntry> = emptyList()
    ): GitViewUiState {
        return GitViewUiState(
            repository = repository,
            commits = commits,
            highlightedCommitHash = highlighted,
            commitSelectionAnchorHash = anchor,
            branchInfo = branchInfo.copy(headHash = headHash),
            remoteNames = remoteNames,
            refs = refs
        )
    }
}