@file:Suppress("ktlint:standard:function-naming")

package com.github.fnunezkanut.bbcloud.ui.setup

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.unit.dp
import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.workthread.WorkThreadInstructionTemplate
import com.github.fnunezkanut.bbcloud.workthread.WorkThreadInstructionsStore
import com.github.fnunezkanut.bbcloud.workthread.WorkThreadTurnInstructions
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.util.ui.JBUI
import org.jetbrains.jewel.bridge.compose
import org.jetbrains.jewel.foundation.theme.JewelTheme
import org.jetbrains.jewel.ui.component.Link
import org.jetbrains.jewel.ui.component.Text
import org.jetbrains.jewel.ui.component.TextArea
import java.awt.Component
import java.awt.Dimension
import javax.swing.Action
import javax.swing.JComponent

/**
 * Modal that edits the Specy instructions of one [template]. Save stores the text in [store] (the shipped text or an
 * empty text area means the shipped instructions), Cancel discards it, and Reset to default puts the shipped text back
 * in the text area without saving it.
 */
internal class SpecyInstructionsDialog(parent: Component, private val template: WorkThreadInstructionTemplate, private val store: WorkThreadInstructionsStore) :
    DialogWrapper(parent, true) {
    private val text = TextFieldState(initialText = store.editableText(template = template))

    init {
        title = when (template) {
            WorkThreadInstructionTemplate.Plan -> DiffyBundle.message("setup.specy.instructions.plan.title")
            WorkThreadInstructionTemplate.Implement -> DiffyBundle.message("setup.specy.instructions.implement.title")
        }
        setOKButtonText(DiffyBundle.message("setup.specy.instructions.save"))
        setCancelButtonText(DiffyBundle.message("setup.specy.instructions.cancel"))
        init()
    }

    override fun createActions(): Array<Action> {
        return arrayOf(okAction, cancelAction)
    }

    override fun getDimensionServiceKey(): String {
        return DIMENSION_KEY
    }

    override fun createCenterPanel(): JComponent {
        val help = when (template) {
            WorkThreadInstructionTemplate.Plan -> DiffyBundle.message("setup.specy.instructions.plan.help")
            WorkThreadInstructionTemplate.Implement -> DiffyBundle.message("setup.specy.instructions.implement.help")
        }
        val host = compose {
            SpecyInstructionsContent(help = help, text = text, onReset = ::onResetToDefault)
        }
        host.preferredSize = Dimension(JBUI.scale(PREFERRED_WIDTH), JBUI.scale(PREFERRED_HEIGHT))
        return host
    }

    override fun doOKAction() {
        val value = text.text.toString()
        store.save(template = template, text = value)
        LOG.info("User saved the Specy ${template.name} instructions (customized=${store.isCustomized(template = template)})")
        super.doOKAction()
    }

    override fun doCancelAction() {
        LOG.info("User cancelled editing the Specy ${template.name} instructions")
        super.doCancelAction()
    }

    private fun onResetToDefault() {
        LOG.info("User clicked Reset to default for the Specy ${template.name} instructions")
        text.setTextAndPlaceCursorAtEnd(WorkThreadTurnInstructions.defaultEditableText(template = template))
    }

    companion object {
        private val LOG = logger<SpecyInstructionsDialog>()
        private const val DIMENSION_KEY = "Diffy.SpecyInstructionsDialog"
        private const val PREFERRED_WIDTH = 820
        private const val PREFERRED_HEIGHT = 600
    }
}

/** The body of the instructions modal: what the instructions are for, the editable text and Reset to default. */
@Composable
private fun SpecyInstructionsContent(help: String, text: TextFieldState, onReset: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(text = help, color = JewelTheme.globalColors.text.info)
        TextArea(
            state = text,
            modifier = Modifier.fillMaxWidth().weight(1f),
            textStyle = JewelTheme.editorTextStyle
        )
        Link(
            text = DiffyBundle.message("setup.specy.instructions.reset"),
            onClick = onReset,
            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
        )
    }
}