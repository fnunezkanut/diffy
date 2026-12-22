package com.github.fnunezkanut.bbcloud.bitbucket

import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.auth.DiffyAccessTokenProvider
import com.github.fnunezkanut.bbcloud.cache.CachedListing
import com.github.fnunezkanut.bbcloud.cache.CachedPullRequest
import com.github.fnunezkanut.bbcloud.cache.CachedPullRequestMapper
import com.github.fnunezkanut.bbcloud.cache.CachedReviewer
import com.github.fnunezkanut.bbcloud.cache.NoOpPullRequestCacheStore
import com.github.fnunezkanut.bbcloud.cache.PullRequestCacheKey
import com.github.fnunezkanut.bbcloud.cache.PullRequestCacheRefresh
import com.github.fnunezkanut.bbcloud.cache.PullRequestCacheStore
import com.github.fnunezkanut.bbcloud.cache.PullRequestListingIds
import com.github.fnunezkanut.bbcloud.config.DiffyConfigurationService
import com.github.fnunezkanut.bbcloud.git.BitbucketGitRemoteReader
import com.github.fnunezkanut.bbcloud.project.ProjectRepositoryResolver
import com.github.fnunezkanut.bbcloud.project.ResolvedProjectRepository
import com.github.fnunezkanut.bbcloud.review.DiffyUserDisplayNameCache
import com.intellij.openapi.diagnostic.logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.time.Duration

