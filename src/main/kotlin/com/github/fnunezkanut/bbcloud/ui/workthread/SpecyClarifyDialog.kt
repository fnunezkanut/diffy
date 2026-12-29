@file:Suppress("ktlint:standard:function-naming")

package com.github.fnunezkanut.bbcloud.ui.workthread

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.workthread.PlanQuestion
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.ui.components.ActionLink
import com.intellij.util.ui.JBUI
import org.jetbrains.jewel.bridge.compose
import org.jetbrains.jewel.foundation.theme.JewelTheme
import org.jetbrains.jewel.ui.component.RadioButtonRow
import org.jetbrains.jewel.ui.component.Text
import org.jetbrains.jewel.ui.component.TextField
import org.jetbrains.jewel.ui.component.VerticallyScrollableContainer
import java.awt.BorderLayout
import java.awt.Dimension
import javax.swing.Action
import javax.swing.JComponent
import javax.swing.JPanel

/**
 * Modal that answers kiro-cli's open [questions] without typing `1a, 2b`. Each question lists its lettered options (the
 * recommended one selected), "Other" with a text field (focusing the field selects it) and "Skip for now". Fill Prompt
 * is enabled once at least one question is answered and no Other answer is blank ([ClarifyAnswersFormat.canFill]).
 * "Type answers myself", left of the buttons, closes the modal so the user types the answers in the prompt instead.
 */
internal class SpecyClarifyDialog(project: Project, private val questions: List<PlanQuestion>) : DialogWrapper(project) {
    private val choices = questions.map { question -> QuestionChoice(question = question) }

    init {
        title = DiffyBundle.message("workThread.clarify.dialog.title")
        setOKButtonText(DiffyBundle.message("workThread.clarify.dialog.fill"))
        setCancelButtonText(DiffyBundle.message("workThread.clarify.dialog.cancel"))
        init()
        isOKActionEnabled = ClarifyAnswersFormat.canFill(answers = answers())
    }

    /** Shows the modal and returns how the user left it. */
    fun showAndGetResult(): SpecyClarifyResult {
        show()
        val result = when (exitCode) {
            OK_EXIT_CODE -> SpecyClarifyResult.Filled(answers = answers())
            MANUAL_EXIT_CODE -> SpecyClarifyResult.Manual
            else -> SpecyClarifyResult.Cancelled
        }
        when (result) {
            is SpecyClarifyResult.Filled -> {
                val skipped = result.answers.count { answer -> answer is ClarifyAnswer.Skip }
                val other = result.answers.count { answer -> answer is ClarifyAnswer.Other }
                LOG.info("User clicked Fill Prompt in the Specy Clarify modal (questions: ${questions.size}, other: $other, skipped: $skipped)")
            }
            SpecyClarifyResult.Manual -> {
                LOG.info("User clicked Type answers myself in the Specy Clarify modal")
            }
            SpecyClarifyResult.Cancelled -> {
                LOG.info("User cancelled the Specy Clarify modal")
            }
        }
        return result
    }

    override fun doOKAction() {
        if (!ClarifyAnswersFormat.canFill(answers = answers())) {
            return
        }
        super.doOKAction()
    }

    override fun createActions(): Array<Action> {
        return arrayOf(okAction, cancelAction)
    }

    override fun getDimensionServiceKey(): String {
        return DIMENSION_KEY
    }

    override fun createSouthAdditionalPanel(): JPanel {
        val link = ActionLink(DiffyBundle.message("workThread.clarify.dialog.manual")) { close(MANUAL_EXIT_CODE) }
        return JPanel(BorderLayout()).apply {
            isOpaque = false
            add(link, BorderLayout.WEST)
        }
    }

    override fun createCenterPanel(): JComponent {
        val host = compose {
            ClarifyContent(
                choices = choices,
                onChanged = { isOKActionEnabled = ClarifyAnswersFormat.canFill(answers = answers()) }
            )
        }
        host.preferredSize = Dimension(JBUI.scale(PREFERRED_WIDTH), JBUI.scale(PREFERRED_HEIGHT))
        return host
    }

