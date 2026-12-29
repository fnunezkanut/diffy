package com.github.fnunezkanut.bbcloud.workthread

import com.github.fnunezkanut.bbcloud.settings.DiffySettings

/**
 * The user's own Specy instructions, kept in [DiffySettings]. An empty stored value means the instructions shipped with
 * the plugin, so saving the shipped text (or nothing) stores an empty value and later plugin updates to the shipped
 * instructions still apply.
 */
class WorkThreadInstructionsStore(private val settings: DiffySettings) {
    /** The user's text for [template], or null when the shipped instructions are used. */
    fun customText(template: WorkThreadInstructionTemplate): String? {
        return stored(template = template).ifBlank { null }
    }

    /** The text the Settings editor shows for [template]: the user's text, or the shipped text. */
    fun editableText(template: WorkThreadInstructionTemplate): String {
        return customText(template = template) ?: WorkThreadTurnInstructions.defaultEditableText(template = template)
    }

    fun isCustomized(template: WorkThreadInstructionTemplate): Boolean {
        return customText(template = template) != null
    }

    /** Saves [text] for [template]; blank text or the shipped text means the shipped instructions. */
    fun save(template: WorkThreadInstructionTemplate, text: String) {
        val value = if (text.isBlank() || WorkThreadTurnInstructions.isDefault(template = template, text = text)) {
            ""
        } else {
            text.replace("\r\n", "\n").replace('\r', '\n')
        }
        store(template = template, value = value)
    }

    /** Goes back to the shipped instructions for [template]. */
    fun reset(template: WorkThreadInstructionTemplate) {
        store(template = template, value = "")
    }

    private fun stored(template: WorkThreadInstructionTemplate): String {
        return when (template) {
            WorkThreadInstructionTemplate.Plan -> settings.specyPlanInstructions
            WorkThreadInstructionTemplate.Implement -> settings.specyImplementInstructions
        }
    }

    private fun store(template: WorkThreadInstructionTemplate, value: String) {
        when (template) {
            WorkThreadInstructionTemplate.Plan -> settings.specyPlanInstructions = value
            WorkThreadInstructionTemplate.Implement -> settings.specyImplementInstructions = value
        }
    }
}