package com.github.fnunezkanut.bbcloud.ui.specy

import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.kiro.DiffyKiroCliSessionOptionsService
import com.github.fnunezkanut.bbcloud.kiro.DiffyKiroCliStatusService
import com.github.fnunezkanut.bbcloud.kiro.KIRO_LOGIN_COMMAND
import com.github.fnunezkanut.bbcloud.kiro.KIRO_LOGIN_DOCS_URL
import com.github.fnunezkanut.bbcloud.kiro.KiroCliLoginStatus
import com.github.fnunezkanut.bbcloud.kiro.KiroCliSessionOptionsState
import com.github.fnunezkanut.bbcloud.kiro.KiroSkillCatalog
import com.github.fnunezkanut.bbcloud.ui.gitview.DiffyGitViewEditorOpener
import com.github.fnunezkanut.bbcloud.ui.gitview.GitViewRepositoryLocator
import com.github.fnunezkanut.bbcloud.ui.workthread.BuildChangesDiffOpener
import com.github.fnunezkanut.bbcloud.ui.workthread.ClarifyAnswer
import com.github.fnunezkanut.bbcloud.ui.workthread.PromptSendControl
import com.github.fnunezkanut.bbcloud.ui.workthread.SkillSlashTokens
import com.github.fnunezkanut.bbcloud.ui.workthread.SpecyClarifyDialog
import com.github.fnunezkanut.bbcloud.ui.workthread.SpecyClarifyResult
import com.github.fnunezkanut.bbcloud.ui.workthread.TurnEndNotice
import com.github.fnunezkanut.bbcloud.ui.workthread.WorkThreadPlanFileOpener
import com.github.fnunezkanut.bbcloud.ui.workthread.WorkThreadPlanViewModel
import com.github.fnunezkanut.bbcloud.ui.workthread.turnEndNotice
import com.github.fnunezkanut.bbcloud.workthread.BuildChanges
import com.github.fnunezkanut.bbcloud.workthread.BuildChangesRecorder
import com.github.fnunezkanut.bbcloud.workthread.BuildChangesReverter
import com.github.fnunezkanut.bbcloud.workthread.DiffyWorkThreadPlanRunService
import com.github.fnunezkanut.bbcloud.workthread.DiffyWorkThreadRegistryState
import com.github.fnunezkanut.bbcloud.workthread.SpecyModeDecision
import com.github.fnunezkanut.bbcloud.workthread.SpecyPlanEntry
import com.github.fnunezkanut.bbcloud.workthread.SpecyPlanList
import com.github.fnunezkanut.bbcloud.workthread.SpecyPlanRenamer
import com.github.fnunezkanut.bbcloud.workthread.SpecyProjectAdopter
import com.github.fnunezkanut.bbcloud.workthread.SpecyPromptAttachment
import com.github.fnunezkanut.bbcloud.workthread.SpecyPromptAttachmentStore
import com.github.fnunezkanut.bbcloud.workthread.WorkThreadPlanFile
import com.github.fnunezkanut.bbcloud.workthread.WorkThreadPlanRun
import com.github.fnunezkanut.bbcloud.workthread.WorkThreadPlanRunStatus
import com.github.fnunezkanut.bbcloud.workthread.WorkThreadRecord
import com.github.fnunezkanut.bbcloud.workthread.WorkThreadRegistry
import com.github.fnunezkanut.bbcloud.workthread.WorkThreadTurnKind
import com.intellij.ide.BrowserUtil
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.MessageDialogBuilder
import com.intellij.openapi.vfs.LocalFileSystem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.datetime.TimeZoneContext
import java.awt.datatransfer.StringSelection
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Clock

