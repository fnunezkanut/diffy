package com.github.fnunezkanut.bbcloud.ui.pullrequest.editor

/** Where the "PR Overview" button is registered: after Run/Debug, or after the Air "New Session" button. */
internal enum class PullRequestOverviewPlacement {
    AfterRunWidget,
    AfterNewSession
}

/** The inputs the "PR Overview" button reads on each toolbar update, kept platform-free for unit tests. */
internal data class PullRequestOverviewInputs(
    val placement: PullRequestOverviewPlacement,
    val airNewSessionRegistered: Boolean,
    val isPullRequestWorkTree: Boolean,
    val boundPullRequestId: Long?,
    val organizationUrlConfigured: Boolean
)

/** Pure decisions of the "PR Overview" main toolbar button. */
internal object PullRequestOverviewVisibility {
    /**
     * Returns the pull request id the button opens, or null when the button must be hidden.
     *
     * The button is hidden in an ordinary project, while the work tree context has no binding, while no
     * organization URL is configured, and, for the Run/Debug placement, while the Air "New Session" button exists
     * (the Air placement is shown instead).
     */
    fun visiblePullRequestId(inputs: PullRequestOverviewInputs): Long? {
        if (inputs.placement == PullRequestOverviewPlacement.AfterRunWidget && inputs.airNewSessionRegistered) {
            return null
        }
        // The Air-placed copy hides itself when Air no longer registers "New Session", so the two copies are never
        // visible together.
        if (inputs.placement == PullRequestOverviewPlacement.AfterNewSession && !inputs.airNewSessionRegistered) {
            return null
        }
        if (!inputs.isPullRequestWorkTree || !inputs.organizationUrlConfigured) {
            return null
        }
        return inputs.boundPullRequestId
    }
}