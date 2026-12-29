package com.github.fnunezkanut.bbcloud.ui.specy

import com.github.fnunezkanut.bbcloud.workthread.DiffyWorkThreadPlanRunService
import com.github.fnunezkanut.bbcloud.workthread.SpecyPlanBuildBanner
import com.github.fnunezkanut.bbcloud.workthread.SpecyPlanBuildMetadata
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.FileEditor
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.ui.EditorNotificationProvider
import java.io.IOException
import java.nio.file.InvalidPathException
import java.nio.file.Path
import java.util.WeakHashMap
import java.util.function.Function
import javax.swing.JComponent

/**
 * Shows the build stripe of a plan file in `.agents/plans/`: yellow while a build recorded in the file is running in
 * this project, red once it is complete. Files that hold no build lines get no stripe.
 *
 * The platform collects the notifications again when Diffy calls `EditorNotifications.updateNotifications`, which the
 * run service does after it writes a build's start or end.
 */
class SpecyPlanBuildEditorNotificationProvider :
    EditorNotificationProvider,
    DumbAware {
    private val bars = WeakHashMap<FileEditor, SpecyPlanBuildBarPanel>()

    override fun collectNotificationData(project: Project, file: VirtualFile): Function<in FileEditor, out JComponent?>? {
        if (!file.isInLocalFileSystem) {
            LOG.debug("Plan build stripe skipped: the file is not in the local file system")
            return null
        }
        val basePath = project.basePath
        if (basePath == null) {
            LOG.debug("Plan build stripe skipped: the project has no base path")
            return null
        }
        if (file.length > MAX_PLAN_BYTES) {
            LOG.debug("Plan build stripe skipped: the plan file is too large")
            return null
        }
        val planFile = try {
            file.toNioPath()
        } catch (exception: InvalidPathException) {
            LOG.debug("Plan build stripe skipped: the file path is invalid", exception)
            return null
        } catch (exception: UnsupportedOperationException) {
            LOG.debug("Plan build stripe skipped: the file has no path", exception)
            return null
        }
        if (!SpecyPlanBuildMetadata.isPlanFileOf(projectRoot = Path.of(basePath), file = planFile)) {
            return null
        }
        val content = try {
            FileDocumentManager.getInstance().getCachedDocument(file)?.text ?: VfsUtilCore.loadText(file)
        } catch (exception: IOException) {
            LOG.debug("Plan build stripe skipped: the plan file could not be read", exception)
            return null
        }
        val banner = SpecyPlanBuildMetadata.bannerOf(
            state = SpecyPlanBuildMetadata.stateOf(content = content),
            isBuildRunning = DiffyWorkThreadPlanRunService.getInstance(project = project).isBuildRunning(planFile = planFile)
        )
        if (banner is SpecyPlanBuildBanner.None) {
            return null
        }
        return Function<FileEditor, JComponent?> { fileEditor ->
            barFor(project = project, fileEditor = fileEditor, planFile = planFile).also { bar -> bar.show(banner) }
        }
    }

    private fun barFor(project: Project, fileEditor: FileEditor, planFile: Path): SpecyPlanBuildBarPanel {
        val existing = bars[fileEditor]
        if (existing != null) {
            return existing
        }
        val bar = SpecyPlanBuildBarPanel.create(project = project, planFile = planFile)
        bars[fileEditor] = bar
        if (!Disposer.tryRegister(fileEditor, bar)) {
            bar.dispose()
        }
        return bar
    }

    companion object {
        private val LOG = logger<SpecyPlanBuildEditorNotificationProvider>()
        private const val MAX_PLAN_BYTES = 1_048_576L
    }
}