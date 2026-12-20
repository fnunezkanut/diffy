@file:Suppress("ktlint:standard:function-naming")
@file:OptIn(
    androidx.compose.foundation.ExperimentalFoundationApi::class,
    org.jetbrains.jewel.foundation.ExperimentalJewelApi::class
)

package com.github.fnunezkanut.bbcloud.ui.gitview

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.ui.components.contextHelpForeground
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.util.ui.JBUI
import org.jetbrains.jewel.bridge.compose
import org.jetbrains.jewel.ui.component.CheckboxRow
import org.jetbrains.jewel.ui.component.Text
import org.jetbrains.jewel.ui.component.TextArea
import java.awt.Dimension
import javax.swing.Action
import javax.swing.JComponent

/**
 * Diffy-owned Squash modal. The message is prepared from the selected commits and stays editable. The remote and tag
 * sections come from the refs that contain the oldest selected commit. Returns the confirmed [SquashRequest], or null
 * when cancelled.
 */
internal class GitViewSquashDialog(private val project: Project, private val plan: SquashPlan, private val prepare: suspend () -> SquashPreparation) :
    DialogWrapper(project) {
    private val preparation = mutableStateOf<SquashPreparation?>(null)
    private val message = TextFieldState()
    private val forcePush = mutableStateOf(true)
    private val moveTags = mutableStateOf(true)
    private var centerPanel: JComponent? = null

    init {
        title = DiffyBundle.message("gitView.squash.dialog.title", plan.commits.size)
        setOKButtonText(DiffyBundle.message("gitView.squash.dialog.ok"))
        init()
        isOKActionEnabled = false
    }

    /** The confirmed request, or null when the user cancelled. */
    fun showAndGetRequest(): SquashRequest? {
        if (!showAndGet()) {
            LOG.info("User cancelled the Squash dialog in the Visual Git")
            return null
        }
        val loaded = preparation.value as? SquashPreparation.Loaded ?: return null
        val target = loaded.impact.upstream.takeIf {
            loaded.impact.upstreamContainsCommits && forcePush.value
        }
        val tags = loaded.impact.movableTags.takeIf { moveTags.value }.orEmpty()
        LOG.info(
            "User confirmed the Squash dialog in the Visual Git: count=${plan.commits.size}, " +
                "forcePush=${target != null}, tags=${tags.size}"
        )
        return SquashRequest(
            plan = plan,
            message = message.text.toString().trimEnd(),
            forcePush = target,
            moveTags = tags
        )
    }

    override fun doOKAction() {
        if (!canConfirm()) {
            return
        }
        super.doOKAction()
    }

    override fun createCenterPanel(): JComponent {
        val host = compose {
            SquashContent(
                plan = plan,
                message = message,
                preparation = preparation.value,
                forcePush = forcePush.value,
                moveTags = moveTags.value,
                onForcePushChange = { checked ->
                    forcePush.value = checked
                    updateOkAction()
                },
                onMoveTagsChange = { checked ->
                    moveTags.value = checked
                    updateOkAction()
                },
                onPrepared = { result ->
                    preparation.value = result
                    if (result is SquashPreparation.Loaded) {
                        message.edit { replace(0, length, result.message) }
                    }
                    updateOkAction()
                },
                onMessageChange = { updateOkAction() },
                prepare = prepare
            )
        }
        centerPanel = host
        host.preferredSize = Dimension(JBUI.scale(PREFERRED_WIDTH), JBUI.scale(PREFERRED_HEIGHT))
        return host
    }

    override fun createActions(): Array<Action> {
        return arrayOf(okAction, cancelAction)
    }

    private fun canConfirm(): Boolean {
        val loaded = preparation.value as? SquashPreparation.Loaded ?: return false
        return !loaded.impact.blocked && message.text.toString().isNotBlank()
    }

    private fun updateOkAction() {
        isOKActionEnabled = canConfirm()
        centerPanel?.revalidate()
    }

    companion object {
        private val LOG = logger<GitViewSquashDialog>()
        private const val PREFERRED_WIDTH = 560
        private const val PREFERRED_HEIGHT = 440
    }
}

