package com.github.fnunezkanut.bbcloud.workthread

import com.github.fnunezkanut.bbcloud.DiffyBuildInfo
import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.kiro.DiffyKiroCliStatusService
import com.github.fnunezkanut.bbcloud.kiro.IdeMcpServers
import com.github.fnunezkanut.bbcloud.kiro.KiroCliSettings
import com.github.fnunezkanut.bbcloud.kiro.acp.AcpHttpMcpServer
import com.github.fnunezkanut.bbcloud.kiro.acp.AcpRequestException
import com.github.fnunezkanut.bbcloud.kiro.acp.KiroAcpPlanSession
import com.github.fnunezkanut.bbcloud.kiro.acp.KiroAcpProcess
import com.github.fnunezkanut.bbcloud.kiro.acp.KiroAgentEvent
import com.github.fnunezkanut.bbcloud.kiro.acp.KiroCliNeedsUpdateException
import com.github.fnunezkanut.bbcloud.kiro.acp.KiroCliNotLoggedInException
import com.github.fnunezkanut.bbcloud.kiro.acp.KiroPermissionDecision
import com.github.fnunezkanut.bbcloud.kiro.acp.KiroPermissionPolicy
import com.github.fnunezkanut.bbcloud.kiro.acp.KiroSessionSummary
import com.github.fnunezkanut.bbcloud.kiro.acp.KiroSessionUpdateParser
import com.github.fnunezkanut.bbcloud.kiro.acp.KiroTranscript
import com.github.fnunezkanut.bbcloud.kiro.acp.KiroTranscriptItem
import com.github.fnunezkanut.bbcloud.kiro.acp.KiroTranscriptReducer
import com.github.fnunezkanut.bbcloud.settings.DiffySettings
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.WriteIntentReadAction
import com.intellij.openapi.application.readAction
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.editor.Document
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.vcs.ProjectLevelVcsManager
import com.intellij.openapi.vcs.changes.ChangeListManager
import com.intellij.openapi.vcs.changes.VcsDirtyScopeManager
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.ui.EditorNotifications
import git4idea.repo.GitRepositoryManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.datetime.TimeZoneContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * Runs the kiro-cli turns of a project's work threads over ACP and keeps each work tree's state while the project is
 * open. There are three kinds of turn ([WorkThreadTurnKind]), each with instructions bundled in the plugin
 * ([WorkThreadTurnInstructions]):
 * - Plan writes the plan file with the prompt section, sends the planning instructions in a new Default-mode,
 *   Supervised session and accepts kiro-cli's end-of-turn file approval only for the plan file. The same turn writes
 *   the plan and asks its clarifying questions.
 * - Clarify applies the user's reply to the plan with the same instructions; like Plan it may change only the plan
 *   file.
 * - Implement changes the code following the plan with autopilot on and every permission accepted, ticks the plan's
 *   steps and commits nothing. It ends implemented only when no unchecked step is left.
 * Clarify and Implement turns continue the stored session with `session/load` (its replay is not shown again), or a new
 * session when that fails. Every Implement turn first compacts the conversation (`_kiro/session/compact`), because ACP
 * has no way to clear it. Plan and Clarify turns are stopped after 30 minutes,
 * Implement turns after 120; the plan file is read-only during every turn, except an Implement turn that gets the IDE's
 * tools: when the IDE's MCP Server is enabled, an Implement turn gives kiro-cli the IDE as the `intellij-ide` session
 * MCP server ([IdeMcpServers]) and its instructions ask it to read and edit files through the IDE, so the plan file
 * stays writable for the IDE's `apply_patch`. Plan and Clarify turns never get it. After an IDE restart, [restore] replays the
 * last session. An Implement turn appends `Build based on this plan started at` to the plan's `## Metadata` section
 * before it runs, and `Build based on this plan ended at` when it completes with every step checked. An Implement turn
 * also snapshots each git repository as a tree before it runs ([BuildChangesRecorder]) and, however it ends, reports the
 * files it changed in [WorkThreadPlanRun.buildChanges].
 */
@Service(Service.Level.PROJECT)
class DiffyWorkThreadPlanRunService(private val project: Project, private val coroutineScope: CoroutineScope) : Disposable {
    private val runs = ConcurrentHashMap<String, MutableStateFlow<WorkThreadPlanRun>>()
    private val activeRuns = ConcurrentHashMap<String, ActiveRun>()

    // Work trees whose run state was started or restored in this project session.
    private val touched: MutableSet<String> = ConcurrentHashMap.newKeySet()

    private class ActiveRun(val kind: WorkThreadTurnKind) {
        @Volatile
        var job: Job? = null

        // The stored session is being loaded; its replayed updates are already in the transcript.
        @Volatile
        var replaying: Boolean = false

        @Volatile
        var process: KiroAcpProcess? = null

        @Volatile
        var session: KiroAcpPlanSession? = null

        @Volatile
        var sessionId: String? = null

        @Volatile
        var userCancelled: Boolean = false

        @Volatile
        var timedOut: Boolean = false

        @Volatile
        var rejected: Boolean = false

        // The plan file of an Implement turn and the date its "started" line records.
        @Volatile
        var planFile: Path? = null

        @Volatile
        var buildStartedAt: String? = null

        // The git trees of the project's repositories when an Implement turn started; empty when not snapshotted.
        @Volatile
        var buildBaselines: List<BuildBaseline> = emptyList()
    }

    fun runFor(worktreePath: Path): StateFlow<WorkThreadPlanRun> {
        return stateFor(key = keyOf(worktreePath = worktreePath)).asStateFlow()
    }

