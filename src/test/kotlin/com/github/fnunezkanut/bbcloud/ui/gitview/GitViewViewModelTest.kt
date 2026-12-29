package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestListResult
import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestListSource
import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestState
import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestSummary
import com.github.fnunezkanut.bbcloud.cache.PullRequestCacheRefresh
import com.github.fnunezkanut.bbcloud.git.BranchWorktreeAddResult
import com.github.fnunezkanut.bbcloud.git.LeftoverRefusal
import com.github.fnunezkanut.bbcloud.git.StashOutcome
import com.github.fnunezkanut.bbcloud.git.WorktreeEntry
import com.github.fnunezkanut.bbcloud.git.WorktreeRemovalResult
import com.github.fnunezkanut.bbcloud.git.view.BranchWorktreeState
import com.github.fnunezkanut.bbcloud.git.view.CurrentWorktreeInfo
import com.github.fnunezkanut.bbcloud.git.view.GitCommitAuthor
import com.github.fnunezkanut.bbcloud.git.view.GitCommitAuthorSettings
import com.github.fnunezkanut.bbcloud.git.view.GitCommitDetail
import com.github.fnunezkanut.bbcloud.git.view.GitCommitFile
import com.github.fnunezkanut.bbcloud.git.view.GitCommitFileStatus
import com.github.fnunezkanut.bbcloud.git.view.GitContainingRef
import com.github.fnunezkanut.bbcloud.git.view.GitDiffHunk
import com.github.fnunezkanut.bbcloud.git.view.GitDiffLine
import com.github.fnunezkanut.bbcloud.git.view.GitDiffLineKind
import com.github.fnunezkanut.bbcloud.git.view.GitFileDiff
import com.github.fnunezkanut.bbcloud.git.view.GitLogCommit
import com.github.fnunezkanut.bbcloud.git.view.GitPullOutcome
import com.github.fnunezkanut.bbcloud.git.view.GitPushBranch
import com.github.fnunezkanut.bbcloud.git.view.GitPushOutcome
import com.github.fnunezkanut.bbcloud.git.view.GitPushRefStatus
import com.github.fnunezkanut.bbcloud.git.view.GitRefEntry
import com.github.fnunezkanut.bbcloud.git.view.GitRefKind
import com.github.fnunezkanut.bbcloud.git.view.GitRefUpdate
import com.github.fnunezkanut.bbcloud.git.view.GitRemoteProvider
import com.github.fnunezkanut.bbcloud.git.view.GitSquashResult
import com.github.fnunezkanut.bbcloud.git.view.GitStageState
import com.github.fnunezkanut.bbcloud.git.view.GitStatusSnapshot
import com.github.fnunezkanut.bbcloud.git.view.GitViewResult
import com.github.fnunezkanut.bbcloud.git.view.GraphEdgeLineStyle
import com.github.fnunezkanut.bbcloud.git.view.GraphNodeKind
import com.github.fnunezkanut.bbcloud.git.view.HistoryOrder
import com.github.fnunezkanut.bbcloud.git.view.HistoryScope
import com.github.fnunezkanut.bbcloud.git.view.HunkWriteOutcome
import com.github.fnunezkanut.bbcloud.git.view.RemoteRenameOutcome
import com.github.fnunezkanut.bbcloud.git.view.WorktreeLocation
import com.github.fnunezkanut.bbcloud.project.BranchWorktreeLayout.LeftoverAction
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Path
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

@Tag("unit")
class GitViewViewModelTest {
    private val repository = GitViewRepository(root = Path.of("/nonexistent/repo"), workspace = "acme", repoSlug = "repo", remoteName = "origin")

    private fun viewModel(
        dataSource: FakeGitViewDataSource,
        pageSize: Int = 3,
        debounceDelay: suspend (kotlin.time.Duration) -> Unit = {},
        initialShowRemoteBranches: Boolean = false,
        onShowRemoteBranchesChanged: (Boolean) -> Unit = {},
        initialShowCommitHashes: Boolean = true,
        onShowCommitHashesChanged: (Boolean) -> Unit = {},
        initialUseAncestorOrdering: Boolean = false,
        onUseAncestorOrderingChanged: (Boolean) -> Unit = {},
        initialCommitTableLayout: GitViewCommitTableLayout = GitViewCommitTableLayout(),
        onCommitTableLayoutChanged: (GitViewCommitTableLayout) -> Unit = {},
        copyToClipboard: (String) -> Unit = {},
        authorAvatars: GitViewAuthorAvatarSource = NoGitViewAuthorAvatars,
        pullRequestSource: GitViewPullRequestSource = NoGitViewPullRequests,
        openSettings: () -> Unit = {},
        openFeedbackDuration: Duration = GitViewViewModel.DEFAULT_OPEN_FEEDBACK_DURATION,
        openFeedbackDelay: suspend (Duration) -> Unit = {},
        coroutineScope: CoroutineScope = CoroutineScope(Dispatchers.Unconfined),
        onRemoteRefsFetched: suspend () -> Unit = {},
        pendingFileMessages: GitViewPendingFileMessages = GitViewPendingFileMessages.DEFAULT,
        deleteNewFiles: suspend (List<String>) -> Map<String, String> = { emptyMap() },
        onWorkingTreeChanged: () -> Unit = {},
        discardHunkInWorkingTree: suspend (path: String, hunk: GitDiffHunk) -> GitViewResult<HunkWriteOutcome> = { _, _ ->
            GitViewResult.Failure(message = "not available")
        },
        squashMessages: GitViewSquashMessages = GitViewSquashMessages.DEFAULT,
        isBranchProtected: (String) -> Boolean = { false },
        runInBackground: suspend (title: String, block: suspend () -> Unit) -> Unit = { _, block -> block() },
        repository: GitViewRepository? = null,
        commitMessageGenerator: GitViewCommitMessageGenerator = NoGitViewCommitMessageGenerator,
        commitMessageGenerationMessages: GitViewCommitMessageGenerationMessages = GitViewCommitMessageGenerationMessages.DEFAULT,
        commitMessageGenerationTimeout: Duration = GitViewViewModel.DEFAULT_COMMIT_MESSAGE_GENERATION_TIMEOUT
    ): GitViewViewModel {
        return GitViewViewModel(
            repository = repository ?: this.repository,
            dataSource = dataSource,
            coroutineScope = coroutineScope,
            runOnEdt = { block -> block() },
            operationState = { GitOperationState.NONE },
            jumpTargetNotLoadedMessage = { "not loaded" },
            pageSize = pageSize,
            debounceDelay = debounceDelay,
            initialShowRemoteBranches = initialShowRemoteBranches,
            onShowRemoteBranchesChanged = onShowRemoteBranchesChanged,
            initialShowCommitHashes = initialShowCommitHashes,
            onShowCommitHashesChanged = onShowCommitHashesChanged,
            initialUseAncestorOrdering = initialUseAncestorOrdering,
            onUseAncestorOrderingChanged = onUseAncestorOrderingChanged,
            initialCommitTableLayout = initialCommitTableLayout,
            onCommitTableLayoutChanged = onCommitTableLayoutChanged,
            copyToClipboard = copyToClipboard,
            authorAvatars = authorAvatars,
            pullRequestSource = pullRequestSource,
            openSettings = openSettings,
            openFeedbackDuration = openFeedbackDuration,
            openFeedbackDelay = openFeedbackDelay,
            onRemoteRefsFetched = onRemoteRefsFetched,
            pendingFileMessages = pendingFileMessages,
            deleteNewFiles = deleteNewFiles,
            onWorkingTreeChanged = onWorkingTreeChanged,
            discardHunkInWorkingTree = discardHunkInWorkingTree,
            squashMessages = squashMessages,
            isBranchProtected = isBranchProtected,
            runInBackground = runInBackground,
            commitMessageGenerator = commitMessageGenerator,
            commitMessageGenerationMessages = commitMessageGenerationMessages,
            commitMessageGenerationTimeout = commitMessageGenerationTimeout
        )
    }

    private fun worktree(path: String, branch: String): WorktreeEntry {
        return WorktreeEntry(
            path = Path.of(path),
            head = "c0",
            branchName = branch,
            isBare = false,
            isDetached = false,
            isLocked = false,
            lockReason = null,
            isPrunable = false
        )
    }

    private fun chain(count: Int): List<com.github.fnunezkanut.bbcloud.git.view.GitLogCommit> {
        return (0 until count).map { index ->
            if (index == count - 1) testCommit("c$index") else testCommit("c$index", "c${index + 1}")
        }
    }

    private fun authoredCommit(hash: String, parents: List<String> = emptyList(), name: String, email: String): GitLogCommit {
        return testCommit(hash = hash).copy(parents = parents, authorName = name, authorEmail = email)
    }

    @Nested
    inner class ShowCommitHashes {
        @Test
        fun `state - should default to showing commit hashes`() {
            // GIVEN
            val model = viewModel(dataSource = FakeGitViewDataSource())

            // WHEN
            val state = model.state.value

            // THEN
            state.showCommitHashes shouldBe true
        }

        @Test
        fun `state - should use the initial commit hash visibility`() {
            // GIVEN
            val model = viewModel(
                dataSource = FakeGitViewDataSource(),
                initialShowCommitHashes = false
            )

            // WHEN
            val state = model.state.value

            // THEN
            state.showCommitHashes shouldBe false
        }

        @Test
        fun `setShowCommitHashes - should persist each actual change once and not refresh`() {
            // GIVEN
            val changes = mutableListOf<Boolean>()
            val dataSource = FakeGitViewDataSource(allCommits = chain(count = 3))
            val model = viewModel(
                dataSource = dataSource,
                onShowCommitHashesChanged = { show -> changes += show }
            )

            // WHEN
            model.setShowCommitHashes(show = false)
            model.setShowCommitHashes(show = false)
            model.setShowCommitHashes(show = true)

            // THEN
            assertSoftly {
                changes shouldContainExactly listOf(false, true)
                model.state.value.showCommitHashes shouldBe true
                dataSource.commitRequests.shouldBeEmpty()
            }
        }
    }

    @Nested
    inner class CommitTableLayout {
        @Test
        fun `state - should sanitize initial column widths`() {
            // GIVEN
            val initial = GitViewCommitTableLayout(authorWidthDp = 10_000, descriptionWidthDp = -1)

            // WHEN
            val model = viewModel(dataSource = FakeGitViewDataSource(), initialCommitTableLayout = initial)

            // THEN
            assertSoftly {
                model.state.value.commitTableLayout.authorWidthDp shouldBe GitViewCommitTableLayout.MAX_AUTHOR_WIDTH_DP
                model.state.value.commitTableLayout.descriptionWidthDp shouldBe
                    GitViewCommitTableLayout.MIN_DESCRIPTION_WIDTH_DP
            }
        }

        @Test
        fun `resize - should update memory without persisting until finished`() {
            // GIVEN
            val persisted = mutableListOf<GitViewCommitTableLayout>()
            val model = viewModel(
                dataSource = FakeGitViewDataSource(),
                onCommitTableLayoutChanged = { layout -> persisted += layout }
            )

            // WHEN
            model.resizeCommitTableLayout(column = GitViewCommitColumn.AUTHOR, widthDp = 240)
            model.resizeCommitTableLayout(column = GitViewCommitColumn.DATE, widthDp = 200)
            val beforeFinish = model.state.value.commitTableLayout
            val callbacksBeforeFinish = persisted.toList()
            model.commitTableLayoutResizeFinished()

            // THEN
            assertSoftly {
                beforeFinish.authorWidthDp shouldBe 240
                beforeFinish.dateWidthDp shouldBe 200
                callbacksBeforeFinish.shouldBeEmpty()
                persisted shouldContainExactly listOf(beforeFinish)
            }
        }

        @Test
        fun `resize - should support all five columns and persist once`() {
            // GIVEN
            val persisted = mutableListOf<GitViewCommitTableLayout>()
            val model = viewModel(
                dataSource = FakeGitViewDataSource(),
                onCommitTableLayoutChanged = { layout -> persisted += layout }
            )

            // WHEN
            GitViewCommitColumn.entries.forEach { column ->
                model.resizeCommitTableLayout(column = column, widthDp = 200)
            }
            model.commitTableLayoutResizeFinished()

            // THEN
            val final = model.state.value.commitTableLayout
            assertSoftly {
                GitViewCommitColumn.entries.forEach { column ->
                    final.widthDp(column = column) shouldBe 200
                }
                persisted shouldContainExactly listOf(final)
            }
        }

        @Test
        fun `resize - should ignore duplicate values and finish without changes`() {
            // GIVEN
            val persisted = mutableListOf<GitViewCommitTableLayout>()
            val model = viewModel(
                dataSource = FakeGitViewDataSource(),
                onCommitTableLayoutChanged = { layout -> persisted += layout }
            )

            // WHEN
            model.commitTableLayoutResizeFinished()
            model.resizeCommitTableLayout(column = GitViewCommitColumn.AUTHOR, widthDp = 180)
            model.commitTableLayoutResizeFinished()

            // THEN
            persisted.shouldBeEmpty()
        }

        @Test
        fun `showCommitHashes - should retain the hidden commit width`() {
            // GIVEN
            val model = viewModel(
                dataSource = FakeGitViewDataSource(),
                initialCommitTableLayout = GitViewCommitTableLayout(commitWidthDp = 120)
            )

            // WHEN
            model.setShowCommitHashes(show = false)

            // THEN
            assertSoftly {
                model.state.value.showCommitHashes shouldBe false
                model.state.value.commitTableLayout.commitWidthDp shouldBe 120
            }
        }
    }

    @Nested
    inner class AncestorOrdering {
        @Test
        fun `state - should default to date order`() {
            // GIVEN
            val model = viewModel(dataSource = FakeGitViewDataSource())

            // WHEN
            val state = model.state.value

            // THEN
            state.historyOrder shouldBe HistoryOrder.DATE
        }

        @Test
        fun `state - should use the initial ancestor ordering`() {
            // GIVEN
            val model = viewModel(
                dataSource = FakeGitViewDataSource(),
                initialUseAncestorOrdering = true
            )

            // WHEN
            val state = model.state.value

            // THEN
            state.historyOrder shouldBe HistoryOrder.ANCESTOR
        }

        @Test
        fun `refresh - should load commits in the current order`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource(allCommits = chain(count = 3))
            val model = viewModel(dataSource = dataSource, initialUseAncestorOrdering = true)

            // WHEN
            model.refresh()

            // THEN
            dataSource.commitOrders shouldContainExactly listOf(HistoryOrder.ANCESTOR)
        }

        @Test
        fun `setUseAncestorOrdering - should persist each actual change once`() {
            // GIVEN
            val changes = mutableListOf<Boolean>()
            val model = viewModel(
                dataSource = FakeGitViewDataSource(allCommits = chain(count = 3)),
                onUseAncestorOrderingChanged = { enabled -> changes += enabled }
            )

            // WHEN
            model.setUseAncestorOrdering(enabled = true)
            model.setUseAncestorOrdering(enabled = true)
            model.setUseAncestorOrdering(enabled = false)

            // THEN
            assertSoftly {
                changes shouldContainExactly listOf(true, false)
                model.state.value.historyOrder shouldBe HistoryOrder.DATE
            }
        }

        @Test
        fun `setUseAncestorOrdering - should reload the first page in the new order`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource(allCommits = chain(count = 6))
            val model = viewModel(dataSource = dataSource)
            model.refresh()
            model.loadMore()
            dataSource.commitRequests.size shouldBe 2

            // WHEN
            model.setUseAncestorOrdering(enabled = true)