class DiffyOpenPullRequestService(
    private val accessTokenProvider: DiffyAccessTokenProvider,
    private val pullRequestClient: BitbucketPullRequestClient,
    private val readRemoteUrl: (Path) -> String? = BitbucketGitRemoteReader::readRemoteUrl,
    private val configurationService: DiffyConfigurationService? = null,
    /** Read only when a comment mentions an account, so tests and callers without mentions never touch the IDE application. */
    private val userNameCache: () -> DiffyUserDisplayNameCache = { DiffyUserDisplayNameCache.getInstance() },
    /** Production callers pass [DiffyPullRequestCache.getInstance]. The default never stores anything, so tests run without an IDE. */
    private val pullRequestCache: PullRequestCacheStore = NoOpPullRequestCacheStore,
    /** Stores comment images in the repository Downloads. */
    private val downloadsClient: BitbucketDownloadsClient = OkHttpBitbucketDownloadsClient(),
    /** The random part of uploaded image names; tests pass a fixed value. */
    private val uuidProvider: () -> String = CommentImagePolicy.DEFAULT_UUID_PROVIDER
) {
    @Volatile
    private var cachedCurrentUser: CachedCurrentUser? = null

    @Volatile
    private var cachedMembers: CachedMembers? = null

    /** Serializes the slow mention lookups, so concurrent callers (Activity card and inline cards) fetch each account once. */
    private val mentionLookupMutex = Mutex()

    /**
     * Lists the project repository's recent pull requests, newest first. An [PullRequestCacheRefresh.IfStale] load
     * returns the stored listing with no request while it is fresh. Every fetched listing is stored. When a request
     * fails, the last stored listing is returned with [PullRequestListSource.StaleFallback], if one exists.
     */
    suspend fun listRecentPullRequests(
        projectBasePath: String?,
        organizationUrl: String,
        refresh: PullRequestCacheRefresh = PullRequestCacheRefresh.IfStale
    ): PullRequestListResult {
        val target = resolveTarget(
            operation = "list pull requests",
            projectBasePath = projectBasePath,
            organizationUrl = organizationUrl
        ) ?: return PullRequestListResult.Failed()

        return listRecentPullRequestsOf(
            target = target,
            refresh = refresh
        )
    }

    /**
     * Lists the recent pull requests of the repository [workspace]/[repoSlug], with the same caching as the
     * project-path variant. Used by the Pull Requests for watched projects, whose repository is known without a checkout.
     */
    suspend fun listRecentPullRequestsForRepository(
        workspace: String,
        repoSlug: String,
        refresh: PullRequestCacheRefresh = PullRequestCacheRefresh.IfStale
    ): PullRequestListResult {
        val apiToken = accessTokenProvider.bearerTokenOrNull()
        if (apiToken == null) {
            LOG.info("Cannot list pull requests of $workspace/$repoSlug: no Bitbucket credentials")
            return PullRequestListResult.Failed()
        }
        return listRecentPullRequestsOf(
            target = RepositoryTarget(workspace = workspace, repoSlug = repoSlug, apiToken = apiToken),
            refresh = refresh
        )
    }

    private suspend fun listRecentPullRequestsOf(target: RepositoryTarget, refresh: PullRequestCacheRefresh): PullRequestListResult {
        val listingId = PullRequestListingIds.project(workspace = target.workspace, repoSlug = target.repoSlug)
        if (refresh == PullRequestCacheRefresh.IfStale) {
            val fresh = pullRequestCache.freshListing(listingId = listingId)
            if (fresh != null) {
                LOG.debug("Serving ${fresh.entries.size} cached pull request(s) for ${target.workspace}/${target.repoSlug}")
                return PullRequestListResult.Success(pullRequests = summariesOf(listing = fresh), source = PullRequestListSource.Cache)
            }
        }

        LOG.debug("Listing pull requests for ${target.workspace}/${target.repoSlug}")
        // Bitbucket already answers newest-updated first; grouping and ordering for display belong to the panel.
        val result = pullRequestClient.listRecentPullRequests(
            workspace = target.workspace,
            repoSlug = target.repoSlug,
            apiToken = target.apiToken
        )
        return when (result) {
            is PullRequestListResult.Failed -> {
                staleListingOrFailure(listingId = listingId, failure = result)
            }
            is PullRequestListResult.Success -> {
                storeListing(
                    workspace = target.workspace,
                    repoSlug = target.repoSlug,
                    listingId = listingId,
                    listed = result.pullRequests
                )
                result
            }
        }
    }

    private fun storeListing(workspace: String, repoSlug: String, listingId: String, listed: List<PullRequestSummary>) {
        pullRequestCache.upsertAll(workspace = workspace, repoSlug = repoSlug, summaries = listed)
        pullRequestCache.recordListing(
            listingId = listingId,
            keys = listed.map { summary -> PullRequestCacheKey.of(workspace = workspace, repoSlug = repoSlug, prNum = summary.id) },
            isTruncated = false
        )
    }

    /** Serves the last stored listing after a failed request. Without one, the failure goes back unchanged. */
    private fun staleListingOrFailure(listingId: String, failure: PullRequestListResult.Failed): PullRequestListResult {
        val stale = pullRequestCache.listing(listingId = listingId) ?: return failure
        LOG.info("Could not refresh pull requests for $listingId; showing ${stale.entries.size} cached pull request(s)")
        return PullRequestListResult.Success(pullRequests = summariesOf(listing = stale), source = PullRequestListSource.StaleFallback)
    }

    private fun summariesOf(listing: CachedListing): List<PullRequestSummary> {
        return listing.entries.map { entry -> CachedPullRequestMapper.toSummary(entry = entry) }
    }

    /**
     * Lists the complete open pull-request set for safe worktree pruning, distinct from the capped display listing.
     * This is always live: it never reads the cache and never writes to it (R9), because its summaries carry no
     * participants and pruning decisions must use Bitbucket's current answer.
     */
    suspend fun listAllOpenPullRequests(projectBasePath: String?, organizationUrl: String): PullRequestListResult {
        val target = resolveTarget(
            operation = "list all open pull requests",
            projectBasePath = projectBasePath,
            organizationUrl = organizationUrl
        ) ?: return PullRequestListResult.Failed()
        return listAllOpenPullRequestsOf(target = target)
    }

    /** The repository-keyed variant of [listAllOpenPullRequests]; always live and never cached. */
    suspend fun listAllOpenPullRequestsForRepository(workspace: String, repoSlug: String): PullRequestListResult {
        val apiToken = accessTokenProvider.bearerTokenOrNull()
        if (apiToken == null) {
            LOG.info("Cannot list all open pull requests of $workspace/$repoSlug: no Bitbucket credentials")
            return PullRequestListResult.Failed()
        }
        return listAllOpenPullRequestsOf(target = RepositoryTarget(workspace = workspace, repoSlug = repoSlug, apiToken = apiToken))
    }

    private suspend fun listAllOpenPullRequestsOf(target: RepositoryTarget): PullRequestListResult {
        LOG.debug("Listing all open pull requests for ${target.workspace}/${target.repoSlug}")
        return pullRequestClient.listAllOpenPullRequests(
            workspace = target.workspace,
            repoSlug = target.repoSlug,
            apiToken = target.apiToken
        )
    }

    suspend fun pullRequestCounts(projectBasePath: String?, organizationUrl: String, pullRequestId: Long): PullRequestCounts {
        val target = resolveTarget(
            operation = "count pull request files and commits",
            projectBasePath = projectBasePath,
            organizationUrl = organizationUrl
        ) ?: return PullRequestCounts(filesChanged = null, commits = null)

        LOG.debug("Counting files and commits for pull request #$pullRequestId in ${target.workspace}/${target.repoSlug}")
        return coroutineScope {
            val filesChanged = async {
                pullRequestClient.countChangedFiles(
                    workspace = target.workspace,
                    repoSlug = target.repoSlug,
                    pullRequestId = pullRequestId,
                    apiToken = target.apiToken
                )
            }
            val commits = async {
                pullRequestClient.countCommits(
                    workspace = target.workspace,
                    repoSlug = target.repoSlug,
                    pullRequestId = pullRequestId,
                    apiToken = target.apiToken
                )
            }
            PullRequestCounts(filesChanged = filesChanged.await(), commits = commits.await())
        }
    }

    suspend fun pullRequestOverview(projectBasePath: String?, organizationUrl: String, summary: PullRequestSummary): PullRequestOverview {
        val target = resolveTarget(
            operation = "load pull request overview",
            projectBasePath = projectBasePath,
            organizationUrl = organizationUrl
        ) ?: return PullRequestOverview(commitsBehind = null, builds = null, mergeChecks = MergeChecksResult.Unavailable(MergeChecksFailure.Other))

        LOG.debug("Loading overview for pull request #${summary.id} in ${target.workspace}/${target.repoSlug}")
        return coroutineScope {
            val commitsBehind = async {
                pullRequestClient.countCommitsBehind(
                    workspace = target.workspace,
                    repoSlug = target.repoSlug,
                    sourceBranch = summary.sourceBranch,
                    destinationBranch = summary.destinationBranch,
                    apiToken = target.apiToken
                )
            }
            val builds = async {
                pullRequestClient.listBuildStatuses(
                    workspace = target.workspace,
                    repoSlug = target.repoSlug,
                    pullRequestId = summary.id,
                    apiToken = target.apiToken
                )
            }
            val mergeChecks = async {
                pullRequestClient.listMergeChecks(
                    workspace = target.workspace,
                    repoSlug = target.repoSlug,
                    pullRequestId = summary.id,
                    filter = MergeChecksFilter.WithoutGit,
                    apiToken = target.apiToken
                )
            }
            val tasks = async {
                pullRequestClient.listTasks(
                    workspace = target.workspace,
                    repoSlug = target.repoSlug,
                    pullRequestId = summary.id,
                    apiToken = target.apiToken
                )
            }
            val timelineSources = async { timelineSources(target = target, pullRequestId = summary.id) }
            val loadedBuilds = builds.await()
            val loadedTasks = tasks.await()
            val sources = timelineSources.await()
            val conversation = sources?.comments?.let { comments ->
                // Names that need no lookup are shown now; the rest render as a placeholder until pullRequestMentionNames returns.
                val mentionNames = knownMentionNames(comments = comments.items)
                PullRequestTimelineBuilder.buildConversation(
                    comments = comments,
                    currentUserUuid = sources.currentUser?.uuid,
                    currentUserAvatarUrl = sources.currentUser?.avatarUrl,
                    mentions = mentionNames.names,
                    mentionsPending = !mentionNames.isComplete
                )
            }
            val activityFeed = PullRequestTimelineBuilder.buildActivityFeed(
                summary = summary,
                activity = sources?.activity,
                tasks = loadedTasks,
                builds = loadedBuilds,
                commits = sources?.commits
            )
            PullRequestOverview(
                commitsBehind = commitsBehind.await(),
                builds = loadedBuilds,
                mergeChecks = mergeChecks.await(),
                tasks = loadedTasks,
                conversation = conversation,
                activityFeed = activityFeed
            )
        }
    }

    /**
     * Reads only the Git mergeability check of [summary], which Bitbucket computes slowly and which the overview therefore
     * leaves out. The endpoint cannot exclude the other checks, so everything but the [PullRequestMergeCheck.GitCheck] is
     * dropped here. A result without a Git check is a [MergeChecksResult.Loaded] with no entries.
     */
    suspend fun pullRequestGitMergeability(projectBasePath: String?, organizationUrl: String, summary: PullRequestSummary): MergeChecksResult {
        val target = resolveTarget(
            operation = "load pull request git mergeability",
            projectBasePath = projectBasePath,
            organizationUrl = organizationUrl
        ) ?: return MergeChecksResult.Unavailable(MergeChecksFailure.Other)

        LOG.debug("Loading the git mergeability of pull request #${summary.id} in ${target.workspace}/${target.repoSlug}")
        val result = pullRequestClient.listMergeChecks(
            workspace = target.workspace,
            repoSlug = target.repoSlug,
            pullRequestId = summary.id,
            filter = MergeChecksFilter.GitOnly,
            apiToken = target.apiToken
        )
        return when (result) {
            is MergeChecksResult.Loaded -> MergeChecksResult.Loaded(result.checks.filterIsInstance<PullRequestMergeCheck.GitCheck>())
            is MergeChecksResult.Unavailable -> result
        }
    }

    /**
     * Reads the overview checks again without the Git check, for the background refresh while a check can still change.
     * The result is Unavailable when the target cannot be resolved.
     */
    suspend fun pullRequestMergeChecks(projectBasePath: String?, organizationUrl: String, summary: PullRequestSummary): MergeChecksResult {
        val target = resolveTarget(
            operation = "refresh pull request merge checks",
            projectBasePath = projectBasePath,
            organizationUrl = organizationUrl
        ) ?: return MergeChecksResult.Unavailable(MergeChecksFailure.Other)

        return pullRequestClient.listMergeChecks(
            workspace = target.workspace,
            repoSlug = target.repoSlug,
            pullRequestId = summary.id,
            filter = MergeChecksFilter.WithoutGit,
            apiToken = target.apiToken
        )
    }

    /** Returns null when the comments could not be loaded; missing activity or commits are reported via partial failure flags. */
    private suspend fun timelineSources(target: RepositoryTarget, pullRequestId: Long): TimelineSources? {
        return coroutineScope {
            val activity = async {
                pullRequestClient.listActivity(
                    workspace = target.workspace,
                    repoSlug = target.repoSlug,
                    pullRequestId = pullRequestId,
                    apiToken = target.apiToken
                )
            }
            val comments = async {
                pullRequestClient.listComments(
                    workspace = target.workspace,
                    repoSlug = target.repoSlug,
                    pullRequestId = pullRequestId,
                    apiToken = target.apiToken
                )
            }
            val commits = async {
                pullRequestClient.listPullRequestCommits(
                    workspace = target.workspace,
                    repoSlug = target.repoSlug,
                    pullRequestId = pullRequestId,
                    apiToken = target.apiToken
                )
            }
            val currentUser = async { currentUser(apiToken = target.apiToken) }
            val loadedActivity = activity.await()
            val loadedComments = comments.await()
            val loadedCommits = commits.await()
            val loadedCurrentUser = currentUser.await()
            if (loadedComments == null) {
                LOG.debug(
                    "Comment source unavailable for pull request #$pullRequestId: comments=null (will set conversation to null)"
                )
            }
            if (loadedActivity == null) {
                LOG.debug(
                    "Activity source unavailable for pull request #$pullRequestId: activity=null (will set hasPartialFailure on activityFeed)"
                )
            }
            TimelineSources(
                activity = loadedActivity,
                comments = loadedComments,
                commits = loadedCommits,
                currentUser = loadedCurrentUser
            )
        }
    }

    private data class TimelineSources(
        val activity: PagedItems<PullRequestActivityItem>?,
        val comments: PagedItems<PullRequestComment>?,
        val commits: PagedItems<PullRequestCommit>?,
        val currentUser: CurrentUser?
    )

    /** Runs the requests one after another and stops at the first failure, which is returned. */
    suspend fun applyTaskChange(projectBasePath: String?, organizationUrl: String, pullRequestId: Long, change: TaskChange): PullRequestActionResult {
        val target = resolveTarget(
            operation = "change tasks of pull request",
            projectBasePath = projectBasePath,
            organizationUrl = organizationUrl
        ) ?: return PullRequestActionResult.Failed()

        val commentContext = if (change is TaskChange.Create && change.commentId != null) " on comment ${change.commentId}" else ""
        LOG.debug(
            "Applying ${change::class.simpleName} task change$commentContext to pull request #$pullRequestId in ${target.workspace}/${target.repoSlug}"
        )
        return when (change) {
            is TaskChange.Create -> {
                pullRequestClient.createTask(
                    workspace = target.workspace,
                    repoSlug = target.repoSlug,
                    pullRequestId = pullRequestId,
                    content = change.content,
                    apiToken = target.apiToken,
                    commentId = change.commentId
                )
            }
            is TaskChange.SetResolved -> {
                runUntilFailure(items = change.taskIds) { taskId ->
                    pullRequestClient.updateTask(
                        workspace = target.workspace,
                        repoSlug = target.repoSlug,
                        pullRequestId = pullRequestId,
                        taskId = taskId,
                        content = null,
                        resolved = change.resolved,
                        apiToken = target.apiToken
                    )
                }
            }
            is TaskChange.Edit -> {
                applyTaskEdits(target = target, pullRequestId = pullRequestId, edits = change.edits)
            }
        }
    }

    private suspend fun applyTaskEdits(target: RepositoryTarget, pullRequestId: Long, edits: TaskEdits): PullRequestActionResult {
        val updateResult = runUntilFailure(items = edits.contentUpdates.entries) { (taskId, content) ->
            pullRequestClient.updateTask(
                workspace = target.workspace,
                repoSlug = target.repoSlug,
                pullRequestId = pullRequestId,
                taskId = taskId,
                content = content,
                resolved = null,
                apiToken = target.apiToken
            )
        }
        if (updateResult is PullRequestActionResult.Failed) {
            return updateResult
        }
        return runUntilFailure(items = edits.deletedIds) { taskId ->
            pullRequestClient.deleteTask(
                workspace = target.workspace,
                repoSlug = target.repoSlug,
                pullRequestId = pullRequestId,
                taskId = taskId,
                apiToken = target.apiToken
            )
        }
    }

    private suspend fun <T> runUntilFailure(items: Iterable<T>, request: suspend (T) -> PullRequestActionResult): PullRequestActionResult {
        for (item in items) {
            val result = request(item)
            if (result is PullRequestActionResult.Failed) {
                return result
            }
        }
        return PullRequestActionResult.Success
    }

    /** Returns null when the workspace members could not be loaded; missing default reviewers only remove the suggestions. */
    suspend fun reviewerCandidates(projectBasePath: String?, organizationUrl: String): ReviewerCandidates? {
        val target = resolveTarget(
            operation = "load reviewer candidates",
            projectBasePath = projectBasePath,
            organizationUrl = organizationUrl
        ) ?: return null

        LOG.debug("Loading reviewer candidates for ${target.workspace}/${target.repoSlug}")
        return coroutineScope {
            val members = async { workspaceMembers(workspace = target.workspace, apiToken = target.apiToken) }
            val defaultReviewers = async {
                pullRequestClient.listEffectiveDefaultReviewers(
                    workspace = target.workspace,
                    repoSlug = target.repoSlug,
                    apiToken = target.apiToken
                )
            }
            val loadedMembers = members.await() ?: return@coroutineScope null
            ReviewerCandidates(
                members = loadedMembers.members,
                defaultReviewerUuids = defaultReviewers.await().orEmpty().map { reviewer -> reviewer.uuid }.toSet(),
                isTruncated = loadedMembers.isTruncated
            )
        }
    }

    /**
     * Loads the effective default reviewers of the repository with their names and avatars, without the workspace
     * member list; null when they could not be loaded.
     */
    suspend fun defaultReviewers(projectBasePath: String?, organizationUrl: String): List<ReviewerCandidate>? {
        val target = resolveTarget(
            operation = "load default reviewers",
            projectBasePath = projectBasePath,
            organizationUrl = organizationUrl
        ) ?: return null

        LOG.debug("Loading default reviewers for ${target.workspace}/${target.repoSlug}")
        return try {
            val reviewers = pullRequestClient.listEffectiveDefaultReviewers(
                workspace = target.workspace,
                repoSlug = target.repoSlug,
                apiToken = target.apiToken
            )
            LOG.debug("Loaded ${reviewers?.size ?: 0} default reviewers for ${target.workspace}/${target.repoSlug}")
            reviewers
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            LOG.debug("Could not load default reviewers for ${target.workspace}/${target.repoSlug}", exception)
            null
        }
    }

    /**
     * Loads the workspace members offered as mention suggestions; null when they could not be loaded. Uses the member
     * cache of this service, so the members are fetched once per service instance and shared with the reviewer search
     * and the mention-name lookup.
     */
    suspend fun mentionWorkspaceMembers(projectBasePath: String?, organizationUrl: String): WorkspaceMembers? {
        val target = resolveTarget(
            operation = "load mention suggestions",
            projectBasePath = projectBasePath,
            organizationUrl = organizationUrl
        ) ?: return null

        return try {
            val members = workspaceMembers(workspace = target.workspace, apiToken = target.apiToken)
            LOG.debug("Loaded ${members?.members?.size ?: 0} mention workspace members for ${target.workspace}")
            members
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            LOG.debug("Could not load mention workspace members for ${target.workspace}", exception)
            null
        }
    }

    /** Loads the repository branches and its Bitbucket `mainbranch` for the new pull request form; null when branches fail. */
    suspend fun repositoryBranches(projectBasePath: String?, organizationUrl: String): NewPullRequestBranchData? {
        val target = resolveTarget(
            operation = "load repository branches",
            projectBasePath = projectBasePath,
            organizationUrl = organizationUrl
        ) ?: return null

        LOG.debug("Loading repository branches for ${target.workspace}/${target.repoSlug}")
        return coroutineScope {
            val branches = async {
                pullRequestClient.listBranches(
                    workspace = target.workspace,
                    repoSlug = target.repoSlug,
                    apiToken = target.apiToken
                )
            }
            val mainBranchName = async {
                pullRequestClient.getMainBranchName(
                    workspace = target.workspace,
                    repoSlug = target.repoSlug,
                    apiToken = target.apiToken
                )
            }
            val loadedBranches = branches.await() ?: return@coroutineScope null
            NewPullRequestBranchData(branches = loadedBranches, mainBranchName = mainBranchName.await())
        }
    }

    /** Looks up an OPEN pull request for the source and destination branch pair; a null target fails the lookup. */
    suspend fun findOpenPullRequest(
        projectBasePath: String?,
        organizationUrl: String,
        sourceBranch: String,
        destinationBranch: String
    ): ExistingPullRequestLookupResult {
        val target = resolveTarget(
            operation = "find an existing pull request",
            projectBasePath = projectBasePath,
            organizationUrl = organizationUrl
        ) ?: return ExistingPullRequestLookupResult.Failed()

        LOG.debug("Finding an existing open pull request for ${target.workspace}/${target.repoSlug}")
        return pullRequestClient.findOpenPullRequest(
            workspace = target.workspace,
            repoSlug = target.repoSlug,
            sourceBranch = sourceBranch,
            destinationBranch = destinationBranch,
            apiToken = target.apiToken
        )
    }

    /**
     * Creates a pull request; a null target fails the create. When Bitbucket does not answer in time it may still have
     * created the pull request, so an open pull request for the same branches is looked up and returned as created.
     */
    suspend fun createPullRequest(projectBasePath: String?, organizationUrl: String, request: NewPullRequest): CreatePullRequestResult {
        val target = resolveTarget(
            operation = "create a pull request",
            projectBasePath = projectBasePath,
            organizationUrl = organizationUrl
        ) ?: return CreatePullRequestResult.Failed()

        LOG.debug("Creating a pull request for ${target.workspace}/${target.repoSlug} (draft=${request.isDraft})")
        val created = pullRequestClient.createPullRequest(
            workspace = target.workspace,
            repoSlug = target.repoSlug,
            request = request,
            apiToken = target.apiToken
        )
        val result = if (created is CreatePullRequestResult.Failed && created.isTimeout) {
            recoverTimedOutCreate(target = target, request = request, timeout = created)
        } else {
            created
        }
        if (result is CreatePullRequestResult.Created) {
            // Show the new pull request on the next automatic load instead of after the listing's freshness window.
            pullRequestCache.upsert(workspace = target.workspace, repoSlug = target.repoSlug, summary = result.summary)
            pullRequestCache.invalidateListing(
                listingId = PullRequestListingIds.project(workspace = target.workspace, repoSlug = target.repoSlug)
            )
            pullRequestCache.invalidateListing(listingId = PullRequestListingIds.workspaceAuthored(workspace = target.workspace))
        }
        return result
    }

    /**
     * Returns the open pull request for the branches of [request] as created when Bitbucket has one, otherwise
     * [timeout]. The form checks for an open pull request right before it creates one, so one found now is the one the
     * timed-out request created.
     */
    private suspend fun recoverTimedOutCreate(
        target: RepositoryTarget,
        request: NewPullRequest,
        timeout: CreatePullRequestResult.Failed
    ): CreatePullRequestResult {
        LOG.debug("Creating a pull request in ${target.workspace}/${target.repoSlug} timed out; looking for the pull request on Bitbucket")
        val lookup = pullRequestClient.findOpenPullRequest(
            workspace = target.workspace,
            repoSlug = target.repoSlug,
            sourceBranch = request.sourceBranch,
            destinationBranch = request.destinationBranch,
            apiToken = target.apiToken
        )
        return when (lookup) {
            is ExistingPullRequestLookupResult.Found -> {
                LOG.info("The timed-out create made pull request #${lookup.summary.id} in ${target.workspace}/${target.repoSlug}")
                CreatePullRequestResult.Created(summary = lookup.summary)
            }
            ExistingPullRequestLookupResult.None -> {
                LOG.debug("No pull request was found after the timed-out create in ${target.workspace}/${target.repoSlug}")
                timeout
            }
            is ExistingPullRequestLookupResult.Failed -> {
                LOG.debug("Could not look for the pull request after the timed-out create in ${target.workspace}/${target.repoSlug}", lookup.cause)
                timeout
            }
        }
    }

    /**
     * Bitbucket replaces the whole reviewer list on update, so the current reviewers are read again right before writing
     * to avoid dropping reviewers that someone else added since the view was loaded.
     */
    suspend fun updateReviewer(projectBasePath: String?, organizationUrl: String, pullRequestId: Long, change: ReviewerChange): PullRequestActionResult {
        val target = resolveTarget(
            operation = "update reviewers of pull request",
            projectBasePath = projectBasePath,
            organizationUrl = organizationUrl
        ) ?: return PullRequestActionResult.Failed()

        LOG.debug("Applying ${change::class.simpleName} reviewer change to pull request #$pullRequestId in ${target.workspace}/${target.repoSlug}")
        val details = pullRequestClient.getPullRequestDetails(
            workspace = target.workspace,
            repoSlug = target.repoSlug,
            pullRequestId = pullRequestId,
            currentUserUuid = null,
            apiToken = target.apiToken
        )
        if (details == null) {
            LOG.debug("Could not load the current reviewers of pull request #$pullRequestId before updating them")
            return PullRequestActionResult.Failed()
        }
        pullRequestCache.upsertDetails(workspace = target.workspace, repoSlug = target.repoSlug, details = details)
        val currentUuids = details.reviewers.map { reviewer -> reviewer.uuid }
        val updatedUuids = change.applyTo(currentUuids)
        if (updatedUuids == currentUuids) {
            LOG.debug("Reviewers of pull request #$pullRequestId already reflect the requested change")
            return PullRequestActionResult.Success
        }
        val result = pullRequestClient.updateReviewers(
            workspace = target.workspace,
            repoSlug = target.repoSlug,
            pullRequestId = pullRequestId,
            title = details.summary.title,
            reviewerUuids = updatedUuids,
            apiToken = target.apiToken
        )
        if (result is PullRequestActionResult.Success) {
            // The reviewer list changed, so the listings that show it must be fetched again. The next details load fills the entry.
            pullRequestCache.invalidateListingsContaining(
                key = PullRequestCacheKey.of(workspace = target.workspace, repoSlug = target.repoSlug, prNum = pullRequestId)
            )
        }
        return result
    }

    suspend fun updateDescription(
        projectBasePath: String?,
        organizationUrl: String,
        pullRequestId: Long,
        title: String,
        description: String
    ): PullRequestActionResult {
        val target = resolveTarget(
            operation = "update description",
            projectBasePath = projectBasePath,
            organizationUrl = organizationUrl
        ) ?: return PullRequestActionResult.Failed()

        LOG.debug("Applying description update to pull request #$pullRequestId in ${target.workspace}/${target.repoSlug}")
        val result = pullRequestClient.updatePullRequestDescription(
            workspace = target.workspace,
            repoSlug = target.repoSlug,
            pullRequestId = pullRequestId,
            title = title,
            description = description,
            apiToken = target.apiToken
        )
        if (result is PullRequestActionResult.Success) {
            // The title is part of the cached listings, so they are fetched again. The description itself is not cached.
            pullRequestCache.invalidateListingsContaining(
                key = PullRequestCacheKey.of(workspace = target.workspace, repoSlug = target.repoSlug, prNum = pullRequestId)
            )
        }
        return result
    }

    private suspend fun workspaceMembers(workspace: String, apiToken: String): WorkspaceMembers? {
        val tokenHash = apiToken.hashCode()
        cachedMembers?.takeIf { cached -> cached.workspace == workspace && cached.tokenHash == tokenHash }?.let { cached ->
            LOG.debug("Using ${cached.members.members.size} cached workspace members for $workspace")
            return cached.members
        }
        val members = pullRequestClient.listWorkspaceMembers(workspace = workspace, apiToken = apiToken) ?: return null
        cachedMembers = CachedMembers(workspace = workspace, tokenHash = tokenHash, members = members)
        return members
    }

    /**
     * Names the `@{account-key}` mentions in [comments] that [knownMentionNames] could not name. The Activity card and the
     * inline cards call this after their comments are shown. The result names every mention in [comments], with the
     * unknown-user label for accounts Bitbucket will not reveal, so a caller can always clear its pending state.
     * Concurrent callers share one lookup through [mentionLookupMutex]. An empty map means that no comment mentions anyone.
     */
    suspend fun pullRequestMentionNames(projectBasePath: String?, organizationUrl: String, comments: List<PullRequestComment>): Map<String, String> {
        val tokensByKey = mentionTokensByKey(comments = comments)
        if (tokensByKey.isEmpty()) {
            return emptyMap()
        }
        val known = knownMentionNames(comments = comments)
        if (known.isComplete) {
            return known.names
        }
        val target = resolveTarget(
            operation = "resolve comment mentions",
            projectBasePath = projectBasePath,
            organizationUrl = organizationUrl
        ) ?: return withUnknownLabels(names = known.names, keys = tokensByKey.keys)
        return mentionLookupMutex.withLock {
            // Another caller may have filled the session cache while this one waited for the lock.
            val recheck = knownMentionNames(comments = comments)
            if (recheck.isComplete) {
                recheck.names
            } else {
                resolveMentionNames(target = target, comments = comments, members = loadMentionMembers(target = target))
            }
        }
    }

    /** Workspace members name mentioned accounts; a failure only leaves those names to the direct lookup. */
    private suspend fun loadMentionMembers(target: RepositoryTarget): List<ReviewerCandidate> {
        return try {
            workspaceMembers(workspace = target.workspace, apiToken = target.apiToken)?.members.orEmpty()
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            LOG.debug("Could not load workspace members for mention names", exception)
            emptyList()
        }
    }

    /**
     * Best effort: a failure gives every mention that is still unnamed the unknown-user label, so no placeholder stays
     * forever and no raw account key reaches the rendered comment.
     */
    private suspend fun resolveMentionNames(
        target: RepositoryTarget,
        comments: List<PullRequestComment>,
        members: List<ReviewerCandidate>
    ): Map<String, String> {
        return try {
            mentionNames(target = target, comments = comments, members = members)
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            LOG.debug("Could not resolve mention names for ${comments.size} comment(s); mentions fall back to the unknown-user label", exception)
            val known = runCatching { knownMentionNames(comments = comments) }.getOrDefault(MentionNames.NONE)
            withUnknownLabels(names = known.names, keys = mentionTokensByKey(comments = comments).keys)
        }
    }

    /**
     * Assembles the name of every mentioned account. Comment authors and resolvers win over workspace members, and both
     * win over a direct `/users/{uuid}` lookup. Lookups go through the session cache, so each account is fetched at most
     * once, and the negative results are cached too.
     */
    private suspend fun mentionNames(target: RepositoryTarget, comments: List<PullRequestComment>, members: List<ReviewerCandidate>): Map<String, String> {
        val tokensByKey = mentionTokensByKey(comments = comments)
        if (tokensByKey.isEmpty()) {
            return emptyMap()
        }
        val cache = userNameCache()
        val knownNames = knownNames(comments = comments, members = members)
        cache.putAll(names = knownNames)
        val lookedUpNames = mutableMapOf<String, String?>()
        val keysToFetch = mutableListOf<String>()
        tokensByKey.keys.filterNot { key -> key in knownNames }.forEach { key ->
            val cached = cache.cachedName(uuidKey = key)
            if (cached == null) {
                keysToFetch += key
            } else {
                lookedUpNames[key] = cached.displayName
            }
        }
        lookedUpNames.putAll(fetchUserNames(tokensByKey = tokensByKey, keys = keysToFetch, cache = cache, apiToken = target.apiToken))
        val foundNames = lookedUpNames.mapNotNull { (key, name) -> name?.let { found -> key to found } }.toMap()
        val names = withUnknownLabels(names = foundNames + knownNames, keys = tokensByKey.keys)
        val unknownKeys = tokensByKey.keys.filter { key -> key !in knownNames && lookedUpNames[key] == null }
        LOG.info(
            "Resolved ${names.size} mentioned account(s): ${knownNames.keys.count { key -> key in tokensByKey }} from comments or members, " +
                "${lookedUpNames.values.count { name -> name != null }} from the cache or a lookup " +
                "(${keysToFetch.size} fetched), ${unknownKeys.size} unknown" +
                if (unknownKeys.isEmpty()) "" else "; unknown account key(s): $unknownKeys"
        )
        return names
    }

    /** Names from the workspace members, then the comment authors and resolvers (which win), keyed by normalized uuid. */
    private fun knownNames(comments: List<PullRequestComment>, members: List<ReviewerCandidate>): Map<String, String> {
        val names = mutableMapOf<String, String>()
        members.forEach { member ->
            names[CommentMentionResolver.normalizeKey(rawKey = member.uuid)] = member.displayName
        }
        names.putAll(commentUserNames(comments = comments))
        return names
    }

    /** Looks up the accounts in [keys], a few at a time, and returns their names; a failed lookup yields a null name. */
    private suspend fun fetchUserNames(
        tokensByKey: Map<String, String>,
        keys: List<String>,
        cache: DiffyUserDisplayNameCache,
        apiToken: String
    ): Map<String, String?> {
        if (keys.isEmpty()) {
            return emptyMap()
        }
        val permits = Semaphore(permits = MAX_CONCURRENT_USER_LOOKUPS)
        return coroutineScope {
            keys.map { key ->
                async {
                    permits.withPermit {
                        // A UUID account key is queried as {uuid}; an Atlassian account id (for example 712020:...) must be queried
                        // verbatim, because wrapping it in braces makes the /users endpoint return 404. CommentMentionResolver decides.
                        val selector = CommentMentionResolver.lookupSelector(rawKey = tokensByKey.getValue(key))
                        val displayName = fetchUser(uuid = selector, apiToken = apiToken)?.displayName
                        if (displayName == null) {
                            LOG.info(
                                "Direct /users lookup did not return a name for mentioned account $key " +
                                    "(likely a private profile or deprecated endpoint); it will show as unknown"
                            )
                        }
                        cache.put(uuidKey = key, displayName = displayName)
                        key to displayName
                    }
                }
            }.awaitAll().toMap()
        }
    }

    private suspend fun fetchUser(uuid: String, apiToken: String): ActivityUser? {
        return try {
            pullRequestClient.getUser(uuid = uuid, apiToken = apiToken)
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            LOG.debug("Could not look up a mentioned account", exception)
            null
        }
    }

    /** The text the conversation renders for a comment: the Markdown source when Bitbucket sent it, otherwise the HTML. */
    private fun mentionSource(comment: PullRequestComment): String {
        return comment.raw?.takeIf { raw -> raw.isNotBlank() } ?: comment.html
    }

    /** The raw account key of each mention in [comments], keyed by its normalized form. */
    private fun mentionTokensByKey(comments: List<PullRequestComment>): Map<String, String> {
        return comments
            .flatMap { comment -> CommentMentionResolver.mentionTokensIn(body = mentionSource(comment = comment)) }
            .associateBy { rawToken -> CommentMentionResolver.normalizeKey(rawKey = rawToken) }
    }

    /** Display names of the comment authors and resolvers, keyed by normalized uuid. */
    private fun commentUserNames(comments: List<PullRequestComment>): Map<String, String> {
        val names = mutableMapOf<String, String>()
        comments.forEach { comment ->
            listOfNotNull(comment.author, comment.resolvedBy).forEach { user ->
                val uuid = user.uuid ?: return@forEach
                names[CommentMentionResolver.normalizeKey(rawKey = uuid)] = user.displayName
            }
        }
        return names
    }

    /**
     * Names the mentions in [comments] without any network call: comment authors and resolvers first, then the session
     * cache (a cached negative result yields the unknown-user label). Reads the cache only when a comment mentions someone.
     */
    fun knownMentionNames(comments: List<PullRequestComment>): MentionNames {
        val tokensByKey = mentionTokensByKey(comments = comments)
        if (tokensByKey.isEmpty()) {
            return MentionNames.NONE
        }
        val cache = userNameCache()
        val fromComments = commentUserNames(comments = comments)
        cache.putAll(names = fromComments)
        val unknownLabel = DiffyBundle.message("main.branch.history.unknownUser")
        val names = mutableMapOf<String, String>()
        tokensByKey.keys.forEach { key ->
            val name = fromComments[key] ?: cache.cachedName(uuidKey = key)?.let { cached -> cached.displayName ?: unknownLabel }
            if (name != null) {
                names[key] = name
            }
        }
        val pendingCount = tokensByKey.size - names.size
        LOG.debug("Named ${names.size} of ${tokensByKey.size} mentioned account(s) without a lookup; $pendingCount pending")
        return MentionNames(names = names, isComplete = pendingCount == 0)
    }

    /** Gives every key in [keys] its name from [names], or the unknown-user label when no name is known. */
    private fun withUnknownLabels(names: Map<String, String>, keys: Set<String>): Map<String, String> {
        val unknownLabel = DiffyBundle.message("main.branch.history.unknownUser")
        return keys.associateWith { key -> names[key] ?: unknownLabel }
    }

    /**
     * The time since the cached details of a pull request were last read from Bitbucket. The key comes from the same
     * repository resolution as [pullRequestDetails], so it matches the entry that read wrote. Null when nothing is cached.
     */
    suspend fun cachedDetailsAge(projectBasePath: String?, organizationUrl: String, pullRequestId: Long): Duration? {
        val target = resolveTarget(
            operation = "read the cached age of pull request #$pullRequestId",
            projectBasePath = projectBasePath,
            organizationUrl = organizationUrl
        ) ?: return null
        return pullRequestCache.ageOf(
            key = PullRequestCacheKey.of(workspace = target.workspace, repoSlug = target.repoSlug, prNum = pullRequestId)
        )
    }

    /**
     * Loads the details of a pull request. This is always a live read, so the worktree safety paths never see stale data.
     * A successful read is stored in the cache, which resets the entry's fetch time.
     */
    suspend fun pullRequestDetails(projectBasePath: String?, organizationUrl: String, pullRequestId: Long): PullRequestDetails? {
        val target = resolveTarget(
            operation = "load pull request details",
            projectBasePath = projectBasePath,
            organizationUrl = organizationUrl
        ) ?: return null

        LOG.debug("Loading details for pull request #$pullRequestId in ${target.workspace}/${target.repoSlug}")
        val currentUserUuid = currentUser(apiToken = target.apiToken)?.uuid
        if (currentUserUuid == null) {
            LOG.debug("Current user uuid is unavailable; approval state of pull request #$pullRequestId is treated as not approved")
        }
        val details = pullRequestClient.getPullRequestDetails(
            workspace = target.workspace,
            repoSlug = target.repoSlug,
            pullRequestId = pullRequestId,
            currentUserUuid = currentUserUuid,
            apiToken = target.apiToken
        )
        if (details != null) {
            pullRequestCache.upsertDetails(workspace = target.workspace, repoSlug = target.repoSlug, details = details)
        }
        return details
    }

    /** Returns null when the commits could not be loaded; the pull request id is reported in the logs. */
    suspend fun pullRequestCommits(projectBasePath: String?, organizationUrl: String, pullRequestId: Long): PagedItems<PullRequestCommit>? {
        val target = resolveTarget(
            operation = "load pull request commits",
            projectBasePath = projectBasePath,
            organizationUrl = organizationUrl
        ) ?: return null

        LOG.debug("Loading commits for pull request #$pullRequestId in ${target.workspace}/${target.repoSlug}")
        val commits = pullRequestClient.listPullRequestCommits(
            workspace = target.workspace,
            repoSlug = target.repoSlug,
            pullRequestId = pullRequestId,
            apiToken = target.apiToken
        )
        LOG.debug("Loaded ${commits?.items?.size ?: 0} commit(s) for pull request #$pullRequestId in ${target.workspace}/${target.repoSlug}")
        return commits
    }

    /**
     * Loads the details of a single pull request addressed directly by [workspace] and [repoSlug], without deriving
     * them from an open project's base path. The Workspace tabs already carry the workspace and repository slug on
     * each row, so this avoids depending on an open project when re-checking whether a pull request is still open.
     * Returns null when the OAuth login is unavailable or when Bitbucket returns no details.
     */
    suspend fun pullRequestDetailsFor(workspace: String, repoSlug: String, organizationUrl: String, pullRequestId: Long): PullRequestDetails? {
        val apiToken = accessTokenProvider.bearerTokenOrNull()
        if (apiToken == null) {
            LOG.info("Cannot load pull request details for $workspace/$repoSlug #$pullRequestId: no Bitbucket credentials")
            return null
        }

        LOG.debug("Loading details for pull request #$pullRequestId in $workspace/$repoSlug (direct lookup, token present=${apiToken.isNotEmpty()})")
        val currentUserUuid = currentUser(apiToken = apiToken)?.uuid
        if (currentUserUuid == null) {
            LOG.debug("Current user uuid is unavailable; approval state of pull request #$pullRequestId is treated as not approved")
        }
        val details = pullRequestClient.getPullRequestDetails(
            workspace = workspace,
            repoSlug = repoSlug,
            pullRequestId = pullRequestId,
            currentUserUuid = currentUserUuid,
            apiToken = apiToken
        )
        if (details != null) {
            pullRequestCache.upsertDetails(workspace = workspace, repoSlug = repoSlug, details = details)
        }
        return details
    }

    /**
     * Reads the repository's Bitbucket `mainbranch` name directly from the workspace and slug, without a project base
     * path. Mirrors [pullRequestDetailsFor]: it works from the row's known workspace and slug so it does not depend on
     * an open project, which the work-tree branch-collision flow needs because the colliding clone is not necessarily
     * the current project. Returns null when the OAuth login is unavailable, the lookup fails, or Bitbucket has no name.
     */
    suspend fun mainBranchNameFor(workspace: String, repoSlug: String): String? {
        val apiToken = accessTokenProvider.bearerTokenOrNull()
        if (apiToken == null) {
            LOG.info("Cannot load the main branch for $workspace/$repoSlug: no Bitbucket credentials")
            return null
        }
        LOG.debug("Loading the main branch for $workspace/$repoSlug (direct lookup, token present=${apiToken.isNotEmpty()})")
        return try {
            pullRequestClient.getMainBranchName(workspace = workspace, repoSlug = repoSlug, apiToken = apiToken)
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            LOG.debug("Loading the main branch for $workspace/$repoSlug failed", exception)
            null
        }
    }

    suspend fun performAction(
        projectBasePath: String?,
        organizationUrl: String,
        pullRequest: PullRequestSummary,
        action: PullRequestAction
    ): PullRequestActionResult {
        val target = resolveTarget(
            operation = "perform $action on pull request",
            projectBasePath = projectBasePath,
            organizationUrl = organizationUrl
        ) ?: return PullRequestActionResult.Failed()
        return performActionOn(target = target, pullRequest = pullRequest, action = action)
    }

    /**
     * Runs [action] on a pull request named by [workspace] and [repoSlug], without a project base path (the PR Kanban
     * board). The action uses the fresh summary read by the caller.
     */
    suspend fun performActionFor(workspace: String, repoSlug: String, pullRequest: PullRequestSummary, action: PullRequestAction): PullRequestActionResult {
        val apiToken = accessTokenProvider.bearerTokenOrNull()
        if (apiToken == null) {
            LOG.info("Cannot perform $action on pull request #${pullRequest.id} in $workspace/$repoSlug: no Bitbucket credentials")
            return PullRequestActionResult.Failed()
        }
        val target = RepositoryTarget(workspace = workspace, repoSlug = repoSlug, apiToken = apiToken)
        return performActionOn(target = target, pullRequest = pullRequest, action = action)
    }

    /** Sends one action and mirrors a successful result into the cache. */
    private suspend fun performActionOn(target: RepositoryTarget, pullRequest: PullRequestSummary, action: PullRequestAction): PullRequestActionResult {
        LOG.debug("Performing $action on pull request #${pullRequest.id} in ${target.workspace}/${target.repoSlug}")
        val result = pullRequestClient.performAction(
            workspace = target.workspace,
            repoSlug = target.repoSlug,
            pullRequest = pullRequest,
            action = action,
            apiToken = target.apiToken
        )
        if (result is PullRequestActionResult.Success) {
            patchCacheAfterAction(target = target, pullRequest = pullRequest, action = action)
        }
        return result
    }

    /**
     * Mirrors a successful action into the cached entry, so the Workspace tab shows it without a request. The next
     * Bitbucket read corrects anything this gets wrong. Merge is accepted even when Bitbucket answered asynchronously.
     */
    private suspend fun patchCacheAfterAction(target: RepositoryTarget, pullRequest: PullRequestSummary, action: PullRequestAction) {
        val key = PullRequestCacheKey.of(workspace = target.workspace, repoSlug = target.repoSlug, prNum = pullRequest.id)
        // Nothing is cached for this pull request, so there is nothing to patch and no user lookup is needed.
        if (pullRequestCache.get(key = key) == null) {
            return
        }
        when (action) {
            PullRequestAction.Merge -> closeCachedEntry(key = key, state = PullRequestState.Merged)
            PullRequestAction.Decline -> closeCachedEntry(key = key, state = PullRequestState.Declined)
            PullRequestAction.MarkAsDraft -> pullRequestCache.patch(key = key) { entry -> entry.copy(isDraft = true) }
            PullRequestAction.MarkAsReady -> pullRequestCache.patch(key = key) { entry -> entry.copy(isDraft = false) }
            PullRequestAction.Approve,
            PullRequestAction.Unapprove,
            PullRequestAction.RequestChanges,
            PullRequestAction.RemoveChangesRequest -> patchCachedReviewerState(target = target, key = key, action = action)
        }
    }

    /** Applies an approval or changes-requested action to the current user's reviewer row. Without the user uuid, the listings are invalidated. */
    private suspend fun patchCachedReviewerState(target: RepositoryTarget, key: PullRequestCacheKey, action: PullRequestAction) {
        val userUuid = currentUser(apiToken = target.apiToken)?.uuid
        if (userUuid == null) {
            pullRequestCache.invalidateListingsContaining(key = key)
            return
        }
        pullRequestCache.patch(key = key) { entry -> entry.withReviewerAction(userUuid = userUuid, action = action) }
    }

    /** Moves a closed pull request out of the open listings. Its entry stays, with the closing time left to the next fetch. */
    private fun closeCachedEntry(key: PullRequestCacheKey, state: PullRequestState) {
        pullRequestCache.patch(key = key) { entry -> entry.copy(state = state) }
        pullRequestCache.removeFromOpenListings(key = key)
    }

    private fun CachedPullRequest.withReviewerAction(userUuid: String, action: PullRequestAction): CachedPullRequest {
        val isCurrentUser: (String) -> Boolean = { uuid -> BitbucketAccountUuid.matches(first = uuid, second = userUuid) }
        val approvers = when (action) {
            PullRequestAction.Approve -> approverUuids + userUuid
            PullRequestAction.Unapprove, PullRequestAction.RequestChanges -> approverUuids.filterNot(isCurrentUser).toSet()
            else -> approverUuids
        }
        val reviewersAfter = reviewers.map { reviewer ->
            if (isCurrentUser(reviewer.uuid)) withStatusFor(reviewer = reviewer, action = action) else reviewer
        }
        return copy(approverUuids = approvers, reviewers = reviewersAfter)
    }

    private fun withStatusFor(reviewer: CachedReviewer, action: PullRequestAction): CachedReviewer {
        return when (action) {
            PullRequestAction.Approve -> reviewer.copy(approved = true, needsWork = false)
            PullRequestAction.Unapprove -> reviewer.copy(approved = false)
            PullRequestAction.RequestChanges -> reviewer.copy(approved = false, needsWork = true)
            PullRequestAction.RemoveChangesRequest -> reviewer.copy(needsWork = false)
            else -> reviewer
        }
    }

    /**
     * Declines a pull request and, when requested, records the trimmed reason in a top-level comment.
     *
     * Bitbucket's decline endpoint does not accept a reason field, so the comment is deliberately a secondary action:
     * a comment failure never changes an already-successful decline into a failed action.
     */
    suspend fun declinePullRequest(
        projectBasePath: String?,
        organizationUrl: String,
        pullRequest: PullRequestSummary,
        reason: String
    ): PullRequestDeclineResult {
        val target = resolveTarget(
            operation = "decline pull request",
            projectBasePath = projectBasePath,
            organizationUrl = organizationUrl
        ) ?: return PullRequestDeclineResult.Failed(failure = PullRequestActionResult.Failed())

        val normalizedReason = reason.trim()
        LOG.info(
            "Declining pull request #${pullRequest.id} in ${target.workspace}/${target.repoSlug} " +
                "(reasonPresent=${normalizedReason.isNotEmpty()})"
        )
        val declineResult = pullRequestClient.performAction(
            workspace = target.workspace,
            repoSlug = target.repoSlug,
            pullRequest = pullRequest,
            action = PullRequestAction.Decline,
            apiToken = target.apiToken
        )
        if (declineResult is PullRequestActionResult.Failed) {
            return PullRequestDeclineResult.Failed(failure = declineResult)
        }
        val key = PullRequestCacheKey.of(workspace = target.workspace, repoSlug = target.repoSlug, prNum = pullRequest.id)
        closeCachedEntry(key = key, state = PullRequestState.Declined)

        if (normalizedReason.isEmpty()) {
            return PullRequestDeclineResult.Success()
        }

        val commentResult = pullRequestClient.createComment(
            workspace = target.workspace,
            repoSlug = target.repoSlug,
            pullRequestId = pullRequest.id,
            content = declinedCommentBody(reason = normalizedReason),
            apiToken = target.apiToken,
            parentCommentId = null
        )
        if (commentResult !is PullRequestActionResult.Failed) {
            pullRequestCache.patch(key = key) { entry -> entry.copy(commentCount = entry.commentCount + 1) }
        }
        return if (commentResult is PullRequestActionResult.Failed) {
            LOG.warn(
                "Declined pull request #${pullRequest.id}, but could not post the decline comment " +
                    "in ${target.workspace}/${target.repoSlug}",
                commentResult.cause
            )
            PullRequestDeclineResult.Success(commentFailure = commentResult)
        } else {
            PullRequestDeclineResult.Success()
        }
    }

    suspend fun currentUserUuid(projectBasePath: String?, organizationUrl: String): String? {
        val target = resolveTarget(
            operation = "load the current user uuid",
            projectBasePath = projectBasePath,
            organizationUrl = organizationUrl
        ) ?: return null
        return currentUser(apiToken = target.apiToken)?.uuid
    }

    suspend fun currentUserAvatarUrl(projectBasePath: String?, organizationUrl: String): String? {
        val target = resolveTarget(
            operation = "load the current user avatar",
            projectBasePath = projectBasePath,
            organizationUrl = organizationUrl
        ) ?: return null
        return currentUser(apiToken = target.apiToken)?.avatarUrl
    }

    suspend fun listPullRequestComments(projectBasePath: String?, organizationUrl: String, pullRequestId: Long): PagedItems<PullRequestComment>? {
        val target = resolveTarget(
            operation = "list comments of pull request",
            projectBasePath = projectBasePath,
            organizationUrl = organizationUrl
        ) ?: return null

        LOG.debug("Listing comments for pull request #$pullRequestId in ${target.workspace}/${target.repoSlug}")
        return pullRequestClient.listComments(
            workspace = target.workspace,
            repoSlug = target.repoSlug,
            pullRequestId = pullRequestId,
            apiToken = target.apiToken
        )
    }

    /** Returns null when the target cannot be resolved or any page fails; tasks are sorted by id. */
    suspend fun listPullRequestTasks(projectBasePath: String?, organizationUrl: String, pullRequestId: Long): List<PullRequestTask>? {
        val target = resolveTarget(
            operation = "list tasks of pull request",
            projectBasePath = projectBasePath,
            organizationUrl = organizationUrl
        ) ?: return null

        LOG.debug("Listing tasks for pull request #$pullRequestId in ${target.workspace}/${target.repoSlug}")
        return pullRequestClient.listTasks(
            workspace = target.workspace,
            repoSlug = target.repoSlug,
            pullRequestId = pullRequestId,
            apiToken = target.apiToken
        )
    }

    suspend fun addComment(projectBasePath: String?, organizationUrl: String, pullRequestId: Long, content: String): PullRequestActionResult {
        return applyCommentChange(
            projectBasePath = projectBasePath,
            organizationUrl = organizationUrl,
            pullRequestId = pullRequestId,
            change = CommentChange.Create(content = content)
        )
    }

    suspend fun applyCommentChange(projectBasePath: String?, organizationUrl: String, pullRequestId: Long, change: CommentChange): PullRequestActionResult {
        val target = resolveTarget(
            operation = commentChangeOperation(change),
            projectBasePath = projectBasePath,
            organizationUrl = organizationUrl
        ) ?: return PullRequestActionResult.Failed()
        val inlinePathToCheck = when (change) {
            is CommentChange.CreateFileScoped -> change.path
            is CommentChange.CreateInlineLine -> change.path
            else -> null
        }
        if (inlinePathToCheck != null && inlinePathToCheck.isBlank()) {
            LOG.info("Cannot comment on pull request #$pullRequestId: the file path is empty")
            return PullRequestActionResult.Failed(message = "File path is empty")
        }

        LOG.debug(
            "Applying ${change::class.simpleName} ${commentChangeTarget(change)} of pull request #$pullRequestId in ${target.workspace}/${target.repoSlug}"
        )
        val result = when (change) {
            is CommentChange.Create -> {
                createComment(target = target, pullRequestId = pullRequestId, content = change.content, parentCommentId = null)
            }

            is CommentChange.CreateFileScoped -> {
                createComment(
                    target = target,
                    pullRequestId = pullRequestId,
                    content = change.content,
                    parentCommentId = null,
                    inlinePath = change.path
                )
            }

            is CommentChange.CreateInlineLine -> {
                createComment(
                    target = target,
                    pullRequestId = pullRequestId,
                    content = change.content,
                    parentCommentId = null,
                    inlinePath = change.path,
                    inlineLine = change.line,
                    inlineSide = change.side
                )
            }

            is CommentChange.Reply -> {
                createComment(
                    target = target,
                    pullRequestId = pullRequestId,
                    content = change.content,
                    parentCommentId = change.commentId
                )
            }

            is CommentChange.Edit -> {
                pullRequestClient.updateComment(
                    workspace = target.workspace,
                    repoSlug = target.repoSlug,
                    pullRequestId = pullRequestId,
                    commentId = change.commentId,
                    content = change.content,
                    apiToken = target.apiToken
                )
            }

            is CommentChange.Resolve -> {
                pullRequestClient.resolveCommentThread(
                    workspace = target.workspace,
                    repoSlug = target.repoSlug,
                    pullRequestId = pullRequestId,
                    commentId = change.commentId,
                    apiToken = target.apiToken
                )
            }

            is CommentChange.Unresolve -> {
                pullRequestClient.reopenCommentThread(
                    workspace = target.workspace,
                    repoSlug = target.repoSlug,
                    pullRequestId = pullRequestId,
                    commentId = change.commentId,
                    apiToken = target.apiToken
                )
            }

            is CommentChange.Delete -> {
                pullRequestClient.deleteComment(
                    workspace = target.workspace,
                    repoSlug = target.repoSlug,
                    pullRequestId = pullRequestId,
                    commentId = change.commentId,
                    apiToken = target.apiToken
                )
            }
        }
        val delta = commentCountDelta(change = change)
        if (result is PullRequestActionResult.Success && delta != 0) {
            // Best effort: Bitbucket can count deleted or replied comments differently, and the next read corrects it.
            val key = PullRequestCacheKey.of(workspace = target.workspace, repoSlug = target.repoSlug, prNum = pullRequestId)
            pullRequestCache.patch(key = key) { entry -> entry.copy(commentCount = (entry.commentCount + delta).coerceAtLeast(0)) }
        }
        return result
    }

    private fun commentCountDelta(change: CommentChange): Int {
        return when (change) {
            is CommentChange.Create, is CommentChange.CreateFileScoped, is CommentChange.CreateInlineLine, is CommentChange.Reply -> 1
            is CommentChange.Delete -> -1
            is CommentChange.Edit, is CommentChange.Resolve, is CommentChange.Unresolve -> 0
        }
    }

    private suspend fun createComment(
        target: RepositoryTarget,
        pullRequestId: Long,
        content: String,
        parentCommentId: Long?,
        inlinePath: String? = null,
        inlineLine: Int? = null,
        inlineSide: InlineCommentSide = InlineCommentSide.AFTER
    ): PullRequestActionResult {
        return pullRequestClient.createComment(
            workspace = target.workspace,
            repoSlug = target.repoSlug,
            pullRequestId = pullRequestId,
            content = content,
            apiToken = target.apiToken,
            parentCommentId = parentCommentId,
            inlinePath = inlinePath,
            inlineLine = inlineLine,
            inlineSide = inlineSide
        )
    }

    /**
     * Uploads the image [file] to the Downloads of the project's repository, for embedding in a comment or description.
     *
     * The type and size are checked first ([CommentImagePolicy]), so a refused file is never read in full or sent. The
     * stored name is `diffy-<pullRequestId>-<uuid>.<ext>` (`diffy-new-...` when [pullRequestId] is null, on the new pull
     * request form), and the result carries the web URL to embed with the fixed alt text. The user's file name and path
     * are never logged or uploaded.
     */
    suspend fun uploadCommentImage(projectBasePath: String?, organizationUrl: String, pullRequestId: Long?, file: Path): CommentImageUploadResult {
        val extension = CommentImagePolicy.extensionOf(fileName = file.fileName?.toString().orEmpty())
        if (extension !in CommentImagePolicy.SUPPORTED_EXTENSIONS) {
            LOG.info("Cannot upload a comment image: unsupported extension '$extension'")
            return CommentImageUploadResult.Rejected(reason = CommentImageRejection.UnsupportedType)
        }
        val bytes = when (val read = readCommentImage(file = file, extension = extension)) {
            is CommentImageRead.Refused -> return CommentImageUploadResult.Rejected(reason = read.reason)
            is CommentImageRead.Bytes -> read.bytes
        }
        val operation = "upload comment image"
        val repository = resolveRepository(operation = operation, projectBasePath = projectBasePath, organizationUrl = organizationUrl)
            ?: return CommentImageUploadResult.Rejected(reason = CommentImageRejection.NoRepository)
        val apiToken = accessTokenProvider.bearerTokenOrNull()
        if (apiToken == null) {
            LOG.info("Cannot $operation: no Bitbucket credentials")
            return CommentImageUploadResult.Rejected(reason = CommentImageRejection.NoToken)
        }
        val fileName = CommentImagePolicy.downloadFileName(pullRequestId = pullRequestId, extension = extension, uuid = uuidProvider())
        val result = downloadsClient.uploadFile(
            workspace = repository.workspace,
            repoSlug = repository.repoSlug,
            apiToken = apiToken,
            fileName = fileName,
            bytes = bytes,
            mediaType = CommentImagePolicy.MEDIA_TYPES.getValue(extension)
        )
        return when (result) {
            is DownloadUploadResult.Uploaded -> {
                LOG.debug("Uploaded a comment image (extension=$extension, size=${bytes.size} bytes) to ${repository.workspace}/${repository.repoSlug}")
                CommentImageUploadResult.Uploaded(
                    markdownUrl = BitbucketRepositoryUrls.repositoryDownloadWebUrl(
                        workspace = repository.workspace,
                        repoSlug = repository.repoSlug,
                        fileName = result.fileName
                    ),
                    altText = CommentImagePolicy.COMMENT_IMAGE_ALT_TEXT
                )
            }
            is DownloadUploadResult.Failed -> {
                LOG.debug("Could not upload a comment image (extension=$extension, size=${bytes.size} bytes): ${result.reason}")
                CommentImageUploadResult.Failed(reason = result.reason, cause = result.cause)
            }
        }
    }

    /** Reads [file] off the event dispatch thread, refusing it when it is above the upload limit or cannot be read. */
    private suspend fun readCommentImage(file: Path, extension: String): CommentImageRead {
        return withContext(Dispatchers.IO) {
            try {
                val size = Files.size(file)
                if (size > CommentImagePolicy.MAX_UPLOAD_BYTES) {
                    LOG.info("Cannot upload a comment image: $size bytes is above the ${CommentImagePolicy.MAX_UPLOAD_BYTES} byte limit (extension=$extension)")
                    CommentImageRead.Refused(reason = CommentImageRejection.TooLarge)
                } else {
                    CommentImageRead.Bytes(bytes = Files.readAllBytes(file))
                }
            } catch (exception: IOException) {
                LOG.debug("Could not read a comment image (extension=$extension)", exception)
                CommentImageRead.Refused(reason = CommentImageRejection.Unreadable)
            } catch (exception: UnsupportedOperationException) {
                LOG.debug("Could not read a comment image (extension=$extension)", exception)
                CommentImageRead.Refused(reason = CommentImageRejection.Unreadable)
            }
        }
    }

    private sealed interface CommentImageRead {
        class Bytes(val bytes: ByteArray) : CommentImageRead

        data class Refused(val reason: CommentImageRejection) : CommentImageRead
    }

    /** Names the failure so the early-return logs read as the action the user attempted. */
    private fun commentChangeOperation(change: CommentChange): String {
        return when (change) {
            is CommentChange.Create -> "comment on pull request"
            is CommentChange.CreateFileScoped -> "comment on a pull request file"
            is CommentChange.CreateInlineLine -> "comment on a pull request line"
            is CommentChange.Reply -> "reply to a pull request comment"
            is CommentChange.Edit -> "edit a pull request comment"
            is CommentChange.Resolve -> "resolve a pull request comment"
            is CommentChange.Unresolve -> "unresolve a pull request comment"
            is CommentChange.Delete -> "delete a pull request comment"
        }
    }

    private fun commentChangeTarget(change: CommentChange): String {
        val commentId = change.commentId ?: return "a new comment"
        return "to comment $commentId"
    }

    /**
     * The current user for [apiToken]. Looked up in this instance first, then in the shared cache, and only then from
     * Bitbucket. A fresh lookup tells the cache which account owns its data.
     */
    private suspend fun currentUser(apiToken: String): CurrentUser? {
        val tokenHash = apiToken.hashCode()
        cachedCurrentUser?.takeIf { cached -> cached.tokenHash == tokenHash }?.let { cached -> return cached.user }
        pullRequestCache.cachedCurrentUser(tokenHash = tokenHash)?.let { shared ->
            cachedCurrentUser = CachedCurrentUser(tokenHash = tokenHash, user = shared)
            return shared
        }
        val user = pullRequestClient.getCurrentUser(apiToken = apiToken) ?: return null
        cachedCurrentUser = CachedCurrentUser(tokenHash = tokenHash, user = user)
        pullRequestCache.rememberCurrentUser(tokenHash = tokenHash, user = user)
        pullRequestCache.bindUser(userUuid = user.uuid)
        return user
    }

    /** Keyed by a hash of the token so that a token change fetches the user again. */
    private data class CachedCurrentUser(val tokenHash: Int, val user: CurrentUser)

    /** Keyed by workspace and a hash of the token so that a configuration change fetches the members again. */
    private data class CachedMembers(val workspace: String, val tokenHash: Int, val members: WorkspaceMembers)

    private suspend fun resolveTarget(operation: String, projectBasePath: String?, organizationUrl: String): RepositoryTarget? {
        val resolved = resolveRepository(operation = operation, projectBasePath = projectBasePath, organizationUrl = organizationUrl)
            ?: return null

        val apiToken = accessTokenProvider.bearerTokenOrNull()
        if (apiToken == null) {
            LOG.info("Cannot $operation: no Bitbucket credentials")
            return null
        }

        return RepositoryTarget(workspace = resolved.workspace, repoSlug = resolved.repoSlug, apiToken = apiToken)
    }

    /** The repository of [projectBasePath], or null (logged at info) when none resolves. */
    private suspend fun resolveRepository(operation: String, projectBasePath: String?, organizationUrl: String): ResolvedProjectRepository? {
        val configuredWorkspace = BitbucketRepositoryUrls.workspaceFromOrganizationUrl(organizationUrl)
        // A confirmed worktree gets its slug from its known folder layout; other checkouts use the git remote first.
        val resolved = withContext(Dispatchers.IO) {
            ProjectRepositoryResolver.resolve(
                projectBasePath = projectBasePath,
                configuredWorkspace = configuredWorkspace,
                readRemoteUrl = readRemoteUrl,
                workTreeDirectory = configurationService?.workTreeDirectoryOrNull()
            )
        }
        if (resolved == null) {
            LOG.info("Cannot $operation: no repository resolved for project base path $projectBasePath")
            return null
        }
        return resolved
    }

    private data class RepositoryTarget(val workspace: String, val repoSlug: String, val apiToken: String) {
        override fun toString(): String {
            return "RepositoryTarget(workspace=$workspace, repoSlug=$repoSlug)"
        }
    }

    companion object {
        private val LOG = logger<DiffyOpenPullRequestService>()

        /** Caps the `/users/{uuid}` requests in flight, so a conversation with many unknown mentions does not flood Bitbucket. */
        private const val MAX_CONCURRENT_USER_LOOKUPS = 4
    }
}