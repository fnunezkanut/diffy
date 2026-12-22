package com.github.fnunezkanut.bbcloud.bitbucket

import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.auth.DiffyAccessTokenProvider
import com.github.fnunezkanut.bbcloud.cache.CachedPullRequest
import com.github.fnunezkanut.bbcloud.cache.PullRequestCacheKey
import com.github.fnunezkanut.bbcloud.cache.PullRequestCacheStore
import com.github.fnunezkanut.bbcloud.review.DiffyUserDisplayNameCache
import io.kotest.assertions.assertSoftly
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.time.Instant

@Tag("unit")
class DiffyOpenPullRequestServiceTest {
    private val organizationUrl = "https://bitbucket.org/my-workspace/"

    @Test
    fun `listAllOpenPullRequests - should delegate the complete listing to the client`(): Unit =
        runBlocking {
            // GIVEN
            val expected = PullRequestListResult.Success(emptyList())
            val client = mockk<BitbucketPullRequestClient>()
            coEvery {
                client.listAllOpenPullRequests(
                    workspace = "my-workspace",
                    repoSlug = "examplerepo",
                    apiToken = "token"
                )
            } returns expected
            val store = mockk<DiffyAccessTokenProvider>()
            coEvery { store.bearerTokenOrNull() } returns "token"
            val service = DiffyOpenPullRequestService(
                accessTokenProvider = store,
                pullRequestClient = client,
                readRemoteUrl = { null }
            )

            // WHEN
            val result = service.listAllOpenPullRequests(
                projectBasePath = "/Users/me/Projects/examplerepo",
                organizationUrl = organizationUrl
            )

            // THEN
            result shouldBe expected
            coVerify(exactly = 1) {
                client.listAllOpenPullRequests(
                    workspace = "my-workspace",
                    repoSlug = "examplerepo",
                    apiToken = "token"
                )
            }
        }

    @Test
    fun `listRecentPullRequests - should return Failed when base path missing`(): Unit =
        runBlocking {
            val client = mockk<BitbucketPullRequestClient>()
            val store = mockk<DiffyAccessTokenProvider>()
            val service = DiffyOpenPullRequestService(store, client)

            val result = service.listRecentPullRequests(
                projectBasePath = null,
                organizationUrl = organizationUrl
            )

            result.shouldBeInstanceOf<PullRequestListResult.Failed>()
        }

    @Test
    fun `listRecentPullRequests - should return Failed when token missing`(): Unit =
        runBlocking {
            val client = mockk<BitbucketPullRequestClient>()
            val store = mockk<DiffyAccessTokenProvider>()
            coEvery { store.bearerTokenOrNull() } returns null
            val service = DiffyOpenPullRequestService(store, client)

            val result = service.listRecentPullRequests(
                projectBasePath = "/Users/me/Projects/examplerepo",
                organizationUrl = organizationUrl
            )

            result.shouldBeInstanceOf<PullRequestListResult.Failed>()
        }

    @Test
    fun `listRecentPullRequests - should delegate to client when configured`(): Unit =
        runBlocking {
            val expected = PullRequestListResult.Success(emptyList())
            val client = mockk<BitbucketPullRequestClient>()
            coEvery {
                client.listRecentPullRequests(
                    workspace = "my-workspace",
                    repoSlug = "examplerepo",
                    apiToken = "token"
                )
            } returns expected
            val store = mockk<DiffyAccessTokenProvider>()
            coEvery { store.bearerTokenOrNull() } returns "token"
            // No readable remote, so the slug falls back to the checkout folder name (the historical behavior).
            val service = DiffyOpenPullRequestService(
                accessTokenProvider = store,
                pullRequestClient = client,
                readRemoteUrl = { null }
            )

            val result = service.listRecentPullRequests(
                projectBasePath = "/Users/me/Projects/examplerepo",
                organizationUrl = organizationUrl
            )

            result shouldBe expected
            coVerify(exactly = 1) {
                client.listRecentPullRequests(
                    workspace = "my-workspace",
                    repoSlug = "examplerepo",
                    apiToken = "token"
                )
            }
        }

    @Test
    fun `listRecentPullRequests - should query the real slug from the remote for a worktree path`(): Unit =
        runBlocking {
            // GIVEN a worktree review window at $projectsDir/.worktrees/examplerepo--pr-7
            val expected = PullRequestListResult.Success(emptyList())
            val client = mockk<BitbucketPullRequestClient>()
            coEvery {
                client.listRecentPullRequests(
                    workspace = "my-workspace",
                    repoSlug = "examplerepo",
                    apiToken = "token"
                )
            } returns expected
            val store = mockk<DiffyAccessTokenProvider>()
            coEvery { store.bearerTokenOrNull() } returns "token"
            val worktreeRemote: (java.nio.file.Path) -> String? = { "https://bitbucket.org/my-workspace/examplerepo.git" }
            val service = DiffyOpenPullRequestService(
                accessTokenProvider = store,
                pullRequestClient = client,
                readRemoteUrl = worktreeRemote
            )

            // WHEN listing from inside the worktree window
            val result = service.listRecentPullRequests(
                projectBasePath = "/p/.worktrees/examplerepo--pr-7",
                organizationUrl = organizationUrl
            )

            // THEN the client is called with the real slug `examplerepo`, not the `examplerepo--pr-7` folder name
            result shouldBe expected
            coVerify(exactly = 1) {
                client.listRecentPullRequests(
                    workspace = "my-workspace",
                    repoSlug = "examplerepo",
                    apiToken = "token"
                )
            }
        }

    @Test
    fun `listRecentPullRequests - should pass the client order through untouched`(): Unit =
        runBlocking {
            // GIVEN
            val merged = pullRequest(id = 1, state = PullRequestState.Merged, updatedOn = "2026-09-30T12:00:00Z")
            val open = pullRequest(id = 2, state = PullRequestState.Open, updatedOn = "2026-09-01T12:00:00Z")
            val declined = pullRequest(id = 3, state = PullRequestState.Declined, updatedOn = "2026-09-29T12:00:00Z")
            val client = mockk<BitbucketPullRequestClient>()
            coEvery {
                client.listRecentPullRequests(
                    workspace = "my-workspace",
                    repoSlug = "examplerepo",
                    apiToken = "token"
                )
            } returns PullRequestListResult.Success(listOf(merged, open, declined))
            val store = mockk<DiffyAccessTokenProvider>()
            coEvery { store.bearerTokenOrNull() } returns "token"
            val service = DiffyOpenPullRequestService(store, client)

            // WHEN
            val result = service.listRecentPullRequests(
                projectBasePath = "/Users/me/Projects/examplerepo",
                organizationUrl = organizationUrl
            )

            // THEN
            // Bitbucket answers newest-updated first; the split into open and closed happens for display.
            result shouldBe PullRequestListResult.Success(listOf(merged, open, declined))
        }

    @Nested
    inner class PullRequestCountsTests {
        private val basePath = "/Users/me/Projects/examplerepo"

        @Test
        fun `pullRequestCounts - should return both counts when client succeeds`(): Unit =
            runBlocking {
                // GIVEN
                val client = mockk<BitbucketPullRequestClient>()
                coEvery {
                    client.countChangedFiles(workspace = "my-workspace", repoSlug = "examplerepo", pullRequestId = 273, apiToken = "token")
                } returns ItemCount(value = 1, isTruncated = false)
                coEvery {
                    client.countCommits(workspace = "my-workspace", repoSlug = "examplerepo", pullRequestId = 273, apiToken = "token")
                } returns ItemCount(value = 3, isTruncated = false)
                val service = DiffyOpenPullRequestService(storeWithToken("token"), client)

                // WHEN
                val counts = service.pullRequestCounts(
                    projectBasePath = basePath,
                    organizationUrl = organizationUrl,
                    pullRequestId = 273
                )

                // THEN
                counts shouldBe PullRequestCounts(
                    filesChanged = ItemCount(value = 1, isTruncated = false),
                    commits = ItemCount(value = 3, isTruncated = false)
                )
            }

        @Test
        fun `pullRequestCounts - should keep files count when commits request fails`(): Unit =
            runBlocking {
                // GIVEN
                val client = mockk<BitbucketPullRequestClient>()
                coEvery {
                    client.countChangedFiles(workspace = "my-workspace", repoSlug = "examplerepo", pullRequestId = 273, apiToken = "token")
                } returns ItemCount(value = 5, isTruncated = false)
                coEvery {
                    client.countCommits(workspace = "my-workspace", repoSlug = "examplerepo", pullRequestId = 273, apiToken = "token")
                } returns null
                val service = DiffyOpenPullRequestService(storeWithToken("token"), client)

                // WHEN
                val counts = service.pullRequestCounts(
                    projectBasePath = basePath,
                    organizationUrl = organizationUrl,
                    pullRequestId = 273
                )

                // THEN
                assertSoftly(counts) {
                    filesChanged shouldBe ItemCount(value = 5, isTruncated = false)
                    commits.shouldBeNull()
                }
            }

        @Test
        fun `pullRequestCounts - should return empty counts without calling client when token missing`(): Unit =
            runBlocking {
                // GIVEN
                val client = mockk<BitbucketPullRequestClient>()
                val service = DiffyOpenPullRequestService(storeWithToken(null), client)

                // WHEN
                val counts = service.pullRequestCounts(
                    projectBasePath = basePath,
                    organizationUrl = organizationUrl,
                    pullRequestId = 273
                )

                // THEN
                counts shouldBe PullRequestCounts(filesChanged = null, commits = null)
                coVerify(exactly = 0) { client.countChangedFiles(any(), any(), any(), any()) }
                coVerify(exactly = 0) { client.countCommits(any(), any(), any(), any()) }
            }

        @Test
        fun `pullRequestCounts - should return empty counts when base path missing`(): Unit =
            runBlocking {
                // GIVEN
                val client = mockk<BitbucketPullRequestClient>()
                val service = DiffyOpenPullRequestService(mockk(), client)

                // WHEN
                val counts = service.pullRequestCounts(
                    projectBasePath = null,
                    organizationUrl = organizationUrl,
                    pullRequestId = 273
                )

                // THEN
                counts shouldBe PullRequestCounts(filesChanged = null, commits = null)
            }

        private fun storeWithToken(token: String?): DiffyAccessTokenProvider {
            val store = mockk<DiffyAccessTokenProvider>()
            coEvery { store.bearerTokenOrNull() } returns token
            return store
        }
    }

