@file:Suppress("ktlint:standard:function-naming")

package com.github.fnunezkanut.bbcloud.ui.workthread

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.kiro.acp.KiroToolKind
import com.github.fnunezkanut.bbcloud.kiro.acp.KiroToolStatus
import com.github.fnunezkanut.bbcloud.kiro.acp.KiroTranscriptItem
import com.github.fnunezkanut.bbcloud.ui.components.actionButtonHoverBackground
import com.github.fnunezkanut.bbcloud.ui.components.pluginPurple
import com.github.fnunezkanut.bbcloud.ui.components.pluginPurpleTintBackground
import com.github.fnunezkanut.bbcloud.ui.main.PlainMarkdown
import com.github.fnunezkanut.bbcloud.workthread.WorkThreadPlanRun
import com.github.fnunezkanut.bbcloud.workthread.WorkThreadPlanRunStatus
import com.github.fnunezkanut.bbcloud.workthread.WorkThreadTurnKind
import com.intellij.openapi.diagnostic.logger
import kotlinx.datetime.TimeZoneContext
import org.jetbrains.jewel.foundation.theme.JewelTheme
import org.jetbrains.jewel.ui.component.CircularProgressIndicator
import org.jetbrains.jewel.ui.component.Icon
import org.jetbrains.jewel.ui.component.Link
import org.jetbrains.jewel.ui.component.Text
import org.jetbrains.jewel.ui.component.VerticallyScrollableContainer
import org.jetbrains.jewel.ui.icons.AllIconsKeys
import java.nio.file.InvalidPathException
import java.nio.file.Path

/**
 * The work thread's kiro-cli turns as the JetBrains Air chat shows an agent's work: the prompt, collapsible thinking,
 * one row per tool call with its file and status (a command expands to its command and output; commands that follow
 * each other are grouped under "Ran N commands"), the agent's messages as Markdown, notices, and a status line. Only
 * the latest turn is expanded; each earlier turn collapses under a header with its step, start time and credits. A
 * finished turn's status line links the plan file on its own line, with the credits and duration (and the work
 * thread's total) below it; the line is hidden while the plan is open in an editor ([planOpenInEditor]). Other
 * statuses end with an Open plan link while [canOpenPlan] is true (a plan exists and no run is active). While
 * [onClarify] is not null, kiro-cli's reply that waits for the user ends with a Clarify link that opens the Clarify modal.
 */
@Composable
internal fun KiroTranscriptView(
    run: WorkThreadPlanRun,
    projectRoot: Path,
    planFileLabel: String,
    canRetry: Boolean,
    onOpenFile: (String) -> Unit,
    onRetry: () -> Unit,
    canOpenPlan: Boolean,
    onOpenPlan: () -> Unit,
    planOpenInEditor: Boolean,
    modifier: Modifier = Modifier,
    onClarify: (() -> Unit)? = null
) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val turns = transcriptTurns(items = run.transcript.items, turns = run.turns)
        turns.forEachIndexed { index, turn ->
            key("turn:$index") {
                if (index == turns.lastIndex) {
                    TurnRows(items = turn.items, projectRoot = projectRoot, onOpenFile = onOpenFile, run = run, onClarify = onClarify)
                } else {
                    EarlierTurn(turn = turn, projectRoot = projectRoot, onOpenFile = onOpenFile)
                }
            }
        }
        RunStatusLine(
            run = run,
            planFileLabel = planFileLabel,
            canRetry = canRetry,
            onRetry = onRetry,
            canOpenPlan = canOpenPlan,
            onOpenPlan = onOpenPlan,
            planOpenInEditor = planOpenInEditor
        )
    }
}

/**
 * The rows of one turn. With [run] (the latest turn only), kiro-cli's reply that waits for the user is framed in the
 * plugin purple ([awaitingReplyRowIndex]), with a Clarify link below it while [onClarify] is not null.
 */