    /**
     * Starts a turn; ignored while one is active for the same work tree. A Plan turn starts a new transcript; Clarify and
     * Implement turns continue it.
     */
    fun start(request: WorkThreadPlanRequest) {
        val key = keyOf(worktreePath = request.worktreePath)
        val state = stateFor(key = key)
        if (state.value.isActive) {
            LOG.info("A work thread turn is already active for ${request.workThreadName}; the new ${request.kind.name} turn was ignored")
            return
        }
        touched.add(key)
        LOG.info("Starting the work thread ${request.kind.name} turn for ${request.workThreadName}")
        val prompt = KiroTranscriptItem.UserPrompt(
            text = promptLabel(request = request),
            attachments = request.attachments.map { attachment -> attachment.path.toString() }
        )
        val summary = WorkThreadTurnSummary(kind = request.kind, startedAt = Clock.System.now())
        state.update { run ->
            if (request.kind == WorkThreadTurnKind.Plan) {
                WorkThreadPlanRun(
                    status = WorkThreadPlanRunStatus.Starting,
                    transcript = KiroTranscript(items = listOf(prompt)),
                    kind = WorkThreadTurnKind.Plan,
                    turns = listOf(summary)
                )
            } else {
                run.copy(
                    status = WorkThreadPlanRunStatus.Starting,
                    transcript = KiroTranscript(items = run.transcript.items + prompt),
                    errorMessage = null,
                    credits = null,
                    elapsedMillis = null,
                    kind = request.kind,
                    turns = run.turns + summary,
                    remainingSteps = null,
                    buildChanges = null
                )
            }
        }
        val active = ActiveRun(kind = request.kind)
        activeRuns[key] = active
        active.job = coroutineScope.launch(Dispatchers.IO) {
            runTurn(request = request, state = state, active = active)
            activeRuns.remove(key, active)
        }
    }

    /** Whether a turn (or a replay) is active for [worktreePath]. */
    fun isActive(worktreePath: Path): Boolean {
        return runFor(worktreePath = worktreePath).value.isActive
    }

    /** Whether an Implement turn of the plan [planFile] is running with a recorded build start in this project. */
    fun isBuildRunning(planFile: Path): Boolean {
        val normalized = planFile.toAbsolutePath().normalize()
        return activeRuns.values.any { active ->
            active.kind == WorkThreadTurnKind.Implement &&
                active.buildStartedAt != null &&
                active.planFile?.toAbsolutePath()?.normalize() == normalized
        }
    }

    /**
     * Forgets the run state of [worktreePath], so the next [restore] replays the plan the project now points at. Does
     * nothing and returns false while a turn is active.
     */
    fun reset(worktreePath: Path): Boolean {
        val key = keyOf(worktreePath = worktreePath)
        if (activeRuns.containsKey(key) || stateFor(key = key).value.isActive) {
            return false
        }
        stateFor(key = key).value = WorkThreadPlanRun()
        touched.remove(key)
        LOG.debug("Reset the work thread run state")
        return true
    }

    /**
     * Deletes the kiro-cli sessions of the plan [recordName] in [projectRoot]: every session titled `<recordName>.plan`
     * or `<recordName>.plan (n)`, plus [storedSessionId]. Best effort: returns how many were deleted, 0 when kiro-cli is
     * not set up or fails.
     */
    suspend fun deletePlanSessions(projectRoot: Path, recordName: String, storedSessionId: String?): Int {
        var process: KiroAcpProcess? = null
        return try {
            val path = KiroCliSettings.production().resolvedPath() ?: throw IOException("kiro-cli is not set up")
            process = KiroAcpProcess.start(
                kiroCliPath = path,
                workingDirectory = projectRoot,
                scope = coroutineScope,
                onRequest = { _, _ -> null },
                onNotification = { _, _ -> }
            )
            val session = KiroAcpPlanSession(connection = process.connection)
            session.initialize(clientVersion = clientVersion())
            val ids = session.listSessions(cwd = projectRoot)
                .filter { summary -> WorkThreadSessionTitle.numberOf(title = summary.title, workThreadName = recordName) != null }
                .map { summary -> summary.sessionId }
                .plus(listOfNotNull(storedSessionId))
                .distinct()
            val deleted = ids.count { id -> session.deleteSession(sessionId = id) }
            LOG.info("Deleted $deleted of ${ids.size} kiro-cli sessions of a plan")
            deleted
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            LOG.debug("Could not delete the kiro-cli sessions of a plan", exception)
            0
        } finally {
            process?.close()
        }
    }

    /** Stops the active run: cancels the turn, and ends kiro-cli when it has not stopped 10 seconds later. */
    fun stop(worktreePath: Path) {
        val key = keyOf(worktreePath = worktreePath)
        val active = activeRuns[key] ?: return
        val state = stateFor(key = key)
        LOG.info("User stopped the work thread plan run (${state.value.status})")
        active.userCancelled = true
        val session = active.session
        val sessionId = active.sessionId
        if (state.value.status != WorkThreadPlanRunStatus.Running || session == null || sessionId == null) {
            active.job?.cancel()
            active.process?.close()
            state.update { run -> run.copy(status = WorkThreadPlanRunStatus.Idle, transcript = withNotice(run.transcript, stoppedText())) }
            return
        }
        state.update { run -> run.copy(status = WorkThreadPlanRunStatus.Cancelling) }
        session.cancel(sessionId = sessionId)
        coroutineScope.launch {
            delay(STOP_GRACE)
            if (activeRuns[key] === active) {
                LOG.debug("kiro-cli did not stop in time; ending it")
                active.job?.cancel()
                active.process?.close()
                state.update { run -> run.copy(status = WorkThreadPlanRunStatus.Idle, transcript = withNotice(run.transcript, stoppedText())) }
            }
        }
    }

    /**
     * Replays the last kiro-cli session of [record] once per project session, when no run state exists yet. Without a
     * stored session id, or when kiro-cli no longer knows it, the work tree's highest numbered `<name>.plan` session is
     * used and stored ([WorkThreadSessionTitle]); nothing starts while the plan file is missing or still the placeholder.
     * A session without a plan title gets the next one. A failed replay leaves an empty progress view; the status comes
     * from the plan file either way.
     */
    fun restore(record: WorkThreadRecord, projectRoot: Path, planFile: Path) {
        val key = keyOf(worktreePath = record.worktreePath)
        if (!touched.add(key)) {
            return
        }
        val state = stateFor(key = key)
        coroutineScope.launch(Dispatchers.IO) {
            val planText = readPlan(planFile = planFile)
            val storedId = record.kiroSessionId
            val neverPlanned = planText == null || WorkThreadPlanFileContent.isPlaceholder(content = planText)
            if (storedId == null && neverPlanned) {
                LOG.debug("Not restoring a kiro-cli session: the work thread has no Plan run yet")
                return@launch
            }
            // A run started meanwhile owns the state.
            if (state.value.isActive) {
                return@launch
            }
            state.value = WorkThreadPlanRun(status = WorkThreadPlanRunStatus.Restoring)
            val promptText = planText?.let { text -> WorkThreadPlanFileContent.promptOf(content = text) }
                ?: DiffyBundle.message("workThread.plan.promptPlaceholder")
            replay(record = record, projectRoot = projectRoot, storedId = storedId, promptText = promptText, state = state)
            val hasPlan = planText != null && WorkThreadPlanFileContent.hasPlan(content = planText)
            val unchecked = planText?.let { text -> WorkThreadPlanFileContent.uncheckedSteps(content = text) } ?: 0
            state.update { run ->
                val turns = replayedTurns(transcript = run.transcript)
                val restored = restoredRun(lastKind = turns.lastOrNull()?.kind, hasPlan = hasPlan, uncheckedSteps = unchecked)
                run.copy(status = restored.status, kind = restored.kind, turns = turns)
            }
        }
    }

