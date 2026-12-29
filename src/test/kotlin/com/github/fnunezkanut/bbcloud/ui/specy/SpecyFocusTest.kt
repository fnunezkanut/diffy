package com.github.fnunezkanut.bbcloud.ui.specy

import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class SpecyFocusTest {
    @Test
    fun `specyBecameActive - should be true when Specy was not active and now is`() {
        // GIVEN
        val wasActive = false
        val isActive = true

        // WHEN
        val result = specyBecameActive(wasActive = wasActive, isActive = isActive)

        // THEN
        result shouldBe true
    }

    @Test
    fun `specyBecameActive - should be false when Specy stays active, stays inactive or loses activation`() {
        // GIVEN
        val stillActive = Pair(true, true)
        val stillInactive = Pair(false, false)
        val deactivated = Pair(true, false)

        // WHEN
        val stillActiveResult = specyBecameActive(wasActive = stillActive.first, isActive = stillActive.second)
        val stillInactiveResult = specyBecameActive(wasActive = stillInactive.first, isActive = stillInactive.second)
        val deactivatedResult = specyBecameActive(wasActive = deactivated.first, isActive = deactivated.second)

        // THEN
        assertSoftly {
            stillActiveResult shouldBe false
            stillInactiveResult shouldBe false
            deactivatedResult shouldBe false
        }
    }
}