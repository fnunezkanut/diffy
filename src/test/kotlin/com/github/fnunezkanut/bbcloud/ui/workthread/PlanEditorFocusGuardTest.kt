package com.github.fnunezkanut.bbcloud.ui.workthread

import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.awt.Component
import javax.swing.JPanel

@Tag("unit")
class PlanEditorFocusGuardTest {
    private val planEditor: Component = JPanel()
    private val otherComponent: Component = JPanel()
    private var refocusCount = 0

    private fun guard(maxRefocuses: Int = 3): PlanEditorFocusGuard {
        return PlanEditorFocusGuard(
            isInPlanEditor = { component -> component === planEditor },
            onRefocus = { refocusCount++ },
            maxRefocuses = maxRefocuses
        )
    }

    @Test
    fun `onFocusOwnerChanged - should refocus once when the plan editor takes focus`() {
        // GIVEN
        val guard = guard()

        // WHEN
        guard.onFocusOwnerChanged(owner = planEditor)

        // THEN
        assertSoftly {
            refocusCount shouldBe 1
            guard.isArmed shouldBe true
        }
    }

    @Test
    fun `onFocusOwnerChanged - should not refocus when another component takes focus`() {
        // GIVEN
        val guard = guard()

        // WHEN
        guard.onFocusOwnerChanged(owner = otherComponent)

        // THEN
        refocusCount shouldBe 0
    }

    @Test
    fun `onFocusOwnerChanged - should not refocus when nothing owns the focus`() {
        // GIVEN
        val guard = guard()

        // WHEN
        guard.onFocusOwnerChanged(owner = null)

        // THEN
        refocusCount shouldBe 0
    }

    @Test
    fun `onUserInput - should disarm so the plan editor keeps focus`() {
        // GIVEN
        val guard = guard()
        guard.onUserInput()

        // WHEN
        guard.onFocusOwnerChanged(owner = planEditor)

        // THEN
        assertSoftly {
            refocusCount shouldBe 0
            guard.isArmed shouldBe false
        }
    }

    @Test
    fun `disarm - should stop refocusing`() {
        // GIVEN
        val guard = guard()
        guard.disarm()

        // WHEN
        guard.onFocusOwnerChanged(owner = planEditor)

        // THEN
        assertSoftly {
            refocusCount shouldBe 0
            guard.isArmed shouldBe false
        }
    }

    @Test
    fun `onFocusOwnerChanged - should stop after the maximum number of refocuses`() {
        // GIVEN
        val guard = guard(maxRefocuses = 2)

        // WHEN
        repeat(times = 3) {
            guard.onFocusOwnerChanged(owner = planEditor)
        }

        // THEN
        assertSoftly {
            refocusCount shouldBe 2
            guard.isArmed shouldBe false
        }
    }
}