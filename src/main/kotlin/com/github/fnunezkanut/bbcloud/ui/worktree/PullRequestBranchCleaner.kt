package com.github.fnunezkanut.bbcloud.ui.worktree

import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.auth.DiffyAccessTokenProvider
import com.github.fnunezkanut.bbcloud.bitbucket.DiffyOpenPullRequestService
import com.github.fnunezkanut.bbcloud.bitbucket.OkHttpBitbucketPullRequestClient
import com.github.fnunezkanut.bbcloud.cache.DiffyPullRequestCache
import com.github.fnunezkanut.bbcloud.git.DiffyWorktreeService
import com.github.fnunezkanut.bbcloud.git.PrWorktreeBranchNaming
import com.github.fnunezkanut.bbcloud.git.PullRequestBranchCleanup
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.util.text.StringUtil
import java.nio.file.Path
import kotlin.coroutines.cancellation.CancellationException

/**
 * Cleans up the separate local branch of a pull request after Diffy removed its work tree, and reports the branches
 * that were kept because they hold commits that exist only on this computer.
 *
 * The two collaborators are seams: tests replace the Bitbucket commit loader and the notifier.
 */
class PullRequestBranchCleaner(
    private val worktreeService: DiffyWorktreeService,
    private val commitHashesLoader: CommitHashesLoader,
    private val notifier: KeptBranchNotifier
) {
    /** Loads the commits Bitbucket lists for a pull request, or null when they are unavailable. */
    fun interface CommitHashesLoader {
        suspend fun load(sourceCheckoutRoot: Path, organizationUrl: String, pullRequestId: Long): List<String>?
    }

    /** Shows the kept-branch notification of one removal or prune run. */
    fun interface KeptBranchNotifier {
        fun notify(branches: List<KeptBranch>)
    }

    /** One branch kept because [commitCount] commit(s) exist only on this computer. */
    data class KeptBranch(val branchName: String, val commitCount: Int)

    /**
     * The separate local branch of pull request [prNumber] that is checked out in [worktreePath], or null when the
     * work tree has no such branch. Call this before the work tree is removed, while git can still report its branch.
     */
    suspend fun captureBranch(sourceCheckoutRoot: Path, worktreePath: Path, prNumber: Long): String? {
        val branch = worktreeService.worktreeBranch(
            sourceCheckoutRoot = sourceCheckoutRoot,
            worktreePath = worktreePath
        ) ?: return null
        return branch.takeIf { name -> PrWorktreeBranchNaming.isAliasFor(prNumber = prNumber, branchName = name) }
    }

    /**
     * Cleans up [branchName] after its work tree was removed. The Bitbucket commit list is loaded first; when it is
     * unavailable, the git layer keeps the branch as unverified instead of deleting it.
     */
    suspend fun cleanup(sourceCheckoutRoot: Path, prNumber: Long, branchName: String, organizationUrl: String): PullRequestBranchCleanup {
        val commitHashes = try {
            commitHashesLoader.load(
                sourceCheckoutRoot = sourceCheckoutRoot,
                organizationUrl = organizationUrl,
                pullRequestId = prNumber
            )
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            LOG.debug("Could not load the commits of pull request #$prNumber for branch cleanup", exception)
            null
        }
        LOG.debug("Loaded ${commitHashes?.size ?: 0} commit(s) of pull request #$prNumber for branch cleanup")
        return worktreeService.cleanUpPullRequestBranch(
            sourceCheckoutRoot = sourceCheckoutRoot,
            prNumber = prNumber,
            branchName = branchName,
            pullRequestCommitHashes = commitHashes
        )
    }

    /**
     * Reports the branches of [cleanups] that were kept as unpublished, in one notification for the whole run.
     * Unverified branches are only logged, because Bitbucket could not confirm their state.
     */
    fun notifyKept(cleanups: List<PullRequestBranchCleanup>) {
        val kept = cleanups.filterIsInstance<PullRequestBranchCleanup.KeptUnpublished>()
            .map { cleanup -> KeptBranch(branchName = cleanup.branchName, commitCount = cleanup.count) }
        if (kept.isEmpty()) {
            return
        }
        notifier.notify(branches = kept)
    }

    companion object {
        private val LOG = logger<PullRequestBranchCleaner>()

        /** The production cleaner: Bitbucket commits and one balloon per call. */
        fun platform(worktreeService: DiffyWorktreeService = DiffyWorktreeService.getInstance()): PullRequestBranchCleaner {
            return PullRequestBranchCleaner(
                worktreeService = worktreeService,
                commitHashesLoader = PlatformCommitHashesLoader,
                notifier = PlatformKeptBranchNotifier
            )
        }
    }
}

/** Reads the pull request commits from Bitbucket for [PullRequestBranchCleaner]. */
private object PlatformCommitHashesLoader : PullRequestBranchCleaner.CommitHashesLoader {
    private val LOG = logger<PlatformCommitHashesLoader>()

    override suspend fun load(sourceCheckoutRoot: Path, organizationUrl: String, pullRequestId: Long): List<String>? {
        return try {
            val service = DiffyOpenPullRequestService(
                accessTokenProvider = ApplicationManager.getApplication().service<DiffyAccessTokenProvider>(),
                pullRequestClient = OkHttpBitbucketPullRequestClient(),
                pullRequestCache = DiffyPullRequestCache.getInstance()
            )
            service.pullRequestCommits(
                projectBasePath = sourceCheckoutRoot.toString(),
                organizationUrl = organizationUrl,
                pullRequestId = pullRequestId
            )?.items?.map { commit -> commit.hash }
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            LOG.debug("Could not load the commits of pull request #$pullRequestId", exception)
            null
        }
    }
}

/** Shows the kept-branch balloon of one removal or prune run in the Diffy notification group. */
private object PlatformKeptBranchNotifier : PullRequestBranchCleaner.KeptBranchNotifier {
    override fun notify(branches: List<PullRequestBranchCleaner.KeptBranch>) {
        if (branches.isEmpty()) {
            return
        }
        val title: String
        val content: String
        if (branches.size == 1) {
            val branch = branches.single()
            title = DiffyBundle.message("worktree.branchCleanup.kept.title", branch.branchName)
            content = DiffyBundle.message(
                "worktree.branchCleanup.kept.content",
                StringUtil.escapeXmlEntities(branch.branchName),
                branch.commitCount
            )
        } else {
            val list = branches.joinToString(separator = "<br/>") { branch ->
                "• " + StringUtil.escapeXmlEntities(branch.branchName) + " (" + branch.commitCount + ")"
            }
            title = DiffyBundle.message("worktree.branchCleanup.keptMany.title", branches.size)
            content = DiffyBundle.message("worktree.branchCleanup.keptMany.content", list)
        }
        NotificationGroupManager.getInstance()
            .getNotificationGroup(NOTIFICATION_GROUP_ID)
            .createNotification(title, content, NotificationType.INFORMATION)
            .notify(null)
    }

    private const val NOTIFICATION_GROUP_ID = "Diffy"
}