@Composable
private fun TurnRows(
    items: List<KiroTranscriptItem>,
    projectRoot: Path,
    onOpenFile: (String) -> Unit,
    run: WorkThreadPlanRun? = null,
    onClarify: (() -> Unit)? = null
) {
    val rows = transcriptRows(items = items)
    val awaitingReply = run?.let { latest -> awaitingReplyRowIndex(rows = rows, status = latest.status, kind = latest.kind) }
    rows.forEachIndexed { index, row ->
        // Tool calls and groups keep their expanded state by id while new items arrive.
        val rowKey: Any = when (row) {
            is TranscriptRow.Commands -> "group:${row.calls.first().id}"
            is TranscriptRow.Single -> (row.item as? KiroTranscriptItem.ToolCall)?.let { call -> "call:${call.id}" } ?: "item:$index"
        }
        key(rowKey) {
            when (row) {
                is TranscriptRow.Commands -> {
                    CommandGroupItem(row = row, projectRoot = projectRoot)
                }
                is TranscriptRow.Single -> {
                    if (index == awaitingReply) {
                        AwaitingReplyCard {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                TranscriptItem(item = row.item, projectRoot = projectRoot, onOpenFile = onOpenFile)
                                if (onClarify != null) {
                                    Link(
                                        text = DiffyBundle.message("workThread.clarify.link"),
                                        onClick = onClarify,
                                        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                                    )
                                }
                            }
                        }
                    } else {
                        TranscriptItem(item = row.item, projectRoot = projectRoot, onOpenFile = onOpenFile)
                    }
                }
            }
        }
    }
}

/** A rounded plugin-purple frame on a faint purple tint, so the reply that waits for the user stands out. */
@Composable
private fun AwaitingReplyCard(content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(8.dp)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(color = pluginPurpleTintBackground(), shape = shape)
            .border(width = 1.dp, color = pluginPurple(), shape = shape)
            .padding(horizontal = 10.dp, vertical = 8.dp)
    ) {
        content()
    }
}

/** An earlier turn: a header with its step, start time and credits, collapsed until it is clicked. */
@Composable
private fun EarlierTurn(turn: TranscriptTurn, projectRoot: Path, onOpenFile: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val info = JewelTheme.globalColors.text.info
    val timeZone = remember { TimeZoneContext.System.currentTimeZone() }
    val summary = turn.summary
    val parts = listOfNotNull(
        summary?.let { known -> turnKindLabel(kind = known.kind) } ?: DiffyBundle.message("workThread.turn.earlier"),
        summary?.startedAt?.let { instant -> WorkThreadStageTimesFormat.timeOfDay(instant = instant, timeZone = timeZone) },
        summary?.credits?.let { credits -> DiffyBundle.message("workThread.plan.run.summary.credits", RunSummaryFormat.credits(credits = credits)) }
    )
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier
                .clickable {
                    LOG.info("User ${if (expanded) "collapsed" else "expanded"} an earlier kiro-cli turn in the Specy panel")
                    expanded = !expanded
                }
                .pointerHoverIcon(PointerIcon.Hand),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(key = if (expanded) AllIconsKeys.General.ChevronDown else AllIconsKeys.General.ChevronRight, contentDescription = null)
            Text(text = parts.joinToString(separator = " · "), color = info, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (expanded) {
            TurnRows(items = turn.items, projectRoot = projectRoot, onOpenFile = onOpenFile)
        }
    }
}

/** The short name of a turn [kind] for an earlier turn's header. */
private fun turnKindLabel(kind: WorkThreadTurnKind): String {
    return when (kind) {
        WorkThreadTurnKind.Plan -> DiffyBundle.message("workThread.step.plan")
        WorkThreadTurnKind.Clarify -> DiffyBundle.message("workThread.step.clarify")
        WorkThreadTurnKind.Implement -> DiffyBundle.message("workThread.step.implement")
    }
}

