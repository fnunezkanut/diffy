package com.github.fnunezkanut.bbcloud.project

import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.bitbucket.BitbucketWorkspaceRepository
import com.github.fnunezkanut.bbcloud.bitbucket.DiffyWorkspaceRepositoryService
import com.github.fnunezkanut.bbcloud.bitbucket.RepositoryLookupResult
import com.github.fnunezkanut.bbcloud.config.CheckedOutProjectRegistration
import com.github.fnunezkanut.bbcloud.config.DiffyConfigurationService
import com.github.fnunezkanut.bbcloud.git.DiffyProjectCloneService
import com.github.fnunezkanut.bbcloud.git.ProjectCloneResult
import com.github.fnunezkanut.bbcloud.ui.otherprojects.WatchedProjectsViewModel
import com.intellij.notification.NotificationType
import com.intellij.openapi.diagnostic.logger
import java.nio.file.Path

private val LOG = logger<WorkspaceRepositoryCheckout>()

private const val MAX_FAILURE_OUTPUT_LENGTH = 600

/** The outcome of [WorkspaceRepositoryCheckout.cloneAndRegister]. */
sealed interface WorkspaceRepositoryCheckoutResult {
    data class CheckedOut(
        val repository: BitbucketWorkspaceRepository,
        val checkoutPath: Path,
        val branch: String?,
        val registration: CheckedOutProjectRegistration
    ) : WorkspaceRepositoryCheckoutResult

    /** The clone step found a folder with the repository's name, so nothing was cloned or registered. */
    data class AlreadyPresent(val checkoutPath: Path) : WorkspaceRepositoryCheckoutResult

    data object InvalidTarget : WorkspaceRepositoryCheckoutResult

    data class CloneFailed(val output: String) : WorkspaceRepositoryCheckoutResult
}

/** The text and severity of the notification that reports a registered checkout. */
data class CheckoutNotice(val content: String, val type: NotificationType)

/**
 * The shared verify, clone and register steps of checking out a workspace repository. The Checkout Project dialog of the
 * Watched Projects tab and the browser "Clone in IntelliJ" request both use it, so they produce the same result.
 */
class WorkspaceRepositoryCheckout(
    private val repositoryService: DiffyWorkspaceRepositoryService,
    private val cloneService: DiffyProjectCloneService,
    private val configurationService: DiffyConfigurationService
) {
    /** Re-checks against Bitbucket that the repository exists and that the signed-in user can see it. */
    suspend fun verify(workspace: String, repoSlug: String): RepositoryLookupResult {
        return repositoryService.verifyRepository(workspace = workspace, repoSlug = repoSlug)
    }

    /**
     * Clones [verified] over SSH into [projectsDirectory] and, on success, registers it in Watched Projects.
     * [runClone] runs the clone step, so each caller can wrap it in its own progress UI.
     */
    suspend fun cloneAndRegister(
        workspace: String,
        projectsDirectory: Path,
        verified: BitbucketWorkspaceRepository,
        runClone: suspend (suspend () -> ProjectCloneResult) -> ProjectCloneResult
    ): WorkspaceRepositoryCheckoutResult {
        val cloneUrl = sshCloneUrlFor(repository = verified, workspace = workspace)
        if (cloneUrl != verified.sshCloneUrl) {
            LOG.info("Bitbucket returned no usable SSH clone URL for ${verified.slug}; using $cloneUrl")
        } else {
            LOG.debug("Cloning ${verified.slug} over SSH")
        }
        val cloneResult = runClone {
            cloneService.cloneProject(projectsDirectory = projectsDirectory, repoSlug = verified.slug, cloneUrl = cloneUrl)
        }
        return when (cloneResult) {
            is ProjectCloneResult.Success -> {
                val registration = configurationService.registerCheckedOutProject(
                    repoSlug = verified.slug,
                    avatarUrl = verified.avatarUrl
                )
                WorkspaceRepositoryCheckoutResult.CheckedOut(
                    repository = verified,
                    checkoutPath = cloneResult.checkoutPath,
                    branch = cloneResult.branch,
                    registration = registration
                )
            }
            is ProjectCloneResult.TargetExists -> {
                WorkspaceRepositoryCheckoutResult.AlreadyPresent(checkoutPath = cloneResult.checkoutPath)
            }
            ProjectCloneResult.InvalidTarget -> {
                WorkspaceRepositoryCheckoutResult.InvalidTarget
            }
            is ProjectCloneResult.Failed -> {
                LOG.warn("Cloning ${verified.slug} failed")
                WorkspaceRepositoryCheckoutResult.CloneFailed(output = cloneResult.output)
            }
        }
    }
}

/**
 * The notification for a checkout that was cloned and registered. [message] looks up a bundle text by key and
 * arguments, so a unit test can replace the bundle.
 */
internal fun registrationNotice(
    slug: String,
    branch: String?,
    mainBranch: String?,
    registration: CheckedOutProjectRegistration,
    message: (String, List<Any>) -> String = { key, arguments -> DiffyBundle.message(key, *arguments.toTypedArray()) }
): CheckoutNotice {
    return when (registration) {
        CheckedOutProjectRegistration.Watched -> {
            CheckoutNotice(
                content = message("workspace.watchedProjects.checkout.done", listOf(slug, branch ?: mainBranch ?: "?")),
                type = NotificationType.INFORMATION
            )
        }
        CheckedOutProjectRegistration.AddedUnwatchedLimitReached -> {
            CheckoutNotice(
                content = message(
                    "workspace.watchedProjects.checkout.doneLimit",
                    listOf(slug, WatchedProjectsViewModel.MAX_WATCHED_PROJECTS)
                ),
                type = NotificationType.WARNING
            )
        }
        CheckedOutProjectRegistration.NotResolvable, CheckedOutProjectRegistration.NotConfigured -> {
            CheckoutNotice(
                content = message("workspace.watchedProjects.checkout.doneNotWatched", listOf(slug)),
                type = NotificationType.WARNING
            )
        }
    }
}

/** Git's output for a failed clone, cut to 600 characters, or the generic text when the output is blank. */
internal fun checkoutFailureText(
    output: String,
    genericText: () -> String = { DiffyBundle.message("workspace.watchedProjects.checkout.failed.generic") }
): String {
    val trimmed = output.trim()
    return when {
        trimmed.isBlank() -> genericText()
        trimmed.length > MAX_FAILURE_OUTPUT_LENGTH -> trimmed.substring(0, MAX_FAILURE_OUTPUT_LENGTH) + "\u2026"
        else -> trimmed
    }
}