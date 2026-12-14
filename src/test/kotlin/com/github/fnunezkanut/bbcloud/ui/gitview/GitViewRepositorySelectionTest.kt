package com.github.fnunezkanut.bbcloud.ui.gitview

import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Path

@Tag("unit")
class GitViewRepositorySelectionTest {
    private val first = GitViewRepository(root = Path.of("/p/first"))
    private val second = GitViewRepository(root = Path.of("/p/second"))

    @Test
    fun `resolve - should select the remembered root when it is present`() {
        // WHEN
        val result = GitViewRepositorySelection.resolve(ordered = listOf(first, second), rememberedRoot = second.root)

        // THEN
        result shouldBe second
    }

    @Test
    fun `resolve - should select the first entry when the remembered root is missing`() {
        // WHEN
        val result = GitViewRepositorySelection.resolve(ordered = listOf(first, second), rememberedRoot = Path.of("/p/gone"))

        // THEN
        result shouldBe first
    }

    @Test
    fun `resolve - should select the first entry without a remembered root`() {
        // WHEN
        val result = GitViewRepositorySelection.resolve(ordered = listOf(first, second), rememberedRoot = null)

        // THEN
        result shouldBe first
    }

    @Test
    fun `resolve - should return null for an empty list`() {
        // WHEN
        val result = GitViewRepositorySelection.resolve(ordered = emptyList(), rememberedRoot = first.root)

        // THEN
        result.shouldBeNull()
    }
}