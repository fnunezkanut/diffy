package com.github.fnunezkanut.bbcloud.ui.specy

import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class SpecyUiStateTest {
    @Test
    fun `isAvailable - should offer Specy only in a project with a working kiro-cli`() {
        // WHEN / THEN
        assertSoftly {
            SpecyUiState(isKiroConfigured = true, hasProject = true).isAvailable shouldBe true
            SpecyUiState(isKiroConfigured = false, hasProject = true).isAvailable shouldBe false
            SpecyUiState(isKiroConfigured = true, hasProject = false).isAvailable shouldBe false
            SpecyUiState().isAvailable shouldBe false
        }
    }

    @Test
    fun `isSpecyAvailable - should depend only on kiro-cli and the project root, not on a Bitbucket sign-in`() {
        // GIVEN
        // A user with kiro-cli and nothing else set up in Diffy. Adding another input here (for example a Bitbucket
        // gate) must break this test on purpose: Specy needs only kiro-cli.
        val onlyKiroCli = SpecyUiState(isKiroConfigured = true, hasProject = true)

        // WHEN
        val available = isSpecyAvailable(isKiroConfigured = onlyKiroCli.isKiroConfigured, hasProject = onlyKiroCli.hasProject)

        // THEN
        assertSoftly {
            available shouldBe true
            onlyKiroCli.isAvailable shouldBe true
        }
    }
}