package com.github.fnunezkanut.bbcloud.workthread

import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path

/** What reverting one file of a Specy build does. */
sealed interface BuildRevertAction {
    /** Delete the file the build added. */
    data object Delete : BuildRevertAction

    /** Write the file's content from before the build, and set the executable bit when [executable]. */
    data class Write(val executable: Boolean) : BuildRevertAction

    /** Leave the file alone, for a short [reason]. */
    data class Refuse(val reason: String) : BuildRevertAction
}

/**
 * Decides how to revert [file] at [target] in the repository at [repositoryRoot]; [mode] is the file's git mode before
 * the build, null when it did not exist. Paths outside the repository, folders, symlinks and submodules are refused.
 */
internal fun revertActionFor(file: BuildChangedFile, mode: String?, target: Path, repositoryRoot: Path): BuildRevertAction {
    val root = repositoryRoot.toAbsolutePath().normalize()
    val normalized = target.toAbsolutePath().normalize()
    if (!normalized.startsWith(root) || normalized == root) {
        return BuildRevertAction.Refuse(reason = "Path outside the repository")
    }
    if (file.status == BuildFileStatus.Added) {
        return if (Files.isDirectory(normalized, LinkOption.NOFOLLOW_LINKS)) {
            BuildRevertAction.Refuse(reason = "Folder")
        } else {
            BuildRevertAction.Delete
        }
    }
    return when (mode) {
        null -> BuildRevertAction.Refuse(reason = "Missing before the build")
        MODE_SYMLINK, MODE_SUBMODULE -> BuildRevertAction.Refuse(reason = "Symlink or submodule")
        else -> BuildRevertAction.Write(executable = mode == MODE_EXECUTABLE)
    }
}

private const val MODE_EXECUTABLE = "100755"
private const val MODE_SYMLINK = "120000"
private const val MODE_SUBMODULE = "160000"