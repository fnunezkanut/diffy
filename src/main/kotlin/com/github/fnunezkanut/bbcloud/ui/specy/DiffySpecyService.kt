package com.github.fnunezkanut.bbcloud.ui.specy

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.awt.ComposePanel
import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.kiro.DiffyKiroCliStatusService
import com.github.fnunezkanut.bbcloud.kiro.KiroCliLoginStatus
import com.github.fnunezkanut.bbcloud.kiro.KiroCliMinimumVersion
import com.github.fnunezkanut.bbcloud.kiro.KiroCliStatus
import com.github.fnunezkanut.bbcloud.workthread.DiffyWorkThreadPlanRunService
import com.github.fnunezkanut.bbcloud.workthread.SpecyModeDecision
import com.github.fnunezkanut.bbcloud.workthread.SpecyPlanBuildMetadata
import com.github.fnunezkanut.bbcloud.workthread.SpecyPlanDeleteResult
import com.github.fnunezkanut.bbcloud.workthread.SpecyPlanDeleter
import com.github.fnunezkanut.bbcloud.workthread.SpecyPlanEntry
import com.github.fnunezkanut.bbcloud.workthread.SpecyPlanList
import com.github.fnunezkanut.bbcloud.workthread.SpecyPlanName
import com.github.fnunezkanut.bbcloud.workthread.SpecyPromptAttachmentStore
import com.github.fnunezkanut.bbcloud.workthread.WorkThreadEntryInputs
import com.github.fnunezkanut.bbcloud.workthread.WorkThreadPlanFile
import com.github.fnunezkanut.bbcloud.workthread.WorkThreadRecord
import com.github.fnunezkanut.bbcloud.workthread.WorkThreadRecordCodec
import com.github.fnunezkanut.bbcloud.workthread.WorkThreadRegistry
import com.intellij.notification.NotificationAction
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationActivationListener
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.wm.IdeFrame
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowAnchor
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.openapi.wm.ToolWindowType
import com.intellij.openapi.wm.ex.ToolWindowManagerListener
import com.intellij.util.ui.JBUI
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.jetbrains.jewel.bridge.compose
import java.awt.BorderLayout
import java.awt.Dimension
import java.nio.file.Path
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.SwingUtilities
import kotlin.time.Clock

/**
 * The Specy panel of one project window. The `Specy` tool window ("Specy: Plan -> Build with Kiro") is available in
 * every kind of project with a root (normal, pull request work tree, branch work tree or any other) while a working
 * `kiro-cli` is set up; it needs no Bitbucket sign-in. When kiro-cli is not logged in to Kiro the panel stays available
 * and the plan page shows a login banner instead of hiding Specy. The plan page ([SpecyWorkThreadSession]) is created the first time the panel is shown, and the
 * decision ([SpecyModeDecision]) is read again whenever the panel becomes visible. Specy never creates branches, work
 * trees, commits or pull requests. The first time the user opens Specy in a window, and whenever it is opened from a
 * button, the tool windows on the left are hidden to make room for the plan. The empty plan page lists the project's
 * plan files: [switchToPlan] continues one with its kiro-cli session, [deletePlan] moves one to the Trash and deletes its
 * sessions, and [startNewPlan] (the New Plan title action) goes back to an empty plan. [deletePlanFile] does the same
 * for the plan editor's red build stripe, also when no Specy page exists.
 */
