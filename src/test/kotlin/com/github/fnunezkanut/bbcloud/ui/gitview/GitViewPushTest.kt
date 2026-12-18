package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.git.view.GitPushOutcome
import com.github.fnunezkanut.bbcloud.git.view.GitPushRefStatus
import com.github.fnunezkanut.bbcloud.git.view.GitRefEntry
import com.github.fnunezkanut.bbcloud.git.view.GitRefKind
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class GitViewPushTest {
    private fun local(
        name: String,
        isHead: Boolean = false,
        upstreamRemote: String? = null,
        upstreamBranch: String? = null,
        upstream: String? = null,
        ahead: Int = 0,
        behind: Int = 0,
        upstreamGone: Boolean = false
    ): GitRefEntry {
        val effectiveUpstream = upstream ?: if (upstreamRemote != null && upstreamBranch != null) {
            "$upstreamRemote/$upstreamBranch"
        } else {
            null
        }
        return GitRefEntry(
            kind = GitRefKind.LOCAL,
            fullName = "refs/heads/$name",
            shortName = name,
            remote = null,
            targetHash = "h",
            isHead = isHead,
            upstream = effectiveUpstream,
            ahead = ahead,
            behind = behind,
            upstreamGone = upstreamGone,
            upstreamRemote = upstreamRemote,
            upstreamBranch = upstreamBranch
        )
    }

    private fun row(localBranch: String): PushBranchRow {
        return PushBranchRow(
            localBranch = localBranch,
            remoteBranch = localBranch,
            isCurrent = false,
            tracksRemote = false,
            existingUpstream = null,
            ahead = 0,
            behind = 0,
            diverged = false,
            selectedByDefault = false,
            trackByDefault = true,
            isCandidate = true
        )
    }

    private fun refStatus(
        localBranch: String,
        accepted: Boolean,
        upToDate: Boolean,
        summary: String = if (accepted) "[new branch]" else "[rejected] (non-fast-forward)"
    ): GitPushRefStatus {
        return GitPushRefStatus(localBranch = localBranch, accepted = accepted, upToDate = upToDate, summary = summary)
    }

    @Nested
    inner class RemoteSelection {
        @Test
        fun `pushRemote - should return null without remotes`() {
            pushRemote(remoteNames = emptyList(), currentUpstreamRemote = "origin") shouldBe null
        }

        @Test
        fun `pushRemote - should prefer the current upstream remote, then origin, then the first`() {
            assertSoftly {
                pushRemote(remoteNames = listOf("origin", "upstream"), currentUpstreamRemote = "upstream") shouldBe "upstream"
                pushRemote(remoteNames = listOf("fork", "origin"), currentUpstreamRemote = null) shouldBe "origin"
                pushRemote(remoteNames = listOf("fork", "upstream"), currentUpstreamRemote = null) shouldBe "fork"
                pushRemote(remoteNames = listOf("fork"), currentUpstreamRemote = "gone") shouldBe "fork"
            }
        }

        @Test
        fun `pushPlan - should honor an explicit remote and recompute the rows`() {
            // GIVEN
            val refs = listOf(
                local(name = "main", isHead = true, upstreamRemote = "origin", upstreamBranch = "main"),
                local(name = "topic", upstreamRemote = "upstream", upstreamBranch = "topic", ahead = 2)
            )

            // WHEN
            val chosen = pushPlan(refs = refs, remoteNames = listOf("origin", "upstream"), remote = "upstream")
            val fallback = pushPlan(refs = refs, remoteNames = listOf("origin", "upstream"), remote = "unknown")

            // THEN
            assertSoftly {
                chosen?.remote shouldBe "upstream"
                chosen?.rows?.first { row -> row.localBranch == "main" }?.tracksRemote shouldBe false
                chosen?.rows?.first { row -> row.localBranch == "main" }?.remoteBranch shouldBe "main"
                chosen?.rows?.first { row -> row.localBranch == "topic" }?.tracksRemote shouldBe true
                chosen?.rows?.first { row -> row.localBranch == "topic" }?.remoteBranch shouldBe "topic"
                fallback?.remote shouldBe "origin"
            }
        }
    }

    @Nested
    inner class Rows {
        @Test
        fun `isCandidate - should keep the current, untracked, gone, ahead and diverged-ahead branches`() {
            // GIVEN
            val refs = listOf(
                local(name = "current", isHead = true, upstreamRemote = "origin", upstreamBranch = "current"),
                local(name = "up-to-date", upstreamRemote = "origin", upstreamBranch = "up-to-date"),
                local(name = "no-upstream"),
                local(name = "gone", upstreamRemote = "origin", upstreamBranch = "gone", upstreamGone = true),
                local(name = "ahead", upstreamRemote = "origin", upstreamBranch = "ahead", ahead = 1),
                local(name = "diverged", upstreamRemote = "origin", upstreamBranch = "diverged", ahead = 1, behind = 1)
            )

            // WHEN
            val rows = pushPlan(refs = refs, remoteNames = listOf("origin"))?.rows.orEmpty()

            // THEN
            assertSoftly {
                rows.first { row -> row.localBranch == "current" }.isCandidate shouldBe true
                rows.first { row -> row.localBranch == "up-to-date" }.isCandidate shouldBe false
                rows.first { row -> row.localBranch == "no-upstream" }.isCandidate shouldBe true
                rows.first { row -> row.localBranch == "gone" }.isCandidate shouldBe true
                rows.first { row -> row.localBranch == "ahead" }.isCandidate shouldBe true
                rows.first { row -> row.localBranch == "diverged" }.isCandidate shouldBe true
                rows.first { row -> row.localBranch == "diverged" }.diverged shouldBe true
            }
        }

        @Test
        fun `visibleRows - should show candidates, all rows, or all rows when there is no candidate`() {
            // GIVEN
            val candidate = row("candidate")
            val nonCandidate = row("hidden").copy(isCandidate = false)
            val rows = listOf(candidate, nonCandidate)

            // WHEN / THEN
            assertSoftly {
                visibleRows(rows = rows, showAll = false) shouldContainExactly listOf(candidate)
                visibleRows(rows = rows, showAll = true) shouldContainExactly rows
                visibleRows(rows = listOf(nonCandidate), showAll = false) shouldContainExactly listOf(nonCandidate)
            }
        }

        @Test
        fun `pruneHidden - should drop hidden branches from both sets`() {
            // GIVEN
            val visible = listOf(row("main"), row("topic"))

            // WHEN
            val result = pruneHidden(
                visible = visible,
                selected = setOf("main", "hidden"),
                tracked = setOf("topic", "hidden")
            )

            // THEN
            result shouldBe (setOf("main") to setOf("topic"))
        }

        @Test
        fun `pushPlan - should sort the current branch first and the rest case-insensitively`() {
            // GIVEN
            val refs = listOf(
                local(name = "beta"),
                local(name = "Alpha"),
                local(name = "current", isHead = true),
                local(name = "aardvark")
            )

            // WHEN
            val names = pushPlan(refs = refs, remoteNames = listOf("origin"))?.rows?.map { row -> row.localBranch }

            // THEN
            names shouldContainExactly listOf("current", "aardvark", "Alpha", "beta")
        }
    }

    @Nested
    inner class Defaults {
        @Test
        fun `selectedByDefault - should cover the current branch cases`() {
            assertSoftly {
                pushPlan(
                    refs = listOf(local(name = "main", isHead = true, upstreamRemote = "origin", upstreamBranch = "main", ahead = 1)),
                    remoteNames = listOf("origin")
                )?.rows?.single()?.selectedByDefault shouldBe true
                pushPlan(
                    refs = listOf(local(name = "main", isHead = true)),
                    remoteNames = listOf("origin")
                )?.rows?.single()?.selectedByDefault shouldBe true
                pushPlan(
                    refs = listOf(local(name = "main", isHead = true, upstreamRemote = "origin", upstreamBranch = "main")),
                    remoteNames = listOf("origin")
                )?.rows?.single()?.selectedByDefault shouldBe false
                pushPlan(
                    refs = listOf(local(name = "main", isHead = true, upstreamRemote = "origin", upstreamBranch = "main", ahead = 1, behind = 1)),
                    remoteNames = listOf("origin")
                )?.rows?.single()?.selectedByDefault shouldBe false
            }
        }

        @Test
        fun `selectedByDefault - should never preselect non-current branches`() {
            // GIVEN
            val refs = listOf(
                local(name = "main", isHead = true),
                local(name = "local-only"),
                local(name = "ahead", upstreamRemote = "origin", upstreamBranch = "ahead", ahead = 3)
            )

            // WHEN
            val rows = pushPlan(refs = refs, remoteNames = listOf("origin"))?.rows.orEmpty()

            // THEN
            assertSoftly {
                rows.first { row -> row.localBranch == "local-only" }.selectedByDefault shouldBe false
                rows.first { row -> row.localBranch == "ahead" }.selectedByDefault shouldBe false
            }
        }
    }

    @Nested
    inner class Tracking {
        @Test
        fun `pushPlan - should use the selected remote's upstream branch`() {
            // GIVEN
            val ref = local(
                name = "topic",
                isHead = true,
                upstreamRemote = "origin",
                upstreamBranch = "feature/x",
                ahead = 1
            )

            // WHEN
            val row = pushPlan(refs = listOf(ref), remoteNames = listOf("origin"))?.rows?.single()

            // THEN
            assertSoftly {
                row?.tracksRemote shouldBe true
                row?.remoteBranch shouldBe "feature/x"
                row?.existingUpstream shouldBe "origin/feature/x"
                row?.trackByDefault shouldBe false
            }
        }

        @Test
        fun `pushPlan - should mark an upstream on another remote and keep the local target name`() {
            // GIVEN
            val ref = local(name = "topic", upstreamRemote = "upstream", upstreamBranch = "topic")

            // WHEN
            val row = pushPlan(refs = listOf(ref), remoteNames = listOf("origin", "upstream"))?.rows?.single()

            // THEN
            assertSoftly {
                row?.tracksRemote shouldBe false
                row?.remoteBranch shouldBe "topic"
                row?.existingUpstream shouldBe "upstream/topic"
            }
        }

        @Test
        fun `pushPlan - should not track a gone upstream`() {
            // GIVEN
            val ref = local(
                name = "topic",
                isHead = true,
                upstreamRemote = "origin",
                upstreamBranch = "topic",
                upstreamGone = true
            )

            // WHEN
            val row = pushPlan(refs = listOf(ref), remoteNames = listOf("origin"))?.rows?.single()

            // THEN
            assertSoftly {
                row?.tracksRemote shouldBe false
                row?.remoteBranch shouldBe "topic"
                row?.isCandidate shouldBe true
            }
        }

        @Test
        fun `pushPlan - should distinguish prefix-colliding remote names`() {
            // GIVEN
            val ref = local(
                name = "topic",
                isHead = true,
                upstreamRemote = "a/b",
                upstreamBranch = "feature/x",
                ahead = 1
            )
            val remotes = listOf("a", "a/b")

            // WHEN
            val onSlashRemote = pushPlan(refs = listOf(ref), remoteNames = remotes, remote = "a/b")?.rows?.single()
            val onPrefixRemote = pushPlan(refs = listOf(ref), remoteNames = remotes, remote = "a")?.rows?.single()

            // THEN
            assertSoftly {
                onSlashRemote?.tracksRemote shouldBe true
                onSlashRemote?.remoteBranch shouldBe "feature/x"
                onPrefixRemote?.tracksRemote shouldBe false
                onPrefixRemote?.remoteBranch shouldBe "topic"
            }
        }

        @Test
        fun `pushPlan - should handle a detached HEAD`() {
            // GIVEN
            val refs = listOf(
                local(name = "main"),
                local(name = "topic", upstreamRemote = "upstream", upstreamBranch = "topic")
            )

            // WHEN
            val plan = pushPlan(refs = refs, remoteNames = listOf("fork", "origin"))

            // THEN
            assertSoftly {
                plan?.remote shouldBe "origin"
                plan?.rows?.any { row -> row.isCurrent } shouldBe false
                plan?.rows?.any { row -> row.selectedByDefault } shouldBe false
            }
        }
    }

    @Nested
    inner class Requests {
        @Test
        fun `buildPushRequest - should keep row order and set upstream only for selected tracked choices`() {
            // GIVEN
            val rows = listOf(
                row("main").copy(tracksRemote = false),
                row("topic").copy(tracksRemote = false),
                row("upstream-tracked").copy(tracksRemote = true),
                row("ignored").copy(tracksRemote = false)
            )

            // WHEN
            val request = buildPushRequest(
                remote = "origin",
                rows = rows,
                selectedLocalBranches = setOf("topic", "main", "upstream-tracked"),
                trackedLocalBranches = setOf("main", "topic", "ignored"),
                pushAllTags = true
            )

            // THEN
            assertSoftly {
                request.remote shouldBe "origin"
                request.pushAllTags shouldBe true
                request.branches.map { branch -> branch.local } shouldContainExactly listOf("main", "topic", "upstream-tracked")
                request.branches.map { branch -> branch.setUpstream } shouldContainExactly listOf(true, true, false)
                request.branches.any { branch -> branch.local == "ignored" } shouldBe false
            }
        }

        @Test
        fun `buildPushRequest - should use the row's remote branch`() {
            // GIVEN
            val rows = listOf(row("topic").copy(remoteBranch = "feature/x"))

            // WHEN
            val request = buildPushRequest(
                remote = "origin",
                rows = rows,
                selectedLocalBranches = setOf("topic"),
                trackedLocalBranches = emptySet(),
                pushAllTags = false
            )

            // THEN
            request.branches.single().remoteBranch shouldBe "feature/x"
        }
    }

    @Nested
    inner class SelectAll {
        @Test
        fun `selectAllState - should report none, some and all`() {
            // GIVEN
            val rows = listOf(row("main"), row("topic"))

            // WHEN / THEN
            assertSoftly {
                selectAllState(rows = rows, selected = emptySet()) shouldBe SelectAllState.NONE
                selectAllState(rows = rows, selected = setOf("main")) shouldBe SelectAllState.SOME
                selectAllState(rows = rows, selected = setOf("main", "topic")) shouldBe SelectAllState.ALL
                selectAllState(rows = emptyList(), selected = emptySet()) shouldBe SelectAllState.NONE
            }
        }

        @Test
        fun `toggleSelectAll - should select all unless all are selected`() {
            // GIVEN
            val rows = listOf(row("main"), row("topic"))

            // WHEN / THEN
            assertSoftly {
                toggleSelectAll(rows = rows, selected = emptySet()) shouldBe setOf("main", "topic")
                toggleSelectAll(rows = rows, selected = setOf("main")) shouldBe setOf("main", "topic")
                toggleSelectAll(rows = rows, selected = setOf("main", "topic")) shouldBe emptySet()
            }
        }
    }

    @Nested
    inner class Results {
        @Test
        fun `pushResultSummary - should report changed branches`() {
            // GIVEN
            val outcome = GitPushOutcome(
                refs = listOf(refStatus("main", accepted = true, upToDate = false), refStatus("topic", accepted = true, upToDate = false)),
                trackingFailures = emptyList(),
                tagsPushed = null
            )

            // WHEN
            val report = pushResultSummary(outcome = outcome)

            // THEN
            report.summary shouldBe PushResultSummary.Pushed(branchCount = 2, tagsPushed = false)
        }

        @Test
        fun `pushResultSummary - should report up to date and tags only`() {
            assertSoftly {
                pushResultSummary(
                    outcome = GitPushOutcome(
                        refs = listOf(refStatus("main", accepted = true, upToDate = true)),
                        trackingFailures = emptyList(),
                        tagsPushed = null
                    )
                ).summary shouldBe PushResultSummary.UpToDate
                pushResultSummary(
                    outcome = GitPushOutcome(
                        refs = listOf(refStatus("main", accepted = true, upToDate = true)),
                        trackingFailures = emptyList(),
                        tagsPushed = true
                    )
                ).summary shouldBe PushResultSummary.TagsOnly
            }
        }

        @Test
        fun `pushResultSummary - should keep a partial success and its rejected refs`() {
            // GIVEN
            val outcome = GitPushOutcome(
                refs = listOf(
                    refStatus("main", accepted = true, upToDate = false),
                    refStatus("topic", accepted = false, upToDate = false)
                ),
                trackingFailures = emptyList(),
                tagsPushed = null
            )

            // WHEN
            val report = pushResultSummary(outcome = outcome)

            // THEN
            assertSoftly {
                report.summary shouldBe PushResultSummary.Pushed(branchCount = 1, tagsPushed = false)
                report.rejected.map { ref -> ref.localBranch } shouldContainExactly listOf("topic")
            }
        }

        @Test
        fun `pushResultSummary - should have no success summary for only a rejection`() {
            // GIVEN
            val outcome = GitPushOutcome(
                refs = listOf(refStatus("topic", accepted = false, upToDate = false)),
                trackingFailures = emptyList(),
                tagsPushed = null
            )

            // WHEN
            val report = pushResultSummary(outcome = outcome)

            // THEN
            assertSoftly {
                report.summary shouldBe null
                report.rejected shouldContainExactly outcome.refs
            }
        }

        @Test
        fun `pushResultSummary - should report tag failure and tracking failures`() {
            // GIVEN
            val outcome = GitPushOutcome(
                refs = listOf(refStatus("main", accepted = true, upToDate = false)),
                trackingFailures = listOf("topic"),
                tagsPushed = false
            )

            // WHEN
            val report = pushResultSummary(outcome = outcome)

            // THEN
            assertSoftly {
                report.summary shouldBe PushResultSummary.Pushed(branchCount = 1, tagsPushed = false)
                report.tagsFailed shouldBe true
                report.trackingFailures shouldContainExactly listOf("topic")
            }
        }
    }

    @Nested
    inner class UrlDisplay {
        @Test
        fun `remoteUrlForDisplay - should strip HTTP userinfo only`() {
            assertSoftly {
                remoteUrlForDisplay("https://user:token@example.com/repo.git") shouldBe "https://example.com/repo.git"
                remoteUrlForDisplay("https://token@example.com/repo.git") shouldBe "https://example.com/repo.git"
                remoteUrlForDisplay("http://user:token@example.com:8080/repo.git") shouldBe "http://example.com:8080/repo.git"
                remoteUrlForDisplay("ssh://git@example.com/repo.git") shouldBe "ssh://git@example.com/repo.git"
                remoteUrlForDisplay("git@example.com:repo.git") shouldBe "git@example.com:repo.git"
                remoteUrlForDisplay("/srv/git/repo.git") shouldBe "/srv/git/repo.git"
                remoteUrlForDisplay("https://example.com/repo.git") shouldBe "https://example.com/repo.git"
            }
        }
    }

    @Nested
    inner class FocusMovement {
        @Test
        fun `moveFocus - should clamp and handle an empty list`() {
            assertSoftly {
                moveFocus(index = 0, delta = -1, size = 3) shouldBe 0
                moveFocus(index = 1, delta = 1, size = 3) shouldBe 2
                moveFocus(index = 2, delta = 1, size = 3) shouldBe 2
                moveFocus(index = 1, delta = -1, size = 3) shouldBe 0
                moveFocus(index = 1, delta = 1, size = 0) shouldBe 0
            }
        }
    }

    @Nested
    inner class AliasTargets {
        @Test
        fun `pushPlan - should not allow selecting an alias without an upstream`() {
            // GIVEN
            val ref = local(name = "diffy/pr9__feature", isHead = true, ahead = 1)

            // WHEN
            val row = pushPlan(refs = listOf(ref), remoteNames = listOf("origin"))?.rows?.single()

            // THEN
            assertSoftly {
                row?.remoteBranch shouldBe "diffy/pr9__feature"
                row?.isCandidate shouldBe false
                row?.selectedByDefault shouldBe false
                row?.trackByDefault shouldBe false
            }
        }

        @Test
        fun `pushPlan - should keep an alias selectable when it tracks the pull request branch`() {
            // GIVEN
            val ref = local(
                name = "diffy/pr9__feature",
                isHead = true,
                upstreamRemote = "origin",
                upstreamBranch = "feature",
                ahead = 1
            )

            // WHEN
            val row = pushPlan(refs = listOf(ref), remoteNames = listOf("origin"))?.rows?.single()

            // THEN
            assertSoftly {
                row?.remoteBranch shouldBe "feature"
                row?.isCandidate shouldBe true
                row?.selectedByDefault shouldBe true
            }
        }
    }
}