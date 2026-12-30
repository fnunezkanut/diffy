@file:Suppress("ktlint:standard:function-naming")

package com.github.fnunezkanut.bbcloud.ui.specy

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.github.fnunezkanut.bbcloud.kiro.KiroSkillCatalog
import com.github.fnunezkanut.bbcloud.ui.workthread.BuildChangesBox
import com.github.fnunezkanut.bbcloud.ui.workthread.ClarifyAnswersFormat
import com.github.fnunezkanut.bbcloud.ui.workthread.ImplementPlanButton
import com.github.fnunezkanut.bbcloud.ui.workthread.KiroPlanPrompt
import com.github.fnunezkanut.bbcloud.ui.workthread.KiroTranscriptView
import com.github.fnunezkanut.bbcloud.ui.workthread.SkillSuggestions
import com.github.fnunezkanut.bbcloud.ui.workthread.WorkThreadPlanUiState
import com.github.fnunezkanut.bbcloud.workthread.WorkThreadPlanRunStatus
import org.jetbrains.jewel.ui.component.VerticallyScrollableContainer

/**
 * The plan page of the Specy panel, laid out like the JetBrains Air chat: the kiro-cli transcript scrolls in the space
 * above the bottom part, which is the prompt, or the Stop kiro-cli button while kiro-cli works. Once a plan is written, the full-width Build Plan button shows
 * above the prompt, with the primary Clarify button ([SpecyClarifyButton]) above it while kiro-cli waits for answers
 * to questions that parsed; once every step is checked, a Commit Changes button takes its place in a git project
 * ([SpecyCommitChangesButton]) and opens the Visual Git commit view. While the page has no turn, its top lists the plan files to continue ([SpecySessionsHeader]). Once the page shows a plan or a
 * turn, the full-width Start New Plan button sits at the very top ([SpecyStartNewPlanButton]). While kiro-cli is not
 * logged in to Kiro, the login banner ([SpecyKiroLoginBanner]) sits above everything and sending is disabled. After a
 * build changed files, the files-changed box ([BuildChangesBox]) sits above the buttons and the prompt. The prompt takes
 * keyboard focus when it appears and when Specy becomes the active tool window, as long as Specy is active.
 */
@Composable
internal fun ColumnScope.SpecyPlanPage(state: WorkThreadPlanUiState, session: SpecyWorkThreadSession) {
    val promptState = remember { TextFieldState() }
    val skillSuggestions = remember(session) {
        SkillSuggestions(loadSkills = { KiroSkillCatalog.loadForCurrentUser(projectRoot = session.projectRootPath) })
    }
    val skillScope = rememberCoroutineScope()
    LaunchedEffect(skillSuggestions) {
        // Reads the skills once so the placeholder can mention `/`; every new `/` reads them again.
        skillSuggestions.refresh(coroutineScope = skillScope)
    }
    val onClarify: (String) -> Unit = { source ->
        session.clarify(source = source) { answers ->
            val text = ClarifyAnswersFormat.format(answers = answers, earlierText = promptState.text.toString())
            promptState.setTextAndPlaceCursorAtEnd(text)
        }
    }
    val transcriptScroll = rememberScrollState()
    // Follows new output while the user is at the bottom; scrolling up stops that until they scroll back down.
    var stickToBottom by remember { mutableStateOf(true) }
    // Keyed on the turn count too, so consecutive turns of different kinds both clear the prompt.
    LaunchedEffect(state.run.status, state.run.turns.size) {
        if (state.run.status == WorkThreadPlanRunStatus.Starting) {
            promptState.clearText()
            stickToBottom = true
        }
    }
    LaunchedEffect(transcriptScroll) {
        snapshotFlow { transcriptScroll.isScrollInProgress }.collect { inProgress ->
            if (!inProgress) {
                stickToBottom = transcriptScroll.maxValue - transcriptScroll.value < AUTO_SCROLL_SLACK_PX
            }
        }
    }
    LaunchedEffect(transcriptScroll) {
        snapshotFlow { transcriptScroll.maxValue }.collect { maxValue ->
            if (stickToBottom) {
                transcriptScroll.scrollTo(maxValue)
            }
        }
    }
    if (state.isKiroNotLoggedIn) {
        SpecyKiroLoginBanner(
            onCopyCommand = { session.copyKiroLoginCommand() },
            onOpenDocs = { session.openKiroLoginDocs() },
            onCheckAgain = { session.checkKiroLoginAgain() },
            modifier = Modifier.padding(end = HEADER_END_PADDING)
        )
    }
    if (!state.isNewPlan) {
        SpecyStartNewPlanButton(
            enabled = !state.isRunning,
            onClick = { session.startNewPlan() },
            modifier = Modifier.padding(end = HEADER_END_PADDING)
        )
    }
    if (state.showSessionsHeader) {
        SpecySessionsHeader(
            plans = state.existingPlans.orEmpty(),
            currentPlanFileName = state.currentPlanFileName,
            enabled = !state.isRunning,
            onOpen = { entry -> session.switchTo(entry = entry) },
            onDelete = { entry -> session.delete(entry = entry) },
            modifier = Modifier.padding(end = HEADER_END_PADDING)
        )
    }
    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
        VerticallyScrollableContainer(scrollState = transcriptScroll, modifier = Modifier.fillMaxSize()) {
            KiroTranscriptView(
                run = state.run,
                projectRoot = session.projectRootPath,
                planFileLabel = session.planFileLabel,
                canRetry = state.canRetry,
                onOpenFile = { path -> session.openFile(path = path) },
                onRetry = { session.retry() },
                canOpenPlan = state.canOpenPlan,
                onOpenPlan = { session.openPlan() },
                planOpenInEditor = state.planOpenInEditor,
                modifier = Modifier.padding(end = 12.dp),
                onClarify = if (state.showClarifyButton) ({ onClarify("reply link") }) else null
            )
        }
    }
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        state.run.buildChanges?.takeIf { state.showBuildChanges }?.let { changes ->
            BuildChangesBox(
                changes = changes,
                onOpenFile = { index -> session.openBuildChange(index = index) },
                onRevert = { session.revertBuild() }
            )
        }
        if (state.showClarifyButton) {
            SpecyClarifyButton(onClick = { onClarify("button") })
        }
        if (state.showImplementButton) {
            ImplementPlanButton(
                continuing = state.isContinuingImplementation,
                primary = state.isImplementButtonPrimary,
                onClick = { session.implementPlan(text = promptState.text.toString()) }
            )
        }
        if (state.showCommitChangesButton) {
            SpecyCommitChangesButton(onClick = { session.commitChanges() })
        }
        KiroPlanPrompt(
            state = state,
            promptState = promptState,
            onSend = { control -> session.send(text = promptState.text.toString(), control = control) },
            onStop = { session.stop() },
            onSelectModel = { modelId -> session.viewModel.selectModel(modelId = modelId) },
            onSelectEffort = { level -> session.viewModel.selectEffort(level = level) },
            onSetMemoryReflection = { enabled -> session.viewModel.setMemoryReflection(enabled = enabled) },
            onRetryOptions = { session.retryKiroOptions() },
            onAddFiles = { paths, source -> session.viewModel.addAttachments(paths = paths, source = source) },
            onRemoveAttachment = { path -> session.viewModel.removeAttachment(path = path) },
            skillSuggestions = skillSuggestions,
            canTakeFocus = { session.isSpecyActiveToolWindow() },
            focusRequests = session.promptFocusRequests
        )
    }
}

private const val AUTO_SCROLL_SLACK_PX = 48
private val HEADER_END_PADDING: Dp = 12.dp