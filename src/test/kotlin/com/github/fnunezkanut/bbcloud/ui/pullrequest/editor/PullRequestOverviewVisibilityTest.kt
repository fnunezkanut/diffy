package com.github.fnunezkanut.bbcloud.ui.pullrequest.editor

import io.kotest.assertions.assertSoftly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class PullRequestOverviewVisibilityTest {
    private fun inputs(
        placement: PullRequestOverviewPlacement = PullRequestOverviewPlacement.AfterRunWidget,
        airNewSessionRegistered: Boolean = false,
        isPullRequestWorkTree: Boolean = true,
        boundPullRequestId: Long? = 42L,
        organizationUrlConfigured: Boolean = true
    ): PullRequestOverviewInputs {
        return PullRequestOverviewInputs(
            placement = placement,
            airNewSessionRegistered = airNewSessionRegistered,
            isPullRequestWorkTree = isPullRequestWorkTree,
            boundPullRequestId = boundPullRequestId,
            organizationUrlConfigured = organizationUrlConfigured
        )
    }

    @Test
    fun `visiblePullRequestId - run widget placement without Air shows the bound pull request`() {
        // GIVEN
        val inputs = inputs()

        // WHEN
        val result = PullRequestOverviewVisibility.visiblePullRequestId(inputs = inputs)

        // THEN
        result shouldBe 42L
    }

    @Test
    fun `visiblePullRequestId - run widget placement hides when Air is present`() {
        // GIVEN
        val inputs = inputs(airNewSessionRegistered = true)

        // WHEN
        val result = PullRequestOverviewVisibility.visiblePullRequestId(inputs = inputs)

        // THEN
        result.shouldBeNull()
    }

    @Test
    fun `visiblePullRequestId - new session placement with Air shows the bound pull request`() {
        // GIVEN
        val inputs = inputs(
            placement = PullRequestOverviewPlacement.AfterNewSession,
            airNewSessionRegistered = true
        )

        // WHEN
        val result = PullRequestOverviewVisibility.visiblePullRequestId(inputs = inputs)

        // THEN
        result shouldBe 42L
    }

    @Test
    fun `visiblePullRequestId - hides outside a PR work tree for both placements`() {
        // GIVEN
        val runWidget = inputs(isPullRequestWorkTree = false)
        val newSession = inputs(
            placement = PullRequestOverviewPlacement.AfterNewSession,
            airNewSessionRegistered = true,
            isPullRequestWorkTree = false
        )

        // WHEN
        val runWidgetResult = PullRequestOverviewVisibility.visiblePullRequestId(inputs = runWidget)
        val newSessionResult = PullRequestOverviewVisibility.visiblePullRequestId(inputs = newSession)

        // THEN
        assertSoftly {
            runWidgetResult.shouldBeNull()
            newSessionResult.shouldBeNull()
        }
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

    @Test
    fun `visiblePullRequestId - new session placement hides when the Air action is not registered`() {
        // GIVEN
        val inputs = inputs(
            placement = PullRequestOverviewPlacement.AfterNewSession,
            airNewSessionRegistered = false
        )

        // WHEN
        val result = PullRequestOverviewVisibility.visiblePullRequestId(inputs = inputs)

        // THEN
        result.shouldBeNull()
    }
}