/**
 * The Specy plan of one project window: its [viewModel], fed by the plan file (read every [PLAN_FILE_CHECK_INTERVAL_MS],
 * because kiro-cli writes it outside the IDE), the kiro-cli options and status, and the plan's kiro-cli turns from
 * [DiffyWorkThreadPlanRunService]. Before the first prompt there is no record and no plan file; the first prompt creates
 * both ([SpecyProjectAdopter]). The prompt sends a Plan, Clarify or Implement turn depending on the plan, and the
 * Implement button first renames the plan with its slug ([SpecyPlanRenamer]) and then starts an Implement turn. The plan
 * file opens in the center editor area when the session finds a plan and whenever a run writes a new one. When a turn
 * ends while the user is not looking at Specy, a balloon reports it ([turnEndNotice]). The same poll lists the Markdown
 * files of `.agents/plans/` ([SpecyPlanList]) for "Continue existing sessions", whose rows switch to a plan or move it to
 * the Trash through [DiffySpecyService]. [close] ends the session.
 */
internal class SpecyWorkThreadSession(
    private val project: Project,
    val projectRootPath: Path,
    initialRecord: WorkThreadRecord?,
    private val newPlan: SpecyModeDecision.NewPlan,
    parentScope: CoroutineScope
) {
    private val scope = CoroutineScope(parentScope.coroutineContext + SupervisorJob(parentScope.coroutineContext[Job]))
    private val runService = DiffyWorkThreadPlanRunService.getInstance(project = project)
    private val restoreRequested = AtomicBoolean(false)
    private val planList = SpecyPlanList.production()

    // Serializes creating the record on the first prompt and renaming the plan on Implement.
    private val changeMutex = Mutex()

    @Volatile
    private var record: WorkThreadRecord? = initialRecord

    // Set while the plan file is renamed, so the poll does not report the plan as gone.
    @Volatile
    private var renaming = false

    val viewModel = WorkThreadPlanViewModel(projectRoot = projectRootPath)

    /** Emits when the prompt should take keyboard focus (see [DiffySpecyService.promptFocusRequests]). */
    val promptFocusRequests: Flow<Unit>
        get() = DiffySpecyService.getInstance(project = project).promptFocusRequests

    /** Whether Specy is the active tool window, so the prompt may take focus. Call on the EDT only. */
    fun isSpecyActiveToolWindow(): Boolean {
        return DiffySpecyService.getInstance(project = project).isSpecyActiveToolWindow()
    }

    /** The plan record of this session; null before the first prompt. */
    val currentRecord: WorkThreadRecord?
        get() = record

    private val planFile: Path?
        get() = record?.let { current -> WorkThreadPlanFile.path(projectRoot = projectRootPath, record = current) }

    /** The label of the plan file in the transcript's status line. */
    val planFileLabel: String
        get() = record?.let { current -> WorkThreadPlanFile.label(workThreadName = current.name, planFileName = current.planFileName) }.orEmpty()

    fun start() {
        LOG.debug("Starting the Specy session")
        viewModel.showRecord(record = record)
        scope.launch(Dispatchers.IO) {
            checkPlanFile()
            checkPlanOpenInEditor()
            listPlans()
            while (isActive) {
                delay(PLAN_FILE_CHECK_INTERVAL_MS)
                checkPlanFile()
                checkPlanOpenInEditor()
                listPlans()
            }
        }
        val optionsService = DiffyKiroCliSessionOptionsService.getInstance()
        optionsService.ensureLoaded()
        scope.launch {
            optionsService.state.collect { options -> viewModel.onKiroOptions(options = options) }
        }
        val statusService = DiffyKiroCliStatusService.getInstance()
        statusService.isConfigured()
        scope.launch {
            statusService.status.collect { status -> viewModel.onKiroCliStatus(status = status) }
        }
        statusService.refreshLogin()
        scope.launch {
            var previous: KiroCliLoginStatus? = null
            statusService.login.collect { login ->
                viewModel.onKiroLogin(status = login)
                if (previous == KiroCliLoginStatus.NotLoggedIn && login is KiroCliLoginStatus.LoggedIn) {
                    LOG.info("kiro-cli is now logged in to Kiro; reading the kiro-cli models again")
                    optionsService.ensureLoaded()
                }
                previous = login
            }
        }
        scope.launch {
            var previous: WorkThreadPlanRun? = null
            runService.runFor(worktreePath = projectRootPath).collect { run ->
                viewModel.onRun(run = run)
                val startedImplement = run.kind == WorkThreadTurnKind.Implement &&
                    run.status == WorkThreadPlanRunStatus.Starting &&
                    previous?.status != WorkThreadPlanRunStatus.Starting
                if (startedImplement) {
                    showOpenPlanPreviewForBuild()
                }
                previous?.let { before -> turnEndNotice(previous = before, current = run) }?.let { notice -> notify(notice = notice) }
                previous = run
            }
        }
        scope.launch(Dispatchers.IO) {
            val locator = GitViewRepositoryLocator.getInstance(project)
            // Computes the repository list on first use; later changes arrive through the flow.
            locator.hasRepositories()
            locator.repositories.collect { repositories -> viewModel.onGitRepositories(present = repositories.hasRepositories) }
        }
        scope.launch(Dispatchers.IO) {
            // Follows the plan's record, also when another window renames it or saves its kiro-cli choices.
            DiffyWorkThreadRegistryState.getInstance().revision.collect {
                val stored = WorkThreadRegistry.getInstance().find(worktreePath = projectRootPath)
                if (stored != null && stored.isCurrent && !renaming) {
                    record = stored
                    viewModel.showRecord(record = stored)
                }
            }
        }
        scope.launch {
            // Opens the plan when the session finds one, and again whenever a run writes a new one.
            var previous: Boolean? = null
            viewModel.state.map { state -> state.planWritten }.distinctUntilChanged().collect { written ->
                val file = planFile
                if (written && previous != true && file != null) {
                    WorkThreadPlanFileOpener.openPlan(
                        project = project,
                        planFile = file,
                        focus = false,
                        onSpecyRefocused = { DiffySpecyService.getInstance(project = project).requestPromptFocus(reason = "plan opened") }
                    )
                    checkPlanOpenInEditor()
                }
                previous = written
            }
        }
        scope.launch {
            // The prompt reappears when a turn ends; ask it to take focus (ignored unless Specy is the active tool window).
            var wasRunning = false
            viewModel.state.map { state -> state.isRunning }.distinctUntilChanged().collect { running ->
                if (wasRunning && !running) {
                    DiffySpecyService.getInstance(project = project).requestPromptFocus(reason = "turn ended")
                }
                wasRunning = running
            }
        }
    }

    fun close() {
        LOG.debug("Closing the Specy session")
        scope.cancel()
    }

    /** Replays the last kiro-cli session once, the first time the Specy panel is shown with a started plan. */
    fun restoreWhenShown() {
        val current = record ?: return
        val file = planFile ?: return
        if (!restoreRequested.compareAndSet(false, true)) {
            return
        }
        runService.restore(record = current, projectRoot = projectRootPath, planFile = file)
    }

    fun send(text: String, control: PromptSendControl) {
        if (!viewModel.canSubmit(text = text)) {
            return
        }
        scope.launch(Dispatchers.IO) {
            changeMutex.withLock {
                if (record == null) {
                    startRecord()
                }
                val attachments = prepareAttachments()
                val skillName = leadingSkillName(text = text)
                val request = viewModel.submitPrompt(text = text, attachments = attachments, skillName = skillName) ?: return@withLock
                LOG.info(
                    "User sent the ${request.kind.name} prompt with the ${control.name} in the Specy panel " +
                        "(Kiro skill command: ${skillName != null})"
                )
                runService.start(request = request)
            }
        }
    }

    /**
     * The Kiro skill [text] starts with (`/<name>`), read from disk again so a skill typed without the popup is found
     * too; null when it starts with no known skill. Call it off the EDT.
     */
    private fun leadingSkillName(text: String): String? {
        val skills = KiroSkillCatalog.loadForCurrentUser(projectRoot = projectRootPath)
        return SkillSlashTokens.leadingSkill(text = text, skills = skills)?.name
    }

    /** Double-click on a row of "Continue existing sessions": continue [entry] and its kiro-cli session. */
    fun switchTo(entry: SpecyPlanEntry) {
        DiffySpecyService.getInstance(project = project).switchToPlan(entry = entry)
    }

    /** The Start New Plan button: clear the page and switch to a new plan and kiro-cli session. */
    fun startNewPlan() {
        DiffySpecyService.getInstance(project = project).startNewPlan()
    }

    /** The trash icon of a row of "Continue existing sessions": move [entry] to the Trash and delete its sessions. */
    fun delete(entry: SpecyPlanEntry) {
        DiffySpecyService.getInstance(project = project).deletePlan(entry = entry)
    }

    /** Lists the plan files again now, for example right after one was moved to the Trash. Call it off the EDT. */
    fun listPlans() {
        viewModel.onExistingPlans(plans = planList.read(projectRoot = projectRootPath))
    }

    fun stop() {
        LOG.info("User clicked Stop in the Specy panel")
        runService.stop(worktreePath = projectRootPath)
    }

    fun retry() {
        LOG.info("User clicked Try again in the Specy panel")
        viewModel.retryRequest()?.let { request -> runService.start(request = request) }
    }

    /** The copy link of the Kiro login banner: puts `kiro-cli login` on the clipboard. */
    fun copyKiroLoginCommand() {
        LOG.info("User copied the kiro-cli login command in Specy")
        CopyPasteManager.getInstance().setContents(StringSelection(KIRO_LOGIN_COMMAND))
    }

    /** The How to log in link of the Kiro login banner. */
    fun openKiroLoginDocs() {
        LOG.info("User opened the Kiro login docs from Specy")
        BrowserUtil.browse(KIRO_LOGIN_DOCS_URL)
    }

    /** The Check again link of the Kiro login banner: checks the login now and reads the models again when missing. */
    fun checkKiroLoginAgain() {
        LOG.info("User clicked Check again for the Kiro login in Specy")
        DiffyKiroCliStatusService.getInstance().refreshLogin(force = true)
        if (viewModel.state.value.kiroOptions !is KiroCliSessionOptionsState.Loaded) {
            DiffyKiroCliSessionOptionsService.getInstance().ensureLoaded()
        }
    }

    fun retryKiroOptions() {
        LOG.info("User clicked Retry for the kiro-cli models in the Specy panel")
        DiffyKiroCliSessionOptionsService.getInstance().ensureLoaded()
    }

    /** Opens [path] from a transcript link; the plan file opens like Open plan, in the Markdown preview. */
    fun openFile(path: String) {
        val target = WorkThreadPlanFileOpener.resolve(projectRoot = projectRootPath, path = path)
        if (target != null && target == planFile?.normalize()) {
            openPlan()
            return
        }
        LOG.info("User opened a file from the Specy panel")
        scope.launch {
            WorkThreadPlanFileOpener.openProjectFile(project = project, projectRoot = projectRootPath, path = path)
        }
    }

    /** A row of the files-changed box: opens the diff of the build's [index]th changed file, in a chain over all of them. */
    fun openBuildChange(index: Int) {
        val changes = viewModel.state.value.run.buildChanges ?: return
        LOG.info("User opened a changed file of the build from the Specy panel")
        BuildChangesDiffOpener.open(project = project, changes = changes, index = index)
    }

    /**
     * The revert icon of the files-changed box: after a warning confirmation, puts every file the build changed back to
     * how it was before the build and hides the box. The plan file is not touched.
     */
    fun revertBuild() {
        LOG.info("User clicked Revert all changes of this build in the Specy panel")
        val state = viewModel.state.value
        val changes = state.run.buildChanges
        if (state.isRunning || changes == null) {
            return
        }
        scope.launch(Dispatchers.IO) {
            val reverter = BuildChangesReverter(project = project, recorder = BuildChangesRecorder.production())
            val editedSince = reverter.filesEditedSinceBuild(changes = changes)
            ApplicationManager.getApplication().invokeLater(
                {
                    if (confirmRevert(changes = changes, editedSince = editedSince)) {
                        scope.launch(Dispatchers.IO) { revert(reverter = reverter, changes = changes) }
                    } else {
                        LOG.info("User cancelled reverting the build's changes")
                    }
                },
                ModalityState.nonModal(),
                project.disposed
            )
        }
    }

    private fun confirmRevert(changes: BuildChanges, editedSince: List<String>): Boolean {
        val message = buildString {
            append(DiffyBundle.message("workThread.buildChanges.revert.confirm.message", changes.files.size))
            if (editedSince.isNotEmpty()) {
                append("\n\n")
                append(
                    DiffyBundle.message(
                        "workThread.buildChanges.revert.confirm.editedSince",
                        editedSince.take(MAX_LISTED_FILES).joinToString(separator = "\n")
                    )
                )
            }
        }
        return MessageDialogBuilder.yesNo(
            title = DiffyBundle.message("workThread.buildChanges.revert.confirm.title"),
            message = message
        )
            .yesText(DiffyBundle.message("workThread.buildChanges.revert.confirm.yes"))
            .noText(DiffyBundle.message("workThread.buildChanges.revert.confirm.no"))
            .asWarning()
            .ask(project)
    }

    private suspend fun revert(reverter: BuildChangesReverter, changes: BuildChanges) {
        val result = changeMutex.withLock {
            if (viewModel.state.value.isRunning) {
                LOG.info("A turn started before the build's changes were reverted; nothing was reverted")
                return
            }
            val reverted = reverter.revert(changes = changes)
            runService.clearBuildChanges(worktreePath = projectRootPath)
            reverted
        }
        LOG.info("Reverted the build's changes: ${result.reverted} files reverted, ${result.failures.size} failed")
        val (text, type) = if (result.failures.isEmpty()) {
            DiffyBundle.message("workThread.buildChanges.revert.done", result.reverted) to NotificationType.INFORMATION
        } else {
            DiffyBundle.message(
                "workThread.buildChanges.revert.failed",
                result.failures.size,
                result.failures.keys.take(MAX_LISTED_FILES).joinToString(separator = "\n")
            ) to NotificationType.WARNING
        }
        withContext(Dispatchers.EDT) {
            if (!project.isDisposed) {
                NotificationGroupManager.getInstance()
                    .getNotificationGroup(NOTIFICATION_GROUP_ID)
                    .createNotification(text, type)
                    .notify(project)
            }
        }
    }

    /**
     * Build Plan (or Continue Implementation): the user's yes to implementing the plan. The first time the plan is
     * renamed to `<timestamp>.<slug>.plan.md` (and its kiro-cli session follows at the start of the turn); then the
     * Implement turn starts, with the prompt's [text] as extra instructions. A failed rename starts nothing.
     */
    fun implementPlan(text: String) {
        val current = record ?: return
        val state = viewModel.state.value
        val button = if (state.isContinuingImplementation) "Continue Implementation" else "Build Plan"
        LOG.info("User clicked $button in the Specy panel (open questions: ${state.isAwaitingClarification})")
        scope.launch(Dispatchers.IO) {
            changeMutex.withLock {
                val renamer = SpecyPlanRenamer.production()
                val name = renamer.targetName(record = current, projectRoot = projectRootPath)
                val attachments = prepareAttachments()
                val skillName = leadingSkillName(text = text)
                val request = viewModel.implementRequest(text = text, attachments = attachments, skillName = skillName)
                    ?.copy(workThreadName = name)
                    ?: return@withLock
                if (name != current.name && !renamePlan(renamer = renamer, current = current, name = name)) {
                    return@withLock
                }
                LOG.info("Starting the Implement turn (with instructions: ${!request.isAutomatic}, Kiro skill command: ${skillName != null})")
                runService.start(request = request)
            }
        }
    }

    /**
     * Clarify, from the button or the link in kiro-cli's reply ([source]): opens the modal for the plan's open
     * questions. Fill Prompt hands the answers to [onFilled] and focuses the prompt; "Type answers myself" only focuses
     * it. Call it on the EDT.
     */
    fun clarify(source: String, onFilled: (List<ClarifyAnswer>) -> Unit) {
        val questions = viewModel.state.value.planQuestions
        LOG.info("User clicked Clarify ($source) in the Specy panel (questions: ${questions.size})")
        if (questions.isEmpty()) {
            return
        }
        // Shown after the click event finishes, so the Compose click handler is not held inside the modal's event loop.
        ApplicationManager.getApplication().invokeLater(
            {
                if (project.isDisposed) {
                    return@invokeLater
                }
                when (val result = SpecyClarifyDialog(project = project, questions = questions).showAndGetResult()) {
                    is SpecyClarifyResult.Filled -> {
                        onFilled(result.answers)
                        DiffySpecyService.getInstance(project = project).requestPromptFocus(reason = "clarify answers filled")
                    }
                    SpecyClarifyResult.Manual -> {
                        DiffySpecyService.getInstance(project = project).requestPromptFocus(reason = "clarify answers typed by hand")
                    }
                    SpecyClarifyResult.Cancelled -> {}
                }
            },
            ModalityState.nonModal()
        )
    }

    /** Commit Changes, shown once every plan step is checked: opens the Visual Git commit view. */
    fun commitChanges() {
        LOG.info("User clicked Commit Changes in the Specy panel: opening the Visual Git commit view")
        DiffyGitViewEditorOpener.getInstance(project).openCommitView()
    }

    fun openPlan() {
        val file = planFile ?: return
        LOG.info("User opened the plan from the Specy panel")
        scope.launch {
            WorkThreadPlanFileOpener.openPlan(project = project, planFile = file, focus = true)
            checkPlanOpenInEditor()
        }
    }

    /**
     * A build starts in another coroutine; when the plan is already open here, show its rendered preview so the
     * Metadata lines and the build stripe are visible. A closed plan is not opened.
     */
    private fun showOpenPlanPreviewForBuild() {
        val file = planFile ?: return
        scope.launch {
            val virtualFile = withContext(Dispatchers.IO) {
                LocalFileSystem.getInstance().findFileByNioFile(file)
            }
            val open = withContext(Dispatchers.EDT) {
                !project.isDisposed && virtualFile != null && FileEditorManager.getInstance(project).isFileOpen(virtualFile)
            }
            if (open) {
                WorkThreadPlanFileOpener.openPlan(project = project, planFile = file, focus = false)
                LOG.info("Switched the open plan to the Markdown preview for the build")
            }
        }
    }

    /**
     * Stores the files added to the prompt box where kiro-cli can read them (files from outside the project are copied
     * into the IDE's temp folder) and warns about those that could not be kept. Nothing is touched without attachments.
     */
    private suspend fun prepareAttachments(): List<SpecyPromptAttachment> {
        val files = viewModel.state.value.attachments
        val current = record
        if (files.isEmpty() || current == null) {
            return emptyList()
        }
        val result = SpecyPromptAttachmentStore.production().prepare(
            projectRoot = projectRootPath,
            planFileName = WorkThreadPlanFile.fileName(workThreadName = current.name, planFileName = current.planFileName),
            files = files
        )
        LOG.info("Attached ${result.attachments.size} files to the prompt (not sent: ${result.notSent})")
        if (result.notSent > 0) {
            withContext(Dispatchers.EDT) {
                if (!project.isDisposed) {
                    NotificationGroupManager.getInstance()
                        .getNotificationGroup(NOTIFICATION_GROUP_ID)
                        .createNotification(DiffyBundle.message("workThread.plan.attach.notCopied", result.notSent), NotificationType.WARNING)
                        .notify(project)
                }
            }
        }
        return result.attachments
    }

    /** Creates and stores the record of the new plan on its first prompt; the Plan turn then writes the file. */
    private fun startRecord() {
        val adopter = SpecyProjectAdopter(
            now = { Clock.System.now() },
            timeZone = { TimeZoneContext.System.currentTimeZone() },
            planFileExists = { path -> Files.exists(path) },
            register = { created -> WorkThreadRegistry.getInstance().register(record = created) }
        )
        val created = adopter.start(plan = newPlan)
        LOG.info("Started a new Specy plan")
        record = created
        viewModel.showRecord(record = created)
    }

    private suspend fun renamePlan(renamer: SpecyPlanRenamer, current: WorkThreadRecord, name: String): Boolean {
        renaming = true
        try {
            val renamed = renamer.rename(record = current, projectRoot = projectRootPath, name = name)
            record = renamed
            viewModel.showRecord(record = renamed)
            return true
        } catch (exception: IOException) {
            LOG.warn("Could not rename the plan before implementing it", exception)
            withContext(Dispatchers.EDT) {
                if (!project.isDisposed) {
                    NotificationGroupManager.getInstance()
                        .getNotificationGroup(NOTIFICATION_GROUP_ID)
                        .createNotification(DiffyBundle.message("specy.rename.failed", "$name.plan.md"), NotificationType.WARNING)
                        .notify(project)
                }
            }
            return false
        } finally {
            renaming = false
        }
    }

    private fun notify(notice: TurnEndNotice) {
        val name = record?.name.orEmpty()
        val (text, type) = when (notice) {
            TurnEndNotice.QuestionsReady -> {
                DiffyBundle.message("workThread.clarify.notification.ready", name) to NotificationType.INFORMATION
            }
            TurnEndNotice.Implemented -> {
                DiffyBundle.message("workThread.implement.notification.done", name) to NotificationType.INFORMATION
            }
            is TurnEndNotice.PartlyImplemented -> {
                DiffyBundle.message("workThread.implement.notification.partial", name, notice.remainingSteps) to NotificationType.INFORMATION
            }
            TurnEndNotice.ImplementationFailed -> {
                DiffyBundle.message("workThread.implement.notification.failed", name) to NotificationType.WARNING
            }
        }
        val source = if (notice == TurnEndNotice.QuestionsReady) "clarify notification" else "implement notification"
        scope.launch(Dispatchers.EDT) {
            if (DiffySpecyService.getInstance(project = project).notifyIfUnseen(text = text, type = type, source = source)) {
                LOG.info("Notified that a Specy turn ended (${notice::class.simpleName})")
            }
        }
    }

    private fun checkPlanFile() {
        if (renaming) {
            return
        }
        val file = planFile
        try {
            when {
                file == null || !Files.isRegularFile(file) -> viewModel.onPlanFileContent(content = null)
                Files.size(file) > MAX_PLAN_BYTES -> viewModel.onPlanFileContent(content = LARGE_PLAN_MARKER)
                else -> viewModel.onPlanFileContent(content = Files.readString(file))
            }
        } catch (exception: IOException) {
            LOG.debug("Could not read the plan file", exception)
            viewModel.onPlanFileContent(content = null)
        }
    }

    /** True while the current plan file has an editor tab in this project. */
    private suspend fun checkPlanOpenInEditor() {
        val path = planFile
        val file = if (path == null) {
            null
        } else {
            withContext(Dispatchers.IO) {
                LocalFileSystem.getInstance().findFileByNioFile(path)
            }
        }
        val open = withContext(Dispatchers.EDT) {
            !project.isDisposed && file != null && FileEditorManager.getInstance(project).isFileOpen(file)
        }
        viewModel.onPlanOpenInEditor(open = open)
    }

    companion object {
        private val LOG = logger<SpecyWorkThreadSession>()
        private const val PLAN_FILE_CHECK_INTERVAL_MS = 2_000L
        private const val MAX_PLAN_BYTES = 1_048_576L
        private const val NOTIFICATION_GROUP_ID = "Diffy"
        private const val MAX_LISTED_FILES = 10

        // Stands in for a plan file too large to read every 2 seconds; any non-blank text without the prompt heading
        // counts as a written plan.
        private const val LARGE_PLAN_MARKER = "# Plan"
    }
}