    private suspend fun replay(record: WorkThreadRecord, projectRoot: Path, storedId: String?, promptText: String, state: MutableStateFlow<WorkThreadPlanRun>) {
        val started = TimeSource.Monotonic.markNow()
        var process: KiroAcpProcess? = null
        try {
            val path = KiroCliSettings.production().resolvedPath() ?: throw IOException("kiro-cli is not set up")
            process = KiroAcpProcess.start(
                kiroCliPath = path,
                workingDirectory = projectRoot,
                scope = coroutineScope,
                onRequest = { _, _ -> null },
                onNotification = { method, params ->
                    if (method == SESSION_UPDATE) {
                        val event = KiroSessionUpdateParser.parse(params = params)
                        state.update { run ->
                            withEvent(run = run, event = event, displayFor = { sent -> replayedText(sentText = sent, planPrompt = promptText) })
                        }
                    }
                }
            )
            val session = KiroAcpPlanSession(connection = process.connection)
            session.initialize(clientVersion = clientVersion())
            val sessions = session.listSessions(cwd = projectRoot)
            val byTitle = WorkThreadSessionTitle.latestPlanSession(sessions = sessions, workThreadName = record.name)
            val loadedId = loadWithFallback(session = session, projectRoot = projectRoot, storedId = storedId, byTitle = byTitle, state = state)
            if (loadedId == null) {
                LOG.debug("No kiro-cli session of the work thread was found")
                return
            }
            if (loadedId != storedId) {
                LOG.info("Linked the work thread to its kiro-cli session found by title")
                WorkThreadRegistry.getInstance().updateKiroSession(worktreePath = record.worktreePath, kiroSessionId = loadedId)
            }
            titleIfUntitled(session = session, sessions = sessions, sessionId = loadedId, workThreadName = record.name)
            LOG.debug("Restored the work thread plan session in ${started.elapsedNow().inWholeMilliseconds} ms")
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: KiroCliNotLoggedInException) {
            LOG.info("kiro-cli is not logged in to Kiro; the work thread plan session was not restored")
            DiffyKiroCliStatusService.getInstance().reportNotLoggedIn()
            state.value = WorkThreadPlanRun(status = WorkThreadPlanRunStatus.Restoring)
        } catch (exception: Exception) {
            LOG.debug("Could not restore the work thread plan session", exception)
            state.value = WorkThreadPlanRun(status = WorkThreadPlanRunStatus.Restoring)
        } finally {
            process?.close()
        }
    }

    /** Loads [storedId], else [byTitle]; when the stored session is gone, tries [byTitle] once. Returns the loaded id. */
    private suspend fun loadWithFallback(
        session: KiroAcpPlanSession,
        projectRoot: Path,
        storedId: String?,
        byTitle: String?,
        state: MutableStateFlow<WorkThreadPlanRun>
    ): String? {
        val firstId = storedId ?: byTitle ?: return null
        try {
            session.loadSession(sessionId = firstId, cwd = projectRoot)
            return firstId
        } catch (exception: AcpRequestException) {
            if (byTitle == null || byTitle == firstId) {
                throw exception
            }
            LOG.debug("The stored kiro-cli session could not be loaded (code ${exception.code}); trying the one found by title")
        }
        state.value = WorkThreadPlanRun(status = WorkThreadPlanRunStatus.Restoring)
        session.loadSession(sessionId = byTitle, cwd = projectRoot)
        return byTitle
    }

    /** Gives [sessionId] the next plan title when its title is not one of the work thread's plan titles. */
    private suspend fun titleIfUntitled(session: KiroAcpPlanSession, sessions: List<KiroSessionSummary>, sessionId: String, workThreadName: String) {
        val current = sessions.firstOrNull { summary -> summary.sessionId == sessionId }?.title.orEmpty()
        if (WorkThreadSessionTitle.numberOf(title = current, workThreadName = workThreadName) != null) {
            return
        }
        val others = sessions.filter { summary -> summary.sessionId != sessionId }.map { summary -> summary.title }
        session.rename(sessionId = sessionId, title = WorkThreadSessionTitle.nextTitle(existingTitles = others, workThreadName = workThreadName))
    }

    /** The next free `<name>.plan…` title among the work tree's other sessions; the first title when listing fails. */
    private suspend fun nextSessionTitle(session: KiroAcpPlanSession, request: WorkThreadPlanRequest, sessionId: String): String {
        val others = session.listSessions(cwd = request.projectRoot)
            .filter { summary -> summary.sessionId != sessionId }
            .map { summary -> summary.title }
        return WorkThreadSessionTitle.nextTitle(existingTitles = others, workThreadName = request.workThreadName)
    }

    override fun dispose() {
        activeRuns.values.forEach { active ->
            active.job?.cancel()
            active.process?.close()
        }
        activeRuns.clear()
    }