    private fun answers(): List<ClarifyAnswer> {
        return choices.map { choice -> choice.answer() }
    }

    companion object {
        private val LOG = logger<SpecyClarifyDialog>()
        private const val DIMENSION_KEY = "Diffy.SpecyClarifyDialog"
        private const val MANUAL_EXIT_CODE = NEXT_USER_EXIT_CODE
        private const val PREFERRED_WIDTH = 620
        private const val PREFERRED_HEIGHT = 480
    }
}

/**
 * The choice for one [question]: the index of the [selected] option, or [OTHER] / [SKIP], and the [other] answer text.
 * The recommended option starts selected; a question without one starts skipped.
 */
private class QuestionChoice(val question: PlanQuestion) {
    val selected: MutableState<Int> = mutableIntStateOf(
        question.options.indexOfFirst { option -> option.recommended }.takeIf { index -> index >= 0 } ?: SKIP
    )
    val other = TextFieldState()

    fun answer(): ClarifyAnswer {
        return when (val index = selected.value) {
            OTHER -> ClarifyAnswer.Other(number = question.number, text = other.text.toString())
            SKIP -> ClarifyAnswer.Skip(number = question.number)
            else -> ClarifyAnswer.Choice(number = question.number, option = question.options[index])
        }
    }

    companion object {
        const val OTHER = -1
        const val SKIP = -2
    }
}

@Composable
private fun ClarifyContent(choices: List<QuestionChoice>, onChanged: () -> Unit) {
    LaunchedEffect(choices) {
        snapshotFlow { choices.map { choice -> choice.answer() } }.collect { onChanged() }
    }
    VerticallyScrollableContainer(scrollState = rememberScrollState(), modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 8.dp, end = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(text = DiffyBundle.message("workThread.clarify.dialog.help"), color = JewelTheme.globalColors.text.info)
            choices.forEach { choice ->
                QuestionBlock(choice = choice)
            }
        }
    }
}

@Composable
private fun QuestionBlock(choice: QuestionChoice) {
    val question = choice.question
    val selected = choice.selected.value
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = DiffyBundle.message("workThread.clarify.dialog.question", question.number, question.text),
            fontWeight = FontWeight.Bold
        )
        Column(modifier = Modifier.padding(start = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            question.options.forEachIndexed { index, option ->
                val label = if (option.recommended) {
                    "${option.label} ${option.text} ${DiffyBundle.message("workThread.clarify.dialog.recommended")}"
                } else {
                    "${option.label} ${option.text}"
                }
                ChoiceRow(text = label, selected = selected == index, onClick = { choice.selected.value = index })
            }
            ChoiceRow(
                text = DiffyBundle.message("workThread.clarify.dialog.other"),
                selected = selected == QuestionChoice.OTHER,
                onClick = { choice.selected.value = QuestionChoice.OTHER }
            )
            TextField(
                state = choice.other,
                placeholder = { Text(text = DiffyBundle.message("workThread.clarify.dialog.other.placeholder")) },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 28.dp)
                    .onFocusChanged { focus ->
                        if (focus.isFocused) {
                            choice.selected.value = QuestionChoice.OTHER
                        }
                    }
            )
            ChoiceRow(
                text = DiffyBundle.message("workThread.clarify.dialog.skip"),
                selected = selected == QuestionChoice.SKIP,
                onClick = { choice.selected.value = QuestionChoice.SKIP }
            )
        }
    }
}

/** A radio row whose label wraps, so long options stay readable. */
@Composable
private fun ChoiceRow(text: String, selected: Boolean, onClick: () -> Unit) {
    RadioButtonRow(selected = selected, onClick = onClick, verticalAlignment = Alignment.Top) {
        Text(text = text)
    }
}