@file:Suppress("ktlint:standard:function-naming")
@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, org.jetbrains.jewel.foundation.ExperimentalJewelApi::class)

package com.github.fnunezkanut.bbcloud.ui.gitview

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.git.view.GitLogCommit
import com.github.fnunezkanut.bbcloud.git.view.GitRefEntry
import com.github.fnunezkanut.bbcloud.git.view.GitRefKind
import com.github.fnunezkanut.bbcloud.ui.components.contextHelpForeground
import com.github.fnunezkanut.bbcloud.ui.components.panelBackground
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.util.ui.JBUI
import kotlinx.datetime.TimeZone
import org.jetbrains.jewel.bridge.compose
import org.jetbrains.jewel.bridge.retrieveColor
import org.jetbrains.jewel.ui.component.CheckboxRow
import org.jetbrains.jewel.ui.component.OutlinedButton
import org.jetbrains.jewel.ui.component.RadioButtonRow
import org.jetbrains.jewel.ui.component.Text
import org.jetbrains.jewel.ui.component.TextField
import java.awt.Dimension
import javax.swing.Action
import javax.swing.JComponent
import kotlin.time.Clock

/** The HEAD information the New Branch dialog shows for its "working copy parent" start point. */
internal data class BranchHeadContext(val branchName: String?, val headHash: String?, val shortHash: String?, val subject: String?, val isDetached: Boolean)

/** The two start-point choices of the New Branch dialog. */
internal enum class BranchStartSelection {
    HEAD,
    SPECIFIED
}

/** One row of the commit picker: [value] is what goes into the start-point field. */
private data class BranchPickerItem(val value: String, val kind: String, val label: String, val detail: String)

/**
 * Diffy-owned New Branch modal. It never calls git4idea's branch dialog or actions. [head] describes the working copy
 * parent; [initialStart] is the local branch the user right-clicked (null when opened from the toolbar). The dialog
 * returns a [BranchCreationRequest] on Create Branch, or null when cancelled.
 */
internal class GitViewNewBranchDialog(
    private val project: Project,
    private val head: BranchHeadContext,
    private val refs: List<GitRefEntry>,
    private val commits: List<GitLogCommit>,
    initialStart: GitRefEntry?
) : DialogWrapper(project) {
    private val localNames = refs.filter { ref -> ref.kind == GitRefKind.LOCAL }.map { ref -> ref.shortName }.toSet()
    private val remoteNames = remoteBranchNames(refs = refs)
    private val name = mutableStateOf(TextFieldValue(text = ""))
    private val selection = mutableStateOf(if (initialStart == null) BranchStartSelection.HEAD else BranchStartSelection.SPECIFIED)
    private val specified = mutableStateOf(
        TextFieldValue(
            text = initialStart?.let(::localBranchStartPoint).orEmpty(),
            selection = TextRange(initialStart?.let(::localBranchStartPoint)?.length ?: 0)
        )
    )
    private val checkout = mutableStateOf(true)

    init {
        title = DiffyBundle.message("gitView.branch.new.dialog.title")
        setOKButtonText(DiffyBundle.message("gitView.branch.new.dialog.create"))
        init()
        isOKActionEnabled = false
    }

    /** The confirmed request, or null when the user cancelled. */
    fun showAndGetRequest(): BranchCreationRequest? {
        if (!showAndGet()) {
            LOG.info("User cancelled the New Branch dialog in the Visual Git")
            return null
        }
        val request = BranchCreationRequest(name = name.value.text.trim(), startPoint = selectedStartPoint(), checkout = checkout.value)
        LOG.info(
            "User confirmed the New Branch dialog in the Visual Git: checkout=${request.checkout}, " +
                "startPointIsHead=${request.startPoint == "HEAD"}"
        )
        return request
    }

    override fun doOKAction() {
        if (currentProblem() != null || selectedStartPoint().isBlank()) {
            return
        }
        super.doOKAction()
    }

    override fun createCenterPanel(): JComponent {
        val host = compose {
            NewBranchContent(
                name = name.value,
                problem = currentProblem(),
                headLabel = headLabel(),
                headPreview = headPreview(),
                selection = selection.value,
                specified = specified.value,
                specifiedPreview = specifiedPreview(),
                checkout = checkout.value,
                onNameChange = {
                    name.value = it
                    updateOkAction()
                },
                onSelectHead = {
                    selection.value = BranchStartSelection.HEAD
                    updateOkAction()
                },
                onSelectSpecified = {
                    selection.value = BranchStartSelection.SPECIFIED
                    updateOkAction()
                },
                onSpecifiedChange = {
                    specified.value = it
                    updateOkAction()
                },
                onCheckoutChange = { value -> checkout.value = value },
                onPick = ::showCommitPicker
            )
        }
        host.preferredSize = Dimension(JBUI.scale(PREFERRED_WIDTH), JBUI.scale(PREFERRED_HEIGHT))
        return host
    }

    override fun createActions(): Array<Action> {
        return arrayOf(okAction, cancelAction)
    }

    private fun selectedStartPoint(): String {
        return when (selection.value) {
            BranchStartSelection.HEAD -> "HEAD"
            BranchStartSelection.SPECIFIED -> specified.value.text.trim()
        }
    }

    private fun currentProblem(): BranchNameProblem? {
        return branchNameProblem(
            name = name.value.text.trim(),
            existingLocalNames = localNames,
            existingRemoteBranchNames = remoteNames
        )
    }

    private fun updateOkAction() {
        isOKActionEnabled = currentProblem() == null && selectedStartPoint().isNotBlank()
    }

    private fun headLabel(): String {
        if (head.isDetached) {
            return DiffyBundle.message("gitView.branch.new.dialog.baseHead.detached", head.shortHash.orEmpty())
        }
        val branchName = head.branchName
        if (!branchName.isNullOrBlank()) {
            return DiffyBundle.message("gitView.branch.new.dialog.baseHead", branchName)
        }
        return DiffyBundle.message("gitView.branch.new.dialog.baseHead.noBranch")
    }

    private fun headPreview(): String {
        val text = listOfNotNull(head.shortHash, head.subject).joinToString(separator = " ")
        return text.ifBlank { head.branchName ?: "HEAD" }
    }

    /**
     * The preview of the specified start point. A right-clicked branch or a picked ref/commit resolves from the loaded
     * state; a manually typed expression is shown as-is until git resolves it at creation time (clarification 2a).
     */
    private fun specifiedPreview(): String {
        val expression = specified.value.text.trim()
        if (expression.isEmpty()) {
            return ""
        }
        val ref = refs.firstOrNull { candidate -> candidate.fullName == expression || candidate.shortName == expression }
        if (ref != null) {
            return commitPreview(hash = ref.targetHash)
        }
        val commit = commits.firstOrNull { candidate ->
            candidate.hash.equals(expression, ignoreCase = true) ||
                (expression.length >= MIN_HASH_PREFIX && candidate.hash.startsWith(expression, ignoreCase = true))
        }
        if (commit != null) {
            return commitPreview(hash = commit.hash)
        }
        return expression
    }

    private fun commitPreview(hash: String): String {
        val commit = commits.firstOrNull { candidate -> candidate.hash == hash }
        if (commit != null) {
            return "${commit.shortHash} ${commit.subject}"
        }
        return hash.take(GitLogCommit.SHORT_HASH_LENGTH)
    }

    private fun showCommitPicker() {
        val picker = GitViewCommitPickerDialog(project = project, refs = refs, commits = commits)
        val picked = picker.showAndGetSelection() ?: return
        specified.value = TextFieldValue(text = picked, selection = TextRange(picked.length))
        selection.value = BranchStartSelection.SPECIFIED
        updateOkAction()
    }

    companion object {
        private val LOG = logger<GitViewNewBranchDialog>()
        private const val PREFERRED_WIDTH = 560
        private const val PREFERRED_HEIGHT = 290
        private const val MIN_HASH_PREFIX = 4
    }
}

