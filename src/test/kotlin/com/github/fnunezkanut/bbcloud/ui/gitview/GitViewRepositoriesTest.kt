package com.github.fnunezkanut.bbcloud.ui.gitview

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Path

@Tag("unit")
class GitViewRepositoriesTest {
    @Test
    fun `hasRepositories - should be false when there are no repositories`() {
        // GIVEN
        val repositories = GitViewRepositories(all = emptyList(), selected = null)

        // WHEN
        val result = repositories.hasRepositories

        // THEN
        result shouldBe false
    }

    @Test
    fun `hasRepositories - should be true when the project has a repository`() {
        // GIVEN
        val repositories = GitViewRepositories(
            all = listOf(GitViewRepository(root = Path.of("/repo"))),
            selected = null
        )

        // WHEN
        val result = repositories.hasRepositories

        // THEN
        result shouldBe true
    }

    @Test
    fun `hasRepositories - should ignore the selected repository when all is empty`() {
        // GIVEN
        val repositories = GitViewRepositories(
            all = emptyList(),
            selected = GitViewRepository(root = Path.of("/repo"))
        )

        // WHEN
        val result = repositories.hasRepositories

        // THEN
        result shouldBe false
    }
}