@Service(Service.Level.PROJECT)
internal class DiffySpecyService(private val project: Project) : Disposable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mutableState = MutableStateFlow(SpecyUiState(hasProject = project.basePath != null))

    // A conflated channel keeps a request made before the collector subscribes; a SharedFlow without subscribers
    // drops it.
    private val refreshRequests = Channel<Unit>(capacity = Channel.CONFLATED)

    // A request made while no prompt is shown (the Stop button replaces it during a turn) is kept briefly for the prompt that appears next.
    private val pendingPromptFocus = PendingPromptFocus(maxAgeMillis = PENDING_PROMPT_FOCUS_MAX_AGE_MILLIS)
    private val promptFocusRequestFlow = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private var composePanel: ComposePanel? = null

    // Serializes switching, deleting and New Plan, so quick clicks do not race.
    private val planActionMutex = Mutex()

    @Volatile
    private var specyVisible = false

    @Volatile
    private var specyActive = false

    @Volatile
    private var activationPending = false

    // Set while Diffy changes the stripe availability, which can show a tool window that was visible when the IDE closed.
    @Volatile
    private var changingAvailability = false

    @Volatile
    private var collapsedLeftOnce = false

    val state: StateFlow<SpecyUiState> = mutableState.asStateFlow()

    /** Emits when the Specy prompt should take keyboard focus: Specy became the active tool window, or got focus back after opening the plan. */
    val promptFocusRequests: Flow<Unit> = flow {
        if (pendingPromptFocus.consume()) {
            emit(Unit)
        }
        emitAll(promptFocusRequestFlow.asSharedFlow())
    }

    /** Whether New Plan has something to clear: a plan or a transcript is shown and no turn is running. */
    val canStartNewPlan: Boolean
        get() {
            val planState = currentSession()?.viewModel?.state?.value ?: return false
            return !planState.isRunning && !planState.isNewPlan
        }

    /** The panel content: a fill-area host whose Compose content stays alive while the tool window is hidden. */
    val contentHost: JComponent by lazy { createContentHost() }

    init {
        startRefreshing()
        subscribeToTriggers()
        followKiroCli()
    }

    /** Opens the Specy tool window from a button or a balloon and makes room for the plan. Call it on the EDT. */
    fun activate(source: String) {
        LOG.info("Specy opened from $source")
        val toolWindow = toolWindow()
        if (mutableState.value.isAvailable && toolWindow != null) {
            collapseLeftToolWindows()
            toolWindow.activate(null)
            return
        }
        // kiro-cli is still being checked; the tool window opens once it is available.
        activationPending = true
    }

    /**
     * Shows [text] as a balloon with an "Open Specy" action, unless the user is looking at Specy: the panel is visible
     * and the window holding it (the project frame, or a floating Specy window) is active. Call it on the EDT. Returns
     * whether the balloon was shown.
     */
    fun notifyIfUnseen(text: String, type: NotificationType, source: String): Boolean {
        if (project.isDisposed || isSpecyInFocusedWindow()) {
            return false
        }
        NotificationGroupManager.getInstance()
            .getNotificationGroup(NOTIFICATION_GROUP_ID)
            .createNotification(text, type)
            .addAction(NotificationAction.createSimpleExpiring(DiffyBundle.message("workThread.implement.notification.open")) { activate(source = source) })
            .notify(project)
        return true
    }

    /**
     * Double-click on a row of "Continue existing sessions": the project's record now points at [entry], and a new plan
     * page replays the plan's kiro-cli session (found by its `<name>.plan` title). Ignored while a turn is running.
     */
    fun switchToPlan(entry: SpecyPlanEntry) {
        LOG.info("User double-clicked a plan under Continue existing sessions (Specy name: ${entry.planFileName == null})")
        scope.launch(Dispatchers.IO) {
            planActionMutex.withLock {
                val session = currentSession() ?: return@withLock
                val root = session.projectRootPath
                val runService = DiffyWorkThreadPlanRunService.getInstance(project = project)
                if (runService.isActive(worktreePath = root)) {
                    LOG.info("A Specy turn is running; the plan was not switched")
                    return@withLock
                }
                val current = session.currentRecord
                if (current != null && isPlanOf(record = current, entry = entry)) {
                    session.restoreWhenShown()
                    return@withLock
                }
                if (!runService.reset(worktreePath = root)) {
                    LOG.info("A Specy turn started; the plan was not switched")
                    return@withLock
                }
                val record = recordFor(entry = entry, root = root, previous = current)
                WorkThreadRegistry.getInstance().register(record = record)
                replaceSession(root = root, decision = SpecyModeDecision.WorkThread(record = record), previous = null)
            }
        }
    }

    /**
     * The trash icon of a row of "Continue existing sessions": moves [entry] to the Trash (never a permanent delete), then
     * deletes its kiro-cli sessions; when it was the current plan, the panel goes back to an empty plan.
     */
    fun deletePlan(entry: SpecyPlanEntry) {
        LOG.info("User clicked Delete on a plan under Continue existing sessions")
        deletePlanEntry(entry = entry, root = null)
    }

    /**
     * The red build stripe's Delete plan: moves the open plan [path] to the Trash and deletes its kiro-cli sessions.
     * Works without a Specy page, using the project's base path; when there is a page, its root is used.
     */
    fun deletePlanFile(path: Path, source: String) {
        LOG.info("User clicked Delete plan in the $source")
        val root = currentSession()?.projectRootPath ?: project.basePath?.let { base ->
            Path.of(base).toAbsolutePath().normalize()
        }
        if (root == null) {
            LOG.info("The project has no base path; the plan was not deleted")
            return
        }
        if (!SpecyPlanBuildMetadata.isPlanFileOf(projectRoot = root, file = path)) {
            LOG.warn("Refused to delete a plan file outside the project's plans folder")
            return
        }
        val fileName = path.fileName.toString()
        val identity = SpecyPlanName.identityOf(fileName = fileName)
        val entry = SpecyPlanEntry(
            path = path.toAbsolutePath().normalize(),
            fileName = fileName,
            recordName = identity.recordName,
            planFileName = identity.planFileName,
            time = Clock.System.now()
        )
        deletePlanEntry(entry = entry, root = root)
    }

    /** Serializes the trash action; [root] is a fallback for a plan file deleted without a Specy page. */
    private fun deletePlanEntry(entry: SpecyPlanEntry, root: Path?) {
        scope.launch(Dispatchers.IO) {
            planActionMutex.withLock {
                val session = currentSession()
                val projectRoot = session?.projectRootPath ?: root
                if (projectRoot == null) {
                    LOG.info("There is no Specy plan to delete")
                    return@withLock
                }
                val runService = DiffyWorkThreadPlanRunService.getInstance(project = project)
                if (runService.isActive(worktreePath = projectRoot)) {
                    LOG.info("A Specy turn is running; the plan was not deleted")
                    return@withLock
                }
                when (val result = SpecyPlanDeleter.production(project = project).moveToTrash(projectRoot = projectRoot, entry = entry)) {
                    SpecyPlanDeleteResult.Trashed, SpecyPlanDeleteResult.Missing -> {
                        afterPlanTrashed(
                            session = session,
                            projectRoot = projectRoot,
                            entry = entry,
                            runService = runService
                        )
                    }
                    SpecyPlanDeleteResult.TrashUnavailable -> {
                        LOG.info("The Trash is not available for the plan file; nothing was deleted")
                        warn(text = DiffyBundle.message("specy.sessions.delete.trashUnavailable", entry.fileName))
                    }
                    SpecyPlanDeleteResult.Refused -> {
                        LOG.warn("Refused to move a file outside the plans folder to the Trash")
                    }
                    is SpecyPlanDeleteResult.Failed -> {
                        LOG.warn("Could not move the plan to the Trash", result.exception)
                        warn(text = DiffyBundle.message("specy.sessions.delete.failed", entry.fileName))
                    }
                }
            }
        }
    }

    /**
     * New Plan: clears the page back to an empty plan. Only the project's record is removed; the plan file and its
     * kiro-cli sessions stay, so the plan is listed and can be continued. Ignored while a turn is running.
     */
    fun startNewPlan() {
        LOG.info("User clicked New Plan in the Specy panel")
        scope.launch(Dispatchers.IO) {
            planActionMutex.withLock {
                val session = currentSession() ?: return@withLock
                val root = session.projectRootPath
                if (session.viewModel.state.value.isNewPlan) {
                    return@withLock
                }
                val runService = DiffyWorkThreadPlanRunService.getInstance(project = project)
                if (!runService.reset(worktreePath = root)) {
                    LOG.info("A Specy turn is running; New Plan did nothing")
                    return@withLock
                }
                val previous = session.currentRecord
                WorkThreadRegistry.getInstance().remove(worktreePath = root)
                replaceSession(root = root, decision = newPlanDecision(root = root), previous = previous)
            }
        }
    }

    private suspend fun afterPlanTrashed(
        session: SpecyWorkThreadSession?,
        projectRoot: Path,
        entry: SpecyPlanEntry,
        runService: DiffyWorkThreadPlanRunService
    ) {
        session?.listPlans()
        // The plan's attached files are only copies in the IDE's temp folder; they go with the plan.
        SpecyPromptAttachmentStore.production().deleteFolder(
            planFileName = entry.fileName,
            otherPlanFileNames = SpecyPlanList.production().read(projectRoot = projectRoot).map { other -> other.fileName }
        )
        val stored = session?.currentRecord ?: WorkThreadRegistry.getInstance().find(worktreePath = projectRoot)
        val current = stored?.takeIf { record -> isPlanOf(record = record, entry = entry) }
        runService.deletePlanSessions(projectRoot = projectRoot, recordName = entry.recordName, storedSessionId = current?.kiroSessionId)
        if (current == null || !runService.reset(worktreePath = projectRoot)) {
            return
        }
        WorkThreadRegistry.getInstance().remove(worktreePath = projectRoot)
        if (session != null) {
            replaceSession(root = projectRoot, decision = newPlanDecision(root = projectRoot), previous = current)
        }
    }

    private fun isPlanOf(record: WorkThreadRecord, entry: SpecyPlanEntry): Boolean {
        return WorkThreadPlanFile.fileName(workThreadName = record.name, planFileName = record.planFileName) == entry.fileName
    }

    /** The record of [entry] for [root]; it keeps the kiro-cli choices of [previous]. */
    private suspend fun recordFor(entry: SpecyPlanEntry, root: Path, previous: WorkThreadRecord?): WorkThreadRecord {
        val input = WorkThreadEntryInputs.read(project = project)
        val projectName = input.projectName.ifBlank { root.fileName?.toString().orEmpty() }.ifBlank { entry.recordName }
        return WorkThreadRecord(
            name = entry.recordName,
            branchName = previous?.branchName ?: input.currentBranch ?: projectName,
            worktreePath = root,
            sourceCheckoutRoot = root,
            repoSlug = previous?.repoSlug ?: projectName,
            workspace = null,
            createdAt = entry.time,
            startPoint = null,
            fetchFailed = false,
            kiroModelId = previous?.kiroModelId,
            kiroEffort = previous?.kiroEffort,
            kiroMemoryReflection = previous?.kiroMemoryReflection,
            planFileName = entry.planFileName
        )
    }

    private suspend fun newPlanDecision(root: Path): SpecyModeDecision.NewPlan {
        val input = WorkThreadEntryInputs.read(project = project)
        return SpecyModeDecision.NewPlan(projectRoot = root, projectName = input.projectName, branch = input.currentBranch)
    }

    /** Ends the current plan page and shows a new one for [decision]; [previous] seeds its kiro-cli choices. */
    private fun replaceSession(root: Path, decision: SpecyModeDecision, previous: WorkThreadRecord?) {
        endSession()
        showSession(projectRoot = root, decision = decision, force = true)
        currentSession()?.viewModel?.seedChoices(previous = previous)
    }

    private fun currentSession(): SpecyWorkThreadSession? {
        return (mutableState.value.mode as? SpecyMode.WorkThread)?.session
    }

    private suspend fun warn(text: String) {
        withContext(Dispatchers.EDT) {
            if (!project.isDisposed) {
                NotificationGroupManager.getInstance()
                    .getNotificationGroup(NOTIFICATION_GROUP_ID)
                    .createNotification(text, NotificationType.WARNING)
                    .notify(project)
            }
        }
    }

    private fun isSpecyInFocusedWindow(): Boolean {
        if (!specyVisible) {
            return false
        }
        return SwingUtilities.getWindowAncestor(contentHost)?.isActive == true
    }

    /** Applies the current availability to [toolWindow], which the platform may register after the first decision. */
    fun applyAvailability(toolWindow: ToolWindow) {
        val available = mutableState.value.isAvailable
        if (toolWindow.isAvailable != available) {
            changingAvailability = true
            try {
                toolWindow.isAvailable = available
            } finally {
                changingAvailability = false
            }
        }
    }

    /** Asks the shown Specy prompt to take keyboard focus; the prompt ignores it unless Specy is the active tool window. */
    fun requestPromptFocus(reason: String) {
        LOG.debug("Requesting focus for the Specy prompt: $reason")
        scope.launch(Dispatchers.EDT) {
            if (!isSpecyActiveToolWindow()) {
                LOG.info("Specy is not the active tool window; the prompt focus request was dropped ($reason)")
                pendingPromptFocus.clear()
                return@launch
            }
            runCatching { composePanel?.requestFocusInWindow() }
                .onFailure { failure -> LOG.debug("Could not focus the Specy panel ($reason): ${failure.message}") }
            if (promptFocusRequestFlow.subscriptionCount.value > 0) {
                promptFocusRequestFlow.tryEmit(Unit)
            } else {
                pendingPromptFocus.request()
            }
        }
    }

    /** Whether Specy is the project's active tool window. Call on the EDT only. */
    fun isSpecyActiveToolWindow(): Boolean {
        return !project.isDisposed && ToolWindowManager.getInstance(project).activeToolWindowId == SpecyToolWindowFactory.TOOL_WINDOW_ID
    }

    override fun dispose() {
        refreshRequests.close()
        scope.cancel()
        endSession()
        disposeComposePanel()
    }

    private fun requestRefresh() {
        refreshRequests.trySend(Unit)
    }

    @OptIn(FlowPreview::class)
    private fun startRefreshing() {
        scope.launch {
            refreshRequests.receiveAsFlow().debounce(REFRESH_DEBOUNCE_MILLIS).collect {
                try {
                    refreshMode()
                } catch (exception: CancellationException) {
                    throw exception
                } catch (exception: Exception) {
                    LOG.warn("Could not decide what the Specy panel shows", exception)
                }
            }
        }
    }

    private fun followKiroCli() {
        val statusService = DiffyKiroCliStatusService.getInstance()
        statusService.isConfigured()
        scope.launch {
            statusService.status.collect { status ->
                val configured = KiroCliMinimumVersion.isSupported(status = status)
                val changed = mutableState.value.isKiroConfigured != configured
                if (status == KiroCliStatus.Checking || !changed) {
                    return@collect
                }
                LOG.info("Specy follows kiro-cli: configured=$configured")
                mutableState.update { current -> current.copy(isKiroConfigured = configured) }
                if (!configured) {
                    endSession()
                }
                publishAvailability()
                requestRefresh()
            }
        }
    }

    private fun subscribeToTriggers() {
        val connection = project.messageBus.connect(this)
        connection.subscribe(
            ToolWindowManagerListener.TOPIC,
            object : ToolWindowManagerListener {
                override fun stateChanged(toolWindowManager: ToolWindowManager, changeType: ToolWindowManagerListener.ToolWindowManagerEventType) {
                    onVisibilityChanged(visible = toolWindowManager.getToolWindow(SpecyToolWindowFactory.TOOL_WINDOW_ID)?.isVisible == true)
                    val active = toolWindowManager.activeToolWindowId == SpecyToolWindowFactory.TOOL_WINDOW_ID
                    if (specyBecameActive(wasActive = specyActive, isActive = active)) {
                        requestPromptFocus(reason = "Specy activated")
                    }
                    specyActive = active
                }

                override fun toolWindowShown(toolWindow: ToolWindow) {
                    if (toolWindow.id == SpecyToolWindowFactory.TOOL_WINDOW_ID) {
                        onShown()
                        onVisibilityChanged(visible = true)
                    }
                }
            }
        )
        ApplicationManager.getApplication().messageBus.connect(this).subscribe(
            ApplicationActivationListener.TOPIC,
            object : ApplicationActivationListener {
                override fun applicationActivated(ideFrame: IdeFrame) {
                    // The user may be back from a terminal where they ran `kiro-cli login`.
                    val statusService = DiffyKiroCliStatusService.getInstance()
                    if (specyVisible && statusService.login.value == KiroCliLoginStatus.NotLoggedIn) {
                        statusService.refreshLogin()
                    }
                }
            }
        )
    }

    /** The first user opening of Specy in this window makes room for the plan; restoring a saved layout does not. */
    private fun onShown() {
        if (changingAvailability || collapsedLeftOnce) {
            return
        }
        LOG.info("User opened Specy for the first time in this window")
        collapseLeftToolWindows()
    }

    private fun onVisibilityChanged(visible: Boolean) {
        if (visible == specyVisible) {
            return
        }
        specyVisible = visible
        if (!visible) {
            return
        }
        LOG.debug("The Specy panel became visible")
        DiffyKiroCliStatusService.getInstance().refreshLogin()
        requestRefresh()
        (mutableState.value.mode as? SpecyMode.WorkThread)?.session?.restoreWhenShown()
    }

    private suspend fun refreshMode() {
        if (!mutableState.value.isKiroConfigured) {
            return
        }
        val current = (mutableState.value.mode as? SpecyMode.WorkThread)?.session
        // The plan page is created the first time Specy is shown, so no kiro-cli probe runs for windows that never use it.
        if (current == null && !specyVisible) {
            return
        }
        val decision = withContext(Dispatchers.IO) {
            SpecyModeDecision.decide(input = WorkThreadEntryInputs.read(project = project))
        }
        LOG.debug("Specy mode decision: ${decision::class.simpleName}")
        when (decision) {
            SpecyModeDecision.NoProject -> {
                endSession()
                mutableState.update { state -> state.copy(mode = SpecyMode.NoProject) }
            }
            is SpecyModeDecision.WorkThread -> {
                showSession(projectRoot = decision.record.worktreePath, decision = decision)
            }
            is SpecyModeDecision.NewPlan -> {
                showSession(projectRoot = decision.projectRoot, decision = decision)
            }
        }
    }

    /**
     * Keeps the session of the same project root (it follows its own record) unless [force]; otherwise starts a new
     * one.
     */
    private fun showSession(projectRoot: Path, decision: SpecyModeDecision, force: Boolean = false) {
        val current = (mutableState.value.mode as? SpecyMode.WorkThread)?.session
        val root = projectRoot.toAbsolutePath().normalize()
        if (!force &&
            current != null &&
            WorkThreadRecordCodec.normalizedPathText(path = current.projectRootPath) == WorkThreadRecordCodec.normalizedPathText(path = root)
        ) {
            return
        }
        endSession()
        val record = (decision as? SpecyModeDecision.WorkThread)?.record
        val newPlan = (decision as? SpecyModeDecision.NewPlan) ?: SpecyModeDecision.NewPlan(
            projectRoot = root,
            projectName = project.name,
            branch = null
        )
        val session = SpecyWorkThreadSession(project = project, projectRootPath = root, initialRecord = record, newPlan = newPlan, parentScope = scope)
        session.start()
        mutableState.update { state -> state.copy(mode = SpecyMode.WorkThread(session = session)) }
        if (specyVisible) {
            session.restoreWhenShown()
        }
    }

    private fun endSession() {
        val mode = mutableState.value.mode as? SpecyMode.WorkThread ?: return
        mode.session.close()
        mutableState.update { state -> state.copy(mode = SpecyMode.Loading) }
    }

    private suspend fun publishAvailability() {
        withContext(Dispatchers.EDT) {
            if (project.isDisposed) {
                return@withContext
            }
            val toolWindow = toolWindow() ?: return@withContext
            applyAvailability(toolWindow = toolWindow)
            if (toolWindow.isAvailable && activationPending) {
                activationPending = false
                collapseLeftToolWindows()
                toolWindow.activate(null)
            }
        }
    }

    /** Hides the visible tool windows docked or sliding on the left, the area between the stripe and the editor. */
    private fun collapseLeftToolWindows() {
        collapsedLeftOnce = true
        val toolWindowManager = ToolWindowManager.getInstance(project)
        toolWindowManager.toolWindowIds
            .mapNotNull { id -> toolWindowManager.getToolWindow(id) }
            .filter { toolWindow ->
                toolWindow.id != SpecyToolWindowFactory.TOOL_WINDOW_ID &&
                    toolWindow.isVisible &&
                    toolWindow.anchor == ToolWindowAnchor.LEFT &&
                    (toolWindow.type == ToolWindowType.DOCKED || toolWindow.type == ToolWindowType.SLIDING)
            }
            .forEach { toolWindow ->
                LOG.debug("Hiding the ${toolWindow.id} tool window to make room for the plan")
                toolWindow.hide(null)
            }
    }

    private fun toolWindow(): ToolWindow? {
        return ToolWindowManager.getInstance(project).getToolWindow(SpecyToolWindowFactory.TOOL_WINDOW_ID)
    }

    @OptIn(ExperimentalComposeUiApi::class)
    private fun createContentHost(): JComponent {
        val component = compose(
            config = {
                composePanel = this
                isDisposeOnRemove = false
            }
        ) {
            SpecyScreen(service = this)
        }
        return object : JPanel(BorderLayout()) {
            override fun getPreferredSize(): Dimension {
                return JBUI.emptySize()
            }

            override fun getMinimumSize(): Dimension {
                return JBUI.emptySize()
            }
        }.apply {
            isOpaque = false
            add(component, BorderLayout.CENTER)
        }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    private fun disposeComposePanel() {
        composePanel?.dispose()
        composePanel = null
    }

    companion object {
        private val LOG = logger<DiffySpecyService>()
        private const val NOTIFICATION_GROUP_ID = "Diffy"
        private const val REFRESH_DEBOUNCE_MILLIS = 300L
        private const val PENDING_PROMPT_FOCUS_MAX_AGE_MILLIS = 5_000L

        fun getInstance(project: Project): DiffySpecyService {
            return project.service()
        }
    }
}

/** Whether Specy just became the active tool window, given whether it was active before the tool window event. */
internal fun specyBecameActive(wasActive: Boolean, isActive: Boolean): Boolean {
    return !wasActive && isActive
}