@Composable
private fun SquashContent(
    plan: SquashPlan,
    message: TextFieldState,
    preparation: SquashPreparation?,
    forcePush: Boolean,
    moveTags: Boolean,
    onForcePushChange: (Boolean) -> Unit,
    onMoveTagsChange: (Boolean) -> Unit,
    onPrepared: (SquashPreparation) -> Unit,
    onMessageChange: () -> Unit,
    prepare: suspend () -> SquashPreparation
) {
    LaunchedEffect(Unit) {
        onPrepared(prepare())
    }
    LaunchedEffect(message) {
        snapshotFlow { message.text.toString() }.collect { onMessageChange() }
    }
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(space = 10.dp)
    ) {
        Text(
            text = DiffyBundle.message(
                "gitView.squash.dialog.header",
                plan.commits.size,
                plan.branch,
                plan.oldest.shortHash,
                plan.newest.shortHash
            )
        )
        if (plan.descendants.isNotEmpty()) {
            Text(
                text = DiffyBundle.message("gitView.squash.dialog.descendants", plan.descendants.size),
                color = contextHelpForeground()
            )
        }
        when (preparation) {
            null -> {
                Text(
                    text = DiffyBundle.message("gitView.squash.dialog.loading"),
                    color = contextHelpForeground()
                )
            }
            is SquashPreparation.Failed -> {
                Text(
                    text = DiffyBundle.message("gitView.squash.dialog.failed", preparation.message),
                    color = gitViewWarningColor()
                )
            }
            is SquashPreparation.Loaded -> {
                Text(
                    text = DiffyBundle.message("gitView.squash.dialog.message"),
                    color = contextHelpForeground()
                )
                TextArea(
                    state = message,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 96.dp, max = 220.dp)
                )
                val impact = preparation.impact
                if (impact.blocked) {
                    Text(
                        text = DiffyBundle.message(
                            "gitView.squash.dialog.blocked",
                            impact.blockingRefs.joinToString(", ")
                        ),
                        color = gitViewWarningColor()
                    )
                } else {
                    if (impact.upstreamContainsCommits && impact.upstream != null) {
                        CheckboxRow(
                            text = DiffyBundle.message("gitView.squash.dialog.forcePush", impact.upstream.label),
                            checked = forcePush,
                            onCheckedChange = onForcePushChange
                        )
                        val helpKey = if (forcePush) {
                            "gitView.squash.dialog.forcePush.help"
                        } else {
                            "gitView.squash.dialog.forcePush.diverged"
                        }
                        Text(
                            text = DiffyBundle.message(helpKey, impact.upstream.label),
                            color = contextHelpForeground()
                        )
                    } else if (impact.upstream != null) {
                        Text(
                            text = DiffyBundle.message("gitView.squash.dialog.notPushed"),
                            color = contextHelpForeground()
                        )
                    } else {
                        Text(
                            text = DiffyBundle.message("gitView.squash.dialog.localOnly"),
                            color = contextHelpForeground()
                        )
                    }
                    if (impact.movableTags.isNotEmpty()) {
                        CheckboxRow(
                            text = DiffyBundle.message(
                                "gitView.squash.dialog.moveTags",
                                impact.movableTags.size,
                                impact.movableTags.joinToString(", ")
                            ),
                            checked = moveTags,
                            onCheckedChange = onMoveTagsChange
                        )
                        Text(
                            text = DiffyBundle.message("gitView.squash.dialog.moveTags.help"),
                            color = contextHelpForeground()
                        )
                    }
                    if (impact.keptTags.isNotEmpty()) {
                        Text(
                            text = DiffyBundle.message(
                                "gitView.squash.dialog.keptTags",
                                impact.keptTags.joinToString(", ")
                            ),
                            color = contextHelpForeground()
                        )
                    }
                    val kept = impact.otherRemoteBranches + impact.otherLocalBranches + impact.otherTags
                    if (kept.isNotEmpty()) {
                        val shown = kept.take(MAX_SHOWN_REFS)
                        val more = kept.size - shown.size
                        Text(
                            text = DiffyBundle.message("gitView.squash.dialog.keptRefs", shown.joinToString(", ")),
                            color = contextHelpForeground()
                        )
                        if (more > 0) {
                            Text(
                                text = DiffyBundle.message("gitView.squash.dialog.keptRefs.more", more),
                                color = contextHelpForeground()
                            )
                        }
                    }
                }
            }
        }
    }
}

private const val MAX_SHOWN_REFS = 5