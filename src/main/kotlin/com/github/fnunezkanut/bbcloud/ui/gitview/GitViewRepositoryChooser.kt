package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.bitbucket.BitbucketRepositoryRemoteUrl
import java.nio.file.Path

/** One git remote of a repository: its name and every fetch or push URL git4idea reports for it. */
data class GitViewRemote(val name: String, val urls: List<String>)

/** A git repository of the project that could back Visual Git. */
data class GitViewRepositoryCandidate(val root: Path, val remotes: List<GitViewRemote>)

/**
 * Orders the git repositories of a project for Visual Git. Every repository qualifies; one without a Bitbucket Cloud
 * remote simply has no Bitbucket coordinates. The default order is: the repository at the project root, then
 * repositories with a Bitbucket remote, then the closest to the root (shortest path), then the path text so the order
 * is stable. The first entry is the default repository.
 */
object GitViewRepositoryChooser {
    private const val ORIGIN = "origin"

    fun order(projectBasePath: Path?, candidates: List<GitViewRepositoryCandidate>): List<GitViewRepository> {
        val normalizedBase = projectBasePath?.toAbsolutePath()?.normalize()
        return candidates
            .map { candidate -> toGitViewRepository(candidate = candidate) }
            .distinctBy { repository -> repository.root }
            .sortedWith(
                compareBy<GitViewRepository> { repository -> if (repository.root == normalizedBase) 0 else 1 }
                    .thenBy { repository -> if (repository.hasBitbucketRemote) 0 else 1 }
                    .thenBy { repository -> repository.root.nameCount }
                    .thenBy { repository -> repository.root.toString() }
            )
    }

    fun choose(projectBasePath: Path?, candidates: List<GitViewRepositoryCandidate>): GitViewRepository? {
        return order(projectBasePath = projectBasePath, candidates = candidates).firstOrNull()
    }

    private fun toGitViewRepository(candidate: GitViewRepositoryCandidate): GitViewRepository {
        val root = candidate.root.toAbsolutePath().normalize()
        val orderedRemotes = candidate.remotes.sortedBy { remote -> if (remote.name == ORIGIN) 0 else 1 }
        for (remote in orderedRemotes) {
            for (url in remote.urls) {
                val parsed = BitbucketRepositoryRemoteUrl.parse(url) ?: continue
                return GitViewRepository(
                    root = root,
                    workspace = parsed.workspace,
                    repoSlug = parsed.repoSlug,
                    remoteName = remote.name
                )
            }
        }
        return GitViewRepository(root = root)
    }
}