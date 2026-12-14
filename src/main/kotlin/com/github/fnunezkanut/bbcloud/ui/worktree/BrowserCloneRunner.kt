package com.github.fnunezkanut.bbcloud.ui.worktree

import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.bitbucket.RepositoryLookupResult
import com.github.fnunezkanut.bbcloud.config.DiffyConfigurationService
import com.github.fnunezkanut.bbcloud.git.ProjectCloneResult
import com.github.fnunezkanut.bbcloud.project.CheckoutNotice
import com.github.fnunezkanut.bbcloud.project.DiffyWatchedProjectsListener
import com.github.fnunezkanut.bbcloud.project.LocalRepositoryProjectOpener
import com.github.fnunezkanut.bbcloud.project.WorkspaceRepositoryCheckout
import com.github.fnunezkanut.bbcloud.project.WorkspaceRepositoryCheckoutResult
import com.github.fnunezkanut.bbcloud.project.checkoutFailureText
import com.github.fnunezkanut.bbcloud.project.registrationNotice
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.wm.WindowManager
import com.intellij.platform.ide.progress.TaskCancellation
import com.intellij.platform.ide.progress.withBackgroundProgress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.cancellation.CancellationException

/**
 * The work behind a browser "Clone in IntelliJ" request: verify the repository, clone it over SSH into the Projects
 * Directory, add it to Watched Projects and open it. Every outcome is reported as an IDE notification, since the browser
 * only learns that the request was accepted. A repository already in the Projects Directory is opened instead.
 *
 * Kept apart from [BrowserRepositoryCloner] so tests can fake every collaborator; a registered service may only take a
 * [CoroutineScope] in its constructor.
 */
