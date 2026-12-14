package com.github.fnunezkanut.bbcloud.git

import java.awt.Desktop
import java.awt.GraphicsEnvironment
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

/** Moves a file or folder to the operating system Trash. A seam so tests never touch the real Trash. */
interface FolderTrash {
    /** True when the OS supports the Trash and [path] is on the same volume as the user home. */
    fun canMoveToTrash(path: Path): Boolean

    /** Throws [IOException] when the move fails. */
    @Throws(IOException::class)
    fun moveToTrash(path: Path)
}

/** The production [FolderTrash], backed by [Desktop.Action.MOVE_TO_TRASH]. */
internal object DesktopFolderTrash : FolderTrash {
    override fun canMoveToTrash(path: Path): Boolean {
        return runCatching {
            !GraphicsEnvironment.isHeadless() &&
                Desktop.isDesktopSupported() &&
                Desktop.getDesktop().isSupported(Desktop.Action.MOVE_TO_TRASH) &&
                Files.getFileStore(path) == Files.getFileStore(Path.of(System.getProperty("user.home")))
        }.getOrDefault(defaultValue = false)
    }

    override fun moveToTrash(path: Path) {
        val moved = try {
            Desktop.getDesktop().moveToTrash(path.toFile())
        } catch (exception: Exception) {
            throw IOException("Could not move ${path.fileName} to the Trash", exception)
        }
        if (!moved) {
            throw IOException("Could not move ${path.fileName} to the Trash")
        }
    }
}