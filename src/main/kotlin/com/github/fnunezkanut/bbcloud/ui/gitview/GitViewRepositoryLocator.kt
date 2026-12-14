package com.github.fnunezkanut.bbcloud.ui.gitview

import com.intellij.dvcs.repo.VcsRepositoryManager
import com.intellij.dvcs.repo.VcsRepositoryMappingListener
import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.Disposable
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import git4idea.repo.GitRepository
import git4idea.repo.GitRepositoryChangeListener
import git4idea.repo.GitRepositoryManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.nio.file.InvalidPathException
import java.nio.file.Path

/**
 * Knows which git repositories the project has (from the IDE VCS mappings) and which one Visual Git shows, so the
 * Git menu action and the Visual Git tool window can decide their availability on every update without touching the
 * disk. The state is computed from the
 * in-memory git4idea state and recomputed when a repository changes or when the platform has rebuilt its repository
 * list. That list is rebuilt on a background thread after a VCS mapping change, so the locator listens to
 * [VcsRepositoryManager.VCS_REPOSITORY_MAPPING_UPDATED] (sent after the rebuild) and not to the mapping change itself,
 * which arrives before the rebuild and would cache a stale, often empty, list. The selected repository is
 * remembered per IDE project, so it survives reopening the tab and restarting the IDE.
 */
@Service(Service.Level.PROJECT)
class GitViewRepositoryLocator(private val project: Project) : Disposable {
    private val state = MutableStateFlow(GitViewRepositories(all = emptyList(), selected = null))

    @Volatile
    private var computed = false

    @Volatile
    private var rememberedRoot: Path? = null

    /** The repositories in default order and the selected one. Empty until the first [current] call or git event. */
    val repositories: StateFlow<GitViewRepositories> = state

    init {
        val connection = project.messageBus.connect(this)
        connection.subscribe(
            GitRepository.GIT_REPO_CHANGE,
            GitRepositoryChangeListener { recompute(reason = "repository changed") }
        )
        connection.subscribe(
            VcsRepositoryManager.VCS_REPOSITORY_MAPPING_UPDATED,
            VcsRepositoryMappingListener { recompute(reason = "repository mapping updated") }
        )
    }

    /** The repository Visual Git shows, or null when the project has no git repository (or git4idea has not loaded it yet). */
    fun current(): GitViewRepository? {
        if (!computed) {
            recompute(reason = "first use")
        }
        return state.value.selected
    }

    /** True when the project has at least one git repository. */
    fun hasRepositories(): Boolean {
        if (!computed) {
            recompute(reason = "availability check")
        }
        return state.value.hasRepositories
    }

    /** Makes the repository at [root] the one Visual Git shows and remembers the choice for this project. */
    @Synchronized
    fun select(root: Path) {
        val current = state.value
        val index = current.all.indexOfFirst { repository -> repository.root == root }
        if (index < 0) {
            LOG.info("Visual Git repository selection ignored: the repository is not in the project")
            return
        }
        val chosen = current.all[index]
        LOG.info("User selected a repository in Visual Git: bitbucket=${chosen.hasBitbucketRemote}, index=${index + 1} of ${current.all.size}")
        rememberedRoot = chosen.root
        PropertiesComponent.getInstance(project).setValue(SELECTED_ROOT_KEY, chosen.root.toString())
        state.value = current.copy(selected = chosen)
    }

    @Synchronized
    private fun recompute(reason: String) {
        if (project.isDisposed) {
            return
        }
        if (!computed) {
            rememberedRoot = readRememberedRoot()
        }
        val candidates = GitRepositoryManager.getInstance(project).repositories.map { repository ->
            GitViewRepositoryCandidate(
                root = repository.root.toNioPath(),
                remotes = repository.remotes.map { remote -> GitViewRemote(name = remote.name, urls = remote.urls) }
            )
        }
        val ordered = GitViewRepositoryChooser.order(
            projectBasePath = project.basePath?.let { path -> Path.of(path) },
            candidates = candidates
        )
        val next = GitViewRepositories(
            all = ordered,
            selected = GitViewRepositorySelection.resolve(ordered = ordered, rememberedRoot = rememberedRoot)
        )
        computed = true
        if (state.value != next) {
            LOG.debug("Visual Git repositories changed ($reason): count=${next.all.size}, selectedPresent=${next.selected != null}")
            state.value = next
        }
    }

    private fun readRememberedRoot(): Path? {
        val stored = PropertiesComponent.getInstance(project).getValue(SELECTED_ROOT_KEY) ?: return null
        return try {
            Path.of(stored).toAbsolutePath().normalize()
        } catch (exception: InvalidPathException) {
            LOG.debug("Ignoring an invalid remembered Visual Git repository", exception)
            null
        }
    }

    override fun dispose() {
        computed = false
    }

    companion object {
        private val LOG = logger<GitViewRepositoryLocator>()
        private const val SELECTED_ROOT_KEY = "diffy.visualGit.selectedRoot"

        fun getInstance(project: Project): GitViewRepositoryLocator {
            return project.service()
        }
    }
}