    @Nested
    inner class PullRequestOverviewTests {
        private val basePath = "/Users/me/Projects/examplerepo"
        private val summary = pullRequest(id = 273, state = PullRequestState.Open, updatedOn = "2026-09-30T12:00:00Z")
        private val build = PullRequestBuildStatus(
            key = "jenkins",
            name = "examplerepo » feature/273 #1",
            state = BuildState.Failed,
            url = "https://ci/1",
            description = null,
            updatedOn = null
        )
        private val mergeCheck = PullRequestMergeCheck.StandardCheck(
            kind = "minimum_approvals",
            requiredValue = 1,
            observedValue = 0,
            status = MergeCheckStatus.Failed,
            isRequired = true,
            isBlocking = false
        )
        private val task = PullRequestTask(id = 7, content = "Update the changelog", isResolved = false)

        @Test
        fun `pullRequestOverview - should combine commits behind and builds when client succeeds`(): Unit =
            runBlocking {
                // GIVEN
                val client = mockk<BitbucketPullRequestClient>()
                coEvery {
                    client.countCommitsBehind(
                        workspace = "my-workspace",
                        repoSlug = "examplerepo",
                        sourceBranch = "feature/273",
                        destinationBranch = "main",
                        apiToken = "token"
                    )
                } returns ItemCount(value = 1, isTruncated = false)
                coEvery {
                    client.listBuildStatuses(workspace = "my-workspace", repoSlug = "examplerepo", pullRequestId = 273, apiToken = "token")
                } returns listOf(build)
                coEvery {
                    client.listMergeChecks(
                        workspace = "my-workspace",
                        repoSlug = "examplerepo",
                        pullRequestId = 273,
                        filter = MergeChecksFilter.WithoutGit,
                        apiToken = "token"
                    )
                } returns MergeChecksResult.Loaded(listOf(mergeCheck))
                coEvery {
                    client.listTasks(workspace = "my-workspace", repoSlug = "examplerepo", pullRequestId = 273, apiToken = "token")
                } returns listOf(task)
                stubTimelineSources(client)
                val service = DiffyOpenPullRequestService(storeWithToken("token"), client)

                // WHEN
                val overview = service.pullRequestOverview(
                    projectBasePath = basePath,
                    organizationUrl = organizationUrl,
                    summary = summary
                )

                // THEN
                assertSoftly(overview) {
                    commitsBehind shouldBe ItemCount(value = 1, isTruncated = false)
                    builds shouldBe listOf(build)
                    mergeChecks shouldBe MergeChecksResult.Loaded(listOf(mergeCheck))
                    tasks shouldBe listOf(task)
                    conversation.shouldNotBeNull()
                    conversation.threads shouldBe emptyList()
                    conversation.currentUserUuid shouldBe "{me}"
                    conversation.currentUserAvatarUrl.shouldBeNull()
                    conversation.isTruncated shouldBe false
                    activityFeed.shouldNotBeNull()
                    activityFeed.entries.size shouldBe 1
                    activityFeed.entries.first().shouldBeInstanceOf<TimelineEntry.Opened>()
                    activityFeed.entries.first().date shouldBe summary.createdOn
                    activityFeed.isTruncated shouldBe false
                    activityFeed.hasPartialFailure shouldBe false
                }
            }

        @Test
        fun `pullRequestOverview - should pass the current user avatar into the conversation`(): Unit =
            runBlocking {
                // GIVEN
                val client = mockk<BitbucketPullRequestClient>()
                coEvery { client.countCommitsBehind(any(), any(), any(), any(), any()) } returns ItemCount(value = 0, isTruncated = false)
                coEvery { client.listBuildStatuses(any(), any(), any(), any()) } returns emptyList()
                coEvery { client.listMergeChecks(any(), any(), any(), any(), any()) } returns MergeChecksResult.Loaded(emptyList())
                coEvery { client.listTasks(any(), any(), any(), any()) } returns emptyList()
                stubTimelineSources(client)
                coEvery { client.getCurrentUser(apiToken = "token") } returns CurrentUser(uuid = "{me}", avatarUrl = "https://avatars/me.png")
                val service = DiffyOpenPullRequestService(storeWithToken("token"), client)

                // WHEN
                val overview = service.pullRequestOverview(
                    projectBasePath = basePath,
                    organizationUrl = organizationUrl,
                    summary = summary
                )

                // THEN
                assertSoftly(overview.conversation.shouldNotBeNull()) {
                    currentUserUuid shouldBe "{me}"
                    currentUserAvatarUrl shouldBe "https://avatars/me.png"
                }
            }

        @Test
        fun `pullRequestOverview - should have no conversation when comments request fails`(): Unit =
            runBlocking {
                // GIVEN
                val client = mockk<BitbucketPullRequestClient>()
                coEvery { client.countCommitsBehind(any(), any(), any(), any(), any()) } returns ItemCount(value = 0, isTruncated = false)
                coEvery { client.listBuildStatuses(any(), any(), any(), any()) } returns listOf(build)
                coEvery { client.listMergeChecks(any(), any(), any(), any(), any()) } returns MergeChecksResult.Loaded(emptyList())
                coEvery { client.listTasks(any(), any(), any(), any()) } returns emptyList()
                stubTimelineSources(client = client, comments = null)
                val service = DiffyOpenPullRequestService(storeWithToken("token"), client)

                // WHEN
                val overview = service.pullRequestOverview(
                    projectBasePath = basePath,
                    organizationUrl = organizationUrl,
                    summary = summary
                )

                // THEN
                assertSoftly(overview) {
                    builds shouldBe listOf(build)
                    conversation.shouldBeNull()
                    activityFeed.shouldNotBeNull()
                    activityFeed.hasPartialFailure shouldBe false
                }
            }

        @Test
        fun `pullRequestOverview - should build activity feed with partial failure when activity request fails`(): Unit =
            runBlocking {
                // GIVEN
                val approval = PullRequestActivityItem.Approval(
                    date = Instant.parse("2026-09-30T13:00:00Z"),
                    user = ActivityUser(uuid = "{reviewer}", displayName = "Jane Doe", avatarUrl = null)
                )
                val client = mockk<BitbucketPullRequestClient>()
                coEvery { client.countCommitsBehind(any(), any(), any(), any(), any()) } returns ItemCount(value = 0, isTruncated = false)
                coEvery { client.listBuildStatuses(any(), any(), any(), any()) } returns emptyList()
                coEvery { client.listMergeChecks(any(), any(), any(), any(), any()) } returns MergeChecksResult.Loaded(emptyList())
                coEvery { client.listTasks(any(), any(), any(), any()) } returns emptyList()
                stubTimelineSources(
                    client = client,
                    activity = null,
                    comments = PagedItems(items = emptyList(), isTruncated = false),
                    commits = PagedItems(items = emptyList(), isTruncated = false)
                )
                val service = DiffyOpenPullRequestService(storeWithToken("token"), client)

                // WHEN
                val overview = service.pullRequestOverview(
                    projectBasePath = basePath,
                    organizationUrl = organizationUrl,
                    summary = summary
                )

                // THEN
                val feed = overview.activityFeed.shouldNotBeNull()
                assertSoftly(feed) {
                    hasPartialFailure shouldBe true
                    entries.map { entry -> entry::class } shouldBe listOf(TimelineEntry.Opened::class)
                }
            }

        @Test
        fun `pullRequestOverview - should build activity feed with partial failure when commits request fails`(): Unit =
            runBlocking {
                // GIVEN
                val approval = PullRequestActivityItem.Approval(
                    date = Instant.parse("2026-09-30T13:00:00Z"),
                    user = ActivityUser(uuid = "{reviewer}", displayName = "Jane Doe", avatarUrl = null)
                )
                val client = mockk<BitbucketPullRequestClient>()
                coEvery { client.countCommitsBehind(any(), any(), any(), any(), any()) } returns ItemCount(value = 0, isTruncated = false)
                coEvery { client.listBuildStatuses(any(), any(), any(), any()) } returns emptyList()
                coEvery { client.listMergeChecks(any(), any(), any(), any(), any()) } returns MergeChecksResult.Loaded(emptyList())
                coEvery { client.listTasks(any(), any(), any(), any()) } returns emptyList()
                stubTimelineSources(client = client, activity = PagedItems(items = listOf(approval), isTruncated = false), commits = null)
                val service = DiffyOpenPullRequestService(storeWithToken("token"), client)

                // WHEN
                val overview = service.pullRequestOverview(
                    projectBasePath = basePath,
                    organizationUrl = organizationUrl,
                    summary = summary
                )

                // THEN
                val feed = overview.activityFeed.shouldNotBeNull()
                assertSoftly(feed) {
                    hasPartialFailure shouldBe true
                    entries.map { entry -> entry::class } shouldBe listOf(TimelineEntry.Approved::class, TimelineEntry.Opened::class)
                }
            }

        @Test
        fun `pullRequestOverview - should build conversation with threads and activity feed with partial failure when tasks request fails`(): Unit =
            runBlocking {
                // GIVEN
                val client = mockk<BitbucketPullRequestClient>()
                coEvery { client.countCommitsBehind(any(), any(), any(), any(), any()) } returns ItemCount(value = 0, isTruncated = false)
                coEvery { client.listBuildStatuses(any(), any(), any(), any()) } returns listOf(build)
                coEvery { client.listMergeChecks(any(), any(), any(), any(), any()) } returns MergeChecksResult.Loaded(emptyList())
                coEvery { client.listTasks(any(), any(), any(), any()) } returns null
                stubTimelineSources(client)
                val service = DiffyOpenPullRequestService(storeWithToken("token"), client)

                // WHEN
                val overview = service.pullRequestOverview(
                    projectBasePath = basePath,
                    organizationUrl = organizationUrl,
                    summary = summary
                )

                // THEN
                assertSoftly(overview) {
                    builds shouldBe listOf(build)
                    tasks.shouldBeNull()
                    conversation.shouldNotBeNull()
                    activityFeed.shouldNotBeNull()
                    activityFeed.hasPartialFailure shouldBe true
                }
            }

        @Test
        fun `pullRequestOverview - should populate activity feed when comments request fails`(): Unit =
            runBlocking {
                // GIVEN
                val approval = PullRequestActivityItem.Approval(
                    date = Instant.parse("2026-09-30T13:00:00Z"),
                    user = ActivityUser(uuid = "{reviewer}", displayName = "Jane Doe", avatarUrl = null)
                )
                val client = mockk<BitbucketPullRequestClient>()
                coEvery { client.countCommitsBehind(any(), any(), any(), any(), any()) } returns ItemCount(value = 0, isTruncated = false)
                coEvery { client.listBuildStatuses(any(), any(), any(), any()) } returns emptyList()
                coEvery { client.listMergeChecks(any(), any(), any(), any(), any()) } returns MergeChecksResult.Loaded(emptyList())
                coEvery { client.listTasks(any(), any(), any(), any()) } returns emptyList()
                stubTimelineSources(client = client, activity = PagedItems(items = listOf(approval), isTruncated = false), comments = null)
                val service = DiffyOpenPullRequestService(storeWithToken("token"), client)

                // WHEN
                val overview = service.pullRequestOverview(
                    projectBasePath = basePath,
                    organizationUrl = organizationUrl,
                    summary = summary
                )

                // THEN
                assertSoftly(overview) {
                    conversation.shouldBeNull()
                    activityFeed.shouldNotBeNull()
                    activityFeed.hasPartialFailure shouldBe false
                    activityFeed.entries.map { entry -> entry::class } shouldBe listOf(TimelineEntry.Approved::class, TimelineEntry.Opened::class)
                }
            }

        @Test
        fun `pullRequestGitMergeability - should request the git filter and keep only the git check`(): Unit =
            runBlocking {
                // GIVEN
                val gitCheck = PullRequestMergeCheck.GitCheck(
                    reason = GitMergeabilityReason.Conflicts,
                    conflictsUrl = null,
                    status = MergeCheckStatus.Failed,
                    isRequired = true,
                    isBlocking = true
                )
                val client = mockk<BitbucketPullRequestClient>()
                coEvery {
                    client.listMergeChecks(
                        workspace = "my-workspace",
                        repoSlug = "examplerepo",
                        pullRequestId = 273,
                        filter = MergeChecksFilter.GitOnly,
                        apiToken = "token"
                    )
                } returns MergeChecksResult.Loaded(listOf(mergeCheck, gitCheck))
                val service = DiffyOpenPullRequestService(storeWithToken("token"), client)

                // WHEN
                val result = service.pullRequestGitMergeability(projectBasePath = basePath, organizationUrl = organizationUrl, summary = summary)

                // THEN
                result shouldBe MergeChecksResult.Loaded(listOf(gitCheck))
            }

        @Test
        fun `pullRequestGitMergeability - should pass a failure through`(): Unit =
            runBlocking {
                // GIVEN
                val client = mockk<BitbucketPullRequestClient>()
                coEvery { client.listMergeChecks(any(), any(), any(), any(), any()) } returns MergeChecksResult.Unavailable(MergeChecksFailure.RateLimited)
                val service = DiffyOpenPullRequestService(storeWithToken("token"), client)

                // WHEN
                val result = service.pullRequestGitMergeability(projectBasePath = basePath, organizationUrl = organizationUrl, summary = summary)

                // THEN
                result shouldBe MergeChecksResult.Unavailable(MergeChecksFailure.RateLimited)
            }

        @Test
        fun `pullRequestGitMergeability - should be unavailable without calling the client when the token is missing`(): Unit =
            runBlocking {
                // GIVEN
                val client = mockk<BitbucketPullRequestClient>()
                val service = DiffyOpenPullRequestService(storeWithToken(null), client)

                // WHEN
                val result = service.pullRequestGitMergeability(projectBasePath = basePath, organizationUrl = organizationUrl, summary = summary)

                // THEN
                result shouldBe MergeChecksResult.Unavailable(MergeChecksFailure.Other)
                coVerify(exactly = 0) { client.listMergeChecks(any(), any(), any(), any(), any()) }
            }

        @Test
        fun `pullRequestMergeChecks - should request the checks without the git check`(): Unit =
            runBlocking {
                // GIVEN
                val client = mockk<BitbucketPullRequestClient>()
                coEvery {
                    client.listMergeChecks(
                        workspace = "my-workspace",
                        repoSlug = "examplerepo",
                        pullRequestId = 273,
                        filter = MergeChecksFilter.WithoutGit,
                        apiToken = "token"
                    )
                } returns MergeChecksResult.Loaded(listOf(mergeCheck))
                val service = DiffyOpenPullRequestService(storeWithToken("token"), client)

                // WHEN
                val result = service.pullRequestMergeChecks(projectBasePath = basePath, organizationUrl = organizationUrl, summary = summary)

                // THEN
                result shouldBe MergeChecksResult.Loaded(listOf(mergeCheck))
            }

        @Test
        fun `pullRequestOverview - should return empty overview without calling client when token missing`(): Unit =
            runBlocking {
                // GIVEN
                val client = mockk<BitbucketPullRequestClient>()
                val service = DiffyOpenPullRequestService(storeWithToken(null), client)

                // WHEN
                val overview = service.pullRequestOverview(
                    projectBasePath = basePath,
                    organizationUrl = organizationUrl,
                    summary = summary
                )

                // THEN
                overview shouldBe PullRequestOverview(
                    commitsBehind = null,
                    builds = null,
                    mergeChecks = MergeChecksResult.Unavailable(MergeChecksFailure.Other)
                )
                coVerify(exactly = 0) { client.countCommitsBehind(any(), any(), any(), any(), any()) }
                coVerify(exactly = 0) { client.listBuildStatuses(any(), any(), any(), any()) }
                coVerify(exactly = 0) { client.listMergeChecks(any(), any(), any(), any(), any()) }
                coVerify(exactly = 0) { client.listTasks(any(), any(), any(), any()) }
                coVerify(exactly = 0) { client.listActivity(any(), any(), any(), any()) }
            }

        @Test
        fun `pullRequestOverview - should name a mention after the comment author without a lookup`(): Unit =
            runBlocking {
                // GIVEN
                val client = overviewClient()
                stubTimelineSources(client, comments = mentionComments(mentionedKey = annaKey, author = anna))
                val service = mentionService(client = client, cache = DiffyUserDisplayNameCache())

                // WHEN
                val overview = service.pullRequestOverview(projectBasePath = basePath, organizationUrl = organizationUrl, summary = summary)

                // THEN
                val conversation = overview.conversation.shouldNotBeNull()
                assertSoftly(conversation) {
                    mentions shouldBe mapOf(annaKey to "Anna")
                    mentionsPending shouldBe false
                }
                coVerify(exactly = 0) { client.getUser(any(), any()) }
            }

        @Test
        fun `pullRequestMentionNames - should prefer the comment author name over the workspace member name`(): Unit =
            runBlocking {
                // GIVEN
                val client =
                    overviewClient(members = membersOf(ReviewerCandidate(uuid = annaUuid, displayName = "Anna Member", nickname = null, avatarUrl = null)))
                val comments = mentionComments(mentionedKey = annaKey, author = anna).items
                val service = mentionService(client = client, cache = DiffyUserDisplayNameCache())

                // WHEN
                val names = service.pullRequestMentionNames(projectBasePath = basePath, organizationUrl = organizationUrl, comments = comments)

                // THEN
                names shouldBe mapOf(annaKey to "Anna")
            }

        @Test
        fun `pullRequestMentionNames - should name a mention from the workspace members when no comment names the account`(): Unit =
            runBlocking {
                // GIVEN
                val client = overviewClient(members = membersOf(ReviewerCandidate(uuid = benUuid, displayName = "Ben", nickname = null, avatarUrl = null)))
                val comments = mentionComments(mentionedKey = benKey, author = anna).items
                val service = mentionService(client = client, cache = DiffyUserDisplayNameCache())

                // WHEN
                val names = service.pullRequestMentionNames(projectBasePath = basePath, organizationUrl = organizationUrl, comments = comments)

                // THEN
                names shouldBe mapOf(benKey to "Ben")
                coVerify(exactly = 0) { client.getUser(any(), any()) }
            }

        @Test
        fun `pullRequestMentionNames - should look up an unknown mention and use the name Bitbucket returns`(): Unit =
            runBlocking {
                // GIVEN
                val client = overviewClient()
                coEvery { client.getUser(uuid = benUuid, apiToken = "token") } returns ActivityUser(uuid = benUuid, displayName = "Ben", avatarUrl = null)
                val comments = mentionComments(mentionedKey = benKey, author = anna).items
                val service = mentionService(client = client, cache = DiffyUserDisplayNameCache())

                // WHEN
                val names = service.pullRequestMentionNames(projectBasePath = basePath, organizationUrl = organizationUrl, comments = comments)

                // THEN
                names shouldBe mapOf(benKey to "Ben")
                coVerify(exactly = 1) { client.getUser(uuid = benUuid, apiToken = "token") }
            }

        @Test
        fun `pullRequestMentionNames - should look up an Atlassian account id without braces`(): Unit =
            runBlocking {
                // GIVEN
                val accountId = "712020:00000000-0000-0000-0000-000000000000"
                val client = overviewClient()
                coEvery { client.getUser(uuid = accountId, apiToken = "token") } returns
                    ActivityUser(uuid = "{33333333-3333-3333-3333-333333333333}", displayName = "PR Ranger", avatarUrl = null)
                val comments = mentionComments(mentionedKey = accountId, author = anna).items
                val service = mentionService(client = client, cache = DiffyUserDisplayNameCache())

                // WHEN
                val names = service.pullRequestMentionNames(projectBasePath = basePath, organizationUrl = organizationUrl, comments = comments)

                // THEN
                names shouldBe mapOf(accountId to "PR Ranger")
                coVerify(exactly = 1) { client.getUser(uuid = accountId, apiToken = "token") }
                coVerify(exactly = 0) { client.getUser(uuid = "{$accountId}", apiToken = "token") }
            }

        @Test
        fun `pullRequestMentionNames - should label a mention that cannot be resolved as an unknown user`(): Unit =
            runBlocking {
                // GIVEN
                val client = overviewClient()
                coEvery { client.getUser(uuid = benUuid, apiToken = "token") } returns null
                val comments = mentionComments(mentionedKey = benKey, author = anna).items
                val service = mentionService(client = client, cache = DiffyUserDisplayNameCache())

                // WHEN
                val names = service.pullRequestMentionNames(projectBasePath = basePath, organizationUrl = organizationUrl, comments = comments)

                // THEN
                names shouldBe mapOf(benKey to DiffyBundle.message("main.branch.history.unknownUser"))
            }

        @Test
        fun `pullRequestMentionNames - should keep resolving mentions and load the conversation when the member listing fails`(): Unit =
            runBlocking {
                // GIVEN
                val client = overviewClient(members = null)
                val comments = mentionComments(mentionedKey = benKey, author = anna, extraKey = annaKey)
                stubTimelineSources(client, comments = comments)
                coEvery { client.getUser(uuid = benUuid, apiToken = "token") } returns ActivityUser(uuid = benUuid, displayName = "Ben", avatarUrl = null)
                val service = mentionService(client = client, cache = DiffyUserDisplayNameCache())

                // WHEN
                val overview = service.pullRequestOverview(projectBasePath = basePath, organizationUrl = organizationUrl, summary = summary)
                val names = service.pullRequestMentionNames(projectBasePath = basePath, organizationUrl = organizationUrl, comments = comments.items)

                // THEN
                overview.conversation.shouldNotBeNull().threads.size shouldBe 1
                names shouldBe mapOf(annaKey to "Anna", benKey to "Ben")
            }

        @Test
        fun `pullRequestMentionNames - should look up each unknown account once across loads`(): Unit =
            runBlocking {
                // GIVEN
                val client = overviewClient()
                coEvery { client.getUser(uuid = benUuid, apiToken = "token") } returns null
                val comments = mentionComments(mentionedKey = benKey, author = anna).items
                val cache = DiffyUserDisplayNameCache()
                val service = mentionService(client = client, cache = cache)

                // WHEN the same comments are resolved twice
                service.pullRequestMentionNames(projectBasePath = basePath, organizationUrl = organizationUrl, comments = comments)
                val second = service.pullRequestMentionNames(projectBasePath = basePath, organizationUrl = organizationUrl, comments = comments)

                // THEN the negative result is cached, so the second resolve does not request the account again
                second shouldBe mapOf(benKey to DiffyBundle.message("main.branch.history.unknownUser"))
                coVerify(exactly = 1) { client.getUser(uuid = benUuid, apiToken = "token") }
            }

        @Test
        fun `pullRequestOverview - should show the conversation without loading members or looking up accounts`(): Unit =
            runBlocking {
                // GIVEN
                val client = overviewClient()
                stubTimelineSources(client, comments = mentionComments(mentionedKey = benKey, author = anna))
                val service = mentionService(client = client, cache = DiffyUserDisplayNameCache())

                // WHEN
                val overview = service.pullRequestOverview(projectBasePath = basePath, organizationUrl = organizationUrl, summary = summary)

                // THEN the conversation is shown at once, and the unnamed mention is marked pending for a later lookup
                val conversation = overview.conversation.shouldNotBeNull()
                assertSoftly(conversation) {
                    threads.size shouldBe 1
                    mentions shouldBe emptyMap()
                    mentionsPending shouldBe true
                }
                coVerify(exactly = 0) { client.listWorkspaceMembers(any(), any()) }
                coVerify(exactly = 0) { client.getUser(any(), any()) }
            }

        @Test
        fun `pullRequestOverview - should name a mention from the session cache without marking it pending`(): Unit =
            runBlocking {
                // GIVEN
                val client = overviewClient()
                stubTimelineSources(client, comments = mentionComments(mentionedKey = benKey, author = anna))
                val cache = DiffyUserDisplayNameCache()
                cache.put(uuidKey = benKey, displayName = "Ben")
                val service = mentionService(client = client, cache = cache)

                // WHEN
                val overview = service.pullRequestOverview(projectBasePath = basePath, organizationUrl = organizationUrl, summary = summary)

                // THEN
                val conversation = overview.conversation.shouldNotBeNull()
                assertSoftly(conversation) {
                    mentions shouldBe mapOf(benKey to "Ben")
                    mentionsPending shouldBe false
                }
                coVerify(exactly = 0) { client.getUser(any(), any()) }
            }

        @Test
        fun `pullRequestMentionNames - should not list workspace members when the comment authors name every mention`(): Unit =
            runBlocking {
                // GIVEN
                val client = overviewClient()
                val comments = mentionComments(mentionedKey = annaKey, author = anna).items
                val service = mentionService(client = client, cache = DiffyUserDisplayNameCache())

                // WHEN
                val names = service.pullRequestMentionNames(projectBasePath = basePath, organizationUrl = organizationUrl, comments = comments)

                // THEN
                names shouldBe mapOf(annaKey to "Anna")
                coVerify(exactly = 0) { client.listWorkspaceMembers(any(), any()) }
                coVerify(exactly = 0) { client.getUser(any(), any()) }
            }

        @Test
        fun `pullRequestMentionNames - should look up an account once when two callers resolve at the same time`(): Unit =
            runBlocking {
                // GIVEN
                val client = overviewClient()
                coEvery { client.getUser(uuid = benUuid, apiToken = "token") } coAnswers {
                    delay(50)
                    ActivityUser(uuid = benUuid, displayName = "Ben", avatarUrl = null)
                }
                val comments = mentionComments(mentionedKey = benKey, author = anna).items
                val service = mentionService(client = client, cache = DiffyUserDisplayNameCache())

                // WHEN the Activity card and an inline card resolve the same comments at once
                val results = listOf(
                    async { service.pullRequestMentionNames(projectBasePath = basePath, organizationUrl = organizationUrl, comments = comments) },
                    async { service.pullRequestMentionNames(projectBasePath = basePath, organizationUrl = organizationUrl, comments = comments) }
                ).awaitAll()

                // THEN both callers get the name, and Bitbucket is asked once
                results shouldBe listOf(mapOf(benKey to "Ben"), mapOf(benKey to "Ben"))
                coVerify(exactly = 1) { client.getUser(uuid = benUuid, apiToken = "token") }
                coVerify(exactly = 1) { client.listWorkspaceMembers(any(), any()) }
            }

        @Test
        fun `pullRequestMentionNames - should fall back to the unknown user label when the lookup fails`(): Unit =
            runBlocking {
                // GIVEN
                val client = overviewClient()
                coEvery { client.getUser(uuid = benUuid, apiToken = "token") } throws RuntimeException("Bitbucket is unavailable")
                val comments = mentionComments(mentionedKey = benKey, author = anna).items
                val service = mentionService(client = client, cache = DiffyUserDisplayNameCache())

                // WHEN
                val names = service.pullRequestMentionNames(projectBasePath = basePath, organizationUrl = organizationUrl, comments = comments)

                // THEN
                names shouldBe mapOf(benKey to DiffyBundle.message("main.branch.history.unknownUser"))
            }

        @Test
        fun `knownMentionNames - should not read the name cache when no comment mentions anyone`() {
            // GIVEN
            val service = DiffyOpenPullRequestService(
                accessTokenProvider = storeWithToken("token"),
                pullRequestClient = overviewClient(),
                readRemoteUrl = { "https://bitbucket.org/sample-workspace/sample-repo.git" },
                userNameCache = { error("The name cache must not be read without a mention") }
            )
            val comments = listOf(mentioningComment(id = 1, raw = "Plain text without a mention"))

            // WHEN
            val known = service.knownMentionNames(comments = comments)

            // THEN
            known shouldBe MentionNames.NONE
        }

        @Test
        fun `pullRequestMentionNames - should return an empty map without calling Bitbucket when a mention only sits in code`(): Unit =
            runBlocking {
                // GIVEN
                val client = overviewClient()
                val comments = listOf(mentioningComment(id = 1, raw = "Use `@{$benKey}` to mention someone"))
                val service = mentionService(client = client, cache = DiffyUserDisplayNameCache())

                // WHEN
                val names = service.pullRequestMentionNames(projectBasePath = basePath, organizationUrl = organizationUrl, comments = comments)

                // THEN
                names shouldBe emptyMap()
                coVerify(exactly = 0) { client.listWorkspaceMembers(any(), any()) }
                coVerify(exactly = 0) { client.getUser(any(), any()) }
            }

        @Test
        fun `pullRequestMentionNames - should resolve the names for the diff cards from the comment snapshot`(): Unit =
            runBlocking {
                // GIVEN
                val client = overviewClient()
                coEvery { client.getUser(uuid = benUuid, apiToken = "token") } returns ActivityUser(uuid = benUuid, displayName = "Ben", avatarUrl = null)
                val comments = listOf(mentioningComment(id = 1, raw = "Hi @{$benKey}", author = anna))
                val service = DiffyOpenPullRequestService(
                    accessTokenProvider = storeWithToken("token"),
                    pullRequestClient = client,
                    readRemoteUrl = { "https://bitbucket.org/sample-workspace/sample-repo.git" },
                    userNameCache = { DiffyUserDisplayNameCache() }
                )

                // WHEN
                val names = service.pullRequestMentionNames(projectBasePath = basePath, organizationUrl = organizationUrl, comments = comments)

                // THEN
                names shouldBe mapOf(benKey to "Ben")
            }

        private val annaUuid = "{11111111-1111-1111-1111-111111111111}"
        private val annaKey = "11111111-1111-1111-1111-111111111111"
        private val benUuid = "{22222222-2222-2222-2222-222222222222}"
        private val benKey = "22222222-2222-2222-2222-222222222222"
        private val anna = ActivityUser(uuid = annaUuid, displayName = "Anna", avatarUrl = null)

        /** A client that answers the overview calls that are not under test; a null [members] simulates a failed member listing. */
        private fun overviewClient(members: WorkspaceMembers? = WorkspaceMembers(members = emptyList(), isTruncated = false)): BitbucketPullRequestClient {
            val client = mockk<BitbucketPullRequestClient>()
            coEvery { client.countCommitsBehind(any(), any(), any(), any(), any()) } returns ItemCount(value = 0, isTruncated = false)
            coEvery { client.listBuildStatuses(any(), any(), any(), any()) } returns emptyList()
            coEvery { client.listMergeChecks(any(), any(), any(), any(), any()) } returns MergeChecksResult.Loaded(emptyList())
            coEvery { client.listTasks(any(), any(), any(), any()) } returns emptyList()
            coEvery { client.listWorkspaceMembers(any(), any()) } returns members
            return client
        }

        private fun membersOf(vararg members: ReviewerCandidate): WorkspaceMembers {
            return WorkspaceMembers(members = members.toList(), isTruncated = false)
        }

        private fun mentionService(client: BitbucketPullRequestClient, cache: DiffyUserDisplayNameCache): DiffyOpenPullRequestService {
            return DiffyOpenPullRequestService(
                accessTokenProvider = storeWithToken("token"),
                pullRequestClient = client,
                readRemoteUrl = { "https://bitbucket.org/sample-workspace/sample-repo.git" },
                userNameCache = { cache }
            )
        }

        private fun mentionComments(mentionedKey: String, author: ActivityUser, extraKey: String? = null): PagedItems<PullRequestComment> {
            val extra = extraKey?.let { key -> " and @{$key}" }.orEmpty()
            return PagedItems(
                items = listOf(mentioningComment(id = 1, raw = "Please review @{$mentionedKey}$extra", author = author)),
                isTruncated = false
            )
        }

        private fun mentioningComment(id: Long, raw: String, author: ActivityUser? = null): PullRequestComment {
            return PullRequestComment(
                id = id,
                parentId = null,
                createdOn = Instant.parse("2026-09-30T10:00:00Z"),
                author = author,
                html = "<p>Comment</p>",
                inlinePath = null,
                inlineLine = null,
                inlineSide = null,
                isResolved = false,
                isDeleted = false,
                isPending = false,
                raw = raw
            )
        }

        private fun stubTimelineSources(
            client: BitbucketPullRequestClient,
            activity: PagedItems<PullRequestActivityItem>? = PagedItems(items = emptyList(), isTruncated = false),
            comments: PagedItems<PullRequestComment>? = PagedItems(items = emptyList(), isTruncated = false),
            commits: PagedItems<PullRequestCommit>? = PagedItems(items = emptyList(), isTruncated = false)
        ) {
            coEvery { client.listActivity(any(), any(), any(), any()) } returns activity
            coEvery { client.listComments(any(), any(), any(), any()) } returns comments
            coEvery { client.listPullRequestCommits(any(), any(), any(), any()) } returns commits
            coEvery { client.getCurrentUser(any()) } returns CurrentUser(uuid = "{me}", avatarUrl = null)
        }

        private fun storeWithToken(token: String?): DiffyAccessTokenProvider {
            val store = mockk<DiffyAccessTokenProvider>()
            coEvery { store.bearerTokenOrNull() } returns token
            return store
        }
    }

