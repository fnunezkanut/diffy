package com.github.fnunezkanut.bbcloud.git.branchreview

import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestState
import com.github.fnunezkanut.bbcloud.cache.CachedPullRequest
import com.github.fnunezkanut.bbcloud.cache.PullRequestCacheKey
import com.github.fnunezkanut.bbcloud.project.ResolvedProjectRepository
import git4idea.GitStandardLocalBranch
import git4idea.repo.GitRepository
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.maps.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.mockk.mockk
import kotlinx.coroutines.flow.single
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.lang.reflect.Modifier
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant

@Tag("unit")
class DiffyBranchReviewPresenterTest {
    private val repository = mockk<GitRepository>()
    private val branch = GitStandardLocalBranch("feature/x")
    private val resolved = ResolvedProjectRepository(workspace = "Test-Workspace", repoSlug = "Test-Repo")
    private val updatedOn = Instant.parse("2026-01-01T12:00:00Z")

    @Test
    fun `presenter - should have a public no-arg constructor`() {
        // GIVEN
        val constructor = DiffyBranchReviewPresenter::class.java.getDeclaredConstructor()

        // WHEN
        val isPublic = Modifier.isPublic(constructor.modifiers)

        // THEN
        isPublic shouldBe true
    }

    @Test
    fun `getReviewsFlow - should emit one empty map when not configured`() {
        // GIVEN
        val presenter = presenter(isConfigured = { false })

        // WHEN
        val result = runBlocking { presenter.getReviewsFlow(repository = repository, branches = setOf(branch)).single() }

        // THEN
        result.shouldBeEmpty()
    }

    @Test
    fun `getReviewsFlow - should emit one empty map when the repository cannot be resolved`() {
        // GIVEN
        val presenter = presenter(resolveRepository = { null })

        // WHEN
        val result = runBlocking { presenter.getReviewsFlow(repository = repository, branches = setOf(branch)).single() }

        // THEN
        result.shouldBeEmpty()
    }

    @Test
    fun `getReviewsFlow - should emit the matching pull request title`() {
        // GIVEN
        val pullRequest = cachedPullRequest(prNumber = 42, sourceBranch = "feature/x", title = "Add the feature")
        val presenter = presenter(entries = { listOf(pullRequest) })

        // WHEN
        val result = runBlocking {
            presenter.getReviewsFlow(repository = repository, branches = setOf(branch)).take(1).single()
        }

        // THEN
        result[branch]?.title shouldBe "Add the feature"
    }

    @Test
    fun `getReviewsFlow - should open the matched pull request from the review action`() {
        // GIVEN
        val pullRequest = cachedPullRequest(prNumber = 42, sourceBranch = "feature/x")
        val opened = mutableListOf<BranchReviewTarget>()
        val presenter = presenter(entries = { listOf(pullRequest) }, openReview = { target -> opened += target })

        // WHEN
        val review = runBlocking {
            presenter.getReviewsFlow(repository = repository, branches = setOf(branch)).take(1).single()
        }.getValue(branch)
        review.open()

        // THEN
        opened shouldHaveSize 1
        opened.single() shouldBe BranchReviewTarget(
            workspace = "Test-Workspace",
            repoSlug = "Test-Repo",
            prNumber = 42,
            title = "Pull request 42"
        )
    }

    @Test
    fun `getReviewsFlow - should emit a new map when the cached matches change`() {
        // GIVEN
        val first = cachedPullRequest(prNumber = 42, sourceBranch = "feature/x")
        val second = cachedPullRequest(prNumber = 43, sourceBranch = "feature/x", title = "New title")
        var reads = 0
        val presenter = presenter(
            entries = {
                reads++
                if (reads == 1) listOf(first) else listOf(second)
            }
        )

        // WHEN
        val changed = runBlocking {
            presenter.getReviewsFlow(repository = repository, branches = setOf(branch)).take(2).toList()
        }

        // THEN
        changed shouldHaveSize 2
        changed[0][branch]?.title shouldBe "Pull request 42"
        changed[1][branch]?.title shouldBe "New title"
    }

    @Test
    fun `getReviewsFlow - should not emit a duplicate when the cache is unchanged`() {
        // GIVEN
        val first = cachedPullRequest(prNumber = 42, sourceBranch = "feature/x")
        val presenter = presenter(entries = { listOf(first) })

        // WHEN
        val duplicate = runBlocking {
            withTimeoutOrNull(100.milliseconds) {
                presenter.getReviewsFlow(repository = repository, branches = setOf(branch))
                    .take(2)
                    .toList()
            }
        }

        // THEN
        duplicate.shouldBeNull()
    }

    @Test
    fun `getReviewsFlow - should skip a failed cache read and emit on the next tick`() {
        // GIVEN
        val pullRequest = cachedPullRequest(prNumber = 42, sourceBranch = "feature/x")
        var reads = 0
        val presenter = presenter(
            entries = {
                reads++
                if (reads == 1) throw IllegalStateException("cache unavailable")
                listOf(pullRequest)
            }
        )

        // WHEN
        val result = runBlocking {
            presenter.getReviewsFlow(repository = repository, branches = setOf(branch)).take(1).single()
        }

        // THEN
        result[branch]?.title shouldBe "Pull request 42"
    }

    private fun presenter(
        resolveRepository: (GitRepository) -> ResolvedProjectRepository? = { resolved },
        entries: () -> List<CachedPullRequest> = { emptyList() },
        openReview: (BranchReviewTarget) -> Unit = {},
        isConfigured: () -> Boolean = { true }
    ): DiffyBranchReviewPresenter {
        return DiffyBranchReviewPresenter(
            resolveRepository = resolveRepository,
            openPullRequests = { _, _ -> entries() },
            openReview = openReview,
            refreshInterval = 1.milliseconds,
            isConfigured = isConfigured
        )
    }

    private fun cachedPullRequest(prNumber: Long, sourceBranch: String, title: String = "Pull request $prNumber"): CachedPullRequest {
        return CachedPullRequest(
            key = PullRequestCacheKey.of(workspace = "test-workspace", repoSlug = "test-repo", prNum = prNumber),
            workspace = "Test-Workspace",
            repoSlug = "Test-Repo",
            lastFetchedAt = updatedOn,
            author = null,
            title = title,
            state = PullRequestState.Open,
            isDraft = false,
            createdOn = updatedOn,
            updatedOn = updatedOn,
            closedOn = null,
            sourceBranch = sourceBranch,
            destinationBranch = "main",
            commentCount = 0,
            webUrl = "https://example.invalid/pull-requests/$prNumber",
            reviewers = emptyList(),
            approverUuids = emptySet()
        )
    }
}