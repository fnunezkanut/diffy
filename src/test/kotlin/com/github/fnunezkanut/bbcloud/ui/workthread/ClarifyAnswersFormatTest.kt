package com.github.fnunezkanut.bbcloud.ui.workthread

import com.github.fnunezkanut.bbcloud.workthread.PlanQuestionOption
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class ClarifyAnswersFormatTest {
    private val option = PlanQuestionOption(label = "3a", text = "Treat it as the stored institution", recommended = true)

    @Test
    fun `format - should write one line per answer and leave skipped questions out`() {
        // GIVEN
        val answers = listOf(
            ClarifyAnswer.Choice(number = 3, option = option),
            ClarifyAnswer.Other(number = 4, text = "  join only when\n  the name matches too "),
            ClarifyAnswer.Skip(number = 5)
        )

        // WHEN
        val text = ClarifyAnswersFormat.format(answers = answers, earlierText = "  ")

        // THEN
        text shouldBe "3: 3a (Treat it as the stored institution)\n4: Other: join only when the name matches too"
    }

    @Test
    fun `format - should keep the earlier prompt text below the answers`() {
        // GIVEN
        val answers = listOf(ClarifyAnswer.Choice(number = 3, option = option))

        // WHEN
        val text = ClarifyAnswersFormat.format(answers = answers, earlierText = "Also rename the dialog\n")

        // THEN
        text shouldBe "3: 3a (Treat it as the stored institution)\n\nAlso rename the dialog"
    }

    @Test
    fun `canFill - should need one answer and no blank Other answer`() {
        // GIVEN
        val choice = ClarifyAnswer.Choice(number = 3, option = option)
        val blankOther = ClarifyAnswer.Other(number = 4, text = " ")
        val skip = ClarifyAnswer.Skip(number = 5)

        // THEN
        assertSoftly {
            ClarifyAnswersFormat.canFill(answers = listOf(choice, skip)) shouldBe true
            ClarifyAnswersFormat.canFill(answers = listOf(choice, blankOther)) shouldBe false
            ClarifyAnswersFormat.canFill(answers = listOf(skip)) shouldBe false
            ClarifyAnswersFormat.canFill(answers = emptyList()) shouldBe false
        }
    }
}