    @Nested
    inner class PullRequestActionTests {
        private val basePath = "/Users/me/Projects/examplerepo"
        private val summary = pullRequest(id = 273, state = PullRequestState.Open, updatedOn = "2026-09-30T12:00:00Z")
        private val userUuid = "{11111111-1111-1111-1111-111111111111}"

        @Test
        fun `performAction - should delegate to client when configured`(): Unit =
            runBlocking {
                // GIVEN
                val client = mockk<BitbucketPullRequestClient>()
                coEvery {
                    client.performAction(
                        workspace = "my-workspace",
                        repoSlug = "examplerepo",
                        pullRequest = summary,
                        action = PullRequestAction.Approve,
                        apiToken = "token"
                    )
                } returns PullRequestActionResult.Success
                val service = DiffyOpenPullRequestService(storeWithToken("token"), client)

                // WHEN
                val result = service.performAction(
                    projectBasePath = basePath,
                    organizationUrl = organizationUrl,
                    pullRequest = summary,
                    action = PullRequestAction.Approve
                )

                // THEN
                result shouldBe PullRequestActionResult.Success
            }

        @Test
        fun `performAction - should return Failed without calling client when token missing`(): Unit =
            runBlocking {
                // GIVEN
                val client = mockk<BitbucketPullRequestClient>()
                val service = DiffyOpenPullRequestService(storeWithToken(null), client)

                // WHEN
                val result = service.performAction(
                    projectBasePath = basePath,
                    organizationUrl = organizationUrl,
                    pullRequest = summary,
                    action = PullRequestAction.Merge
                )

                // THEN
                result.shouldBeInstanceOf<PullRequestActionResult.Failed>()
                coVerify(exactly = 0) { client.performAction(any(), any(), any(), any(), any()) }
            }

        @Test
        fun `performActionFor - should send the draft update to the named repository and patch the cache`(): Unit =
            runBlocking {
                // GIVEN a cached draft in a watched repository
                val key = PullRequestCacheKey.of(
                    workspace = "my-workspace",
                    repoSlug = "watched-repo",
                    prNum = summary.id
                )
                val cached = CachedPullRequest(
                    key = key,
                    workspace = "my-workspace",
                    repoSlug = "watched-repo",
                    lastFetchedAt = Instant.parse("2026-09-30T12:00:00Z"),
                    author = null,
                    title = "Cached title",
                    state = PullRequestState.Open,
                    isDraft = true,
                    createdOn = Instant.parse("2026-09-30T12:00:00Z"),
                    updatedOn = Instant.parse("2026-09-30T12:00:00Z"),
                    closedOn = null,
                    sourceBranch = "feature/draft",
                    destinationBranch = "main",
                    commentCount = 0,
                    webUrl = "https://bitbucket.org/my-workspace/watched-repo/pull-requests/${summary.id}",
                    reviewers = emptyList(),
                    approverUuids = emptySet()
                )
                val cache = mockk<PullRequestCacheStore>()
                every { cache.get(key = key) } returns cached
                var patched: CachedPullRequest? = null
                every { cache.patch(key = key, transform = any()) } answers {
                    patched = secondArg<(CachedPullRequest) -> CachedPullRequest>()(cached)
                }
                val client = mockk<BitbucketPullRequestClient>()
                coEvery {
                    client.performAction(
                        workspace = "my-workspace",
                        repoSlug = "watched-repo",
                        pullRequest = summary,
                        action = PullRequestAction.MarkAsReady,
                        apiToken = "token"
                    )
                } returns PullRequestActionResult.Success
                val service = DiffyOpenPullRequestService(
                    accessTokenProvider = storeWithToken("token"),
                    pullRequestClient = client,
                    pullRequestCache = cache
                )

                // WHEN the action is addressed directly by workspace and slug
                val result = service.performActionFor(
                    workspace = "my-workspace",
                    repoSlug = "watched-repo",
                    pullRequest = summary,
                    action = PullRequestAction.MarkAsReady
                )

                // THEN the named repository is called and its cached entry is marked ready
                assertSoftly {
                    result shouldBe PullRequestActionResult.Success
                    patched?.isDraft shouldBe false
                }
                coVerify(exactly = 1) {
                    client.performAction(
                        workspace = "my-workspace",
                        repoSlug = "watched-repo",
                        pullRequest = summary,
                        action = PullRequestAction.MarkAsReady,
                        apiToken = "token"
                    )
                }
            }

        @Test
        fun `performActionFor - should fail without a token`(): Unit =
            runBlocking {
                // GIVEN no stored token
                val client = mockk<BitbucketPullRequestClient>()
                val service = DiffyOpenPullRequestService(storeWithToken(null), client)

                // WHEN the board requests a draft change
                val result = service.performActionFor(
                    workspace = "my-workspace",
                    repoSlug = "watched-repo",
                    pullRequest = summary,
                    action = PullRequestAction.MarkAsDraft
                )

                // THEN no request is made
                result.shouldBeInstanceOf<PullRequestActionResult.Failed>()
                coVerify(exactly = 0) { client.performAction(any(), any(), any(), any(), any()) }
            }

        @Test
        fun `declinePullRequest - should decline before posting a trimmed top-level reason comment`(): Unit =
            runBlocking {
                // GIVEN
                val client = mockk<BitbucketPullRequestClient>()
                coEvery {
                    client.performAction(
                        workspace = "my-workspace",
                        repoSlug = "examplerepo",
                        pullRequest = summary,
                        action = PullRequestAction.Decline,
                        apiToken = "token"
                    )
                } returns PullRequestActionResult.Success
                coEvery {
                    client.createComment(
                        workspace = "my-workspace",
                        repoSlug = "examplerepo",
                        pullRequestId = summary.id,
                        content = "Declined: no longer needed",
                        apiToken = "token",
                        parentCommentId = null
                    )
                } returns PullRequestActionResult.Success
                val service = DiffyOpenPullRequestService(storeWithToken("token"), client)

                // WHEN
                val result = service.declinePullRequest(
                    projectBasePath = basePath,
                    organizationUrl = organizationUrl,
                    pullRequest = summary,
                    reason = "  no longer needed  "
                )

                // THEN
                result shouldBe PullRequestDeclineResult.Success()
                coVerifyOrder {
                    client.performAction(any(), any(), any(), PullRequestAction.Decline, any())
                    client.createComment(any(), any(), any(), "Declined: no longer needed", any(), null)
                }
            }

        @Test
        fun `declinePullRequest - should skip comment for a blank reason`(): Unit =
            runBlocking {
                // GIVEN
                val client = mockk<BitbucketPullRequestClient>()
                coEvery { client.performAction(any(), any(), any(), PullRequestAction.Decline, any()) } returns PullRequestActionResult.Success
                val service = DiffyOpenPullRequestService(storeWithToken("token"), client)

                // WHEN
                val result = service.declinePullRequest(
                    projectBasePath = basePath,
                    organizationUrl = organizationUrl,
                    pullRequest = summary,
                    reason = "  \t"
                )

                // THEN
                result shouldBe PullRequestDeclineResult.Success()
                coVerify(exactly = 0) { client.createComment(any(), any(), any(), any(), any(), any()) }
            }

        @Test
        fun `declinePullRequest - should not comment when decline fails`(): Unit =
            runBlocking {
                // GIVEN
                val client = mockk<BitbucketPullRequestClient>()
                val failure = PullRequestActionResult.Failed(message = "decline rejected")
                coEvery { client.performAction(any(), any(), any(), PullRequestAction.Decline, any()) } returns failure
                val service = DiffyOpenPullRequestService(storeWithToken("token"), client)

                // WHEN
                val result = service.declinePullRequest(
                    projectBasePath = basePath,
                    organizationUrl = organizationUrl,
                    pullRequest = summary,
                    reason = "reason"
                )

                // THEN
                result shouldBe PullRequestDeclineResult.Failed(failure = failure)
                coVerify(exactly = 0) { client.createComment(any(), any(), any(), any(), any(), any()) }
            }

        @Test
        fun `declinePullRequest - should keep decline successful when comment fails`(): Unit =
            runBlocking {
                // GIVEN
                val client = mockk<BitbucketPullRequestClient>()
                val commentFailure = PullRequestActionResult.Failed(message = "comment rejected")
                coEvery { client.performAction(any(), any(), any(), PullRequestAction.Decline, any()) } returns PullRequestActionResult.Success
                coEvery { client.createComment(any(), any(), any(), any(), any(), any()) } returns commentFailure
                val service = DiffyOpenPullRequestService(storeWithToken("token"), client)

                // WHEN
                val result = service.declinePullRequest(
                    projectBasePath = basePath,
                    organizationUrl = organizationUrl,
                    pullRequest = summary,
                    reason = "reason"
                )

                // THEN
                result shouldBe PullRequestDeclineResult.Success(commentFailure = commentFailure)
            }

        @Test
        fun `declinePullRequest - should not call client when token is missing`(): Unit =
            runBlocking {
                // GIVEN
                val client = mockk<BitbucketPullRequestClient>()
                val service = DiffyOpenPullRequestService(storeWithToken(null), client)

                // WHEN
                val result = service.declinePullRequest(
                    projectBasePath = basePath,
                    organizationUrl = organizationUrl,
                    pullRequest = summary,
                    reason = "reason"
                )

                // THEN
                result.shouldBeInstanceOf<PullRequestDeclineResult.Failed>()
                coVerify(exactly = 0) { client.performAction(any(), any(), any(), any(), any()) }
            }

        @Test
        fun `pullRequestDetails - should fetch current user once and reuse it`(): Unit =
            runBlocking {
                // GIVEN
                val details = PullRequestDetails(summary = summary, isApprovedByCurrentUser = true)
                val client = mockk<BitbucketPullRequestClient>()
                coEvery { client.getCurrentUser(apiToken = "token") } returns CurrentUser(uuid = userUuid, avatarUrl = null)
                coEvery {
                    client.getPullRequestDetails(
                        workspace = "my-workspace",
                        repoSlug = "examplerepo",
                        pullRequestId = 273,
                        currentUserUuid = userUuid,
                        apiToken = "token"
                    )
                } returns details
                val service = DiffyOpenPullRequestService(storeWithToken("token"), client)

                // WHEN
                val first = service.pullRequestDetails(projectBasePath = basePath, organizationUrl = organizationUrl, pullRequestId = 273)
                val second = service.pullRequestDetails(projectBasePath = basePath, organizationUrl = organizationUrl, pullRequestId = 273)

                // THEN
                assertSoftly {
                    first shouldBe details
                    second shouldBe details
                }
                coVerify(exactly = 1) { client.getCurrentUser(apiToken = "token") }
            }

        @Test
        fun `pullRequestDetails - should return null without calling client when token missing`(): Unit =
            runBlocking {
                // GIVEN
                val client = mockk<BitbucketPullRequestClient>()
                val service = DiffyOpenPullRequestService(storeWithToken(null), client)

                // WHEN
                val details = service.pullRequestDetails(projectBasePath = basePath, organizationUrl = organizationUrl, pullRequestId = 273)

                // THEN
                details.shouldBeNull()
                coVerify(exactly = 0) { client.getCurrentUser(any()) }
            }

        private fun storeWithToken(token: String?): DiffyAccessTokenProvider {
            val store = mockk<DiffyAccessTokenProvider>()
            coEvery { store.bearerTokenOrNull() } returns token
            return store
        }
    }

