package com.github.fnunezkanut.bbcloud.ui.gitview

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Path

@Tag("unit")
class GitViewRepositoryLabelsTest {
    private fun repository(root: String, slug: String? = null): GitViewRepository {
        return GitViewRepository(root = Path.of(root), repoSlug = slug)
    }

    @Test
    fun `labels - should use the display name for the root repository`() {
        // GIVEN
        val repositories = listOf(repository("/p/diffy", slug = "diffy-slug"))

        // WHEN
        val labels = GitViewRepositoryLabels.labels(projectBasePath = Path.of("/p/diffy"), repositories = repositories)

        // THEN
        labels shouldBe mapOf(Path.of("/p/diffy") to "diffy-slug")
    }

    @Test
    fun `labels - should use the relative path for a nested repository`() {
        // GIVEN
        val repositories = listOf(repository("/p/diffy/libs/core"))

        // WHEN
        val labels = GitViewRepositoryLabels.labels(projectBasePath = Path.of("/p/diffy"), repositories = repositories)

        // THEN
        labels shouldBe mapOf(Path.of("/p/diffy/libs/core") to "libs/core")
    }

    @Test
    fun `labels - should append the absolute path for a repository outside the project`() {
        // GIVEN
        val repositories = listOf(repository("/other/tools"))

        // WHEN
        val labels = GitViewRepositoryLabels.labels(projectBasePath = Path.of("/p/diffy"), repositories = repositories)

        // THEN
        labels shouldBe mapOf(Path.of("/other/tools") to "tools (/other/tools)")
    }

    @Test
    fun `labels - should disambiguate equal labels with the absolute path`() {
        // GIVEN
        val repositories = listOf(repository("/a/tools"), repository("/b/tools"))

        // WHEN
        val labels = GitViewRepositoryLabels.labels(projectBasePath = null, repositories = repositories)

        // THEN
        labels shouldBe mapOf(
            Path.of("/a/tools") to "tools (/a/tools)",
            Path.of("/b/tools") to "tools (/b/tools)"
        )
    }

    @Test
    fun `labels - should fall back to the display name without a project base path`() {
        // GIVEN
        val repositories = listOf(repository("/a/one"), repository("/b/two"))

        // WHEN
        val labels = GitViewRepositoryLabels.labels(projectBasePath = null, repositories = repositories)

        // THEN
        labels shouldBe mapOf(Path.of("/a/one") to "one", Path.of("/b/two") to "two")
    }
}