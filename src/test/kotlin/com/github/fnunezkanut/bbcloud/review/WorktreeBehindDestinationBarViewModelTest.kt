package com.github.fnunezkanut.bbcloud.review

import com.github.fnunezkanut.bbcloud.bitbucket.ItemCount
import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestState
import com.github.fnunezkanut.bbcloud.git.MergeConflictCheckResult
import com.github.fnunezkanut.bbcloud.git.SyncNowBlockReason
import com.github.fnunezkanut.bbcloud.git.SyncNowOutcome
import com.intellij.openapi.project.Project
import git4idea.repo.GitRepository
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

@Tag("unit")
class WorktreeBehindDestinationBarViewModelTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    @AfterEach
    fun cancelScope() {
        scope.cancel()
    }

    private fun tips(
        sourceRemote: String = "remote-source",
        destinationRemote: String = "remote-destination",
        sourceLocal: String = "local-source",
        headRevision: String = "head"
    ): ObservedBranchTips {
        return ObservedBranchTips(
            headBranch = "feature/foo",
            headRevision = headRevision,
            sourceLocal = sourceLocal,
            destinationLocal = "local-destination",
            sourceRemote = sourceRemote,
            destinationRemote = destinationRemote
        )
    }

    /** The view model with fakes for every collaborator. The reload debounce is short so the tests run in real time. */
    private inner class Fixture(retryDelays: List<Duration> = emptyList()) {
        var banner = WorktreeTodoBannerUiState(
            isWorktree = true,
            repoSlug = "repo",
            pullRequestId = 9L,
            sourceBranch = "feature/foo",
            destinationBranch = "main"
        )
        var redBarVisible = false
        var rebasing = false
        var mergeInProgress = false
        var currentTips = tips()
        val repository = mockk<GitRepository>(relaxed = true)
        val refreshes = AtomicInteger()
        val reloads = AtomicInteger()
        val ancestorCalls = AtomicInteger()
        val ancestors = mutableSetOf<Pair<String, String>>()
        val rebasedStates = mutableListOf<BehindDestinationBarUiState>()
        val mergeCheckCalls = AtomicInteger()
        val mergeChecks = mutableListOf<Pair<String, String>>()
        val syncCalls = AtomicInteger()
        val notifiedSyncOutcomes = mutableListOf<Pair<BehindDestinationBarUiState, SyncNowOutcome>>()
        var mergeability = MergeConflictCheckResult.Clean
        var mergeCheckBlocker: (() -> Unit)? = null
        var unsavedDocuments = false
        var syncNowHandler: suspend () -> SyncNowOutcome = { SyncNowOutcome.Pushed(headRevision = "new-head") }

        val viewModel: WorktreeBehindDestinationBarViewModel = WorktreeBehindDestinationBarViewModel.forTesting(
            project = mockk<Project>(relaxed = true),
            coroutineScope = scope,
            dependencies = WorktreeBehindDestinationBarViewModel.Dependencies(
                bannerState = { banner },
                refreshNotifications = { refreshes.incrementAndGet() },
                rebaseWithAi = { state -> rebasedStates.add(state) },
                isRedBarVisible = { redBarVisible },
                readTips = { _, _, _ -> currentTips },
                isRepositoryRebasing = { rebasing || mergeInProgress },
                isRebasing = { rebasing },
                isAncestor = { _, ancestor, descendant ->
                    ancestorCalls.incrementAndGet()
                    (ancestor to descendant) in ancestors
                },
                currentRepository = { repository },
                requestReload = { reloads.incrementAndGet() },
                checkMergeConflicts = { ours, theirs ->
                    mergeCheckCalls.incrementAndGet()
                    mergeChecks.add(ours to theirs)
                    mergeCheckBlocker?.invoke()
                    mergeability
                },
                syncNow = { _ ->
                    syncCalls.incrementAndGet()
                    syncNowHandler()
                },
                notifySyncOutcome = { state, outcome -> notifiedSyncOutcomes.add(state to outcome) },
                hasUnsavedDocuments = { unsavedDocuments },
                gitDispatcher = Dispatchers.Unconfined,
                edtDispatcher = Dispatchers.Unconfined,
                awaitingBitbucketTimeout = AWAITING_TIMEOUT,
                reloadDebounce = DEBOUNCE,
                retryDelays = retryDelays
            )
        )

        fun showBehind(commits: Int = 2, pullRequestId: Long = 9L) {
            viewModel.show(
                pullRequestId = pullRequestId,
                state = PullRequestState.Open,
                commitsBehind = ItemCount(value = commits, isTruncated = false),
                sourceBranch = "feature/foo",
                destinationBranch = "main"
            )
        }

        fun changeBanner(next: WorktreeTodoBannerUiState) {
            val previous = banner
            banner = next
            viewModel.onBannerChanged(previous = previous, current = next)
        }

        fun observeTips(next: ObservedBranchTips) {
            currentTips = next
            viewModel.onRepositoryChanged(repository)
        }
    }

    private fun awaitReloads(fixture: Fixture, expected: Int) {
        val deadline = System.nanoTime() + AWAIT_NANOS
        while (fixture.reloads.get() < expected && System.nanoTime() < deadline) {
            Thread.sleep(POLL_MILLIS)
        }
    }

    private fun letDebounceExpire() {
        Thread.sleep(SETTLE_MILLIS)
    }

    private fun awaitRebaseProgress(fixture: Fixture, expected: RebaseProgress) {
        val deadline = System.nanoTime() + AWAIT_NANOS
        while (fixture.viewModel.rebaseProgress.value != expected && System.nanoTime() < deadline) {
            Thread.sleep(POLL_MILLIS)
        }
    }

    private fun awaitSyncPhase(fixture: Fixture, expected: SyncNowPhase) {
        val deadline = System.nanoTime() + AWAIT_NANOS
        while (fixture.viewModel.syncPhase.value != expected && System.nanoTime() < deadline) {
            Thread.sleep(POLL_MILLIS)
        }
    }

    @Nested
    inner class Visibility {
        @Test
        fun `show - should show the bar for an open pull request that is behind`() {
            // GIVEN
            val fixture = Fixture()

            // WHEN
            fixture.showBehind()

            // THEN
            assertSoftly {
                fixture.viewModel.state.value.shouldNotBeNull().pullRequestId shouldBe 9L
                fixture.viewModel.visible.value shouldBe true
                fixture.viewModel.isVisible() shouldBe true
                fixture.refreshes.get() shouldBe 1
            }
        }

        @Test
        fun `show - should keep the bar hidden when the banner is not a proven open work tree`() {
            // GIVEN
            val fixture = Fixture()
            fixture.banner = fixture.banner.copy(isWorktree = false)

            // WHEN
            fixture.showBehind()

            // THEN
            assertSoftly {
                fixture.viewModel.visible.value shouldBe false
                fixture.viewModel.isVisible() shouldBe false
                fixture.refreshes.get() shouldBe 0
            }
        }

        @Test
        fun `show - should keep the bar hidden when the banner shows another pull request`() {
            // GIVEN
            val fixture = Fixture()

            // WHEN
            fixture.showBehind(pullRequestId = 10L)

            // THEN
            assertSoftly {
                fixture.viewModel.visible.value shouldBe false
                fixture.viewModel.isVisible() shouldBe false
                fixture.refreshes.get() shouldBe 0
            }
        }

        @Test
        fun `show - should not refresh the notifications again for the same values`() {
            // GIVEN
            val fixture = Fixture()
            fixture.showBehind()

            // WHEN
            fixture.showBehind()

            // THEN
            fixture.refreshes.get() shouldBe 1
        }

        @Test
        fun `show - should hide the bar when the pull request is no longer behind`() {
            // GIVEN
            val fixture = Fixture()
            fixture.showBehind()

            // WHEN
            fixture.showBehind(commits = 0)

            // THEN
            assertSoftly {
                fixture.viewModel.state.value.shouldBeNull()
                fixture.viewModel.visible.value shouldBe false
                fixture.refreshes.get() shouldBe 2
            }
        }

        @Test
        fun `clear - should keep the state of another pull request`() {
            // GIVEN
            val fixture = Fixture()
            fixture.showBehind()

            // WHEN
            fixture.viewModel.clear(pullRequestId = 10L)

            // THEN
            fixture.viewModel.state.value.shouldNotBeNull()
        }

        @Test
        fun `clear - should clear the state of the same pull request`() {
            // GIVEN
            val fixture = Fixture()
            fixture.showBehind()

            // WHEN
            fixture.viewModel.clear(pullRequestId = 9L)

            // THEN
            assertSoftly {
                fixture.viewModel.state.value.shouldBeNull()
                fixture.viewModel.visible.value shouldBe false
            }
        }

        @Test
        fun `onBannerChanged - should hide the bar when the pull request is no longer proven open`() {
            // GIVEN
            val fixture = Fixture()
            fixture.showBehind()

            // WHEN
            fixture.changeBanner(fixture.banner.copy(isWorktree = false))

            // THEN
            assertSoftly {
                fixture.viewModel.visible.value shouldBe false
                fixture.refreshes.get() shouldBe 2
            }
        }
    }

    @Nested
    inner class RebaseWithAi {
        @Test
        fun `rebaseWithAi - should pass the current state to the dependency`() {
            // GIVEN
            val fixture = Fixture()
            fixture.showBehind()

            // WHEN
            fixture.viewModel.rebaseWithAi()

            // THEN
            fixture.rebasedStates shouldBe listOf(fixture.viewModel.state.value.shouldNotBeNull())
        }

        @Test
        fun `rebaseWithAi - should do nothing without a state`() {
            // GIVEN
            val fixture = Fixture()

            // WHEN
            fixture.viewModel.rebaseWithAi()

            // THEN
            fixture.rebasedStates shouldBe emptyList()
        }

        @Test
        fun `rebaseWithAi - should do nothing while the red bar is visible`() {
            // GIVEN
            val fixture = Fixture()
            fixture.showBehind()
            fixture.redBarVisible = true

            // WHEN
            fixture.viewModel.rebaseWithAi()

            // THEN
            fixture.rebasedStates shouldBe emptyList()
        }
    }

    @Nested
    inner class BranchTips {
        @Test
        fun `onRepositoryChanged - should only record the tips on the first call`() {
            // GIVEN
            val fixture = Fixture()
            fixture.showBehind()

            // WHEN
            fixture.observeTips(tips())
            letDebounceExpire()

            // THEN
            fixture.reloads.get() shouldBe 0
        }

        @Test
        fun `onRepositoryChanged - should reload once after the debounce when the remote source moved`() {
            // GIVEN
            val fixture = Fixture()
            fixture.showBehind()
            fixture.observeTips(tips())

            // WHEN
            fixture.observeTips(tips(sourceRemote = "pushed"))
            awaitReloads(fixture = fixture, expected = 1)
            letDebounceExpire()

            // THEN
            fixture.reloads.get() shouldBe 1
        }

        @Test
        fun `onRepositoryChanged - should reload once for two changes within the debounce window`() {
            // GIVEN
            val fixture = Fixture()
            fixture.showBehind()
            fixture.observeTips(tips())

            // WHEN
            fixture.observeTips(tips(sourceRemote = "first"))
            fixture.observeTips(tips(sourceRemote = "second"))
            awaitReloads(fixture = fixture, expected = 1)
            letDebounceExpire()

            // THEN
            fixture.reloads.get() shouldBe 1
        }

        @Test
        fun `onRepositoryChanged - should reload when only the remote destination moved`() {
            // GIVEN
            val fixture = Fixture()
            fixture.showBehind()
            fixture.observeTips(tips())

            // WHEN
            fixture.observeTips(tips(destinationRemote = "moved"))
            awaitReloads(fixture = fixture, expected = 1)

            // THEN
            fixture.reloads.get() shouldBe 1
        }

        @Test
        fun `onRepositoryChanged - should not reload while a rebase is in progress`() {
            // GIVEN
            val fixture = Fixture()
            fixture.showBehind()
            fixture.observeTips(tips())
            fixture.rebasing = true

            // WHEN
            fixture.observeTips(tips(sourceRemote = "pushed"))
            letDebounceExpire()

            // THEN
            fixture.reloads.get() shouldBe 0
        }

        @Test
        fun `onRepositoryChanged - should not reload when no state is stored`() {
            // GIVEN
            val fixture = Fixture()
            fixture.observeTips(tips())

            // WHEN
            fixture.observeTips(tips(sourceRemote = "pushed"))
            letDebounceExpire()

            // THEN
            fixture.reloads.get() shouldBe 0
        }

        @Test
        fun `onRepositoryChanged - should reload once after the rebase ended when the tips moved during it`() {
            // GIVEN
            val fixture = Fixture()
            fixture.showBehind()
            fixture.observeTips(tips())
            fixture.rebasing = true
            fixture.observeTips(tips(sourceRemote = "pushed"))
            letDebounceExpire()

            // WHEN the rebase ends and the repository reports a change with the same tips
            fixture.rebasing = false
            fixture.observeTips(tips(sourceRemote = "pushed"))
            awaitReloads(fixture = fixture, expected = 1)
            letDebounceExpire()

            // THEN
            fixture.reloads.get() shouldBe 1
        }

        @Test
        fun `onRepositoryChanged - should reload once after another git operation ended when the tips moved during it`() {
            // GIVEN
            val fixture = Fixture()
            fixture.showBehind()
            fixture.observeTips(tips())
            fixture.mergeInProgress = true
            fixture.observeTips(tips(sourceRemote = "pushed"))
            letDebounceExpire()

            // WHEN
            fixture.mergeInProgress = false
            fixture.observeTips(tips(sourceRemote = "pushed"))
            awaitReloads(fixture = fixture, expected = 1)
            letDebounceExpire()

            // THEN
            fixture.reloads.get() shouldBe 1
        }

        @Test
        fun `onRepositoryChanged - should not reload again for a change without moved tips after the deferred reload ran`() {
            // GIVEN
            val fixture = Fixture()
            fixture.showBehind()
            fixture.observeTips(tips())
            fixture.rebasing = true
            fixture.observeTips(tips(sourceRemote = "pushed"))
            fixture.rebasing = false
            fixture.observeTips(tips(sourceRemote = "pushed"))
            awaitReloads(fixture = fixture, expected = 1)
            letDebounceExpire()

            // WHEN
            fixture.observeTips(tips(sourceRemote = "pushed"))
            letDebounceExpire()

            // THEN
            fixture.reloads.get() shouldBe 1
        }

        @Test
        fun `onRepositoryChanged - should not reload after the rebase ended when no state is stored`() {
            // GIVEN
            val fixture = Fixture()
            fixture.observeTips(tips())
            fixture.rebasing = true
            fixture.observeTips(tips(sourceRemote = "pushed"))

            // WHEN
            fixture.rebasing = false
            fixture.observeTips(tips(sourceRemote = "pushed"))
            letDebounceExpire()

            // THEN
            fixture.reloads.get() shouldBe 0
        }

        @Test
        fun `onRepositoryChanged - should not reload when only the local tips changed`() {
            // GIVEN
            val fixture = Fixture()
            fixture.showBehind()
            fixture.observeTips(tips())

            // WHEN
            fixture.observeTips(tips(sourceLocal = "rebased locally"))
            letDebounceExpire()

            // THEN
            fixture.reloads.get() shouldBe 0
        }

        @Test
        fun `onBannerChanged - should record the tips again after the branches changed`() {
            // GIVEN
            val fixture = Fixture()
            fixture.showBehind()
            fixture.observeTips(tips())
            fixture.changeBanner(fixture.banner.copy(sourceBranch = "feature/bar"))

            // WHEN the first observation after the change only records the tips
            fixture.observeTips(tips(sourceRemote = "other branch tip"))
            letDebounceExpire()

            // THEN
            fixture.reloads.get() shouldBe 0
        }
    }

    @Nested
    inner class RebaseState {
        @Test
        fun `onRepositoryChanged - should report a rebase while the repository rebases and stop after it ended`() {
            // GIVEN
            val fixture = Fixture()

            // WHEN the repository starts rebasing
            fixture.rebasing = true
            fixture.viewModel.onRepositoryChanged(fixture.repository)
            val whileRebasing = fixture.viewModel.rebaseProgress.value
            fixture.rebasing = false
            fixture.viewModel.onRepositoryChanged(fixture.repository)

            // THEN
            assertSoftly {
                whileRebasing shouldBe RebaseProgress.Rebasing
                fixture.viewModel.rebaseProgress.value shouldBe RebaseProgress.None
            }
        }

        @Test
        fun `onRepositoryChanged - should report a rebase when the banner has no branches`() {
            // GIVEN
            val fixture = Fixture()
            fixture.banner = fixture.banner.copy(sourceBranch = "", destinationBranch = "")

            // WHEN
            fixture.rebasing = true
            fixture.viewModel.onRepositoryChanged(fixture.repository)

            // THEN
            fixture.viewModel.rebaseProgress.value shouldBe RebaseProgress.Rebasing
        }

        @Test
        fun `onRepositoryChanged - should not report a rebase for another git operation`() {
            // GIVEN
            val fixture = Fixture()
            fixture.mergeInProgress = true

            // WHEN
            fixture.viewModel.onRepositoryChanged(fixture.repository)

            // THEN
            fixture.viewModel.rebaseProgress.value shouldBe RebaseProgress.None
        }

        @Test
        fun `onRepositoryChanged - should ignore a change of another repository`() {
            // GIVEN
            val fixture = Fixture()
            val otherRepository = mockk<GitRepository>(relaxed = true)
            fixture.rebasing = true

            // WHEN
            fixture.viewModel.onRepositoryChanged(otherRepository)

            // THEN
            fixture.viewModel.rebaseProgress.value shouldBe RebaseProgress.None
        }

        @Test
        fun `seedRebaseState - should show a rebase that was already running`() {
            // GIVEN
            val fixture = Fixture()
            fixture.rebasing = true

            // WHEN
            fixture.viewModel.seedRebaseState()

            // THEN
            fixture.viewModel.rebaseProgress.value shouldBe RebaseProgress.Rebasing
        }

        @Test
        fun `rebaseWithAi - should do nothing while a rebase is in progress and work again afterwards`() {
            // GIVEN
            val fixture = Fixture()
            fixture.showBehind()
            fixture.rebasing = true
            fixture.viewModel.onRepositoryChanged(fixture.repository)

            // WHEN
            fixture.viewModel.rebaseWithAi()
            val duringRebase = fixture.rebasedStates.size
            fixture.rebasing = false
            fixture.viewModel.onRepositoryChanged(fixture.repository)
            fixture.viewModel.rebaseWithAi()

            // THEN
            assertSoftly {
                duringRebase shouldBe 0
                fixture.rebasedStates.size shouldBe 1
            }
        }
    }

    @Nested
    inner class Retries {
        @Test
        fun `onRepositoryChanged - should reload again while the bar is still shown`() {
            // GIVEN
            val fixture = Fixture(retryDelays = listOf(50.milliseconds, 50.milliseconds))
            fixture.showBehind()
            fixture.observeTips(tips())

            // WHEN
            fixture.observeTips(tips(sourceRemote = "pushed"))
            awaitReloads(fixture = fixture, expected = 3)
            letDebounceExpire()

            // THEN the first reload and the two retries
            fixture.reloads.get() shouldBe 3
        }

        @Test
        fun `onRepositoryChanged - should stop reloading when the bar hides`() {
            // GIVEN
            val fixture = Fixture(retryDelays = listOf(300.milliseconds, 300.milliseconds))
            fixture.showBehind()
            fixture.observeTips(tips())
            fixture.observeTips(tips(sourceRemote = "pushed"))
            awaitReloads(fixture = fixture, expected = 1)

            // WHEN the reload found that the pull request is up to date
            fixture.showBehind(commits = 0)
            Thread.sleep(RETRY_SETTLE_MILLIS)

            // THEN
            fixture.reloads.get() shouldBe 1
        }
    }

    @Nested
    inner class RebaseAfterGit {
        private fun rebasedTips(sourceRemote: String = "old", headRevision: String = "rebased"): ObservedBranchTips {
            return tips(
                sourceRemote = sourceRemote,
                destinationRemote = "main-tip",
                headRevision = headRevision
            )
        }

        @Test
        fun `onRepositoryChanged - should report awaiting push after the rebase finished locally`() {
            // GIVEN
            val fixture = Fixture()
            fixture.ancestors.add("main-tip" to "rebased")

            // WHEN the rebase finished: HEAD has main-tip, origin/feature/foo still points at the old commit
            fixture.observeTips(rebasedTips())

            // THEN
            fixture.viewModel.rebaseProgress.value shouldBe RebaseProgress.AwaitingPush
        }

        @Test
        fun `rebaseWithAi - should do nothing while awaiting push`() {
            // GIVEN
            val fixture = Fixture()
            fixture.ancestors.add("main-tip" to "rebased")
            fixture.showBehind()
            fixture.observeTips(rebasedTips())

            // WHEN
            fixture.viewModel.rebaseWithAi()

            // THEN
            assertSoftly {
                fixture.viewModel.rebaseProgress.value shouldBe RebaseProgress.AwaitingPush
                fixture.rebasedStates shouldBe emptyList()
            }
        }

        @Test
        fun `onRepositoryChanged - should report nothing after the rebase was aborted`() {
            // GIVEN
            val fixture = Fixture()
            fixture.ancestors.add("main-tip" to "rebased")
            fixture.observeTips(rebasedTips())

            // WHEN HEAD goes back to the commit origin/feature/foo already has
            fixture.observeTips(rebasedTips(headRevision = "old"))

            // THEN
            fixture.viewModel.rebaseProgress.value shouldBe RebaseProgress.None
        }

        @Test
        fun `onRepositoryChanged - should report awaiting Bitbucket after the push`() {
            // GIVEN
            val fixture = Fixture()
            fixture.ancestors.add("main-tip" to "rebased")
            fixture.observeTips(rebasedTips())

            // WHEN the pushed branch reaches origin/feature/foo
            fixture.observeTips(rebasedTips(sourceRemote = "rebased"))

            // THEN
            awaitRebaseProgress(fixture = fixture, expected = RebaseProgress.AwaitingBitbucket)
            fixture.viewModel.rebaseProgress.value shouldBe RebaseProgress.AwaitingBitbucket
        }

        @Test
        fun `onRepositoryChanged - should stop awaiting Bitbucket after the timeout`() {
            // GIVEN
            val fixture = Fixture()
            fixture.ancestors.add("main-tip" to "rebased")
            fixture.observeTips(rebasedTips())
            fixture.observeTips(rebasedTips(sourceRemote = "rebased"))
            awaitRebaseProgress(fixture = fixture, expected = RebaseProgress.AwaitingBitbucket)

            // WHEN
            awaitRebaseProgress(fixture = fixture, expected = RebaseProgress.None)

            // THEN
            fixture.viewModel.rebaseProgress.value shouldBe RebaseProgress.None
        }

        @Test
        fun `show - should stop awaiting Bitbucket when the pull request is up to date`() {
            // GIVEN
            val fixture = Fixture()
            fixture.ancestors.add("main-tip" to "rebased")
            fixture.showBehind()
            fixture.observeTips(rebasedTips())
            fixture.observeTips(rebasedTips(sourceRemote = "rebased"))
            awaitRebaseProgress(fixture = fixture, expected = RebaseProgress.AwaitingBitbucket)

            // WHEN
            fixture.showBehind(commits = 0)

            // THEN
            assertSoftly {
                fixture.viewModel.state.value.shouldBeNull()
                fixture.viewModel.rebaseProgress.value shouldBe RebaseProgress.None
            }
        }

        @Test
        fun `onRepositoryChanged - should not report a rebase in a work tree that was never fetched`() {
            // GIVEN HEAD and origin/feature/foo both already contain the destination tip
            val fixture = Fixture()
            fixture.ancestors.add("main-tip" to "head")
            fixture.ancestors.add("main-tip" to "remote-source")

            // WHEN
            fixture.observeTips(tips(destinationRemote = "main-tip"))

            // THEN
            fixture.viewModel.rebaseProgress.value shouldBe RebaseProgress.None
        }

        @Test
        fun `onRepositoryChanged - should prefer rebasing over awaiting push`() {
            // GIVEN
            val fixture = Fixture()
            fixture.ancestors.add("main-tip" to "rebased")
            fixture.rebasing = true

            // WHEN
            fixture.observeTips(rebasedTips())

            // THEN
            fixture.viewModel.rebaseProgress.value shouldBe RebaseProgress.Rebasing
        }

        @Test
        fun `onBannerChanged - should reset the rebase progress when the branches change`() {
            // GIVEN
            val fixture = Fixture()
            fixture.ancestors.add("main-tip" to "rebased")
            fixture.observeTips(rebasedTips())

            // WHEN
            fixture.ancestors.clear()
            fixture.changeBanner(fixture.banner.copy(destinationBranch = "develop"))

            // THEN
            awaitRebaseProgress(fixture = fixture, expected = RebaseProgress.None)
            fixture.viewModel.rebaseProgress.value shouldBe RebaseProgress.None
        }

        @Test
        fun `onRepositoryChanged - should run git once for repeated events with the same tips`() {
            // GIVEN
            val fixture = Fixture()
            fixture.ancestors.add("main-tip" to "same")
            val sameTips = tips(
                sourceRemote = "same",
                destinationRemote = "main-tip",
                headRevision = "same"
            )

            // WHEN
            fixture.observeTips(sameTips)
            fixture.observeTips(sameTips)

            // THEN
            assertSoftly {
                fixture.ancestorCalls.get() shouldBe 1
                fixture.viewModel.rebaseProgress.value shouldBe RebaseProgress.None
            }
        }

        @Test
        fun `refreshAncestry - should report awaiting push that existed before the bar started`() {
            // GIVEN
            val fixture = Fixture()
            fixture.ancestors.add("main-tip" to "rebased")
            fixture.currentTips = rebasedTips()

            // WHEN
            fixture.viewModel.refreshAncestry(fixture.repository)

            // THEN
            fixture.viewModel.rebaseProgress.value shouldBe RebaseProgress.AwaitingPush
        }
    }

    @Nested
    inner class SyncNow {
        @Test
        fun `show - should check the merge once for the current head and destination`() {
            // GIVEN
            val fixture = Fixture()

            // WHEN
            fixture.showBehind()

            // THEN
            assertSoftly {
                fixture.mergeCheckCalls.get() shouldBe 1
                fixture.mergeChecks.single() shouldBe ("head" to "remote-destination")
                fixture.viewModel.destinationMergeability.value shouldBe MergeConflictCheckResult.Clean
            }
        }

        @Test
        fun `onRepositoryChanged - should check the merge again only when head or the remote destination moved`() {
            // GIVEN
            val fixture = Fixture()
            fixture.showBehind()

            // WHEN
            fixture.observeTips(fixture.currentTips)
            fixture.observeTips(fixture.currentTips.copy(sourceRemote = "new-source"))
            val afterSourceMove = fixture.mergeCheckCalls.get()
            fixture.observeTips(fixture.currentTips.copy(headRevision = "new-head"))
            val afterHeadMove = fixture.mergeCheckCalls.get()
            fixture.observeTips(
                fixture.currentTips.copy(headRevision = "new-head", destinationRemote = "new-destination")
            )

            // THEN
            assertSoftly {
                afterSourceMove shouldBe 1
                afterHeadMove shouldBe 2
                fixture.mergeCheckCalls.get() shouldBe 3
                fixture.mergeChecks.last() shouldBe ("new-head" to "new-destination")
            }
        }

        @Test
        fun `onRepositoryChanged - should not check the merge while no state is stored`() {
            // GIVEN
            val fixture = Fixture()

            // WHEN
            fixture.observeTips(fixture.currentTips)

            // THEN
            fixture.mergeCheckCalls.get() shouldBe 0
        }

        @Test
        fun `destinationMergeability - should reset to unknown while a new check runs`() {
            // GIVEN
            val fixture = Fixture()
            fixture.showBehind()
            val entered = CountDownLatch(1)
            val release = CountDownLatch(1)
            fixture.mergeCheckBlocker = {
                entered.countDown()
                release.await(2, TimeUnit.SECONDS)
            }

            // WHEN
            val thread = Thread { fixture.observeTips(fixture.currentTips.copy(headRevision = "new-head")) }
            thread.start()
            entered.await(2, TimeUnit.SECONDS) shouldBe true

            // THEN
            fixture.viewModel.destinationMergeability.value shouldBe MergeConflictCheckResult.Unknown
            release.countDown()
            thread.join(2_000)
            fixture.viewModel.destinationMergeability.value shouldBe MergeConflictCheckResult.Clean
        }

        @Test
        fun `onBannerChanged - should reset mergeability when the branches change`() {
            // GIVEN
            val fixture = Fixture()
            fixture.showBehind()
            val entered = CountDownLatch(1)
            val release = CountDownLatch(1)
            fixture.mergeCheckBlocker = {
                entered.countDown()
                release.await(2, TimeUnit.SECONDS)
            }

            // WHEN
            val next = fixture.banner.copy(destinationBranch = "release")
            val thread = Thread { fixture.changeBanner(next) }
            thread.start()
            entered.await(2, TimeUnit.SECONDS) shouldBe true

            // THEN
            fixture.viewModel.destinationMergeability.value shouldBe MergeConflictCheckResult.Unknown
            release.countDown()
            thread.join(2_000)
            fixture.mergeChecks.last() shouldBe ("head" to "remote-destination")
        }

        @Test
        fun `syncNow - should do nothing unless the merge is clean`() {
            // GIVEN
            val fixture = Fixture()
            fixture.mergeability = MergeConflictCheckResult.Conflicts
            fixture.showBehind()

            // WHEN
            fixture.viewModel.syncNow()

            // THEN
            fixture.syncCalls.get() shouldBe 0
            fixture.viewModel.syncPhase.value shouldBe SyncNowPhase.Idle
        }

        @Test
        fun `syncNow - should do nothing while the red bar is visible`() {
            // GIVEN
            val fixture = Fixture()
            fixture.showBehind()
            fixture.redBarVisible = true

            // WHEN
            fixture.viewModel.syncNow()

            // THEN
            fixture.syncCalls.get() shouldBe 0
        }

        @Test
        fun `syncNow - should do nothing while a rebase is in progress`() {
            // GIVEN
            val fixture = Fixture()
            fixture.showBehind()
            fixture.rebasing = true
            fixture.viewModel.onRepositoryChanged(fixture.repository)

            // WHEN
            fixture.viewModel.syncNow()

            // THEN
            fixture.syncCalls.get() shouldBe 0
            fixture.viewModel.rebaseProgress.value shouldBe RebaseProgress.Rebasing
        }

        @Test
        fun `syncNow - should notify and stop with unsaved documents`() {
            // GIVEN
            val fixture = Fixture()
            fixture.showBehind()
            fixture.unsavedDocuments = true

            // WHEN
            fixture.viewModel.syncNow()

            // THEN
            fixture.syncCalls.get() shouldBe 0
            fixture.notifiedSyncOutcomes.single().second shouldBe
                SyncNowOutcome.NotReady(SyncNowBlockReason.UnsavedDocuments)
        }

        @Test
        fun `syncNow - should run once while a sync is running`() {
            // GIVEN
            val fixture = Fixture()
            fixture.showBehind()
            fixture.syncNowHandler = {
                delay(100)
                SyncNowOutcome.Pushed(headRevision = "new-head")
            }

            // WHEN
            fixture.viewModel.syncNow()
            fixture.viewModel.syncNow()

            // THEN
            assertSoftly {
                fixture.syncCalls.get() shouldBe 1
                fixture.viewModel.syncPhase.value shouldBe SyncNowPhase.Running
            }
            awaitSyncPhase(fixture, SyncNowPhase.Synced)
            fixture.viewModel.syncPhase.value shouldBe SyncNowPhase.Synced
        }

        @Test
        fun `syncNow - should not keep the sync phase when another pull request is shown`() {
            // GIVEN
            val fixture = Fixture()
            fixture.showBehind()
            fixture.syncNowHandler = {
                delay(100)
                SyncNowOutcome.Pushed(headRevision = "new-head")
            }
            fixture.viewModel.syncNow()

            // WHEN
            fixture.showBehind(pullRequestId = 10L)
            awaitSyncPhase(fixture, SyncNowPhase.Idle)

            // THEN
            fixture.viewModel.syncPhase.value shouldBe SyncNowPhase.Idle
        }

        @Test
        fun `syncNow - should set the phase to synced after a push and back to idle after the timeout`() {
            // GIVEN
            val fixture = Fixture()
            fixture.showBehind()

            // WHEN
            fixture.viewModel.syncNow()
            awaitSyncPhase(fixture, SyncNowPhase.Synced)

            // THEN
            fixture.viewModel.syncPhase.value shouldBe SyncNowPhase.Synced
            awaitSyncPhase(fixture, SyncNowPhase.Idle)
            fixture.viewModel.syncPhase.value shouldBe SyncNowPhase.Idle
        }

        @Test
        fun `syncNow - should set the phase back to idle after a failure and notify the outcome`() {
            // GIVEN
            val fixture = Fixture()
            fixture.showBehind()
            val outcome = SyncNowOutcome.PushFailed(gitMessage = "remote: push rejected")
            fixture.syncNowHandler = { outcome }

            // WHEN
            fixture.viewModel.syncNow()

            // THEN
            assertSoftly {
                fixture.viewModel.syncPhase.value shouldBe SyncNowPhase.Idle
                fixture.notifiedSyncOutcomes.single().second shouldBe outcome
            }
        }

        @Test
        fun `syncNow - should schedule a reload after a push`() {
            // GIVEN
            val fixture = Fixture()
            fixture.showBehind()

            // WHEN
            fixture.viewModel.syncNow()
            awaitReloads(fixture, 1)

            // THEN
            fixture.reloads.get() shouldBe 1
        }

        @Test
        fun `rebaseWithAi - should do nothing while a sync is running`() {
            // GIVEN
            val fixture = Fixture()
            fixture.showBehind()
            fixture.syncNowHandler = {
                delay(100)
                SyncNowOutcome.Pushed(headRevision = "new-head")
            }
            fixture.viewModel.syncNow()

            // WHEN
            fixture.viewModel.rebaseWithAi()

            // THEN
            fixture.rebasedStates.isEmpty() shouldBe true
            awaitSyncPhase(fixture, SyncNowPhase.Synced)
        }
    }

    @Nested
    inner class RebaseLinkVisibility {
        @Test
        fun `rebaseLinkModeOf - should map every combination of the inputs`() {
            // GIVEN every combination of Air availability, red bar visibility and rebase progress
            val combinations = buildList {
                for (air in listOf(true, false)) {
                    for (red in listOf(false, true)) {
                        for (progress in RebaseProgress.entries) {
                            add(Triple(air, red, progress))
                        }
                    }
                }
            }

            // WHEN
            val results = combinations.map { (air, red, progress) ->
                rebaseLinkModeOf(
                    isAirAvailable = air,
                    isRedBarVisible = red,
                    rebaseProgress = progress,
                    isSyncActive = false
                )
            }

            // THEN
            results shouldBe listOf(
                RebaseLinkMode.Link,
                RebaseLinkMode.InProgress,
                RebaseLinkMode.AwaitingPush,
                RebaseLinkMode.AwaitingBitbucket,
                RebaseLinkMode.Hidden,
                RebaseLinkMode.InProgress,
                RebaseLinkMode.AwaitingPush,
                RebaseLinkMode.AwaitingBitbucket,
                RebaseLinkMode.Hidden,
                RebaseLinkMode.InProgress,
                RebaseLinkMode.AwaitingPush,
                RebaseLinkMode.AwaitingBitbucket,
                RebaseLinkMode.Hidden,
                RebaseLinkMode.InProgress,
                RebaseLinkMode.AwaitingPush,
                RebaseLinkMode.AwaitingBitbucket
            )
        }
    }

    private companion object {
        val DEBOUNCE = 100.milliseconds
        val AWAITING_TIMEOUT = 2_000.milliseconds
        const val SETTLE_MILLIS = 400L
        const val POLL_MILLIS = 10L
        const val RETRY_SETTLE_MILLIS = 800L
        const val AWAIT_NANOS = 3_000_000_000L
    }
}