    private suspend fun runTurn(request: WorkThreadPlanRequest, state: MutableStateFlow<WorkThreadPlanRun>, active: ActiveRun) {
        val planFile = WorkThreadPlanFile.path(projectRoot = request.projectRoot, workThreadName = request.workThreadName, planFileName = request.planFileName)
        val limit = if (request.kind == WorkThreadTurnKind.Implement) IMPLEMENT_TIME_LIMIT else PLAN_TIME_LIMIT
        var readOnlyDocument: Document? = null
        if (request.kind == WorkThreadTurnKind.Implement) {
            active.planFile = planFile
        }
        try {
            withTimeout(limit) {
                readOnlyDocument = executeTurn(request = request, planFile = planFile, state = state, active = active)
            }
        } catch (exception: TimeoutCancellationException) {
            LOG.info("The work thread ${request.kind.name} turn reached its time limit")
            active.timedOut = true
            val session = active.session
            val sessionId = active.sessionId
            if (session != null && sessionId != null) {
                session.cancel(sessionId = sessionId)
            }
            state.update { run ->
                run.copy(
                    status = WorkThreadPlanRunStatus.TimedOut,
                    errorMessage = DiffyBundle.message("workThread.plan.run.timedOut", limit.inWholeMinutes)
                )
            }
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: KiroCliNeedsUpdateException) {
            LOG.info("kiro-cli does not run the v3 engine; the work thread ${request.kind.name} turn stopped")
            fail(state = state, message = DiffyBundle.message("workThread.plan.run.updateKiroCli"))
        } catch (exception: KiroCliNotLoggedInException) {
            LOG.info("kiro-cli is not logged in to Kiro; the work thread ${request.kind.name} turn stopped")
            DiffyKiroCliStatusService.getInstance().reportNotLoggedIn()
            fail(state = state, message = DiffyBundle.message("workThread.plan.run.notLoggedIn"))
        } catch (exception: Exception) {
            if (active.userCancelled) {
                state.update { run -> run.copy(status = WorkThreadPlanRunStatus.Idle, transcript = withNotice(run.transcript, stoppedText())) }
            } else {
                LOG.warn("The work thread ${request.kind.name} turn failed", exception)
                fail(state = state, message = DiffyBundle.message("workThread.plan.run.failed"))
            }
        } finally {
            withContext(NonCancellable) {
                if (active.timedOut) {
                    delay(CANCEL_DELIVERY_DELAY)
                }
                active.process?.close()
                val document = readOnlyDocument ?: findDocument(planFile = planFile)
                releaseReadOnly(document = document, planFile = planFile)
                if (request.kind == WorkThreadTurnKind.Implement) {
                    recordBuildEnd(planFile = planFile, active = active, status = state.value.status)
                    refreshProject(projectRoot = request.projectRoot)
                    reportBuildChanges(request = request, planFile = planFile, state = state, active = active)
                }
            }
        }
    }

    /** Runs one turn of [request]'s kind; returns the plan file's document that was made read-only, if any. */
    private suspend fun executeTurn(request: WorkThreadPlanRequest, planFile: Path, state: MutableStateFlow<WorkThreadPlanRun>, active: ActiveRun): Document? {
        val registry = WorkThreadRegistry.getInstance()
        val kiroCliPath = KiroCliSettings.production().resolvedPath()
        if (kiroCliPath == null) {
            LOG.info("The work thread ${request.kind.name} turn stopped: kiro-cli is not set up")
            fail(state = state, message = DiffyBundle.message("workThread.plan.run.noKiroCli"))
            return null
        }
        if (request.kind == WorkThreadTurnKind.Plan && !startPlan(request = request, planFile = planFile, state = state)) {
            return null
        }
        if (request.saveChoices) {
            registry.updateKiroChoices(
                worktreePath = request.worktreePath,
                modelId = request.modelId,
                effort = request.effort,
                memoryReflection = request.memoryReflection
            )
        }
        if (request.kind == WorkThreadTurnKind.Implement) {
            recordBuildStart(planFile = planFile, active = active)
            active.buildBaselines = snapshotBuild(projectRoot = request.projectRoot)
        }
        val before = if (request.kind == WorkThreadTurnKind.Implement) null else changedFilesSnapshot(projectRoot = request.projectRoot)
        val process = KiroAcpProcess.start(
            kiroCliPath = kiroCliPath,
            workingDirectory = request.projectRoot,
            scope = coroutineScope,
            onRequest = { method, params -> answerRequest(method = method, params = params, planFile = planFile, state = state, active = active) },
            onNotification = { method, params ->
                if (method == SESSION_UPDATE && !active.replaying) {
                    val event = KiroSessionUpdateParser.parse(params = params)
                    state.update { run -> withEvent(run = run, event = event, displayFor = null) }
                }
            }
        )
        active.process = process
        val session = KiroAcpPlanSession(connection = process.connection)
        active.session = session
        val capabilities = session.initialize(clientVersion = clientVersion())
        val ideServer = if (request.kind == WorkThreadTurnKind.Implement && capabilities.httpMcpServers) {
            IdeMcpServers.forProject(project = project, projectRoot = request.projectRoot)
        } else {
            null
        }
        if (request.kind == WorkThreadTurnKind.Implement) {
            LOG.info("IDE MCP tools offered to kiro-cli for the Implement turn: ${ideServer != null}")
        }
        // The IDE's apply_patch ticks the plan's steps through its Document, which a read-only lock would refuse.
        val document: Document? = if (ideServer == null) markReadOnly(planFile = planFile) else null
        val mcpServers = listOfNotNull(ideServer)
        val opened = if (request.kind == WorkThreadTurnKind.Plan) {
            newSession(session = session, request = request, mcpServers = emptyList())
        } else {
            continueSession(session = session, request = request, active = active, mcpServers = mcpServers)
        }
        val sessionId = opened.sessionId
        active.sessionId = sessionId
        session.configure(
            sessionId = sessionId,
            model = request.modelId,
            effort = request.effort,
            memoryReflection = request.memoryReflection,
            autopilot = request.kind == WorkThreadTurnKind.Implement
        )
        if (request.compactsFirst && !opened.isNew) {
            compact(session = session, sessionId = sessionId, request = request, state = state)
        }
        state.update { run -> run.copy(status = WorkThreadPlanRunStatus.Running) }
        // Read at every turn start, so instructions saved in Settings apply from the next turn.
        val customInstructions = WorkThreadInstructionsStore(settings = DiffySettings.getInstance())
            .customText(template = WorkThreadInstructionTemplate.of(kind = request.kind))
        val template = WorkThreadTurnInstructions.load(kind = request.kind, customText = customInstructions)
        val images = SpecyPromptImages.inline(
            attachments = request.attachments,
            enabled = capabilities.images,
            size = Files::size,
            read = Files::readAllBytes
        )
        if (request.attachments.isNotEmpty()) {
            LOG.info("Attached files sent to kiro-cli: ${request.attachments.size} (images inline: ${images.size})")
        }
        val started = TimeSource.Monotonic.markNow()
        val turnText = WorkThreadTurnInstructions.build(
            kind = request.kind,
            template = template,
            planFile = planFile,
            projectRoot = request.projectRoot,
            userText = if (request.kind == WorkThreadTurnKind.Plan) null else request.prompt,
            ideTools = ideServer != null,
            attachments = request.attachments.map { attachment -> attachment.path }
        )
        if (request.skillName != null) {
            LOG.info("Sent the turn with a leading Kiro skill command")
        }
        val stopReason = session.prompt(
            sessionId = sessionId,
            text = WorkThreadTurnInstructions.withSkillCommand(skillName = request.skillName, text = turnText),
            images = images
        )
        LOG.debug("The kiro-cli ${request.kind.name} turn ended after ${started.elapsedNow().inWholeMilliseconds} ms: $stopReason")
        // kiro-cli may title the session itself during the turn; keep the work thread's title.
        session.rename(sessionId = sessionId, title = opened.title)
        reportOtherChanges(before = before, request = request, planFile = planFile, state = state)
        finishTurn(request = request, planFile = planFile, state = state, active = active, stopReason = stopReason, sessionId = sessionId)
        return document
    }