@Composable
private fun TranscriptItem(item: KiroTranscriptItem, projectRoot: Path, onOpenFile: (String) -> Unit) {
    when (item) {
        is KiroTranscriptItem.UserPrompt -> UserPromptItem(item = item, onOpenFile = onOpenFile)
        is KiroTranscriptItem.Thought -> ThoughtItem(item = item)
        is KiroTranscriptItem.ToolCall -> ToolCallItem(item = item, projectRoot = projectRoot, onOpenFile = onOpenFile)
        is KiroTranscriptItem.AgentMessage -> PlainMarkdown(markdown = item.text)
        is KiroTranscriptItem.Notice -> NoticeItem(item = item)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UserPromptItem(item: KiroTranscriptItem.UserPrompt, onOpenFile: (String) -> Unit) {
    Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SelectionContainer {
            Text(
                text = item.text,
                modifier = Modifier
                    .widthIn(max = 720.dp)
                    .background(color = actionButtonHoverBackground(), shape = RoundedCornerShape(8.dp))
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            )
        }
        if (item.attachments.isNotEmpty()) {
            FlowRow(
                modifier = Modifier.widthIn(max = 720.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                item.attachments.forEach { path ->
                    TranscriptAttachmentChip(path = path, onOpen = { onOpenFile(path) })
                }
            }
        }
    }
}

@Composable
private fun ThoughtItem(item: KiroTranscriptItem.Thought) {
    var expanded by remember { mutableStateOf(false) }
    val info = JewelTheme.globalColors.text.info
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier
                .clickable { expanded = !expanded }
                .pointerHoverIcon(PointerIcon.Hand),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(key = if (expanded) AllIconsKeys.General.ChevronDown else AllIconsKeys.General.ChevronRight, contentDescription = null)
            Icon(key = AllIconsKeys.Actions.IntentionBulb, contentDescription = null)
            Text(
                text = DiffyBundle.message(if (item.finished) "workThread.plan.thought" else "workThread.plan.thinking"),
                color = info
            )
        }
        if (expanded) {
            SelectionContainer {
                Text(text = item.text, color = info, modifier = Modifier.padding(start = 24.dp))
            }
        }
    }
}

