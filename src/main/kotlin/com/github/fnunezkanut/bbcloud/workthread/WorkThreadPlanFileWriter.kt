package com.github.fnunezkanut.bbcloud.workthread

import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.WriteIntentReadAction
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VfsUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption

/** Writes the whole text of a work thread's plan file, creating its folders. */
fun interface WorkThreadPlanFileWriter {
    suspend fun write(path: Path, content: String)
}

/**
 * The production [WorkThreadPlanFileWriter]. When the file is loaded as a document (for example open in an editor,
 * possibly with unsaved edits), it replaces the document text and saves it, so the IDE shows no "file changed on disk"
 * conflict; otherwise it writes the file and refreshes the VFS.
 */
internal class PlatformWorkThreadPlanFileWriter(private val project: Project) : WorkThreadPlanFileWriter {
    override suspend fun write(path: Path, content: String) {
        val virtualFile = withContext(Dispatchers.IO) {
            Files.createDirectories(path.parent)
            LocalFileSystem.getInstance().refreshAndFindFileByNioFile(path)
        }
        val document = virtualFile?.let { file -> FileDocumentManager.getInstance().getCachedDocument(file) }
        if (document != null) {
            withContext(Dispatchers.EDT) {
                WriteCommandAction.runWriteCommandAction(
                    project,
                    DiffyBundle.message("workThread.plan.write.command"),
                    null,
                    Runnable { document.setText(content) }
                )
                WriteIntentReadAction.run { FileDocumentManager.getInstance().saveDocument(document) }
            }
            return
        }
        withContext(Dispatchers.IO) {
            Files.writeString(
                path,
                content,
                Charsets.UTF_8,
                StandardOpenOption.CREATE,
                StandardOpenOption.TRUNCATE_EXISTING,
                StandardOpenOption.WRITE
            )
            val written = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(path)
            if (written != null) {
                VfsUtil.markDirtyAndRefresh(false, false, false, written)
            }
        }
    }
}