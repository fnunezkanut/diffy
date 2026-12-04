package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.bitbucket.BitbucketRepositoryRemoteUrl
import java.nio.file.Path

/** One git remote of a repository: its name and every fetch or push URL git4idea reports for it. */
data class GitViewRemote(val name: String, val urls: List<String>)

/** A git repository of the project that could back the Bitbucket git view. */
data class GitViewRepositoryCandidate(val root: Path, val remotes: List<GitViewRemote>)

/** The repository the Bitbucket git view shows: its root and the Bitbucket repository its remote points at. */
data class BitbucketGitViewRepository(val root: Path, val workspace: String, val repoSlug: String, val remoteName: String)

/**
 * Picks the git repository of a project that the Bitbucket git view opens. Only repositories with a Bitbucket Cloud
 * remote qualify. The repository at the project root wins; otherwise the one closest to the root (shortest path),
 * with the path text as the tie-breaker so the choice is stable.
 */
object BitbucketGitViewRepositoryChooser {
    private const val ORIGIN = "origin"

    fun choose(projectBasePath: Path?, candidates: List<GitViewRepositoryCandidate>): BitbucketGitViewRepository? {
        val qualified = candidates.mapNotNull { candidate -> toBitbucketRepository(candidate = candidate) }
        if (qualified.isEmpty()) {
            return null
        }
        val normalizedBase = projectBasePath?.toAbsolutePath()?.normalize()
        val atRoot = qualified.firstOrNull { repository -> repository.root == normalizedBase }
        if (atRoot != null) {
            return atRoot
        }
        return qualified.minWith(
            compareBy<BitbucketGitViewRepository> { repository -> repository.root.nameCount }
                .thenBy { repository -> repository.root.toString() }
        )
    }

    private fun toBitbucketRepository(candidate: GitViewRepositoryCandidate): BitbucketGitViewRepository? {
        val orderedRemotes = candidate.remotes.sortedBy { remote -> if (remote.name == ORIGIN) 0 else 1 }
        for (remote in orderedRemotes) {
            for (url in remote.urls) {
                val parsed = BitbucketRepositoryRemoteUrl.parse(url) ?: continue
                return BitbucketGitViewRepository(
                    root = candidate.root.toAbsolutePath().normalize(),
                    workspace = parsed.workspace,
                    repoSlug = parsed.repoSlug,
                    remoteName = remote.name
                )
            }
        }
        return null
    }
}