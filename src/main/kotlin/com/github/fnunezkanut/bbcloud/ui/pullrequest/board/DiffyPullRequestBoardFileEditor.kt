package com.github.fnunezkanut.bbcloud.ui.pullrequest.board

import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.awt.ComposePanel
import com.github.fnunezkanut.bbcloud.config.DiffyConfigurationService
import com.github.fnunezkanut.bbcloud.ui.DiffyToolWindowPanel
import com.intellij.diff.util.FileEditorBase
import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.util.ui.JBUI
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.jewel.bridge.compose
import java.awt.BorderLayout
import java.awt.Dimension
import javax.swing.JComponent
import javax.swing.JPanel

/** The editor behind the single `kanban.pr` tab of one project. */
class DiffyPullRequestBoardFileEditor(private val project: Project, private val file: DiffyPullRequestBoardVirtualFile) : FileEditorBase() {
    private val configurationService = DiffyConfigurationService.getInstance()
    private val source = project.service<DiffyToolWindowPanel>().pullRequestBoardSource()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val viewModel = PullRequestBoardViewModel(
        actions = source.actions,
        initialFilter = configurationService.pullRequestBoardFilter(),
        onFilterChanged = { filter ->
            configurationService.savePullRequestBoardFilter(filter = filter)
        },
        organizationUrl = { configurationService.organizationUrlOrNull() },
        coroutineScope = scope
    )
    private var composePanel: ComposePanel? = null

    // The ComposePanel must never be asked to size against unbounded height, or the lazy columns inside blow up. The
    // empty preferred and minimum sizes force BorderLayout to give it the available area instead.
    private val composeComponent: JComponent = compose(config = { composePanel = this }) {
        PullRequestBoardScreen(viewModel = viewModel, source = source)
    }

    private val composeHost = object : JPanel(BorderLayout()) {
        override fun getPreferredSize(): Dimension {
            return JBUI.emptySize()
        }

        override fun getMinimumSize(): Dimension {
            return JBUI.emptySize()
        }
    }.apply {
        isOpaque = false
        add(composeComponent, BorderLayout.CENTER)
    }

    init {
        LOG.debug("Creating the PR Kanban editor for project ${project.name}")
        scope.launch {
            snapshotFlow {
                source.listingState.value to source.isNotConfigured.value
            }.collect { (listing, isNotConfigured) ->
                withContext(Dispatchers.EDT) {
                    viewModel.onListingChanged(
                        listing = listing,
                        isNotConfigured = isNotConfigured
                    )
                }
            }
        }
        source.ensureLoaded()
    }

    override fun getComponent(): JComponent {
        return composeHost
    }

    override fun getPreferredFocusedComponent(): JComponent {
        return composeComponent
    }

    override fun getName(): String {
        return file.name
    }

    override fun getFile(): VirtualFile {
        return file
    }

    override fun isValid(): Boolean {
        return file.isValid
    }

    override fun selectNotify() {
        LOG.debug("PR Kanban tab selected")
        source.ensureLoaded()
    }

    @OptIn(ExperimentalComposeUiApi::class)
    override fun dispose() {
        LOG.debug("Disposing the PR Kanban editor for project ${project.name}")
        scope.cancel()
        composePanel?.dispose()
        super.dispose()
    }

    companion object {
        private val LOG = logger<DiffyPullRequestBoardFileEditor>()
    }
}