internal class BrowserCloneRunner(
    private val checkout: WorkspaceRepositoryCheckout,
    private val configuration: () -> DiffyConfigurationService,
    private val projectOpener: suspend (String, Path) -> Project?,
    private val notifier: (String, CheckoutNotice) -> Unit,
    private val publisher: (String) -> Unit,
    private val targetProject: () -> Project?,
    private val focusProject: (Project) -> Unit
) {
    private val running: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /**
     * Starts a clone on [scope] and returns true, or returns false when a clone of the same repository is already
     * running. The key is removed in a `finally` block, so no outcome can leave it stuck.
     */
    fun tryStart(scope: CoroutineScope, workspace: String, repoSlug: String): Boolean {
        val key = "$workspace/$repoSlug"
        if (!running.add(key)) {
            LOG.info("Not starting a browser clone of $key: one is already running")
            return false
        }
        LOG.info("Starting a browser clone of $key")
        scope.launch {
            try {
                run(workspace = workspace, repoSlug = repoSlug)
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                LOG.warn("The browser clone of $key failed", exception)
                notifyFailure(content = DiffyBundle.message("workspace.watchedProjects.checkout.failed.generic"))
            } finally {
                running.remove(key)
            }
        }
        return true
    }

    private suspend fun run(workspace: String, repoSlug: String) {
        val projectsDirectory = configuration().projectsDirectoryOrNull()?.let { value -> Path.of(value) }
        val directoryUsable = projectsDirectory != null && withContext(Dispatchers.IO) { Files.isDirectory(projectsDirectory) }
        if (projectsDirectory == null || !directoryUsable) {
            LOG.info("Browser clone of $repoSlug: no usable Projects Directory")
            notifyFailure(content = DiffyBundle.message("browser.clone.failed.noProjectsDirectory"))
            return
        }
        val existing = withContext(Dispatchers.IO) { configuration().localCheckoutPathForRepo(repoSlug = repoSlug) }
        if (existing.isNotEmpty()) {
            openExisting(repoSlug = repoSlug, checkoutPath = Path.of(existing))
            return
        }
        val verified = when (val lookup = checkout.verify(workspace = workspace, repoSlug = repoSlug)) {
            is RepositoryLookupResult.Found -> {
                lookup.repository
            }
            RepositoryLookupResult.NotFound -> {
                notifyWarning(DiffyBundle.message("workspace.watchedProjects.checkout.failed.notFound", repoSlug))
                return
            }
            RepositoryLookupResult.Unauthorized -> {
                LOG.info("Browser clone of $repoSlug: Bitbucket refused the existence check")
                notifyFailure(content = DiffyBundle.message("workspace.watchedProjects.checkout.failed.unauthorized"))
                return
            }
            is RepositoryLookupResult.Failed -> {
                LOG.warn("Could not verify that $repoSlug still exists", lookup.cause)
                notifyFailure(content = DiffyBundle.message("workspace.watchedProjects.checkout.failed.verify", repoSlug))
                return
            }
        }
        val target = targetProject()
        val result = checkout.cloneAndRegister(
            workspace = workspace,
            projectsDirectory = projectsDirectory,
            verified = verified,
            runClone = { cloneStep -> cloneWithProgress(target = target, repoSlug = verified.slug, cloneStep = cloneStep) }
        )
        report(result = result, repoSlug = verified.slug, mainBranch = verified.mainBranch)
    }

    private suspend fun cloneWithProgress(target: Project?, repoSlug: String, cloneStep: suspend () -> ProjectCloneResult): ProjectCloneResult {
        if (target == null) {
            LOG.info("Browser clone of $repoSlug: no open project, cloning without a progress bar")
            return cloneStep()
        }
        return withBackgroundProgress(
            target,
            DiffyBundle.message("workspace.watchedProjects.checkout.progress", repoSlug),
            TaskCancellation.cancellable()
        ) {
            cloneStep()
        }
    }

    private suspend fun report(result: WorkspaceRepositoryCheckoutResult, repoSlug: String, mainBranch: String?) {
        when (result) {
            is WorkspaceRepositoryCheckoutResult.CheckedOut -> {
                LOG.info("Browser clone of $repoSlug finished")
                publisher(repoSlug)
                val opened = projectOpener(repoSlug, result.checkoutPath)
                if (opened == null) {
                    notifyWarning(DiffyBundle.message("browser.clone.openFailed", repoSlug))
                    return
                }
                focusProject(opened)
                val notice = registrationNotice(
                    slug = repoSlug,
                    branch = result.branch,
                    mainBranch = mainBranch,
                    registration = result.registration
                )
                notifier(DiffyBundle.message("workspace.watchedProjects.checkout.title"), notice)
            }
            is WorkspaceRepositoryCheckoutResult.AlreadyPresent -> {
                val resolved = withContext(Dispatchers.IO) { configuration().localCheckoutPathForRepo(repoSlug = repoSlug) }
                if (resolved.isNotEmpty()) {
                    openExisting(repoSlug = repoSlug, checkoutPath = Path.of(resolved))
                } else {
                    notifyWarning(DiffyBundle.message("workspace.watchedProjects.checkout.failed.exists"))
                }
            }
            WorkspaceRepositoryCheckoutResult.InvalidTarget -> {
                notifyFailure(content = DiffyBundle.message("workspace.watchedProjects.checkout.failed.generic"))
            }
            is WorkspaceRepositoryCheckoutResult.CloneFailed -> {
                LOG.info("Browser clone of $repoSlug failed")
                notifyFailure(content = checkoutFailureText(output = result.output), failedTitle = true)
            }
        }
    }

    /**
     * Opens or focuses the existing clone. An entry missing from Watched Projects is added first; an entry that is
     * already there stays as it is, so an unwatched entry stays unwatched.
     */
    private suspend fun openExisting(repoSlug: String, checkoutPath: Path) {
        LOG.info("Browser clone of $repoSlug: already in the Projects Directory")
        val settings = configuration()
        val alreadyListed = settings.watchedProjectsForCurrentWorkspace().any { mapping -> mapping.remoteRepoSlug == repoSlug }
        if (!alreadyListed) {
            settings.registerCheckedOutProject(repoSlug = repoSlug, avatarUrl = null)
            publisher(repoSlug)
        }
        val opened = projectOpener(repoSlug, checkoutPath)
        if (opened == null) {
            notifyWarning(DiffyBundle.message("browser.clone.openFailed", repoSlug))
            return
        }
        focusProject(opened)
        notifier(
            DiffyBundle.message("workspace.watchedProjects.checkout.title"),
            CheckoutNotice(content = DiffyBundle.message("browser.clone.alreadyCloned", repoSlug), type = NotificationType.INFORMATION)
        )
    }

    private fun notifyWarning(content: String) {
        notifier(
            DiffyBundle.message("workspace.watchedProjects.checkout.title"),
            CheckoutNotice(content = content, type = NotificationType.WARNING)
        )
    }

    private fun notifyFailure(content: String, failedTitle: Boolean = false) {
        val titleKey = if (failedTitle) "workspace.watchedProjects.checkout.failed.title" else "workspace.watchedProjects.checkout.title"
        notifier(DiffyBundle.message(titleKey), CheckoutNotice(content = content, type = NotificationType.ERROR))
    }

    companion object {
        private val LOG = logger<BrowserCloneRunner>()
        private const val NOTIFICATION_GROUP_ID = "Diffy"

        /** The collaborators the IDE uses. */
        fun createDefault(checkout: WorkspaceRepositoryCheckout): BrowserCloneRunner {
            return BrowserCloneRunner(
                checkout = checkout,
                configuration = { DiffyConfigurationService.getInstance() },
                projectOpener = { repoSlug, path -> LocalRepositoryProjectOpener.openOrFocus(repoSlug = repoSlug, checkoutPath = path)?.project },
                notifier = { title, notice -> showNotification(title = title, notice = notice) },
                publisher = { repoSlug -> publish(repoSlug = repoSlug) },
                targetProject = { activeProject() },
                focusProject = { project -> PullRequestWorktreeOpener.getInstance().focusProject(project) }
            )
        }

        private fun publish(repoSlug: String) {
            ApplicationManager.getApplication().messageBus
                .syncPublisher(DiffyWatchedProjectsListener.TOPIC)
                .projectCheckedOut(repoSlug = repoSlug)
        }

        /** The project of the active frame, else the first open one; null on the Welcome screen. */
        private fun activeProject(): Project? {
            val openProjects = ProjectManager.getInstance().openProjects.filter { project -> !project.isDisposed }
            val windowManager = WindowManager.getInstance()
            return openProjects.firstOrNull { project -> windowManager.getFrame(project)?.isActive == true }
                ?: openProjects.firstOrNull()
        }

        private fun showNotification(title: String, notice: CheckoutNotice) {
            ApplicationManager.getApplication().invokeLater {
                NotificationGroupManager.getInstance()
                    .getNotificationGroup(NOTIFICATION_GROUP_ID)
                    .createNotification(title, notice.content, notice.type)
                    .notify(activeProject())
            }
        }
    }
}