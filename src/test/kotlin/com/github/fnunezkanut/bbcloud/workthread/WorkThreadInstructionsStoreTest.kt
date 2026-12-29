package com.github.fnunezkanut.bbcloud.workthread

import com.github.fnunezkanut.bbcloud.settings.DiffySettings
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class WorkThreadInstructionsStoreTest {
    private val settings = DiffySettings()
    private val store = WorkThreadInstructionsStore(settings = settings)

    @Test
    fun `save - should keep custom text for its template only`() {
        // GIVEN
        val text = "Custom plan instructions\r\nwith two lines"

        // WHEN
        store.save(template = WorkThreadInstructionTemplate.Plan, text = text)

        // THEN
        assertSoftly {
            settings.specyPlanInstructions shouldBe "Custom plan instructions\nwith two lines"
            store.customText(template = WorkThreadInstructionTemplate.Plan) shouldBe "Custom plan instructions\nwith two lines"
            store.editableText(template = WorkThreadInstructionTemplate.Plan) shouldBe "Custom plan instructions\nwith two lines"
            store.isCustomized(template = WorkThreadInstructionTemplate.Plan) shouldBe true
            store.isCustomized(template = WorkThreadInstructionTemplate.Implement) shouldBe false
            settings.specyImplementInstructions shouldBe ""
        }
    }

    @Test
    fun `save - should store nothing for the shipped text`() {
        // GIVEN
        val shipped = WorkThreadTurnInstructions.defaultEditableText(template = WorkThreadInstructionTemplate.Implement)

        // WHEN
        store.save(template = WorkThreadInstructionTemplate.Implement, text = shipped.replace("\n", "\r\n") + "\n  ")

        // THEN
        assertSoftly {
            settings.specyImplementInstructions shouldBe ""
            store.customText(template = WorkThreadInstructionTemplate.Implement).shouldBeNull()
            store.editableText(template = WorkThreadInstructionTemplate.Implement) shouldBe shipped
        }
    }

    @Test
    fun `save - should store nothing for blank text`() {
        // GIVEN
        settings.specyPlanInstructions = "Custom"

        // WHEN
        store.save(template = WorkThreadInstructionTemplate.Plan, text = " \n ")

        // THEN
        assertSoftly {
            settings.specyPlanInstructions shouldBe ""
            store.isCustomized(template = WorkThreadInstructionTemplate.Plan) shouldBe false
        }
    }

    @Test
    fun `reset - should go back to the shipped text`() {
        // GIVEN
        settings.specyImplementInstructions = "Custom"

        // WHEN
        store.reset(template = WorkThreadInstructionTemplate.Implement)

        // THEN
        assertSoftly {
            settings.specyImplementInstructions shouldBe ""
            store.editableText(template = WorkThreadInstructionTemplate.Implement) shouldBe
                WorkThreadTurnInstructions.defaultEditableText(template = WorkThreadInstructionTemplate.Implement)
        }
    }

    @Test
    fun `of - should share the plan template between Plan and Clarify`() {
        // WHEN / THEN
        assertSoftly {
            WorkThreadInstructionTemplate.of(kind = WorkThreadTurnKind.Plan) shouldBe WorkThreadInstructionTemplate.Plan
            WorkThreadInstructionTemplate.of(kind = WorkThreadTurnKind.Clarify) shouldBe WorkThreadInstructionTemplate.Plan
            WorkThreadInstructionTemplate.of(kind = WorkThreadTurnKind.Implement) shouldBe WorkThreadInstructionTemplate.Implement
        }
    }
}