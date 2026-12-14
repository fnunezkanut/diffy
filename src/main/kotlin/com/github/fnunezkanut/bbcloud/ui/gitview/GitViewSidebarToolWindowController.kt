package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.FileEditorManagerEvent
import com.intellij.openapi.fileEditor.FileEditorManagerListener
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectCloseListener
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.openapi.wm.ToolWindowType
import com.intellij.openapi.wm.ex.ToolWindowManagerListener
import com.intellij.ui.components.JBLabel
import com.intellij.util.concurrency.annotations.RequiresEdt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.awt.BorderLayout
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.SwingConstants

/**
 * Shows the Visual Git sidebar in the `Diffy - Visual Git` tool window. The sidebar component always lives in
 * [contentHost]; the controller shows and hides the tool window as the `visual.git` editor is selected and restores
 * the docked or sliding tool windows that were open on the same side. The tool window stays available whenever the
 * project has a git repository.
 */
@Service(Service.Level.PROJECT)
class GitViewSidebarToolWindowController(private val project: Project) : Disposable {
    val contentHost: JPanel = JPanel(BorderLayout())

    private val availabilityScope = CoroutineScope(SupervisorJob() + Dispatchers.EDT)
    private var swappedEditor: DiffyGitViewFileEditor? = null
    private var remembered: List<String> = emptyList()
    private var ending = false
    private var lastKnownWindows: List<ToolWindowSnapshot> = emptyList()
    private var pendingUserShowSnapshots: List<ToolWindowSnapshot>? = null
    private var startupComplete = false

    init {
        val connection = project.messageBus.connect(this)
        connection.subscribe(
            FileEditorManagerListener.FILE_EDITOR_MANAGER,
            object : FileEditorManagerListener {
                override fun selectionChanged(event: FileEditorManagerEvent) {
                    val editor = event.newEditor
                    if (editor is DiffyGitViewFileEditor) {
                        startSwap(editor = editor)
                    } else {
                        endSwap()
                    }
                }

                override fun fileClosed(source: FileEditorManager, file: VirtualFile) {
                    if (file is DiffyGitViewVirtualFile) {
                        endSwap()
                    }
                }
            }
        )
        connection.subscribe(
            ToolWindowManagerListener.TOPIC,
            object : ToolWindowManagerListener {
                override fun stateChanged(toolWindowManager: ToolWindowManager, changeType: ToolWindowManagerListener.ToolWindowManagerEventType) {
                    if (ending) {
                        return
                    }
                    if (swappedEditor == null) {
                        lastKnownWindows = toolWindowSnapshots(manager = toolWindowManager)
                        return
                    }
                    // The 3-argument overload is @Internal in 2026.3. The 2-argument overload receives the same
                    // state changes; checking isVisible is enough to distinguish a user hide from layout changes.
                    val sidebar = toolWindowManager.getToolWindow(GitViewSidebarToolWindowFactory.TOOL_WINDOW_ID)
                    if (sidebar?.isVisible == true) {
                        return
                    }
                    LOG.info("User hid the Visual Git sidebar tool window; ending the swap")
                    endSwap(restore = false, synchronous = false, hideSidebar = false)
                }

                override fun toolWindowShown(toolWindow: ToolWindow) {
                    if (toolWindow.id != GitViewSidebarToolWindowFactory.TOOL_WINDOW_ID || ending || !startupComplete || swappedEditor != null) {
                        return
                    }
                    // toolWindowShown fires after the platform hid the previous window on this side, so use the
                    // snapshot captured before the show instead of a fresh one.
                    LOG.info("User opened the Visual Git sidebar tool window")
                    pendingUserShowSnapshots = lastKnownWindows
                    val selected = FileEditorManager.getInstance(project).selectedEditor
                    if (selected is DiffyGitViewFileEditor) {
                        startSwap(editor = selected)
                    } else {
                        DiffyGitViewEditorOpener.getInstance(project).open()
                    }
                }
            }
        )
        ApplicationManager.getApplication().messageBus.connect(this).subscribe(
            ProjectCloseListener.TOPIC,
            object : ProjectCloseListener {
                override fun projectClosing(project: Project) {
                    if (project === this@GitViewSidebarToolWindowController.project) {
                        endSwap(restore = true, synchronous = true)
                    }
                }
            }
        )
        startAvailabilityTracking()
    }

