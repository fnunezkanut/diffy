package com.github.fnunezkanut.bbcloud.ui.gitview

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class GitViewRepositoryChoicesTest {
    @Test
    fun `showSelector - should be false without repositories`() {
        // GIVEN
        val choices = GitViewRepositoryChoices.EMPTY

        // WHEN
        val result = choices.showSelector

        // THEN
        result shouldBe false
    }

    @Test
    fun `showSelector - should be false with one repository`() {
        // GIVEN
        val choices = GitViewRepositoryChoices(labels = listOf("app"), selectedIndex = 0, onSelected = {})

        // WHEN
        val result = choices.showSelector

        // THEN
        result shouldBe false
    }

    @Test
    fun `showSelector - should be true with two repositories`() {
        // GIVEN
        val choices = GitViewRepositoryChoices(labels = listOf("app", "libs/core"), selectedIndex = 0, onSelected = {})

        // WHEN
        val result = choices.showSelector

        // THEN
        result shouldBe true
    }
}