    /** Writes the prompt section; false when the plan file could not be written. */
    private suspend fun startPlan(request: WorkThreadPlanRequest, planFile: Path, state: MutableStateFlow<WorkThreadPlanRun>): Boolean {
        val registry = WorkThreadRegistry.getInstance()
        try {
            val content = WorkThreadPlanFileContent.initial(
                prompt = request.prompt,
                attachments = request.attachments.map { attachment -> attachmentLabel(path = attachment.path, projectRoot = request.projectRoot) }
            )
            PlatformWorkThreadPlanFileWriter(project = project).write(path = planFile, content = content)
        } catch (exception: IOException) {
            LOG.warn("Could not write the work thread plan file", exception)
            fail(state = state, message = DiffyBundle.message("workThread.plan.run.writeFailed", planFileLabel(request = request)))
            return false
        }
        registry.updateKiroSession(worktreePath = request.worktreePath, kiroSessionId = null)
        LOG.info("Wrote the plan prompt")
        return true
    }

    /** [path] relative to [projectRoot] with `/` separators when it is inside it, else absolute. */
    private fun attachmentLabel(path: Path, projectRoot: Path): String {
        val root = projectRoot.toAbsolutePath().normalize()
        val absolute = path.toAbsolutePath().normalize()
        if (absolute.startsWith(root)) {
            return root.relativize(absolute).joinToString(separator = "/")
        }
        return absolute.toString()
    }

    /** A kiro-cli session of the turn: its id, its title, and whether it was created for this turn. */
    private data class OpenedSession(val sessionId: String, val title: String, val isNew: Boolean)

    /** A new session, stored on the work thread and titled with the next `<name>.plan…` title. */
    private suspend fun newSession(session: KiroAcpPlanSession, request: WorkThreadPlanRequest, mcpServers: List<AcpHttpMcpServer>): OpenedSession {
        val sessionId = session.newSession(cwd = request.projectRoot, mcpServers = mcpServers)
        WorkThreadRegistry.getInstance().updateKiroSession(worktreePath = request.worktreePath, kiroSessionId = sessionId)
        val title = nextSessionTitle(session = session, request = request, sessionId = sessionId)
        session.rename(sessionId = sessionId, title = title)
        return OpenedSession(sessionId = sessionId, title = title, isNew = true)
    }

    /**
     * Loads the work thread's stored session without showing its replay again; a new session when there is none or
     * kiro-cli cannot load it (the plan file carries the context).
     */
    private suspend fun continueSession(
        session: KiroAcpPlanSession,
        request: WorkThreadPlanRequest,
        active: ActiveRun,
        mcpServers: List<AcpHttpMcpServer>
    ): OpenedSession {
        val storedId = WorkThreadRegistry.getInstance().find(worktreePath = request.worktreePath)?.kiroSessionId
        if (storedId != null) {
            val started = TimeSource.Monotonic.markNow()
            val loaded = try {
                active.replaying = true
                session.loadSession(sessionId = storedId, cwd = request.projectRoot, mcpServers = mcpServers)
                true
            } catch (exception: AcpRequestException) {
                LOG.debug("The stored kiro-cli session could not be loaded (code ${exception.code}); starting a new one")
                false
            } finally {
                active.replaying = false
            }
            if (loaded) {
                LOG.debug("Loaded the work thread's kiro-cli session in ${started.elapsedNow().inWholeMilliseconds} ms")
                return OpenedSession(sessionId = storedId, title = sessionTitle(session = session, request = request, sessionId = storedId), isNew = false)
            }
        } else {
            LOG.debug("The work thread has no stored kiro-cli session; starting a new one")
        }
        return newSession(session = session, request = request, mcpServers = mcpServers)
    }

    /** The current title of [sessionId] when it is one of the work thread's plan titles; else it gets the next one. */
    private suspend fun sessionTitle(session: KiroAcpPlanSession, request: WorkThreadPlanRequest, sessionId: String): String {
        val sessions = session.listSessions(cwd = request.projectRoot)
        val current = sessions.firstOrNull { summary -> summary.sessionId == sessionId }?.title.orEmpty()
        if (WorkThreadSessionTitle.numberOf(title = current, workThreadName = request.workThreadName) != null) {
            return current
        }
        val others = sessions.filter { summary -> summary.sessionId != sessionId }.map { summary -> summary.title }
        val title = WorkThreadSessionTitle.nextTitle(existingTitles = others, workThreadName = request.workThreadName)
        session.rename(sessionId = sessionId, title = title)
        return title
    }

    /** Compacts the conversation before the turn; a refusal is noted in the transcript and the turn goes on. */
    private suspend fun compact(session: KiroAcpPlanSession, sessionId: String, request: WorkThreadPlanRequest, state: MutableStateFlow<WorkThreadPlanRun>) {
        state.update { run -> run.copy(status = WorkThreadPlanRunStatus.Compacting) }
        val compacted = session.compact(sessionId = sessionId)
        if (compacted) {
            LOG.info("Compacted the kiro-cli conversation before the ${request.kind.name} turn")
        } else {
            LOG.info("Could not compact the kiro-cli conversation before the ${request.kind.name} turn; continuing")
        }
        val text = DiffyBundle.message(if (compacted) "workThread.turn.compacted" else "workThread.turn.compactFailed")
        state.update { run -> run.copy(transcript = withNotice(run.transcript, text)) }
    }