    private fun startAvailabilityTracking() {
        val locator = GitViewRepositoryLocator.getInstance(project)
        locator.current()
        availabilityScope.launch {
            locator.repositories.collect { repositories ->
                updateAvailability(available = repositories.hasRepositories)
            }
        }
    }

    @RequiresEdt
    fun updateAvailability(available: Boolean) {
        if (project.isDisposed) {
            return
        }
        val manager = ToolWindowManager.getInstance(project)
        val toolWindow = manager.getToolWindow(GitViewSidebarToolWindowFactory.TOOL_WINDOW_ID) ?: return
        if (!available && swappedEditor != null) {
            endSwap(restore = true, synchronous = false)
        }
        if (toolWindow.isAvailable != available) {
            toolWindow.setAvailable(available)
        }
    }

    private fun setContent(component: JComponent) {
        contentHost.removeAll()
        contentHost.add(component, BorderLayout.CENTER)
        contentHost.revalidate()
        contentHost.repaint()
    }

    @RequiresEdt
    fun replaceSidebar(component: JComponent) {
        setContent(component = component)
        LOG.debug("Visual Git sidebar tool window content replaced")
    }

    @RequiresEdt
    fun showEmpty(message: String) {
        setContent(component = JBLabel(message, SwingConstants.CENTER))
    }

    @RequiresEdt
    fun clearSidebar() {
        contentHost.removeAll()
        contentHost.revalidate()
        contentHost.repaint()
    }

    @RequiresEdt
    fun startSwap(editor: DiffyGitViewFileEditor) {
        if (project.isDisposed) {
            return
        }
        val manager = ToolWindowManager.getInstance(project)
        val toolWindow = manager.getToolWindow(GitViewSidebarToolWindowFactory.TOOL_WINDOW_ID)
        if (toolWindow == null) {
            LOG.info("Visual Git sidebar tool window is not registered; cannot show the sidebar")
            return
        }
        if (swappedEditor === editor && toolWindow.isVisible) {
            return
        }
        if (swappedEditor != null && swappedEditor !== editor) {
            endSwap()
        }
        val snapshots = pendingUserShowSnapshots ?: toolWindowSnapshots(manager = manager)
        pendingUserShowSnapshots = null
        remembered = GitViewSidebarSwap.idsToRemember(
            sidebarId = GitViewSidebarToolWindowFactory.TOOL_WINDOW_ID,
            sidebarAnchor = toolWindow.anchor.toString(),
            sidebarSplit = toolWindow.isSplitMode,
            windows = snapshots
        )
        val properties = PropertiesComponent.getInstance(project)
        if (remembered.isEmpty()) {
            properties.unsetValue(REMEMBERED_KEY)
        } else {
            properties.setValue(REMEMBERED_KEY, GitViewSidebarSwap.encode(remembered))
        }
        val sidebar = editor.sidebarComponent()
        if (sidebar != null) {
            setContent(component = sidebar)
        } else {
            setContent(component = JBLabel(DiffyBundle.message("gitView.repository.none"), SwingConstants.CENTER))
        }
        ending = true
        try {
            if (!toolWindow.isAvailable) {
                toolWindow.setAvailable(true)
            }
        } finally {
            ending = false
        }
        swappedEditor = editor
        toolWindow.show(null)
        // The swap happens even when nothing was open on this side; endSwap then hides the panel and restores nothing.
        LOG.debug("Visual Git sidebar swap started: remembered=$remembered")
    }

    @RequiresEdt
    fun endSwap() {
        if (swappedEditor == null) {
            return
        }
        endSwap(restore = true, synchronous = false)
    }

    private fun endSwap(restore: Boolean, synchronous: Boolean, hideSidebar: Boolean = true) {
        swappedEditor ?: return
        swappedEditor = null
        finishEndSwap(restore = restore, synchronous = synchronous, hideSidebar = hideSidebar)
    }

