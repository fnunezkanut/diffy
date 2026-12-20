package com.github.fnunezkanut.bbcloud.ui.gitview

import com.intellij.openapi.diagnostic.logger
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path

/**
 * Finds the git repositories at a project folder and in its immediate child folders, such as the projects of a
 * Multi-Project Workspace. The IDE detects a git root only at or above a content root, so clones in plain subfolders
 * stay unknown to git4idea until they get a directory mapping.
 *
 * Hidden (dot) folders and symbolic links are skipped, and so are linked work trees (their `.git` file points into
 * `<repository>/.git/worktrees/`), because the Visual Git sidebar lists them under their main repository. Submodules
 * and repositories with a separate git dir are included. The scan runs blocking file IO; call it off the EDT.
 */
object GitViewNestedRepositoryScanner {
    private val LOG = logger<GitViewNestedRepositoryScanner>()
    private const val DOT_GIT = ".git"
    private const val GITDIR_PREFIX = "gitdir:"
    private const val WORKTREES_SEGMENT = "/worktrees/"

    /** The repository roots at [basePath] and one level below it, absolute and normalized, sorted by folder name ignoring case. */
    fun scan(basePath: Path): List<Path> {
        val base = basePath.toAbsolutePath().normalize()
        if (!Files.isDirectory(base, LinkOption.NOFOLLOW_LINKS)) {
            return emptyList()
        }
        val children = listChildFolders(base = base)
        val roots = (listOf(base) + children).filter { candidate -> isRepositoryRoot(folder = candidate) }
        LOG.debug("Visual Git scanned for nested repositories: candidates=${children.size + 1}, repositories=${roots.size}")
        return roots
            .map { root -> root.toAbsolutePath().normalize() }
            .distinct()
            .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { root -> root.fileName?.toString() ?: root.toString() })
    }

    /** True when [folder] holds a `.git` folder, or a `.git` file that points at a git dir other than a linked work tree. */
    fun isRepositoryRoot(folder: Path): Boolean {
        val dotGit = folder.resolve(DOT_GIT)
        if (Files.isDirectory(dotGit, LinkOption.NOFOLLOW_LINKS)) {
            return true
        }
        if (!Files.isRegularFile(dotGit, LinkOption.NOFOLLOW_LINKS)) {
            return false
        }
        val firstLine = try {
            Files.newBufferedReader(dotGit).use { reader -> reader.readLine() }
        } catch (exception: IOException) {
            LOG.debug("Could not read a .git file while scanning for nested repositories", exception)
            null
        } ?: return false
        if (!firstLine.startsWith(GITDIR_PREFIX)) {
            return false
        }
        val pointer = firstLine.removePrefix(GITDIR_PREFIX).trim().replace(oldChar = '\\', newChar = '/')
        return !pointer.contains(WORKTREES_SEGMENT)
    }

    private fun listChildFolders(base: Path): List<Path> {
        return try {
            Files.list(base).use { stream ->
                stream.toList().filter { child -> isScannableFolder(child = child) }
            }
        } catch (exception: IOException) {
            LOG.debug("Could not list the project folder while scanning for nested repositories", exception)
            emptyList()
        } catch (exception: SecurityException) {
            LOG.debug("Not allowed to list the project folder while scanning for nested repositories", exception)
            emptyList()
        }
    }

    private fun isScannableFolder(child: Path): Boolean {
        val name = child.fileName?.toString() ?: return false
        if (name.startsWith(".")) {
            return false
        }
        if (Files.isSymbolicLink(child)) {
            return false
        }
        return Files.isDirectory(child, LinkOption.NOFOLLOW_LINKS)
    }
}