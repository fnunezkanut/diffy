package com.github.fnunezkanut.bbcloud.ui.workthread

import androidx.compose.ui.geometry.Rect
import com.github.fnunezkanut.bbcloud.kiro.KiroSkill
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.ui.popup.JBPopup
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.openapi.ui.popup.JBPopupListener
import com.intellij.openapi.ui.popup.LightweightWindowEvent
import com.intellij.ui.awt.RelativePoint
import com.intellij.util.ui.JBUI
import org.jetbrains.jewel.bridge.compose
import java.awt.BorderLayout
import java.awt.Component
import java.awt.Dimension
import java.awt.Point
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.event.AncestorEvent
import javax.swing.event.AncestorListener
import kotlin.math.roundToInt

/** The narrowest the skill popup gets, in logical pixels. */
internal const val SKILL_POPUP_MIN_WIDTH = 280

/** The gap between the prompt box and the skill popup, in Swing pixels. */
internal const val SKILL_POPUP_GAP = 4

/**
 * A plugin-owned, non-focusable [JBPopup] with the Kiro skill list ([SkillSuggestionList]), shown above the Specy
 * prompt box like the JetBrains Air popup. It is non-focusable so typing keeps going to the prompt; rows pick on
 * pointer press. Modeled on the comment mention popup.
 */
internal class SkillSuggestionPopup(
    private val owner: Component,
    suggestions: SkillSuggestions,
    chooseShortcut: String,
    onPick: (KiroSkill) -> Unit,
    private val onClosedExternally: () -> Unit
) {
    // Swing pixels (already scaled), from the prompt box bounds.
    private var currentWidth = JBUI.scale(SKILL_POPUP_MIN_WIDTH)

    // Logical pixels, scaled when the popup is sized.

    private var currentHeight = skillPopupHeight(rowCount = 1)

    private var shown = false

    private var disposed = false

    private val content = object : JPanel(BorderLayout()) {
        override fun getPreferredSize(): Dimension {
            return Dimension(currentWidth, JBUI.scale(currentHeight))
        }
    }.apply {
        isOpaque = false
        add(
            compose(config = { isFocusable = false }) {
                SkillSuggestionList(state = suggestions.state.value, chooseShortcut = chooseShortcut, onPick = onPick)
            },
            BorderLayout.CENTER
        )
    }

    private val popup: JBPopup = JBPopupFactory.getInstance()
        .createComponentPopupBuilder(content, null)
        .setFocusable(false)
        .setRequestFocus(false)
        .setCancelOnClickOutside(true)
        .setCancelOnWindowDeactivation(true)
        .setCancelKeyEnabled(false)
        .setResizable(false)
        .setMovable(false)
        .setShowShadow(true)
        .addListener(object : JBPopupListener {
            override fun onClosed(event: LightweightWindowEvent) {
                onClosedExternally()
            }
        })
        .createPopup()

    private val ancestorListener = object : AncestorListener {
        override fun ancestorAdded(event: AncestorEvent) = Unit

        override fun ancestorMoved(event: AncestorEvent) {
            close()
        }

        override fun ancestorRemoved(event: AncestorEvent) {
            close()
        }
    }

    /**
     * Sets the popup size: [width] in Swing pixels (raised to [SKILL_POPUP_MIN_WIDTH], scaled) and [height] in
     * unscaled logical pixels, as [skillPopupHeight] gives it.
     */
    fun update(width: Int, height: Int) {
        val newWidth = width.coerceAtLeast(JBUI.scale(SKILL_POPUP_MIN_WIDTH))
        if (newWidth == currentWidth && height == currentHeight) {
            return
        }
        currentWidth = newWidth
        currentHeight = height
        if (shown && !disposed) {
            popup.size = Dimension(currentWidth, JBUI.scale(currentHeight))
        }
    }

    /** Shows the popup at [point], or moves it there on later calls. */
    fun showAt(point: RelativePoint) {
        if (disposed) {
            return
        }
        if (!shown) {
            shown = true
            (owner as? JComponent)?.addAncestorListener(ancestorListener)
            LOG.debug("Showing the Kiro skill suggestion popup")
            popup.show(point)
        } else {
            popup.setLocation(point.screenPoint)
        }
    }

    /** Cancels the popup when it has not been closed yet. */
    fun close() {
        if (disposed) {
            return
        }
        disposed = true
        (owner as? JComponent)?.removeAncestorListener(ancestorListener)
        LOG.debug("Closing the Kiro skill suggestion popup")
        popup.cancel()
    }

    companion object {
        private val LOG = logger<SkillSuggestionPopup>()
    }
}

/**
 * Where the skill popup goes, in Swing pixels relative to the popup owner (Compose root pixels divided by [density]):
 * left-aligned with the prompt box and a popup of [popupHeight] Swing pixels plus [gap] above it, or [gap] below it
 * when [above] is false (no room above).
 */
internal fun skillPopupLocation(promptBoundsInRoot: Rect, popupHeight: Int, density: Float, above: Boolean = true, gap: Int = SKILL_POPUP_GAP): Point {
    val safeDensity = if (density <= 0f) 1f else density
    val x = (promptBoundsInRoot.left / safeDensity).roundToInt()
    val y = if (above) {
        (promptBoundsInRoot.top / safeDensity).roundToInt() - popupHeight - gap
    } else {
        (promptBoundsInRoot.bottom / safeDensity).roundToInt() + gap
    }
    return Point(x, y)
}