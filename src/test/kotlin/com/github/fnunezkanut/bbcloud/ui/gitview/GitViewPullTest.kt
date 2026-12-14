package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.git.view.GitRefEntry
import com.github.fnunezkanut.bbcloud.git.view.GitRefKind
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Path

@Tag("unit")
class GitViewPullTest {
    private fun local(
        name: String = "test",
        isHead: Boolean = true,
        upstream: String? = null,
        upstreamRemote: String? = null,
        upstreamBranch: String? = null,
        upstreamGone: Boolean = false
    ): GitRefEntry {
        return GitRefEntry(
            kind = GitRefKind.LOCAL,
            fullName = "refs/heads/$name",
            shortName = name,
            remote = null,
            targetHash = "h",
            isHead = isHead,
            upstream = upstream,
            ahead = 0,
            behind = 0,
            upstreamGone = upstreamGone,
            upstreamRemote = upstreamRemote,
            upstreamBranch = upstreamBranch
        )
    }

    private fun remote(remote: String, branch: String): GitRefEntry {
        return GitRefEntry(
            kind = GitRefKind.REMOTE,
            fullName = "refs/remotes/$remote/$branch",
            shortName = "$remote/$branch",
            remote = remote,
            targetHash = "h",
            isHead = false,
            upstream = null,
            ahead = 0,
            behind = 0,
            upstreamGone = false
        )
    }

    private fun state(
        refs: List<GitRefEntry>,
        remoteNames: List<String> = listOf("origin"),
        detached: Boolean = false,
        operationState: GitOperationState = GitOperationState.NONE,
        pullInProgress: Boolean = false,
        pushInProgress: Boolean = false
    ): GitViewUiState {
        return GitViewUiState(
            repository = GitViewRepository(root = Path.of("/repo")),
            loading = false,
            remoteNames = remoteNames,
            refs = refs,
            branchInfo = testBranchInfo(head = "test").copy(isDetached = detached),
            operationState = operationState,
            pullInProgress = pullInProgress,
            pushInProgress = pushInProgress
        )
    }

