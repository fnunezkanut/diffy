package com.github.fnunezkanut.bbcloud.ui.pullrequest.editor

import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class PullRequestOverviewVisibilityTest {
    private fun inputs(
        isPullRequestWorkTree: Boolean = true,
        boundPullRequestId: Long? = 42L,
        organizationUrlConfigured: Boolean = true
    ): PullRequestOverviewInputs {
        return PullRequestOverviewInputs(
            isPullRequestWorkTree = isPullRequestWorkTree,
            boundPullRequestId = boundPullRequestId,
            organizationUrlConfigured = organizationUrlConfigured
        )
    }

    @Test
    fun `visiblePullRequestId - shows the bound pull request in a PR work tree`() {
        // GIVEN
        val inputs = inputs()

        // WHEN
        val result = PullRequestOverviewVisibility.visiblePullRequestId(inputs = inputs)

        // THEN
        result shouldBe 42L
    }

    @Test
    fun `visiblePullRequestId - hides outside a PR work tree`() {
        // GIVEN
        val inputs = inputs(isPullRequestWorkTree = false)

        // WHEN
        val result = PullRequestOverviewVisibility.visiblePullRequestId(inputs = inputs)

        // THEN
        result.shouldBeNull()
    }

    @Test
    fun `visiblePullRequestId - hides while the work tree has no binding`() {
        // GIVEN
        val inputs = inputs(boundPullRequestId = null)

        // WHEN
        val result = PullRequestOverviewVisibility.visiblePullRequestId(inputs = inputs)

        // THEN
        result.shouldBeNull()
    }

    @Test
    fun `visiblePullRequestId - hides while no organization URL is configured`() {
        // GIVEN
        val inputs = inputs(organizationUrlConfigured = false)

        // WHEN
        val result = PullRequestOverviewVisibility.visiblePullRequestId(inputs = inputs)

        // THEN
        result.shouldBeNull()
    }
}