@Composable
private fun ToolCallItem(item: KiroTranscriptItem.ToolCall, projectRoot: Path, onOpenFile: (String) -> Unit) {
    if (item.kind == KiroToolKind.Execute && item.command != null) {
        CommandToolCallItem(item = item, projectRoot = projectRoot, showIcon = true)
        return
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(key = KiroToolIcons.icon(kind = item.kind, title = item.title), contentDescription = null)
        Text(text = item.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
        val path = item.path
        if (path != null) {
            Box(modifier = Modifier.weight(1f, fill = false)) {
                Link(
                    text = displayPath(path = path, projectRoot = projectRoot),
                    onClick = { onOpenFile(path) },
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        ToolStatusIcon(status = item.status)
    }
}

/** "Ran N commands" with a chevron; expanded (the default) it lists each command as an expandable row. */
@Composable
private fun CommandGroupItem(row: TranscriptRow.Commands, projectRoot: Path) {
    var expanded by remember(row.calls.first().id) { mutableStateOf(true) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier
                .clickable {
                    LOG.info("User ${if (expanded) "collapsed" else "expanded"} a group of kiro-cli commands in the Specy panel")
                    expanded = !expanded
                }
                .pointerHoverIcon(PointerIcon.Hand),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(key = if (expanded) AllIconsKeys.General.ChevronDown else AllIconsKeys.General.ChevronRight, contentDescription = null)
            Icon(key = KiroToolIcons.icon(kind = KiroToolKind.Execute, title = ""), contentDescription = null)
            Text(text = DiffyBundle.message("workThread.plan.commands.ran", row.calls.size))
            ToolStatusIcon(status = groupStatus(calls = row.calls))
        }
        if (expanded) {
            Column(modifier = Modifier.padding(start = 24.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                row.calls.forEach { call ->
                    key(call.id) {
                        CommandToolCallItem(item = call, projectRoot = projectRoot, showIcon = false)
                    }
                }
            }
        }
    }
}

/** A Run Command row: the command's first line; clicking it shows the whole command and its output. */
@Composable
private fun CommandToolCallItem(item: KiroTranscriptItem.ToolCall, projectRoot: Path, showIcon: Boolean) {
    val command = item.command
    var expanded by remember(item.id) { mutableStateOf(false) }
    val info = JewelTheme.globalColors.text.info
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (command != null) {
                        Modifier
                            .clickable {
                                LOG.info("User ${if (expanded) "collapsed" else "expanded"} a kiro-cli command in the Specy panel")
                                expanded = !expanded
                            }
                            .pointerHoverIcon(PointerIcon.Hand)
                    } else {
                        Modifier
                    }
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (command != null) {
                Icon(key = if (expanded) AllIconsKeys.General.ChevronDown else AllIconsKeys.General.ChevronRight, contentDescription = null)
            }
            if (showIcon) {
                Icon(key = KiroToolIcons.icon(kind = item.kind, title = item.title), contentDescription = null)
            }
            Text(text = item.title, maxLines = 1)
            if (command != null) {
                Box(modifier = Modifier.weight(1f, fill = false)) {
                    Text(
                        text = KiroCommandText.preview(command = command, projectRoot = projectRoot),
                        color = info,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            ToolStatusIcon(status = item.status)
        }
        if (expanded && command != null) {
            CommandDetails(item = item, command = command, projectRoot = projectRoot)
        }
    }
}

@Composable
private fun CommandDetails(item: KiroTranscriptItem.ToolCall, command: String, projectRoot: Path) {
    val info = JewelTheme.globalColors.text.info
    val output = item.output
    Column(modifier = Modifier.fillMaxWidth().padding(start = 24.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(text = DiffyBundle.message("workThread.plan.command.label"), color = info)
        CodeBlock(text = KiroCommandText.displayCommand(command = command, projectRoot = projectRoot), maxHeight = null)
        when {
            output != null -> {
                Text(text = DiffyBundle.message("workThread.plan.command.output"), color = info)
                CodeBlock(text = KiroCommandText.displayOutput(output = output), maxHeight = COMMAND_OUTPUT_MAX_HEIGHT)
            }
            item.status == KiroToolStatus.Pending || item.status == KiroToolStatus.InProgress -> {
                Text(text = DiffyBundle.message("workThread.plan.command.running"), color = info)
            }
            else -> {
                Text(text = DiffyBundle.message("workThread.plan.command.noOutput"), color = info)
            }
        }
    }
}

/** Monospace, selectable text on a rounded background; scrolls inside [maxHeight] when that is set. */
@Composable
private fun CodeBlock(text: String, maxHeight: Dp?) {
    val background = Modifier
        .fillMaxWidth()
        .background(color = actionButtonHoverBackground(), shape = RoundedCornerShape(6.dp))
    val content: @Composable () -> Unit = {
        SelectionContainer {
            Text(text = text, style = JewelTheme.editorTextStyle, modifier = Modifier.padding(8.dp))
        }
    }
    if (maxHeight == null) {
        Box(modifier = background) {
            content()
        }
        return
    }
    Box(modifier = background.heightIn(max = maxHeight)) {
        VerticallyScrollableContainer(scrollState = rememberScrollState()) {
            content()
        }
    }
}

private fun groupStatus(calls: List<KiroTranscriptItem.ToolCall>): KiroToolStatus {
    return when {
        calls.any { call -> call.status == KiroToolStatus.Pending || call.status == KiroToolStatus.InProgress } -> KiroToolStatus.InProgress
        calls.any { call -> call.status == KiroToolStatus.Failed } -> KiroToolStatus.Failed
        else -> KiroToolStatus.Completed
    }
}

@Composable
private fun ToolStatusIcon(status: KiroToolStatus) {
    when (status) {
        KiroToolStatus.Pending,
        KiroToolStatus.InProgress -> CircularProgressIndicator(modifier = Modifier.size(14.dp))
        KiroToolStatus.Completed -> Icon(key = AllIconsKeys.General.InspectionsOK, contentDescription = null)
        KiroToolStatus.Failed -> Icon(key = AllIconsKeys.General.Error, contentDescription = null)
    }
}

@Composable
private fun NoticeItem(item: KiroTranscriptItem.Notice) {
    Text(
        text = item.text,
        color = if (item.isError) JewelTheme.globalColors.text.warning else JewelTheme.globalColors.text.info
    )
}

@Composable
private fun RunStatusLine(
    run: WorkThreadPlanRun,
    planFileLabel: String,
    canRetry: Boolean,
    onRetry: () -> Unit,
    canOpenPlan: Boolean,
    onOpenPlan: () -> Unit,
    planOpenInEditor: Boolean
) {
    val info = JewelTheme.globalColors.text.info
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (run.status in LINKED_STATUSES) {
            // The open editor already shows the plan; otherwise give its path a line of its own so it does not clip.
            if (!planOpenInEditor) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    when (run.status) {
                        WorkThreadPlanRunStatus.Completed -> {
                            Text(text = completedText(kind = run.kind), color = info)
                        }
                        WorkThreadPlanRunStatus.PartlyImplemented -> {
                            Text(
                                text = DiffyBundle.message("workThread.implement.run.partial", run.remainingSteps ?: 0),
                                color = JewelTheme.globalColors.text.warning
                            )
                        }
                        else -> {}
                    }
                    Box(modifier = Modifier.fillMaxWidth()) {
                        Link(text = planFileLabel, onClick = onOpenPlan, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                when (run.status) {
                    WorkThreadPlanRunStatus.Idle -> {}
                    WorkThreadPlanRunStatus.Restoring -> {
                        CircularProgressIndicator(modifier = Modifier.size(14.dp))
                        Text(text = DiffyBundle.message("workThread.plan.run.restoring"), color = info)
                    }
                    WorkThreadPlanRunStatus.Compacting -> {
                        CircularProgressIndicator(modifier = Modifier.size(14.dp))
                        Text(text = DiffyBundle.message("workThread.turn.compacting"), color = info)
                    }
                    WorkThreadPlanRunStatus.Starting,
                    WorkThreadPlanRunStatus.Running,
                    WorkThreadPlanRunStatus.Cancelling -> {
                        CircularProgressIndicator(modifier = Modifier.size(14.dp))
                        Text(text = DiffyBundle.message("workThread.plan.run.working"), color = info)
                    }
                    WorkThreadPlanRunStatus.NoPlanWritten,
                    WorkThreadPlanRunStatus.Rejected,
                    WorkThreadPlanRunStatus.TimedOut,
                    WorkThreadPlanRunStatus.Failed -> {
                        Text(text = run.errorMessage.orEmpty(), color = JewelTheme.globalColors.text.warning)
                        if (canRetry) {
                            Link(text = DiffyBundle.message("workThread.plan.run.retry"), onClick = onRetry)
                        }
                    }
                    WorkThreadPlanRunStatus.Completed,
                    WorkThreadPlanRunStatus.PartlyImplemented -> {}
                }
                if (canOpenPlan) {
                    Link(text = DiffyBundle.message("workThread.plan.openPlan"), onClick = onOpenPlan)
                }
            }
        }
        val summary = RunSummaryFormat.summary(
            credits = run.credits,
            elapsedMillis = run.elapsedMillis,
            totalCredits = run.totalCredits,
            showTotal = run.turns.count { turn -> turn.credits != null } > 1
        )
        if (run.status in LINKED_STATUSES && summary != null) {
            Text(text = summary, color = info)
        }
    }
}

/** The status line of a completed turn of [kind]; a Plan turn asks its questions too, so it reads like Clarify. */
private fun completedText(kind: WorkThreadTurnKind): String {
    return when (kind) {
        WorkThreadTurnKind.Plan,
        WorkThreadTurnKind.Clarify -> DiffyBundle.message("workThread.clarify.run.completed")
        WorkThreadTurnKind.Implement -> DiffyBundle.message("workThread.implement.run.completed")
    }
}

// Statuses whose line links the plan file and shows the credits below.
private val LINKED_STATUSES = setOf(WorkThreadPlanRunStatus.Completed, WorkThreadPlanRunStatus.PartlyImplemented)

/** [path] relative to [projectRoot] when it is inside it, else as it is. */
internal fun displayPath(path: String, projectRoot: Path): String {
    return try {
        val file = Path.of(path).toAbsolutePath().normalize()
        val root = projectRoot.toAbsolutePath().normalize()
        if (file.startsWith(root) && file != root) root.relativize(file).toString() else path
    } catch (_: InvalidPathException) {
        path
    }
}

private val COMMAND_OUTPUT_MAX_HEIGHT = 240.dp

private val LOG = logger<KiroTranscriptViewLogCategory>()

// Names the log category of this file's composables.
private class KiroTranscriptViewLogCategory