    @Nested
    inner class DescriptionTests {
        private val basePath = "/Users/me/Projects/examplerepo"

        @Test
        fun `updateDescription - should preserve the title and forward raw Markdown`() =
            runBlocking {
                // GIVEN
                val client = mockk<BitbucketPullRequestClient>()
                coEvery {
                    client.updatePullRequestDescription(
                        workspace = "my-workspace",
                        repoSlug = "examplerepo",
                        pullRequestId = 273,
                        title = "PR 273",
                        description = "## Updated",
                        apiToken = "token"
                    )
                } returns PullRequestActionResult.Success
                val service = DiffyOpenPullRequestService(storeWithToken("token"), client)

                // WHEN
                val result = service.updateDescription(
                    projectBasePath = basePath,
                    organizationUrl = organizationUrl,
                    pullRequestId = 273,
                    title = "PR 273",
                    description = "## Updated"
                )

                // THEN
                result shouldBe PullRequestActionResult.Success
                coVerify(exactly = 1) {
                    client.updatePullRequestDescription(
                        workspace = "my-workspace",
                        repoSlug = "examplerepo",
                        pullRequestId = 273,
                        title = "PR 273",
                        description = "## Updated",
                        apiToken = "token"
                    )
                }
            }

        @Test
        fun `updateDescription - should return Failed without calling client when token missing`() =
            runBlocking {
                // GIVEN
                val client = mockk<BitbucketPullRequestClient>()
                val service = DiffyOpenPullRequestService(storeWithToken(null), client)

                // WHEN
                val result = service.updateDescription(
                    projectBasePath = basePath,
                    organizationUrl = organizationUrl,
                    pullRequestId = 273,
                    title = "PR 273",
                    description = "Updated"
                )

                // THEN
                result.shouldBeInstanceOf<PullRequestActionResult.Failed>()
                coVerify(exactly = 0) { client.updatePullRequestDescription(any(), any(), any(), any(), any(), any()) }
            }

        private fun storeWithToken(token: String?): DiffyAccessTokenProvider {
            val store = mockk<DiffyAccessTokenProvider>()
            coEvery { store.bearerTokenOrNull() } returns token
            return store
        }
    }

