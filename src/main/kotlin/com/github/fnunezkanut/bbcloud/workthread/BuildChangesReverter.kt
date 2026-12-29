package com.github.fnunezkanut.bbcloud.workthread

import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.intellij.history.LocalHistory
import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.WriteIntentReadAction
import com.intellij.openapi.application.edtWriteAction
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.vcs.changes.VcsDirtyScopeManager
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VirtualFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.nio.file.InvalidPathException
import java.nio.file.Path

/**
 * Puts the files a Specy build changed back to how they were before it: an added file is deleted, an edited file gets
 * its old content and a deleted file is recreated. Every write goes through the VFS after a Local History label, so
 * Local History keeps a copy of what the revert replaced.
 */
class BuildChangesReverter(private val project: Project, private val recorder: BuildChangesRecorder) {
    /** Reverts every file of [changes]; call it on `Dispatchers.IO`. A file that fails is reported and skipped. */
    suspend fun revert(changes: BuildChanges): BuildRevertResult {
        LocalHistory.getInstance().putSystemLabel(project, DiffyBundle.message("workThread.buildChanges.revert.label"))
        withContext(Dispatchers.EDT) {
            WriteIntentReadAction.run { FileDocumentManager.getInstance().saveAllDocuments() }
        }
        var reverted = 0
        val failures = LinkedHashMap<String, String>()
        changes.files.forEach { file ->
            val reason = revertFile(changes = changes, file = file)
            if (reason == null) {
                reverted++
            } else {
                failures[file.displayPath] = reason
            }
        }
        refresh(changes = changes)
        LOG.debug("Reverted $reverted build files; ${failures.size} failed")
        return BuildRevertResult(reverted = reverted, failures = failures)
    }

    /** The display paths of the files of [changes] that were edited after the build ended; blocking, call it on IO. */
    fun filesEditedSinceBuild(changes: BuildChanges): List<String> {
        return changes.baselines.flatMap { baseline ->
            val edited = recorder.changedSinceBuild(baseline = baseline)
            changes.files
                .filter { file -> file.repositoryRoot == baseline.repositoryRoot && file.path in edited }
                .map { file -> file.displayPath }
        }
    }

    /** Reverts one file; returns null on success, else the reason it was not reverted. */
    private suspend fun revertFile(changes: BuildChanges, file: BuildChangedFile): String? {
        val baseline = changes.baselineFor(repositoryRoot = file.repositoryRoot) ?: return "No snapshot"
        val target = try {
            file.repositoryRoot.resolve(file.path).normalize()
        } catch (_: InvalidPathException) {
            return "Invalid path"
        }
        val mode = if (file.status == BuildFileStatus.Added) null else recorder.readMode(baseline = baseline, path = file.path)
        return try {
            when (val action = revertActionFor(file = file, mode = mode, target = target, repositoryRoot = file.repositoryRoot)) {
                is BuildRevertAction.Refuse -> action.reason
                BuildRevertAction.Delete -> delete(target = target)
                is BuildRevertAction.Write -> write(baseline = baseline, file = file, target = target, executable = action.executable)
            }
        } catch (exception: IOException) {
            LOG.debug("Could not revert a build file: ${exception.javaClass.simpleName}")
            exception.message ?: "I/O error"
        }
    }

    private suspend fun delete(target: Path): String? {
        val file = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(target) ?: return null
        edtWriteAction { file.delete(this@BuildChangesReverter) }
        return null
    }

    private suspend fun write(baseline: BuildBaseline, file: BuildChangedFile, target: Path, executable: Boolean): String? {
        val bytes = recorder.readBefore(baseline = baseline, path = file.path) ?: return "Content before the build not found"
        val existing = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(target)
        if (existing != null && existing.isDirectory) {
            return "Folder"
        }
        val written = edtWriteAction {
            val virtualFile = existing ?: createFile(target = target)
            virtualFile.setBinaryContent(bytes)
            virtualFile
        }
        withContext(Dispatchers.EDT) {
            WriteIntentReadAction.run {
                val manager = FileDocumentManager.getInstance()
                manager.getCachedDocument(written)?.let { document -> manager.reloadFromDisk(document) }
            }
        }
        if (executable) {
            target.toFile().setExecutable(true)
        }
        return null
    }

    /** Creates the file at [target] and its missing parent folders; call it inside a write action. */
    private fun createFile(target: Path): VirtualFile {
        val parentPath = target.parent ?: throw IOException("No parent folder")
        val parent = VfsUtil.createDirectoryIfMissing(parentPath.toString()) ?: throw IOException("Could not create the parent folder")
        return parent.createChildData(this, target.fileName.toString())
    }

    private fun refresh(changes: BuildChanges) {
        val roots = changes.baselines.mapNotNull { baseline ->
            LocalFileSystem.getInstance().refreshAndFindFileByNioFile(baseline.repositoryRoot)
        }
        if (roots.isNotEmpty()) {
            VfsUtil.markDirtyAndRefresh(false, true, false, *roots.toTypedArray())
        }
        if (!project.isDisposed) {
            VcsDirtyScopeManager.getInstance(project).markEverythingDirty()
        }
    }

    private companion object {
        private val LOG = logger<BuildChangesReverter>()
    }
}