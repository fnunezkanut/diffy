package com.github.fnunezkanut.bbcloud.project

import com.github.fnunezkanut.bbcloud.config.DiffyConfigurationService
import com.github.fnunezkanut.bbcloud.git.parseGitDirPointer
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import java.io.IOException
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.LinkOption
import java.nio.file.Path

/**
 * Decides the [DiffyProjectKind] of a project root. [classify] is the pure rule; [read] checks the disk, so call it off
 * the EDT.
 */
object DiffyProjectKindClassifier {
    private val LOG = logger<DiffyProjectKindClassifier>()

    private const val DOT_GIT = ".git"

    // Git keeps the private folder of each linked work tree under `<git dir>/worktrees/<name>`.
    private const val WORKTREES_FOLDER = "worktrees"

    // A `.git` file is a one-line `gitdir:` pointer; anything larger is not one.
    private const val MAX_GIT_FILE_BYTES = 4_096L

    /**
     * The kind of the project at [projectBasePath]. [isLinkedWorktree] tells whether its `.git` is a linked work tree
     * pointer (see [isLinkedWorktreeGitFile]); [workTreeDirectory] is the configured work tree root, null when no
     * projects directory is set. A null [projectBasePath] (the default project) is [DiffyProjectKind.Normal].
     */
    fun classify(projectBasePath: Path?, workTreeDirectory: Path?, isLinkedWorktree: Boolean): DiffyProjectKind {
        if (projectBasePath == null || !isLinkedWorktree) {
            return DiffyProjectKind.Normal
        }
        val root = workTreeDirectory?.toAbsolutePath()?.normalize() ?: return DiffyProjectKind.Other
        val path = projectBasePath.toAbsolutePath().normalize()
        val folderName = path.fileName?.toString()
        if (path.parent == root && folderName != null) {
            val repoSlug = PullRequestWorktreeLayout.repoSlugFromWorktreeFolderName(folderName = folderName)
            val prNumber = PullRequestWorktreeLayout.prNumberFromWorktreeFolderName(folderName = folderName)
            if (repoSlug != null && prNumber != null) {
                return DiffyProjectKind.PullRequestWorktree(repoSlug = repoSlug, prNumber = prNumber)
            }
        }
        if (BranchWorktreeLayout.isBranchWorktreeFolder(path = path, workTreeDirectory = root)) {
            return DiffyProjectKind.BranchWorktree
        }
        return DiffyProjectKind.Other
    }

    /**
     * True when [content], the text of a `.git` file, points at a linked work tree's folder (`gitdir: .../worktrees/<name>`).
     * A submodule's `.git` file points into `.git/modules/<name>` and is not a linked work tree.
     */
    fun isLinkedWorktreeGitFile(content: String): Boolean {
        val pointer = parseGitDirPointer(content = content) ?: return false
        return try {
            Path.of(pointer).normalize().parent?.fileName?.toString() == WORKTREES_FOLDER
        } catch (_: InvalidPathException) {
            false
        }
    }

    /** The kind of [project], with the work tree root from [DiffyConfigurationService]. Reads the disk; call it off the EDT. */
    fun read(project: Project): DiffyProjectKind {
        return read(projectBasePath = project.basePath, workTreeDirectory = DiffyConfigurationService.getInstance().workTreeDirectoryOrNull())
    }

    /** The kind of the project at [projectBasePath]. Reads its `.git` file; call it off the EDT. Never throws. */
    fun read(projectBasePath: String?, workTreeDirectory: String?): DiffyProjectKind {
        val basePath = pathOrNull(text = projectBasePath) ?: return DiffyProjectKind.Normal
        return classify(
            projectBasePath = basePath,
            workTreeDirectory = pathOrNull(text = workTreeDirectory),
            isLinkedWorktree = hasLinkedWorktreeGitFile(projectRoot = basePath)
        )
    }

    /** True when [projectRoot] holds a `.git` file pointing at a linked work tree. Reads the disk; never throws. */
    fun hasLinkedWorktreeGitFile(projectRoot: Path): Boolean {
        val gitFile = projectRoot.resolve(DOT_GIT)
        return try {
            Files.isRegularFile(gitFile, LinkOption.NOFOLLOW_LINKS) &&
                Files.size(gitFile) <= MAX_GIT_FILE_BYTES &&
                isLinkedWorktreeGitFile(content = Files.readString(gitFile))
        } catch (exception: IOException) {
            LOG.debug("Could not read the .git file of a project", exception)
            false
        }
    }

    private fun pathOrNull(text: String?): Path? {
        if (text.isNullOrBlank()) {
            return null
        }
        return try {
            Path.of(text)
        } catch (_: InvalidPathException) {
            null
        }
    }
}