    @Nested
    inner class ReviewerTests {
        private val basePath = "/Users/me/Projects/examplerepo"
        private val summary = pullRequest(id = 273, state = PullRequestState.Open, updatedOn = "2026-09-30T12:00:00Z")
        private val existingReviewer = PullRequestReviewer(uuid = "{a}", displayName = "Anna", avatarUrl = null, status = ReviewerStatus.None)
        private val otherReviewer = PullRequestReviewer(uuid = "{b}", displayName = "Ben", avatarUrl = null, status = ReviewerStatus.Approved)

        @Test
        fun `updateReviewer - should append the added reviewer to the current reviewers`(): Unit =
            runBlocking {
                // GIVEN
                val client = clientWithReviewers(existingReviewer)
                coEvery {
                    client.updateReviewers(
                        workspace = "my-workspace",
                        repoSlug = "examplerepo",
                        pullRequestId = 273,
                        title = "PR 273",
                        reviewerUuids = listOf("{a}", "{c}"),
                        apiToken = "token"
                    )
                } returns PullRequestActionResult.Success
                val service = DiffyOpenPullRequestService(storeWithToken("token"), client)

                // WHEN
                val result = service.updateReviewer(
                    projectBasePath = basePath,
                    organizationUrl = organizationUrl,
                    pullRequestId = 273,
                    change = ReviewerChange.Add("{c}")
                )

                // THEN
                result shouldBe PullRequestActionResult.Success
            }

        @Test
        fun `updateReviewer - should keep the other reviewers when removing one`(): Unit =
            runBlocking {
                // GIVEN
                val client = clientWithReviewers(existingReviewer, otherReviewer)
                coEvery { client.updateReviewers(any(), any(), any(), any(), any(), any()) } returns PullRequestActionResult.Success
                val service = DiffyOpenPullRequestService(storeWithToken("token"), client)

                // WHEN
                service.updateReviewer(
                    projectBasePath = basePath,
                    organizationUrl = organizationUrl,
                    pullRequestId = 273,
                    change = ReviewerChange.Remove("{a}")
                )

                // THEN
                coVerify(exactly = 1) {
                    client.updateReviewers(
                        workspace = "my-workspace",
                        repoSlug = "examplerepo",
                        pullRequestId = 273,
                        title = "PR 273",
                        reviewerUuids = listOf("{b}"),
                        apiToken = "token"
                    )
                }
            }

        @Test
        fun `updateReviewer - should not send an update when the reviewer is already present`(): Unit =
            runBlocking {
                // GIVEN
                val client = clientWithReviewers(existingReviewer)
                val service = DiffyOpenPullRequestService(storeWithToken("token"), client)

                // WHEN
                val result = service.updateReviewer(
                    projectBasePath = basePath,
                    organizationUrl = organizationUrl,
                    pullRequestId = 273,
                    change = ReviewerChange.Add("{a}")
                )

                // THEN
                result shouldBe PullRequestActionResult.Success
                coVerify(exactly = 0) { client.updateReviewers(any(), any(), any(), any(), any(), any()) }
            }

        @Test
        fun `updateReviewer - should fail without updating when current reviewers cannot be loaded`(): Unit =
            runBlocking {
                // GIVEN
                val client = mockk<BitbucketPullRequestClient>()
                coEvery { client.getPullRequestDetails(any(), any(), any(), any(), any()) } returns null
                val service = DiffyOpenPullRequestService(storeWithToken("token"), client)

                // WHEN
                val result = service.updateReviewer(
                    projectBasePath = basePath,
                    organizationUrl = organizationUrl,
                    pullRequestId = 273,
                    change = ReviewerChange.Add("{c}")
                )

                // THEN
                result.shouldBeInstanceOf<PullRequestActionResult.Failed>()
                coVerify(exactly = 0) { client.updateReviewers(any(), any(), any(), any(), any(), any()) }
            }

        @Test
        fun `reviewerCandidates - should fetch workspace members once and reuse them`(): Unit =
            runBlocking {
                // GIVEN
                val member = ReviewerCandidate(uuid = "{c}", displayName = "Carla", nickname = "carla", avatarUrl = null)
                val client = mockk<BitbucketPullRequestClient>()
                coEvery {
                    client.listWorkspaceMembers(workspace = "my-workspace", apiToken = "token")
                } returns WorkspaceMembers(members = listOf(member), isTruncated = false)
                coEvery {
                    client.listEffectiveDefaultReviewers(workspace = "my-workspace", repoSlug = "examplerepo", apiToken = "token")
                } returns listOf(member)
                val service = DiffyOpenPullRequestService(storeWithToken("token"), client)

                // WHEN
                val first = service.reviewerCandidates(projectBasePath = basePath, organizationUrl = organizationUrl)
                val second = service.reviewerCandidates(projectBasePath = basePath, organizationUrl = organizationUrl)

                // THEN
                val expected = ReviewerCandidates(members = listOf(member), defaultReviewerUuids = setOf("{c}"), isTruncated = false)
                assertSoftly {
                    first shouldBe expected
                    second shouldBe expected
                }
                coVerify(exactly = 1) { client.listWorkspaceMembers(any(), any()) }
            }

        @Test
        fun `reviewerCandidates - should return members without suggestions when default reviewers fail`(): Unit =
            runBlocking {
                // GIVEN
                val member = ReviewerCandidate(uuid = "{c}", displayName = "Carla", nickname = null, avatarUrl = null)
                val client = mockk<BitbucketPullRequestClient>()
                coEvery { client.listWorkspaceMembers(any(), any()) } returns WorkspaceMembers(members = listOf(member), isTruncated = true)
                coEvery { client.listEffectiveDefaultReviewers(any(), any(), any()) } returns null
                val service = DiffyOpenPullRequestService(storeWithToken("token"), client)

                // WHEN
                val candidates = service.reviewerCandidates(projectBasePath = basePath, organizationUrl = organizationUrl)

                // THEN
                candidates shouldBe ReviewerCandidates(members = listOf(member), defaultReviewerUuids = emptySet(), isTruncated = true)
            }

        @Test
        fun `reviewerCandidates - should return null when workspace members fail`(): Unit =
            runBlocking {
                // GIVEN
                val client = mockk<BitbucketPullRequestClient>()
                coEvery { client.listWorkspaceMembers(any(), any()) } returns null
                coEvery { client.listEffectiveDefaultReviewers(any(), any(), any()) } returns
                    listOf(ReviewerCandidate(uuid = "{c}", displayName = "Carla", nickname = null, avatarUrl = null))
                val service = DiffyOpenPullRequestService(storeWithToken("token"), client)

                // WHEN
                val candidates = service.reviewerCandidates(projectBasePath = basePath, organizationUrl = organizationUrl)

                // THEN
                candidates.shouldBeNull()
            }

        @Test
        fun `defaultReviewers - should return the default reviewers without loading the workspace members`(): Unit =
            runBlocking {
                // GIVEN
                val defaultReviewers = listOf(
                    ReviewerCandidate(uuid = "{a}", displayName = "Anna", nickname = null, avatarUrl = "https://avatar/a"),
                    ReviewerCandidate(uuid = "{b}", displayName = "Bob", nickname = null, avatarUrl = null)
                )
                val client = mockk<BitbucketPullRequestClient>()
                coEvery {
                    client.listEffectiveDefaultReviewers(
                        workspace = "my-workspace",
                        repoSlug = "examplerepo",
                        apiToken = "token"
                    )
                } returns defaultReviewers
                val service = DiffyOpenPullRequestService(storeWithToken("token"), client)

                // WHEN
                val result = service.defaultReviewers(projectBasePath = basePath, organizationUrl = organizationUrl)

                // THEN
                result shouldBe defaultReviewers
                coVerify(exactly = 0) { client.listWorkspaceMembers(any(), any()) }
            }

        @Test
        fun `defaultReviewers - should return null when the default reviewers cannot be loaded`(): Unit =
            runBlocking {
                // GIVEN
                val client = mockk<BitbucketPullRequestClient>()
                coEvery { client.listEffectiveDefaultReviewers(any(), any(), any()) } returns null
                val service = DiffyOpenPullRequestService(storeWithToken("token"), client)

                // WHEN
                val result = service.defaultReviewers(projectBasePath = basePath, organizationUrl = organizationUrl)

                // THEN
                result.shouldBeNull()
            }

        @Test
        fun `defaultReviewers - should return null without a stored token`(): Unit =
            runBlocking {
                // GIVEN
                val client = mockk<BitbucketPullRequestClient>()
                val service = DiffyOpenPullRequestService(storeWithToken(null), client)

                // WHEN
                val result = service.defaultReviewers(projectBasePath = basePath, organizationUrl = organizationUrl)

                // THEN
                result.shouldBeNull()
                coVerify(exactly = 0) { client.listEffectiveDefaultReviewers(any(), any(), any()) }
            }

        @Test
        fun `defaultReviewers - should return null when the client throws`(): Unit =
            runBlocking {
                // GIVEN
                val client = mockk<BitbucketPullRequestClient>()
                coEvery {
                    client.listEffectiveDefaultReviewers(any(), any(), any())
                } throws IllegalStateException("boom")
                val service = DiffyOpenPullRequestService(storeWithToken("token"), client)

                // WHEN
                val result = service.defaultReviewers(projectBasePath = basePath, organizationUrl = organizationUrl)

                // THEN
                result.shouldBeNull()
            }

        private fun clientWithReviewers(vararg reviewers: PullRequestReviewer): BitbucketPullRequestClient {
            val client = mockk<BitbucketPullRequestClient>()
            coEvery {
                client.getPullRequestDetails(
                    workspace = "my-workspace",
                    repoSlug = "examplerepo",
                    pullRequestId = 273,
                    currentUserUuid = null,
                    apiToken = "token"
                )
            } returns PullRequestDetails(summary = summary, isApprovedByCurrentUser = false, reviewers = reviewers.toList())
            return client
        }

        private fun storeWithToken(token: String?): DiffyAccessTokenProvider {
            val store = mockk<DiffyAccessTokenProvider>()
            coEvery { store.bearerTokenOrNull() } returns token
            return store
        }
    }

    @Nested
    inner class MentionWorkspaceMembersTests {
        private val basePath = "/Users/me/Projects/examplerepo"
        private val member = ReviewerCandidate(uuid = "{c}", displayName = "Carla", nickname = "carla", avatarUrl = null, accountId = "712020:aaaa-bbbb")

        @Test
        fun `mentionWorkspaceMembers - should return the members`(): Unit =
            runBlocking {
                // GIVEN
                val client = mockk<BitbucketPullRequestClient>()
                coEvery { client.listWorkspaceMembers(workspace = "my-workspace", apiToken = "token") } returns
                    WorkspaceMembers(members = listOf(member), isTruncated = false)
                val service = DiffyOpenPullRequestService(storeWithToken("token"), client)

                // WHEN
                val members = service.mentionWorkspaceMembers(projectBasePath = basePath, organizationUrl = organizationUrl)

                // THEN
                members shouldBe WorkspaceMembers(members = listOf(member), isTruncated = false)
            }

        @Test
        fun `mentionWorkspaceMembers - should use the member cache on the second call`(): Unit =
            runBlocking {
                // GIVEN
                val client = mockk<BitbucketPullRequestClient>()
                coEvery { client.listWorkspaceMembers(any(), any()) } returns WorkspaceMembers(members = listOf(member), isTruncated = false)
                val service = DiffyOpenPullRequestService(storeWithToken("token"), client)

                // WHEN
                service.mentionWorkspaceMembers(projectBasePath = basePath, organizationUrl = organizationUrl)
                service.mentionWorkspaceMembers(projectBasePath = basePath, organizationUrl = organizationUrl)

                // THEN
                coVerify(exactly = 1) { client.listWorkspaceMembers(any(), any()) }
            }

        @Test
        fun `mentionWorkspaceMembers - should return null without a token`(): Unit =
            runBlocking {
                // GIVEN
                val client = mockk<BitbucketPullRequestClient>()
                val service = DiffyOpenPullRequestService(storeWithToken(null), client)

                // WHEN
                val members = service.mentionWorkspaceMembers(projectBasePath = basePath, organizationUrl = organizationUrl)

                // THEN
                members.shouldBeNull()
                coVerify(exactly = 0) { client.listWorkspaceMembers(any(), any()) }
            }

        @Test
        fun `mentionWorkspaceMembers - should return null when the client returns null`(): Unit =
            runBlocking {
                // GIVEN
                val client = mockk<BitbucketPullRequestClient>()
                coEvery { client.listWorkspaceMembers(any(), any()) } returns null
                val service = DiffyOpenPullRequestService(storeWithToken("token"), client)

                // WHEN
                val members = service.mentionWorkspaceMembers(projectBasePath = basePath, organizationUrl = organizationUrl)

                // THEN
                members.shouldBeNull()
            }

        private fun storeWithToken(token: String?): DiffyAccessTokenProvider {
            val store = mockk<DiffyAccessTokenProvider>()
            coEvery { store.bearerTokenOrNull() } returns token
            return store
        }
    }

