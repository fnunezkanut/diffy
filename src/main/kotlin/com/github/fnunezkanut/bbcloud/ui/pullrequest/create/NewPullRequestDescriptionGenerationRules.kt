package com.github.fnunezkanut.bbcloud.ui.pullrequest.create

/** Pure rules for whether the Kiro description button of the new pull request form can start a request. */
object NewPullRequestDescriptionGenerationRules {
    /** True when a request can start: Kiro is available, the branches are chosen and differ, and nothing runs yet. */
    fun isGenerationEnabled(state: NewPullRequestUiState): Boolean {
        val source = state.selectedSource
        val destination = state.selectedDestination
        return state.kiroDescriptionAvailable &&
            state.branchesLoad == BranchesLoad.Loaded &&
            source != null &&
            destination != null &&
            source != destination &&
            !state.isSubmitting &&
            !state.descriptionGenerating
    }

    /** The bundle key explaining why the button is disabled, or null when it is not disabled for a branch reason. */
    fun disabledReasonKey(state: NewPullRequestUiState): String? {
        val source = state.selectedSource
        val destination = state.selectedDestination
        return if (source == null || destination == null || source == destination) {
            "newPr.description.kiro.pickBranches"
        } else {
            null
        }
    }
}