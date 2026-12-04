package com.github.fnunezkanut.bbcloud.ui.gitview

import com.intellij.openapi.Disposable
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.vcs.ProjectLevelVcsManager
import com.intellij.openapi.vcs.VcsListener
import git4idea.repo.GitRepository
import git4idea.repo.GitRepositoryChangeListener
import git4idea.repo.GitRepositoryManager
import java.nio.file.Path

/**
 * Remembers which git repository of the project has a Bitbucket Cloud remote, so the toolbar action can decide its
 * visibility on every update without touching the disk. The value is computed from the in-memory git4idea state and
 * recomputed when a repository or the VCS mappings change.
 */
@Service(Service.Level.PROJECT)
class BitbucketGitViewRepositoryLocator(private val project: Project) : Disposable {
    @Volatile
    private var cached: BitbucketGitViewRepository? = null

    @Volatile
    private var computed = false

    init {
        val connection = project.messageBus.connect(this)
        connection.subscribe(
            GitRepository.GIT_REPO_CHANGE,
            GitRepositoryChangeListener { recompute(reason = "repository changed") }
        )
        connection.subscribe(
            ProjectLevelVcsManager.VCS_CONFIGURATION_CHANGED,
            VcsListener { recompute(reason = "VCS configuration changed") }
        )
    }

    /** The Bitbucket repository of the project, or null when it has none (or git4idea has not loaded it yet). */
    fun current(): BitbucketGitViewRepository? {
        if (!computed) {
            recompute(reason = "first use")
        }
        return cached
    }

    private fun recompute(reason: String) {
        if (project.isDisposed) {
            return
        }
        val candidates = GitRepositoryManager.getInstance(project).repositories.map { repository ->
            GitViewRepositoryCandidate(
                root = repository.root.toNioPath(),
                remotes = repository.remotes.map { remote -> GitViewRemote(name = remote.name, urls = remote.urls) }
            )
        }
        val result = BitbucketGitViewRepositoryChooser.choose(
            projectBasePath = project.basePath?.let { path -> Path.of(path) },
            candidates = candidates
        )
        val previous = cached
        cached = result
        computed = true
        if (previous != result) {
            LOG.debug("Bitbucket git view repository changed ($reason): present=${result != null}, slug=${result?.repoSlug}")
        }
    }

    override fun dispose() {
        cached = null
    }

    companion object {
        private val LOG = logger<BitbucketGitViewRepositoryLocator>()

        fun getInstance(project: Project): BitbucketGitViewRepositoryLocator {
            return project.service()
        }
    }
}