    @Nested
    inner class TaskChangeTests {
        private val basePath = "/Users/me/Projects/examplerepo"

        @Test
        fun `applyTaskChange - should create the task when configured`(): Unit =
            runBlocking {
                // GIVEN
                val client = mockk<BitbucketPullRequestClient>()
                coEvery {
                    client.createTask(workspace = "my-workspace", repoSlug = "examplerepo", pullRequestId = 273, content = "Add tests", apiToken = "token")
                } returns PullRequestActionResult.Success
                val service = DiffyOpenPullRequestService(storeWithToken("token"), client)

                // WHEN
                val result = service.applyTaskChange(
                    projectBasePath = basePath,
                    organizationUrl = organizationUrl,
                    pullRequestId = 273,
                    change = TaskChange.Create("Add tests")
                )

                // THEN
                result shouldBe PullRequestActionResult.Success
            }

        @Test
        fun `applyTaskChange - should update only the state of every task when resolving`(): Unit =
            runBlocking {
                // GIVEN
                val client = mockk<BitbucketPullRequestClient>()
                coEvery { client.updateTask(any(), any(), any(), any(), any(), any(), any()) } returns PullRequestActionResult.Success
                val service = DiffyOpenPullRequestService(storeWithToken("token"), client)

                // WHEN
                val result = service.applyTaskChange(
                    projectBasePath = basePath,
                    organizationUrl = organizationUrl,
                    pullRequestId = 273,
                    change = TaskChange.SetResolved(taskIds = listOf(1, 2), resolved = true)
                )

                // THEN
                result shouldBe PullRequestActionResult.Success
                listOf(1L, 2L).forEach { taskId ->
                    coVerify(exactly = 1) {
                        client.updateTask(
                            workspace = "my-workspace",
                            repoSlug = "examplerepo",
                            pullRequestId = 273,
                            taskId = taskId,
                            content = null,
                            resolved = true,
                            apiToken = "token"
                        )
                    }
                }
            }

        @Test
        fun `applyTaskChange - should update text and then delete tasks when saving edits`(): Unit =
            runBlocking {
                // GIVEN
                val client = mockk<BitbucketPullRequestClient>()
                coEvery { client.updateTask(any(), any(), any(), any(), any(), any(), any()) } returns PullRequestActionResult.Success
                coEvery { client.deleteTask(any(), any(), any(), any(), any()) } returns PullRequestActionResult.Success
                val service = DiffyOpenPullRequestService(storeWithToken("token"), client)
                val edits = TaskEdits(contentUpdates = mapOf(1L to "Renamed"), deletedIds = setOf(2L))

                // WHEN
                val result = service.applyTaskChange(
                    projectBasePath = basePath,
                    organizationUrl = organizationUrl,
                    pullRequestId = 273,
                    change = TaskChange.Edit(edits)
                )

                // THEN
                result shouldBe PullRequestActionResult.Success
                coVerifyOrder {
                    client.updateTask(
                        workspace = "my-workspace",
                        repoSlug = "examplerepo",
                        pullRequestId = 273,
                        taskId = 1,
                        content = "Renamed",
                        resolved = null,
                        apiToken = "token"
                    )
                    client.deleteTask(workspace = "my-workspace", repoSlug = "examplerepo", pullRequestId = 273, taskId = 2, apiToken = "token")
                }
            }

        @Test
        fun `applyTaskChange - should stop at the first failure`(): Unit =
            runBlocking {
                // GIVEN
                val failure = PullRequestActionResult.Failed(message = "Forbidden")
                val client = mockk<BitbucketPullRequestClient>()
                coEvery { client.updateTask(any(), any(), any(), taskId = 1, any(), any(), any()) } returns failure
                val service = DiffyOpenPullRequestService(storeWithToken("token"), client)
                val edits = TaskEdits(contentUpdates = mapOf(1L to "Renamed"), deletedIds = setOf(2L))

                // WHEN
                val result = service.applyTaskChange(
                    projectBasePath = basePath,
                    organizationUrl = organizationUrl,
                    pullRequestId = 273,
                    change = TaskChange.Edit(edits)
                )

                // THEN
                result shouldBe failure
                coVerify(exactly = 0) { client.deleteTask(any(), any(), any(), any(), any()) }
            }

        @Test
        fun `applyTaskChange - should return Failed without calling client when token missing`(): Unit =
            runBlocking {
                // GIVEN
                val client = mockk<BitbucketPullRequestClient>()
                val service = DiffyOpenPullRequestService(storeWithToken(null), client)

                // WHEN
                val result = service.applyTaskChange(
                    projectBasePath = basePath,
                    organizationUrl = organizationUrl,
                    pullRequestId = 273,
                    change = TaskChange.Create("Add tests")
                )

                // THEN
                result.shouldBeInstanceOf<PullRequestActionResult.Failed>()
                coVerify(exactly = 0) { client.createTask(any(), any(), any(), any(), any(), any()) }
            }

        @Test
        fun `applyTaskChange - should pass the comment id when creating a comment task`(): Unit =
            runBlocking {
                // GIVEN
                val client = mockk<BitbucketPullRequestClient>()
                coEvery {
                    client.createTask(
                        workspace = "my-workspace",
                        repoSlug = "examplerepo",
                        pullRequestId = 273,
                        content = "Add tests",
                        apiToken = "token",
                        commentId = 42
                    )
                } returns PullRequestActionResult.Success
                val service = DiffyOpenPullRequestService(storeWithToken("token"), client)

                // WHEN
                val result = service.applyTaskChange(
                    projectBasePath = basePath,
                    organizationUrl = organizationUrl,
                    pullRequestId = 273,
                    change = TaskChange.Create(content = "Add tests", commentId = 42)
                )

                // THEN
                result shouldBe PullRequestActionResult.Success
                coVerify(exactly = 1) {
                    client.createTask(
                        workspace = "my-workspace",
                        repoSlug = "examplerepo",
                        pullRequestId = 273,
                        content = "Add tests",
                        apiToken = "token",
                        commentId = 42
                    )
                }
            }

        @Test
        fun `listPullRequestTasks - should return the client's tasks`(): Unit =
            runBlocking {
                // GIVEN
                val tasks = listOf(PullRequestTask(id = 11, content = "Add tests", isResolved = false, commentId = 42))
                val client = mockk<BitbucketPullRequestClient>()
                coEvery {
                    client.listTasks(workspace = "my-workspace", repoSlug = "examplerepo", pullRequestId = 273, apiToken = "token")
                } returns tasks
                val service = DiffyOpenPullRequestService(storeWithToken("token"), client)

                // WHEN
                val result = service.listPullRequestTasks(projectBasePath = basePath, organizationUrl = organizationUrl, pullRequestId = 273)

                // THEN
                result shouldBe tasks
            }

        @Test
        fun `listPullRequestTasks - should return null when the target cannot be resolved`(): Unit =
            runBlocking {
                // GIVEN
                val client = mockk<BitbucketPullRequestClient>()
                val service = DiffyOpenPullRequestService(storeWithToken(null), client)

                // WHEN
                val result = service.listPullRequestTasks(projectBasePath = basePath, organizationUrl = organizationUrl, pullRequestId = 273)

                // THEN
                result.shouldBeNull()
                coVerify(exactly = 0) { client.listTasks(any(), any(), any(), any()) }
            }

        private fun storeWithToken(token: String?): DiffyAccessTokenProvider {
            val store = mockk<DiffyAccessTokenProvider>()
            coEvery { store.bearerTokenOrNull() } returns token
            return store
        }
    }

