package com.github.fnunezkanut.bbcloud.ui.workthread

import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import java.awt.AWTEvent
import java.awt.Component
import java.awt.KeyboardFocusManager
import java.awt.Toolkit
import java.awt.event.AWTEventListener
import java.awt.event.KeyEvent
import java.awt.event.MouseEvent
import java.beans.PropertyChangeListener
import javax.swing.SwingUtilities
import javax.swing.Timer

/** How many times the guard gives the focus back before it stops, which caps any ping-pong with the plan editor. */
private const val MAX_PLAN_EDITOR_REFOCUSES = 3

/** How long after an automatic plan open the guard watches for the plan editor taking the focus. */
private const val PLAN_EDITOR_FOCUS_GUARD_MILLIS = 3_000L

private const val FOCUS_OWNER_PROPERTY = "focusOwner"

/**
 * Decides when to give the focus back to Specy after the plan was opened in the Markdown preview without focus.
 *
 * The plan editor opens asynchronously: `TextEditorWithPreview.openPreviewForFile` returns before the editor and its
 * preview are built, and the editor takes the focus once it is ready, after Specy was already activated again. While
 * armed, every focus change into the plan editor ([isInPlanEditor]) calls [onRefocus]. The guard disarms after
 * [maxRefocuses] calls, on the user's first mouse press or key press ([onUserInput]), and on [disarm] (the time is up).
 */
internal class PlanEditorFocusGuard(
    private val isInPlanEditor: (Component) -> Boolean,
    private val onRefocus: () -> Unit,
    private val maxRefocuses: Int = MAX_PLAN_EDITOR_REFOCUSES
) {
    private var armed = true
    private var refocuses = 0

    val isArmed: Boolean
        get() {
            return armed
        }

    fun onFocusOwnerChanged(owner: Component?) {
        if (!armed || owner == null || !isInPlanEditor(owner)) {
            return
        }
        refocuses++
        onRefocus()
        if (refocuses >= maxRefocuses) {
            disarm()
        }
    }

    /** The user clicked or typed, so the focus now follows the user. */
    fun onUserInput() {
        disarm()
    }

    fun disarm() {
        armed = false
    }
}

/**
 * Watches, for [durationMillis] after the plan editor for [planFile] was opened without focus, for that editor taking
 * the focus, and calls [onRefocus] when it does (see [PlanEditorFocusGuard]). Call on the EDT.
 */
internal fun installPlanEditorFocusGuard(
    project: Project,
    planFile: VirtualFile,
    durationMillis: Long = PLAN_EDITOR_FOCUS_GUARD_MILLIS,
    onRefocus: () -> Unit
) {
    val guard = PlanEditorFocusGuard(
        isInPlanEditor = { component ->
            // The editor does not exist yet when the guard is installed, so the list is read at event time.
            FileEditorManager.getInstance(project).getAllEditorList(planFile).any { editor ->
                SwingUtilities.isDescendingFrom(component, editor.component)
            }
        },
        onRefocus = {
            if (!project.isDisposed) {
                PLAN_FOCUS_GUARD_LOG.debug("The plan editor took focus after the plan was opened; giving it back to Specy")
                onRefocus()
            }
        }
    )
    PlanEditorFocusGuardInstallation(project = project, guard = guard, durationMillis = durationMillis).install()
}

/** The AWT listeners and timer that feed one [PlanEditorFocusGuard], removed exactly once. */
private class PlanEditorFocusGuardInstallation(private val project: Project, private val guard: PlanEditorFocusGuard, durationMillis: Long) {
    private var removed = false

    private val focusListener = PropertyChangeListener { event ->
        if (project.isDisposed) {
            remove()
        } else {
            guard.onFocusOwnerChanged(owner = event.newValue as? Component)
            removeIfDisarmed()
        }
    }

    private val inputListener = AWTEventListener { event ->
        if (project.isDisposed) {
            remove()
        } else if (event.id == MouseEvent.MOUSE_PRESSED || event.id == KeyEvent.KEY_PRESSED) {
            guard.onUserInput()
            removeIfDisarmed()
        }
    }

    private val timer = Timer(durationMillis.toInt()) {
        guard.disarm()
        remove()
    }.apply {
        isRepeats = false
    }

    fun install() {
        KeyboardFocusManager.getCurrentKeyboardFocusManager().addPropertyChangeListener(FOCUS_OWNER_PROPERTY, focusListener)
        Toolkit.getDefaultToolkit().addAWTEventListener(inputListener, AWTEvent.MOUSE_EVENT_MASK or AWTEvent.KEY_EVENT_MASK)
        timer.start()
    }

    private fun removeIfDisarmed() {
        if (!guard.isArmed) {
            remove()
        }
    }

    private fun remove() {
        if (removed) {
            return
        }
        removed = true
        guard.disarm()
        KeyboardFocusManager.getCurrentKeyboardFocusManager().removePropertyChangeListener(FOCUS_OWNER_PROPERTY, focusListener)
        Toolkit.getDefaultToolkit().removeAWTEventListener(inputListener)
        timer.stop()
    }
}

private val PLAN_FOCUS_GUARD_LOG = logger<PlanEditorFocusGuard>()