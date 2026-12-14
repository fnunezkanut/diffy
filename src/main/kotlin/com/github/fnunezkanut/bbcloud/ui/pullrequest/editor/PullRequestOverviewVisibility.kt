package com.github.fnunezkanut.bbcloud.ui.pullrequest.editor

/** The inputs the "PR Overview" button reads on each toolbar update, kept platform-free for unit tests. */
internal data class PullRequestOverviewInputs(val isPullRequestWorkTree: Boolean, val boundPullRequestId: Long?, val organizationUrlConfigured: Boolean)

/** Pure decisions of the "PR Overview" main toolbar button. */
internal object PullRequestOverviewVisibility {
    /**
     * Returns the pull request id the button opens, or null when the button must be hidden.
     *
     * The button is hidden in an ordinary project, while the work tree context has no binding, and while no
     * organization URL is configured.
     */
    fun visiblePullRequestId(inputs: PullRequestOverviewInputs): Long? {
        if (!inputs.isPullRequestWorkTree || !inputs.organizationUrlConfigured) {
            return null
        }
        return inputs.boundPullRequestId
    }
}