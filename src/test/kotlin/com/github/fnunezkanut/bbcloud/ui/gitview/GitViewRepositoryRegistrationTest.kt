package com.github.fnunezkanut.bbcloud.ui.gitview

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Path

@Tag("unit")
class GitViewRepositoryRegistrationTest {
    private val base = Path.of("/w")
    private val exponential = Path.of("/w/exponential")
    private val nucleus = Path.of("/w/Nucleus")
    private val portfolio = Path.of("/w/portfolio")

    private fun rootsToAdd(
        discovered: List<Path>,
        mappedRoots: Set<Path> = emptySet(),
        noneMappedRoots: Set<Path> = emptySet(),
        previouslyAdded: Set<Path> = emptySet(),
        projectMappedToNone: Boolean = false
    ): List<Path> {
        return GitViewRepositoryRegistration.rootsToAdd(
            basePath = base,
            discovered = discovered,
            mappedRoots = mappedRoots,
            noneMappedRoots = noneMappedRoots,
            previouslyAdded = previouslyAdded,
            projectMappedToNone = projectMappedToNone
        )
    }

    @Test
    fun `rootsToAdd - should add every repository the IDE does not track`() {
        // GIVEN
        val discovered = listOf(exponential, nucleus, portfolio)

        // WHEN
        val result = rootsToAdd(discovered = discovered, mappedRoots = setOf(exponential))

        // THEN
        result shouldContainExactly listOf(nucleus, portfolio)
    }

    @Test
    fun `rootsToAdd - should skip roots mapped to None`() {
        // GIVEN
        val discovered = listOf(nucleus, portfolio)

        // WHEN
        val result = rootsToAdd(discovered = discovered, noneMappedRoots = setOf(nucleus))

        // THEN
        result shouldContainExactly listOf(portfolio)
    }

    @Test
    fun `rootsToAdd - should not add a root again after the user removed its mapping`() {
        // GIVEN
        val discovered = listOf(nucleus, portfolio)

        // WHEN
        val result = rootsToAdd(discovered = discovered, previouslyAdded = setOf(nucleus))

        // THEN
        result shouldContainExactly listOf(portfolio)
    }

    @Test
    fun `rootsToAdd - should add nothing when the project is mapped to None`() {
        // GIVEN
        val discovered = listOf(nucleus, portfolio)

        // WHEN
        val result = rootsToAdd(discovered = discovered, projectMappedToNone = true)

        // THEN
        result.shouldBeEmpty()
    }

    @Test
    fun `rootsToAdd - should ignore clones inside a project folder that is a repository`() {
        // GIVEN
        val discovered = listOf(base, nucleus)

        // WHEN
        val result = rootsToAdd(discovered = discovered, mappedRoots = setOf(base))

        // THEN
        result.shouldBeEmpty()
    }

    @Test
    fun `rootsToAdd - should add an untracked project folder repository without its nested clones`() {
        // GIVEN
        val discovered = listOf(base, nucleus)

        // WHEN
        val result = rootsToAdd(discovered = discovered)

        // THEN
        result shouldContainExactly listOf(base)
    }

    @Test
    fun `rootsToAdd - should compare normalized paths`() {
        // GIVEN
        val discovered = listOf(Path.of("/w/Nucleus/../Nucleus"))

        // WHEN
        val result = rootsToAdd(discovered = discovered, mappedRoots = setOf(nucleus))

        // THEN
        result.shouldBeEmpty()
    }
}