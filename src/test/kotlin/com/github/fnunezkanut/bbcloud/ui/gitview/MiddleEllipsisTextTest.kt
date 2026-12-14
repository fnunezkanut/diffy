package com.github.fnunezkanut.bbcloud.ui.gitview

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class MiddleEllipsisTextTest {
    @Test
    fun `middleEllipsize - should keep text that fits`() {
        // GIVEN
        val text = "src/Main.kt"

        // WHEN
        val result = middleEllipsize(text = text, keep = 20)

        // THEN
        result shouldBe text
    }

    @Test
    fun `middleEllipsize - should keep the end of the text`() {
        // GIVEN
        val text = "src/main/kotlin/com/github/GitViewScreen.kt"

        // WHEN
        val result = middleEllipsize(text = text, keep = 21)

        // THEN
        result shouldBe "src/mai…tViewScreen.kt"
    }
}