    /** Sets the final status of a turn that ran to its end. */
    private fun finishTurn(
        request: WorkThreadPlanRequest,
        planFile: Path,
        state: MutableStateFlow<WorkThreadPlanRun>,
        active: ActiveRun,
        stopReason: String,
        sessionId: String
    ) {
        val content = readPlan(planFile = planFile)
        when {
            active.userCancelled -> {
                state.update { run ->
                    run.copy(status = WorkThreadPlanRunStatus.Idle, transcript = withNotice(run.transcript, stoppedText()))
                }
            }
            active.rejected -> {
                state.update { run ->
                    run.copy(status = WorkThreadPlanRunStatus.Rejected, errorMessage = DiffyBundle.message("workThread.plan.run.rejectedStatus"))
                }
            }
            request.kind == WorkThreadTurnKind.Plan -> {
                finishPlan(request = request, state = state, stopReason = stopReason, sessionId = sessionId, content = content)
            }
            stopReason != END_TURN -> {
                val key = if (request.kind == WorkThreadTurnKind.Implement) "workThread.implement.run.failed" else "workThread.clarify.run.failed"
                LOG.info("The work thread ${request.kind.name} turn ended with $stopReason")
                fail(state = state, message = DiffyBundle.message(key))
            }
            request.kind == WorkThreadTurnKind.Clarify -> {
                LOG.info("The work thread Clarify turn completed")
                state.update { run -> run.copy(status = WorkThreadPlanRunStatus.Completed, errorMessage = null) }
            }
            else -> {
                finishImplement(request = request, state = state, content = content)
            }
        }
    }

    private fun finishPlan(
        request: WorkThreadPlanRequest,
        state: MutableStateFlow<WorkThreadPlanRun>,
        stopReason: String,
        sessionId: String,
        content: String?
    ) {
        val hasPlan = content != null && WorkThreadPlanFileContent.hasPlan(content = content)
        if (stopReason == END_TURN && hasPlan) {
            WorkThreadRegistry.getInstance().updateKiroSession(worktreePath = request.worktreePath, kiroSessionId = sessionId)
            LOG.info("The work thread plan was written")
            state.update { run -> run.copy(status = WorkThreadPlanRunStatus.Completed, errorMessage = null) }
            return
        }
        state.update { run ->
            run.copy(
                status = WorkThreadPlanRunStatus.NoPlanWritten,
                errorMessage = DiffyBundle.message("workThread.plan.run.noPlan", planFileLabel(request = request))
            )
        }
    }

    /** Implemented when no unchecked step is left in the plan (an unreadable plan counts as none), else partly. */
    private fun finishImplement(request: WorkThreadPlanRequest, state: MutableStateFlow<WorkThreadPlanRun>, content: String?) {
        val remaining = content?.let { text -> WorkThreadPlanFileContent.uncheckedSteps(content = text) } ?: 0
        if (remaining == 0) {
            LOG.info("The work thread plan was implemented")
            state.update { run -> run.copy(status = WorkThreadPlanRunStatus.Completed, errorMessage = null, remainingSteps = null) }
            return
        }
        LOG.info("The work thread plan was partly implemented ($remaining steps left)")
        state.update { run -> run.copy(status = WorkThreadPlanRunStatus.PartlyImplemented, errorMessage = null, remainingSteps = remaining) }
    }

    /** Hides the files-changed box of [worktreePath], after its changes were reverted. */
    fun clearBuildChanges(worktreePath: Path) {
        stateFor(key = keyOf(worktreePath = worktreePath)).update { run -> run.copy(buildChanges = null) }
        LOG.debug("Cleared the build changes of a work thread")
    }

    /**
     * Snapshots the git repositories of [projectRoot] before an Implement turn. Best effort: a failure only logs, and the
     * turn then shows no files-changed box.
     */
    private suspend fun snapshotBuild(projectRoot: Path): List<BuildBaseline> {
        return try {
            if (!ProjectLevelVcsManager.getInstance(project).hasActiveVcss()) {
                LOG.debug("No VCS in this project; the build changes are not recorded")
                return emptyList()
            }
            saveAllDocuments()
            val roots = GitRepositoryManager.getInstance(project).repositories.map { repository -> repository.root.toNioPath() }
            val baselines = BuildChangesRecorder.production().capture(
                repositoryRoots = buildRepositoryRoots(projectRoot = projectRoot, repositoryRoots = roots)
            )
            LOG.info("Snapshotted ${baselines.size} git repositories before the build")
            baselines
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            LOG.debug("Could not snapshot the repositories before the build", exception)
            emptyList()
        }
    }

    /** Lists the files the Implement turn changed in [state]'s run, from the baselines [snapshotBuild] took. */
    private suspend fun reportBuildChanges(request: WorkThreadPlanRequest, planFile: Path, state: MutableStateFlow<WorkThreadPlanRun>, active: ActiveRun) {
        val baselines = active.buildBaselines
        if (baselines.isEmpty() || project.isDisposed) {
            return
        }
        try {
            saveAllDocuments()
            val changes = BuildChangesRecorder.production().compare(
                baselines = baselines,
                projectRoot = request.projectRoot,
                planFile = planFile
            )
            LOG.info("The build changed ${changes?.files?.size ?: 0} files")
            state.update { run -> run.copy(buildChanges = changes) }
        } catch (exception: Exception) {
            LOG.debug("Could not compare the repositories after the build", exception)
        }
    }

    /** Saves open editors, so the git snapshots see what kiro-cli wrote through the IDE's documents. */
    private suspend fun saveAllDocuments() {
        withContext(Dispatchers.EDT) {
            WriteIntentReadAction.run { FileDocumentManager.getInstance().saveAllDocuments() }
        }
    }

    /** Refreshes the work tree on disk and the change list so the files an Implement turn changed show up. */
    private suspend fun refreshProject(projectRoot: Path) {
        val root = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(projectRoot) ?: return
        VfsUtil.markDirtyAndRefresh(false, true, false, root)
        if (!project.isDisposed) {
            VcsDirtyScopeManager.getInstance(project).markEverythingDirty()
        }
    }

