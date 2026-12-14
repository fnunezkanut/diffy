package com.github.fnunezkanut.bbcloud.ui.gitview

import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Path

@Tag("unit")
class GitViewRepositoryTest {
    @Test
    fun `displayName - should be the repository slug when a Bitbucket remote exists`() {
        // GIVEN
        val repository = GitViewRepository(root = Path.of("/p/folder"), workspace = "acme", repoSlug = "diffy", remoteName = "origin")

        // WHEN
        val name = repository.displayName

        // THEN
        assertSoftly {
            name shouldBe "diffy"
            repository.hasBitbucketRemote shouldBe true
        }
    }

    @Test
    fun `displayName - should be the folder name without a Bitbucket remote`() {
        // GIVEN
        val repository = GitViewRepository(root = Path.of("/p/folder"))

        // WHEN
        val name = repository.displayName

        // THEN
        assertSoftly {
            name shouldBe "folder"
            repository.hasBitbucketRemote shouldBe false
        }
    }
}