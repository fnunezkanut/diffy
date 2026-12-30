package com.github.fnunezkanut.bbcloud.ui.workthread

import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.kiro.KiroCliLoginStatus
import com.github.fnunezkanut.bbcloud.kiro.KiroCliModel
import com.github.fnunezkanut.bbcloud.kiro.KiroCliSessionOptionsState
import com.github.fnunezkanut.bbcloud.kiro.KiroCliStatus
import com.github.fnunezkanut.bbcloud.workthread.SpecyPlanEntry
import com.github.fnunezkanut.bbcloud.workthread.SpecyPromptAttachment
import com.github.fnunezkanut.bbcloud.workthread.SpecyPromptAttachmentPolicy
import com.github.fnunezkanut.bbcloud.workthread.WorkThreadPlanFileContent
import com.github.fnunezkanut.bbcloud.workthread.WorkThreadPlanRequest
import com.github.fnunezkanut.bbcloud.workthread.WorkThreadPlanRun
import com.github.fnunezkanut.bbcloud.workthread.WorkThreadPlanRunStatus
import com.github.fnunezkanut.bbcloud.workthread.WorkThreadRecord
import com.github.fnunezkanut.bbcloud.workthread.WorkThreadTurnKind
import com.intellij.openapi.diagnostic.logger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.nio.file.Files
import java.nio.file.Path

/**
 * The view model of a project's Specy plan: its record (null until the first prompt), whether the plan file holds a
 * plan, the kiro-cli model, effort and memory reflection choices of the prompt, and the plan's kiro-cli turns. The
 * prompt sends a Plan, Clarify or Implement turn depending on [WorkThreadPlanUiState.promptPurpose], and the Implement
 * button an Implement turn.
 */
class WorkThreadPlanViewModel(private val projectRoot: Path) {
    private val mutableState = MutableStateFlow(WorkThreadPlanUiState())

    // The user picked a model, effort or memory setting in this tab; saved choices no longer apply.
    private var userChoseOptions = false
    private var savedChoicesApplied = false

    // Choices to preselect while there is no record yet, for example those of the plan before New Plan.
    private var seededChoices: WorkThreadRecord? = null

    val state: StateFlow<WorkThreadPlanUiState> = mutableState.asStateFlow()

    /** Takes the latest [record] (called again whenever the registry changes); null before the first prompt. */
    fun showRecord(record: WorkThreadRecord?) {
        mutableState.update { current -> current.copy(record = record) }
        applySavedChoices()
    }

    /**
     * Preselects the kiro-cli choices of [previous] (the plan shown before) until this plan has a record of its own,
     * so New Plan and deleting the current plan keep the user's model, effort and memory reflection.
     */
    fun seedChoices(previous: WorkThreadRecord?) {
        if (previous == null) {
            return
        }
        seededChoices = previous
        applySavedChoices()
    }

    /** Whether [text] can be sent now; checked before the first prompt creates the plan's record. */
    fun canSubmit(text: String): Boolean {
        return text.isNotBlank() && mutableState.value.canSend
    }

    /**
     * Takes the plan file's text (null when it does not exist); Clarify and Build Plan unlock once it holds a plan. The
     * step counts and the number of open questions follow the file.
     */
    fun onPlanFileContent(content: String?) {
        val written = content != null && WorkThreadPlanFileContent.hasPlan(content = content)
        val steps = if (content != null && written) {
            WorkThreadPlanFileContent.steps(content = content)
        } else {
            null
        }
        val openQuestions = if (content != null && written) WorkThreadPlanFileContent.openQuestions(content = content) else null
        val questions = if (content != null && written) WorkThreadPlanFileContent.openQuestionList(content = content) else emptyList()
        if (mutableState.value.planOpenQuestions != openQuestions) {
            LOG.debug("Work thread plan open questions: $openQuestions")
        }
        mutableState.update { current ->
            when {
                current.planWritten == written &&
                    current.planStepsTotal == steps?.total &&
                    current.planStepsRemaining == steps?.unchecked &&
                    current.planOpenQuestions == openQuestions &&
                    current.planQuestions == questions -> {
                    current
                }
                // A running Plan or Clarify turn owns planWritten; only its step count follows the file.
                current.isRunning && written -> {
                    current.copy(
                        planStepsTotal = steps?.total,
                        planStepsRemaining = steps?.unchecked,
                        planOpenQuestions = openQuestions,
                        planQuestions = questions
                    )
                }
                else -> {
                    LOG.debug("Work thread plan written: $written")
                    current.copy(
                        planWritten = written,
                        planStepsTotal = steps?.total,
                        planStepsRemaining = steps?.unchecked,
                        planOpenQuestions = openQuestions,
                        planQuestions = questions
                    )
                }
            }
        }
    }