    private fun answerRequest(method: String, params: JsonObject?, planFile: Path, state: MutableStateFlow<WorkThreadPlanRun>, active: ActiveRun): JsonObject? {
        if (method != REQUEST_PERMISSION) {
            LOG.debug("kiro-cli asked for $method, which Diffy does not offer")
            return null
        }
        val decision: KiroPermissionDecision = when {
            active.timedOut -> KiroPermissionPolicy.rejectAll(params = params)
            active.kind == WorkThreadTurnKind.Implement -> KiroPermissionPolicy.acceptAll(params = params)
            else -> KiroPermissionPolicy.decide(params = params, allowedFile = planFile)
        }
        if (decision.rejectedPaths.isNotEmpty()) {
            active.rejected = true
            LOG.info("Rejected kiro-cli changes to ${decision.rejectedPaths.size} files outside the plan")
            val text = DiffyBundle.message("workThread.plan.run.rejected", decision.rejectedPaths.joinToString(separator = ", "))
            state.update { run -> run.copy(transcript = withNotice(run.transcript, text)) }
        }
        return buildJsonObject {
            putJsonObject(key = "outcome") {
                val optionId = decision.optionId
                if (optionId == null) {
                    put(key = "outcome", value = "cancelled")
                } else {
                    put(key = "outcome", value = "selected")
                    put(key = "optionId", value = optionId)
                }
            }
        }
    }

    private suspend fun reportOtherChanges(
        before: Map<String, String>?,
        request: WorkThreadPlanRequest,
        planFile: Path,
        state: MutableStateFlow<WorkThreadPlanRun>
    ) {
        if (before == null) {
            return
        }
        val after = changedFilesSnapshot(projectRoot = request.projectRoot) ?: return
        val changed = ChangedFilesComparison.changedOutsidePlan(before = before, after = after, planFile = planFile, projectRoot = request.projectRoot)
        if (changed.isEmpty()) {
            return
        }
        LOG.info("kiro-cli changed ${changed.size} files outside the plan during the ${request.kind.name} turn")
        val text = DiffyBundle.message("workThread.plan.run.otherFilesChanged", changed.joinToString(separator = ", "))
        state.update { run -> run.copy(transcript = withNotice(run.transcript, text)) }
    }

    /**
     * The project's changed and unversioned files with a fingerprint of each, after the change list caught up with
     * the disk; null when the project has no VCS or the change list did not update within a minute.
     */
    private suspend fun changedFilesSnapshot(projectRoot: Path): Map<String, String>? {
        if (!ProjectLevelVcsManager.getInstance(project).hasActiveVcss()) {
            LOG.debug("No VCS in this project; the changed-files check is skipped")
            return null
        }
        val root = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(projectRoot) ?: return null
        VfsUtil.markDirtyAndRefresh(false, true, false, root)
        VcsDirtyScopeManager.getInstance(project).markEverythingDirty()
        val manager = ChangeListManager.getInstance(project)
        val updated = withTimeoutOrNull(CHANGE_LIST_WAIT) {
            suspendCancellableCoroutine { continuation ->
                manager.invokeAfterUpdate(false) {
                    if (continuation.isActive) {
                        continuation.resume(Unit)
                    }
                }
            }
        }
        if (updated == null) {
            LOG.debug("The change list did not update in time; the changed-files check is skipped")
            return null
        }
        return readAction {
            val snapshot = mutableMapOf<String, String>()
            manager.allChanges.forEach { change ->
                val file = (change.afterRevision ?: change.beforeRevision)?.file ?: return@forEach
                snapshot[file.path] = "${change.type}:${file.ioFile.lastModified()}"
            }
            manager.unversionedFilesPaths.forEach { file -> snapshot[file.path] = "UNVERSIONED:${file.ioFile.lastModified()}" }
            snapshot
        }
    }

    private suspend fun markReadOnly(planFile: Path): Document? {
        val document = findDocument(planFile = planFile) ?: return null
        withContext(Dispatchers.EDT) { document.setReadOnly(true) }
        return document
    }

    private suspend fun findDocument(planFile: Path): Document? {
        val file = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(planFile) ?: return null
        return readAction { FileDocumentManager.getInstance().getDocument(file) }
    }

    /** Makes the plan editable again and loads what kiro-cli wrote. */
    private suspend fun releaseReadOnly(document: Document?, planFile: Path) {
        val file = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(planFile)
        if (file != null) {
            VfsUtil.markDirtyAndRefresh(false, false, false, file)
        }
        if (document != null) {
            withContext(Dispatchers.EDT) { document.setReadOnly(false) }
        }
    }

    /** [run] with [event]; [displayFor] maps a replayed user message to its text, null for a live turn. */
    private fun withEvent(run: WorkThreadPlanRun, event: KiroAgentEvent, displayFor: ((String) -> String)?): WorkThreadPlanRun {
        if (event is KiroAgentEvent.TurnCompleted) {
            val credits = event.credits ?: run.credits
            val elapsedMillis = event.elapsedMillis ?: run.elapsedMillis
            val turns = run.turns.dropLast(1) + listOfNotNull(run.turns.lastOrNull()?.copy(credits = credits, elapsedMillis = elapsedMillis))
            return run.copy(credits = credits, elapsedMillis = elapsedMillis, turns = turns)
        }
        val transcript = if (displayFor == null) {
            KiroTranscriptReducer.reduce(transcript = run.transcript, event = event)
        } else {
            KiroTranscriptReducer.reduceReplay(transcript = run.transcript, event = event, displayFor = displayFor)
        }
        return run.copy(transcript = transcript)
    }

    /** What a live turn's prompt shows: the plan prompt or the user's text, or a label for an automatic turn. */
    private fun promptLabel(request: WorkThreadPlanRequest): String {
        if (request.isAutomatic) {
            return automaticLabel(kind = request.kind)
        }
        return request.prompt.trim()
    }

    private fun automaticLabel(kind: WorkThreadTurnKind): String {
        return when (kind) {
            WorkThreadTurnKind.Plan -> DiffyBundle.message("workThread.plan.promptPlaceholder")
            WorkThreadTurnKind.Clarify -> DiffyBundle.message("workThread.turn.clarify")
            WorkThreadTurnKind.Implement -> DiffyBundle.message("workThread.turn.implement")
        }
    }

