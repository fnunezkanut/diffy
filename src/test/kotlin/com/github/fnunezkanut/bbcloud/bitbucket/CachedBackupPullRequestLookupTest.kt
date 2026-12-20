package com.github.fnunezkanut.bbcloud.bitbucket

import com.github.fnunezkanut.bbcloud.auth.DiffyAccessTokenProvider
import com.github.fnunezkanut.bbcloud.cache.DiffyPullRequestCache
import com.github.fnunezkanut.bbcloud.cache.DiffyPullRequestCacheState
import com.github.fnunezkanut.bbcloud.cache.MutableTestClock
import com.github.fnunezkanut.bbcloud.cache.cacheTestSummary
import com.github.fnunezkanut.bbcloud.git.BackupPullRequestInfo
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class CachedBackupPullRequestLookupTest {
    private val clock = MutableTestClock()
    private val state = DiffyPullRequestCacheState.State()
    private val cache = DiffyPullRequestCache(store = { state }, clock = { clock.read() })
    private val client = mockk<BitbucketPullRequestClient>()
    private val tokens = mockk<DiffyAccessTokenProvider>()
    private val service = DiffyOpenPullRequestService(
        accessTokenProvider = tokens,
        pullRequestClient = client,
        readRemoteUrl = { "https://bitbucket.org/example-workspace/example-repo.git" },
        pullRequestCache = cache
    )
    private var organizationUrl: String? = "https://bitbucket.org/example-workspace/"
    private val lookup = CachedBackupPullRequestLookup(
        openPullRequestService = { service },
        pullRequestCache = { cache },
        organizationUrl = { organizationUrl },
        hasCredential = { tokens.bearerTokenOrNull() != null }
    )

    init {
        coEvery { tokens.bearerTokenOrNull() } returns "token"
        coEvery { client.getCurrentUser(apiToken = any()) } returns CurrentUser(uuid = "{me}", avatarUrl = null)
    }

    @Test
    fun `lookup - should use a cached merged pull request without a request`() {
        runBlocking {
            // GIVEN
            cache.upsert(
                workspace = "example-workspace",
                repoSlug = "example-repo",
                summary = cacheTestSummary(id = 1L, state = PullRequestState.Merged)
            )

            // WHEN
            val infos = lookup.lookup(
                workspace = "example-workspace",
                repoSlug = "example-repo",
                pullRequestIds = listOf(1),
                refetch = setOf(1)
            )

            // THEN
            assertSoftly {
                infos shouldBe mapOf(1L to BackupPullRequestInfo(state = PullRequestState.Merged, sourceBranch = "feature/1"))
                coVerify(exactly = 0) { client.getPullRequestDetails(any(), any(), any(), any(), any()) }
            }
        }
    }

    @Test
    fun `lookup - should not fetch a cached open pull request that is not due`() {
        runBlocking {
            // GIVEN
            cache.upsert(
                workspace = "example-workspace",
                repoSlug = "example-repo",
                summary = cacheTestSummary(id = 2L)
            )

            // WHEN
            val infos = lookup.lookup(
                workspace = "example-workspace",
                repoSlug = "example-repo",
                pullRequestIds = listOf(2),
                refetch = emptySet()
            )

            // THEN
            assertSoftly {
                infos shouldBe mapOf(2L to BackupPullRequestInfo(state = PullRequestState.Open, sourceBranch = "feature/2"))
                coVerify(exactly = 0) { client.getPullRequestDetails(any(), any(), any(), any(), any()) }
            }
        }
    }

    @Test
    fun `lookup - should fetch a pull request that is due`() {
        runBlocking {
            // GIVEN
            coEvery {
                client.getPullRequestDetails(
                    workspace = "example-workspace",
                    repoSlug = "example-repo",
                    pullRequestId = 3,
                    currentUserUuid = any(),
                    apiToken = any()
                )
            } returns PullRequestDetails(
                summary = cacheTestSummary(id = 3L, state = PullRequestState.Declined),
                isApprovedByCurrentUser = false
            )

            // WHEN
            val infos = lookup.lookup(
                workspace = "example-workspace",
                repoSlug = "example-repo",
                pullRequestIds = listOf(3),
                refetch = setOf(3)
            )

            // THEN
            assertSoftly {
                infos shouldBe mapOf(3L to BackupPullRequestInfo(state = PullRequestState.Declined, sourceBranch = "feature/3"))
                coVerify(exactly = 1) { client.getPullRequestDetails(any(), any(), 3, any(), any()) }
                cache.get(
                    com.github.fnunezkanut.bbcloud.cache.PullRequestCacheKey.of(
                        workspace = "example-workspace",
                        repoSlug = "example-repo",
                        prNum = 3
                    )
                )?.state shouldBe PullRequestState.Declined
            }
        }
    }

    @Test
    fun `lookup - should fall back to the cached state when the request fails`() {
        runBlocking {
            // GIVEN
            cache.upsert(
                workspace = "example-workspace",
                repoSlug = "example-repo",
                summary = cacheTestSummary(id = 4L)
            )
            coEvery {
                client.getPullRequestDetails(any(), any(), 4, any(), any())
            } returns null

            // WHEN
            val infos = lookup.lookup(
                workspace = "example-workspace",
                repoSlug = "example-repo",
                pullRequestIds = listOf(4),
                refetch = setOf(4)
            )

            // THEN
            infos shouldBe mapOf(4L to BackupPullRequestInfo(state = PullRequestState.Open, sourceBranch = "feature/4"))
        }
    }

    @Test
    fun `lookup - should omit an unknown pull request whose request failed`() {
        runBlocking {
            // GIVEN
            coEvery { client.getPullRequestDetails(any(), any(), 5, any(), any()) } returns null

            // WHEN
            val infos = lookup.lookup(
                workspace = "example-workspace",
                repoSlug = "example-repo",
                pullRequestIds = listOf(5),
                refetch = setOf(5)
            )

            // THEN
            infos shouldBe emptyMap()
        }
    }

    @Test
    fun `lookup - should return null without an organization URL`() {
        runBlocking {
            // GIVEN
            organizationUrl = null

            // WHEN
            val infos = lookup.lookup(
                workspace = "example-workspace",
                repoSlug = "example-repo",
                pullRequestIds = listOf(1),
                refetch = setOf(1)
            )

            // THEN
            infos.shouldBeNull()
            coVerify(exactly = 0) { client.getPullRequestDetails(any(), any(), any(), any(), any()) }
        }
    }

    @Test
    fun `lookup - should return null without a token`() {
        runBlocking {
            // GIVEN
            coEvery { tokens.bearerTokenOrNull() } returns null

            // WHEN
            val infos = lookup.lookup(
                workspace = "example-workspace",
                repoSlug = "example-repo",
                pullRequestIds = listOf(1),
                refetch = setOf(1)
            )

            // THEN
            infos.shouldBeNull()
        }
    }
}