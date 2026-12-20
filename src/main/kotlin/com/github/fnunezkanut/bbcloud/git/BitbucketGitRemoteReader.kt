package com.github.fnunezkanut.bbcloud.git

import com.intellij.openapi.diagnostic.logger
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

/**
 * Reads the Git remote URL of a checkout root by reading its Git config directly on `Dispatchers.IO`,
 * avoiding any IntelliJ `Project` or `Git4Idea` dependency so it is unit-testable with a temp filesystem.
 *
 * A normal clone keeps the config in `.git/config`. A linked work tree has a `.git` file that points at its gitdir
 * under the clone's `.git/worktrees`; that gitdir holds no `config`, so the reader follows its `commondir` file to
 * the clone's common directory and reads the `config` there. A gitdir without `commondir` (a submodule's
 * `.git/modules/<name>`) is read as is. Relative `gitdir:` pointers resolve against the checkout root and relative
 * `commondir` paths resolve against the gitdir. Remotes are then read in file order, preferring `origin` and falling
 * back to the first remote found.
 */
object BitbucketGitRemoteReader {
    private val LOG = logger<BitbucketGitRemoteReader>()

    /**
     * Returns the remote URL of `[remoteName]` (default `origin`) from the git config at [checkoutRoot],
     * or null when no such remote exists or `.git` cannot be resolved.
     */
    fun readRemoteUrl(checkoutRoot: Path, remoteName: String = "origin"): String? {
        val gitConfigPath = resolveGitConfig(checkoutRoot) ?: return null
        if (!Files.isRegularFile(gitConfigPath)) {
            LOG.debug("No git config found at $gitConfigPath")
            return null
        }
        return readRemoteUrlFromFile(gitConfigPath, remoteName)
    }

    private fun resolveGitConfig(checkoutRoot: Path): Path? {
        val dotGit = checkoutRoot.resolve(".git")
        return when {
            Files.isDirectory(dotGit) -> {
                dotGit.resolve("config")
            }
            Files.isRegularFile(dotGit) -> {
                val gitDir = gitDirFromGitfile(checkoutRoot = checkoutRoot, gitfile = dotGit) ?: return null
                configDirOf(gitDir = gitDir).resolve("config")
            }
            else -> {
                LOG.debug("No .git entry found at $dotGit")
                null
            }
        }
    }

    /**
     * Returns the gitdir a `.git` file points at. The pointer is resolved against [checkoutRoot] because Git writes
     * it relative in submodules and in work trees created with `git worktree add --relative-paths`.
     */
    private fun gitDirFromGitfile(checkoutRoot: Path, gitfile: Path): Path? {
        return try {
            val pointer = parseGitDirPointer(content = Files.readString(gitfile)) ?: return null
            checkoutRoot.resolve(pointer).normalize()
        } catch (e: IOException) {
            LOG.debug("Cannot read gitfile at $gitfile", e)
            null
        }
    }

    /**
     * Returns the directory that holds the shared `config` of [gitDir]. A linked work tree's gitdir has a `commondir`
     * file naming the clone's common directory (usually `../..`); a submodule gitdir has its own `config` and no
     * `commondir`.
     */
    private fun configDirOf(gitDir: Path): Path {
        val commonDirFile = gitDir.resolve("commondir")
        if (!Files.isRegularFile(commonDirFile)) {
            return gitDir
        }
        return try {
            val commonDir = Files.readString(commonDirFile).trim()
            if (commonDir.isEmpty()) {
                gitDir
            } else {
                gitDir.resolve(commonDir).normalize()
            }
        } catch (e: IOException) {
            LOG.debug("Cannot read commondir at $commonDirFile", e)
            gitDir
        }
    }

    private fun readRemoteUrlFromFile(configPath: Path, remoteName: String): String? {
        val sections = parseIniSections(configPath)
        val targetSection = sections[remoteName]
        if (targetSection != null) {
            val url = targetSection["url"]
            if (!url.isNullOrEmpty()) {
                return url
            }
            val pushUrl = targetSection["pushurl"]
            if (!pushUrl.isNullOrEmpty()) {
                return pushUrl
            }
        }

        for ((name, section) in sections) {
            if (name == remoteName) continue
            val url = section["url"]
            if (!url.isNullOrEmpty()) {
                return url
            }
        }
        return null
    }

    private fun parseIniSections(configPath: Path): Map<String, Map<String, String>> {
        val result = LinkedHashMap<String, LinkedHashMap<String, String>>()
        var currentSection: String? = null
        try {
            Files.readAllLines(configPath).forEach { line ->
                val trimmed = line.trim()
                if (trimmed.isEmpty() || trimmed.startsWith("#") || trimmed.startsWith(";")) {
                    return@forEach
                }
                if (trimmed.startsWith("[") && trimmed.endsWith("]")) {
                    val sectionHeader = trimmed.removeSurrounding("[", "]")
                    val sectionName = parseSectionName(sectionHeader)
                    if (sectionName != null) {
                        currentSection = sectionName
                        result.getOrPut(sectionName) { LinkedHashMap() }
                    }
                    return@forEach
                }
                if (currentSection != null && "=" in trimmed) {
                    val eqIndex = trimmed.indexOf('=')
                    val key = trimmed.substring(0, eqIndex).trim()
                    val value = trimmed.substring(eqIndex + 1).trim()
                    if (key.isNotEmpty()) {
                        result[currentSection]!![key] = value
                    }
                }
            }
        } catch (e: IOException) {
            LOG.debug("Cannot read git config at $configPath", e)
        }
        return result
    }

    private fun parseSectionName(header: String): String? {
        if (header.startsWith("remote \"")) {
            val end = header.lastIndexOf("\"")
            if (end > "remote \"".length) {
                return header.substring("remote \"".length, end)
            }
        }
        return null
    }
}