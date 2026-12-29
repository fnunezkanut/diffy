package com.github.fnunezkanut.bbcloud.ui.workthread

import com.github.fnunezkanut.bbcloud.ui.specy.SpecyToolWindowFactory
import com.intellij.openapi.application.EDT
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.FileEditorOpenRequest
import com.intellij.openapi.fileEditor.TextEditorWithPreview
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.wm.ToolWindowManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.file.InvalidPathException
import java.nio.file.Path

/**
 * Opens a work thread's files in the center editor area: the plan `.agents/plans/<name>.plan.md`, always in the
 * Markdown preview, and the files a kiro-cli tool call touched.
 */
internal object WorkThreadPlanFileOpener {
    private val LOG = logger<WorkThreadPlanFileOpener>()

    /**
     * Opens or selects [planFile] in the Markdown preview. A plan that is open in another layout (source, or source and
     * preview) is closed and opened again in the preview; `TextEditorWithPreview.setLayout` is not used because it also
     * changes the default layout of every Markdown file. Opening in the preview always takes focus; when [focus] is
     * false and Specy was the active tool window, Specy gets the focus back. A plan already in the preview is only
     * selected. [onSpecyRefocused] is called after Specy was activated again because [focus] is false.
     */
    suspend fun openPlan(project: Project, planFile: Path, focus: Boolean, onSpecyRefocused: () -> Unit = {}) {
        val file = findFile(path = planFile)
        if (file == null) {
            LOG.debug("The work thread plan file is not on disk")
            return
        }
        withContext(Dispatchers.EDT) {
            if (project.isDisposed) {
                return@withContext
            }
            val fileManager = FileEditorManager.getInstance(project)
            if (fileManager.isFileOpen(file)) {
                val notInPreview = fileManager.getAllEditorList(file).any { editor ->
                    editor is TextEditorWithPreview && editor.getLayout() != TextEditorWithPreview.Layout.SHOW_PREVIEW
                }
                if (!notInPreview) {
                    fileManager.requestOpenFile(file, FileEditorOpenRequest.withFocus(requestFocus = focus))
                    return@withContext
                }
                LOG.debug("Reopening the work thread plan in the Markdown preview")
                fileManager.closeFile(file)
            }
            val toolWindowManager = ToolWindowManager.getInstance(project)
            val specyWasActive = toolWindowManager.activeToolWindowId == SpecyToolWindowFactory.TOOL_WINDOW_ID
            TextEditorWithPreview.openPreviewForFile(project, file)
            if (!focus && specyWasActive) {
                toolWindowManager.getToolWindow(SpecyToolWindowFactory.TOOL_WINDOW_ID)?.activate({ onSpecyRefocused() }, true)
            }
        }
    }

    /** Opens [path], absolute or relative to [projectRoot], in an editor tab with focus; does nothing when it is missing. */
    suspend fun openProjectFile(project: Project, projectRoot: Path, path: String) {
        val target = resolve(projectRoot = projectRoot, path = path) ?: return
        val file = findFile(path = target) ?: return
        withContext(Dispatchers.EDT) {
            if (!project.isDisposed) {
                FileEditorManager.getInstance(project).requestOpenFile(file, FileEditorOpenRequest.withFocus(requestFocus = true))
            }
        }
    }

    private suspend fun findFile(path: Path): VirtualFile? {
        return withContext(Dispatchers.IO) {
            LocalFileSystem.getInstance().refreshAndFindFileByNioFile(path)
        }
    }

    /** [path], absolute or relative to [projectRoot], normalized; null when it is not a valid path. */
    internal fun resolve(projectRoot: Path, path: String): Path? {
        return try {
            val candidate = Path.of(path)
            if (candidate.isAbsolute) candidate.normalize() else projectRoot.resolve(candidate).normalize()
        } catch (_: InvalidPathException) {
            null
        }
    }
}