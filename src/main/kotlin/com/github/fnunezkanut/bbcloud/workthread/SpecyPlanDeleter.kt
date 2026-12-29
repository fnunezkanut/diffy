package com.github.fnunezkanut.bbcloud.workthread

import com.github.fnunezkanut.bbcloud.git.DesktopFolderTrash
import com.github.fnunezkanut.bbcloud.git.FolderTrash
import com.intellij.openapi.application.EDT
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VfsUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path

/**
 * Moves a plan file of `.agents/plans/` to the operating system Trash for the trash icon of "Continue existing
 * sessions". There is no permanent delete: when the Trash is not available nothing is deleted. Only a regular file
 * directly in the project's plans folder is moved, never through a symbolic link. Its editors are closed first, and the
 * folder is refreshed afterwards, because the file leaves outside the VFS.
 */
class SpecyPlanDeleter(private val trash: FolderTrash, private val closeEditors: suspend (Path) -> Unit, private val refreshFolder: suspend (Path) -> Unit) {
    /** Moves the file of [entry] in [projectRoot] to the Trash. Call it off the EDT. */
    suspend fun moveToTrash(projectRoot: Path, entry: SpecyPlanEntry): SpecyPlanDeleteResult {
        val folder = WorkThreadPlanFile.plansFolder(projectRoot = projectRoot).toAbsolutePath().normalize()
        val path = entry.path.toAbsolutePath().normalize()
        if (path.parent != folder) {
            return SpecyPlanDeleteResult.Refused
        }
        if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
            return SpecyPlanDeleteResult.Missing
        }
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
            return SpecyPlanDeleteResult.Refused
        }
        if (!trash.canMoveToTrash(path)) {
            return SpecyPlanDeleteResult.TrashUnavailable
        }
        closeEditors(path)
        try {
            trash.moveToTrash(path)
        } catch (exception: IOException) {
            return SpecyPlanDeleteResult.Failed(exception = exception)
        } finally {
            refreshFolder(folder)
        }
        LOG.info("Moved a plan file to the Trash")
        return SpecyPlanDeleteResult.Trashed
    }

    companion object {
        private val LOG = logger<SpecyPlanDeleter>()

        fun production(project: Project): SpecyPlanDeleter {
            return SpecyPlanDeleter(
                trash = DesktopFolderTrash,
                closeEditors = { path -> closeEditors(project = project, path = path) },
                refreshFolder = { folder -> refresh(folder = folder) }
            )
        }

        private suspend fun closeEditors(project: Project, path: Path) {
            val file = withContext(Dispatchers.IO) { LocalFileSystem.getInstance().findFileByNioFile(path) } ?: return
            withContext(Dispatchers.EDT) {
                if (!project.isDisposed) {
                    FileEditorManager.getInstance(project).closeFile(file)
                }
            }
        }

        private suspend fun refresh(folder: Path) {
            withContext(Dispatchers.IO) {
                LocalFileSystem.getInstance().refreshAndFindFileByNioFile(folder)?.let { file -> VfsUtil.markDirtyAndRefresh(true, true, false, file) }
            }
        }
    }
}