package com.github.fnunezkanut.bbcloud.ui.workthread

import com.github.fnunezkanut.bbcloud.ui.specy.SpecyToolWindowFactory
import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.application.ReadConstraint
import com.intellij.openapi.application.asContextElement
import com.intellij.openapi.application.constrainedReadAction
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.FileEditorOpenRequest
import com.intellij.openapi.fileEditor.TextEditorWithPreview
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.psi.PsiDocumentManager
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
     * Opening an editor commits documents, which is allowed only in a write-safe context. Plain `Dispatchers.EDT` runs
     * with `ModalityState.any()` when the calling coroutine has no modality, so the non-modal state is set explicitly.
     */
    private val EDITOR_CONTEXT = Dispatchers.EDT + ModalityState.nonModal().asContextElement()

    /**
     * Opens or selects [planFile] in the Markdown preview. A plan that is open in another layout (source, or source and
     * preview) is closed and opened again in the preview; `TextEditorWithPreview.setLayout` is not used because it also
     * changes the default layout of every Markdown file. Opening in the preview always takes focus; when [focus] is
     * false and Specy was the active tool window, Specy gets the focus back. The plan editor opens asynchronously and
     * can take the focus again shortly after; Specy then gets it back too ([installPlanEditorFocusGuard]), unless the
     * user clicks or types first. A plan already in the preview is only selected. [onSpecyRefocused] is called after
     * Specy was activated again because [focus] is false.
     */
    suspend fun openPlan(project: Project, planFile: Path, focus: Boolean, onSpecyRefocused: () -> Unit = {}) {
        val file = findFile(path = planFile)
        if (file == null) {
            LOG.debug("The work thread plan file is not on disk")
            return
        }
        awaitDocumentsCommitted(project = project)
        withContext(EDITOR_CONTEXT) {
            if (project.isDisposed) {
                return@withContext
            }
            commitIfStale(project = project, file = file)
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
                val specy = toolWindowManager.getToolWindow(SpecyToolWindowFactory.TOOL_WINDOW_ID)
                if (specy != null) {
                    specy.activate({ onSpecyRefocused() }, true)
                    installPlanEditorFocusGuard(project = project, planFile = file) {
                        specy.activate({ onSpecyRefocused() }, true)
                    }
                }
            }
        }
    }

    /** Opens [path], absolute or relative to [projectRoot], in an editor tab with focus; does nothing when it is missing. */
    suspend fun openProjectFile(project: Project, projectRoot: Path, path: String) {
        val target = resolve(projectRoot = projectRoot, path = path) ?: return
        val file = findFile(path = target) ?: return
        awaitDocumentsCommitted(project = project)
        withContext(EDITOR_CONTEXT) {
            if (!project.isDisposed) {
                commitIfStale(project = project, file = file)
                FileEditorManager.getInstance(project).requestOpenFile(file, FileEditorOpenRequest.withFocus(requestFocus = true))
            }
        }
    }

    /**
     * Waits until the platform has committed (parsed) every changed document in a background read action. kiro-cli
     * writes the plan and other files outside the IDE, so the refresh in [findFile] reloads their open documents
     * without committing them. Opening an editor then restores its folding state from the editor history, and the
     * platform commits the document on the EDT and logs "File should be parsed when changing editor state".
     */
    private suspend fun awaitDocumentsCommitted(project: Project) {
        if (project.isDisposed) {
            return
        }
        constrainedReadAction(ReadConstraint.withDocumentsCommitted(project)) {}
    }

    /**
     * Commits [file]'s document on the EDT when it changed again after [awaitDocumentsCommitted], so the editor
     * never restores its state on an unparsed file. Usually there is nothing to commit.
     */
    private fun commitIfStale(project: Project, file: VirtualFile) {
        val document = FileDocumentManager.getInstance().getCachedDocument(file) ?: return
        val psiDocumentManager = PsiDocumentManager.getInstance(project)
        if (!psiDocumentManager.isCommitted(document)) {
            LOG.debug("Committing a work thread file document before opening its editor")
            psiDocumentManager.commitDocument(document)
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