@Composable
private fun NewBranchContent(
    name: TextFieldValue,
    problem: BranchNameProblem?,
    headLabel: String,
    headPreview: String,
    selection: BranchStartSelection,
    specified: TextFieldValue,
    specifiedPreview: String,
    checkout: Boolean,
    onNameChange: (TextFieldValue) -> Unit,
    onSelectHead: () -> Unit,
    onSelectSpecified: () -> Unit,
    onSpecifiedChange: (TextFieldValue) -> Unit,
    onCheckoutChange: (Boolean) -> Unit,
    onPick: () -> Unit
) {
    val focusRequester = androidx.compose.runtime.remember { FocusRequester() }
    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
    }
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(space = 10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(space = 8.dp)) {
            Text(text = DiffyBundle.message("gitView.branch.new.dialog.name"))
            TextField(
                value = name,
                onValueChange = onNameChange,
                modifier = Modifier.weight(weight = 1f).focusRequester(focusRequester)
            )
        }
        if (problem != null) {
            Text(text = DiffyBundle.message(problem.bundleKey()), color = gitViewWarningColor())
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(space = 8.dp)) {
            Text(text = DiffyBundle.message("gitView.branch.new.dialog.preview"), fontWeight = FontWeight.Bold)
            Text(
                text = if (selection == BranchStartSelection.HEAD) headPreview else specifiedPreview,
                color = contextHelpForeground(),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        RadioButtonRow(
            text = headLabel,
            selected = selection == BranchStartSelection.HEAD,
            onClick = onSelectHead
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(space = 8.dp)) {
            RadioButtonRow(
                text = DiffyBundle.message("gitView.branch.new.dialog.baseSpecified"),
                selected = selection == BranchStartSelection.SPECIFIED,
                onClick = onSelectSpecified
            )
            TextField(
                value = specified,
                onValueChange = onSpecifiedChange,
                enabled = selection == BranchStartSelection.SPECIFIED,
                modifier = Modifier.weight(weight = 1f)
            )
            OutlinedButton(
                onClick = onPick,
                enabled = selection == BranchStartSelection.SPECIFIED
            ) {
                Text(text = DiffyBundle.message("gitView.branch.new.dialog.pick"))
            }
        }
        CheckboxRow(
            text = DiffyBundle.message("gitView.branch.new.dialog.checkout"),
            checked = checkout,
            onCheckedChange = onCheckoutChange
        )
    }
}

