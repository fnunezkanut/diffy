package com.github.fnunezkanut.bbcloud.ui.pullrequest.create

import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class NewPullRequestDescriptionGenerationRulesTest {
    private val ready = NewPullRequestUiState(
        branchesLoad = BranchesLoad.Loaded,
        selectedSource = "feature",
        selectedDestination = "main",
        kiroDescriptionAvailable = true
    )

    @Test
    fun `isGenerationEnabled - true for a ready form`() {
        // GIVEN
        val state = ready

        // WHEN
        val enabled = NewPullRequestDescriptionGenerationRules.isGenerationEnabled(state = state)

        // THEN
        enabled shouldBe true
    }

    @Test
    fun `isGenerationEnabled - false when a precondition is missing`() {
        // GIVEN
        val states = listOf(
            ready.copy(kiroDescriptionAvailable = false),
            ready.copy(branchesLoad = BranchesLoad.Loading),
            ready.copy(selectedSource = null),
            ready.copy(selectedDestination = "feature"),
            ready.copy(isSubmitting = true),
            ready.copy(descriptionGenerating = true)
        )

        // WHEN
        val results = states.map { state -> NewPullRequestDescriptionGenerationRules.isGenerationEnabled(state = state) }

        // THEN
        results shouldBe List(states.size) { false }
    }

    @Test
    fun `disabledReasonKey - explains missing or equal branches only`() {
        // GIVEN
        val same = ready.copy(selectedDestination = "feature")
        val missing = ready.copy(selectedSource = null)

        // WHEN
        val reasons = listOf(
            NewPullRequestDescriptionGenerationRules.disabledReasonKey(state = ready),
            NewPullRequestDescriptionGenerationRules.disabledReasonKey(state = same),
            NewPullRequestDescriptionGenerationRules.disabledReasonKey(state = missing)
        )

        // THEN
        assertSoftly {
            reasons[0] shouldBe null
            reasons[1] shouldBe "newPr.description.kiro.pickBranches"
            reasons[2] shouldBe "newPr.description.kiro.pickBranches"
        }
    }
}