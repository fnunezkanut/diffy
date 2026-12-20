package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.intellij.dvcs.repo.VcsRepositoryManager
import com.intellij.dvcs.repo.VcsRepositoryMappingListener
import com.intellij.ide.util.PropertiesComponent
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.Disposable
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.vcs.ProjectLevelVcsManager
import com.intellij.openapi.vcs.VcsDirectoryMapping
import com.intellij.openapi.vcs.changes.VcsDirtyScopeManager
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.vcsUtil.VcsUtil
import git4idea.GitVcs
import git4idea.repo.GitRepository
import git4idea.repo.GitRepositoryChangeListener
import git4idea.repo.GitRepositoryManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch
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
 *
 * The IDE detects a git root only at or above a content root, so the clones in the subfolders of a Multi-Project
 * Workspace stay unknown to git4idea. After the VCS start-up, and again on [requestScan], the locator scans the project
 * folder and its immediate child folders on [Dispatchers.IO] ([GitViewNestedRepositoryScanner]) and adds a `Git`
 * directory mapping for each repository the IDE does not track, the way IntelliJ's Git init does. git4idea then lists
 * them, and the repository dropdown shows them. A root it added is remembered per project and never added again, so
 * removing its mapping in the settings sticks; roots mapped to `<None>` are left alone ([GitViewRepositoryRegistration]).
 */
@Service(Service.Level.PROJECT)
class GitViewRepositoryLocator(private val project: Project, private val coroutineScope: CoroutineScope) : Disposable {
    private val state = MutableStateFlow(GitViewRepositories(all = emptyList(), selected = null))
    private val scanRequests = MutableSharedFlow<String>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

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
        coroutineScope.launch(Dispatchers.IO) {
            ProjectLevelVcsManager.getInstance(project).awaitInitialization()
            scanAndAddRepositories(reason = "startup")
            scanRequests.conflate().collect { reason -> scanAndAddRepositories(reason = reason) }
        }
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

    /**
     * Asks for a background scan of the project folder and its immediate child folders for git repositories the IDE
     * does not track yet. Requests are coalesced; a request made before the VCS start-up has finished is covered by the
     * start-up scan.
     */
    fun requestScan(reason: String) {
        scanRequests.tryEmit(reason)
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

    private fun scanAndAddRepositories(reason: String) {
        if (project.isDisposed) {
            return
        }
        val basePath = project.basePath ?: return
        try {
            val discovered = GitViewNestedRepositoryScanner.scan(basePath = Path.of(basePath))
            val vcsManager = ProjectLevelVcsManager.getInstance(project)
            val mappings = vcsManager.getDirectoryMappings()
            val properties = PropertiesComponent.getInstance(project)
            val previouslyAdded = properties.getList(ADDED_ROOTS_KEY).orEmpty()
            val roots = GitViewRepositoryRegistration.rootsToAdd(
                basePath = Path.of(basePath),
                discovered = discovered,
                mappedRoots = mappedRoots(vcsManager = vcsManager),
                noneMappedRoots = noneMappedRoots(mappings = mappings),
                previouslyAdded = previouslyAdded.mapNotNull { stored -> parsePath(stored = stored) }.toSet(),
                projectMappedToNone = mappings.any { mapping -> mapping.isDefaultMapping && mapping.isNoneMapping }
            )
            LOG.debug("Visual Git repository scan ($reason): found=${discovered.size}, toAdd=${roots.size}")
            if (roots.isEmpty()) {
                return
            }
            val folders = roots.mapNotNull { root -> LocalFileSystem.getInstance().refreshAndFindFileByNioFile(root) }
            if (folders.isEmpty() || project.isDisposed) {
                LOG.debug("Visual Git found no folder to add after the VFS refresh")
                return
            }
            addMappings(vcsManager = vcsManager, folders = folders)
            properties.setList(ADDED_ROOTS_KEY, previouslyAdded + folders.map { folder -> folder.toNioPath().toString() })
            notifyAdded(count = folders.size)
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            LOG.warn("Visual Git could not add the git repositories of the project folder to version control", exception)
        }
    }

    /** Adds one `Git` directory mapping per folder in a single update, like IntelliJ's Git init does for a new repository. */
    private fun addMappings(vcsManager: ProjectLevelVcsManager, folders: List<VirtualFile>) {
        val updated = folders.fold(vcsManager.getDirectoryMappings()) { mappings, folder ->
            VcsUtil.addMapping(mappings, folder.path, GitVcs.NAME)
        }
        vcsManager.setDirectoryMappings(updated)
        val dirtyScopeManager = VcsDirtyScopeManager.getInstance(project)
        folders.forEach { folder -> dirtyScopeManager.rootDirty(folder) }
        LOG.info("Visual Git added git repositories of the project folder to version control: count=${folders.size}")
    }

    private fun mappedRoots(vcsManager: ProjectLevelVcsManager): Set<Path> {
        val vcsRoots = vcsManager.getAllVcsRoots()
            .map { root -> root.path }
            .filter { folder -> folder.isInLocalFileSystem }
            .map { folder -> folder.toNioPath() }
        val gitRoots = GitRepositoryManager.getInstance(project).repositories.map { repository -> repository.root.toNioPath() }
        return (vcsRoots + gitRoots).toSet()
    }

    private fun noneMappedRoots(mappings: List<VcsDirectoryMapping>): Set<Path> {
        return mappings
            .filter { mapping -> !mapping.isDefaultMapping && mapping.isNoneMapping }
            .mapNotNull { mapping -> parsePath(stored = mapping.directory) }
            .toSet()
    }

    private fun notifyAdded(count: Int) {
        NotificationGroupManager.getInstance()
            .getNotificationGroup(NOTIFICATION_GROUP_ID)
            .createNotification(title = "", content = DiffyBundle.message("gitView.repository.added", count), type = NotificationType.INFORMATION)
            .notify(project)
    }

    private fun readRememberedRoot(): Path? {
        val stored = PropertiesComponent.getInstance(project).getValue(SELECTED_ROOT_KEY) ?: return null
        return parsePath(stored = stored)
    }

    private fun parsePath(stored: String): Path? {
        return try {
            Path.of(stored).toAbsolutePath().normalize()
        } catch (exception: InvalidPathException) {
            LOG.debug("Ignoring an invalid stored Visual Git repository path", exception)
            null
        }
    }

    override fun dispose() {
        computed = false
    }

    companion object {
        private val LOG = logger<GitViewRepositoryLocator>()
        private const val SELECTED_ROOT_KEY = "diffy.visualGit.selectedRoot"
        private const val ADDED_ROOTS_KEY = "diffy.visualGit.addedRoots"
        private const val NOTIFICATION_GROUP_ID = "Diffy"

        fun getInstance(project: Project): GitViewRepositoryLocator {
            return project.service()
        }
    }
}