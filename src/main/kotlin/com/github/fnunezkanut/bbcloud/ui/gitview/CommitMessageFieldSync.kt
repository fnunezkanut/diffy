package com.github.fnunezkanut.bbcloud.ui.gitview

/**
 * Keeps the commit message [TextFieldState][androidx.compose.foundation.text.input.TextFieldState] and the view
 * model's `commitMessage` in step without either side overwriting newer text.
 *
 * The field sends every text change to the view model, and the view model echoes that value back through its state.
 * The echo arrives later than the keystrokes, so a naive "apply what the state says" resets the field: the field
 * sends "a", the user types "b", and a late echo of "a" would delete the "b". This helper remembers the values the
 * field sent and treats them as echoes when they come back, however stale or reordered they are. Only a value the
 * field never sent (the amend prefill, a restored draft, or the clear after a commit) is applied to the field.
 *
 * Plain fields, not Compose state: this is bookkeeping and must not trigger recomposition.
 */
internal class CommitMessageFieldSync(initial: String) {
    private var current: String = initial
    private val pending = ArrayDeque<String>()

    /**
     * Records a text from the field. Returns the value to send to the view model, or null when nothing changed.
     */
    fun fromField(text: String): String? {
        if (text == current) {
            return null
        }
        current = text
        pending.addLast(text)
        return text
    }

    /**
     * Records a `commitMessage` from the view model. Returns the value to apply to the field, or null when [message]
     * is an echo of text the field already sent, or the field already shows it.
     *
     * Echoes are matched with [List.lastIndexOf] because the view model may skip intermediate values: with a queue
     * of `["a", "", "a"]` an echo of "a" acknowledges all three entries, otherwise the leftover empty string would
     * make a later real "clear after commit" look like an echo.
     */
    fun fromState(message: String): String? {
        val echoed = pending.lastIndexOf(message)
        if (echoed >= 0) {
            repeat(times = echoed + 1) { pending.removeFirst() }
            return null
        }
        if (message == current) {
            return null
        }
        pending.clear()
        current = message
        return message
    }
}