            // THEN
            assertSoftly {
                dataSource.commitRequests.last() shouldBe (3 to 0)
                dataSource.commitOrders.last() shouldBe HistoryOrder.ANCESTOR
                model.state.value.commits shouldHaveSize 3
            }
        }

        @Test
        fun `loadMore - should page in the selected order`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource(allCommits = chain(count = 6))
            val model = viewModel(dataSource = dataSource, initialUseAncestorOrdering = true)
            model.refresh()

            // WHEN
            model.loadMore()

            // THEN
            dataSource.commitOrders shouldContainExactly listOf(HistoryOrder.ANCESTOR, HistoryOrder.ANCESTOR)
        }
    }

    @Test
    fun `copyCommitHash - should pass the full 40-character hash to the clipboard`() {
        // GIVEN
        val copied = mutableListOf<String>()
        val hash = "a".repeat(40)
        val model = viewModel(
            dataSource = FakeGitViewDataSource(),
            copyToClipboard = { text -> copied += text }
        )

        // WHEN
        model.copyCommitHash(commit = testCommit(hash = hash))

        // THEN
        copied shouldContainExactly listOf(hash)
    }

    @Test
    fun `copyShortCommitHash - should pass the 7-character short hash to the clipboard`() {
        // GIVEN
        val copied = mutableListOf<String>()
        val hash = "a".repeat(40)
        val model = viewModel(
            dataSource = FakeGitViewDataSource(),
            copyToClipboard = { text -> copied += text }
        )

        // WHEN
        model.copyShortCommitHash(commit = testCommit(hash = hash))

        // THEN
        copied shouldContainExactly listOf("aaaaaaa")
    }

    @Nested
    inner class AuthorAvatars {
        private val alice = GitViewAuthor(name = "Alice", email = "alice@example.com")
        private val bob = GitViewAuthor(name = "Bob", email = "bob@example.com")

        private fun aliceCommit(hash: String, parents: List<String> = emptyList()): GitLogCommit {
            return authoredCommit(hash = hash, parents = parents, name = alice.name, email = alice.email)
        }

        private fun bobCommit(hash: String, parents: List<String> = emptyList()): GitLogCommit {
            return authoredCommit(hash = hash, parents = parents, name = bob.name, email = bob.email)
        }

        private fun avatarMatch(url: String): GitViewAuthorMatch {
            return GitViewAuthorMatch(avatarUrl = url, displayName = null)
        }

        @Test
        fun `refresh - should not look up authors without a Bitbucket remote`() {
            // GIVEN
            val avatarSource = FakeGitViewAuthorAvatarSource()
            val nonBitbucketRepository = repository.copy(workspace = null, repoSlug = null, remoteName = null)
            val model = viewModel(
                dataSource = FakeGitViewDataSource(allCommits = listOf(aliceCommit(hash = "c0"))),
                authorAvatars = avatarSource,
                repository = nonBitbucketRepository
            )

            // WHEN
            model.refresh()

            // THEN
            assertSoftly {
                avatarSource.matchCalls.shouldHaveSize(0)
                model.state.value.authorMatches shouldBe emptyMap()
            }
        }

        @Test
        fun `refresh - should match authors and prefetch their distinct avatars`() {
            // GIVEN
            val avatarSource = FakeGitViewAuthorAvatarSource()
            avatarSource.matchResult = mapOf(
                alice to avatarMatch(url = "avatar-alice"),
                bob to avatarMatch(url = "avatar-bob")
            )
            val model = viewModel(
                dataSource = FakeGitViewDataSource(
                    allCommits = listOf(
                        aliceCommit(hash = "c0", parents = listOf("c1")),
                        bobCommit(hash = "c1", parents = listOf("c2")),
                        aliceCommit(hash = "c2")
                    )
                ),
                authorAvatars = avatarSource
            )

            // WHEN
            model.refresh()

            // THEN
            assertSoftly {
                avatarSource.matchCalls.single().authors shouldContainExactly listOf(alice, bob)
                model.state.value.authorMatches shouldBe avatarSource.matchResult
                avatarSource.prefetchCalls.single() shouldContainExactly listOf("avatar-alice", "avatar-bob")
            }
        }

        @Test
        fun `refresh - should pass the repository workspace and git user email to the avatar source`() {
            // GIVEN
            val avatarSource = FakeGitViewAuthorAvatarSource()
            avatarSource.matchResult = mapOf(alice to avatarMatch(url = "avatar-alice"))
            val dataSource = FakeGitViewDataSource(allCommits = listOf(aliceCommit(hash = "c0")))
            dataSource.commitAuthor = GitViewResult.Success(
                value = com.github.fnunezkanut.bbcloud.git.view.GitCommitAuthor(name = "Repo User", email = "repo@example.com")
            )
            val model = viewModel(dataSource = dataSource, authorAvatars = avatarSource)

            // WHEN
            model.refresh()

            // THEN
            val call = avatarSource.matchCalls.single()
            assertSoftly {
                call.workspace shouldBe "acme"
                call.gitUserEmail shouldBe "repo@example.com"
            }
        }

        @Test
        fun `refresh - should pass the same author on many commits only once`() {
            // GIVEN
            val avatarSource = FakeGitViewAuthorAvatarSource()
            val model = viewModel(
                dataSource = FakeGitViewDataSource(
                    allCommits = listOf(
                        aliceCommit(hash = "c0", parents = listOf("c1")),
                        aliceCommit(hash = "c1")
                    )
                ),
                authorAvatars = avatarSource
            )

            // WHEN
            model.refresh()

            // THEN
            avatarSource.matchCalls.single().authors shouldContainExactly listOf(alice)
        }

        @Test
        fun `refresh - should retry an unmatched author but not a matched author`() {
            // GIVEN
            val avatarSource = FakeGitViewAuthorAvatarSource()
            avatarSource.matchResult = mapOf(alice to avatarMatch(url = "avatar-alice"))
            val model = viewModel(
                dataSource = FakeGitViewDataSource(
                    allCommits = listOf(
                        aliceCommit(hash = "c0", parents = listOf("c1")),
                        bobCommit(hash = "c1")
                    )
                ),
                authorAvatars = avatarSource
            )
            model.refresh()

            // WHEN
            model.refresh()

            // THEN
            assertSoftly {
                avatarSource.matchCalls.shouldHaveSize(2)
                avatarSource.matchCalls.last().authors shouldContainExactly listOf(bob)
            }
        }

        @Test
        fun `loadMore - should look up only new authors and not retry unmatched ones`() {
            // GIVEN
            val avatarSource = FakeGitViewAuthorAvatarSource()
            avatarSource.matchResult = mapOf(alice to avatarMatch(url = "avatar-alice"))
            val model = viewModel(
                dataSource = FakeGitViewDataSource(
                    allCommits = listOf(
                        aliceCommit(hash = "c0", parents = listOf("c1")),
                        bobCommit(hash = "c1", parents = listOf("c2")),
                        authoredCommit(hash = "c2", name = "Carol", email = "carol@example.com")
                    )
                ),
                pageSize = 2,
                authorAvatars = avatarSource
            )
            model.refresh()

            // WHEN
            model.loadMore()

            // THEN
            val carol = GitViewAuthor(name = "Carol", email = "carol@example.com")
            assertSoftly {
                avatarSource.matchCalls.shouldHaveSize(2)
                avatarSource.matchCalls.last().authors shouldContainExactly listOf(carol)
            }
        }

        @Test
        fun `fireLoaded - should increment the author avatar revision`() {
            // GIVEN
            val avatarSource = FakeGitViewAuthorAvatarSource()
            avatarSource.matchResult = mapOf(alice to avatarMatch(url = "avatar-alice"))
            val model = viewModel(
                dataSource = FakeGitViewDataSource(allCommits = listOf(aliceCommit(hash = "c0"))),
                authorAvatars = avatarSource
            )
            model.refresh()

            // WHEN
            avatarSource.fireLoaded()

            // THEN
            model.state.value.authorAvatarRevision shouldBe 1
        }

        @Test
        fun `refresh - should recover and retry authors after a match failure`() {
            // GIVEN
            val avatarSource = FakeGitViewAuthorAvatarSource()
            avatarSource.matchFailure = IllegalStateException("avatar lookup failed")
            val model = viewModel(
                dataSource = FakeGitViewDataSource(allCommits = listOf(aliceCommit(hash = "c0"))),
                authorAvatars = avatarSource
            )
            model.refresh()
            check(model.state.value.authorMatches.isEmpty())

            // WHEN
            avatarSource.matchFailure = null
            avatarSource.matchResult = mapOf(alice to avatarMatch(url = "avatar-alice"))
            model.refresh()

            // THEN
            assertSoftly {
                avatarSource.matchCalls.shouldHaveSize(2)
                avatarSource.matchCalls.last().authors shouldContainExactly listOf(alice)
                model.state.value.authorMatches shouldBe avatarSource.matchResult
            }
        }
    }

    @Test
    fun `refresh - should load commits, graph, status and worktree states`() {
        // GIVEN
        val dataSource = FakeGitViewDataSource(
            allCommits = chain(count = 5),
            statusEntries = listOf(testEntry(path = "a.txt"), testEntry(path = "b.txt", index = 'M', workTree = '.')),
            worktrees = listOf(
                worktree(path = "/nonexistent/repo", branch = "main"),
                worktree(path = "/nonexistent/wt", branch = "feature")
            )
        )
        val model = viewModel(dataSource = dataSource)

        // WHEN
        model.refresh()

        // THEN
        assertSoftly(model.state.value) {
            loading shouldBe false
            commits.map { commit -> commit.hash } shouldContainExactly listOf("c0", "c1", "c2")
            graphRows shouldHaveSize 3
            canLoadMore shouldBe true
            selectedStatusPath shouldBe "a.txt"
            branchWorktreeStates["main"] shouldBe BranchWorktreeState.CheckedOutHereOnly
            branchWorktreeStates["feature"].shouldBeInstanceOf<BranchWorktreeState.LockedByOtherWorktree>()
            errorMessage.shouldBeNull()
        }
    }

    @Test
    fun `refresh - should keep the selected file and the commit list instance when nothing changed`() {
        // GIVEN
        val dataSource = FakeGitViewDataSource(allCommits = chain(count = 2), statusEntries = listOf(testEntry("a"), testEntry("b")))
        val model = viewModel(dataSource = dataSource)
        model.refresh()
        model.selectStatusFile(path = "b")
        val commitsBefore = model.state.value.commits

        // WHEN
        model.refresh()

        // THEN
        assertSoftly {
            model.state.value.selectedStatusPath shouldBe "b"
            (model.state.value.commits === commitsBefore) shouldBe true
        }
    }

    @Test
    fun `refresh - should drop a result that a newer refresh replaced`() {
        // GIVEN: the edt hand-off is deferred so the first result arrives after the second refresh started
        val dataSource = FakeGitViewDataSource(allCommits = chain(count = 2))
        val pending = mutableListOf<() -> Unit>()
        val model = GitViewViewModel(
            repository = repository,
            dataSource = dataSource,
            coroutineScope = CoroutineScope(Dispatchers.Unconfined),
            runOnEdt = { block -> pending += block },
            operationState = { GitOperationState.NONE },
            jumpTargetNotLoadedMessage = { "not loaded" },
            pageSize = 3
        )
        model.refresh()
        dataSource.allCommits = chain(count = 1)
        model.refresh()

        // WHEN: the newer result is applied first, then the stale one
        pending[1]()
        pending[0]()

        // THEN
        model.state.value.commits.map { commit -> commit.hash } shouldContainExactly listOf("c0")
    }

    @Test
    fun `refresh - should not report an error for a repository without commits`() {
        // GIVEN
        val dataSource = FakeGitViewDataSource(branchInfo = testBranchInfo(headHash = null, initial = true))
        val model = viewModel(dataSource = dataSource)

        // WHEN
        model.refresh()

        // THEN
        assertSoftly(model.state.value) {
            errorMessage.shouldBeNull()
            commits.shouldBeEmpty()
        }
    }

    @Test
    fun `refresh - should keep the previous status and show the message when status fails`() {
        // GIVEN
        val dataSource = FakeGitViewDataSource(statusEntries = listOf(testEntry("a")))
        val model = viewModel(dataSource = dataSource)
        model.refresh()
        dataSource.statusResult = GitViewResult.Failure(message = "fatal: index locked")

        // WHEN
        model.refresh()

        // THEN
        assertSoftly(model.state.value) {
            errorMessage shouldBe "fatal: index locked"
            statusEntries.map { entry -> entry.path } shouldContainExactly listOf("a")
        }
    }

    @Test
    fun `loadMore - should append the next page and extend the graph`() {
        // GIVEN
        val dataSource = FakeGitViewDataSource(allCommits = chain(count = 5))
        val model = viewModel(dataSource = dataSource)
        model.refresh()

        // WHEN
        model.loadMore()

        // THEN
        assertSoftly(model.state.value) {
            commits.map { commit -> commit.hash } shouldContainExactly listOf("c0", "c1", "c2", "c3", "c4")
            graphRows shouldHaveSize 5
            graphRows.map { row -> row.nodeLane }.toSet() shouldBe setOf(0)
            canLoadMore shouldBe false
        }
    }

    @Test
    fun `jumpToCommit - should load pages until the commit is found`() {
        // GIVEN
        val dataSource = FakeGitViewDataSource(allCommits = chain(count = 10))
        val model = viewModel(dataSource = dataSource)
        model.refresh()

        // WHEN
        model.jumpToCommit(hash = "c7")

        // THEN
        assertSoftly(model.state.value) {
            highlightedCommitHash shouldBe "c7"
            commits shouldHaveSize 9
            infoMessage.shouldBeNull()
        }
    }

    @Test
    fun `jumpToCommit - should show a message when the commit is not in the history`() {
        // GIVEN
        val dataSource = FakeGitViewDataSource(allCommits = chain(count = 4))
        val model = viewModel(dataSource = dataSource)
        model.refresh()

        // WHEN
        model.jumpToCommit(hash = "unknown")

        // THEN
        assertSoftly(model.state.value) {
            infoMessage shouldBe "not loaded"
            highlightedCommitHash.shouldBeNull()
        }
    }

    @Nested
    inner class HeadLeadLayout {
        @Test
        fun `refresh - should open a head lead when HEAD is below a newer unrelated commit`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource(
                allCommits = chain(count = 5),
                branchInfo = testBranchInfo(head = "feature", headHash = "c2")
            )
            val model = viewModel(dataSource = dataSource)

            // WHEN
            model.refresh()

            // THEN
            val lead = model.state.value.graphHeadLead.shouldNotBeNull()
            val headRow = model.state.value.graphRows.single { row -> row.commitHash == "c2" }
            headRow.nodeLane shouldBe lead.lane
        }

        @Test
        fun `refresh - should rebuild the layout when the head hash changes`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource(
                allCommits = chain(count = 3),
                branchInfo = testBranchInfo(headHash = "c0")
            )
            val model = viewModel(dataSource = dataSource)
            model.refresh()
            val rowsBefore = model.state.value.graphRows

            // WHEN
            dataSource.branchInfo = testBranchInfo(headHash = "c1")
            model.refresh()

            // THEN
            (model.state.value.graphRows !== rowsBefore) shouldBe true
        }

        @Test
        fun `refresh - should keep the graph rows instance when only the status changes`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource(
                allCommits = chain(count = 3),
                statusEntries = listOf(testEntry("a.txt"))
            )
            val model = viewModel(dataSource = dataSource)
            model.refresh()
            val rowsBefore = model.state.value.graphRows

            // WHEN
            dataSource.statusEntries = listOf(testEntry("a.txt"), testEntry("b.txt"))
            model.refresh()

            // THEN
            (model.state.value.graphRows === rowsBefore) shouldBe true
        }

        @Test
        fun `highlightCommit - should keep the graph rows instance`() {
            // GIVEN
            val model = viewModel(dataSource = FakeGitViewDataSource(allCommits = chain(count = 3)))
            model.refresh()
            val rowsBefore = model.state.value.graphRows

            // WHEN
            model.highlightCommit(hash = "c1")

            // THEN
            (model.state.value.graphRows === rowsBefore) shouldBe true
        }

        @Test
        fun `jumpToCommit - should keep the previous highlight until the target page arrives`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource(allCommits = chain(count = 10))
            val model = viewModel(dataSource = dataSource)
            model.refresh()
            model.highlightCommit(hash = "c1")
            val gate = CompletableDeferred<Unit>()
            dataSource.loadCommitsGate = gate

            // WHEN
            model.jumpToCommit(hash = "c7")

            // THEN
            assertSoftly(model.state.value) {
                highlightedCommitHash shouldBe "c1"
                loadingMore shouldBe true
            }

            // WHEN
            gate.complete(Unit)

            // THEN
            assertSoftly(model.state.value) {
                highlightedCommitHash shouldBe "c7"
                loadingMore shouldBe false
            }
        }
    }

    @Nested
    inner class ChangesViewSelection {
        @Test
        fun `refresh - should select the Uncommitted changes row on the first load when files are pending`() {
            // GIVEN
            val model = viewModel(dataSource = FakeGitViewDataSource(allCommits = chain(count = 2), statusEntries = listOf(testEntry("a.txt"))))

            // WHEN
            model.refresh()

            // THEN
            assertSoftly(model.state.value) {
                workingTreeSelected shouldBe true
                highlightedCommitHash.shouldBeNull()
            }
        }

        @Test
        fun `refresh - should not select the Uncommitted changes row on a clean working tree`() {
            // GIVEN
            val model = viewModel(dataSource = FakeGitViewDataSource(allCommits = chain(count = 2)))

            // WHEN
            model.refresh()

            // THEN
            model.state.value.workingTreeSelected shouldBe false
        }

        @Test
        fun `refresh - should not select the Uncommitted changes row while a commit is highlighted`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource(allCommits = chain(count = 2))
            val model = viewModel(dataSource = dataSource)
            model.refresh()
            model.highlightCommit(hash = "c1")
            dataSource.statusEntries = listOf(testEntry("a.txt"))

            // WHEN
            model.refresh()

            // THEN
            assertSoftly(model.state.value) {
                workingTreeSelected shouldBe false
                highlightedCommitHash shouldBe "c1"
            }
        }

        @Test
        fun `refresh - should keep the Uncommitted changes row selected when the last pending file disappears`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource(allCommits = chain(count = 2), statusEntries = listOf(testEntry("a.txt")))
            val model = viewModel(dataSource = dataSource)
            model.refresh()
            dataSource.statusEntries = emptyList()

            // WHEN
            model.refresh()

            // THEN
            assertSoftly(model.state.value) {
                statusEntries.shouldBeEmpty()
                workingTreeSelected shouldBe true
            }
        }

        @Test
        fun `selectWorkingTree - should select the row and clear the highlighted commit`() {
            // GIVEN
            val model = viewModel(dataSource = FakeGitViewDataSource(allCommits = chain(count = 2)))
            model.refresh()
            model.highlightCommit(hash = "c1")

            // WHEN
            model.selectWorkingTree()

            // THEN
            assertSoftly(model.state.value) {
                workingTreeSelected shouldBe true
                highlightedCommitHash.shouldBeNull()
            }
        }

        @Test
        fun `showChangesView - should open the changes view on a clean working tree`() {
            // GIVEN
            val model = viewModel(dataSource = FakeGitViewDataSource(allCommits = chain(count = 2)))
            model.refresh()

            // WHEN
            model.showChangesView()

            // THEN
            changesViewVisible(state = model.state.value) shouldBe true
        }

        @Test
        fun `showChangesView - should keep the view open when it already is`() {
            // GIVEN
            val model = viewModel(dataSource = FakeGitViewDataSource(allCommits = chain(count = 2), statusEntries = listOf(testEntry("a.txt"))))
            model.refresh()

            // WHEN
            model.showChangesView()

            // THEN
            changesViewVisible(state = model.state.value) shouldBe true
        }

        @Test
        fun `showCommitView - should open the commit view and clear the highlighted commit`() {
            // GIVEN
            val model = viewModel(dataSource = FakeGitViewDataSource(allCommits = chain(count = 2), statusEntries = listOf(testEntry("a.txt"))))
            model.refresh()
            model.highlightCommit(hash = "c1")

            // WHEN
            model.showCommitView()

            // THEN
            assertSoftly(model.state.value) {
                workingTreeSelected shouldBe true
                highlightedCommitHash.shouldBeNull()
            }
        }

        @Test
        fun `highlightCommit - should deselect the Uncommitted changes row and keep the commit message draft`() {
            // GIVEN
            val model = viewModel(dataSource = FakeGitViewDataSource(allCommits = chain(count = 2), statusEntries = listOf(testEntry("a.txt"))))
            model.refresh()
            model.setCommitMessage(message = "draft")

            // WHEN
            model.highlightCommit(hash = "c1")

            // THEN
            assertSoftly(model.state.value) {
                workingTreeSelected shouldBe false
                highlightedCommitHash shouldBe "c1"
                commitMessage shouldBe "draft"
            }
        }

        @Test
        fun `jumpToCommit - should deselect the Uncommitted changes row for a loaded commit`() {
            // GIVEN
            val model = viewModel(dataSource = FakeGitViewDataSource(allCommits = chain(count = 3), statusEntries = listOf(testEntry("a.txt"))))
            model.refresh()

            // WHEN
            model.jumpToCommit(hash = "c1")

            // THEN
            assertSoftly(model.state.value) {
                workingTreeSelected shouldBe false
                highlightedCommitHash shouldBe "c1"
            }
        }

        @Test
        fun `jumpToCommit - should deselect the Uncommitted changes row after loading more pages`() {
            // GIVEN
            val model = viewModel(dataSource = FakeGitViewDataSource(allCommits = chain(count = 10), statusEntries = listOf(testEntry("a.txt"))))
            model.refresh()

            // WHEN
            model.jumpToCommit(hash = "c7")

            // THEN
            assertSoftly(model.state.value) {
                workingTreeSelected shouldBe false
                highlightedCommitHash shouldBe "c7"
            }
        }

        @Test
        fun `jumpToCommit - should keep the selection when the target is not found`() {
            // GIVEN
            val model = viewModel(dataSource = FakeGitViewDataSource(allCommits = chain(count = 4), statusEntries = listOf(testEntry("a.txt"))))
            model.refresh()

            // WHEN
            model.jumpToCommit(hash = "unknown")

            // THEN
            assertSoftly(model.state.value) {
                workingTreeSelected shouldBe true
                infoMessage shouldBe "not loaded"
            }
        }
    }

    @Nested
    inner class RemoteProvider {
        @Test
        fun `refresh - should detect the provider of the remotes`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            val model = viewModel(dataSource = dataSource)

            // WHEN
            model.refresh()

            // THEN
            model.state.value.remoteProvider shouldBe GitRemoteProvider.BITBUCKET
        }

        @Test
        fun `refresh - should show the other provider for remotes on different services`() {
            // GIVEN
            val urls = mapOf("origin" to listOf("git@bitbucket.org:x/y.git"), "mirror" to listOf("git@github.com:x/y.git"))
            val dataSource = FakeGitViewDataSource(remoteUrls = GitViewResult.Success(value = urls))
            val model = viewModel(dataSource = dataSource)

            // WHEN
            model.refresh()

            // THEN
            model.state.value.remoteProvider shouldBe GitRemoteProvider.OTHER
        }

        @Test
        fun `refresh - should keep the previous provider when reading the remotes fails`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            val model = viewModel(dataSource = dataSource)
            model.refresh()
            dataSource.remoteUrls = GitViewResult.Failure(message = "boom")

            // WHEN
            model.refresh()

            // THEN
            model.state.value.remoteProvider shouldBe GitRemoteProvider.BITBUCKET
        }
    }

    @Nested
    inner class CommitAuthor {
        private fun authorSource(): FakeGitViewDataSource {
            return FakeGitViewDataSource(
                statusEntries = listOf(testEntry("a", index = 'M', workTree = '.')),
                branchInfo = testBranchInfo()
            )
        }

        @Test
        fun `loadCommitAuthorSettings - should return the data source result`() {
            // GIVEN
            val settings = GitCommitAuthorSettings(
                repositoryName = "Work Name",
                repositoryEmail = "work@example.com",
                inheritedName = "Test User",
                inheritedEmail = "test@example.com"
            )
            val dataSource = authorSource().apply {
                commitAuthorSettings = GitViewResult.Success(value = settings)
            }
            val model = viewModel(dataSource = dataSource)

            // WHEN
            val result = runBlocking { model.loadCommitAuthorSettings() }

            // THEN
            result shouldBe GitViewResult.Success(value = settings)
        }

        @Test
        fun `updateCommitAuthor - should write the trimmed override, show the info and refresh`() {
            // GIVEN
            val dataSource = authorSource()
            val model = viewModel(dataSource = dataSource)
            model.refresh()
            val loadsBefore = dataSource.statusLoads
            dataSource.commitAuthor = GitViewResult.Success(
                value = GitCommitAuthor(
                    name = "Jane Doe",
                    email = "jane@example.com",
                    repositoryOverride = true
                )
            )

            // WHEN
            model.updateCommitAuthor(request = CommitAuthorRequest.Override("  Jane Doe ", " jane@example.com "))

            // THEN
            assertSoftly {
                dataSource.setRepositoryCommitAuthorCalls shouldContainExactly listOf("Jane Doe" to "jane@example.com")
                dataSource.clearRepositoryCommitAuthorCalls shouldBe 0
                model.state.value.infoMessage shouldBe "author overridden"
                model.state.value.commitAuthorUpdateInProgress shouldBe false
                dataSource.statusLoads shouldBe loadsBefore + 1
                model.state.value.commitAuthor shouldBe GitCommitAuthor(
                    name = "Jane Doe",
                    email = "jane@example.com",
                    repositoryOverride = true
                )
            }
        }

        @Test
        fun `updateCommitAuthor - should clear the override for UseInherited`() {
            // GIVEN
            val dataSource = authorSource()
            val model = viewModel(dataSource = dataSource)
            model.refresh()

            // WHEN
            model.updateCommitAuthor(request = CommitAuthorRequest.UseInherited)

            // THEN
            assertSoftly {
                dataSource.clearRepositoryCommitAuthorCalls shouldBe 1
                dataSource.setRepositoryCommitAuthorCalls.shouldBeEmpty()
                model.state.value.infoMessage shouldBe "author inherited"
                model.state.value.commitAuthorUpdateInProgress shouldBe false
            }
        }

        @Test
        fun `updateCommitAuthor - should show the git error on failure`() {
            // GIVEN
            val dataSource = authorSource().apply {
                setRepositoryCommitAuthorResult = GitViewResult.Failure(message = "config locked")
            }
            val model = viewModel(dataSource = dataSource)
            model.refresh()

            // WHEN
            model.updateCommitAuthor(request = CommitAuthorRequest.Override("Jane Doe", "jane@example.com"))

            // THEN
            assertSoftly {
                dataSource.setRepositoryCommitAuthorCalls shouldContainExactly listOf("Jane Doe" to "jane@example.com")
                model.state.value.errorMessage shouldBe "config locked"
                model.state.value.infoMessage.shouldBeNull()
                model.state.value.commitAuthorUpdateInProgress shouldBe false
            }
        }

        @Test
        fun `updateCommitAuthor - should ignore the request while a commit runs`() {
            // GIVEN
            val gate = CompletableDeferred<Unit>()
            val dataSource = authorSource().apply { commitGate = gate }
            val model = viewModel(dataSource = dataSource)
            model.refresh()
            model.setCommitMessage(message = "hello")
            model.commit()
            model.state.value.commitInProgress shouldBe true

            // WHEN
            model.updateCommitAuthor(request = CommitAuthorRequest.UseInherited)

            // THEN
            assertSoftly {
                dataSource.clearRepositoryCommitAuthorCalls shouldBe 0
                dataSource.setRepositoryCommitAuthorCalls.shouldBeEmpty()
                model.state.value.commitAuthorUpdateInProgress shouldBe false
            }
            gate.complete(Unit)
        }
    }

    @Nested
    inner class GenerateCommitMessage {
        private val messages = GitViewCommitMessageGenerationMessages(
            timedOut = { seconds -> "timed out after $seconds s" },
            failed = { "Kiro failed" },
            notLoggedIn = { "Kiro login needed" }
        )

        private fun stagedSource(): FakeGitViewDataSource {
            return FakeGitViewDataSource(statusEntries = listOf(testEntry("a", index = 'M', workTree = '.')))
        }

        private fun readyModel(
            dataSource: FakeGitViewDataSource,
            generator: GitViewCommitMessageGenerator,
            timeout: Duration = GitViewViewModel.DEFAULT_COMMIT_MESSAGE_GENERATION_TIMEOUT,
            coroutineScope: CoroutineScope = CoroutineScope(Dispatchers.Unconfined)
        ): GitViewViewModel {
            val model = viewModel(
                dataSource = dataSource,
                coroutineScope = coroutineScope,
                commitMessageGenerator = generator,
                commitMessageGenerationMessages = messages,
                commitMessageGenerationTimeout = timeout
            )
            model.refresh()
            model.setKiroCommitMessageAvailable(available = true)
            return model
        }

        @Test
        fun `generateCommitMessage - should put the generated message into the message box`() {
            // GIVEN
            val dataSource = stagedSource()
            val received = mutableListOf<com.github.fnunezkanut.bbcloud.git.view.GitStagedChanges>()
            val generator = GitViewCommitMessageGenerator { changes ->
                received += changes
                CommitMessageGeneration.Generated(message = "Add a\n\nIt adds a.")
            }
            val model = readyModel(dataSource = dataSource, generator = generator)
            model.setCommitMessage(message = "draft")

            // WHEN
            model.generateCommitMessage()

            // THEN
            assertSoftly {
                model.state.value.commitMessage shouldBe "Add a\n\nIt adds a."
                model.state.value.commitMessageGenerating shouldBe false
                model.state.value.errorMessage.shouldBeNull()
                dataSource.stagedChangesCalls shouldContainExactly listOf(GitViewViewModel.COMMIT_MESSAGE_MAX_DIFF_BYTES)
                received shouldContainExactly listOf((dataSource.stagedChangesResult as GitViewResult.Success).value)
            }
        }

        @Test
        fun `generateCommitMessage - should do nothing while Kiro is unavailable`() {
            // GIVEN
            val dataSource = stagedSource()
            var calls = 0
            val generator = GitViewCommitMessageGenerator { _ ->
                calls++
                CommitMessageGeneration.Failed
            }
            val model = readyModel(dataSource = dataSource, generator = generator)
            model.setKiroCommitMessageAvailable(available = false)

            // WHEN
            model.generateCommitMessage()

            // THEN
            assertSoftly {
                calls shouldBe 0
                dataSource.stagedChangesCalls.shouldBeEmpty()
                model.state.value.commitMessageGenerating shouldBe false
            }
        }

        @Test
        fun `generateCommitMessage - should do nothing when nothing is staged`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource(statusEntries = listOf(testEntry("a", index = '.', workTree = 'M')))
            var calls = 0
            val generator = GitViewCommitMessageGenerator { _ ->
                calls++
                CommitMessageGeneration.Failed
            }
            val model = readyModel(dataSource = dataSource, generator = generator)

            // WHEN
            model.generateCommitMessage()

            // THEN
            assertSoftly {
                calls shouldBe 0
                dataSource.stagedChangesCalls.shouldBeEmpty()
            }
        }

        @Test
        fun `generateCommitMessage - should show the timeout error when Kiro does not answer in time`() {
            // GIVEN
            val never = CompletableDeferred<CommitMessageGeneration>()
            val generator = GitViewCommitMessageGenerator { _ -> never.await() }
            val scope = CoroutineScope(Dispatchers.Default)
            val model = readyModel(dataSource = stagedSource(), generator = generator, timeout = 50.milliseconds, coroutineScope = scope)
            val deadline = System.currentTimeMillis() + 5_000
            while (model.state.value.statusEntries.isEmpty() && System.currentTimeMillis() < deadline) {
                Thread.sleep(10)
            }

            // WHEN
            model.generateCommitMessage()
            val generatingBefore = model.state.value.commitMessageGenerating
            while (model.state.value.commitMessageGenerating && System.currentTimeMillis() < deadline) {
                Thread.sleep(10)
            }

            // THEN
            assertSoftly {
                generatingBefore shouldBe true
                model.state.value.commitMessageGenerating shouldBe false
                model.state.value.errorMessage shouldBe "timed out after 0 s"
            }
            scope.cancel()
        }

        @Test
        fun `generateCommitMessage - should show the failure and keep the draft when Kiro fails`() {
            // GIVEN
            val model = readyModel(dataSource = stagedSource(), generator = { CommitMessageGeneration.Failed })
            model.setCommitMessage(message = "draft")

            // WHEN
            model.generateCommitMessage()

            // THEN
            assertSoftly {
                model.state.value.commitMessage shouldBe "draft"
                model.state.value.errorMessage shouldBe "Kiro failed"
                model.state.value.commitMessageGenerating shouldBe false
            }
        }

        @Test
        fun `generateCommitMessage - should show the login error and keep the draft when kiro-cli is not logged in`() {
            // GIVEN
            val model = readyModel(dataSource = stagedSource(), generator = { CommitMessageGeneration.NotLoggedIn })
            model.setCommitMessage(message = "draft")

            // WHEN
            model.generateCommitMessage()

            // THEN
            assertSoftly {
                model.state.value.commitMessage shouldBe "draft"
                model.state.value.errorMessage shouldBe "Kiro login needed"
            }
        }

        @Test
        fun `generateCommitMessage - should fail without asking Kiro when the staged changes cannot be read`() {
            // GIVEN
            val dataSource = stagedSource().apply { stagedChangesResult = GitViewResult.Failure(message = "boom") }
            var calls = 0
            val generator = GitViewCommitMessageGenerator { _ ->
                calls++
                CommitMessageGeneration.Generated(message = "x")
            }
            val model = readyModel(dataSource = dataSource, generator = generator)

            // WHEN
            model.generateCommitMessage()

            // THEN
            assertSoftly {
                calls shouldBe 0
                model.state.value.errorMessage shouldBe "Kiro failed"
            }
        }

        @Test
        fun `generateCommitMessage - should stop on a second click and ignore the late result`() {
            // GIVEN
            val gate = CompletableDeferred<CommitMessageGeneration>()
            val model = readyModel(dataSource = stagedSource(), generator = { gate.await() })
            model.setCommitMessage(message = "draft")
            model.generateCommitMessage()
            val generatingBefore = model.state.value.commitMessageGenerating

            // WHEN
            model.generateCommitMessage()
            gate.complete(CommitMessageGeneration.Generated(message = "late"))

            // THEN
            assertSoftly {
                generatingBefore shouldBe true
                model.state.value.commitMessageGenerating shouldBe false
                model.state.value.commitMessage shouldBe "draft"
                model.state.value.errorMessage.shouldBeNull()
            }
        }

        @Test
        fun `commitBlocker - should block the commit while Kiro writes the message`() {
            // GIVEN
            val gate = CompletableDeferred<CommitMessageGeneration>()
            val dataSource = stagedSource()
            val model = readyModel(dataSource = dataSource, generator = { gate.await() })
            model.setCommitMessage(message = "draft")

            // WHEN
            model.generateCommitMessage()
            model.commit()

            // THEN
            assertSoftly {
                commitBlocker(state = model.state.value) shouldBe CommitBlocker.IN_PROGRESS
                dataSource.commitCalls.shouldBeEmpty()
            }
            gate.cancel()
        }

        @Test
        fun `setKiroCommitMessageAvailable - should stop a running request when Kiro goes away`() {
            // GIVEN
            val gate = CompletableDeferred<CommitMessageGeneration>()
            val model = readyModel(dataSource = stagedSource(), generator = { gate.await() })
            model.setCommitMessage(message = "draft")
            model.generateCommitMessage()

            // WHEN
            model.setKiroCommitMessageAvailable(available = false)
            gate.complete(CommitMessageGeneration.Generated(message = "late"))

            // THEN
            assertSoftly {
                model.state.value.commitMessageGenerating shouldBe false
                model.state.value.kiroCommitMessageAvailable shouldBe false
                model.state.value.commitMessage shouldBe "draft"
            }
        }
    }

    @Nested
    inner class Commit {
        private fun stagedSource(branch: com.github.fnunezkanut.bbcloud.git.view.GitStatusBranchInfo = testBranchInfo()): FakeGitViewDataSource {
            return FakeGitViewDataSource(statusEntries = listOf(testEntry("a", index = 'M', workTree = '.')), branchInfo = branch)
        }

        @Test
        fun `refresh - should load the author into the state`() {
            // GIVEN
            val model = viewModel(dataSource = stagedSource())

            // WHEN
            model.refresh()

            // THEN
            model.state.value.commitAuthor shouldBe com.github.fnunezkanut.bbcloud.git.view.GitCommitAuthor(name = "Test User", email = "test@example.com")
        }

        @Test
        fun `refresh - should show no error when the author read fails`() {
            // GIVEN
            val dataSource = stagedSource().apply { commitAuthor = GitViewResult.Failure(message = "boom") }
            val model = viewModel(dataSource = dataSource)

            // WHEN
            model.refresh()

            // THEN
            model.state.value.errorMessage.shouldBeNull()
        }

        @Test
        fun `commit - should commit the message, clear the draft, show the info and refresh`() {
            // GIVEN
            val dataSource = stagedSource()
            val model = viewModel(dataSource = dataSource)
            model.refresh()
            model.setCommitMessage(message = "hello")
            val loadsBefore = dataSource.statusLoads

            // WHEN
            model.commit()

            // THEN
            assertSoftly {
                dataSource.commitCalls shouldContainExactly listOf("hello")
                dataSource.pushCalls.shouldBeEmpty()
                model.state.value.commitMessage shouldBe ""
                model.state.value.infoMessage shouldBe "committed 1"
                model.state.value.commitInProgress shouldBe false
                dataSource.statusLoads shouldBe loadsBefore + 1
            }
        }

        @Test
        fun `commit - should report the number of files in the committed change`() {
            // GIVEN
            val dataSource = stagedSource().apply { commitResult = GitViewResult.Success(137) }
            val model = viewModel(dataSource = dataSource)
            model.refresh()
            model.setCommitMessage(message = "hello")

            // WHEN
            model.commit()

            // THEN
            model.state.value.infoMessage shouldBe "committed 137"
        }

        @Test
        fun `commit - should fall back to the staged count when the file count is unknown`() {
            // GIVEN
            val dataSource = stagedSource().apply { commitResult = GitViewResult.Success(0) }
            val model = viewModel(dataSource = dataSource)
            model.refresh()
            model.setCommitMessage(message = "hello")

            // WHEN
            model.commit()

            // THEN
            model.state.value.infoMessage shouldBe "committed 1"
        }

        @Test
        fun `commit - should keep the draft and show the error when git fails`() {
            // GIVEN
            val dataSource = stagedSource().apply { commitResult = GitViewResult.Failure(message = "hook failed") }
            val model = viewModel(dataSource = dataSource)
            model.refresh()
            model.setCommitMessage(message = "hello")

            // WHEN
            model.commit()

            // THEN
            assertSoftly {
                model.state.value.commitMessage shouldBe "hello"
                model.state.value.errorMessage shouldBe "hook failed"
                model.state.value.commitInProgress shouldBe false
            }
        }

        @Test
        fun `commit - should push to the target when push after commit is on`() {
            // GIVEN
            val dataSource = stagedSource()
            val model = viewModel(dataSource = dataSource)
            model.refresh()
            model.setCommitMessage(message = "hello")
            model.setPushAfterCommit(enabled = true)

            // WHEN
            model.commit()

            // THEN
            assertSoftly {
                dataSource.pushCalls shouldContainExactly listOf(Triple("origin", "main", true))
                model.state.value.infoMessage shouldBe "committed 1 and pushed origin/main"
                model.state.value.pushAfterCommit shouldBe true
            }
        }

        @Test
        fun `commit - should keep the commit and show the error when the push fails`() {
            // GIVEN
            val dataSource = stagedSource().apply { pushResult = GitViewResult.Failure(message = "rejected") }
            val model = viewModel(dataSource = dataSource)
            model.refresh()
            model.setCommitMessage(message = "hello")
            model.setPushAfterCommit(enabled = true)

            // WHEN
            model.commit()

            // THEN
            assertSoftly {
                model.state.value.commitMessage shouldBe ""
                model.state.value.errorMessage shouldBe "rejected"
            }
        }

        @Test
        fun `commit - should do nothing while blocked`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource(statusEntries = listOf(testEntry("a")))
            val model = viewModel(dataSource = dataSource)
            model.refresh()

            // WHEN
            model.commit()
            model.setCommitMessage(message = "hello")
            model.commit()

            // THEN
            dataSource.commitCalls.shouldBeEmpty()
        }
    }

    @Nested
    inner class Staging {
        @Test
        fun `toggleStaged - should stage an unstaged file and reload the status`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource(statusEntries = listOf(testEntry("a")))
            val model = viewModel(dataSource = dataSource)
            model.refresh()
            val loadsBefore = dataSource.statusLoads

            // WHEN
            model.toggleStaged(path = "a")

            // THEN
            assertSoftly {
                dataSource.stageCalls shouldContainExactly listOf(listOf("a"))
                dataSource.statusLoads shouldBe loadsBefore + 1
                model.state.value.stagingInProgress shouldBe false
            }
        }

        @Test
        fun `toggleStaged - should unstage a staged file with the initial repository flag`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource(
                statusEntries = listOf(testEntry("a", index = 'A', workTree = '.')),
                branchInfo = testBranchInfo(headHash = null, initial = true)
            )
            val model = viewModel(dataSource = dataSource)
            model.refresh()

            // WHEN
            model.toggleStaged(path = "a")

            // THEN
            dataSource.unstageCalls shouldContainExactly listOf(listOf("a") to true)
        }

        @Test
        fun `toggleStaged - should restore the entries and show the error when git fails`() {
            // GIVEN: the reload after the failure must not hide the rollback, so status keeps the original entry
            val original = testEntry("a")
            val dataSource = FakeGitViewDataSource(statusEntries = listOf(original))
            dataSource.stageResult = GitViewResult.Failure(message = "fatal: boom")
            val model = viewModel(dataSource = dataSource)
            model.refresh()
            dataSource.statusResult = GitViewResult.Failure(message = "fatal: boom")

            // WHEN
            model.toggleStaged(path = "a")

            // THEN
            assertSoftly(model.state.value) {
                statusEntries shouldContainExactly listOf(original)
                errorMessage shouldBe "fatal: boom"
            }
        }

        @Test
        fun `toggleStaged - should ignore conflicted files`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource(statusEntries = listOf(testEntry("a", conflicted = true)))
            val model = viewModel(dataSource = dataSource)
            model.refresh()

            // WHEN
            model.toggleStaged(path = "a")

            // THEN
            dataSource.stageCalls.shouldBeEmpty()
        }

        @Test
        fun `toggleAllStaged - should stage every file that is not fully staged`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource(
                statusEntries = listOf(
                    testEntry("a"),
                    testEntry("b", index = 'M', workTree = '.'),
                    testEntry("c", untracked = true),
                    testEntry("d", conflicted = true)
                )
            )
            val model = viewModel(dataSource = dataSource)
            model.refresh()

            // WHEN
            model.toggleAllStaged()

            // THEN
            dataSource.stageCalls shouldContainExactly listOf(listOf("a", "c"))
        }

        @Test
        fun `toggleAllStaged - should unstage everything when all files are staged`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource(
                statusEntries = listOf(testEntry("a", index = 'M', workTree = '.'), testEntry("b", index = 'A', workTree = '.'))
            )
            val model = viewModel(dataSource = dataSource)
            model.refresh()

            // WHEN
            model.toggleAllStaged()

            // THEN
            dataSource.unstageCalls shouldContainExactly listOf(listOf("a", "b") to false)
        }

        @Test
        fun `toggleStaged - should show the file as staged at once`() {
            // GIVEN: the write never finishes, so only the optimistic state is visible
            val dataSource = FakeGitViewDataSource(statusEntries = listOf(testEntry("a")))
            val pending = mutableListOf<() -> Unit>()
            var deferEdt = false
            val model = GitViewViewModel(
                repository = repository,
                dataSource = dataSource,
                coroutineScope = CoroutineScope(Dispatchers.Unconfined),
                runOnEdt = { block -> if (deferEdt) pending += block else block() },
                operationState = { GitOperationState.NONE },
                jumpTargetNotLoadedMessage = { "not loaded" }
            )
            model.refresh()
            deferEdt = true

            // WHEN
            model.toggleStaged(path = "a")

            // THEN
            assertSoftly(model.state.value) {
                statusEntries.single().stageState shouldBe GitStageState.STAGED
                stagingInProgress shouldBe true
            }
        }
    }

    @Nested
    inner class PendingFileActions {
        private fun localHeadRef(upstream: String, upstreamBranch: String): GitRefEntry {
            return GitRefEntry(
                kind = GitRefKind.LOCAL,
                fullName = "refs/heads/main",
                shortName = "main",
                remote = null,
                targetHash = "c0",
                isHead = true,
                upstream = upstream,
                ahead = 0,
                behind = 0,
                upstreamGone = false,
                upstreamRemote = "origin",
                upstreamBranch = upstreamBranch
            )
        }

        private val messages = GitViewPendingFileMessages(
            discarded = { count -> "discarded=$count" },
            removed = { count -> "removed=$count" },
            refused = { count -> "refused=$count" },
            removeFailed = { path, reason -> "remove-failed=$path:$reason" }
        )

        @Test
        fun `discardChanges - should restore only discardable files and refresh`() {
            // GIVEN
            val entries = listOf(
                testEntry(path = "modified.txt", index = 'M', workTree = '.'),
                testEntry(path = "renamed-new.txt", index = 'R', workTree = '.').copy(originalPath = "renamed-old.txt"),
                testEntry(path = "added.txt", index = 'A', workTree = '.'),
                testEntry(path = "untracked.txt", untracked = true),
                testEntry(path = "intent-to-add.txt", index = '.', workTree = 'A'),
                testEntry(path = "conflicted.txt", index = 'M', workTree = 'M', conflicted = true),
                testEntry(path = "submodule", index = 'M', workTree = '.').copy(isSubmodule = true),
                testEntry(path = "unstaged.txt")
            )
            val dataSource = FakeGitViewDataSource(statusEntries = entries)
            var workingTreeChanges = 0
            val model = viewModel(
                dataSource = dataSource,
                pendingFileMessages = messages,
                onWorkingTreeChanged = { workingTreeChanges++ }
            )
            model.refresh()
            val loadsBefore = dataSource.statusLoads

            // WHEN
            model.discardChanges(paths = entries.map { entry -> entry.path })

            // THEN
            assertSoftly(model.state.value) {
                dataSource.discardCalls shouldContainExactly listOf(
                    listOf("modified.txt", "renamed-new.txt", "renamed-old.txt", "unstaged.txt")
                )
                infoMessage shouldBe "discarded=3"
                errorMessage.shouldBeNull()
                stagingInProgress shouldBe false
                workingTreeChanges shouldBe 1
                dataSource.statusLoads shouldBe loadsBefore + 1
            }
        }

        @Test
        fun `discardChanges - should not call git when nothing is discardable`() {
            // GIVEN
            val entries = listOf(
                testEntry(path = "added.txt", index = 'A', workTree = '.'),
                testEntry(path = "untracked.txt", untracked = true),
                testEntry(path = "conflicted.txt", index = 'M', workTree = 'M', conflicted = true)
            )
            val dataSource = FakeGitViewDataSource(statusEntries = entries)
            val model = viewModel(dataSource = dataSource)
            model.refresh()
            val loadsBefore = dataSource.statusLoads

            // WHEN
            model.discardChanges(paths = entries.map { entry -> entry.path })

            // THEN
            assertSoftly {
                dataSource.discardCalls.shouldBeEmpty()
                dataSource.statusLoads shouldBe loadsBefore
                model.state.value.infoMessage.shouldBeNull()
                model.state.value.stagingInProgress shouldBe false
            }
        }

        @Test
        fun `discardChanges - should ignore the request while staging is in progress`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource(statusEntries = listOf(testEntry(path = "a.txt")))
            var workingTreeChanges = 0
            val model = viewModel(dataSource = dataSource, onWorkingTreeChanged = { workingTreeChanges++ })
            model.refresh()
            model.state.value = model.state.value.copy(stagingInProgress = true)
            val loadsBefore = dataSource.statusLoads

            // WHEN
            model.discardChanges(paths = listOf("a.txt"))

            // THEN
            assertSoftly {
                dataSource.discardCalls.shouldBeEmpty()
                dataSource.statusLoads shouldBe loadsBefore
                model.state.value.stagingInProgress shouldBe true
                workingTreeChanges shouldBe 0
            }
        }

        @Test
        fun `discardChanges - should show the git error on failure and still refresh`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource(statusEntries = listOf(testEntry(path = "a.txt")))
            dataSource.discardResult = GitViewResult.Failure(message = "fatal: boom")
            var workingTreeChanges = 0
            val model = viewModel(
                dataSource = dataSource,
                pendingFileMessages = messages,
                onWorkingTreeChanged = { workingTreeChanges++ }
            )
            model.refresh()
            val loadsBefore = dataSource.statusLoads

            // WHEN
            model.discardChanges(paths = listOf("a.txt"))

            // THEN
            assertSoftly(model.state.value) {
                dataSource.discardCalls shouldContainExactly listOf(listOf("a.txt"))
                errorMessage shouldBe "fatal: boom"
                infoMessage.shouldBeNull()
                stagingInProgress shouldBe false
                workingTreeChanges shouldBe 1
                dataSource.statusLoads shouldBe loadsBefore + 1
            }
        }

        @Test
        fun `removeNewFiles - should unstage index-added files and delete them`() {
            // GIVEN
            val entries = listOf(
                testEntry(path = "added.txt", index = 'A', workTree = '.'),
                testEntry(path = "intent-to-add.txt", index = '.', workTree = 'A'),
                testEntry(path = "untracked.txt", untracked = true)
            )
            val dataSource = FakeGitViewDataSource(statusEntries = entries)
            val deleteCalls = mutableListOf<List<String>>()
            val model = viewModel(
                dataSource = dataSource,
                pendingFileMessages = messages,
                deleteNewFiles = { paths ->
                    deleteCalls += paths
                    emptyMap()
                }
            )
            model.refresh()

            // WHEN
            model.removeNewFiles(paths = entries.map { entry -> entry.path })

            // THEN
            assertSoftly(model.state.value) {
                dataSource.pathsInRevisionCalls shouldContainExactly listOf(
                    "HEAD" to listOf("added.txt", "intent-to-add.txt", "untracked.txt")
                )
                dataSource.unstageCalls shouldContainExactly listOf(listOf("added.txt", "intent-to-add.txt") to false)
                deleteCalls shouldContainExactly listOf(listOf("added.txt", "intent-to-add.txt", "untracked.txt"))
                infoMessage shouldBe "removed=3"
                errorMessage.shouldBeNull()
                stagingInProgress shouldBe false
            }
        }

        @Test
        fun `removeNewFiles - should refuse files that exist in HEAD`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource(
                statusEntries = listOf(testEntry(path = "existing.txt", index = 'A', workTree = '.'))
            )
            dataSource.pathsInRevision["HEAD"] = setOf("existing.txt")
            val deleteCalls = mutableListOf<List<String>>()
            var workingTreeChanges = 0
            val model = viewModel(
                dataSource = dataSource,
                pendingFileMessages = messages,
                deleteNewFiles = { paths ->
                    deleteCalls += paths
                    emptyMap()
                },
                onWorkingTreeChanged = { workingTreeChanges++ }
            )
            model.refresh()
            val loadsBefore = dataSource.statusLoads

            // WHEN
            model.removeNewFiles(paths = listOf("existing.txt"))

            // THEN
            assertSoftly(model.state.value) {
                dataSource.pathsInRevisionCalls shouldContainExactly listOf("HEAD" to listOf("existing.txt"))
                dataSource.unstageCalls.shouldBeEmpty()
                deleteCalls.shouldBeEmpty()
                infoMessage shouldBe "refused=1"
                errorMessage.shouldBeNull()
                stagingInProgress shouldBe false
                workingTreeChanges shouldBe 1
                dataSource.statusLoads shouldBe loadsBefore + 2
            }
        }

        @Test
        fun `removeNewFiles - should refuse files that exist on the upstream branch`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource(
                statusEntries = listOf(testEntry(path = "remote.txt", index = 'A', workTree = '.')),
                branchInfo = testBranchInfo(upstream = "origin/main")
            )
            dataSource.pathsInRevision["refs/remotes/origin/main"] = setOf("remote.txt")
            val deleteCalls = mutableListOf<List<String>>()
            val model = viewModel(
                dataSource = dataSource,
                pendingFileMessages = messages,
                deleteNewFiles = { paths ->
                    deleteCalls += paths
                    emptyMap()
                }
            )
            model.refresh()

            // WHEN
            model.removeNewFiles(paths = listOf("remote.txt"))

            // THEN
            assertSoftly(model.state.value) {
                dataSource.pathsInRevisionCalls shouldContainExactly listOf(
                    "HEAD" to listOf("remote.txt"),
                    "refs/remotes/origin/main" to listOf("remote.txt")
                )
                dataSource.unstageCalls.shouldBeEmpty()
                deleteCalls.shouldBeEmpty()
                infoMessage shouldBe "refused=1"
                errorMessage.shouldBeNull()
                stagingInProgress shouldBe false
            }
        }

        @Test
        fun `removeNewFiles - should delete nothing when the safety check fails`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource(
                statusEntries = listOf(testEntry(path = "added.txt", index = 'A', workTree = '.'))
            )
            dataSource.pathsInRevisionFailure = GitViewResult.Failure(message = "ls-tree failed")
            val deleteCalls = mutableListOf<List<String>>()
            var workingTreeChanges = 0
            val model = viewModel(
                dataSource = dataSource,
                pendingFileMessages = messages,
                deleteNewFiles = { paths ->
                    deleteCalls += paths
                    emptyMap()
                },
                onWorkingTreeChanged = { workingTreeChanges++ }
            )
            model.refresh()
            val loadsBefore = dataSource.statusLoads

            // WHEN
            model.removeNewFiles(paths = listOf("added.txt"))

            // THEN
            assertSoftly(model.state.value) {
                dataSource.pathsInRevisionCalls shouldContainExactly listOf("HEAD" to listOf("added.txt"))
                dataSource.unstageCalls.shouldBeEmpty()
                deleteCalls.shouldBeEmpty()
                errorMessage shouldBe "ls-tree failed"
                infoMessage.shouldBeNull()
                stagingInProgress shouldBe false
                workingTreeChanges shouldBe 1
                dataSource.statusLoads shouldBe loadsBefore + 2
            }
        }

        @Test
        fun `removeNewFiles - should recheck HEAD when the cached state says the repository is initial`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource(
                statusEntries = listOf(testEntry(path = "added.txt", index = 'A', workTree = '.')),
                branchInfo = testBranchInfo(headHash = null, initial = true)
            )
            val deleteCalls = mutableListOf<List<String>>()
            val model = viewModel(
                dataSource = dataSource,
                pendingFileMessages = messages,
                deleteNewFiles = { paths ->
                    deleteCalls += paths
                    emptyMap()
                }
            )
            model.refresh()
            dataSource.branchInfo = testBranchInfo(initial = false)
            dataSource.pathsInRevision["HEAD"] = setOf("added.txt")

            // WHEN
            model.removeNewFiles(paths = listOf("added.txt"))

            // THEN
            assertSoftly(model.state.value) {
                dataSource.pathsInRevisionCalls shouldContainExactly listOf("HEAD" to listOf("added.txt"))
                dataSource.unstageCalls.shouldBeEmpty()
                deleteCalls.shouldBeEmpty()
                infoMessage shouldBe "refused=1"
                stagingInProgress shouldBe false
            }
        }

        @Test
        fun `removeNewFiles - should fail closed when fresh refs do not match the status branch`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource(
                statusEntries = listOf(testEntry(path = "added.txt", index = 'A', workTree = '.')),
                branchInfo = testBranchInfo(upstream = "origin/main")
            )
            dataSource.refs = listOf(localHeadRef(upstream = "origin/main", upstreamBranch = "main"))
            val deleteCalls = mutableListOf<List<String>>()
            val model = viewModel(
                dataSource = dataSource,
                pendingFileMessages = messages,
                deleteNewFiles = { paths ->
                    deleteCalls += paths
                    emptyMap()
                }
            )
            model.refresh()
            dataSource.refs = listOf(localHeadRef(upstream = "origin/other", upstreamBranch = "other"))

            // WHEN
            model.removeNewFiles(paths = listOf("added.txt"))

            // THEN
            assertSoftly(model.state.value) {
                dataSource.unstageCalls.shouldBeEmpty()
                deleteCalls.shouldBeEmpty()
                errorMessage shouldBe "Could not verify the upstream branch"
                stagingInProgress shouldBe false
            }
        }

        @Test
        fun `removeNewFiles - should skip the HEAD check in an initial repository`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource(
                statusEntries = listOf(testEntry(path = "added.txt", index = 'A', workTree = '.')),
                branchInfo = testBranchInfo(headHash = null, initial = true)
            )
            val deleteCalls = mutableListOf<List<String>>()
            val model = viewModel(
                dataSource = dataSource,
                pendingFileMessages = messages,
                deleteNewFiles = { paths ->
                    deleteCalls += paths
                    emptyMap()
                }
            )
            model.refresh()

            // WHEN
            model.removeNewFiles(paths = listOf("added.txt"))

            // THEN
            assertSoftly(model.state.value) {
                dataSource.pathsInRevisionCalls.shouldBeEmpty()
                dataSource.unstageCalls shouldContainExactly listOf(listOf("added.txt") to true)
                deleteCalls shouldContainExactly listOf(listOf("added.txt"))
                infoMessage shouldBe "removed=1"
                errorMessage.shouldBeNull()
                stagingInProgress shouldBe false
            }
        }

        @Test
        fun `removeNewFiles - should not delete when unstaging fails`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource(
                statusEntries = listOf(testEntry(path = "added.txt", index = 'A', workTree = '.'))
            )
            dataSource.stageResult = GitViewResult.Failure(message = "unstage failed")
            val deleteCalls = mutableListOf<List<String>>()
            val model = viewModel(
                dataSource = dataSource,
                pendingFileMessages = messages,
                deleteNewFiles = { paths ->
                    deleteCalls += paths
                    emptyMap()
                }
            )
            model.refresh()

            // WHEN
            model.removeNewFiles(paths = listOf("added.txt"))

            // THEN
            assertSoftly(model.state.value) {
                dataSource.unstageCalls shouldContainExactly listOf(listOf("added.txt") to false)
                deleteCalls.shouldBeEmpty()
                errorMessage shouldBe "unstage failed"
                infoMessage.shouldBeNull()
                stagingInProgress shouldBe false
            }
        }

        @Test
        fun `removeNewFiles - should report files the deleter could not delete`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource(
                statusEntries = listOf(
                    testEntry(path = "a.txt", index = 'A', workTree = '.'),
                    testEntry(path = "b.txt", index = 'A', workTree = '.')
                )
            )
            val deleteCalls = mutableListOf<List<String>>()
            val model = viewModel(
                dataSource = dataSource,
                pendingFileMessages = messages,
                deleteNewFiles = { paths ->
                    deleteCalls += paths
                    mapOf("b.txt" to "permission denied")
                }
            )
            model.refresh()

            // WHEN
            model.removeNewFiles(paths = listOf("a.txt", "b.txt"))

            // THEN
            assertSoftly(model.state.value) {
                deleteCalls shouldContainExactly listOf(listOf("a.txt", "b.txt"))
                errorMessage shouldBe "removed=1 remove-failed=b.txt:permission denied"
                infoMessage.shouldBeNull()
                stagingInProgress shouldBe false
            }
        }

        @Test
        fun `removeNewFiles - should ignore modified, renamed and conflicted paths`() {
            // GIVEN
            val entries = listOf(
                testEntry(path = "modified.txt", index = 'M', workTree = '.'),
                testEntry(path = "renamed-new.txt", index = 'R', workTree = '.').copy(originalPath = "renamed-old.txt"),
                testEntry(path = "conflicted.txt", index = 'A', workTree = '.', conflicted = true)
            )
            val dataSource = FakeGitViewDataSource(statusEntries = entries)
            val deleteCalls = mutableListOf<List<String>>()
            val model = viewModel(
                dataSource = dataSource,
                deleteNewFiles = { paths ->
                    deleteCalls += paths
                    emptyMap()
                }
            )
            model.refresh()
            val loadsBefore = dataSource.statusLoads

            // WHEN
            model.removeNewFiles(paths = entries.map { entry -> entry.path })

            // THEN
            assertSoftly {
                dataSource.pathsInRevisionCalls.shouldBeEmpty()
                dataSource.unstageCalls.shouldBeEmpty()
                deleteCalls.shouldBeEmpty()
                dataSource.statusLoads shouldBe loadsBefore
                model.state.value.infoMessage.shouldBeNull()
                model.state.value.stagingInProgress shouldBe false
            }
        }
    }

    @Nested
    inner class RefreshRequests {
        @Test
        fun `requestRefresh - should collapse several requests into one load`() {
            // GIVEN
            val gate = CompletableDeferred<Unit>()
            val dataSource = FakeGitViewDataSource()
            val model = viewModel(dataSource = dataSource, debounceDelay = { gate.await() })

            // WHEN
            repeat(5) { index -> model.requestRefresh(reason = "event $index") }
            gate.complete(Unit)

            // THEN
            dataSource.statusLoads shouldBe 1
        }

        @Test
        fun `requestRefresh - should only mark the state stale while the tab is hidden`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            val model = viewModel(dataSource = dataSource)
            model.setTabSelected(selected = false)

            // WHEN
            model.requestRefresh(reason = "repository changed")

            // THEN
            assertSoftly {
                dataSource.statusLoads shouldBe 0
                model.state.value.isStale shouldBe true
            }
        }

        @Test
        fun `setTabSelected - should refresh a stale view when the tab is selected again`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            val model = viewModel(dataSource = dataSource)
            model.setTabSelected(selected = false)
            model.requestRefresh(reason = "repository changed")

            // WHEN
            model.setTabSelected(selected = true)

            // THEN
            assertSoftly {
                dataSource.statusLoads shouldBe 1
                model.state.value.isStale shouldBe false
            }
        }
    }

    @Nested
    inner class WorktreeNodes {
        @Test
        fun `toggleWorktreeNode - should collapse a node and expand it again`() {
            // GIVEN
            val model = viewModel(dataSource = FakeGitViewDataSource())

            // WHEN
            model.toggleWorktreeNode(path = "/nonexistent/wt")
            val collapsed = model.state.value.collapsedWorktreePaths
            model.toggleWorktreeNode(path = "/nonexistent/wt")

            // THEN
            assertSoftly {
                collapsed shouldBe setOf("/nonexistent/wt")
                model.state.value.collapsedWorktreePaths.shouldBeEmpty()
            }
        }

        @Test
        fun `refresh - should forget a collapsed node whose worktree is gone`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource(
                worktrees = listOf(worktree(path = "/nonexistent/repo", branch = "main"), worktree(path = "/nonexistent/wt", branch = "feature"))
            )
            val model = viewModel(dataSource = dataSource)
            model.refresh()
            model.toggleWorktreeNode(path = "/nonexistent/wt")
            model.toggleWorktreeNode(path = "/nonexistent/repo")
            dataSource.worktrees = listOf(worktree(path = "/nonexistent/repo", branch = "main"))

            // WHEN
            model.refresh()

            // THEN
            model.state.value.collapsedWorktreePaths shouldBe setOf("/nonexistent/repo")
        }

        @Test
        fun `refresh - should keep the collapsed nodes while no worktree is listed`() {
            // GIVEN
            val model = viewModel(dataSource = FakeGitViewDataSource())
            model.refresh()
            model.toggleWorktreeNode(path = "/nonexistent/repo")

            // WHEN
            model.refresh()

            // THEN
            model.state.value.collapsedWorktreePaths shouldBe setOf("/nonexistent/repo")
        }
    }

    @Nested
    inner class Prune {
        @Test
        fun `pruneMissingWorktrees - should prune once and refresh after success`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            val model = viewModel(dataSource = dataSource)

            // WHEN
            model.pruneMissingWorktrees()

            // THEN
            assertSoftly {
                dataSource.pruneCalls shouldBe 1
                dataSource.statusLoads shouldBe 1
                model.state.value.pruneInProgress shouldBe false
            }
        }

        @Test
        fun `pruneMissingWorktrees - should ignore a second click while a prune runs`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            val pending = mutableListOf<() -> Unit>()
            val model = GitViewViewModel(
                repository = repository,
                dataSource = dataSource,
                coroutineScope = CoroutineScope(Dispatchers.Unconfined),
                runOnEdt = { block -> pending += block },
                operationState = { GitOperationState.NONE },
                jumpTargetNotLoadedMessage = { "not loaded" }
            )

            // WHEN
            model.pruneMissingWorktrees()
            model.pruneMissingWorktrees()

            // THEN
            dataSource.pruneCalls shouldBe 1
        }

        @Test
        fun `pruneMissingWorktrees - should show the error when git fails`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            dataSource.pruneResult = GitViewResult.Failure(message = "fatal: prune")
            val model = viewModel(dataSource = dataSource)

            // WHEN
            model.pruneMissingWorktrees()

            // THEN
            assertSoftly(model.state.value) {
                errorMessage shouldBe "fatal: prune"
                pruneInProgress shouldBe false
            }
        }
    }

    @Nested
    inner class TagDeletion {
        private fun tagModel(dataSource: FakeGitViewDataSource): GitViewViewModel {
            return GitViewViewModel(
                repository = repository,
                dataSource = dataSource,
                coroutineScope = CoroutineScope(Dispatchers.Unconfined),
                runOnEdt = { block -> block() },
                operationState = { GitOperationState.NONE },
                jumpTargetNotLoadedMessage = { "not loaded" },
                runInBackground = { _, block -> block() }
            )
        }

        @Test
        fun `deleteTag - should delete the local tag and then the remote tag`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            val model = tagModel(dataSource = dataSource)

            // WHEN
            model.deleteTag(request = TagDeletionRequest(name = "v1", remote = "origin"))

            // THEN
            assertSoftly(model.state.value) {
                dataSource.deleteLocalTagCalls shouldContainExactly listOf("v1")
                dataSource.deleteRemoteTagCalls shouldContainExactly listOf("origin" to "v1")
                infoMessage shouldBe "deleted v1 and origin"
                errorMessage.shouldBeNull()
                tagDeletionInProgress shouldBe false
            }
        }

        @Test
        fun `deleteTag - should only delete locally when there is no remote`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            val model = tagModel(dataSource = dataSource)

            // WHEN
            model.deleteTag(request = TagDeletionRequest(name = "v1", remote = null))

            // THEN
            assertSoftly(model.state.value) {
                dataSource.deleteRemoteTagCalls.shouldBeEmpty()
                infoMessage shouldBe "deleted v1"
            }
        }

        @Test
        fun `deleteTag - should not touch the remote when the local delete fails`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            dataSource.deleteLocalTagResult = GitViewResult.Failure(message = "error: tag 'v1' not found")
            val model = tagModel(dataSource = dataSource)

            // WHEN
            model.deleteTag(request = TagDeletionRequest(name = "v1", remote = "origin"))

            // THEN
            assertSoftly(model.state.value) {
                dataSource.deleteRemoteTagCalls.shouldBeEmpty()
                errorMessage shouldBe "error: tag 'v1' not found"
                tagDeletionInProgress shouldBe false
            }
        }

        @Test
        fun `deleteTag - should report a remote failure after the local delete`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            dataSource.deleteRemoteTagResult = GitViewResult.Failure(message = "denied")
            val model = tagModel(dataSource = dataSource)

            // WHEN
            model.deleteTag(request = TagDeletionRequest(name = "v1", remote = "origin"))

            // THEN
            assertSoftly(model.state.value) {
                errorMessage shouldBe "deleted v1, but deleting it on the remote failed: denied"
                tagDeletionInProgress shouldBe false
            }
        }
    }

    @Nested
    inner class BranchDeletion {
        private fun deletionModel(
            dataSource: FakeGitViewDataSource,
            runInBackground: suspend (String, suspend () -> Unit) -> Unit = { _, block -> block() }
        ): GitViewViewModel {
            return GitViewViewModel(
                repository = repository,
                dataSource = dataSource,
                coroutineScope = CoroutineScope(Dispatchers.Unconfined),
                runOnEdt = { block -> block() },
                operationState = { GitOperationState.NONE },
                jumpTargetNotLoadedMessage = { "not loaded" },
                runInBackground = runInBackground
            )
        }

        private fun request(force: Boolean = false, remote: RemoteBranchTarget? = null, prune: Boolean = false): BranchDeletionRequest {
            return BranchDeletionRequest(branchName = "feature-x", force = force, remoteBranch = remote, pruneWorktreesFirst = prune)
        }

        private fun localRef(name: String): GitRefEntry {
            return GitRefEntry(
                kind = GitRefKind.LOCAL,
                fullName = "refs/heads/$name",
                shortName = name,
                remote = null,
                targetHash = "c0",
                isHead = false,
                upstream = null,
                ahead = 0,
                behind = 0,
                upstreamGone = false
            )
        }

        @Test
        fun `deleteBranch - should delete the local branch, show the info and refresh`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource(refs = listOf(localRef(name = "feature-x"), localRef(name = "main")))
            val model = deletionModel(dataSource = dataSource)
            model.refresh()
            dataSource.refs = listOf(localRef(name = "main"))

            // WHEN
            model.deleteBranch(request = request())

            // THEN
            assertSoftly(model.state.value) {
                dataSource.deleteLocalBranchCalls shouldContainExactly listOf("feature-x" to false)
                dataSource.deleteRemoteBranchCalls.shouldBeEmpty()
                infoMessage shouldBe "deleted feature-x"
                errorMessage.shouldBeNull()
                branchDeletionInProgress shouldBe false
                refs.map { ref -> ref.shortName } shouldContainExactly listOf("main")
            }
        }

        @Test
        fun `deleteBranch - should force delete when asked`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            val model = deletionModel(dataSource = dataSource)

            // WHEN
            model.deleteBranch(request = request(force = true))

            // THEN
            dataSource.deleteLocalBranchCalls shouldContainExactly listOf("feature-x" to true)
        }

        @Test
        fun `deleteBranch - should delete the remote branch after the local one`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            val model = deletionModel(dataSource = dataSource)

            // WHEN
            model.deleteBranch(request = request(remote = RemoteBranchTarget(remote = "origin", branch = "feature-x")))

            // THEN
            assertSoftly(model.state.value) {
                dataSource.deleteRemoteBranchCalls shouldContainExactly listOf("origin" to "feature-x")
                infoMessage shouldBe "deleted feature-x and origin/feature-x"
                errorMessage.shouldBeNull()
            }
        }

        @Test
        fun `deleteBranch - should not delete the remote branch when the local delete fails`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            dataSource.deleteLocalBranchResult = GitViewResult.Failure(message = "error: the branch 'feature-x' is not fully merged")
            val model = deletionModel(dataSource = dataSource)

            // WHEN
            model.deleteBranch(request = request(remote = RemoteBranchTarget(remote = "origin", branch = "feature-x")))

            // THEN
            assertSoftly(model.state.value) {
                dataSource.deleteRemoteBranchCalls.shouldBeEmpty()
                errorMessage shouldBe "error: the branch 'feature-x' is not fully merged"
                infoMessage.shouldBeNull()
                branchDeletionInProgress shouldBe false
            }
        }

        @Test
        fun `deleteBranch - should show the local info and the remote error when only the remote delete fails`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            dataSource.deleteRemoteBranchResult = GitViewResult.Failure(message = "remote: error: protected branch")
            val model = deletionModel(dataSource = dataSource)

            // WHEN
            model.deleteBranch(request = request(remote = RemoteBranchTarget(remote = "origin", branch = "feature-x")))

            // THEN
            assertSoftly(model.state.value) {
                infoMessage shouldBe "deleted feature-x"
                errorMessage shouldBe "remote: error: protected branch"
                branchDeletionInProgress shouldBe false
            }
        }

        @Test
        fun `deleteBranch - should prune missing worktrees first when asked`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            val model = deletionModel(dataSource = dataSource)

            // WHEN
            model.deleteBranch(request = request(prune = true))
            model.deleteBranch(request = request(prune = false))

            // THEN
            assertSoftly {
                dataSource.pruneCalls shouldBe 1
                dataSource.deleteLocalBranchCalls shouldHaveSize 2
            }
        }

        @Test
        fun `deleteBranch - should not delete the branch when pruning fails`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            dataSource.pruneResult = GitViewResult.Failure(message = "fatal: prune")
            val model = deletionModel(dataSource = dataSource)

            // WHEN
            model.deleteBranch(request = request(prune = true))

            // THEN
            assertSoftly(model.state.value) {
                dataSource.deleteLocalBranchCalls.shouldBeEmpty()
                errorMessage shouldBe "fatal: prune"
                branchDeletionInProgress shouldBe false
            }
        }

        @Test
        fun `deleteBranch - should run the deletion through the background runner with the progress title`() {
            // GIVEN
            val titles = mutableListOf<String>()
            val dataSource = FakeGitViewDataSource()
            val model = deletionModel(
                dataSource = dataSource,
                runInBackground = { title, block ->
                    titles += title
                    block()
                }
            )

            // WHEN
            model.deleteBranch(request = request())

            // THEN
            titles shouldContainExactly listOf("deleting feature-x")
        }

        @Test
        fun `deleteBranch - should ignore a second request while one runs`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            val gate = CompletableDeferred<Unit>()
            dataSource.deleteLocalBranchGate = gate
            val model = deletionModel(dataSource = dataSource)

            // WHEN
            model.deleteBranch(request = request())
            model.deleteBranch(request = request())
            val runningWhileHeld = model.state.value.branchDeletionInProgress
            gate.complete(Unit)

            // THEN
            assertSoftly {
                runningWhileHeld shouldBe true
                dataSource.deleteLocalBranchCalls shouldHaveSize 1
                model.state.value.branchDeletionInProgress shouldBe false
            }
        }

        @Test
        fun `deleteBranch - should reset the progress flag and show the cancelled info when cancelled before anything ran`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            val model = deletionModel(dataSource = dataSource, runInBackground = { _, _ -> throw CancellationException("cancelled") })

            // WHEN
            model.deleteBranch(request = request())

            // THEN
            assertSoftly(model.state.value) {
                dataSource.deleteLocalBranchCalls.shouldBeEmpty()
                branchDeletionInProgress shouldBe false
                infoMessage shouldBe "cancelled"
            }
        }

        @Test
        fun `deleteBranch - should report the local deletion when cancelled before the remote delete`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            dataSource.onDeleteRemoteBranch = { throw CancellationException("cancelled") }
            val model = deletionModel(dataSource = dataSource)

            // WHEN
            model.deleteBranch(request = request(remote = RemoteBranchTarget(remote = "origin", branch = "feature-x")))

            // THEN
            assertSoftly(model.state.value) {
                dataSource.deleteLocalBranchCalls shouldContainExactly listOf("feature-x" to false)
                dataSource.deleteRemoteBranchCalls.shouldBeEmpty()
                infoMessage shouldBe "deleted feature-x, remote cancelled"
                branchDeletionInProgress shouldBe false
            }
        }
    }

    @Nested
    inner class BranchCheckout {
        private fun checkoutModel(
            dataSource: FakeGitViewDataSource,
            runInBackground: suspend (String, suspend () -> Unit) -> Unit = { _, block -> block() },
            onWorkingTreeChanged: () -> Unit = {},
            confirmCheckout: suspend (String, CheckoutWarningKind) -> Boolean = { _, _ -> true }
        ): GitViewViewModel {
            return GitViewViewModel(
                repository = repository,
                dataSource = dataSource,
                coroutineScope = CoroutineScope(Dispatchers.Unconfined),
                runOnEdt = { block -> block() },
                operationState = { GitOperationState.NONE },
                jumpTargetNotLoadedMessage = { "not loaded" },
                onWorkingTreeChanged = onWorkingTreeChanged,
                runInBackground = runInBackground,
                confirmCheckout = confirmCheckout
            )
        }

        @Test
        fun `checkoutBranch - should check out a clean branch, refresh the working tree and show the info`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            var workingTreeRefreshes = 0
            val model = checkoutModel(dataSource = dataSource, onWorkingTreeChanged = { workingTreeRefreshes++ })

            // WHEN
            model.checkoutBranch(branchName = "feature-x")

            // THEN
            assertSoftly(model.state.value) {
                dataSource.checkoutBranchCalls shouldContainExactly listOf("feature-x")
                workingTreeRefreshes shouldBe 1
                infoMessage shouldBe "switched to feature-x"
                errorMessage.shouldBeNull()
                branchCheckoutInProgress shouldBe false
            }
        }

        @Test
        fun `checkoutBranch - should show the error when git fails`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            dataSource.checkoutBranchResult = GitViewResult.Failure(message = "fatal: local changes would be overwritten")
            var workingTreeRefreshes = 0
            val model = checkoutModel(dataSource = dataSource, onWorkingTreeChanged = { workingTreeRefreshes++ })

            // WHEN
            model.checkoutBranch(branchName = "feature-x")

            // THEN
            assertSoftly(model.state.value) {
                errorMessage shouldBe "fatal: local changes would be overwritten"
                infoMessage.shouldBeNull()
                workingTreeRefreshes shouldBe 0
                branchCheckoutInProgress shouldBe false
            }
        }

        @Test
        fun `checkoutBranch - should run through the background runner with the progress title`() {
            // GIVEN
            val titles = mutableListOf<String>()
            val dataSource = FakeGitViewDataSource()
            val model = checkoutModel(
                dataSource = dataSource,
                runInBackground = { title, block ->
                    titles += title
                    block()
                }
            )

            // WHEN
            model.checkoutBranch(branchName = "feature-x")

            // THEN
            titles shouldContainExactly listOf("checking out feature-x")
        }

        @Test
        fun `checkoutBranch - should ignore a second request while one runs`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            val gate = CompletableDeferred<Unit>()
            dataSource.checkoutBranchGate = gate
            val model = checkoutModel(dataSource = dataSource)

            // WHEN
            model.checkoutBranch(branchName = "feature-x")
            model.checkoutBranch(branchName = "other")
            val runningWhileHeld = model.state.value.branchCheckoutInProgress
            gate.complete(Unit)

            // THEN
            assertSoftly {
                runningWhileHeld shouldBe true
                dataSource.checkoutBranchCalls shouldContainExactly listOf("feature-x")
                model.state.value.branchCheckoutInProgress shouldBe false
            }
        }

        @Test
        fun `checkoutBranch - should ask before switching with untracked changes and do nothing when declined`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource(
                statusEntries = listOf(testEntry("untracked.txt", untracked = true))
            )
            val warnings = mutableListOf<Pair<String, CheckoutWarningKind>>()
            var workingTreeRefreshes = 0
            val model = checkoutModel(
                dataSource = dataSource,
                onWorkingTreeChanged = { workingTreeRefreshes++ },
                confirmCheckout = { branchName, warningKind ->
                    warnings += branchName to warningKind
                    false
                }
            )

            // WHEN
            model.checkoutBranch(branchName = "feature-x")

            // THEN
            assertSoftly {
                warnings shouldContainExactly listOf("feature-x" to CheckoutWarningKind.UNCOMMITTED_CHANGES)
                dataSource.checkoutBranchCalls.shouldBeEmpty()
                workingTreeRefreshes shouldBe 0
                model.state.value.branchCheckoutInProgress shouldBe false
                model.state.value.infoMessage.shouldBeNull()
                model.state.value.errorMessage.shouldBeNull()
            }
        }

        @Test
        fun `checkoutBranch - should check out after the uncommitted-work confirmation is accepted`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource(statusEntries = listOf(testEntry("a.txt")))
            var confirmations = 0
            val model = checkoutModel(
                dataSource = dataSource,
                confirmCheckout = { _, _ ->
                    confirmations++
                    true
                }
            )

            // WHEN
            model.checkoutBranch(branchName = "feature-x")

            // THEN
            assertSoftly {
                confirmations shouldBe 1
                dataSource.checkoutBranchCalls shouldContainExactly listOf("feature-x")
                model.state.value.infoMessage shouldBe "switched to feature-x"
            }
        }

        @Test
        fun `checkoutBranch - should not ask when the fresh status is clean`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            var confirmations = 0
            val model = checkoutModel(
                dataSource = dataSource,
                confirmCheckout = { _, _ ->
                    confirmations++
                    false
                }
            )

            // WHEN
            model.checkoutBranch(branchName = "feature-x")

            // THEN
            assertSoftly {
                confirmations shouldBe 0
                dataSource.checkoutBranchCalls shouldContainExactly listOf("feature-x")
            }
        }

        @Test
        fun `checkoutBranch - should use the last dirty status when the fresh status read fails`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource(statusEntries = listOf(testEntry("a.txt")))
            val warnings = mutableListOf<CheckoutWarningKind>()
            val model = checkoutModel(
                dataSource = dataSource,
                confirmCheckout = { _, warningKind ->
                    warnings += warningKind
                    false
                }
            )
            model.refresh()
            dataSource.statusResult = GitViewResult.Failure(message = "status unavailable")

            // WHEN
            model.checkoutBranch(branchName = "feature-x")

            // THEN
            assertSoftly {
                warnings shouldContainExactly listOf(CheckoutWarningKind.UNCOMMITTED_CHANGES)
                dataSource.checkoutBranchCalls.shouldBeEmpty()
            }
        }

        @Test
        fun `checkoutBranch - should require confirmation when status is unavailable and the last status was clean`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            dataSource.statusResult = GitViewResult.Failure(message = "status unavailable")
            val warnings = mutableListOf<CheckoutWarningKind>()
            val model = checkoutModel(
                dataSource = dataSource,
                confirmCheckout = { _, warningKind ->
                    warnings += warningKind
                    false
                }
            )

            // WHEN
            model.checkoutBranch(branchName = "feature-x")

            // THEN
            assertSoftly {
                warnings shouldContainExactly listOf(CheckoutWarningKind.STATUS_UNAVAILABLE)
                dataSource.checkoutBranchCalls.shouldBeEmpty()
                model.state.value.branchCheckoutInProgress shouldBe false
            }
        }

        @Test
        fun `checkoutBranch - should reset the progress flag and show the cancelled info when cancelled`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            val model = checkoutModel(
                dataSource = dataSource,
                runInBackground = { _, _ -> throw CancellationException("cancelled") }
            )

            // WHEN
            model.checkoutBranch(branchName = "feature-x")

            // THEN
            assertSoftly(model.state.value) {
                dataSource.checkoutBranchCalls.shouldBeEmpty()
                infoMessage shouldBe "branch checkout cancelled"
                branchCheckoutInProgress shouldBe false
            }
        }
    }

    @Nested
    inner class BranchCreation {
        private fun creationModel(
            dataSource: FakeGitViewDataSource,
            runInBackground: suspend (String, suspend () -> Unit) -> Unit = { _, block -> block() },
            onWorkingTreeChanged: () -> Unit = {}
        ): GitViewViewModel {
            return GitViewViewModel(
                repository = repository,
                dataSource = dataSource,
                coroutineScope = CoroutineScope(Dispatchers.Unconfined),
                runOnEdt = { block -> block() },
                operationState = { GitOperationState.NONE },
                jumpTargetNotLoadedMessage = { "not loaded" },
                onWorkingTreeChanged = onWorkingTreeChanged,
                runInBackground = runInBackground
            )
        }

        private fun request(checkout: Boolean = true): BranchCreationRequest {
            return BranchCreationRequest(name = "feature-x", startPoint = "refs/heads/main", checkout = checkout)
        }

        @Test
        fun `createBranch - should create and check out the branch, refresh the working tree and show the info`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            var workingTreeRefreshes = 0
            val model = creationModel(dataSource = dataSource, onWorkingTreeChanged = { workingTreeRefreshes++ })

            // WHEN
            model.createBranch(request = request(checkout = true))

            // THEN
            assertSoftly(model.state.value) {
                dataSource.createBranchCalls shouldContainExactly listOf(
                    CreateBranchCall(name = "feature-x", startPoint = "refs/heads/main", checkout = true)
                )
                workingTreeRefreshes shouldBe 1
                infoMessage shouldBe "created and checked out feature-x"
                errorMessage.shouldBeNull()
                branchCreationInProgress shouldBe false
            }
        }

        @Test
        fun `createBranch - should not refresh the working tree when checkout was not requested`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            var workingTreeRefreshes = 0
            val model = creationModel(dataSource = dataSource, onWorkingTreeChanged = { workingTreeRefreshes++ })

            // WHEN
            model.createBranch(request = request(checkout = false))

            // THEN
            assertSoftly(model.state.value) {
                dataSource.createBranchCalls shouldContainExactly listOf(
                    CreateBranchCall(name = "feature-x", startPoint = "refs/heads/main", checkout = false)
                )
                workingTreeRefreshes shouldBe 0
                infoMessage shouldBe "created feature-x"
                branchCreationInProgress shouldBe false
            }
        }

        @Test
        fun `createBranch - should show the error when git fails`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            dataSource.createBranchResult = GitViewResult.Failure(message = "fatal: a branch named 'feature-x' already exists")
            val model = creationModel(dataSource = dataSource)

            // WHEN
            model.createBranch(request = request())

            // THEN
            assertSoftly(model.state.value) {
                errorMessage shouldBe "fatal: a branch named 'feature-x' already exists"
                infoMessage.shouldBeNull()
                branchCreationInProgress shouldBe false
            }
        }

        @Test
        fun `createBranch - should run the creation through the background runner with the progress title`() {
            // GIVEN
            val titles = mutableListOf<String>()
            val dataSource = FakeGitViewDataSource()
            val model = creationModel(
                dataSource = dataSource,
                runInBackground = { title, block ->
                    titles += title
                    block()
                }
            )

            // WHEN
            model.createBranch(request = request())

            // THEN
            titles shouldContainExactly listOf("creating feature-x")
        }

        @Test
        fun `createBranch - should ignore a second request while one runs`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            val gate = CompletableDeferred<Unit>()
            dataSource.createBranchGate = gate
            val model = creationModel(dataSource = dataSource)

            // WHEN
            model.createBranch(request = request())
            model.createBranch(request = request())
            val runningWhileHeld = model.state.value.branchCreationInProgress
            gate.complete(Unit)

            // THEN
            assertSoftly {
                runningWhileHeld shouldBe true
                dataSource.createBranchCalls shouldHaveSize 1
                model.state.value.branchCreationInProgress shouldBe false
            }
        }

        @Test
        fun `createBranch - should reset the progress flag and show the cancelled info when cancelled`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            val model = creationModel(
                dataSource = dataSource,
                runInBackground = { _, _ -> throw CancellationException("cancelled") }
            )

            // WHEN
            model.createBranch(request = request())

            // THEN
            assertSoftly(model.state.value) {
                dataSource.createBranchCalls.shouldBeEmpty()
                branchCreationInProgress shouldBe false
                infoMessage shouldBe "branch creation cancelled"
            }
        }
    }

    @Nested
    inner class BranchUpstream {
        private fun target(): BranchTrackTarget {
            return BranchTrackTarget(localBranch = "feature-x", remote = "origin", remoteBranch = "feature-x")
        }

        @Test
        fun `setUpstream - should set the upstream, refresh Git4Idea and show the info`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            var git4IdeaRefreshes = 0
            val model = viewModel(
                dataSource = dataSource,
                onRemoteRefsFetched = { git4IdeaRefreshes++ }
            )

            // WHEN
            model.setUpstream(target = target())

            // THEN
            assertSoftly(model.state.value) {
                dataSource.setUpstreamCalls shouldContainExactly listOf(
                    SetUpstreamCall(localBranch = "feature-x", remote = "origin", remoteBranch = "feature-x")
                )
                upstreamSetInProgress shouldBe false
                infoMessage shouldBe "feature-x now tracks origin/feature-x"
                errorMessage.shouldBeNull()
                git4IdeaRefreshes shouldBe 1
            }
        }

        @Test
        fun `setUpstream - should show the error when git fails`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            dataSource.setUpstreamResult = GitViewResult.Failure(message = "fatal: no upstream")
            val model = viewModel(dataSource = dataSource)

            // WHEN
            model.setUpstream(target = target())

            // THEN
            assertSoftly(model.state.value) {
                errorMessage shouldBe "fatal: no upstream"
                infoMessage.shouldBeNull()
                upstreamSetInProgress shouldBe false
            }
        }

        @Test
        fun `setUpstream - should ignore a second request while one runs`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            val gate = CompletableDeferred<Unit>()
            dataSource.setUpstreamGate = gate
            val model = viewModel(dataSource = dataSource)

            // WHEN
            model.setUpstream(target = target())
            model.setUpstream(target = target())
            val runningWhileHeld = model.state.value.upstreamSetInProgress
            gate.complete(Unit)

            // THEN
            assertSoftly {
                runningWhileHeld shouldBe true
                dataSource.setUpstreamCalls shouldHaveSize 1
                model.state.value.upstreamSetInProgress shouldBe false
            }
        }
    }

    @Nested
    inner class BranchRename {
        private fun localRef(name: String = "feature-x", isHead: Boolean = false): GitRefEntry {
            return GitRefEntry(
                kind = GitRefKind.LOCAL,
                fullName = "refs/heads/$name",
                shortName = name,
                remote = null,
                targetHash = "c0",
                isHead = isHead,
                upstream = null,
                ahead = 0,
                behind = 0,
                upstreamGone = false
            )
        }

        private fun remoteRename(): RemoteBranchRename {
            return RemoteBranchRename(remote = "origin", oldBranch = "feature-x", newBranch = "feature-y")
        }

        private fun request(newName: String = "feature-y", remoteRename: RemoteBranchRename? = null, wasHead: Boolean = false): BranchRenameRequest {
            return BranchRenameRequest(
                oldName = "feature-x",
                newName = newName,
                remoteRename = remoteRename,
                wasHead = wasHead
            )
        }

        private fun renameModel(
            dataSource: FakeGitViewDataSource,
            runInBackground: suspend (String, suspend () -> Unit) -> Unit = { _, block -> block() },
            onWorkingTreeChanged: () -> Unit = {},
            pullRequestSource: GitViewPullRequestSource = NoGitViewPullRequests,
            coroutineScope: CoroutineScope = CoroutineScope(Dispatchers.Unconfined)
        ): GitViewViewModel {
            return GitViewViewModel(
                repository = repository,
                dataSource = dataSource,
                coroutineScope = coroutineScope,
                runOnEdt = { block -> block() },
                operationState = { GitOperationState.NONE },
                jumpTargetNotLoadedMessage = { "not loaded" },
                onWorkingTreeChanged = onWorkingTreeChanged,
                runInBackground = runInBackground,
                pullRequestSource = pullRequestSource
            )
        }

        private fun loadedModel(
            dataSource: FakeGitViewDataSource,
            runInBackground: suspend (String, suspend () -> Unit) -> Unit = { _, block -> block() },
            onWorkingTreeChanged: () -> Unit = {},
            pullRequestSource: GitViewPullRequestSource = NoGitViewPullRequests,
            coroutineScope: CoroutineScope = CoroutineScope(Dispatchers.Unconfined)
        ): GitViewViewModel {
            val model = renameModel(
                dataSource = dataSource,
                runInBackground = runInBackground,
                onWorkingTreeChanged = onWorkingTreeChanged,
                pullRequestSource = pullRequestSource,
                coroutineScope = coroutineScope
            )
            model.refresh()
            return model
        }

        private fun remoteDataSource(result: RemoteRenameOutcome): FakeGitViewDataSource {
            val dataSource = FakeGitViewDataSource(refs = listOf(localRef()))
            dataSource.renameRemoteBranchResult = GitViewResult.Success(value = result)
            return dataSource
        }

        private fun originTarget(): RemoteBranchTarget {
            return RemoteBranchTarget(remote = "origin", branch = "feature-x")
        }

        private fun checkModel(source: FakeGitViewPullRequestSource, repository: GitViewRepository = this@GitViewViewModelTest.repository): GitViewViewModel {
            return viewModel(
                dataSource = FakeGitViewDataSource(),
                pullRequestSource = source,
                repository = repository
            )
        }

        private fun pullRequestRefreshModesAfter(outcome: RemoteRenameOutcome): List<PullRequestCacheRefresh> {
            val source = FakeGitViewPullRequestSource()
            val model = loadedModel(dataSource = remoteDataSource(result = outcome), pullRequestSource = source)
            model.toggleSidebarSection(section = SidebarSection.PULL_REQUESTS)
            model.renameBranch(request = request(remoteRename = remoteRename()))
            return source.listCalls.map { call -> call.refresh }
        }

        @Test
        fun `renameBranch - should rename only the local branch, show info and reset progress`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource(refs = listOf(localRef()))
            val model = loadedModel(dataSource = dataSource)

            // WHEN
            model.renameBranch(request = request())

            // THEN
            assertSoftly(model.state.value) {
                dataSource.renameBranchCalls shouldContainExactly listOf(
                    RenameBranchCall(oldName = "feature-x", newName = "feature-y")
                )
                dataSource.renameRemoteBranchCalls.shouldBeEmpty()
                infoMessage shouldBe "renamed feature-x to feature-y"
                errorMessage.shouldBeNull()
                branchRenameInProgress shouldBe false
            }
        }

        @Test
        fun `renameBranch - should refresh the working tree when the renamed branch was HEAD`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource(refs = listOf(localRef(isHead = true)))
            var workingTreeRefreshes = 0
            val model = loadedModel(
                dataSource = dataSource,
                onWorkingTreeChanged = { workingTreeRefreshes++ }
            )

            // WHEN
            model.renameBranch(request = request(wasHead = true))

            // THEN
            workingTreeRefreshes shouldBe 1
        }

        @Test
        fun `renameBranch - should not refresh the working tree when the renamed branch was not HEAD`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource(refs = listOf(localRef()))
            var workingTreeRefreshes = 0
            val model = loadedModel(
                dataSource = dataSource,
                onWorkingTreeChanged = { workingTreeRefreshes++ }
            )

            // WHEN
            model.renameBranch(request = request(wasHead = false))

            // THEN
            workingTreeRefreshes shouldBe 0
        }

        @Test
        fun `renameBranch - should show the local error and not call the remote when the local rename fails`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource(refs = listOf(localRef()))
            dataSource.renameBranchResult = GitViewResult.Failure(message = "fatal: branch rename failed")
            val model = loadedModel(dataSource = dataSource)

            // WHEN
            model.renameBranch(request = request(remoteRename = remoteRename()))

            // THEN
            assertSoftly(model.state.value) {
                dataSource.renameBranchCalls shouldContainExactly listOf(
                    RenameBranchCall(oldName = "feature-x", newName = "feature-y")
                )
                dataSource.renameRemoteBranchCalls.shouldBeEmpty()
                infoMessage.shouldBeNull()
                errorMessage shouldBe "fatal: branch rename failed"
                branchRenameInProgress shouldBe false
            }
        }

        @Test
        fun `renameBranch - should show the remote success info`() {
            // GIVEN
            val dataSource = remoteDataSource(result = RemoteRenameOutcome.Renamed)
            val model = loadedModel(dataSource = dataSource)

            // WHEN
            model.renameBranch(request = request(remoteRename = remoteRename()))

            // THEN
            assertSoftly(model.state.value) {
                dataSource.renameRemoteBranchCalls shouldContainExactly listOf(
                    RenameRemoteBranchCall(
                        remote = "origin",
                        oldBranch = "feature-x",
                        newBranch = "feature-y",
                        localBranch = "feature-y"
                    )
                )
                infoMessage shouldBe "renamed feature-x to feature-y and origin/feature-y"
                errorMessage.shouldBeNull()
                branchRenameInProgress shouldBe false
            }
        }

        @Test
        fun `renameBranch - should keep the local info and show the reason when the remote was not copied`() {
            // GIVEN
            val dataSource = remoteDataSource(result = RemoteRenameOutcome.NotCopied(reason = "remote name exists"))
            val model = loadedModel(dataSource = dataSource)

            // WHEN
            model.renameBranch(request = request(remoteRename = remoteRename()))

            // THEN
            assertSoftly(model.state.value) {
                infoMessage shouldBe "renamed feature-x to feature-y"
                errorMessage shouldBe "renamed the local branch to feature-y, but origin/feature-x was not renamed: remote name exists"
                branchRenameInProgress shouldBe false
            }
        }

        @Test
        fun `renameBranch - should keep the local info and show the reason when the old remote branch was kept`() {
            // GIVEN
            val dataSource = remoteDataSource(result = RemoteRenameOutcome.OldKept(reason = "branch moved"))
            val model = loadedModel(dataSource = dataSource)

            // WHEN
            model.renameBranch(request = request(remoteRename = remoteRename()))

            // THEN
            assertSoftly(model.state.value) {
                infoMessage shouldBe "renamed feature-x to feature-y"
                errorMessage shouldBe "renamed the branch to feature-y and created origin/feature-y, " +
                    "but origin/feature-x was kept: branch moved"
                branchRenameInProgress shouldBe false
            }
        }

        @Test
        fun `renameBranch - should show remote success and the upstream error when the upstream was not set`() {
            // GIVEN
            val dataSource = remoteDataSource(result = RemoteRenameOutcome.UpstreamNotSet(reason = "permission denied"))
            val model = loadedModel(dataSource = dataSource)

            // WHEN
            model.renameBranch(request = request(remoteRename = remoteRename()))

            // THEN
            assertSoftly(model.state.value) {
                infoMessage shouldBe "renamed feature-x to feature-y and origin/feature-y"
                errorMessage shouldBe "renamed the branch to feature-y and on the remote, but it does not track " +
                    "origin/feature-y yet: permission denied"
                branchRenameInProgress shouldBe false
            }
        }

        @Test
        fun `renameBranch - should keep the local info and show a remote data source failure`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource(refs = listOf(localRef()))
            dataSource.renameRemoteBranchResult = GitViewResult.Failure(message = "remote unavailable")
            val model = loadedModel(dataSource = dataSource)

            // WHEN
            model.renameBranch(request = request(remoteRename = remoteRename()))

            // THEN
            assertSoftly(model.state.value) {
                infoMessage shouldBe "renamed feature-x to feature-y"
                errorMessage shouldBe "renamed the local branch to feature-y, but origin/feature-x was not renamed: remote unavailable"
                branchRenameInProgress shouldBe false
            }
        }

        @Test
        fun `renameBranch - should run through the background runner with the progress title`() {
            // GIVEN
            val titles = mutableListOf<String>()
            val dataSource = FakeGitViewDataSource(refs = listOf(localRef()))
            val model = loadedModel(
                dataSource = dataSource,
                runInBackground = { title, block ->
                    titles += title
                    block()
                }
            )

            // WHEN
            model.renameBranch(request = request())

            // THEN
            assertSoftly {
                titles shouldContainExactly listOf("renaming feature-x")
                dataSource.renameBranchCalls shouldHaveSize 1
            }
        }

        @Test
        fun `renameBranch - should ignore a second request while one runs`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource(refs = listOf(localRef()))
            val gate = CompletableDeferred<Unit>()
            dataSource.renameBranchGate = gate
            val model = loadedModel(dataSource = dataSource)

            // WHEN
            model.renameBranch(request = request(newName = "feature-y"))
            model.renameBranch(request = request(newName = "feature-z"))
            val runningWhileHeld = model.state.value.branchRenameInProgress
            gate.complete(Unit)

            // THEN
            assertSoftly {
                runningWhileHeld shouldBe true
                dataSource.renameBranchCalls shouldContainExactly listOf(
                    RenameBranchCall(oldName = "feature-x", newName = "feature-y")
                )
                model.state.value.branchRenameInProgress shouldBe false
            }
        }

        @Test
        fun `renameBranch - should reset progress and show cancelled when cancelled before the local rename`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource(refs = listOf(localRef()))
            val model = loadedModel(
                dataSource = dataSource,
                runInBackground = { _, _ -> throw CancellationException("cancelled") }
            )

            // WHEN
            model.renameBranch(request = request(remoteRename = remoteRename()))

            // THEN
            assertSoftly(model.state.value) {
                dataSource.renameBranchCalls.shouldBeEmpty()
                dataSource.renameRemoteBranchCalls.shouldBeEmpty()
                infoMessage shouldBe "branch rename cancelled"
                errorMessage.shouldBeNull()
                branchRenameInProgress shouldBe false
            }
        }

        @Test
        fun `renameBranch - should report the local rename when cancelled during the remote step`() {
            // GIVEN
            val scope = CoroutineScope(Dispatchers.Unconfined)
            val dataSource = FakeGitViewDataSource(refs = listOf(localRef()))
            dataSource.renameRemoteBranchGate = CompletableDeferred()
            val model = loadedModel(dataSource = dataSource, coroutineScope = scope)

            // WHEN
            model.renameBranch(request = request(remoteRename = remoteRename()))
            val runningWhileHeld = model.state.value.branchRenameInProgress
            scope.cancel()

            // THEN
            assertSoftly {
                runningWhileHeld shouldBe true
                dataSource.renameBranchCalls shouldContainExactly listOf(
                    RenameBranchCall(oldName = "feature-x", newName = "feature-y")
                )
                dataSource.renameRemoteBranchCalls.shouldBeEmpty()
                model.state.value.infoMessage shouldBe "renamed feature-x to feature-y, remote rename cancelled"
                model.state.value.errorMessage.shouldBeNull()
                model.state.value.branchRenameInProgress shouldBe false
            }
        }

        @Test
        fun `renameBranch - should do nothing during a rebase`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource(refs = listOf(localRef()))
            val model = loadedModel(dataSource = dataSource)
            model.state.value = model.state.value.copy(operationState = GitOperationState.REBASING)

            // WHEN
            model.renameBranch(request = request(remoteRename = remoteRename()))

            // THEN
            assertSoftly {
                dataSource.renameBranchCalls.shouldBeEmpty()
                dataSource.renameRemoteBranchCalls.shouldBeEmpty()
                model.state.value.branchRenameInProgress shouldBe false
            }
        }

        @Test
        fun `renameBranch - should do nothing for a branch checked out in a pull request work tree`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource(
                refs = listOf(localRef()),
                worktrees = listOf(worktree(path = "/nonexistent/repo--pr-839", branch = "feature-x"))
            )
            val model = loadedModel(dataSource = dataSource)

            // WHEN
            model.renameBranch(request = request(remoteRename = remoteRename()))

            // THEN
            assertSoftly {
                dataSource.renameBranchCalls.shouldBeEmpty()
                dataSource.renameRemoteBranchCalls.shouldBeEmpty()
                model.state.value.branchRenameInProgress shouldBe false
            }
        }

        @Test
        fun `renamePullRequestCheck - should be NotApplicable for a non-Bitbucket repository and a different remote`() {
            // GIVEN
            val source = FakeGitViewPullRequestSource()
            val nonBitbucket = checkModel(
                source = source,
                repository = repository.copy(workspace = null, repoSlug = null, remoteName = null)
            )
            val bitbucket = checkModel(source = source)

            // WHEN
            val nonBitbucketResult = runBlocking {
                nonBitbucket.renamePullRequestCheck(source = originTarget())
            }
            val otherRemoteResult = runBlocking {
                bitbucket.renamePullRequestCheck(
                    source = RemoteBranchTarget(remote = "upstream", branch = "feature-x")
                )
            }

            // THEN
            assertSoftly {
                nonBitbucketResult shouldBe RenamePullRequestCheck.NotApplicable
                otherRemoteResult shouldBe RenamePullRequestCheck.NotApplicable
                source.sourceBranchListCalls.shouldBeEmpty()
            }
        }

        @Test
        fun `renamePullRequestCheck - should be Unavailable when not configured, the list fails or the lookup throws`() {
            // GIVEN
            val notConfiguredSource = FakeGitViewPullRequestSource()
            notConfiguredSource.sourceBranchListResult = GitViewPullRequestsResult.NotConfigured
            val failedSource = FakeGitViewPullRequestSource()
            failedSource.sourceBranchListResult = GitViewPullRequestsResult.Listed(
                result = PullRequestListResult.Failed()
            )
            val throwingSource = FakeGitViewPullRequestSource()
            throwingSource.sourceBranchListFailure = IllegalStateException("lookup failed")

            // WHEN
            val notConfigured = runBlocking {
                checkModel(source = notConfiguredSource).renamePullRequestCheck(source = originTarget())
            }
            val failed = runBlocking {
                checkModel(source = failedSource).renamePullRequestCheck(source = originTarget())
            }
            val thrown = runBlocking {
                checkModel(source = throwingSource).renamePullRequestCheck(source = originTarget())
            }

            // THEN
            assertSoftly {
                notConfigured shouldBe RenamePullRequestCheck.Unavailable
                failed shouldBe RenamePullRequestCheck.Unavailable
                thrown shouldBe RenamePullRequestCheck.Unavailable
            }
        }

        @Test
        fun `renamePullRequestCheck - should be NoneOpen when the source has no open pull requests`() {
            // GIVEN
            val source = FakeGitViewPullRequestSource()
            source.sourceBranchListResult = GitViewPullRequestsResult.Listed(
                result = PullRequestListResult.Success(pullRequests = emptyList())
            )
            val model = checkModel(source = source)

            // WHEN
            val result = runBlocking {
                model.renamePullRequestCheck(source = originTarget())
            }

            // THEN
            assertSoftly {
                result shouldBe RenamePullRequestCheck.NoneOpen
                source.sourceBranchListCalls shouldContainExactly listOf(
                    FakeGitViewPullRequestSource.SourceBranchListCall(
                        workspace = "acme",
                        repoSlug = "repo",
                        sourceBranch = "feature-x"
                    )
                )
            }
        }

        @Test
        fun `renamePullRequestCheck - should return only matching open pull requests newest first`() {
            // GIVEN
            val older = openSummary(id = 1).copy(
                sourceBranch = "feature-x",
                updatedOn = Instant.parse("2026-01-02T00:00:00Z")
            )
            val newer = openSummary(id = 2).copy(
                sourceBranch = "feature-x",
                updatedOn = Instant.parse("2026-01-04T00:00:00Z")
            )
            val otherBranch = openSummary(id = 3).copy(
                sourceBranch = "other",
                updatedOn = Instant.parse("2026-01-05T00:00:00Z")
            )
            val merged = openSummary(id = 4).copy(
                sourceBranch = "feature-x",
                state = PullRequestState.Merged,
                updatedOn = Instant.parse("2026-01-06T00:00:00Z")
            )
            val source = FakeGitViewPullRequestSource()
            source.sourceBranchListResult = GitViewPullRequestsResult.Listed(
                result = PullRequestListResult.Success(
                    pullRequests = listOf(otherBranch, older, merged, newer)
                )
            )
            val model = checkModel(source = source)

            // WHEN
            val result = runBlocking {
                model.renamePullRequestCheck(source = originTarget())
            }

            // THEN
            val open = result.shouldBeInstanceOf<RenamePullRequestCheck.Open>()
            open.pullRequests.map { pullRequest -> pullRequest.id } shouldContainExactly listOf(2L, 1L)
        }

        @Test
        fun `renameBranch - should force reload a loaded Pull Requests section after remote changes`() {
            // GIVEN
            val expectedRefreshes = listOf(
                PullRequestCacheRefresh.IfStale,
                PullRequestCacheRefresh.Force
            )

            // WHEN
            val renamed = pullRequestRefreshModesAfter(outcome = RemoteRenameOutcome.Renamed)
            val oldKept = pullRequestRefreshModesAfter(outcome = RemoteRenameOutcome.OldKept(reason = "branch moved"))
            val upstreamNotSet = pullRequestRefreshModesAfter(
                outcome = RemoteRenameOutcome.UpstreamNotSet(reason = "permission denied")
            )

            // THEN
            assertSoftly {
                renamed shouldContainExactly expectedRefreshes
                oldKept shouldContainExactly expectedRefreshes
                upstreamNotSet shouldContainExactly expectedRefreshes
            }
        }
    }

    @Nested
    inner class TagCreation {
        private val targetHash = "0123456789abcdef0123456789abcdef01234567"

        private fun tagModel(
            dataSource: FakeGitViewDataSource,
            runInBackground: suspend (String, suspend () -> Unit) -> Unit = { _, block -> block() }
        ): GitViewViewModel {
            return GitViewViewModel(
                repository = repository,
                dataSource = dataSource,
                coroutineScope = CoroutineScope(Dispatchers.Unconfined),
                runOnEdt = { block -> block() },
                operationState = { GitOperationState.NONE },
                jumpTargetNotLoadedMessage = { "not loaded" },
                runInBackground = runInBackground
            )
        }

        private fun request(name: String = "v1.0.0", remote: String? = "origin", pushAllTags: Boolean = false): TagCreationRequest {
            val target = GitTagTarget(
                kind = GitTagTargetKind.LOCAL_BRANCH,
                commitHash = targetHash,
                label = "main",
                shortHash = targetHash.take(GitLogCommit.SHORT_HASH_LENGTH),
                subject = "Release commit"
            )
            return TagCreationRequest(name = name, target = target, remote = remote, pushAllTags = pushAllTags)
        }

        @Test
        fun `createTag - should create a local tag and refresh without pushing`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            val model = tagModel(dataSource = dataSource)

            // WHEN
            model.createTag(request = request())

            // THEN
            assertSoftly(model.state.value) {
                dataSource.createTagCalls shouldContainExactly listOf(CreateTagCall(name = "v1.0.0", commitHash = targetHash))
                dataSource.pushBranchesCalls.shouldBeEmpty()
                dataSource.statusLoads shouldBe 1
                infoMessage shouldBe "created v1.0.0"
                errorMessage.shouldBeNull()
                tagCreationInProgress shouldBe false
                pushInProgress shouldBe false
            }
        }

        @Test
        fun `createTag - should create and push all tags when requested`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            dataSource.pushBranchesResult = GitViewResult.Success(
                GitPushOutcome(refs = emptyList(), trackingFailures = emptyList(), tagsPushed = true)
            )
            val model = tagModel(dataSource = dataSource)

            // WHEN
            model.createTag(request = request(pushAllTags = true))

            // THEN
            assertSoftly(model.state.value) {
                dataSource.createTagCalls shouldContainExactly listOf(CreateTagCall(name = "v1.0.0", commitHash = targetHash))
                dataSource.pushBranchesCalls shouldContainExactly listOf(Triple("origin", emptyList(), true))
                infoMessage shouldBe "created v1.0.0 and pushed all tags to origin"
                errorMessage.shouldBeNull()
                tagCreationInProgress shouldBe false
                pushInProgress shouldBe false
            }
        }

        @Test
        fun `createTag - should not push when local creation fails`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            dataSource.createTagResult = GitViewResult.Failure(message = "fatal: tag 'v1.0.0' already exists")
            val model = tagModel(dataSource = dataSource)

            // WHEN
            model.createTag(request = request(pushAllTags = true))

            // THEN
            assertSoftly(model.state.value) {
                dataSource.pushBranchesCalls.shouldBeEmpty()
                errorMessage shouldBe "fatal: tag 'v1.0.0' already exists"
                infoMessage.shouldBeNull()
                tagCreationInProgress shouldBe false
                pushInProgress shouldBe false
            }
        }

        @Test
        fun `createTag - should preserve the local tag and report a failed tag push`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            dataSource.pushBranchesResult = GitViewResult.Success(
                GitPushOutcome(refs = emptyList(), trackingFailures = emptyList(), tagsPushed = false)
            )
            val model = tagModel(dataSource = dataSource)

            // WHEN
            model.createTag(request = request(pushAllTags = true))

            // THEN
            assertSoftly(model.state.value) {
                dataSource.createTagCalls shouldHaveSize 1
                dataSource.statusLoads shouldBe 1
                errorMessage shouldBe "created v1.0.0, but pushing tags failed: pushing tags failed"
                infoMessage.shouldBeNull()
                tagCreationInProgress shouldBe false
                pushInProgress shouldBe false
            }
        }

        @Test
        fun `createTag - should ignore a second request while one runs`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            val gate = CompletableDeferred<Unit>()
            dataSource.createTagGate = gate
            val model = tagModel(dataSource = dataSource)

            // WHEN
            model.createTag(request = request(name = "v1.0.0"))
            model.createTag(request = request(name = "v2.0.0"))
            val runningWhileHeld = model.state.value.tagCreationInProgress
            gate.complete(Unit)

            // THEN
            assertSoftly {
                runningWhileHeld shouldBe true
                dataSource.createTagCalls shouldContainExactly listOf(CreateTagCall(name = "v1.0.0", commitHash = targetHash))
                model.state.value.tagCreationInProgress shouldBe false
            }
        }

        @Test
        fun `createTag - should ignore a request during a git operation`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            val model = tagModel(dataSource = dataSource)
            model.state.value = model.state.value.copy(operationState = GitOperationState.REBASING)

            // WHEN
            model.createTag(request = request())

            // THEN
            assertSoftly {
                dataSource.createTagCalls.shouldBeEmpty()
                model.state.value.tagCreationInProgress shouldBe false
            }
        }

        @Test
        fun `createTag - should reset progress and show cancellation before local creation`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            val model = tagModel(
                dataSource = dataSource,
                runInBackground = { _, _ -> throw CancellationException("cancelled") }
            )

            // WHEN
            model.createTag(request = request())

            // THEN
            assertSoftly(model.state.value) {
                dataSource.createTagCalls.shouldBeEmpty()
                infoMessage shouldBe "tag creation cancelled"
                tagCreationInProgress shouldBe false
            }
        }

        @Test
        fun `createTag - should preserve the local tag when the tag push is cancelled`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            dataSource.onPushBranches = { throw CancellationException("cancelled") }
            val model = tagModel(dataSource = dataSource)

            // WHEN
            model.createTag(request = request(pushAllTags = true))

            // THEN
            assertSoftly(model.state.value) {
                dataSource.createTagCalls shouldContainExactly listOf(CreateTagCall(name = "v1.0.0", commitHash = targetHash))
                dataSource.pushBranchesCalls.shouldBeEmpty()
                infoMessage shouldBe "created v1.0.0, but pushing tags was cancelled"
                tagCreationInProgress shouldBe false
                pushInProgress shouldBe false
            }
        }

        @Test
        fun `createTag - should block pushing tags while an ordinary push is running`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            val model = tagModel(dataSource = dataSource)
            model.state.value = model.state.value.copy(pushInProgress = true)

            // WHEN
            model.createTag(request = request(pushAllTags = true))

            // THEN
            assertSoftly(model.state.value) {
                dataSource.createTagCalls.shouldBeEmpty()
                errorMessage shouldBe "wait for the current push before pushing tags"
                tagCreationInProgress shouldBe false
                pushInProgress shouldBe true
            }
        }

        @Test
        fun `createTag - should allow a local-only tag while an ordinary push is running`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            val model = tagModel(dataSource = dataSource)
            model.state.value = model.state.value.copy(pushInProgress = true)

            // WHEN
            model.createTag(request = request(pushAllTags = false))

            // THEN
            assertSoftly(model.state.value) {
                dataSource.createTagCalls shouldHaveSize 1
                dataSource.pushBranchesCalls.shouldBeEmpty()
                infoMessage shouldBe "created v1.0.0"
                pushInProgress shouldBe true
                tagCreationInProgress shouldBe false
            }
        }

        @Test
        fun `createTag - should run through the background runner with the progress title`() {
            // GIVEN
            val titles = mutableListOf<String>()
            val dataSource = FakeGitViewDataSource()
            val model = tagModel(
                dataSource = dataSource,
                runInBackground = { title, block ->
                    titles += title
                    block()
                }
            )

            // WHEN
            model.createTag(request = request())

            // THEN
            titles shouldContainExactly listOf("creating v1.0.0")
        }
    }

    @Nested
    inner class Push {
        private fun pushModel(
            dataSource: FakeGitViewDataSource,
            runInBackground: suspend (String, suspend () -> Unit) -> Unit = { _, block -> block() },
            onRemoteRefsFetched: suspend () -> Unit = {}
        ): GitViewViewModel {
            return GitViewViewModel(
                repository = repository,
                dataSource = dataSource,
                coroutineScope = CoroutineScope(Dispatchers.Unconfined),
                runOnEdt = { block -> block() },
                operationState = { GitOperationState.NONE },
                jumpTargetNotLoadedMessage = { "not loaded" },
                runInBackground = runInBackground,
                onRemoteRefsFetched = onRemoteRefsFetched
            )
        }

        private fun request(
            branches: List<GitPushBranch> = listOf(GitPushBranch(local = "main", remoteBranch = "main", setUpstream = true)),
            pushAllTags: Boolean = false
        ): GitViewPushRequest {
            return GitViewPushRequest(remote = "origin", branches = branches, pushAllTags = pushAllTags)
        }

        private fun refStatus(localBranch: String, accepted: Boolean, upToDate: Boolean): GitPushRefStatus {
            val summary = when {
                !accepted -> "[rejected] (non-fast-forward)"
                upToDate -> "[up to date]"
                else -> "[new branch]"
            }
            return GitPushRefStatus(localBranch = localBranch, accepted = accepted, upToDate = upToDate, summary = summary)
        }

        private fun localRef(name: String): GitRefEntry {
            return GitRefEntry(
                kind = GitRefKind.LOCAL,
                fullName = "refs/heads/$name",
                shortName = name,
                remote = null,
                targetHash = "c0",
                isHead = true,
                upstream = null,
                ahead = 0,
                behind = 0,
                upstreamGone = false
            )
        }

        @Test
        fun `push - should run the request, show pushed branches and refresh`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            dataSource.pushBranchesResult = GitViewResult.Success(
                value = GitPushOutcome(
                    refs = listOf(
                        refStatus(localBranch = "main", accepted = true, upToDate = false),
                        refStatus(localBranch = "topic", accepted = true, upToDate = false)
                    ),
                    trackingFailures = emptyList(),
                    tagsPushed = null
                )
            )
            dataSource.refs = listOf(localRef(name = "main"))
            val model = pushModel(dataSource = dataSource)
            val request = request(
                branches = listOf(
                    GitPushBranch(local = "main", remoteBranch = "main", setUpstream = true),
                    GitPushBranch(local = "topic", remoteBranch = "topic", setUpstream = false)
                )
            )

            // WHEN
            model.push(request = request)

            // THEN
            assertSoftly(model.state.value) {
                pushInProgress shouldBe false
                infoMessage shouldBe "pushed 2 branch(es) to origin"
                errorMessage.shouldBeNull()
                refs.map { ref -> ref.shortName } shouldContainExactly listOf("main")
                dataSource.pushBranchesCalls shouldContainExactly listOf(Triple("origin", request.branches, false))
            }
        }

        @Test
        fun `push - should report when everything is up to date`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            dataSource.pushBranchesResult = GitViewResult.Success(
                value = GitPushOutcome(
                    refs = listOf(refStatus(localBranch = "main", accepted = true, upToDate = true)),
                    trackingFailures = emptyList(),
                    tagsPushed = null
                )
            )
            val model = pushModel(dataSource = dataSource)

            // WHEN
            model.push(request = request())

            // THEN
            assertSoftly(model.state.value) {
                infoMessage shouldBe "everything up to date on origin"
                errorMessage.shouldBeNull()
            }
        }

        @Test
        fun `push - should report a tags-only push`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            dataSource.pushBranchesResult = GitViewResult.Success(
                value = GitPushOutcome(refs = emptyList(), trackingFailures = emptyList(), tagsPushed = true)
            )
            val model = pushModel(dataSource = dataSource)

            // WHEN
            model.push(request = request(branches = emptyList(), pushAllTags = true))

            // THEN
            assertSoftly(model.state.value) {
                infoMessage shouldBe "pushed tags to origin"
                errorMessage.shouldBeNull()
                dataSource.pushBranchesCalls.single().third shouldBe true
            }
        }

        @Test
        fun `push - should keep the info before a rejected ref error across the refresh`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            dataSource.pushBranchesResult = GitViewResult.Success(
                value = GitPushOutcome(
                    refs = listOf(
                        refStatus(localBranch = "main", accepted = true, upToDate = false),
                        refStatus(localBranch = "topic", accepted = false, upToDate = false)
                    ),
                    trackingFailures = emptyList(),
                    tagsPushed = null
                )
            )
            val model = pushModel(dataSource = dataSource)

            // WHEN
            model.push(request = request())

            // THEN
            assertSoftly(model.state.value) {
                errorMessage shouldBe "pushed 1 branch(es) to origin; rejected: topic [rejected] (non-fast-forward)"
                infoMessage.shouldBeNull()
                pushInProgress shouldBe false
            }
        }

        @Test
        fun `push - should join tracking and tag failures`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            dataSource.pushBranchesResult = GitViewResult.Success(
                value = GitPushOutcome(
                    refs = listOf(refStatus(localBranch = "main", accepted = true, upToDate = false)),
                    trackingFailures = listOf("topic"),
                    tagsPushed = false
                )
            )
            val model = pushModel(dataSource = dataSource)

            // WHEN
            model.push(request = request(pushAllTags = true))

            // THEN
            assertSoftly(model.state.value) {
                errorMessage shouldBe "pushed 1 branch(es) to origin; " +
                    "pushed, but tracking not set for: topic; pushing tags failed"
                infoMessage.shouldBeNull()
            }
        }

        @Test
        fun `push - should show the failure text and fall back when it is blank`() {
            // GIVEN
            val failed = FakeGitViewDataSource()
            failed.pushBranchesResult = GitViewResult.Failure(message = "fatal: no remote")
            val blank = FakeGitViewDataSource()
            blank.pushBranchesResult = GitViewResult.Failure(message = "")

            // WHEN
            val failedModel = pushModel(dataSource = failed)
            failedModel.push(request = request())
            val blankModel = pushModel(dataSource = blank)
            blankModel.push(request = request())

            // THEN
            assertSoftly {
                failedModel.state.value.errorMessage shouldBe "fatal: no remote"
                blankModel.state.value.errorMessage shouldBe "push failed"
            }
        }

        @Test
        fun `push - should ignore a second request while one runs`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            val gate = CompletableDeferred<Unit>()
            dataSource.pushBranchesGate = gate
            val model = pushModel(dataSource = dataSource)

            // WHEN
            model.push(request = request())
            model.push(request = request())
            val runningWhileHeld = model.state.value.pushInProgress
            gate.complete(Unit)

            // THEN
            assertSoftly {
                runningWhileHeld shouldBe true
                dataSource.pushBranchesCalls shouldHaveSize 1
                model.state.value.pushInProgress shouldBe false
            }
        }

        @Test
        fun `push - should reset the progress flag and show the cancelled info`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            val model = pushModel(
                dataSource = dataSource,
                runInBackground = { _, _ -> throw CancellationException("cancelled") }
            )

            // WHEN
            model.push(request = request())

            // THEN
            assertSoftly(model.state.value) {
                dataSource.pushBranchesCalls.shouldBeEmpty()
                pushInProgress shouldBe false
                infoMessage shouldBe "push cancelled"
            }
        }

        @Test
        fun `push - should refresh Git4Idea after the push`() {
            // GIVEN
            var git4IdeaRefreshes = 0
            val dataSource = FakeGitViewDataSource()
            val model = pushModel(dataSource = dataSource, onRemoteRefsFetched = { git4IdeaRefreshes++ })

            // WHEN
            model.push(request = request())

            // THEN
            git4IdeaRefreshes shouldBe 1
        }
    }

    @Nested
    inner class Pull {
        private fun pullModel(
            dataSource: FakeGitViewDataSource,
            runInBackground: suspend (String, suspend () -> Unit) -> Unit = { _, block -> block() },
            onWorkingTreeChanged: () -> Unit = {},
            onRemoteRefsFetched: suspend () -> Unit = {}
        ): GitViewViewModel {
            return GitViewViewModel(
                repository = repository,
                dataSource = dataSource,
                coroutineScope = CoroutineScope(Dispatchers.Unconfined),
                runOnEdt = { block -> block() },
                operationState = { GitOperationState.NONE },
                jumpTargetNotLoadedMessage = { "not loaded" },
                runInBackground = runInBackground,
                onWorkingTreeChanged = onWorkingTreeChanged,
                onRemoteRefsFetched = onRemoteRefsFetched
            )
        }

        private fun target(tracked: Boolean = true): GitViewPullTarget {
            return GitViewPullTarget(remote = "origin", remoteBranch = "test", localBranch = "test", tracked = tracked)
        }

        @Test
        fun `pull - should run the data source with the target, show the result and refresh`() {
            // GIVEN
            var workingTreeRefreshes = 0
            var git4IdeaRefreshes = 0
            val dataSource = FakeGitViewDataSource()
            dataSource.pullResult = GitViewResult.Success(value = GitPullOutcome(upToDate = false))
            val model = pullModel(
                dataSource = dataSource,
                onWorkingTreeChanged = { workingTreeRefreshes++ },
                onRemoteRefsFetched = { git4IdeaRefreshes++ }
            )

            // WHEN
            model.pull(target = target())

            // THEN
            assertSoftly(model.state.value) {
                pullInProgress shouldBe false
                infoMessage shouldBe "pulled test from origin"
                errorMessage.shouldBeNull()
                dataSource.pullCalls shouldContainExactly listOf("origin" to "test")
                workingTreeRefreshes shouldBe 1
                git4IdeaRefreshes shouldBe 1
            }
        }

        @Test
        fun `pull - should report when the branch is already up to date`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            dataSource.pullResult = GitViewResult.Success(value = GitPullOutcome(upToDate = true))
            val model = pullModel(dataSource = dataSource)

            // WHEN
            model.pull(target = target())

            // THEN
            assertSoftly(model.state.value) {
                infoMessage shouldBe "test is already up to date with origin"
                errorMessage.shouldBeNull()
                pullInProgress shouldBe false
            }
        }

        @Test
        fun `pull - should show the failure text and fall back when it is blank`() {
            // GIVEN
            val failed = FakeGitViewDataSource()
            failed.pullResult = GitViewResult.Failure(message = "fatal: no remote")
            val blank = FakeGitViewDataSource()
            blank.pullResult = GitViewResult.Failure(message = "")

            // WHEN
            val failedModel = pullModel(dataSource = failed)
            failedModel.pull(target = target())
            val blankModel = pullModel(dataSource = blank)
            blankModel.pull(target = target())

            // THEN
            assertSoftly {
                failedModel.state.value.errorMessage shouldBe "fatal: no remote"
                failedModel.state.value.pullInProgress shouldBe false
                blankModel.state.value.errorMessage shouldBe "pull failed"
            }
        }

        @Test
        fun `pull - should show the Track hint after an untracked pull without setting an upstream`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            dataSource.pullResult = GitViewResult.Success(value = GitPullOutcome(upToDate = false))
            val model = pullModel(dataSource = dataSource)

            // WHEN
            model.pull(target = target(tracked = false))

            // THEN
            assertSoftly(model.state.value) {
                infoMessage shouldBe "pulled test from origin origin/test is not tracked. " +
                    "Use Track origin/test in the branch menu to see ahead/behind."
                dataSource.setUpstreamCalls.shouldBeEmpty()
            }
        }

        @Test
        fun `pull - should show the Track hint when an untracked pull is already up to date`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            dataSource.pullResult = GitViewResult.Success(value = GitPullOutcome(upToDate = true))
            val model = pullModel(dataSource = dataSource)

            // WHEN
            model.pull(target = target(tracked = false))

            // THEN
            model.state.value.infoMessage shouldBe "test is already up to date with origin origin/test is not tracked. " +
                "Use Track origin/test in the branch menu to see ahead/behind."
        }

        @Test
        fun `pull - should ignore a second request while one runs`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            val gate = CompletableDeferred<Unit>()
            dataSource.pullGate = gate
            val model = pullModel(dataSource = dataSource)

            // WHEN
            model.pull(target = target())
            model.pull(target = target())
            val runningWhileHeld = model.state.value.pullInProgress
            gate.complete(Unit)

            // THEN
            assertSoftly {
                runningWhileHeld shouldBe true
                dataSource.pullCalls shouldHaveSize 1
                model.state.value.pullInProgress shouldBe false
            }
        }

        @Test
        fun `pull - should reset the progress flag and show the cancelled info`() {
            // GIVEN
            var workingTreeRefreshes = 0
            val dataSource = FakeGitViewDataSource()
            val model = pullModel(
                dataSource = dataSource,
                runInBackground = { _, _ -> throw CancellationException("cancelled") },
                onWorkingTreeChanged = { workingTreeRefreshes++ }
            )

            // WHEN
            model.pull(target = target())

            // THEN
            assertSoftly(model.state.value) {
                dataSource.pullCalls.shouldBeEmpty()
                pullInProgress shouldBe false
                infoMessage shouldBe "pull cancelled"
                workingTreeRefreshes shouldBe 1
            }
        }
    }

    @Nested
    inner class StashApply {
        private fun stashModel(dataSource: FakeGitViewDataSource, onWorkingTreeChanged: () -> Unit = {}): GitViewViewModel {
            return GitViewViewModel(
                repository = repository,
                dataSource = dataSource,
                coroutineScope = CoroutineScope(Dispatchers.Unconfined),
                runOnEdt = { block -> block() },
                operationState = { GitOperationState.NONE },
                jumpTargetNotLoadedMessage = { "not loaded" },
                onWorkingTreeChanged = onWorkingTreeChanged
            )
        }

        private fun dataSource(): FakeGitViewDataSource {
            val dataSource = FakeGitViewDataSource()
            dataSource.resolvedStashes = mapOf("stash@{0}" to GitViewResult.Success("s0"))
            return dataSource
        }

        private fun request(delete: Boolean = false): StashApplyRequest {
            return StashApplyRequest(selector = "stash@{0}", hash = "s0", message = "On main: test", deleteAfterApplying = delete)
        }

        @Test
        fun `applyStash - should apply the stash, show the info and refresh`() {
            // GIVEN
            val dataSource = dataSource()
            val model = stashModel(dataSource = dataSource)

            // WHEN
            model.applyStash(request = request())

            // THEN
            assertSoftly(model.state.value) {
                dataSource.applyStashCalls shouldContainExactly listOf("stash@{0}")
                dataSource.dropStashCalls.shouldBeEmpty()
                infoMessage shouldBe "applied On main: test"
                errorMessage.shouldBeNull()
                stashApplyInProgress shouldBe false
                (dataSource.statusLoads > 0) shouldBe true
            }
        }

        @Test
        fun `applyStash - should apply and then drop the stash when delete after applying is ticked`() {
            // GIVEN
            val dataSource = dataSource()
            val model = stashModel(dataSource = dataSource)

            // WHEN
            model.applyStash(request = request(delete = true))

            // THEN
            assertSoftly(model.state.value) {
                dataSource.applyStashCalls shouldContainExactly listOf("stash@{0}")
                dataSource.dropStashCalls shouldContainExactly listOf("stash@{0}")
                infoMessage shouldBe "applied and deleted On main: test"
                errorMessage.shouldBeNull()
            }
        }

        @Test
        fun `applyStash - should not drop the stash when the apply fails`() {
            // GIVEN
            val dataSource = dataSource()
            dataSource.applyStashResult = GitViewResult.Failure(message = "CONFLICT (content): Merge conflict in a.txt")
            var changed = 0
            val model = stashModel(dataSource = dataSource, onWorkingTreeChanged = { changed++ })

            // WHEN
            model.applyStash(request = request(delete = true))

            // THEN
            assertSoftly(model.state.value) {
                dataSource.dropStashCalls.shouldBeEmpty()
                errorMessage shouldBe "CONFLICT (content): Merge conflict in a.txt"
                infoMessage.shouldBeNull()
                stashApplyInProgress shouldBe false
                changed shouldBe 1
            }
        }

        @Test
        fun `applyStash - should not run git when the selector now points at another stash`() {
            // GIVEN
            val dataSource = dataSource()
            dataSource.resolvedStashes = mapOf("stash@{0}" to GitViewResult.Success("other"))
            var changed = 0
            val model = stashModel(dataSource = dataSource, onWorkingTreeChanged = { changed++ })

            // WHEN
            model.applyStash(request = request(delete = true))

            // THEN
            assertSoftly(model.state.value) {
                dataSource.applyStashCalls.shouldBeEmpty()
                dataSource.dropStashCalls.shouldBeEmpty()
                errorMessage shouldBe "stash changed"
                stashApplyInProgress shouldBe false
                changed shouldBe 0
            }
        }

        @Test
        fun `applyStash - should not run git when the selector no longer resolves`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            var changed = 0
            val model = stashModel(dataSource = dataSource, onWorkingTreeChanged = { changed++ })

            // WHEN
            model.applyStash(request = request())

            // THEN
            assertSoftly(model.state.value) {
                dataSource.applyStashCalls.shouldBeEmpty()
                errorMessage shouldBe "stash changed"
                changed shouldBe 0
            }
        }

        @Test
        fun `applyStash - should skip the drop when the stash moved after the apply`() {
            // GIVEN
            val dataSource = dataSource()
            dataSource.onResolveStash = { call ->
                if (call == 1) {
                    dataSource.resolvedStashes = mapOf("stash@{0}" to GitViewResult.Success("other"))
                }
            }
            val model = stashModel(dataSource = dataSource)

            // WHEN
            model.applyStash(request = request(delete = true))

            // THEN
            assertSoftly(model.state.value) {
                dataSource.applyStashCalls shouldContainExactly listOf("stash@{0}")
                dataSource.dropStashCalls.shouldBeEmpty()
                errorMessage shouldBe "applied On main: test, not deleted"
            }
        }

        @Test
        fun `applyStash - should show the applied info and the drop error when only the drop fails`() {
            // GIVEN
            val dataSource = dataSource()
            dataSource.dropStashResult = GitViewResult.Failure(message = "error: could not drop")
            val model = stashModel(dataSource = dataSource)

            // WHEN
            model.applyStash(request = request(delete = true))

            // THEN
            assertSoftly(model.state.value) {
                dataSource.dropStashCalls shouldContainExactly listOf("stash@{0}")
                infoMessage shouldBe "applied On main: test"
                errorMessage shouldBe "error: could not drop"
            }
        }

        @Test
        fun `applyStash - should refresh the working tree after git ran`() {
            // GIVEN
            val dataSource = dataSource()
            var changed = 0
            val model = stashModel(dataSource = dataSource, onWorkingTreeChanged = { changed++ })

            // WHEN
            model.applyStash(request = request())

            // THEN
            changed shouldBe 1
        }

        @Test
        fun `applyStash - should ignore a second request while one runs`() {
            // GIVEN
            val dataSource = dataSource()
            val gate = CompletableDeferred<Unit>()
            dataSource.applyStashGate = gate
            val model = stashModel(dataSource = dataSource)

            // WHEN
            model.applyStash(request = request())
            model.applyStash(request = request())
            val runningWhileHeld = model.state.value.stashApplyInProgress
            gate.complete(Unit)

            // THEN
            assertSoftly {
                runningWhileHeld shouldBe true
                dataSource.applyStashCalls shouldHaveSize 1
                model.state.value.stashApplyInProgress shouldBe false
            }
        }
    }

    @Nested
    inner class StashDeletion {
        private fun stashModel(dataSource: FakeGitViewDataSource): GitViewViewModel {
            return GitViewViewModel(
                repository = repository,
                dataSource = dataSource,
                coroutineScope = CoroutineScope(Dispatchers.Unconfined),
                runOnEdt = { block -> block() },
                operationState = { GitOperationState.NONE },
                jumpTargetNotLoadedMessage = { "not loaded" }
            )
        }

        private fun dataSource(): FakeGitViewDataSource {
            val dataSource = FakeGitViewDataSource()
            dataSource.resolvedStashes = mapOf("stash@{0}" to GitViewResult.Success("s0"))
            return dataSource
        }

        private fun request(): StashDeletionRequest {
            return StashDeletionRequest(selector = "stash@{0}", hash = "s0", message = "On main: test")
        }

        @Test
        fun `deleteStash - should drop the stash, show the info and refresh`() {
            // GIVEN
            val dataSource = dataSource()
            val model = stashModel(dataSource = dataSource)

            // WHEN
            model.deleteStash(request = request())

            // THEN
            assertSoftly(model.state.value) {
                dataSource.resolveStashRequests shouldContainExactly listOf("stash@{0}")
                dataSource.dropStashCalls shouldContainExactly listOf("stash@{0}")
                infoMessage shouldBe "deleted On main: test"
                errorMessage.shouldBeNull()
                stashDeletionInProgress shouldBe false
                (dataSource.statusLoads > 0) shouldBe true
            }
        }

        @Test
        fun `deleteStash - should not run git when the selector now points at another stash`() {
            // GIVEN
            val dataSource = dataSource()
            dataSource.resolvedStashes = mapOf("stash@{0}" to GitViewResult.Success("other"))
            val model = stashModel(dataSource = dataSource)

            // WHEN
            model.deleteStash(request = request())

            // THEN
            assertSoftly(model.state.value) {
                dataSource.dropStashCalls.shouldBeEmpty()
                errorMessage shouldBe "stash changed"
                infoMessage.shouldBeNull()
                stashDeletionInProgress shouldBe false
            }
        }

        @Test
        fun `deleteStash - should not run git when the selector no longer resolves`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            val model = stashModel(dataSource = dataSource)

            // WHEN
            model.deleteStash(request = request())

            // THEN
            assertSoftly(model.state.value) {
                dataSource.dropStashCalls.shouldBeEmpty()
                errorMessage shouldBe "stash changed"
                stashDeletionInProgress shouldBe false
            }
        }

        @Test
        fun `deleteStash - should show the git error when the drop fails`() {
            // GIVEN
            val dataSource = dataSource()
            dataSource.dropStashResult = GitViewResult.Failure(message = "error: could not drop")
            val model = stashModel(dataSource = dataSource)

            // WHEN
            model.deleteStash(request = request())

            // THEN
            assertSoftly(model.state.value) {
                dataSource.dropStashCalls shouldContainExactly listOf("stash@{0}")
                errorMessage shouldBe "error: could not drop"
                infoMessage.shouldBeNull()
                stashDeletionInProgress shouldBe false
            }
        }

        @Test
        fun `deleteStash - should ignore a second request while one runs`() {
            // GIVEN
            val dataSource = dataSource()
            val gate = CompletableDeferred<Unit>()
            dataSource.dropStashGate = gate
            val model = stashModel(dataSource = dataSource)

            // WHEN
            model.deleteStash(request = request())
            model.deleteStash(request = request())
            val runningWhileHeld = model.state.value.stashDeletionInProgress
            gate.complete(Unit)

            // THEN
            assertSoftly {
                runningWhileHeld shouldBe true
                dataSource.dropStashCalls shouldHaveSize 1
                model.state.value.stashDeletionInProgress shouldBe false
            }
        }
    }

    @Test
    fun `refresh - should parse status snapshot with no entries into an empty list`() {
        // GIVEN
        val dataSource = FakeGitViewDataSource()
        dataSource.statusResult = GitViewResult.Success(value = GitStatusSnapshot(branch = testBranchInfo(), entries = emptyList()))
        val model = viewModel(dataSource = dataSource)

        // WHEN
        model.refresh()

        // THEN
        assertSoftly(model.state.value) {
            statusEntries.shouldBeEmpty()
            selectedStatusPath.shouldBeNull()
        }
    }

    @Nested
    inner class StashCreate {
        private fun stashModel(dataSource: FakeGitViewDataSource, onWorkingTreeChanged: () -> Unit = {}): GitViewViewModel {
            val model = GitViewViewModel(
                repository = repository,
                dataSource = dataSource,
                coroutineScope = CoroutineScope(Dispatchers.Unconfined),
                runOnEdt = { block -> block() },
                operationState = { GitOperationState.NONE },
                jumpTargetNotLoadedMessage = { "not loaded" },
                onWorkingTreeChanged = onWorkingTreeChanged
            )
            model.state.value = model.state.value.copy(
                branchInfo = testBranchInfo(head = "main"),
                statusEntries = listOf(testEntry("a", index = 'M', workTree = '.')),
                workingTreeSelected = true
            )
            return model
        }

        @Test
        fun `createStash - should stash the message and selected paths, then refresh`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            var changed = 0
            val model = stashModel(dataSource = dataSource, onWorkingTreeChanged = { changed++ })

            // WHEN
            model.createStash(
                request = StashRequest(message = "  fix  ", paths = stashPaths(state = model.state.value))
            )

            // THEN
            assertSoftly(model.state.value) {
                dataSource.stashCalls shouldContainExactly listOf("fix" to listOf("a"))
                infoMessage shouldBe "stashed 1 files on main"
                errorMessage.shouldBeNull()
                stashInProgress shouldBe false
                changed shouldBe 1
                (dataSource.statusLoads > 0) shouldBe true
            }
        }

        @Test
        fun `createStash - should pass a blank message through`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            val model = stashModel(dataSource = dataSource)

            // WHEN
            model.createStash(
                request = StashRequest(message = "   ", paths = stashPaths(state = model.state.value))
            )

            // THEN
            dataSource.stashCalls shouldContainExactly listOf("" to listOf("a"))
        }

        @Test
        fun `createStash - should show the git error and reset the progress flag on failure`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            dataSource.stashResult = GitViewResult.Failure(message = "cannot stash with unmerged entries")
            var changed = 0
            val model = stashModel(dataSource = dataSource, onWorkingTreeChanged = { changed++ })

            // WHEN
            model.createStash(
                request = StashRequest(message = "fix", paths = stashPaths(state = model.state.value))
            )

            // THEN
            assertSoftly(model.state.value) {
                errorMessage shouldBe "cannot stash with unmerged entries"
                infoMessage.shouldBeNull()
                stashInProgress shouldBe false
                changed shouldBe 0
            }
        }

        @Test
        fun `createStash - should refuse and show an error when the checked files changed`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            val model = stashModel(dataSource = dataSource)

            // WHEN
            model.createStash(request = StashRequest(message = "fix", paths = listOf("other")))

            // THEN
            assertSoftly(model.state.value) {
                dataSource.stashCalls.shouldBeEmpty()
                errorMessage shouldBe "stash selection changed"
                infoMessage.shouldBeNull()
                stashInProgress shouldBe false
            }
        }

        @Test
        fun `createStash - should pass both paths of a checked rename`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            val model = stashModel(dataSource = dataSource)
            val renamed = testEntry(path = "new", index = 'R', workTree = '.').copy(originalPath = "old")
            model.state.value = model.state.value.copy(statusEntries = listOf(renamed))

            // WHEN
            model.createStash(
                request = StashRequest(message = "fix", paths = stashPaths(state = model.state.value))
            )

            // THEN
            dataSource.stashCalls shouldContainExactly listOf("fix" to listOf("new", "old"))
        }

        @Test
        fun `createStash - should do nothing when the Uncommitted changes row is not selected`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            val model = stashModel(dataSource = dataSource)
            model.state.value = model.state.value.copy(workingTreeSelected = false)

            // WHEN
            model.createStash(
                request = StashRequest(message = "fix", paths = stashPaths(state = model.state.value))
            )

            // THEN
            dataSource.stashCalls.shouldBeEmpty()
        }

        @Test
        fun `createStash - should ignore a second request while one runs`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            val gate = CompletableDeferred<Unit>()
            dataSource.stashGate = gate
            val model = stashModel(dataSource = dataSource)

            // WHEN
            val paths = stashPaths(state = model.state.value)
            model.createStash(request = StashRequest(message = "fix", paths = paths))
            model.createStash(request = StashRequest(message = "fix", paths = paths))
            val runningWhileHeld = model.state.value.stashInProgress
            gate.complete(Unit)

            // THEN
            assertSoftly {
                runningWhileHeld shouldBe true
                dataSource.stashCalls shouldHaveSize 1
                model.state.value.stashInProgress shouldBe false
            }
        }
    }

    @Nested
    inner class UnpushedCommits {
        @Test
        fun `refresh - should load the unpushed hashes into the state`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource(allCommits = chain(count = 3))
            dataSource.unpushedHashes = GitViewResult.Success(value = setOf("c0", "c1"))
            val model = viewModel(dataSource = dataSource, pageSize = 10)

            // WHEN
            model.refresh()

            // THEN
            assertSoftly {
                model.state.value.unpushedHashes shouldBe setOf("c0", "c1")
                dataSource.unpushedRequests shouldContainExactly listOf(listOf("origin"))
            }
        }

        @Test
        fun `refresh - should keep the previous unpushed hashes and show no error when the read fails`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource(allCommits = chain(count = 3))
            dataSource.unpushedHashes = GitViewResult.Success(value = setOf("c0"))
            val model = viewModel(dataSource = dataSource, pageSize = 10)
            model.refresh()
            dataSource.unpushedHashes = GitViewResult.Failure(message = "boom")

            // WHEN
            model.refresh()

            // THEN
            assertSoftly(model.state.value) {
                unpushedHashes shouldBe setOf("c0")
                errorMessage.shouldBeNull()
            }
        }

        @Test
        fun `refresh - should clear the unpushed hashes once they are pushed`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource(allCommits = chain(count = 3))
            dataSource.unpushedHashes = GitViewResult.Success(value = setOf("c0"))
            val model = viewModel(dataSource = dataSource, pageSize = 10)
            model.refresh()
            dataSource.unpushedHashes = GitViewResult.Success(value = emptySet())

            // WHEN
            model.refresh()

            // THEN
            model.state.value.unpushedHashes.shouldBeEmpty()
        }
    }

    @Nested
    inner class RemoteBranchVisibility {
        @Test
        fun `refresh - should default to remote branches hidden and skip the remote-only read`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource(allCommits = chain(count = 3))
            val model = viewModel(dataSource = dataSource)

            // WHEN
            model.refresh()

            // THEN
            assertSoftly {
                model.state.value.historyScope shouldBe HistoryScope(includeRemotes = false)
                dataSource.remoteOnlyRequests.shouldBeEmpty()
            }
        }

        @Test
        fun `refresh - should use initial remote visibility and load remote-only hashes`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource(allCommits = chain(count = 3))
            dataSource.remoteOnlyHashes = GitViewResult.Success(value = setOf("c0"))
            val model = viewModel(dataSource = dataSource, initialShowRemoteBranches = true)

            // WHEN
            model.refresh()

            // THEN
            assertSoftly {
                model.state.value.historyScope shouldBe HistoryScope(includeRemotes = true)
                model.state.value.remoteOnlyHashes shouldBe setOf("c0")
                dataSource.remoteOnlyRequests shouldContainExactly listOf(listOf("origin"))
            }
        }

        @Test
        fun `setHistoryScope - should persist each actual visibility change once`() {
            // GIVEN
            val changes = mutableListOf<Boolean>()
            val model = viewModel(
                dataSource = FakeGitViewDataSource(allCommits = chain(count = 3)),
                onShowRemoteBranchesChanged = { show -> changes += show }
            )

            // WHEN
            model.setHistoryScope(scope = HistoryScope(includeRemotes = true))
            model.setHistoryScope(scope = HistoryScope(includeRemotes = true))
            model.setHistoryScope(scope = HistoryScope(includeRemotes = false))

            // THEN
            assertSoftly {
                changes shouldContainExactly listOf(true, false)
                model.state.value.historyScope shouldBe HistoryScope(includeRemotes = false)
            }
        }

        @Test
        fun `refresh - should dash only the remote-only portion of a branch`() {
            // GIVEN
            val commits = listOf(
                testCommit("r0", "r1"),
                testCommit("r1", "m"),
                testCommit("m", "base"),
                testCommit("base")
            )
            val dataSource = FakeGitViewDataSource(allCommits = commits)
            dataSource.remoteOnlyHashes = GitViewResult.Success(value = setOf("r0", "r1"))
            val model = viewModel(dataSource = dataSource, pageSize = 10, initialShowRemoteBranches = true)

            // WHEN
            model.refresh()

            // THEN
            val rows = model.state.value.graphRows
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
        fun `refresh - should keep the graph and clear the error path when the remote-only read fails`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource(allCommits = chain(count = 3))
            dataSource.remoteOnlyHashes = GitViewResult.Failure(message = "boom")
            val model = viewModel(dataSource = dataSource, initialShowRemoteBranches = true)

            // WHEN
            model.refresh()

            // THEN
            assertSoftly(model.state.value) {
                errorMessage.shouldBeNull()
                remoteOnlyHashes.shouldBeEmpty()
                graphRows shouldHaveSize 3
            }
        }

        @Test
        fun `setHistoryScope - should clear remote-only hashes without another remote-only read when remotes are hidden`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource(allCommits = chain(count = 3))
            dataSource.remoteOnlyHashes = GitViewResult.Success(value = setOf("c0"))
            val model = viewModel(dataSource = dataSource, initialShowRemoteBranches = true)
            model.refresh()
            val requestsBefore = dataSource.remoteOnlyRequests.size

            // WHEN
            model.setHistoryScope(scope = HistoryScope(includeRemotes = false))

            // THEN
            assertSoftly {
                dataSource.remoteOnlyRequests shouldHaveSize requestsBefore
                model.state.value.remoteOnlyHashes.shouldBeEmpty()
            }
        }
    }

    @Nested
    inner class TrunkHistory {
        private val pullRequestSubject = "Merged in feature/login (pull request #42)"

        private fun originMain(): GitRefEntry {
            return GitRefEntry(
                kind = GitRefKind.REMOTE,
                fullName = "refs/remotes/origin/main",
                shortName = "origin/main",
                remote = "origin",
                targetHash = "x",
                isHead = false,
                upstream = null,
                ahead = 0,
                behind = 0,
                upstreamGone = false
            )
        }

        private fun commitsWithPullRequestMerge(): List<GitLogCommit> {
            return listOf(
                testCommit("x", "m"),
                testCommit("m", "b", "f").copy(subject = pullRequestSubject),
                testCommit("f", "a"),
                testCommit("b", "a"),
                testCommit("a")
            )
        }

        @Test
        fun `refresh - should not read the main history when all branches with remotes are listed`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource(allCommits = commitsWithPullRequestMerge(), refs = listOf(originMain()))
            val model = viewModel(dataSource = dataSource, pageSize = 10, initialShowRemoteBranches = true)

            // WHEN
            model.refresh()

            // THEN
            dataSource.firstParentHistoryRequests.shouldBeEmpty()
        }

        @Test
        fun `setHistoryScope - should read the main history and mark the pull request merge when remotes are hidden`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource(allCommits = commitsWithPullRequestMerge(), refs = listOf(originMain()))
            dataSource.firstParentHistory = GitViewResult.Success(value = setOf("x", "m", "b", "a"))
            val model = viewModel(dataSource = dataSource, pageSize = 10, initialShowRemoteBranches = true)

            // WHEN
            model.setHistoryScope(scope = HistoryScope(includeRemotes = false))

            // THEN
            assertSoftly {
                dataSource.firstParentHistoryRequests shouldContainExactly listOf(listOf("refs/remotes/origin/main"))
                model.state.value.graphRows[1].nodeKind shouldBe GraphNodeKind.PULL_REQUEST_MERGE
                model.state.value.graphRows.map { row -> row.nodeLane }.first() shouldBe 0
            }
        }

        @Test
        fun `setHistoryScope - should keep the graph and show no error when the main history read fails`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource(allCommits = commitsWithPullRequestMerge(), refs = listOf(originMain()))
            dataSource.firstParentHistory = GitViewResult.Failure(message = "boom")
            val model = viewModel(dataSource = dataSource, pageSize = 10, initialShowRemoteBranches = true)

            // WHEN
            model.setHistoryScope(scope = HistoryScope(includeRemotes = false))

            // THEN
            assertSoftly(model.state.value) {
                errorMessage.shouldBeNull()
                graphRows shouldHaveSize 5
            }
        }

        @Test
        fun `needsTrunkHistory - should be true unless remote branches are listed`() {
            assertSoftly {
                needsTrunkHistory(scope = HistoryScope(includeRemotes = true)) shouldBe false
                needsTrunkHistory(scope = HistoryScope(includeRemotes = false)) shouldBe true
            }
        }
    }

    @Nested
    inner class CommitDetail {
        private fun detail(vararg paths: String): GitViewResult<GitCommitDetail> {
            return GitViewResult.Success(
                value = GitCommitDetail(
                    message = "message",
                    files = paths.map { path -> GitCommitFile(path = path, originalPath = null, status = GitCommitFileStatus.MODIFIED) }
                )
            )
        }

        @Test
        fun `highlightCommit - should load the commit detail and select its first file`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource(allCommits = chain(count = 3))
            dataSource.commitDetails = mapOf("c1" to detail("a.kt", "b.kt"))
            val model = viewModel(dataSource = dataSource)
            model.refresh()

            // WHEN
            model.highlightCommit(hash = "c1")

            // THEN
            assertSoftly(model.state.value) {
                commitDetail.shouldBeInstanceOf<CommitDetailState.Loaded>().hash shouldBe "c1"
                selectedCommitFilePath shouldBe "a.kt"
                commitDetailVisible(state = this) shouldBe true
            }
        }

        @Test
        fun `highlightCommit - should show Loading and then Failed when the read fails, and retry should recover`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource(allCommits = chain(count = 3))
            dataSource.commitDetails = mapOf("c1" to GitViewResult.Failure(message = "boom"))
            val model = viewModel(dataSource = dataSource)
            model.refresh()
            val gate = CompletableDeferred<Unit>()
            dataSource.commitDetailGate = gate

            // WHEN
            model.highlightCommit(hash = "c1")
            val whileLoading = model.state.value.commitDetail
            gate.complete(Unit)
            val failed = model.state.value.commitDetail
            dataSource.commitDetails = mapOf("c1" to detail("a.kt"))
            model.retryCommitDetail()

            // THEN
            assertSoftly {
                whileLoading shouldBe CommitDetailState.Loading(hash = "c1")
                failed shouldBe CommitDetailState.Failed(hash = "c1", message = "boom")
                model.state.value.commitDetail.shouldBeInstanceOf<CommitDetailState.Loaded>()
                model.state.value.selectedCommitFilePath shouldBe "a.kt"
            }
        }

        @Test
        fun `highlightCommit - should ignore a slow result for a commit that is no longer highlighted`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource(allCommits = chain(count = 3))
            dataSource.commitDetails = mapOf("c1" to detail("slow.kt"), "c2" to detail("fast.kt"))
            val model = viewModel(dataSource = dataSource)
            model.refresh()
            val gate = CompletableDeferred<Unit>()
            dataSource.commitDetailGate = gate
            model.highlightCommit(hash = "c1")
            dataSource.commitDetailGate = null

            // WHEN
            model.highlightCommit(hash = "c2")
            gate.complete(Unit)

            // THEN
            assertSoftly(model.state.value) {
                commitDetail.shouldBeInstanceOf<CommitDetailState.Loaded>().hash shouldBe "c2"
                selectedCommitFilePath shouldBe "fast.kt"
            }
        }

        @Test
        fun `highlightCommit - should serve a repeated commit from the cache without a second read`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource(allCommits = chain(count = 3))
            val model = viewModel(dataSource = dataSource)
            model.refresh()

            // WHEN
            model.highlightCommit(hash = "c1")
            model.highlightCommit(hash = "c2")
            model.highlightCommit(hash = "c1")

            // THEN
            assertSoftly {
                dataSource.commitDetailRequests shouldContainExactly listOf("c1", "c2")
                model.state.value.commitDetail.shouldBeInstanceOf<CommitDetailState.Loaded>().hash shouldBe "c1"
            }
        }

        @Test
        fun `highlightCommit - should not read again when the same commit is highlighted twice`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource(allCommits = chain(count = 3))
            val model = viewModel(dataSource = dataSource)
            model.refresh()

            // WHEN
            model.highlightCommit(hash = "c1")
            model.highlightCommit(hash = "c1")

            // THEN
            dataSource.commitDetailRequests shouldContainExactly listOf("c1")
        }

        @Test
        fun `selectWorkingTree - should cancel the load and clear the detail`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource(allCommits = chain(count = 3))
            val model = viewModel(dataSource = dataSource)
            model.refresh()
            val gate = CompletableDeferred<Unit>()
            dataSource.commitDetailGate = gate
            model.highlightCommit(hash = "c1")

            // WHEN
            model.selectWorkingTree()
            gate.complete(Unit)

            // THEN
            assertSoftly(model.state.value) {
                commitDetail shouldBe CommitDetailState.None
                selectedCommitFilePath.shouldBeNull()
                commitDetailVisible(state = this) shouldBe false
            }
        }

        @Test
        fun `jumpToCommit - should load the detail of a loaded target commit`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource(allCommits = chain(count = 3))
            val model = viewModel(dataSource = dataSource)
            model.refresh()

            // WHEN
            model.jumpToCommit(hash = "c2")

            // THEN
            model.state.value.commitDetail.shouldBeInstanceOf<CommitDetailState.Loaded>().hash shouldBe "c2"
        }

        @Test
        fun `jumpToCommit - should load the detail of a target commit found on a later page`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource(allCommits = chain(count = 10))
            val model = viewModel(dataSource = dataSource)
            model.refresh()

            // WHEN
            model.jumpToCommit(hash = "c7")

            // THEN
            assertSoftly {
                model.state.value.highlightedCommitHash shouldBe "c7"
                model.state.value.commitDetail.shouldBeInstanceOf<CommitDetailState.Loaded>().hash shouldBe "c7"
            }
        }

        @Test
        fun `refresh - should keep the detail while the commit is listed`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource(allCommits = chain(count = 3))
            val model = viewModel(dataSource = dataSource)
            model.refresh()
            model.highlightCommit(hash = "c1")

            // WHEN
            model.refresh()

            // THEN
            assertSoftly {
                model.state.value.commitDetail.shouldBeInstanceOf<CommitDetailState.Loaded>().hash shouldBe "c1"
                dataSource.commitDetailRequests shouldContainExactly listOf("c1")
            }
        }

        @Test
        fun `refresh - should clear the detail when the commit leaves the list`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource(allCommits = chain(count = 3))
            val model = viewModel(dataSource = dataSource)
            model.refresh()
            model.highlightCommit(hash = "c1")
            dataSource.allCommits = listOf(testCommit("c0"))

            // WHEN
            model.refresh()

            // THEN
            assertSoftly(model.state.value) {
                highlightedCommitHash.shouldBeNull()
                commitDetail shouldBe CommitDetailState.None
            }
        }

        @Test
        fun `selectCommitFile - should change the selected file`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource(allCommits = chain(count = 3))
            dataSource.commitDetails = mapOf("c1" to detail("a.kt", "b.kt"))
            val model = viewModel(dataSource = dataSource)
            model.refresh()
            model.highlightCommit(hash = "c1")

            // WHEN
            model.selectCommitFile(path = "b.kt")

            // THEN
            model.state.value.selectedCommitFilePath shouldBe "b.kt"
        }
    }

    @Nested
    inner class FetchOnOpen {
        @Test
        fun `fetchOnOpen - should show progress and coalesce calls while the fetch is active`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            val gate = CompletableDeferred<Unit>()
            dataSource.fetchGate = gate
            val model = viewModel(dataSource = dataSource)
            model.refresh()

            // WHEN
            model.fetchOnOpen()
            model.fetchOnOpen()

            // THEN
            assertSoftly {
                dataSource.fetchCalls shouldBe 1
                model.state.value.backgroundFetchInProgress shouldBe true
                model.state.value.loading shouldBe false
            }

            // WHEN
            gate.complete(Unit)

            // THEN
            model.state.value.backgroundFetchInProgress shouldBe false
        }

        @Test
        fun `fetchOnOpen - should notify the repository callback and refresh after success`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource(allCommits = chain(count = 2))
            var callbacks = 0
            val model = viewModel(dataSource = dataSource, onRemoteRefsFetched = { callbacks++ })
            model.refresh()
            val statusLoadsBefore = dataSource.statusLoads

            // WHEN
            model.fetchOnOpen()

            // THEN
            assertSoftly {
                callbacks shouldBe 1
                dataSource.fetchCalls shouldBe 1
                dataSource.statusLoads shouldBe statusLoadsBefore + 1
                model.state.value.backgroundFetchInProgress shouldBe false
                model.state.value.errorMessage.shouldBeNull()
            }
        }

        @Test
        fun `fetchOnOpen - should allow a later focus fetch after success`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            val model = viewModel(dataSource = dataSource)

            // WHEN
            model.fetchOnOpen()
            model.fetchOnOpen()

            // THEN
            dataSource.fetchCalls shouldBe 2
        }

        @Test
        fun `fetchOnOpen - should block automatic retries after a failure until a new pane`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource(allCommits = chain(count = 2))
            dataSource.fetchResult = GitViewResult.Failure(message = "Background fetch failed")
            var callbacks = 0
            val model = viewModel(dataSource = dataSource, onRemoteRefsFetched = { callbacks++ })
            model.refresh()
            val statusLoadsBefore = dataSource.statusLoads

            // WHEN
            model.fetchOnOpen()

            // THEN
            assertSoftly {
                callbacks shouldBe 0
                dataSource.fetchCalls shouldBe 1
                dataSource.statusLoads shouldBe statusLoadsBefore
                model.state.value.backgroundFetchInProgress shouldBe false
                model.state.value.errorMessage.shouldBeNull()
                model.state.value.commits.map { commit -> commit.hash } shouldContainExactly listOf("c0", "c1")
            }

            // WHEN
            model.fetchOnOpen()

            // THEN
            dataSource.fetchCalls shouldBe 1

            // GIVEN
            val recreated = viewModel(dataSource = dataSource)

            // WHEN
            recreated.fetchOnOpen()

            // THEN
            dataSource.fetchCalls shouldBe 2
        }

        @Test
        fun `fetchOnOpen - should mark a hidden view stale without refreshing`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource(allCommits = chain(count = 2))
            val model = viewModel(dataSource = dataSource)
            model.refresh()
            model.setTabSelected(selected = false)
            val statusLoadsBefore = dataSource.statusLoads

            // WHEN
            model.fetchOnOpen()

            // THEN
            assertSoftly {
                model.state.value.isStale shouldBe true
                dataSource.statusLoads shouldBe statusLoadsBefore
            }

            // WHEN
            model.setTabSelected(selected = true)

            // THEN
            dataSource.statusLoads shouldBe statusLoadsBefore + 1
        }

        @Test
        fun `fetchOnOpen - should clear progress and not call back when cancelled`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            val gate = CompletableDeferred<Unit>()
            dataSource.fetchGate = gate
            val scope = CoroutineScope(Dispatchers.Unconfined)
            var callbacks = 0
            val model = viewModel(
                dataSource = dataSource,
                coroutineScope = scope,
                onRemoteRefsFetched = { callbacks++ }
            )
            model.fetchOnOpen()

            // WHEN
            scope.cancel()

            // THEN
            assertSoftly {
                callbacks shouldBe 0
                model.state.value.backgroundFetchInProgress shouldBe false
            }
        }
    }

    @Nested
    inner class PullRequests {
        private val noBitbucketRepository = GitViewRepository(
            root = Path.of("/nonexistent/other"),
            workspace = null,
            repoSlug = null,
            remoteName = null
        )

        @Test
        fun `pull requests - should be Hidden and never listed for a repository without a Bitbucket remote`() {
            // GIVEN
            val source = FakeGitViewPullRequestSource()
            val model = viewModel(
                dataSource = FakeGitViewDataSource(),
                pullRequestSource = source,
                repository = noBitbucketRepository
            )

            // WHEN
            model.refresh()
            model.toggleSidebarSection(section = SidebarSection.PULL_REQUESTS)
            model.fetchOnOpen()
            model.onRefreshClicked()

            // THEN
            assertSoftly {
                model.state.value.pullRequests shouldBe SidebarPullRequestsState.Hidden
                source.listCalls.shouldBeEmpty()
            }
        }

        @Test
        fun `pull requests - should start NotLoaded and collapsed for a Bitbucket repository, with no request on refresh or fetchOnOpen`() {
            // GIVEN
            val source = FakeGitViewPullRequestSource()
            val model = viewModel(dataSource = FakeGitViewDataSource(), pullRequestSource = source)

            // THEN
            assertSoftly {
                model.state.value.pullRequests shouldBe SidebarPullRequestsState.NotLoaded
                (SidebarSection.PULL_REQUESTS in model.state.value.collapsedSidebarSections) shouldBe true
            }

            // WHEN
            model.refresh()
            model.fetchOnOpen()

            // THEN
            source.listCalls.shouldBeEmpty()
        }

        @Test
        fun `pull requests - should load with IfStale the first time the section is expanded`() {
            // GIVEN
            val source = FakeGitViewPullRequestSource()
            val model = viewModel(dataSource = FakeGitViewDataSource(), pullRequestSource = source)

            // WHEN
            model.toggleSidebarSection(section = SidebarSection.PULL_REQUESTS)

            // THEN
            val call = source.listCalls.single()
            assertSoftly {
                call.workspace shouldBe "acme"
                call.repoSlug shouldBe "repo"
                call.refresh shouldBe PullRequestCacheRefresh.IfStale
                model.state.value.pullRequests.shouldBeInstanceOf<SidebarPullRequestsState.Loaded>()
            }
        }

        @Test
        fun `pull requests - should not reload when the section is collapsed and expanded again after a load`() {
            // GIVEN
            val source = FakeGitViewPullRequestSource()
            val model = viewModel(dataSource = FakeGitViewDataSource(), pullRequestSource = source)
            model.toggleSidebarSection(section = SidebarSection.PULL_REQUESTS)

            // WHEN
            model.toggleSidebarSection(section = SidebarSection.PULL_REQUESTS)
            model.toggleSidebarSection(section = SidebarSection.PULL_REQUESTS)

            // THEN
            source.listCalls shouldHaveSize 1
        }

        @Test
        fun `pull requests - should not reload on a git-event refresh`() {
            // GIVEN
            val source = FakeGitViewPullRequestSource()
            val model = viewModel(dataSource = FakeGitViewDataSource(), pullRequestSource = source)
            model.toggleSidebarSection(section = SidebarSection.PULL_REQUESTS)

            // WHEN
            model.requestRefresh(reason = "test")

            // THEN
            source.listCalls shouldHaveSize 1
        }

        @Test
        fun `pull requests - should reload with Force when Refresh is clicked while expanded, and not while collapsed`() {
            // GIVEN
            val source = FakeGitViewPullRequestSource()
            val model = viewModel(dataSource = FakeGitViewDataSource(), pullRequestSource = source)

            // WHEN
            model.onRefreshClicked()

            // THEN
            source.listCalls.shouldBeEmpty()

            // WHEN
            model.toggleSidebarSection(section = SidebarSection.PULL_REQUESTS)
            model.onRefreshClicked()

            // THEN
            source.listCalls.map { call -> call.refresh } shouldContainExactly listOf(
                PullRequestCacheRefresh.IfStale,
                PullRequestCacheRefresh.Force
            )

            // WHEN
            model.toggleSidebarSection(section = SidebarSection.PULL_REQUESTS)
            model.onRefreshClicked()

            // THEN
            source.listCalls shouldHaveSize 2
        }

        @Test
        fun `pull requests - should reload with IfStale on fetchOnOpen while expanded`() {
            // GIVEN
            val source = FakeGitViewPullRequestSource()
            val model = viewModel(dataSource = FakeGitViewDataSource(), pullRequestSource = source)
            model.toggleSidebarSection(section = SidebarSection.PULL_REQUESTS)

            // WHEN
            model.fetchOnOpen()

            // THEN
            source.listCalls shouldHaveSize 2
            source.listCalls.last().refresh shouldBe PullRequestCacheRefresh.IfStale
        }

        @Test
        fun `pull requests - should be NotConfigured when the source reports NotConfigured`() {
            // GIVEN
            val source = FakeGitViewPullRequestSource()
            source.listResult = GitViewPullRequestsResult.NotConfigured
            val model = viewModel(dataSource = FakeGitViewDataSource(), pullRequestSource = source)

            // WHEN
            model.toggleSidebarSection(section = SidebarSection.PULL_REQUESTS)

            // THEN
            model.state.value.pullRequests shouldBe SidebarPullRequestsState.NotConfigured
        }

        @Test
        fun `signInClicked - should open settings and then reload with Force`() {
            // GIVEN
            val events = mutableListOf<String>()
            val source = FakeGitViewPullRequestSource()
            source.listResult = GitViewPullRequestsResult.NotConfigured
            source.onListPullRequests = { events += "list" }
            val model = viewModel(
                dataSource = FakeGitViewDataSource(),
                pullRequestSource = source,
                openSettings = { events += "settings" }
            )
            model.toggleSidebarSection(section = SidebarSection.PULL_REQUESTS)

            // WHEN
            source.listResult = GitViewPullRequestsResult.Listed(
                result = PullRequestListResult.Success(pullRequests = listOf(openSummary(id = 1)))
            )
            model.signInClicked()

            // THEN
            assertSoftly {
                events shouldContainExactly listOf("list", "settings", "list")
                source.listCalls.last().refresh shouldBe PullRequestCacheRefresh.Force
                model.state.value.pullRequests.shouldBeInstanceOf<SidebarPullRequestsState.Loaded>()
            }
        }

        @Test
        fun `pull requests - should be Failed when the first load fails and keep the previous list as stale when a later load fails`() {
            // GIVEN
            val source = FakeGitViewPullRequestSource()
            source.listResult = GitViewPullRequestsResult.Listed(result = PullRequestListResult.Failed())
            val model = viewModel(dataSource = FakeGitViewDataSource(), pullRequestSource = source)

            // WHEN
            model.toggleSidebarSection(section = SidebarSection.PULL_REQUESTS)

            // THEN
            model.state.value.pullRequests shouldBe SidebarPullRequestsState.Failed

            // WHEN
            source.listResult = GitViewPullRequestsResult.Listed(
                result = PullRequestListResult.Success(pullRequests = listOf(openSummary(id = 1)))
            )
            model.onRefreshClicked()
            val loaded = model.state.value.pullRequests.shouldBeInstanceOf<SidebarPullRequestsState.Loaded>()
            source.listResult = GitViewPullRequestsResult.Listed(result = PullRequestListResult.Failed())
            model.onRefreshClicked()

            // THEN
            val afterFailure = model.state.value.pullRequests.shouldBeInstanceOf<SidebarPullRequestsState.Loaded>()
            assertSoftly {
                afterFailure.pullRequests shouldContainExactly loaded.pullRequests
                afterFailure.isStale shouldBe true
            }
        }

        @Test
        fun `pull requests - should mark the list stale for a StaleFallback result`() {
            // GIVEN
            val source = FakeGitViewPullRequestSource()
            source.listResult = GitViewPullRequestsResult.Listed(
                result = PullRequestListResult.Success(
                    pullRequests = listOf(openSummary(id = 1)),
                    source = PullRequestListSource.StaleFallback
                )
            )
            val model = viewModel(dataSource = FakeGitViewDataSource(), pullRequestSource = source)

            // WHEN
            model.toggleSidebarSection(section = SidebarSection.PULL_REQUESTS)

            // THEN
            val loaded = model.state.value.pullRequests.shouldBeInstanceOf<SidebarPullRequestsState.Loaded>()
            assertSoftly {
                loaded.pullRequests.map { pullRequest -> pullRequest.id } shouldContainExactly listOf(1L)
                loaded.isStale shouldBe true
            }
        }

        @Test
        fun `pull requests - should drop a slower older load`() {
            // GIVEN
            val firstGate = CompletableDeferred<Unit>()
            val secondGate = CompletableDeferred<Unit>()
            val source = FakeGitViewPullRequestSource()
            source.listResults += GitViewPullRequestsResult.Listed(
                result = PullRequestListResult.Success(pullRequests = listOf(openSummary(id = 1)))
            )
            source.listResults += GitViewPullRequestsResult.Listed(
                result = PullRequestListResult.Success(pullRequests = listOf(openSummary(id = 2)))
            )
            source.listGates += firstGate
            source.listGates += secondGate
            val model = viewModel(dataSource = FakeGitViewDataSource(), pullRequestSource = source)
            model.toggleSidebarSection(section = SidebarSection.PULL_REQUESTS)

            // WHEN
            model.onRefreshClicked()
            secondGate.complete(Unit)

            // THEN
            val second = model.state.value.pullRequests.shouldBeInstanceOf<SidebarPullRequestsState.Loaded>()
            second.pullRequests.map { pullRequest -> pullRequest.id } shouldContainExactly listOf(2L)

            // WHEN
            firstGate.complete(Unit)

            // THEN
            val afterFirst = model.state.value.pullRequests.shouldBeInstanceOf<SidebarPullRequestsState.Loaded>()
            afterFirst.pullRequests.map { pullRequest -> pullRequest.id } shouldContainExactly listOf(2L)
        }

        @Test
        fun `openPullRequest - should show spinner feedback for five seconds and clear it`() {
            // GIVEN
            val gate = CompletableDeferred<Unit>()
            val durations = mutableListOf<Duration>()
            val source = FakeGitViewPullRequestSource()
            val model = viewModel(
                dataSource = FakeGitViewDataSource(),
                pullRequestSource = source,
                openFeedbackDelay = { duration ->
                    durations += duration
                    gate.await()
                }
            )

            // WHEN
            model.openPullRequest(pullRequest = sidebarPullRequest(id = 839))

            // THEN
            assertSoftly {
                model.state.value.openingPullRequestId shouldBe 839
                durations shouldContainExactly listOf(GitViewViewModel.DEFAULT_OPEN_FEEDBACK_DURATION)
                GitViewViewModel.DEFAULT_OPEN_FEEDBACK_DURATION shouldBe 5.seconds
            }

            // WHEN
            gate.complete(Unit)

            // THEN
            model.state.value.openingPullRequestId.shouldBeNull()
        }

        @Test
        fun `openPullRequest - should restart the five-second feedback on another click`() {
            // GIVEN
            val firstGate = CompletableDeferred<Unit>()
            val secondGate = CompletableDeferred<Unit>()
            var feedbackCall = 0
            val source = FakeGitViewPullRequestSource()
            val model = viewModel(
                dataSource = FakeGitViewDataSource(),
                pullRequestSource = source,
                openFeedbackDelay = {
                    when (feedbackCall++) {
                        0 -> firstGate.await()
                        else -> secondGate.await()
                    }
                }
            )
            model.openPullRequest(pullRequest = sidebarPullRequest(id = 839))

            // WHEN
            model.openPullRequest(pullRequest = sidebarPullRequest(id = 840))

            // THEN
            model.state.value.openingPullRequestId shouldBe 840

            // WHEN
            firstGate.complete(Unit)

            // THEN
            model.state.value.openingPullRequestId shouldBe 840

            // WHEN
            secondGate.complete(Unit)

            // THEN
            model.state.value.openingPullRequestId.shouldBeNull()
        }

        @Test
        fun `openPullRequest - should open the pull request of the repository in its own work tree`() {
            // GIVEN
            val source = FakeGitViewPullRequestSource()
            val model = viewModel(dataSource = FakeGitViewDataSource(), pullRequestSource = source)

            // WHEN
            model.openPullRequest(pullRequest = sidebarPullRequest(id = 839))

            // THEN
            source.openCalls.single() shouldBe FakeGitViewPullRequestSource.OpenCall(
                workspace = "acme",
                repoSlug = "repo",
                prNumber = 839
            )
        }

        @Test
        fun `openPullRequest - should also call the opener for the current work tree pull request`() {
            // GIVEN
            val source = FakeGitViewPullRequestSource()
            val model = viewModel(dataSource = FakeGitViewDataSource(), pullRequestSource = source)
            model.state.value = model.state.value.copy(
                currentWorktree = CurrentWorktreeInfo(isLinkedWorktree = true, mainWorktreePath = null, pullRequestId = 839)
            )

            // WHEN
            model.openPullRequest(pullRequest = sidebarPullRequest(id = 839))

            // THEN
            source.openCalls.single().prNumber shouldBe 839
        }
    }

    @Nested
    inner class RemoteBranches {
        @Test
        fun `checkoutRemoteBranch - should create a local branch from the remote-tracking ref and check it out`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            val model = viewModel(dataSource = dataSource)

            // WHEN
            model.checkoutRemoteBranch(remote = "origin", branch = "feature/x")

            // THEN
            assertSoftly {
                dataSource.createBranchCalls shouldContainExactly listOf(
                    CreateBranchCall(name = "feature/x", startPoint = "refs/remotes/origin/feature/x", checkout = true)
                )
                model.state.value.branchCheckoutInProgress shouldBe false
                model.state.value.infoMessage shouldBe "switched to feature/x"
                model.state.value.errorMessage.shouldBeNull()
            }
        }

        @Test
        fun `deleteRemoteBranch - should delete the remote branch and show the info`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            val model = viewModel(dataSource = dataSource)

            // WHEN
            model.deleteRemoteBranch(target = RemoteBranchTarget(remote = "origin", branch = "feature/x"))

            // THEN
            assertSoftly {
                dataSource.deleteRemoteBranchCalls shouldContainExactly listOf("origin" to "feature/x")
                model.state.value.remoteBranchDeletionInProgress shouldBe false
                model.state.value.infoMessage shouldBe "deleted origin/feature/x"
                model.state.value.errorMessage.shouldBeNull()
            }
        }

        @Test
        fun `deleteRemoteBranch - should show the git error when the delete fails`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            dataSource.deleteRemoteBranchResult = GitViewResult.Failure(message = "remote rejected")
            val model = viewModel(dataSource = dataSource)

            // WHEN
            model.deleteRemoteBranch(target = RemoteBranchTarget(remote = "origin", branch = "feature/x"))

            // THEN
            assertSoftly {
                model.state.value.remoteBranchDeletionInProgress shouldBe false
                model.state.value.errorMessage shouldBe "remote rejected"
                model.state.value.infoMessage.shouldBeNull()
            }
        }

        @Test
        fun `copyBranchName - should pass the branch name to the clipboard seam`() {
            // GIVEN
            val copied = mutableListOf<String>()
            val model = viewModel(dataSource = FakeGitViewDataSource(), copyToClipboard = { text -> copied += text })

            // WHEN
            model.copyBranchName(branchName = "feature/x")

            // THEN
            copied shouldContainExactly listOf("feature/x")
        }
    }

    private fun openSummary(id: Long): PullRequestSummary {
        return PullRequestSummary(
            id = id,
            title = "Pull request $id",
            authorDisplayName = "Author",
            authorAvatarUrl = null,
            createdOn = Instant.parse("2026-01-01T00:00:00Z"),
            updatedOn = Instant.parse("2026-01-02T00:00:00Z"),
            sourceBranch = "feature/$id",
            destinationBranch = "main",
            commentCount = 0,
            webUrl = "https://example.test/pull-requests/$id",
            state = PullRequestState.Open,
            isDraft = false
        )
    }

    private fun sidebarPullRequest(id: Long): SidebarPullRequest {
        return SidebarPullRequest(
            id = id,
            title = "Pull request $id",
            updatedOn = Instant.parse("2026-01-02T00:00:00Z"),
            isDraft = false,
            webUrl = "https://example.test/pull-requests/$id"
        )
    }

    @Nested
    inner class AttachBranchToWorktree {
        private val events = mutableListOf<String>()
        private val dataSource = FakeGitViewDataSource().also { source -> source.eventLog = events }
        private val attacher = FakeGitViewWorktreeAttacher().also { fake -> fake.eventLog = events }
        private var workingTreeRefreshes = 0
        private val titles = mutableListOf<String>()

        private fun attachModel(confirmPermanentDelete: suspend (String) -> Boolean = { true }, source: FakeGitViewDataSource = dataSource): GitViewViewModel {
            return GitViewViewModel(
                repository = repository,
                dataSource = source,
                coroutineScope = CoroutineScope(Dispatchers.Unconfined),
                runOnEdt = { block -> block() },
                operationState = { GitOperationState.NONE },
                jumpTargetNotLoadedMessage = { "not loaded" },
                onWorkingTreeChanged = { workingTreeRefreshes++ },
                runInBackground = { title, block ->
                    titles += title
                    block()
                },
                worktreeAttacher = attacher,
                confirmPermanentDelete = confirmPermanentDelete
            )
        }

        private fun request(
            freeCurrentCheckout: FreeCheckoutTarget? = null,
            pruneFirst: Boolean = false,
            leftoverAction: LeftoverAction = LeftoverAction.NONE
        ): AttachWorktreeRequest {
            return AttachWorktreeRequest(
                branchName = "feat",
                worktreeName = "wt",
                worktreePath = Path.of("/tmp/.worktrees/repo--wt"),
                workTreeDirectory = Path.of("/tmp/.worktrees"),
                sourceCheckoutRoot = Path.of("/tmp/repo"),
                freeCurrentCheckout = freeCurrentCheckout,
                pruneFirst = pruneFirst,
                leftoverAction = leftoverAction
            )
        }

        @Test
        fun `attachBranchToWorktree - should add, open the window and show the attached message only in the banner`() {
            // GIVEN
            val model = attachModel()

            // WHEN
            model.attachBranchToWorktree(request = request())

            // THEN
            assertSoftly(model.state.value) {
                events shouldContainExactly listOf("add", "open")
                infoMessage shouldBe "attached feat to wt"
                errorMessage.shouldBeNull()
                worktreeAttachInProgress shouldBe false
                workingTreeRefreshes shouldBe 0
                titles shouldContainExactly listOf("attaching feat to a work tree")
                attacher.openCalls shouldContainExactly listOf("repo" to Path.of("/tmp/.worktrees/repo--wt"))
            }
        }

        @Test
        fun `attachBranchToWorktree - should switch this window to main before the add`() {
            // GIVEN
            val model = attachModel()

            // WHEN
            model.attachBranchToWorktree(request = request(freeCurrentCheckout = FreeCheckoutTarget.Branch(name = "main")))

            // THEN
            assertSoftly(model.state.value) {
                events shouldContainExactly listOf("checkout:main", "add", "open")
                infoMessage shouldBe "attached feat to wt, switched to main"
                workingTreeRefreshes shouldBe 1
            }
        }

        @Test
        fun `attachBranchToWorktree - should detach HEAD before the add when no main branch is available`() {
            // GIVEN
            val model = attachModel()

            // WHEN
            model.attachBranchToWorktree(request = request(freeCurrentCheckout = FreeCheckoutTarget.Detach))

            // THEN
            assertSoftly(model.state.value) {
                events shouldContainExactly listOf("checkoutDetached", "add", "open")
                dataSource.checkoutDetachedCalls shouldBe 1
                infoMessage shouldBe "attached feat to wt, detached HEAD"
            }
        }

        @Test
        fun `attachBranchToWorktree - should not move this window or add when the status shows work`() {
            // GIVEN a dirty checkout
            val source = FakeGitViewDataSource(statusEntries = listOf(testEntry("a.txt", untracked = true))).also { fake ->
                fake.eventLog = events
            }
            val model = attachModel(source = source)

            // WHEN
            model.attachBranchToWorktree(request = request(freeCurrentCheckout = FreeCheckoutTarget.Detach))

            // THEN
            assertSoftly(model.state.value) {
                errorMessage shouldBe "feat has uncommitted changes"
                events.shouldBeEmpty()
                worktreeAttachInProgress shouldBe false
            }
        }

        @Test
        fun `attachBranchToWorktree - should not move this window or add when the status cannot be read`() {
            // GIVEN
            val model = attachModel()
            dataSource.statusFailuresRemaining = 1

            // WHEN
            model.attachBranchToWorktree(request = request(freeCurrentCheckout = FreeCheckoutTarget.Branch(name = "main")))

            // THEN
            assertSoftly(model.state.value) {
                errorMessage shouldBe "status unavailable"
                events.shouldBeEmpty()
            }
        }

        @Test
        fun `attachBranchToWorktree - should not add when moving this window fails`() {
            // GIVEN
            dataSource.checkoutBranchResult = GitViewResult.Failure(message = "boom")
            val model = attachModel()

            // WHEN
            model.attachBranchToWorktree(request = request(freeCurrentCheckout = FreeCheckoutTarget.Branch(name = "main")))

            // THEN
            assertSoftly(model.state.value) {
                errorMessage shouldBe "failed: boom"
                events shouldContainExactly listOf("checkout:main")
                attacher.addRequests.shouldBeEmpty()
            }
        }

        @Test
        fun `attachBranchToWorktree - should prune before the add`() {
            // GIVEN
            val model = attachModel()

            // WHEN
            model.attachBranchToWorktree(request = request(pruneFirst = true))

            // THEN
            events shouldContainExactly listOf("prune", "add", "open")
        }

        @Test
        fun `attachBranchToWorktree - should stop when the prune fails`() {
            // GIVEN
            dataSource.pruneResult = GitViewResult.Failure(message = "prune failed")
            val model = attachModel()

            // WHEN
            model.attachBranchToWorktree(request = request(pruneFirst = true))

            // THEN
            assertSoftly(model.state.value) {
                errorMessage shouldBe "failed: prune failed"
                attacher.addRequests.shouldBeEmpty()
            }
        }

        @Test
        fun `attachBranchToWorktree - should retry once with permanent deletion after the user confirms`() {
            // GIVEN the Trash fails first, and this window must move first
            attacher.queuedResults += BranchWorktreeAddResult.TrashUnavailable(worktreePath = Path.of("/tmp/.worktrees/repo--wt"))
            val asked = mutableListOf<String>()
            val model = attachModel(confirmPermanentDelete = { name ->
                asked += name
                true
            })

            // WHEN
            model.attachBranchToWorktree(
                request = request(
                    freeCurrentCheckout = FreeCheckoutTarget.Branch(name = "main"),
                    leftoverAction = LeftoverAction.MOVE_TO_TRASH
                )
            )

            // THEN the add ran twice, the checkout once, and the retry deletes permanently
            assertSoftly(model.state.value) {
                asked shouldContainExactly listOf("wt")
                attacher.addRequests.map { added -> added.leftoverAction } shouldContainExactly
                    listOf(LeftoverAction.MOVE_TO_TRASH, LeftoverAction.DELETE_PERMANENTLY)
                dataSource.checkoutBranchCalls shouldContainExactly listOf("main")
                infoMessage shouldBe "attached feat to wt, switched to main"
            }
        }

        @Test
        fun `attachBranchToWorktree - should keep the folder and not add again when the user declines permanent deletion`() {
            // GIVEN
            attacher.queuedResults += BranchWorktreeAddResult.TrashUnavailable(worktreePath = Path.of("/tmp/.worktrees/repo--wt"))
            val model = attachModel(confirmPermanentDelete = { false })

            // WHEN
            model.attachBranchToWorktree(request = request(leftoverAction = LeftoverAction.MOVE_TO_TRASH))

            // THEN
            assertSoftly(model.state.value) {
                errorMessage shouldBe "trash declined"
                attacher.addRequests shouldHaveSize 1
                attacher.openCalls.shouldBeEmpty()
            }
        }

        @Test
        fun `attachBranchToWorktree - should map each failure to its message and open no window`() {
            // GIVEN every failing result with its message
            val worktreePath = Path.of("/tmp/.worktrees/repo--wt")
            val expected = listOf(
                BranchWorktreeAddResult.BranchCheckedOutElsewhere(output = "x") to "feat is checked out elsewhere",
                BranchWorktreeAddResult.PathAlreadyExists(worktreePath = worktreePath) to "wt already exists",
                BranchWorktreeAddResult.LeftoverNotRemovable(reason = LeftoverRefusal.REPOSITORY) to "wt not removable: REPOSITORY",
                BranchWorktreeAddResult.Failed(output = "$ git worktree add\nfatal: boom") to "failed: fatal: boom"
            )

            for ((result, message) in expected) {
                attacher.queuedResults += result
                val model = attachModel()

                // WHEN
                model.attachBranchToWorktree(request = request())

                // THEN
                assertSoftly(model.state.value) {
                    errorMessage shouldBe message
                    infoMessage.shouldBeNull()
                    attacher.openCalls.shouldBeEmpty()
                }
            }
        }

        @Test
        fun `attachBranchToWorktree - should report that the window could not be opened`() {
            // GIVEN
            attacher.openResult = false
            val model = attachModel()

            // WHEN
            model.attachBranchToWorktree(request = request())

            // THEN
            assertSoftly(model.state.value) {
                errorMessage shouldBe "could not open wt"
                infoMessage.shouldBeNull()
            }
        }

        @Test
        fun `attachBranchToWorktree - should ignore a second request while one runs`() {
            // GIVEN an add that is held open
            val gate = CompletableDeferred<Unit>()
            attacher.addGate = gate
            val model = attachModel()

            // WHEN
            model.attachBranchToWorktree(request = request())
            model.attachBranchToWorktree(request = request())
            val runningWhileHeld = model.state.value.worktreeAttachInProgress
            gate.complete(Unit)

            // THEN
            assertSoftly {
                runningWhileHeld shouldBe true
                attacher.addRequests shouldHaveSize 1
                model.state.value.worktreeAttachInProgress shouldBe false
            }
        }
    }

    @Nested
    inner class DetachBranchFromWorktree {
        private val events = mutableListOf<String>()
        private val dataSource = FakeGitViewDataSource().also { source -> source.eventLog = events }
        private val attacher = FakeGitViewWorktreeAttacher().also { fake -> fake.eventLog = events }
        private val notifications = mutableListOf<Triple<String, String, Boolean>>()
        private val titles = mutableListOf<String>()
        private var projectDisposed = false
        private val linked = WorktreeLocation(
            path = Path.of("/tmp/worktrees/feat-wt"),
            isMainWorktree = false,
            pullRequestId = null,
            isMissing = false,
            isGitLocked = false
        )
        private val missing = linked.copy(path = Path.of("/tmp/worktrees/feat-gone"), isMissing = true)

        private fun detachModel(
            source: FakeGitViewDataSource = dataSource,
            coroutineScope: CoroutineScope = CoroutineScope(Dispatchers.Unconfined),
            runInBackground: suspend (String, suspend () -> Unit) -> Unit = { title, block ->
                titles += title
                block()
            }
        ): GitViewViewModel {
            return GitViewViewModel(
                repository = repository,
                dataSource = source,
                coroutineScope = coroutineScope,
                runOnEdt = { block -> block() },
                operationState = { GitOperationState.NONE },
                jumpTargetNotLoadedMessage = { "not loaded" },
                runInBackground = runInBackground,
                worktreeAttacher = attacher,
                isProjectDisposed = { projectDisposed },
                notifyWorktreeDetach = { title, message, error ->
                    notifications += Triple(title, message, error)
                }
            )
        }

        private fun request(
            worktrees: List<WorktreeLocation> = listOf(linked),
            pruneOnly: Boolean = false,
            closesCurrentWindow: Boolean = false,
            currentWorktreePath: Path? = null
        ): DetachWorktreeRequest {
            return DetachWorktreeRequest(
                branchName = "feat",
                worktrees = worktrees,
                workTreeDirectory = Path.of("/tmp/.worktrees"),
                sourceCheckoutRoot = Path.of("/tmp/repo"),
                currentWorktreePath = currentWorktreePath,
                closesCurrentWindow = closesCurrentWindow,
                pruneOnly = pruneOnly
            )
        }

        @Test
        fun `detachBranchFromWorktree - should stash, remove and show the detached message`() {
            // GIVEN a clean present work tree
            val model = detachModel()

            // WHEN
            model.detachBranchFromWorktree(request = request())

            // THEN
            assertSoftly(model.state.value) {
                events shouldContainExactly listOf("stash", "remove")
                attacher.stashRequests shouldContainExactly listOf(
                    linked.path to detachStashMessage(branchName = "feat")
                )
                attacher.removeCalls shouldContainExactly listOf(
                    RemoveBranchWorktreeCall(
                        sourceCheckoutRoot = Path.of("/tmp/repo"),
                        worktreePath = linked.path,
                        workTreeDirectory = Path.of("/tmp/.worktrees"),
                        closeWindow = false
                    )
                )
                dataSource.pruneCalls shouldBe 0
                infoMessage shouldBe "detached feat from feat-wt"
                errorMessage.shouldBeNull()
                worktreeDetachInProgress shouldBe false
                titles shouldContainExactly listOf("detaching feat from its work tree")
            }
        }

        @Test
        fun `detachBranchFromWorktree - should mention the stash when changes were saved`() {
            // GIVEN
            attacher.stashResults += StashOutcome.Stashed
            val model = detachModel()

            // WHEN
            model.detachBranchFromWorktree(request = request())

            // THEN
            assertSoftly(model.state.value) {
                infoMessage shouldBe "detached feat from feat-wt; uncommitted changes were stashed"
                errorMessage.shouldBeNull()
            }
        }

        @Test
        fun `detachBranchFromWorktree - should unlock a locked work tree before stashing and removing`() {
            // GIVEN
            val locked = linked.copy(isGitLocked = true)
            val model = detachModel()

            // WHEN
            model.detachBranchFromWorktree(request = request(worktrees = listOf(locked)))

            // THEN
            assertSoftly {
                events shouldContainExactly listOf("unlock", "stash", "remove")
                attacher.unlockRequests shouldContainExactly listOf(Path.of("/tmp/repo") to locked.path)
                attacher.removeCalls.single().worktreePath shouldBe locked.path
                model.state.value.infoMessage shouldBe "detached feat from feat-wt"
            }
        }

        @Test
        fun `detachBranchFromWorktree - should only prune when every holder is missing`() {
            // GIVEN
            val model = detachModel()

            // WHEN
            model.detachBranchFromWorktree(request = request(worktrees = listOf(missing), pruneOnly = true))

            // THEN
            assertSoftly {
                events shouldContainExactly listOf("prune")
                dataSource.pruneCalls shouldBe 1
                attacher.removeCalls.shouldBeEmpty()
                attacher.stashRequests.shouldBeEmpty()
                model.state.value.infoMessage shouldBe "removed the stale work tree registration of feat"
                model.state.value.errorMessage.shouldBeNull()
            }
        }

        @Test
        fun `detachBranchFromWorktree - should unlock a locked missing registration before pruning`() {
            // GIVEN
            val lockedMissing = missing.copy(isGitLocked = true)
            val model = detachModel()

            // WHEN
            model.detachBranchFromWorktree(
                request = request(worktrees = listOf(lockedMissing), pruneOnly = true)
            )

            // THEN
            assertSoftly {
                events shouldContainExactly listOf("unlock", "prune")
                attacher.unlockRequests shouldContainExactly listOf(Path.of("/tmp/repo") to lockedMissing.path)
            }
        }

        @Test
        fun `detachBranchFromWorktree - should remove present holders while the service prunes missing ones`() {
            // GIVEN
            val model = detachModel()

            // WHEN
            model.detachBranchFromWorktree(request = request(worktrees = listOf(missing, linked)))

            // THEN
            assertSoftly {
                attacher.stashRequests.map { (path, _) -> path } shouldContainExactly listOf(linked.path)
                attacher.removeCalls.map { call -> call.worktreePath } shouldContainExactly listOf(linked.path)
                model.state.value.infoMessage shouldBe "detached feat from feat-wt"
            }
        }

        @Test
        fun `detachBranchFromWorktree - should stop before removing when the stash fails`() {
            // GIVEN
            attacher.stashResults += StashOutcome.Failed(output = "fatal: stash failed")
            val model = detachModel()

            // WHEN
            model.detachBranchFromWorktree(request = request())

            // THEN
            assertSoftly(model.state.value) {
                errorMessage shouldBe "failed: fatal: stash failed"
                infoMessage.shouldBeNull()
                attacher.removeCalls.shouldBeEmpty()
                worktreeDetachInProgress shouldBe false
            }
        }

        @Test
        fun `detachBranchFromWorktree - should stop before stashing when unlocking fails`() {
            // GIVEN
            val locked = linked.copy(isGitLocked = true)
            attacher.unlockResults += WorktreeRemovalResult.Failed(output = "fatal: unlock failed")
            val model = detachModel()

            // WHEN
            model.detachBranchFromWorktree(request = request(worktrees = listOf(locked)))

            // THEN
            assertSoftly(model.state.value) {
                errorMessage shouldBe "failed: fatal: unlock failed"
                attacher.stashRequests.shouldBeEmpty()
                attacher.removeCalls.shouldBeEmpty()
            }
        }

        @Test
        fun `detachBranchFromWorktree - should show the git error when removal fails`() {
            // GIVEN
            attacher.removeResults += WorktreeRemovalResult.Failed(output = "fatal: dirty work tree")
            val model = detachModel()

            // WHEN
            model.detachBranchFromWorktree(request = request())

            // THEN
            assertSoftly(model.state.value) {
                errorMessage shouldBe "failed: fatal: dirty work tree"
                infoMessage.shouldBeNull()
                worktreeDetachInProgress shouldBe false
            }
        }

        @Test
        fun `detachBranchFromWorktree - should show a prune failure`() {
            // GIVEN
            dataSource.pruneResult = GitViewResult.Failure(message = "prune failed")
            val model = detachModel()

            // WHEN
            model.detachBranchFromWorktree(request = request(worktrees = listOf(missing), pruneOnly = true))

            // THEN
            assertSoftly(model.state.value) {
                errorMessage shouldBe "failed: prune failed"
                infoMessage.shouldBeNull()
                attacher.removeCalls.shouldBeEmpty()
            }
        }

        @Test
        fun `detachBranchFromWorktree - should report a work tree window that could not be closed`() {
            // GIVEN
            attacher.removeResults += WorktreeRemovalResult.Failed(output = WORKTREE_WINDOW_CLOSE_FAILED)
            val model = detachModel()

            // WHEN
            model.detachBranchFromWorktree(request = request(closesCurrentWindow = true))

            // THEN
            assertSoftly(model.state.value) {
                errorMessage shouldBe "failed: $WORKTREE_WINDOW_CLOSE_FAILED"
                infoMessage.shouldBeNull()
                worktreeDetachInProgress shouldBe false
            }
        }

        @Test
        fun `detachBranchFromWorktree - should use a balloon when this window closed`() {
            // GIVEN
            projectDisposed = true
            val model = detachModel()

            // WHEN
            model.detachBranchFromWorktree(
                request = request(
                    closesCurrentWindow = true,
                    currentWorktreePath = linked.path
                )
            )

            // THEN
            assertSoftly {
                notifications shouldContainExactly listOf(
                    Triple(
                        "Detach from Work Tree",
                        "detached feat from feat-wt",
                        false
                    )
                )
                model.state.value.infoMessage.shouldBeNull()
                attacher.removeCalls.single().closeWindow shouldBe true
            }
        }

        @Test
        fun `detachBranchFromWorktree - should ignore a second request while one runs`() {
            // GIVEN a removal that is held open
            val gate = CompletableDeferred<Unit>()
            attacher.removeGate = gate
            val model = detachModel()

            // WHEN
            model.detachBranchFromWorktree(request = request())
            model.detachBranchFromWorktree(request = request())
            val runningWhileHeld = model.state.value.worktreeDetachInProgress
            gate.complete(Unit)

            // THEN
            assertSoftly {
                runningWhileHeld shouldBe true
                attacher.removeCalls shouldHaveSize 1
                model.state.value.worktreeDetachInProgress shouldBe false
            }
        }

        @Test
        fun `detachBranchFromWorktree - should clear the flag and show the cancelled message on cancellation`() {
            // GIVEN a background task that is held open until its scope is cancelled
            val scope = CoroutineScope(Dispatchers.Unconfined)
            val gate = CompletableDeferred<Unit>()
            val model = detachModel(
                coroutineScope = scope,
                runInBackground = { _, _ -> gate.await() }
            )

            // WHEN
            model.detachBranchFromWorktree(request = request())
            val runningWhileHeld = model.state.value.worktreeDetachInProgress
            scope.cancel()

            // THEN
            assertSoftly {
                runningWhileHeld shouldBe true
                model.state.value.worktreeDetachInProgress shouldBe false
                model.state.value.infoMessage shouldBe "detach cancelled"
                model.state.value.errorMessage.shouldBeNull()
                attacher.removeCalls.shouldBeEmpty()
            }
        }
    }

    @Nested
    inner class OpenWorktreeInAnotherWindow {
        private val attacher = FakeGitViewWorktreeAttacher()
        private val source = FakeGitViewPullRequestSource()
        private val openFeedbackGate = CompletableDeferred<Unit>()
        private val linkedPath = Path.of("/tmp/.worktrees/repo--feature-test1")

        private fun model(
            repository: GitViewRepository = this@GitViewViewModelTest.repository,
            openFeedbackDelay: suspend (Duration) -> Unit = {}
        ): GitViewViewModel {
            return GitViewViewModel(
                repository = repository,
                dataSource = FakeGitViewDataSource(),
                coroutineScope = CoroutineScope(Dispatchers.Unconfined),
                runOnEdt = { block -> block() },
                operationState = { GitOperationState.NONE },
                jumpTargetNotLoadedMessage = { "not loaded" },
                worktreeAttacher = attacher,
                pullRequestSource = source,
                openFeedbackDelay = openFeedbackDelay
            )
        }

        private fun node(
            path: Path,
            isMain: Boolean = false,
            pullRequestId: Long? = null,
            isCurrent: Boolean = false,
            isBare: Boolean = false,
            isPrunable: Boolean = false
        ): LocalWorktreeNode {
            return LocalWorktreeNode(
                location = WorktreeLocation(
                    path = path,
                    isMainWorktree = isMain,
                    pullRequestId = pullRequestId,
                    isMissing = isPrunable,
                    isGitLocked = false
                ),
                folderName = path.fileName.toString(),
                isCurrent = isCurrent,
                isBare = isBare,
                detachedHash = null,
                branches = emptyList()
            )
        }

        @Test
        fun `openWorktreeInAnotherWindow - should open a branch work tree window through the attacher`() {
            // GIVEN
            val model = model()

            // WHEN
            model.openWorktreeInAnotherWindow(node = node(path = linkedPath))

            // THEN
            assertSoftly {
                attacher.openCalls shouldContainExactly listOf("repo" to linkedPath)
                source.openCalls.shouldBeEmpty()
                model.state.value.worktreeWindowOpeningPaths.shouldBeEmpty()
                model.state.value.errorMessage.shouldBeNull()
            }
        }

        @Test
        fun `openWorktreeInAnotherWindow - should open the main checkout from a linked work tree window`() {
            // GIVEN
            val model = model()
            val mainPath = Path.of("/tmp/repo")

            // WHEN
            model.openWorktreeInAnotherWindow(node = node(path = mainPath, isMain = true))

            // THEN
            assertSoftly {
                attacher.openCalls shouldContainExactly listOf("repo" to mainPath)
                model.state.value.errorMessage.shouldBeNull()
            }
        }

        @Test
        fun `openWorktreeInAnotherWindow - should open a PR work tree through the pull request flow`() {
            // GIVEN
            val model = model(openFeedbackDelay = { openFeedbackGate.await() })

            // WHEN
            model.openWorktreeInAnotherWindow(
                node = node(path = Path.of("/tmp/.worktrees/repo--pr-9"), pullRequestId = 9)
            )

            // THEN
            assertSoftly {
                source.openCalls shouldContainExactly listOf(
                    FakeGitViewPullRequestSource.OpenCall(workspace = "acme", repoSlug = "repo", prNumber = 9)
                )
                attacher.openCalls.shouldBeEmpty()
                model.state.value.openingPullRequestId shouldBe 9
            }

            // WHEN
            openFeedbackGate.complete(Unit)

            // THEN
            model.state.value.openingPullRequestId.shouldBeNull()
        }

        @Test
        fun `openWorktreeInAnotherWindow - should fall back to a plain window for a PR work tree without Bitbucket coordinates`() {
            // GIVEN
            val model = model(repository = GitViewRepository(root = Path.of("/tmp/repo")))
            val pullRequestPath = Path.of("/tmp/.worktrees/repo--pr-9")

            // WHEN
            model.openWorktreeInAnotherWindow(node = node(path = pullRequestPath, pullRequestId = 9))

            // THEN
            assertSoftly {
                attacher.openCalls shouldContainExactly listOf("repo" to pullRequestPath)
                source.openCalls.shouldBeEmpty()
            }
        }

        @Test
        fun `openWorktreeInAnotherWindow - should show the open failed message when the window cannot be opened`() {
            // GIVEN
            val model = model()
            attacher.openResult = false

            // WHEN
            model.openWorktreeInAnotherWindow(node = node(path = linkedPath))

            // THEN
            assertSoftly {
                model.state.value.errorMessage shouldBe "could not open repo--feature-test1"
                model.state.value.worktreeWindowOpeningPaths.shouldBeEmpty()
            }
        }

        @Test
        fun `openWorktreeInAnotherWindow - should do nothing for the current, bare or missing work tree`() {
            // GIVEN
            val model = model()

            // WHEN
            model.openWorktreeInAnotherWindow(node = node(path = linkedPath, isCurrent = true))
            model.openWorktreeInAnotherWindow(node = node(path = linkedPath, isBare = true))
            model.openWorktreeInAnotherWindow(node = node(path = linkedPath, isPrunable = true))

            // THEN
            attacher.openCalls.shouldBeEmpty()
        }

        @Test
        fun `openWorktreeInAnotherWindow - should do nothing while a detach or prune runs`() {
            // GIVEN
            val model = model()

            // WHEN
            model.state.value = model.state.value.copy(worktreeDetachInProgress = true)
            model.openWorktreeInAnotherWindow(node = node(path = linkedPath))
            model.state.value = model.state.value.copy(worktreeDetachInProgress = false, pruneInProgress = true)
            model.openWorktreeInAnotherWindow(node = node(path = linkedPath))

            // THEN
            attacher.openCalls.shouldBeEmpty()
        }

        @Test
        fun `openWorktreeInAnotherWindow - should ignore a second request while the window is being opened`() {
            // GIVEN
            val model = model()
            val gate = CompletableDeferred<Unit>()
            attacher.openGate = gate

            // WHEN
            model.openWorktreeInAnotherWindow(node = node(path = linkedPath))
            val pathsWhileOpening = model.state.value.worktreeWindowOpeningPaths
            model.openWorktreeInAnotherWindow(node = node(path = linkedPath))

            // THEN
            assertSoftly {
                pathsWhileOpening shouldContainExactly setOf(linkedPath.toString())
                attacher.openCalls.shouldBeEmpty()
            }

            // WHEN
            gate.complete(Unit)

            // THEN
            assertSoftly {
                attacher.openCalls shouldContainExactly listOf("repo" to linkedPath)
                model.state.value.worktreeWindowOpeningPaths.shouldBeEmpty()
                model.state.value.errorMessage.shouldBeNull()
            }
        }
    }

    @Nested
    inner class FileHunks {
        private val hunk = GitDiffHunk(
            oldStart = 1,
            oldCount = 2,
            newStart = 1,
            newCount = 2,
            heading = "",
            lines = listOf(
                GitDiffLine(kind = GitDiffLineKind.REMOVED, raw = "old", text = "old"),
                GitDiffLine(kind = GitDiffLineKind.ADDED, raw = "new", text = "new")
            )
        )
        private val unstagedDiff = GitFileDiff(hunks = listOf(hunk))
        private val stagedDiff = GitFileDiff(
            hunks = listOf(
                GitDiffHunk(oldStart = 5, oldCount = 1, newStart = 5, newCount = 1, heading = "", lines = emptyList())
            )
        )

        private fun source(vararg entries: com.github.fnunezkanut.bbcloud.git.view.GitStatusEntry): FakeGitViewDataSource {
            return FakeGitViewDataSource(statusEntries = entries.toList())
        }

        @Test
        fun `refresh - should load both sides of a partially staged file`() {
            // GIVEN
            val dataSource = source(testEntry("a", index = 'M', workTree = 'M'))
            dataSource.fileDiffResults["a" to false] = GitViewResult.Success(value = unstagedDiff)
            dataSource.fileDiffResults["a" to true] = GitViewResult.Success(value = stagedDiff)
            val model = viewModel(dataSource = dataSource)

            // WHEN
            model.refresh()

            // THEN
            assertSoftly(model.state.value.fileHunks) {
                this.shouldBeInstanceOf<FileHunksState.Loaded>()
                path shouldBe "a"
                this.unstaged shouldBe unstagedDiff
                this.staged shouldBe stagedDiff
                reloading shouldBe false
            }
            dataSource.fileDiffCalls shouldContainExactly listOf(
                Triple("a", null, false),
                Triple("a", null, true)
            )
        }

        @Test
        fun `selectStatusFile - should load an untracked file as a new-file diff`() {
            // GIVEN
            val dataSource = source(testEntry("a"), testEntry("b", untracked = true))
            dataSource.untrackedDiffResult = GitViewResult.Success(value = GitFileDiff(isNewFile = true))
            val model = viewModel(dataSource = dataSource)
            model.refresh()

            // WHEN
            model.selectStatusFile(path = "b")

            // THEN
            assertSoftly {
                dataSource.untrackedDiffCalls shouldContainExactly listOf("b")
                model.state.value.fileHunks.shouldBeInstanceOf<FileHunksState.Loaded>().unstaged?.isNewFile shouldBe true
            }
        }

        @Test
        fun `highlightCommit - should clear the hunks`() {
            // GIVEN
            val model = viewModel(dataSource = source(testEntry("a")))
            model.refresh()

            // WHEN
            model.highlightCommit(hash = "c0")

            // THEN
            model.state.value.fileHunks shouldBe FileHunksState.None
        }

        @Test
        fun `selectWorkingTree - should load the selected file hunks again`() {
            // GIVEN
            val model = viewModel(dataSource = source(testEntry("a")))
            model.refresh()
            model.highlightCommit(hash = "c0")

            // WHEN
            model.selectWorkingTree()

            // THEN
            model.state.value.fileHunks.shouldBeInstanceOf<FileHunksState.Loaded>().path shouldBe "a"
        }

        @Test
        fun `stale load - should be dropped after the selection moved`() {
            // GIVEN
            val gate = CompletableDeferred<Unit>()
            val dataSource = source(testEntry("a", index = 'M', workTree = '.'), testEntry("b"))
            dataSource.fileDiffResults["a" to false] = GitViewResult.Success(value = unstagedDiff)
            dataSource.fileDiffResults["b" to false] = GitViewResult.Success(value = stagedDiff)
            dataSource.fileDiffGate = gate
            val model = viewModel(dataSource = dataSource)
            model.refresh()
            dataSource.fileDiffGate = null
            model.selectStatusFile(path = "b")
            model.state.value.fileHunks.shouldBeInstanceOf<FileHunksState.Loaded>().path shouldBe "b"

            // WHEN
            gate.complete(Unit)

            // THEN
            val loaded = model.state.value.fileHunks.shouldBeInstanceOf<FileHunksState.Loaded>()
            assertSoftly {
                loaded.path shouldBe "b"
                loaded.unstaged shouldBe stagedDiff
            }
        }

        @Test
        fun `refresh - should keep the current hunks while reloading`() {
            // GIVEN
            val dataSource = source(testEntry("a"))
            dataSource.fileDiffResults["a" to false] = GitViewResult.Success(value = unstagedDiff)
            val model = viewModel(dataSource = dataSource)
            model.refresh()
            val gate = CompletableDeferred<Unit>()
            dataSource.fileDiffGate = gate
            val replacement = GitFileDiff(hunks = emptyList())
            dataSource.fileDiffResults["a" to false] = GitViewResult.Success(value = replacement)

            // WHEN
            model.refresh()

            // THEN
            val reloading = model.state.value.fileHunks.shouldBeInstanceOf<FileHunksState.Loaded>()
            assertSoftly {
                reloading.reloading shouldBe true
                reloading.unstaged shouldBe unstagedDiff
            }

            // WHEN
            gate.complete(Unit)

            // THEN
            val loaded = model.state.value.fileHunks.shouldBeInstanceOf<FileHunksState.Loaded>()
            assertSoftly {
                loaded.reloading shouldBe false
                loaded.unstaged shouldBe replacement
            }
        }

        @Test
        fun `stage hunk - should call the data source, show no message and refresh`() {
            // GIVEN
            val dataSource = source(testEntry("a"))
            dataSource.fileDiffResults["a" to false] = GitViewResult.Success(value = unstagedDiff)
            val model = viewModel(dataSource = dataSource)
            model.refresh()
            val loadsBefore = dataSource.statusLoads

            // WHEN
            model.stageHunk(path = "a", hunk = hunk)

            // THEN
            assertSoftly {
                dataSource.stageHunkCalls shouldContainExactly listOf("a" to hunk)
                dataSource.statusLoads shouldBe loadsBefore + 1
                model.state.value.stagingInProgress shouldBe false
                model.state.value.infoMessage.shouldBeNull()
                model.state.value.errorMessage.shouldBeNull()
            }
        }

        @Test
        fun `stage hunk - should show the changed message`() {
            // GIVEN
            val dataSource = source(testEntry("a"))
            dataSource.stageHunkResult = GitViewResult.Success(value = HunkWriteOutcome.Changed)
            val model = viewModel(dataSource = dataSource)
            model.refresh()

            // WHEN
            model.stageHunk(path = "a", hunk = hunk)

            // THEN
            model.state.value.infoMessage shouldBe "the file changed, so the hunks were reloaded; try again"
        }

        @Test
        fun `unstage hunk - should show the error`() {
            // GIVEN
            val dataSource = source(testEntry("a", index = 'M', workTree = '.'))
            dataSource.fileDiffResults["a" to true] = GitViewResult.Success(value = stagedDiff)
            dataSource.unstageHunkResult = GitViewResult.Failure(message = "fatal: boom")
            val model = viewModel(dataSource = dataSource)
            model.refresh()

            // WHEN
            model.unstageHunk(path = "a", hunk = hunk)

            // THEN
            assertSoftly {
                dataSource.unstageHunkCalls shouldContainExactly listOf(Triple("a", null, hunk))
                model.state.value.errorMessage shouldBe "fatal: boom"
                model.state.value.stagingInProgress shouldBe false
            }
        }

        @Test
        fun `discard hunk - should call the working tree callback and refresh the repository`() {
            // GIVEN
            val dataSource = source(testEntry("a"))
            dataSource.fileDiffResults["a" to false] = GitViewResult.Success(value = unstagedDiff)
            val discarded = mutableListOf<Pair<String, GitDiffHunk>>()
            var workingTreeChanges = 0
            val model = viewModel(
                dataSource = dataSource,
                onWorkingTreeChanged = { workingTreeChanges++ },
                discardHunkInWorkingTree = { path, discardedHunk ->
                    discarded += path to discardedHunk
                    GitViewResult.Success(value = HunkWriteOutcome.Applied)
                }
            )
            model.refresh()

            // WHEN
            model.discardHunk(path = "a", hunk = hunk)

            // THEN
            assertSoftly {
                discarded shouldContainExactly listOf("a" to hunk)
                workingTreeChanges shouldBe 1
                model.state.value.infoMessage.shouldBeNull()
            }
        }

        @Test
        fun `discard hunk - should skip the callback when the hunk is gone`() {
            // GIVEN
            val dataSource = source(testEntry("a"))
            dataSource.fileDiffResults["a" to false] = GitViewResult.Success(value = unstagedDiff)
            var calls = 0
            val model = viewModel(
                dataSource = dataSource,
                discardHunkInWorkingTree = { _, _ ->
                    calls++
                    GitViewResult.Success(value = HunkWriteOutcome.Applied)
                }
            )
            model.refresh()
            dataSource.fileDiffResults["a" to false] = GitViewResult.Success(value = GitFileDiff.EMPTY)

            // WHEN
            model.discardHunk(path = "a", hunk = hunk)

            // THEN
            assertSoftly {
                calls shouldBe 0
                model.state.value.infoMessage shouldBe "the file changed, so the hunks were reloaded; try again"
            }
        }

        @Test
        fun `hunk writes - should be ignored while another write runs`() {
            // GIVEN
            val dataSource = source(testEntry("a"))
            val model = viewModel(dataSource = dataSource)
            model.refresh()
            model.state.value = model.state.value.copy(stagingInProgress = true)

            // WHEN
            model.stageHunk(path = "a", hunk = hunk)
            model.unstageHunk(path = "a", hunk = hunk)
            model.discardHunk(path = "a", hunk = hunk)

            // THEN
            assertSoftly {
                dataSource.stageHunkCalls.shouldBeEmpty()
                dataSource.unstageHunkCalls.shouldBeEmpty()
                dataSource.statusLoads shouldBe 1
            }
        }

        @Test
        fun `file actions - should stage and unstage the whole file`() {
            // GIVEN
            val dataSource = source(testEntry("a"))
            val model = viewModel(dataSource = dataSource)
            model.refresh()

            // WHEN
            model.stageFile(path = "a")

            // THEN
            dataSource.stageCalls shouldContainExactly listOf(listOf("a"))

            // WHEN
            model.unstageFile(path = "a")

            // THEN
            dataSource.unstageCalls shouldContainExactly listOf(listOf("a") to false)
        }
    }

    @Nested
    inner class CommitRangeSelection {
        @Test
        fun `extendCommitSelection - should behave like a plain highlight without an anchor`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource(allCommits = chain(count = 4))
            val model = viewModel(dataSource = dataSource, pageSize = 4)
            model.refresh()

            // WHEN
            model.extendCommitSelection(hash = "c2")

            // THEN
            model.state.value.highlightedCommitHash shouldBe "c2"
            model.state.value.commitSelectionAnchorHash shouldBe "c2"
            selectedCommits(state = model.state.value).map { commit -> commit.hash } shouldContainExactly listOf("c2")
        }

        @Test
        fun `extendCommitSelection - should select a range and hide the commit detail`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource(allCommits = chain(count = 4))
            val model = viewModel(dataSource = dataSource, pageSize = 4)
            model.refresh()
            model.highlightCommit(hash = "c2")
            dataSource.commitDetailRequests.clear()

            // WHEN
            model.extendCommitSelection(hash = "c0")

            // THEN
            assertSoftly {
                model.state.value.commitSelectionAnchorHash shouldBe "c2"
                selectedCommits(state = model.state.value).map { commit -> commit.hash } shouldContainExactly
                    listOf("c0", "c1", "c2")
                dataSource.commitDetailRequests.shouldBeEmpty()
                multiCommitSelectionVisible(state = model.state.value) shouldBe true
                commitDetailVisible(state = model.state.value) shouldBe false
            }
        }

        @Test
        fun `extendCommitSelection - should load the detail again when the range collapses to the anchor`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource(allCommits = chain(count = 4))
            val model = viewModel(dataSource = dataSource, pageSize = 4)
            model.refresh()
            model.highlightCommit(hash = "c2")
            model.extendCommitSelection(hash = "c0")

            // WHEN
            model.extendCommitSelection(hash = "c2")

            // THEN
            selectedCommits(state = model.state.value).map { commit -> commit.hash } shouldContainExactly listOf("c2")
            model.state.value.commitDetail shouldBe CommitDetailState.Loaded(
                hash = "c2",
                detail = GitCommitDetail(message = "message", files = emptyList())
            )
        }

        @Test
        fun `selectWorkingTree - should clear the anchor`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource(allCommits = chain(count = 4))
            val model = viewModel(dataSource = dataSource, pageSize = 4)
            model.refresh()
            model.highlightCommit(hash = "c2")
            model.extendCommitSelection(hash = "c0")

            // WHEN
            model.selectWorkingTree()

            // THEN
            model.state.value.commitSelectionAnchorHash shouldBe null
            selectedCommits(state = model.state.value).shouldBeEmpty()
        }

        @Test
        fun `refresh - should collapse the range to the surviving lead when the anchor disappears`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource(allCommits = chain(count = 4))
            val model = viewModel(dataSource = dataSource, pageSize = 4)
            model.refresh()
            model.highlightCommit(hash = "c2")
            model.extendCommitSelection(hash = "c0")
            dataSource.allCommits = listOf(testCommit("c0", "c1"), testCommit("c1", "c3"), testCommit("c3"))

            // WHEN
            model.refresh()

            // THEN
            assertSoftly {
                model.state.value.highlightedCommitHash shouldBe "c0"
                model.state.value.commitSelectionAnchorHash shouldBe "c0"
                selectedCommits(state = model.state.value).map { commit -> commit.hash } shouldContainExactly listOf("c0")
            }
        }
    }

    @Nested
    inner class Squash {
        @Test
        fun `prepareSquash - should combine messages oldest first and classify refs`() {
            runBlocking {
                // GIVEN
                val dataSource = FakeGitViewDataSource()
                dataSource.loadCommitMessagesResult = GitViewResult.Success(
                    value = mapOf("c2" to "Newest", "c3" to "Oldest")
                )
                dataSource.refsContainingResult = GitViewResult.Success(
                    value = listOf(
                        GitContainingRef(fullName = "refs/heads/feature/x", targetHash = "c0", annotatedTag = false),
                        GitContainingRef(fullName = "refs/remotes/origin/feature/x", targetHash = "c3", annotatedTag = false)
                    )
                )
                val model = selectedModel(dataSource = dataSource)
                val plan = readyPlan(model = model)

                // WHEN
                val preparation = model.prepareSquash(plan = plan)

                // THEN
                val loaded = preparation as SquashPreparation.Loaded
                loaded.message shouldBe "Oldest\n\nNewest"
                loaded.impact.upstream?.label shouldBe "origin/feature/x"
                loaded.impact.upstreamContainsCommits shouldBe true
                dataSource.loadCommitMessagesCalls.single() shouldContainExactly listOf("c2", "c3")
                dataSource.refsContainingCalls.single() shouldBe "c3"
            }
        }

        @Test
        fun `squashCommits - should squash locally without pushing`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            val model = selectedModel(dataSource = dataSource)
            val plan = readyPlan(model = model)

            // WHEN
            model.squashCommits(request = SquashRequest(plan = plan, message = "Combined", forcePush = null, moveTags = emptyList()))

            // THEN
            val call = dataSource.squashCalls.single()
            call.branch shouldBe "feature/x"
            call.expectedTipHash shouldBe "c0"
            call.newestHash shouldBe "c2"
            call.oldestHash shouldBe "c3"
            call.baseHash shouldBe "c4"
            call.message shouldBe "Combined"
            dataSource.forcePushCalls.shouldBeEmpty()
            dataSource.fetchRemoteBranchTipCalls.shouldBeEmpty()
            model.state.value.squashInProgress shouldBe false
            model.state.value.infoMessage shouldBe "squashed 2 commits into squashe"
        }

        @Test
        fun `squashCommits - should fetch verify and force push with the fetched lease`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            dataSource.fetchRemoteBranchTipResult = GitViewResult.Success(value = "remoteTip")
            dataSource.mergeBaseResult = GitViewResult.Success(value = "remoteTip")
            dataSource.forcePushResult = GitViewResult.Success(
                value = GitPushRefStatus(localBranch = "feature/x", accepted = true, upToDate = false, summary = "forced")
            )
            val model = selectedModel(dataSource = dataSource)
            val plan = readyPlan(model = model)
            val target = PushTarget(remote = "origin", branch = "feature/x", setUpstream = false)

            // WHEN
            model.squashCommits(
                request = SquashRequest(plan = plan, message = "Combined", forcePush = target, moveTags = emptyList())
            )

            // THEN
            dataSource.fetchRemoteBranchTipCalls shouldContainExactly listOf("origin" to "feature/x")
            dataSource.mergeBaseCalls shouldContainExactly listOf("remoteTip" to "c0")
            dataSource.squashCalls.size shouldBe 1
            val push = dataSource.forcePushCalls.single()
            push.remote shouldBe "origin"
            push.localBranch shouldBe "feature/x"
            push.remoteBranch shouldBe "feature/x"
            push.expectedRemoteHash shouldBe "remoteTip"
            model.state.value.infoMessage shouldBe "squashed 2 commits into squashe and pushed to origin/feature/x"
        }

        @Test
        fun `squashCommits - should abort before squashing when the remote is ahead`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            dataSource.fetchRemoteBranchTipResult = GitViewResult.Success(value = "remoteTip")
            dataSource.mergeBaseResult = GitViewResult.Success(value = "other")
            val model = selectedModel(dataSource = dataSource)
            val plan = readyPlan(model = model)
            val target = PushTarget(remote = "origin", branch = "feature/x", setUpstream = false)

            // WHEN
            model.squashCommits(
                request = SquashRequest(plan = plan, message = "Combined", forcePush = target, moveTags = emptyList())
            )

            // THEN
            dataSource.squashCalls.shouldBeEmpty()
            dataSource.forcePushCalls.shouldBeEmpty()
            model.state.value.squashInProgress shouldBe false
            model.state.value.errorMessage shouldBe
                "origin/feature/x has commits that are not in your branch; pull first, then squash"
        }

        @Test
        fun `squashCommits - should squash locally when the remote branch is gone`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            dataSource.fetchRemoteBranchTipResult = GitViewResult.Success(value = null)
            val model = selectedModel(dataSource = dataSource)
            val plan = readyPlan(model = model)
            val target = PushTarget(remote = "origin", branch = "feature/x", setUpstream = false)

            // WHEN
            model.squashCommits(
                request = SquashRequest(plan = plan, message = "Combined", forcePush = target, moveTags = emptyList())
            )

            // THEN
            dataSource.squashCalls.size shouldBe 1
            dataSource.forcePushCalls.shouldBeEmpty()
            model.state.value.infoMessage shouldBe
                "squashed 2 commits into squashe; origin/feature/x no longer exists"
        }

        @Test
        fun `squashCommits - should keep the local result and offer undo when the force push is rejected`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource(
                branchInfo = testBranchInfo(head = "feature/x", headHash = "new", upstream = "origin/feature/x")
            )
            dataSource.fetchRemoteBranchTipResult = GitViewResult.Success(value = "remoteTip")
            dataSource.mergeBaseResult = GitViewResult.Success(value = "remoteTip")
            dataSource.squashResult = GitViewResult.Success(
                value = GitSquashResult(
                    squashCommitHash = "squashed",
                    newTipHash = "new",
                    previousTipHash = "c0",
                    rewritten = mapOf("c2" to "squashed", "c3" to "squashed")
                )
            )
            dataSource.forcePushResult = GitViewResult.Success(
                value = GitPushRefStatus(localBranch = "feature/x", accepted = false, upToDate = false, summary = "stale info")
            )
            val model = selectedModel(dataSource = dataSource)
            val plan = readyPlan(model = model)
            val target = PushTarget(remote = "origin", branch = "feature/x", setUpstream = false)

            // WHEN
            model.squashCommits(
                request = SquashRequest(plan = plan, message = "Combined", forcePush = target, moveTags = emptyList())
            )

            // THEN
            dataSource.squashCalls.size shouldBe 1
            model.state.value.errorMessage shouldBe
                "squashed 2 commits into squashe, but origin/feature/x rejected the force push: stale info; " +
                "the previous tip c0 is in the reflog"
            model.state.value.squashUndo?.previousTipHash shouldBe "c0"
            model.state.value.squashUndo?.pushedTo shouldBe null
            squashUndoAvailable(state = model.state.value) shouldBe true
        }

        @Test
        fun `squashCommits - should not push when the local squash fails`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            dataSource.fetchRemoteBranchTipResult = GitViewResult.Success(value = "remoteTip")
            dataSource.mergeBaseResult = GitViewResult.Success(value = "remoteTip")
            dataSource.squashResult = GitViewResult.Failure(message = "branch moved")
            val model = selectedModel(dataSource = dataSource)
            val plan = readyPlan(model = model)
            val target = PushTarget(remote = "origin", branch = "feature/x", setUpstream = false)

            // WHEN
            model.squashCommits(
                request = SquashRequest(plan = plan, message = "Combined", forcePush = target, moveTags = emptyList())
            )

            // THEN
            dataSource.forcePushCalls.shouldBeEmpty()
            model.state.value.errorMessage shouldBe "squash failed: branch moved"
            model.state.value.squashUndo shouldBe null
        }

        @Test
        fun `squashCommits - should move lightweight tags through updateRefs`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            dataSource.squashResult = GitViewResult.Success(
                value = GitSquashResult(
                    squashCommitHash = "squashed",
                    newTipHash = "new",
                    previousTipHash = "c0",
                    rewritten = mapOf("c2" to "squashed", "c3" to "squashed")
                )
            )
            dataSource.refsContainingResult = GitViewResult.Success(
                value = listOf(
                    GitContainingRef(fullName = "refs/tags/v1", targetHash = "c3", annotatedTag = false),
                    GitContainingRef(fullName = "refs/tags/v2", targetHash = "c3", annotatedTag = true)
                )
            )
            val model = selectedModel(dataSource = dataSource)
            val plan = readyPlan(model = model)

            // WHEN
            model.squashCommits(
                request = SquashRequest(
                    plan = plan,
                    message = "Combined",
                    forcePush = null,
                    moveTags = listOf("v1", "v2")
                )
            )

            // THEN
            val updates = dataSource.updateRefsCalls.single().first
            updates shouldContainExactly listOf(
                GitRefUpdate(fullName = "refs/tags/v1", newHash = "squashed", expectedOldHash = "c3")
            )
            model.state.value.infoMessage shouldBe
                "squashed 2 commits into squashe; moved 1 tag(s) to the new commits"
        }

        @Test
        fun `squashCommits - should ignore a stale request or a second request while running`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            val model = selectedModel(dataSource = dataSource)
            val plan = readyPlan(model = model)
            val stale = plan.copy(tipHash = "other")

            // WHEN
            model.squashCommits(request = SquashRequest(plan = stale, message = "Combined", forcePush = null, moveTags = emptyList()))

            // THEN
            dataSource.squashCalls.shouldBeEmpty()
            model.state.value.infoMessage shouldBe "the selection or branch changed; refresh and try again"

            // GIVEN
            model.state.value = model.state.value.copy(squashInProgress = true)

            // WHEN
            model.squashCommits(request = SquashRequest(plan = plan, message = "Combined", forcePush = null, moveTags = emptyList()))

            // THEN
            dataSource.squashCalls.shouldBeEmpty()
        }

        @Test
        fun `squashCommits - should reset progress when cancelled before the local squash`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            val model = selectedModel(dataSource = dataSource)
            val cancelling = viewModel(
                dataSource = dataSource,
                pageSize = 5,
                runInBackground = { _, _ -> throw CancellationException("cancelled") }
            )
            select(model = cancelling)
            val plan = readyPlan(model = cancelling)

            // WHEN
            cancelling.squashCommits(
                request = SquashRequest(plan = plan, message = "Combined", forcePush = null, moveTags = emptyList())
            )

            // THEN
            dataSource.squashCalls.shouldBeEmpty()
            cancelling.state.value.squashInProgress shouldBe false
            cancelling.state.value.infoMessage shouldBe "squash cancelled"
        }

        @Test
        fun `squashCommits - should keep the local squash when cancelled after it completed`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource(
                branchInfo = testBranchInfo(head = "feature/x", headHash = "newtip", upstream = "origin/feature/x")
            )
            val model = viewModel(
                dataSource = dataSource,
                pageSize = 5,
                runInBackground = { _, block ->
                    block()
                    throw CancellationException("cancelled")
                }
            )
            select(model = model)
            val plan = readyPlan(model = model)

            // WHEN
            model.squashCommits(
                request = SquashRequest(plan = plan, message = "Combined", forcePush = null, moveTags = emptyList())
            )

            // THEN
            dataSource.squashCalls.size shouldBe 1
            model.state.value.squashInProgress shouldBe false
            model.state.value.infoMessage shouldBe "squashed 2 commits into squashe; the force push was cancelled"
            model.state.value.squashUndo?.previousTipHash shouldBe "oldtip"
        }

        @Test
        fun `squashCommits - should block conflicting writes while it runs`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            val model = selectedModel(dataSource = dataSource)
            model.state.value = model.state.value.copy(squashInProgress = true)

            // THEN
            pushAvailable(state = model.state.value) shouldBe false
            pullAvailable(state = model.state.value) shouldBe false
            commitBlocker(state = model.state.value) shouldBe CommitBlocker.IN_PROGRESS
            branchCreationAvailable(state = model.state.value) shouldBe false
        }

        private fun selectedModel(dataSource: FakeGitViewDataSource): GitViewViewModel {
            val model = viewModel(dataSource = dataSource, pageSize = 5)
            select(model = model)
            return model
        }

        private fun select(model: GitViewViewModel) {
            model.state.value = model.state.value.copy(
                commits = chain(count = 5),
                highlightedCommitHash = "c3",
                commitSelectionAnchorHash = "c2",
                workingTreeSelected = false,
                branchInfo = testBranchInfo(head = "feature/x", headHash = "c0", upstream = "origin/feature/x"),
                remoteNames = listOf("origin"),
                refs = listOf(
                    GitRefEntry(
                        kind = GitRefKind.LOCAL,
                        fullName = "refs/heads/feature/x",
                        shortName = "feature/x",
                        remote = null,
                        targetHash = "c0",
                        isHead = true,
                        upstream = "origin/feature/x",
                        ahead = 0,
                        behind = 0,
                        upstreamGone = false,
                        upstreamRemote = "origin",
                        upstreamBranch = "feature/x"
                    )
                )
            )
        }

        private fun readyPlan(model: GitViewViewModel): SquashPlan {
            return (squashAvailability(state = model.state.value) as SquashAvailability.Ready).plan
        }
    }

    @Nested
    inner class UndoSquash {
        @Test
        fun `undoSquash - should restore the branch and the moved tags`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            val model = viewModel(dataSource = dataSource)
            model.state.value = undoState(
                undo = SquashUndo(
                    branch = "feature/x",
                    previousTipHash = "old",
                    newTipHash = "new",
                    movedTags = listOf(
                        SquashMovedRef(fullName = "refs/tags/v1", oldHash = "c3", newHash = "squashed")
                    ),
                    pushedTo = null,
                    pushedHash = null,
                    previousRemoteHash = null,
                    bannerText = "squashed"
                )
            )

            // WHEN
            model.undoSquash()

            // THEN
            dataSource.updateRefsCalls.size shouldBe 2
            dataSource.updateRefsCalls[0].first shouldContainExactly listOf(
                GitRefUpdate(fullName = "refs/heads/feature/x", newHash = "old", expectedOldHash = "new")
            )
            dataSource.updateRefsCalls[1].first shouldContainExactly listOf(
                GitRefUpdate(fullName = "refs/tags/v1", newHash = "c3", expectedOldHash = "squashed")
            )
            model.state.value.squashUndo shouldBe null
            model.state.value.squashUndoInProgress shouldBe false
            model.state.value.infoMessage shouldBe "restored feature/x to old"
        }

        @Test
        fun `undoSquash - should force push the previous tip with the squashed tip as lease`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            dataSource.forcePushResult = GitViewResult.Success(
                value = GitPushRefStatus(localBranch = "feature/x", accepted = true, upToDate = false, summary = "forced")
            )
            val model = viewModel(dataSource = dataSource)
            val target = PushTarget(remote = "origin", branch = "feature/x", setUpstream = false)
            model.state.value = undoState(
                undo = SquashUndo(
                    branch = "feature/x",
                    previousTipHash = "old",
                    newTipHash = "new",
                    movedTags = emptyList(),
                    pushedTo = target,
                    pushedHash = "new",
                    previousRemoteHash = "remoteTip",
                    bannerText = "squashed"
                )
            )

            // WHEN
            model.undoSquash()

            // THEN
            val push = dataSource.forcePushCalls.single()
            push.localBranch shouldBe "feature/x"
            push.remoteBranch shouldBe "feature/x"
            push.expectedRemoteHash shouldBe "new"
            model.state.value.infoMessage shouldBe "restored feature/x to old and pushed to origin/feature/x"
        }

        @Test
        fun `undoSquash - should refuse when the branch tip moved`() {
            // GIVEN
            val dataSource = FakeGitViewDataSource()
            val model = viewModel(dataSource = dataSource)
            model.state.value = undoState(
                undo = SquashUndo(
                    branch = "feature/x",
                    previousTipHash = "old",
                    newTipHash = "new",
                    movedTags = emptyList(),
                    pushedTo = null,
                    pushedHash = null,
                    previousRemoteHash = null,
                    bannerText = "squashed"
                )
            ).let { state -> state.copy(branchInfo = state.branchInfo?.copy(headHash = "other")) }

            // WHEN
            model.undoSquash()

            // THEN
            dataSource.updateRefsCalls.shouldBeEmpty()
            model.state.value.squashUndo shouldBe null
            model.state.value.infoMessage shouldBe "the branch moved after the squash; undo is no longer available"
        }

        private fun undoState(undo: SquashUndo): GitViewUiState {
            return GitViewUiState(
                repository = repository,
                branchInfo = testBranchInfo(head = "feature/x", headHash = "new"),
                infoMessage = "squashed",
                squashUndo = undo
            )
        }
    }
}