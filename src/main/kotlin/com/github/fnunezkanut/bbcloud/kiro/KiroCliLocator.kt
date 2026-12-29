package com.github.fnunezkanut.bbcloud.kiro

import com.intellij.execution.configurations.PathEnvironmentVariableUtil
import com.intellij.openapi.diagnostic.logger
import com.intellij.util.EnvironmentUtil
import java.nio.file.Files
import java.nio.file.Path

/**
 * Finds the `kiro-cli` executable.
 *
 * The candidates are every absolute folder of `PATH` followed by the usual install folders (`~/.local/bin`,
 * `/opt/homebrew/bin` and `/usr/local/bin`). The platform helpers `PathEnvironmentVariableUtil.findInPath` (deprecated
 * for removal) and `findFirst` (experimental) are not used, because the Plugin Verifier reports them.
 */
internal object KiroCliLocator {
    const val EXECUTABLE_NAME = "kiro-cli"

    private val LOG = logger<KiroCliLocator>()

    private val UNIX_INSTALL_FOLDERS = listOf("/opt/homebrew/bin", "/usr/local/bin")

    /**
     * Lists the candidate executable paths in lookup order, normalized and without duplicates. [windowsExtensions] is
     * the lower-case `PATHEXT` list on Windows and empty elsewhere; when it is not empty each folder also yields
     * `kiro-cli<extension>` and the Unix install folders are skipped.
     */
    fun candidates(pathValue: String?, userHome: Path, windowsExtensions: List<String>): List<Path> {
        val pathFolders = if (pathValue == null) {
            emptyList()
        } else {
            PathEnvironmentVariableUtil.getPathDirs(pathValue)
                .mapNotNull { folder -> absoluteFolderOrNull(folder = folder) }
        }
        val installFolders = buildList {
            add(userHome.resolve(".local").resolve("bin"))
            if (windowsExtensions.isEmpty()) {
                UNIX_INSTALL_FOLDERS.forEach { folder -> add(Path.of(folder)) }
            }
        }
        val fileNames = listOf(EXECUTABLE_NAME) + windowsExtensions.map { extension -> EXECUTABLE_NAME + extension }
        return (pathFolders + installFolders)
            .flatMap { folder -> fileNames.map { fileName -> folder.resolve(fileName).toAbsolutePath().normalize() } }
            .distinct()
    }

    /** Returns the first of [candidates] that [isExecutableFile] accepts, or null. */
    fun detect(candidates: List<Path>, isExecutableFile: (Path) -> Boolean): Path? {
        return candidates.firstOrNull { candidate -> isExecutableFile(candidate) }
    }

    /**
     * Detects the installed `kiro-cli`. Must be called off the EDT: on macOS `EnvironmentUtil` may wait until the
     * shell environment of the IDE is loaded.
     */
    fun detectInstalled(): Path? {
        val candidates = candidates(
            pathValue = EnvironmentUtil.getValue("PATH"),
            userHome = Path.of(System.getProperty("user.home")),
            windowsExtensions = PathEnvironmentVariableUtil.getWindowsExecutableFileExtensions()
        )
        val found = detect(
            candidates = candidates,
            isExecutableFile = { path -> Files.isRegularFile(path) && Files.isExecutable(path) }
        )
        if (found == null) {
            LOG.info("kiro-cli was not found in ${candidates.size} candidate locations")
        } else {
            LOG.debug("kiro-cli found at $found")
        }
        return found
    }

    private fun absoluteFolderOrNull(folder: String): Path? {
        val path = try {
            Path.of(folder)
        } catch (_: Exception) {
            return null
        }
        return if (path.isAbsolute) path else null
    }
}