    /** What a replayed user message shows: the plan prompt from the plan file, the user's text, or an automatic label. */
    private fun replayedText(sentText: String, planPrompt: String): String {
        return when (val display = WorkThreadTurnInstructions.replayDisplay(sentText = sentText)) {
            TurnDisplay.PlanPrompt -> planPrompt
            is TurnDisplay.Automatic -> automaticLabel(kind = display.kind)
            is TurnDisplay.UserText -> display.text
        }
    }

    /** One summary per replayed prompt, with the kind read from the text kiro-cli replayed; replays carry no credits. */
    private fun replayedTurns(transcript: KiroTranscript): List<WorkThreadTurnSummary> {
        return transcript.items.filterIsInstance<KiroTranscriptItem.UserPrompt>().map { prompt ->
            val kind = when (val display = prompt.sentText?.let { sent -> WorkThreadTurnInstructions.replayDisplay(sentText = sent) }) {
                null, TurnDisplay.PlanPrompt -> WorkThreadTurnKind.Plan
                is TurnDisplay.Automatic -> display.kind
                is TurnDisplay.UserText -> display.kind
            }
            WorkThreadTurnSummary(kind = kind, startedAt = null)
        }
    }

    private fun withNotice(transcript: KiroTranscript, text: String): KiroTranscript {
        return KiroTranscript(items = transcript.items + KiroTranscriptItem.Notice(text = text, isError = false))
    }

    private fun fail(state: MutableStateFlow<WorkThreadPlanRun>, message: String) {
        state.update { run -> run.copy(status = WorkThreadPlanRunStatus.Failed, errorMessage = message) }
    }

    private fun stoppedText(): String {
        return DiffyBundle.message("workThread.plan.run.stopped")
    }

    private fun planFileLabel(request: WorkThreadPlanRequest): String {
        return WorkThreadPlanFile.label(workThreadName = request.workThreadName, planFileName = request.planFileName)
    }

    /**
     * Writes the start of an Implement build into the plan's Metadata section, while the plan is still editable.
     * Best effort: a missing file or a failed write only logs and lets the turn run.
     */
    private suspend fun recordBuildStart(planFile: Path, active: ActiveRun) {
        val content = readPlan(planFile = planFile)
        if (content == null) {
            LOG.info("The plan file is missing; the build start was not recorded")
            return
        }
        val dateTime = SpecyPlanBuildMetadata.formatDateTime(
            instant = Clock.System.now(),
            timeZone = TimeZoneContext.System.currentTimeZone()
        )
        try {
            val updated = SpecyPlanBuildMetadata.withStarted(content = content, dateTime = dateTime)
            if (updated != content) {
                PlatformWorkThreadPlanFileWriter(project = project).write(path = planFile, content = updated)
            }
            active.buildStartedAt = dateTime
            LOG.info("Recorded the build start in the plan")
        } catch (exception: IOException) {
            LOG.warn("Could not record the build start in the plan", exception)
            return
        }
        updatePlanNotifications(planFile = planFile)
    }

    /**
     * When an Implement build ended [WorkThreadPlanRunStatus.Completed], writes its end into the plan's Metadata
     * section; other outcomes leave the open "started" line as history. Then refreshes the plan's editor stripe.
     */
    private suspend fun recordBuildEnd(planFile: Path, active: ActiveRun, status: WorkThreadPlanRunStatus) {
        val startedAt = active.buildStartedAt ?: return
        if (project.isDisposed) {
            return
        }
        if (status == WorkThreadPlanRunStatus.Completed) {
            val content = readPlan(planFile = planFile)
            if (content == null) {
                LOG.info("The plan file is missing; the build end was not recorded")
            } else {
                val dateTime = SpecyPlanBuildMetadata.formatDateTime(
                    instant = Clock.System.now(),
                    timeZone = TimeZoneContext.System.currentTimeZone()
                )
                try {
                    val updated = SpecyPlanBuildMetadata.withEnded(
                        content = content,
                        dateTime = dateTime,
                        startedAt = startedAt
                    )
                    if (updated != content) {
                        PlatformWorkThreadPlanFileWriter(project = project).write(path = planFile, content = updated)
                    }
                    LOG.info("Recorded the build end in the plan")
                } catch (exception: IOException) {
                    LOG.warn("Could not record the build end in the plan", exception)
                }
            }
        }
        active.buildStartedAt = null
        updatePlanNotifications(planFile = planFile)
    }

    private suspend fun updatePlanNotifications(planFile: Path) {
        val file = withContext(Dispatchers.IO) {
            LocalFileSystem.getInstance().refreshAndFindFileByNioFile(planFile)
        }
        if (file != null && !project.isDisposed) {
            EditorNotifications.getInstance(project).updateNotifications(file)
            LOG.debug("Refreshed the build stripe of the work thread plan")
        }
    }

    private fun readPlan(planFile: Path): String? {
        return try {
            if (Files.isRegularFile(planFile)) Files.readString(planFile) else null
        } catch (exception: IOException) {
            LOG.debug("Could not read the work thread plan file", exception)
            null
        }
    }

    private fun clientVersion(): String {
        return DiffyBuildInfo.version() ?: "unknown"
    }

    private fun stateFor(key: String): MutableStateFlow<WorkThreadPlanRun> {
        return runs.computeIfAbsent(key) { MutableStateFlow(WorkThreadPlanRun()) }
    }

    private fun keyOf(worktreePath: Path): String {
        return WorkThreadRecordCodec.normalizedPathText(path = worktreePath)
    }

    companion object {
        private val LOG = logger<DiffyWorkThreadPlanRunService>()
        private const val SESSION_UPDATE = "session/update"
        private const val REQUEST_PERMISSION = "session/request_permission"
        private const val END_TURN = "end_turn"
        private val PLAN_TIME_LIMIT = 30.minutes
        private val IMPLEMENT_TIME_LIMIT = 120.minutes
        private val STOP_GRACE = 10.seconds
        private val CANCEL_DELIVERY_DELAY = 2.seconds
        private val CHANGE_LIST_WAIT = 60.seconds

        fun getInstance(project: Project): DiffyWorkThreadPlanRunService {
            return project.service()
        }
    }
}