private fun BranchNameProblem.bundleKey(): String {
    return when (this) {
        BranchNameProblem.BLANK -> "gitView.branch.new.dialog.error.blank"
        BranchNameProblem.INVALID -> "gitView.branch.new.dialog.error.invalid"
        BranchNameProblem.ALREADY_EXISTS -> "gitView.branch.new.dialog.error.exists"
        BranchNameProblem.REMOTE_EXISTS -> "gitView.branch.new.dialog.error.remoteExists"
    }
}

/** A Diffy-owned picker for the start point: loaded local branches, tags and commits, with a text filter. */
private class GitViewCommitPickerDialog(project: Project, refs: List<GitRefEntry>, commits: List<GitLogCommit>) : DialogWrapper(project) {
    private val dateFormatter = GitViewDateFormatter()
    private val now = Clock.System.now()
    private val zone = TimeZone.currentSystemDefault()
    private val items = refs.asSequence()
        .filter { ref -> ref.kind == GitRefKind.LOCAL || ref.kind == GitRefKind.TAG }
        .map { ref ->
            val kind = if (ref.kind == GitRefKind.LOCAL) {
                DiffyBundle.message("gitView.branch.new.dialog.picker.kind.branch")
            } else {
                DiffyBundle.message("gitView.branch.new.dialog.picker.kind.tag")
            }
            BranchPickerItem(value = ref.fullName, kind = kind, label = ref.shortName, detail = ref.fullName)
        }
        .plus(
            commits.map { commit ->
                BranchPickerItem(
                    value = commit.hash,
                    kind = DiffyBundle.message("gitView.branch.new.dialog.picker.kind.commit"),
                    label = "${commit.shortHash} ${commit.subject}",
                    detail = "${commit.authorName} · ${dateFormatter.format(instant = commit.authorTime, now = now, timeZone = zone)}"
                )
            }
        )
        .toList()
    private val filter = mutableStateOf(TextFieldValue(text = ""))
    private val selected = mutableStateOf<BranchPickerItem?>(null)

    init {
        title = DiffyBundle.message("gitView.branch.new.dialog.picker.title")
        setOKButtonText(DiffyBundle.message("gitView.branch.new.dialog.picker.select"))
        init()
        isOKActionEnabled = false
    }

    /** The picked start-point expression, or null when cancelled. */
    fun showAndGetSelection(): String? {
        if (!showAndGet()) {
            return null
        }
        return selected.value?.value
    }

    override fun createCenterPanel(): JComponent {
        val host = compose { PickerContent() }
        host.preferredSize = Dimension(JBUI.scale(PICKER_WIDTH), JBUI.scale(PICKER_HEIGHT))
        return host
    }

    override fun createActions(): Array<Action> {
        return arrayOf(okAction, cancelAction)
    }

    @Composable
    private fun PickerContent() {
        val focusRequester = androidx.compose.runtime.remember { FocusRequester() }
        LaunchedEffect(Unit) {
            focusRequester.requestFocus()
        }
        val visible = items.filter { item ->
            val query = filter.value.text.trim()
            query.isEmpty() ||
                item.label.contains(query, ignoreCase = true) ||
                item.detail.contains(query, ignoreCase = true) ||
                item.value.contains(query, ignoreCase = true)
        }
        val selectedBackground = retrieveColor(key = "List.selectionBackground", default = panelBackground())
        Column(
            modifier = Modifier.fillMaxWidth().padding(all = 4.dp),
            verticalArrangement = Arrangement.spacedBy(space = 8.dp)
        ) {
            TextField(
                value = filter.value,
                onValueChange = { value -> filter.value = value },
                placeholder = { Text(text = DiffyBundle.message("gitView.branch.new.dialog.picker.filter")) },
                modifier = Modifier.fillMaxWidth().focusRequester(focusRequester)
            )
            if (visible.isEmpty()) {
                Text(
                    text = DiffyBundle.message("gitView.branch.new.dialog.picker.empty"),
                    color = contextHelpForeground(),
                    modifier = Modifier.padding(all = 8.dp)
                )
            }
            LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(min = PICKER_LIST_HEIGHT.dp)) {
                items(items = visible, key = { item -> "${item.kind}:${item.value}" }) {
                    val isSelected = selected.value == it
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(color = if (isSelected) selectedBackground else Color.Transparent)
                            .clickable { select(item = it) }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(space = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(text = it.kind, color = contextHelpForeground(), modifier = Modifier.width(width = 64.dp))
                        Text(text = it.label, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(weight = 1f))
                        Text(text = it.detail, color = contextHelpForeground(), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }

    private fun select(item: BranchPickerItem) {
        selected.value = item
        isOKActionEnabled = true
    }

    companion object {
        private const val PICKER_WIDTH = 620
        private const val PICKER_HEIGHT = 420
        private const val PICKER_LIST_HEIGHT = 300
    }
}