    /** Tracks whether the current plan file is open in an editor, without emitting unchanged state. */
    fun onPlanOpenInEditor(open: Boolean) {
        mutableState.update { current ->
            if (current.planOpenInEditor == open) current else current.copy(planOpenInEditor = open)
        }
    }

    /** Takes the plan files of `.agents/plans/`, newest first; an unchanged list changes nothing. */
    fun onExistingPlans(plans: List<SpecyPlanEntry>) {
        mutableState.update { current -> if (current.existingPlans == plans) current else current.copy(existingPlans = plans) }
    }

    fun onKiroCliStatus(status: KiroCliStatus) {
        mutableState.update { current -> current.copy(kiroCliVersion = (status as? KiroCliStatus.Found)?.version) }
    }

    fun onKiroLogin(status: KiroCliLoginStatus) {
        mutableState.update { current -> current.copy(kiroLogin = status) }
    }

    /** Whether the project has a git repository, for Commit Changes. */
    fun onGitRepositories(present: Boolean) {
        mutableState.update { current -> current.copy(hasGitRepository = present) }
    }

    /**
     * Takes the work thread's turns. A new Plan turn clears the written plan, and a completed Plan turn marks it written;
     * Clarify and Implement turns leave that to the plan file.
     */
    fun onRun(run: WorkThreadPlanRun) {
        mutableState.update { current ->
            val previous = current.run.status
            val isPlan = run.kind == WorkThreadTurnKind.Plan
            when {
                isPlan && run.status == WorkThreadPlanRunStatus.Starting && previous != WorkThreadPlanRunStatus.Starting -> {
                    current.copy(run = run, planWritten = false)
                }
                isPlan && run.status == WorkThreadPlanRunStatus.Completed && previous in LIVE_STATUSES -> {
                    LOG.info("The work thread plan was written")
                    current.copy(run = run, planWritten = true)
                }
                else -> {
                    current.copy(run = run)
                }
            }
        }
    }

    /**
     * The request for [text] of the current kind (Plan, a Clarify answer or Implement instructions), or null when it
     * cannot be sent now or there is no record yet; remembers it for "Try again". [skillName] is the Kiro skill the
     * text starts with, sent as a leading slash command.
     */
    fun submitPrompt(text: String, attachments: List<SpecyPromptAttachment> = emptyList(), skillName: String? = null): WorkThreadPlanRequest? {
        val current = mutableState.value
        if (!canSubmit(text = text)) {
            return null
        }
        val request = requestFor(state = current, kind = current.promptPurpose, text = text, attachments = attachments, skillName = skillName)
        return remember(request = request)
    }

    /**
     * The Implement button's request, with the prompt's [text] as extra instructions (blank: an automatic Implement
     * turn), or null when the button is not offered now. [skillName] is the Kiro skill the text starts with.
     */
    fun implementRequest(text: String, attachments: List<SpecyPromptAttachment> = emptyList(), skillName: String? = null): WorkThreadPlanRequest? {
        val current = mutableState.value
        if (!current.canSend || !current.showImplementButton) {
            return null
        }
        val request = requestFor(
            state = current,
            kind = WorkThreadTurnKind.Implement,
            text = text.trim(),
            attachments = attachments,
            skillName = skillName
        )
        return remember(request = request)
    }

    /** Adds [paths] to the prompt box ([source] names the control, for the log); skipped files show a notice. */
    fun addAttachments(paths: List<Path>, source: String) {
        if (mutableState.value.isRunning) {
            return
        }
        val result = SpecyPromptAttachmentPolicy.accept(
            current = mutableState.value.attachments,
            candidates = paths,
            isRegularFile = { Files.isRegularFile(it) }
        )
        LOG.info("User added ${result.accepted.size} files to the Specy prompt with the $source")
        val notice = if (result.skipped > 0) {
            DiffyBundle.message("workThread.plan.attach.skipped", SpecyPromptAttachmentPolicy.MAX_ATTACHMENTS)
        } else {
            null
        }
        mutableState.update { current ->
            current.copy(attachments = current.attachments + result.accepted, attachmentNotice = notice)
        }
    }

    /** Removes [path] from the files added to the prompt box. */
    fun removeAttachment(path: Path) {
        LOG.info("User removed a file from the Specy prompt")
        mutableState.update { current ->
            current.copy(attachments = current.attachments.filterNot { it == path }, attachmentNotice = null)
        }
    }

    fun clearAttachmentNotice() {
        mutableState.update { current -> current.copy(attachmentNotice = null) }
    }

    /** The last request again, for "Try again"; null while it cannot be sent. */
    fun retryRequest(): WorkThreadPlanRequest? {
        val current = mutableState.value
        return current.lastRequest?.takeIf { current.canSend }
    }