    private fun finishEndSwap(restore: Boolean, synchronous: Boolean, hideSidebar: Boolean) {
        val manager = if (project.isDisposed) null else ToolWindowManager.getInstance(project)
        val rememberedToRestore = remembered
        remembered = emptyList()
        pendingUserShowSnapshots = null
        if (!project.isDisposed) {
            PropertiesComponent.getInstance(project).unsetValue(REMEMBERED_KEY)
        }
        if (hideSidebar) {
            ending = true
            try {
                if (manager != null) {
                    val toolWindow = manager.getToolWindow(GitViewSidebarToolWindowFactory.TOOL_WINDOW_ID)
                    toolWindow?.hide(null)
                }
            } finally {
                ending = false
            }
        }
        if (restore && manager != null) {
            restoreRemembered(manager = manager, remembered = rememberedToRestore, synchronous = synchronous)
        }
        LOG.debug("Visual Git sidebar swap ended: restore=$restore, remembered=$rememberedToRestore")
    }

    @RequiresEdt
    fun releaseEditor(editor: DiffyGitViewFileEditor) {
        if (swappedEditor === editor) {
            swappedEditor = null
            finishEndSwap(restore = true, synchronous = false, hideSidebar = true)
        }
        clearSidebar()
    }

    private fun restoreRemembered(manager: ToolWindowManager, remembered: List<String>, synchronous: Boolean) {
        if (remembered.isEmpty()) {
            return
        }
        val restore = Runnable {
            if (project.isDisposed) {
                return@Runnable
            }
            val snapshots = toolWindowSnapshots(manager = manager)
            val ids = GitViewSidebarSwap.idsToRestore(remembered = remembered, windows = snapshots)
            for (id in ids) {
                try {
                    manager.getToolWindow(id)?.show(null)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    LOG.warn("Could not restore tool window $id after the Visual Git sidebar swap", e)
                }
            }
        }
        if (synchronous) {
            restore.run()
        } else {
            manager.invokeLater(restore)
        }
    }

    @RequiresEdt
    fun restoreAfterStartup() {
        val properties = PropertiesComponent.getInstance(project)
        val pending = GitViewSidebarSwap.decode(value = properties.getValue(REMEMBERED_KEY))
        if (pending.isNotEmpty()) {
            LOG.info("Restoring the tool windows that Visual Git hid before the IDE closed: count=${pending.size}")
        }
        val manager = ToolWindowManager.getInstance(project)
        ending = true
        try {
            val sidebar = manager.getToolWindow(GitViewSidebarToolWindowFactory.TOOL_WINDOW_ID)
            if (sidebar != null && sidebar.isVisible) {
                sidebar.hide(null)
            }
        } finally {
            ending = false
        }
        clearSidebar()
        pendingUserShowSnapshots = null
        restoreRemembered(manager = manager, remembered = pending, synchronous = true)
        properties.unsetValue(REMEMBERED_KEY)
        updateAvailability(available = GitViewRepositoryLocator.getInstance(project).hasRepositories())
        manager.invokeLater {
            if (project.isDisposed) {
                return@invokeLater
            }
            val sidebar = manager.getToolWindow(GitViewSidebarToolWindowFactory.TOOL_WINDOW_ID)
            if (swappedEditor == null && sidebar != null && sidebar.isVisible) {
                ending = true
                try {
                    sidebar.hide(null)
                } finally {
                    ending = false
                }
            }
            lastKnownWindows = toolWindowSnapshots(manager = manager)
            startupComplete = true
        }
    }

    private fun toolWindowSnapshots(manager: ToolWindowManager): List<ToolWindowSnapshot> {
        return manager.toolWindowIds.mapNotNull { id ->
            val toolWindow = manager.getToolWindow(id) ?: return@mapNotNull null
            ToolWindowSnapshot(
                id = id,
                anchor = toolWindow.anchor.toString(),
                split = toolWindow.isSplitMode,
                visible = toolWindow.isVisible,
                docked = toolWindow.type == ToolWindowType.DOCKED || toolWindow.type == ToolWindowType.SLIDING
            )
        }
    }

    override fun dispose() {
        availabilityScope.cancel()
        clearSidebar()
    }

    companion object {
        private val LOG = logger<GitViewSidebarToolWindowController>()
        private const val REMEMBERED_KEY = "Diffy.GitView.SidebarSwap.Remembered"

        fun getInstance(project: Project): GitViewSidebarToolWindowController {
            return project.service()
        }
    }
}