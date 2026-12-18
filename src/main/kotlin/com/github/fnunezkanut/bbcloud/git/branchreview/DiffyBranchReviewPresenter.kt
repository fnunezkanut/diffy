package com.github.fnunezkanut.bbcloud.git.branchreview

import com.github.fnunezkanut.bbcloud.cache.CachedPullRequest
import com.github.fnunezkanut.bbcloud.cache.DiffyPullRequestCache
import com.github.fnunezkanut.bbcloud.config.DiffyConfigurationService
import com.github.fnunezkanut.bbcloud.project.ProjectRepositoryResolver
import com.github.fnunezkanut.bbcloud.project.ResolvedProjectRepository
import com.github.fnunezkanut.bbcloud.ui.worktree.PullRequestWorktreeOpener
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import git4idea.GitStandardLocalBranch
import git4idea.repo.GitRepository
import git4idea.ui.branch.GitBranchReviewPresenter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Supplies Bitbucket pull request titles and the "Open Review" action to the 2026.3 Git tool window's Worktrees tab.
 *
 * It reads only the Diffy pull request cache, with no network call, and refreshes every 30 seconds. It is display only:
 * [PullRequestWorktreeOpener] re-checks the pull request live before opening its work tree.
 *
 * This uses the `@ApiStatus.Experimental` `Git4Idea.gitBranchReviewPresenter` extension point. A platform change can
 * disable the Worktrees tab integration, but it cannot affect the rest of the plugin.
 */
class DiffyBranchReviewPresenter() : GitBranchReviewPresenter {
    private var resolveRepository: (GitRepository) -> ResolvedProjectRepository?
    private var openPullRequests: (workspace: String, repoSlug: String) -> List<CachedPullRequest>
    private var openReview: (BranchReviewTarget) -> Unit
    private var refreshInterval: Duration
    private var isConfigured: () -> Boolean

    init {
        resolveRepository = { repository -> resolveRepositoryDefault(repository = repository) }
        openPullRequests = { workspace, repoSlug ->
            DiffyPullRequestCache.getInstance().entriesForRepo(
                workspace = workspace,
                repoSlug = repoSlug,
                includeClosed = false
            )
        }
        openReview = { target ->
            ApplicationManager.getApplication()
                .service<PullRequestWorktreeOpener>()
                .openFromIde(workspace = target.workspace, repoSlug = target.repoSlug, prNumber = target.prNumber)
        }
        refreshInterval = DEFAULT_REFRESH_INTERVAL
        isConfigured = {
            DiffyConfigurationService.getInstance().workspaceSlugOrNull() != null
        }
    }

    internal constructor(
        resolveRepository: (GitRepository) -> ResolvedProjectRepository?,
        openPullRequests: (workspace: String, repoSlug: String) -> List<CachedPullRequest>,
        openReview: (BranchReviewTarget) -> Unit,
        refreshInterval: Duration = DEFAULT_REFRESH_INTERVAL,
        isConfigured: () -> Boolean
    ) : this() {
        this.resolveRepository = resolveRepository
        this.openPullRequests = openPullRequests
        this.openReview = openReview
        this.refreshInterval = refreshInterval
        this.isConfigured = isConfigured
    }

    override fun getReviewsFlow(
        repository: GitRepository,
        branches: Set<GitStandardLocalBranch>
    ): Flow<Map<GitStandardLocalBranch, GitBranchReviewPresenter.Review>> {
        val configured = try {
            isConfigured()
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            LOG.warn("Could not check whether Diffy is configured for the Worktrees tab", exception)
            false
        }
        if (branches.isEmpty() || !configured) {
            return flowOf(emptyMap())
        }

        val branchesByName = branches.associateBy { branch -> branch.name }
        return flow {
            val resolved = try {
                resolveRepository(repository)
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                LOG.debug("Could not resolve the Worktrees tab repository", exception)
                null
            }
            if (resolved == null) {
                emit(emptyMap())
                return@flow
            }
            while (currentCoroutineContext().isActive) {
                val targets = try {
                    val entries = openPullRequests(resolved.workspace, resolved.repoSlug)
                    BranchPullRequestMatcher.match(branchNames = branchesByName.keys, openPullRequests = entries)
                        .mapValues { (_, pullRequest) -> pullRequest.toBranchReviewTarget() }
                } catch (exception: CancellationException) {
                    throw exception
                } catch (exception: Exception) {
                    LOG.debug("Could not read the pull request cache for the Worktrees tab", exception)
                    null
                }
                if (targets != null) {
                    emit(targets)
                }
                delay(refreshInterval)
            }
        }
            .distinctUntilChanged()
            .map { targets -> reviewsByBranch(branchesByName = branchesByName, targets = targets) }
            .flowOn(Dispatchers.IO)
    }

    private fun reviewsByBranch(
        branchesByName: Map<String, GitStandardLocalBranch>,
        targets: Map<String, BranchReviewTarget>
    ): Map<GitStandardLocalBranch, GitBranchReviewPresenter.Review> {
        val reviews = mutableMapOf<GitStandardLocalBranch, GitBranchReviewPresenter.Review>()
        for ((branchName, target) in targets) {
            val branch = branchesByName[branchName] ?: continue
            reviews[branch] = GitBranchReviewPresenter.Review(target.title) { onOpen(target = target) }
        }
        return reviews
    }

    private fun onOpen(target: BranchReviewTarget) {
        LOG.info("User chose Open Review in the Git Worktrees tab for pull request #${target.prNumber}")
        openReview(target)
    }

    private fun resolveRepositoryDefault(repository: GitRepository): ResolvedProjectRepository? {
        val configuration = DiffyConfigurationService.getInstance()
        return ProjectRepositoryResolver.resolve(
            projectBasePath = repository.root.path,
            configuredWorkspace = configuration.workspaceSlugOrNull(),
            readRemoteUrl = { _ -> originUrlOf(repository = repository) },
            workTreeDirectory = configuration.workTreeDirectoryOrNull()
        )
    }

    private fun originUrlOf(repository: GitRepository): String? {
        return repository.remotes.firstOrNull { remote -> remote.name == "origin" }?.urls?.firstOrNull()
    }

    companion object {
        private val LOG = logger<DiffyBranchReviewPresenter>()
        private val DEFAULT_REFRESH_INTERVAL = 30.seconds
    }
}