    private fun remember(request: WorkThreadPlanRequest?): WorkThreadPlanRequest? {
        if (request != null) {
            mutableState.update { latest -> latest.copy(lastRequest = request, attachments = emptyList(), attachmentNotice = null) }
        }
        return request
    }

    private fun requestFor(
        state: WorkThreadPlanUiState,
        kind: WorkThreadTurnKind,
        text: String,
        attachments: List<SpecyPromptAttachment>,
        skillName: String?
    ): WorkThreadPlanRequest? {
        val record = state.record ?: return null
        return WorkThreadPlanRequest(
            worktreePath = record.worktreePath,
            projectRoot = projectRoot,
            workThreadName = record.name,
            prompt = text,
            modelId = state.selectedModelId,
            effort = state.selectedEffort,
            memoryReflection = state.memoryReflection,
            saveChoices = !state.isFallbackOptions,
            kind = kind,
            planFileName = record.planFileName,
            attachments = attachments,
            skillName = skillName
        )
    }

    /** Takes the `kiro-cli` options; the first loaded options pick the saved or default model, effort and memory. */
    fun onKiroOptions(options: KiroCliSessionOptionsState) {
        mutableState.update { current ->
            val loaded = options as? KiroCliSessionOptionsState.Loaded
            if (loaded == null) {
                return@update current.copy(kiroOptions = options)
            }
            val models = loaded.options.models
            val keptModel = models.firstOrNull { model -> model.id == current.selectedModelId }
            if (keptModel != null) {
                return@update current.copy(
                    kiroOptions = options,
                    selectedEffort = effortFor(model = keptModel, wanted = current.selectedEffort),
                    memoryReflection = if (loaded.options.memoryReflection == null) null else current.memoryReflection ?: loaded.options.memoryReflection
                )
            }
            val model = models.firstOrNull { candidate -> candidate.id == loaded.options.defaultModelId } ?: models.first()
            current.copy(
                kiroOptions = options,
                selectedModelId = model.id,
                selectedEffort = effortFor(model = model, wanted = null),
                memoryReflection = loaded.options.memoryReflection
            )
        }
        applySavedChoices()
    }

    /** Selects the model [modelId], keeping the effort when the new model offers it and else using its default. */
    fun selectModel(modelId: String) {
        val model = mutableState.value.models.firstOrNull { candidate -> candidate.id == modelId } ?: return
        LOG.info("User selected the kiro-cli model ${model.id}")
        userChoseOptions = true
        mutableState.update { current ->
            current.copy(selectedModelId = model.id, selectedEffort = effortFor(model = model, wanted = current.selectedEffort))
        }
    }

    /** Selects the effort [level]; ignored when the selected model does not offer it. */
    fun selectEffort(level: String) {
        val model = mutableState.value.selectedModel ?: return
        if (level !in model.effortLevels) {
            return
        }
        LOG.info("User selected the kiro-cli effort $level")
        userChoseOptions = true
        mutableState.update { current -> current.copy(selectedEffort = level) }
    }

    /** Turns memory reflection on or off; ignored when `kiro-cli` has no such option. */
    fun setMemoryReflection(enabled: Boolean) {
        if (mutableState.value.memoryReflection == null) {
            return
        }
        LOG.info("User turned kiro-cli memory reflection ${if (enabled) "on" else "off"}")
        userChoseOptions = true
        mutableState.update { current -> current.copy(memoryReflection = enabled) }
    }

    /** Once both the record and the options are known, preselects the record's saved choices that are still offered. */
    private fun applySavedChoices() {
        val current = mutableState.value
        val record = current.record ?: seededChoices ?: return
        // The `auto` fallback offers none of the saved models; wait for the real list so the saved choices still apply.
        if (savedChoicesApplied || userChoseOptions || current.kiroOptions !is KiroCliSessionOptionsState.Loaded || current.isFallbackOptions) {
            return
        }
        savedChoicesApplied = true
        val savedModel = current.models.firstOrNull { model -> model.id == record.kiroModelId }
        mutableState.update { latest ->
            val model = savedModel ?: latest.selectedModel ?: return@update latest
            latest.copy(
                selectedModelId = model.id,
                selectedEffort = effortFor(model = model, wanted = record.kiroEffort ?: latest.selectedEffort),
                memoryReflection = if (latest.memoryReflection == null) null else record.kiroMemoryReflection ?: latest.memoryReflection
            )
        }
    }

    private fun effortFor(model: KiroCliModel, wanted: String?): String? {
        if (model.effortLevels.isEmpty()) {
            return null
        }
        if (wanted != null && wanted in model.effortLevels) {
            return wanted
        }
        return model.defaultEffort ?: model.effortLevels.first()
    }

    companion object {
        private val LOG = logger<WorkThreadPlanViewModel>()
        private val LIVE_STATUSES = setOf(WorkThreadPlanRunStatus.Starting, WorkThreadPlanRunStatus.Running)
    }
}