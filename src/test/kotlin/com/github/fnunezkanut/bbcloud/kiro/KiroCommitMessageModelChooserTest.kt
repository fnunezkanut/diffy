package com.github.fnunezkanut.bbcloud.kiro

import io.kotest.assertions.assertSoftly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class KiroCommitMessageModelChooserTest {
    private fun model(id: String, name: String = id, effortLevels: List<String> = emptyList()): KiroCliModel {
        return KiroCliModel(id = id, name = name, description = "", effortLevels = effortLevels, defaultEffort = null)
    }

    @Test
    fun `choose - should pick Haiku 5_5 among other models`() {
        // GIVEN
        val models = listOf(model(id = "auto"), model(id = "claude-sonnet-5.5"), model(id = "claude-haiku-5.5"))

        // WHEN
        val chosen = KiroCommitMessageModelChooser.choose(models = models)

        // THEN
        chosen shouldBe "claude-haiku-5.5"
    }

    @Test
    fun `choose - should fall back to auto when only an older Haiku is offered`() {
        // GIVEN
        val models = listOf(model(id = "auto"), model(id = "claude-haiku-4.5"))

        // WHEN
        val chosen = KiroCommitMessageModelChooser.choose(models = models)

        // THEN
        chosen shouldBe KiroCliSessionOptionsParser.AUTO_MODEL_ID
    }

    @Test
    fun `choose - should pick the newest Haiku`() {
        // GIVEN
        val models = listOf(model(id = "claude-haiku-5.5"), model(id = "claude-haiku-6.0"))

        // WHEN
        val chosen = KiroCommitMessageModelChooser.choose(models = models)

        // THEN
        chosen shouldBe "claude-haiku-6.0"
    }

    @Test
    fun `choose - should read a major version without a minor`() {
        // GIVEN
        val models = listOf(model(id = "claude-haiku-5.5"), model(id = "claude-haiku-6"))

        // WHEN
        val chosen = KiroCommitMessageModelChooser.choose(models = models)

        // THEN
        chosen shouldBe "claude-haiku-6"
    }

    @Test
    fun `choose - should read a date suffix as minor zero and prefer the shorter id on a tie`() {
        // GIVEN
        val models = listOf(model(id = "claude-haiku-5-20270101"), model(id = "claude-haiku-5.5-20270101"), model(id = "claude-haiku-5.5"))

        // WHEN
        val chosen = KiroCommitMessageModelChooser.choose(models = models)

        // THEN
        chosen shouldBe "claude-haiku-5.5"
    }

    @Test
    fun `choose - should fall back to auto without a Haiku or without models`() {
        assertSoftly {
            KiroCommitMessageModelChooser.choose(models = listOf(model(id = "claude-sonnet-5.5"))) shouldBe "auto"
            KiroCommitMessageModelChooser.choose(models = emptyList()) shouldBe "auto"
        }
    }

    @Test
    fun `choose - should match a model by its name when the id has no version`() {
        // GIVEN
        val models = listOf(model(id = "fast-model", name = "Claude Haiku 5.5"))

        // WHEN
        val chosen = KiroCommitMessageModelChooser.choose(models = models)

        // THEN
        chosen shouldBe "fast-model"
    }

    @Test
    fun `effortFor - should return low only when the model offers it`() {
        assertSoftly {
            KiroCommitMessageModelChooser.effortFor(model = model(id = "m", effortLevels = listOf("low", "high"))) shouldBe "low"
            KiroCommitMessageModelChooser.effortFor(model = model(id = "m", effortLevels = listOf("high"))).shouldBeNull()
            KiroCommitMessageModelChooser.effortFor(model = null).shouldBeNull()
        }
    }
}