    @Nested
    inner class CommentTests {
        private val basePath = "/Users/me/Projects/examplerepo"

        @Test
        fun `addComment - should create the comment when configured`(): Unit =
            runBlocking {
                // GIVEN
                val client = mockk<BitbucketPullRequestClient>()
                coEvery {
                    client.createComment(
                        workspace = "my-workspace",
                        repoSlug = "examplerepo",
                        pullRequestId = 273,
                        content = "**Looks good**",
                        apiToken = "token",
                        parentCommentId = null
                    )
                } returns PullRequestActionResult.Success
                val service = DiffyOpenPullRequestService(storeWithToken("token"), client)

                // WHEN
                val result = service.addComment(
                    projectBasePath = basePath,
                    organizationUrl = organizationUrl,
                    pullRequestId = 273,
                    content = "**Looks good**"
                )

                // THEN a top level comment carries no parent
                result shouldBe PullRequestActionResult.Success
                coVerify(exactly = 1) {
                    client.createComment(
                        workspace = "my-workspace",
                        repoSlug = "examplerepo",
                        pullRequestId = 273,
                        content = "**Looks good**",
                        apiToken = "token",
                        parentCommentId = null
                    )
                }
            }

        @Test
        fun `addComment - should return the client failure`(): Unit =
            runBlocking {
                // GIVEN
                val failure = PullRequestActionResult.Failed(message = "Forbidden")
                val client = mockk<BitbucketPullRequestClient>()
                coEvery { client.createComment(any(), any(), any(), any(), any(), any()) } returns failure
                val service = DiffyOpenPullRequestService(storeWithToken("token"), client)

                // WHEN
                val result = service.addComment(projectBasePath = basePath, organizationUrl = organizationUrl, pullRequestId = 273, content = "Hi")

                // THEN
                result shouldBe failure
            }

        @Test
        fun `addComment - should return Failed without calling client when token missing`(): Unit =
            runBlocking {
                // GIVEN
                val client = mockk<BitbucketPullRequestClient>()
                val service = DiffyOpenPullRequestService(storeWithToken(null), client)

                // WHEN
                val result = service.addComment(projectBasePath = basePath, organizationUrl = organizationUrl, pullRequestId = 273, content = "Hi")

                // THEN
                result.shouldBeInstanceOf<PullRequestActionResult.Failed>()
                coVerify(exactly = 0) { client.createComment(any(), any(), any(), any(), any(), any()) }
            }

        @Test
        fun `applyCommentChange - should create a path-only file-scoped comment`(): Unit =
            runBlocking {
                // GIVEN
                val client = mockk<BitbucketPullRequestClient>()
                coEvery {
                    client.createComment(
                        workspace = "my-workspace",
                        repoSlug = "examplerepo",
                        pullRequestId = 273,
                        content = "Review this file",
                        apiToken = "token",
                        parentCommentId = null,
                        inlinePath = "src/Foo.kt"
                    )
                } returns PullRequestActionResult.Success
                val service = DiffyOpenPullRequestService(storeWithToken("token"), client)

                // WHEN
                val result = service.applyCommentChange(
                    projectBasePath = basePath,
                    organizationUrl = organizationUrl,
                    pullRequestId = 273,
                    change = CommentChange.CreateFileScoped(content = "Review this file", path = "src/Foo.kt")
                )

                // THEN
                result shouldBe PullRequestActionResult.Success
                coVerify(exactly = 1) {
                    client.createComment(
                        workspace = "my-workspace",
                        repoSlug = "examplerepo",
                        pullRequestId = 273,
                        content = "Review this file",
                        apiToken = "token",
                        parentCommentId = null,
                        inlinePath = "src/Foo.kt"
                    )
                }
            }

        @Test
        fun `applyCommentChange - should anchor an AFTER-side line comment with inline to`(): Unit =
            runBlocking {
                // GIVEN
                val client = mockk<BitbucketPullRequestClient>()
                coEvery {
                    client.createComment(
                        workspace = "my-workspace",
                        repoSlug = "examplerepo",
                        pullRequestId = 273,
                        content = "Nit here",
                        apiToken = "token",
                        parentCommentId = null,
                        inlinePath = "src/Foo.kt",
                        inlineLine = 42,
                        inlineSide = InlineCommentSide.AFTER
                    )
                } returns PullRequestActionResult.Success
                val service = DiffyOpenPullRequestService(storeWithToken("token"), client)

                // WHEN
                val result = service.applyCommentChange(
                    projectBasePath = basePath,
                    organizationUrl = organizationUrl,
                    pullRequestId = 273,
                    change = CommentChange.CreateInlineLine(
                        content = "Nit here",
                        path = "src/Foo.kt",
                        line = 42,
                        side = InlineCommentSide.AFTER
                    )
                )

                // THEN
                result shouldBe PullRequestActionResult.Success
                coVerify(exactly = 1) {
                    client.createComment(
                        workspace = "my-workspace",
                        repoSlug = "examplerepo",
                        pullRequestId = 273,
                        content = "Nit here",
                        apiToken = "token",
                        parentCommentId = null,
                        inlinePath = "src/Foo.kt",
                        inlineLine = 42,
                        inlineSide = InlineCommentSide.AFTER
                    )
                }
            }

        @Test
        fun `applyCommentChange - should anchor a BEFORE-side line comment with inline from`(): Unit =
            runBlocking {
                // GIVEN
                val client = mockk<BitbucketPullRequestClient>()
                coEvery {
                    client.createComment(
                        workspace = "my-workspace",
                        repoSlug = "examplerepo",
                        pullRequestId = 273,
                        content = "Was this removed?",
                        apiToken = "token",
                        parentCommentId = null,
                        inlinePath = "src/Foo.kt",
                        inlineLine = 7,
                        inlineSide = InlineCommentSide.BEFORE
                    )
                } returns PullRequestActionResult.Success
                val service = DiffyOpenPullRequestService(storeWithToken("token"), client)

                // WHEN
                val result = service.applyCommentChange(
                    projectBasePath = basePath,
                    organizationUrl = organizationUrl,
                    pullRequestId = 273,
                    change = CommentChange.CreateInlineLine(
                        content = "Was this removed?",
                        path = "src/Foo.kt",
                        line = 7,
                        side = InlineCommentSide.BEFORE
                    )
                )

                // THEN
                result shouldBe PullRequestActionResult.Success
                coVerify(exactly = 1) {
                    client.createComment(
                        workspace = "my-workspace",
                        repoSlug = "examplerepo",
                        pullRequestId = 273,
                        content = "Was this removed?",
                        apiToken = "token",
                        parentCommentId = null,
                        inlinePath = "src/Foo.kt",
                        inlineLine = 7,
                        inlineSide = InlineCommentSide.BEFORE
                    )
                }
            }

        @Test
        fun `applyCommentChange - should fail a line comment with a blank path without calling the client`(): Unit =
            runBlocking {
                // GIVEN
                val client = mockk<BitbucketPullRequestClient>()
                val service = DiffyOpenPullRequestService(storeWithToken("token"), client)

                // WHEN
                val result = service.applyCommentChange(
                    projectBasePath = basePath,
                    organizationUrl = organizationUrl,
                    pullRequestId = 273,
                    change = CommentChange.CreateInlineLine(content = "Note", path = "   ", line = 3, side = InlineCommentSide.AFTER)
                )

                // THEN
                result.shouldBeInstanceOf<PullRequestActionResult.Failed>()
                coVerify(exactly = 0) { client.createComment(any(), any(), any(), any(), any(), any(), any(), any(), any()) }
            }

        @Test
        fun `applyCommentChange - should carry the parent comment id of a reply`(): Unit =
            runBlocking {
                // GIVEN
                val client = mockk<BitbucketPullRequestClient>()
                coEvery {
                    client.createComment(
                        workspace = "my-workspace",
                        repoSlug = "examplerepo",
                        pullRequestId = 273,
                        content = "Agreed",
                        apiToken = "token",
                        parentCommentId = 17
                    )
                } returns PullRequestActionResult.Success
                val service = DiffyOpenPullRequestService(storeWithToken("token"), client)

                // WHEN
                val result = service.applyCommentChange(
                    projectBasePath = basePath,
                    organizationUrl = organizationUrl,
                    pullRequestId = 273,
                    change = CommentChange.Reply(commentId = 17, content = "Agreed")
                )

                // THEN
                result shouldBe PullRequestActionResult.Success
            }

        @Test
        fun `applyCommentChange - should update the content without resolving when editing`(): Unit =
            runBlocking {
                // GIVEN
                val client = mockk<BitbucketPullRequestClient>()
                coEvery {
                    client.updateComment(
                        workspace = "my-workspace",
                        repoSlug = "examplerepo",
                        pullRequestId = 273,
                        commentId = 17,
                        content = "Renamed",
                        apiToken = "token"
                    )
                } returns PullRequestActionResult.Success
                val service = DiffyOpenPullRequestService(storeWithToken("token"), client)

                // WHEN
                val result = service.applyCommentChange(
                    projectBasePath = basePath,
                    organizationUrl = organizationUrl,
                    pullRequestId = 273,
                    change = CommentChange.Edit(commentId = 17, content = "Renamed")
                )

                // THEN
                result shouldBe PullRequestActionResult.Success
            }

        @Test
        fun `applyCommentChange - should resolve through the resolve endpoint`(): Unit =
            runBlocking {
                // GIVEN
                val client = mockk<BitbucketPullRequestClient>()
                coEvery {
                    client.resolveCommentThread(
                        workspace = "my-workspace",
                        repoSlug = "examplerepo",
                        pullRequestId = 273,
                        commentId = 17,
                        apiToken = "token"
                    )
                } returns PullRequestActionResult.Success
                val service = DiffyOpenPullRequestService(storeWithToken("token"), client)

                // WHEN
                val result = service.applyCommentChange(
                    projectBasePath = basePath,
                    organizationUrl = organizationUrl,
                    pullRequestId = 273,
                    change = CommentChange.Resolve(commentId = 17)
                )

                // THEN
                result shouldBe PullRequestActionResult.Success
                coVerify(exactly = 1) {
                    client.resolveCommentThread(
                        workspace = "my-workspace",
                        repoSlug = "examplerepo",
                        pullRequestId = 273,
                        commentId = 17,
                        apiToken = "token"
                    )
                }
            }

        @Test
        fun `applyCommentChange - should reopen through the resolve endpoint`(): Unit =
            runBlocking {
                // GIVEN
                val client = mockk<BitbucketPullRequestClient>()
                coEvery {
                    client.reopenCommentThread(
                        workspace = "my-workspace",
                        repoSlug = "examplerepo",
                        pullRequestId = 273,
                        commentId = 17,
                        apiToken = "token"
                    )
                } returns PullRequestActionResult.Success
                val service = DiffyOpenPullRequestService(storeWithToken("token"), client)

                // WHEN
                val result = service.applyCommentChange(
                    projectBasePath = basePath,
                    organizationUrl = organizationUrl,
                    pullRequestId = 273,
                    change = CommentChange.Unresolve(commentId = 17)
                )

                // THEN
                result shouldBe PullRequestActionResult.Success
            }

        @Test
        fun `applyCommentChange - should return Failed without calling client when token missing`(): Unit =
            runBlocking {
                // GIVEN
                val client = mockk<BitbucketPullRequestClient>()
                val service = DiffyOpenPullRequestService(storeWithToken(null), client)

                // WHEN
                val result = service.applyCommentChange(
                    projectBasePath = basePath,
                    organizationUrl = organizationUrl,
                    pullRequestId = 273,
                    change = CommentChange.Resolve(commentId = 17)
                )

                // THEN
                result.shouldBeInstanceOf<PullRequestActionResult.Failed>()
                coVerify(exactly = 0) { client.resolveCommentThread(any(), any(), any(), any(), any()) }
                coVerify(exactly = 0) { client.reopenCommentThread(any(), any(), any(), any(), any()) }
            }

        @Test
        fun `applyCommentChange - should delete a comment`(): Unit =
            runBlocking {
                // GIVEN
                val client = mockk<BitbucketPullRequestClient>()
                coEvery {
                    client.deleteComment(
                        workspace = "my-workspace",
                        repoSlug = "examplerepo",
                        pullRequestId = 273,
                        commentId = 17,
                        apiToken = "token"
                    )
                } returns PullRequestActionResult.Success
                val service = DiffyOpenPullRequestService(storeWithToken("token"), client)

                // WHEN
                val result = service.applyCommentChange(
                    projectBasePath = basePath,
                    organizationUrl = organizationUrl,
                    pullRequestId = 273,
                    change = CommentChange.Delete(commentId = 17)
                )

                // THEN
                result shouldBe PullRequestActionResult.Success
            }

        @Test
        fun `applyCommentChange - should return the delete client failure`(): Unit =
            runBlocking {
                // GIVEN
                val failure = PullRequestActionResult.Failed(message = "Forbidden")
                val client = mockk<BitbucketPullRequestClient>()
                coEvery { client.deleteComment(any(), any(), any(), any(), any()) } returns failure
                val service = DiffyOpenPullRequestService(storeWithToken("token"), client)

                // WHEN
                val result = service.applyCommentChange(
                    projectBasePath = basePath,
                    organizationUrl = organizationUrl,
                    pullRequestId = 273,
                    change = CommentChange.Delete(commentId = 17)
                )

                // THEN
                result shouldBe failure
            }

        @Test
        fun `applyCommentChange - delete should return Failed without calling client when token missing`() =
            runBlocking {
                // GIVEN
                val client = mockk<BitbucketPullRequestClient>()
                val service = DiffyOpenPullRequestService(storeWithToken(null), client)

                // WHEN
                val result = service.applyCommentChange(
                    projectBasePath = basePath,
                    organizationUrl = organizationUrl,
                    pullRequestId = 273,
                    change = CommentChange.Delete(commentId = 17)
                )

                // THEN
                result.shouldBeInstanceOf<PullRequestActionResult.Failed>()
                coVerify(exactly = 0) { client.deleteComment(any(), any(), any(), any(), any()) }
            }

        private fun storeWithToken(token: String?): DiffyAccessTokenProvider {
            val store = mockk<DiffyAccessTokenProvider>()
            coEvery { store.bearerTokenOrNull() } returns token
            return store
        }
    }

    @Nested
    inner class PullRequestCommitsTests {
        private val basePath = "/Users/me/Projects/examplerepo"
        private val commit = PullRequestCommit(
            hash = "abc123",
            message = "Add the review bar",
            date = Instant.parse("2026-09-30T12:00:00Z"),
            author = ActivityUser(uuid = "{author}", displayName = "John Smith", avatarUrl = null),
            url = null
        )

        @Test
        fun `pullRequestCommits - should return the client result and delegate exactly once`(): Unit =
            runBlocking {
                // GIVEN
                val expected = PagedItems(items = listOf(commit), isTruncated = false)
                val client = mockk<BitbucketPullRequestClient>()
                coEvery {
                    client.listPullRequestCommits(
                        workspace = "my-workspace",
                        repoSlug = "examplerepo",
                        pullRequestId = 273,
                        apiToken = "token"
                    )
                } returns expected
                val service = DiffyOpenPullRequestService(storeWithToken("token"), client)

                // WHEN
                val commits = service.pullRequestCommits(
                    projectBasePath = basePath,
                    organizationUrl = organizationUrl,
                    pullRequestId = 273
                )

                // THEN
                commits shouldBe expected
                coVerify(exactly = 1) {
                    client.listPullRequestCommits(
                        workspace = "my-workspace",
                        repoSlug = "examplerepo",
                        pullRequestId = 273,
                        apiToken = "token"
                    )
                }
            }

        @Test
        fun `pullRequestCommits - should return null without calling client when token missing`(): Unit =
            runBlocking {
                // GIVEN
                val client = mockk<BitbucketPullRequestClient>()
                val service = DiffyOpenPullRequestService(storeWithToken(null), client)

                // WHEN
                val commits = service.pullRequestCommits(
                    projectBasePath = basePath,
                    organizationUrl = organizationUrl,
                    pullRequestId = 273
                )

                // THEN
                commits.shouldBeNull()
                coVerify(exactly = 0) { client.listPullRequestCommits(any(), any(), any(), any()) }
            }

        private fun storeWithToken(token: String?): DiffyAccessTokenProvider {
            val store = mockk<DiffyAccessTokenProvider>()
            coEvery { store.bearerTokenOrNull() } returns token
            return store
        }
    }