    @Nested
    inner class Decision {
        @Test
        fun `pullDecision - should pull the tracked upstream on origin`() {
            // GIVEN
            val state = state(
                refs = listOf(
                    local(upstream = "origin/test", upstreamRemote = "origin", upstreamBranch = "test"),
                    remote(remote = "origin", branch = "test")
                )
            )

            // WHEN
            val decision = pullDecision(state = state)

            // THEN
            decision shouldBe GitViewPullDecision.Pull(
                target = GitViewPullTarget(remote = "origin", remoteBranch = "test", localBranch = "test", tracked = true)
            )
        }

        @Test
        fun `pullDecision - should pull a tracked upstream on another remote with a different branch name`() {
            // GIVEN
            val state = state(
                refs = listOf(
                    local(upstream = "upstream/feature/foo", upstreamRemote = "upstream", upstreamBranch = "feature/foo"),
                    remote(remote = "origin", branch = "test")
                ),
                remoteNames = listOf("origin", "upstream")
            )

            // WHEN
            val decision = pullDecision(state = state)

            // THEN
            decision shouldBe GitViewPullDecision.Pull(
                target = GitViewPullTarget(
                    remote = "upstream",
                    remoteBranch = "feature/foo",
                    localBranch = "test",
                    tracked = true
                )
            )
        }

        @Test
        fun `pullDecision - should pull the same-named branch on origin without an upstream`() {
            // GIVEN
            val state = state(refs = listOf(local(), remote(remote = "origin", branch = "test")))

            // WHEN
            val decision = pullDecision(state = state)

            // THEN
            decision shouldBe GitViewPullDecision.Pull(
                target = GitViewPullTarget(remote = "origin", remoteBranch = "test", localBranch = "test", tracked = false)
            )
        }

        @Test
        fun `pullDecision - should pull the same-named branch on the only remote`() {
            // GIVEN
            val state = state(
                refs = listOf(local(), remote(remote = "fork", branch = "test")),
                remoteNames = listOf("fork")
            )

            // WHEN
            val decision = pullDecision(state = state)

            // THEN
            decision shouldBe GitViewPullDecision.Pull(
                target = GitViewPullTarget(remote = "fork", remoteBranch = "test", localBranch = "test", tracked = false)
            )
        }

        @Test
        fun `pullDecision - should ask when no remote branch has the local name`() {
            // GIVEN
            val state = state(refs = listOf(local(), remote(remote = "origin", branch = "main")))

            // WHEN
            val decision = pullDecision(state = state)

            // THEN
            decision shouldBe GitViewPullDecision.AskUser(reason = GitViewPullAskReason.NO_REMOTE_BRANCH)
        }

        @Test
        fun `pullDecision - should ask when the remote is ambiguous`() {
            // GIVEN
            val state = state(
                refs = listOf(local(), remote(remote = "fork", branch = "test")),
                remoteNames = listOf("fork", "mirror")
            )

            // WHEN
            val decision = pullDecision(state = state)

            // THEN
            decision shouldBe GitViewPullDecision.AskUser(reason = GitViewPullAskReason.AMBIGUOUS_REMOTE)
        }

        @Test
        fun `pullDecision - should ask when the upstream is gone`() {
            // GIVEN
            val state = state(
                refs = listOf(
                    local(
                        upstream = "origin/test",
                        upstreamRemote = "origin",
                        upstreamBranch = "test",
                        upstreamGone = true
                    )
                )
            )

            // WHEN
            val decision = pullDecision(state = state)

            // THEN
            decision shouldBe GitViewPullDecision.AskUser(reason = GitViewPullAskReason.UPSTREAM_GONE)
        }

        @Test
        fun `pullDecision - should ask when the upstream remote is not configured any more`() {
            // GIVEN
            val state = state(
                refs = listOf(
                    local(upstream = "upstream/test", upstreamRemote = "upstream", upstreamBranch = "test")
                )
            )

            // WHEN
            val decision = pullDecision(state = state)

            // THEN
            decision shouldBe GitViewPullDecision.AskUser(reason = GitViewPullAskReason.UPSTREAM_UNKNOWN)
        }

        @Test
        fun `pullDecision - should ask when HEAD is detached`() {
            // GIVEN
            val state = state(
                refs = listOf(local(isHead = false), remote(remote = "origin", branch = "test")),
                detached = true
            )

            // WHEN
            val decision = pullDecision(state = state)

            // THEN
            decision shouldBe GitViewPullDecision.AskUser(reason = GitViewPullAskReason.NO_CURRENT_BRANCH)
        }

        @Test
        fun `pullDecision - should ask without a remote`() {
            // GIVEN
            val state = state(refs = listOf(local()), remoteNames = emptyList())

            // WHEN
            val decision = pullDecision(state = state)

            // THEN
            decision shouldBe GitViewPullDecision.AskUser(reason = GitViewPullAskReason.NO_REMOTE)
        }

        @Test
        fun `pullDecision - should ask while a git operation runs`() {
            // GIVEN
            val state = state(
                refs = listOf(local(upstream = "origin/test", upstreamRemote = "origin", upstreamBranch = "test")),
                operationState = GitOperationState.MERGING
            )

            // WHEN
            val decision = pullDecision(state = state)

            // THEN
            decision shouldBe GitViewPullDecision.AskUser(reason = GitViewPullAskReason.OPERATION_IN_PROGRESS)
        }

        @Test
        fun `pullDecision - should be busy while a pull or push runs`() {
            // GIVEN
            val state = state(refs = listOf(local()))

            // WHEN
            val pulling = pullDecision(state = state.copy(pullInProgress = true))
            val pushing = pullDecision(state = state.copy(pushInProgress = true))

            // THEN
            assertSoftly {
                pulling shouldBe GitViewPullDecision.Busy
                pushing shouldBe GitViewPullDecision.Busy
            }
        }
    }

    @Nested
    inner class Availability {
        @Test
        fun `pullAvailable - should be false while a pull or push runs`() {
            // GIVEN
            val state = state(refs = listOf(local()))

            // WHEN
            val idle = pullAvailable(state = state)
            val pulling = pullAvailable(state = state.copy(pullInProgress = true))
            val pushing = pullAvailable(state = state.copy(pushInProgress = true))

            // THEN
            assertSoftly {
                idle shouldBe true
                pulling shouldBe false
                pushing shouldBe false
            }
        }

        @Test
        fun `pushAvailable - should be false while a pull runs`() {
            // GIVEN
            val state = state(refs = listOf(local(), remote(remote = "origin", branch = "test")))

            // WHEN
            val available = pushAvailable(state = state.copy(pullInProgress = true))

            // THEN
            available shouldBe false
        }
    }

    @Nested
    inner class Tooltip {
        @Test
        fun `pullTooltip - should name the target of a direct pull`() {
            // GIVEN
            val state = state(
                refs = listOf(
                    local(upstream = "origin/test", upstreamRemote = "origin", upstreamBranch = "test"),
                    remote(remote = "origin", branch = "test")
                )
            )

            // WHEN
            val tooltip = pullTooltip(state = state)

            // THEN
            tooltip shouldBe "Pull origin/test into test"
        }

        @Test
        fun `pullTooltip - should say to choose when the target is unclear`() {
            // GIVEN
            val state = state(refs = listOf(local()))

            // WHEN
            val tooltip = pullTooltip(state = state)

            // THEN
            tooltip shouldBe "Choose what to pull"
        }

        @Test
        fun `pullTooltip - should say to wait while busy`() {
            // GIVEN
            val state = state(refs = listOf(local()), pullInProgress = true)

            // WHEN
            val tooltip = pullTooltip(state = state)

            // THEN
            tooltip shouldBe "Wait for the running push or pull to finish"
        }
    }
}