    @Nested
    inner class NewPullRequestTests {
        private val basePath = "/Users/me/Projects/examplerepo"

        @Test
        fun `repositoryBranches - should return null without calling client when token missing`(): Unit =
            runBlocking {
                // GIVEN
                val client = mockk<BitbucketPullRequestClient>()
                val service = DiffyOpenPullRequestService(storeWithToken(null), client)

                // WHEN
                val result = service.repositoryBranches(projectBasePath = basePath, organizationUrl = organizationUrl)

                // THEN
                result.shouldBeNull()
                coVerify(exactly = 0) { client.listBranches(any(), any(), any()) }
            }

        @Test
        fun `repositoryBranches - should load branches and main branch for the resolved repository`(): Unit =
            runBlocking {
                // GIVEN
                val client = mockk<BitbucketPullRequestClient>()
                coEvery { client.listBranches("my-workspace", "examplerepo", "token") } returns
                    RepositoryBranches(names = listOf("main", "feature/x"), isTruncated = false)
                coEvery { client.getMainBranchName("my-workspace", "examplerepo", "token") } returns "main"
                val service = DiffyOpenPullRequestService(storeWithToken("token"), client)

                // WHEN
                val result = service.repositoryBranches(projectBasePath = basePath, organizationUrl = organizationUrl)

                // THEN
                assertSoftly {
                    result?.branches?.names shouldBe listOf("main", "feature/x")
                    result?.mainBranchName shouldBe "main"
                }
            }

        @Test
        fun `mainBranchNameFor - should return null without calling client when token missing`(): Unit =
            runBlocking {
                // GIVEN
                val client = mockk<BitbucketPullRequestClient>()
                val service = DiffyOpenPullRequestService(storeWithToken(null), client)

                // WHEN
                val result = service.mainBranchNameFor(workspace = "my-workspace", repoSlug = "examplerepo")

                // THEN
                result.shouldBeNull()
                coVerify(exactly = 0) { client.getMainBranchName(any(), any(), any()) }
            }

        @Test
        fun `mainBranchNameFor - should return the name the client reports`(): Unit =
            runBlocking {
                // GIVEN
                val client = mockk<BitbucketPullRequestClient>()
                coEvery { client.getMainBranchName("my-workspace", "examplerepo", "token") } returns "trunk"
                val service = DiffyOpenPullRequestService(storeWithToken("token"), client)

                // WHEN
                val result = service.mainBranchNameFor(workspace = "my-workspace", repoSlug = "examplerepo")

                // THEN
                result shouldBe "trunk"
            }

        @Test
        fun `mainBranchNameFor - should return null when the client throws`(): Unit =
            runBlocking {
                // GIVEN
                val client = mockk<BitbucketPullRequestClient>()
                coEvery { client.getMainBranchName("my-workspace", "examplerepo", "token") } throws RuntimeException("boom")
                val service = DiffyOpenPullRequestService(storeWithToken("token"), client)

                // WHEN
                val result = service.mainBranchNameFor(workspace = "my-workspace", repoSlug = "examplerepo")

                // THEN
                result.shouldBeNull()
            }

        @Test
        fun `mainBranchNameFor - should rethrow a CancellationException`(): Unit =
            runBlocking {
                // GIVEN
                val client = mockk<BitbucketPullRequestClient>()
                coEvery { client.getMainBranchName("my-workspace", "examplerepo", "token") } throws CancellationException("cancelled")
                val service = DiffyOpenPullRequestService(storeWithToken("token"), client)

                // WHEN / THEN
                shouldThrow<CancellationException> {
                    service.mainBranchNameFor(workspace = "my-workspace", repoSlug = "examplerepo")
                }
            }

        @Test
        fun `findOpenPullRequest - should return Failed without calling client when token missing`(): Unit =
            runBlocking {
                // GIVEN
                val client = mockk<BitbucketPullRequestClient>()
                val service = DiffyOpenPullRequestService(storeWithToken(null), client)

                // WHEN
                val result = service.findOpenPullRequest(
                    projectBasePath = basePath,
                    organizationUrl = organizationUrl,
                    sourceBranch = "feature/x",
                    destinationBranch = "main"
                )

                // THEN
                result.shouldBeInstanceOf<ExistingPullRequestLookupResult.Failed>()
                coVerify(exactly = 0) { client.findOpenPullRequest(any(), any(), any(), any(), any()) }
            }

        @Test
        fun `findOpenPullRequest - should delegate to the client with the resolved repository`(): Unit =
            runBlocking {
                // GIVEN
                val client = mockk<BitbucketPullRequestClient>()
                coEvery {
                    client.findOpenPullRequest("my-workspace", "examplerepo", "feature/x", "main", "token")
                } returns ExistingPullRequestLookupResult.None
                val service = DiffyOpenPullRequestService(storeWithToken("token"), client)

                // WHEN
                val result = service.findOpenPullRequest(
                    projectBasePath = basePath,
                    organizationUrl = organizationUrl,
                    sourceBranch = "feature/x",
                    destinationBranch = "main"
                )

                // THEN
                result shouldBe ExistingPullRequestLookupResult.None
            }

        @Test
        fun `createPullRequest - should return Failed without calling client when token missing`(): Unit =
            runBlocking {
                // GIVEN
                val client = mockk<BitbucketPullRequestClient>()
                val service = DiffyOpenPullRequestService(storeWithToken(null), client)

                // WHEN
                val result = service.createPullRequest(
                    projectBasePath = basePath,
                    organizationUrl = organizationUrl,
                    request = newRequest()
                )

                // THEN
                result.shouldBeInstanceOf<CreatePullRequestResult.Failed>()
                coVerify(exactly = 0) { client.createPullRequest(any(), any(), any(), any()) }
            }

        @Test
        fun `createPullRequest - should delegate to the client with the resolved repository`(): Unit =
            runBlocking {
                // GIVEN
                val client = mockk<BitbucketPullRequestClient>()
                val request = newRequest()
                val created = CreatePullRequestResult.Created(summary = pullRequest(id = 5, state = PullRequestState.Open, updatedOn = "2026-09-30T12:00:00Z"))
                coEvery { client.createPullRequest("my-workspace", "examplerepo", request, "token") } returns created
                val service = DiffyOpenPullRequestService(storeWithToken("token"), client)

                // WHEN
                val result = service.createPullRequest(
                    projectBasePath = basePath,
                    organizationUrl = organizationUrl,
                    request = request
                )

                // THEN
                result shouldBe created
            }

        @Test
        fun `createPullRequest - should return the open pull request as created when the create timed out`(): Unit =
            runBlocking {
                // GIVEN
                val client = mockk<BitbucketPullRequestClient>()
                val request = newRequest()
                val found = pullRequest(id = 7, state = PullRequestState.Open, updatedOn = "2026-09-30T12:00:00Z")
                coEvery { client.createPullRequest("my-workspace", "examplerepo", request, "token") } returns
                    CreatePullRequestResult.Failed(isTimeout = true)
                coEvery {
                    client.findOpenPullRequest("my-workspace", "examplerepo", "feature/x", "main", "token")
                } returns ExistingPullRequestLookupResult.Found(summary = found)
                val service = DiffyOpenPullRequestService(storeWithToken("token"), client)

                // WHEN
                val result = service.createPullRequest(
                    projectBasePath = basePath,
                    organizationUrl = organizationUrl,
                    request = request
                )

                // THEN
                result shouldBe CreatePullRequestResult.Created(summary = found)
            }

        @Test
        fun `createPullRequest - should keep the timeout failure when no open pull request is found`(): Unit =
            runBlocking {
                // GIVEN
                val client = mockk<BitbucketPullRequestClient>()
                val request = newRequest()
                val timeout = CreatePullRequestResult.Failed(isTimeout = true)
                coEvery { client.createPullRequest("my-workspace", "examplerepo", request, "token") } returns timeout
                coEvery {
                    client.findOpenPullRequest("my-workspace", "examplerepo", "feature/x", "main", "token")
                } returns ExistingPullRequestLookupResult.None
                val service = DiffyOpenPullRequestService(storeWithToken("token"), client)

                // WHEN
                val result = service.createPullRequest(
                    projectBasePath = basePath,
                    organizationUrl = organizationUrl,
                    request = request
                )

                // THEN
                result shouldBe timeout
            }

        @Test
        fun `createPullRequest - should not look up an open pull request after a non-timeout failure`(): Unit =
            runBlocking {
                // GIVEN
                val client = mockk<BitbucketPullRequestClient>()
                val request = newRequest()
                val failed = CreatePullRequestResult.Failed(message = "There are no changes to be pulled")
                coEvery { client.createPullRequest("my-workspace", "examplerepo", request, "token") } returns failed
                val service = DiffyOpenPullRequestService(storeWithToken("token"), client)

                // WHEN
                val result = service.createPullRequest(
                    projectBasePath = basePath,
                    organizationUrl = organizationUrl,
                    request = request
                )

                // THEN
                result shouldBe failed
                coVerify(exactly = 0) { client.findOpenPullRequest(any(), any(), any(), any(), any()) }
            }

        private fun newRequest(): NewPullRequest {
            return NewPullRequest(
                title = "a title",
                description = "",
                sourceBranch = "feature/x",
                destinationBranch = "main",
                reviewerUuids = emptyList(),
                closeSourceBranch = true,
                isDraft = false
            )
        }

        private fun storeWithToken(token: String?): DiffyAccessTokenProvider {
            val store = mockk<DiffyAccessTokenProvider>()
            coEvery { store.bearerTokenOrNull() } returns token
            return store
        }
    }

    @Nested
    inner class UploadCommentImageTests {
        private val uuid = "3f2c9a1e-7b4d-4c1a-9e2f-0a1b2c3d4e5f"

        @Test
        fun `uploadCommentImage - should upload and return the Downloads web address with the fixed alt text`(
            @TempDir directory: Path
        ): Unit =
            runBlocking {
                // GIVEN
                val downloads = FakeDownloadsClient()
                val file = Files.write(directory.resolve("My Screenshot.PNG"), byteArrayOf(1, 2, 3))
                val service = uploadService(downloads = downloads, token = "token")

                // WHEN
                val result = service.uploadCommentImage(
                    projectBasePath = "/Users/me/Projects/examplerepo",
                    organizationUrl = organizationUrl,
                    pullRequestId = 303,
                    file = file
                )

                // THEN
                val upload = downloads.uploads.single()
                assertSoftly {
                    result shouldBe CommentImageUploadResult.Uploaded(
                        markdownUrl = "https://bitbucket.org/my-workspace/examplerepo/downloads/diffy-303-$uuid.png",
                        altText = "image"
                    )
                    upload.workspace shouldBe "my-workspace"
                    upload.repoSlug shouldBe "examplerepo"
                    upload.apiToken shouldBe "token"
                    upload.fileName shouldBe "diffy-303-$uuid.png"
                    upload.bytes.toList() shouldBe listOf<Byte>(1, 2, 3)
                    upload.mediaType shouldBe "image/png"
                }
            }

        @Test
        fun `uploadCommentImage - should name an image of a new pull request diffy-new`(
            @TempDir directory: Path
        ): Unit =
            runBlocking {
                // GIVEN
                val downloads = FakeDownloadsClient()
                val file = Files.write(directory.resolve("photo.jpeg"), byteArrayOf(1))
                val service = uploadService(downloads = downloads, token = "token")

                // WHEN
                service.uploadCommentImage(
                    projectBasePath = "/Users/me/Projects/examplerepo",
                    organizationUrl = organizationUrl,
                    pullRequestId = null,
                    file = file
                )

                // THEN
                assertSoftly {
                    downloads.uploads.single().fileName shouldBe "diffy-new-$uuid.jpeg"
                    downloads.uploads.single().mediaType shouldBe "image/jpeg"
                }
            }

        @Test
        fun `uploadCommentImage - should reject an unsupported extension without uploading`(
            @TempDir directory: Path
        ): Unit =
            runBlocking {
                // GIVEN
                val downloads = FakeDownloadsClient()
                val file = Files.write(directory.resolve("drawing.svg"), byteArrayOf(1))
                val service = uploadService(downloads = downloads, token = "token")

                // WHEN
                val result = service.uploadCommentImage(
                    projectBasePath = "/Users/me/Projects/examplerepo",
                    organizationUrl = organizationUrl,
                    pullRequestId = 1,
                    file = file
                )

                // THEN
                assertSoftly {
                    result shouldBe CommentImageUploadResult.Rejected(reason = CommentImageRejection.UnsupportedType)
                    downloads.uploads shouldBe emptyList()
                }
            }

        @Test
        fun `uploadCommentImage - should reject a file above 10 MiB`(
            @TempDir directory: Path
        ): Unit =
            runBlocking {
                // GIVEN
                val downloads = FakeDownloadsClient()
                val file = Files.write(directory.resolve("big.png"), ByteArray((CommentImagePolicy.MAX_UPLOAD_BYTES + 1).toInt()))
                val service = uploadService(downloads = downloads, token = "token")

                // WHEN
                val result = service.uploadCommentImage(
                    projectBasePath = "/Users/me/Projects/examplerepo",
                    organizationUrl = organizationUrl,
                    pullRequestId = 1,
                    file = file
                )

                // THEN
                assertSoftly {
                    result shouldBe CommentImageUploadResult.Rejected(reason = CommentImageRejection.TooLarge)
                    downloads.uploads shouldBe emptyList()
                }
            }

        @Test
        fun `uploadCommentImage - should reject a file that cannot be read`(
            @TempDir directory: Path
        ): Unit =
            runBlocking {
                // GIVEN
                val service = uploadService(downloads = FakeDownloadsClient(), token = "token")

                // WHEN
                val result = service.uploadCommentImage(
                    projectBasePath = "/Users/me/Projects/examplerepo",
                    organizationUrl = organizationUrl,
                    pullRequestId = 1,
                    file = directory.resolve("missing.png")
                )

                // THEN
                result shouldBe CommentImageUploadResult.Rejected(reason = CommentImageRejection.Unreadable)
            }

        @Test
        fun `uploadCommentImage - should reject when no repository resolves`(
            @TempDir directory: Path
        ): Unit =
            runBlocking {
                // GIVEN
                val file = Files.write(directory.resolve("a.png"), byteArrayOf(1))
                val service = uploadService(downloads = FakeDownloadsClient(), token = "token")

                // WHEN
                val result = service.uploadCommentImage(
                    projectBasePath = null,
                    organizationUrl = organizationUrl,
                    pullRequestId = 1,
                    file = file
                )

                // THEN
                result shouldBe CommentImageUploadResult.Rejected(reason = CommentImageRejection.NoRepository)
            }

        @Test
        fun `uploadCommentImage - should reject when there is no token`(
            @TempDir directory: Path
        ): Unit =
            runBlocking {
                // GIVEN
                val downloads = FakeDownloadsClient()
                val file = Files.write(directory.resolve("a.png"), byteArrayOf(1))
                val service = uploadService(downloads = downloads, token = null)

                // WHEN
                val result = service.uploadCommentImage(
                    projectBasePath = "/Users/me/Projects/examplerepo",
                    organizationUrl = organizationUrl,
                    pullRequestId = 1,
                    file = file
                )

                // THEN
                assertSoftly {
                    result shouldBe CommentImageUploadResult.Rejected(reason = CommentImageRejection.NoToken)
                    downloads.uploads shouldBe emptyList()
                }
            }

        @Test
        fun `uploadCommentImage - should pass a client failure through`(
            @TempDir directory: Path
        ): Unit =
            runBlocking {
                // GIVEN
                val failure = IllegalStateException("boom")
                val downloads = FakeDownloadsClient(
                    uploadResult = DownloadUploadResult.Failed(reason = DownloadFailureReason.Forbidden, message = "denied", cause = failure)
                )
                val file = Files.write(directory.resolve("a.gif"), byteArrayOf(1))
                val service = uploadService(downloads = downloads, token = "token")

                // WHEN
                val result = service.uploadCommentImage(
                    projectBasePath = "/Users/me/Projects/examplerepo",
                    organizationUrl = organizationUrl,
                    pullRequestId = 1,
                    file = file
                )

                // THEN
                result shouldBe CommentImageUploadResult.Failed(reason = DownloadFailureReason.Forbidden, cause = failure)
            }

        private fun uploadService(downloads: BitbucketDownloadsClient, token: String?): DiffyOpenPullRequestService {
            val store = mockk<DiffyAccessTokenProvider>()
            coEvery { store.bearerTokenOrNull() } returns token
            return DiffyOpenPullRequestService(
                accessTokenProvider = store,
                pullRequestClient = mockk(),
                readRemoteUrl = { null },
                downloadsClient = downloads,
                uuidProvider = { uuid }
            )
        }
    }

    private class FakeDownloadsClient(private val uploadResult: DownloadUploadResult? = null) : BitbucketDownloadsClient {
        val uploads = mutableListOf<Upload>()

        override suspend fun uploadFile(
            workspace: String,
            repoSlug: String,
            apiToken: String,
            fileName: String,
            bytes: ByteArray,
            mediaType: String
        ): DownloadUploadResult {
            uploads += Upload(workspace = workspace, repoSlug = repoSlug, apiToken = apiToken, fileName = fileName, bytes = bytes, mediaType = mediaType)
            return uploadResult ?: DownloadUploadResult.Uploaded(fileName = fileName)
        }

        override suspend fun fetchFile(ref: RepositoryDownloadRef, apiToken: String, maxBytes: Long): DownloadFetchResult {
            return DownloadFetchResult.Failed(reason = DownloadFailureReason.Other)
        }

        class Upload(val workspace: String, val repoSlug: String, val apiToken: String, val fileName: String, val bytes: ByteArray, val mediaType: String)
    }

    private fun pullRequest(id: Long, state: PullRequestState, updatedOn: String): PullRequestSummary {
        return PullRequestSummary(
            id = id,
            title = "PR $id",
            authorDisplayName = "John Smith",
            authorAvatarUrl = null,
            createdOn = Instant.parse(updatedOn),
            updatedOn = Instant.parse(updatedOn),
            sourceBranch = "feature/$id",
            destinationBranch = "main",
            commentCount = 0,
            webUrl = "https://bitbucket.org/workspace/repo/pull-requests/$id",
            state = state,
            isDraft = false
        )
    }
}