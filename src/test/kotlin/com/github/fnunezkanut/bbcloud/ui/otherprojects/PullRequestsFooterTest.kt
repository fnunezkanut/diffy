package com.github.fnunezkanut.bbcloud.ui.otherprojects

import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.bitbucket.ProjectRepositoryStatus
import com.intellij.openapi.util.io.FileUtil
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldEndWith
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class PullRequestsFooterTest {
    private val folder = ProjectFolderLabel(name = "diffy", fullPath = "/Users/me/Projects/diffy")

    @Nested
    inner class CurrentProjectFooterNoteOf {
        @Test
        fun `currentProjectFooterNoteOf - should return the folder for a project that is not a Bitbucket repository`() {
            // GIVEN
            val status = ProjectRepositoryStatus.NotFound(repositoryWebUrl = "https://bitbucket.org/ws/diffy")

            // WHEN
            val result = currentProjectFooterNoteOf(status = status, folder = folder)

            // THEN
            result shouldBe CurrentProjectFooterNote.NotBitbucketProject(folder = folder)
        }

        @Test
        fun `currentProjectFooterNoteOf - should return null for a verified repository`() {
            // GIVEN
            val status = ProjectRepositoryStatus.Found(repositoryWebUrl = "https://bitbucket.org/ws/diffy", avatarUrl = null)

            // WHEN
            val result = currentProjectFooterNoteOf(status = status, folder = folder)

            // THEN
            result shouldBe null
        }

        @Test
        fun `currentProjectFooterNoteOf - should return the no base path message without a local project path`() {
            // GIVEN
            val status = ProjectRepositoryStatus.NoLocalProjectPath

            // WHEN
            val result = currentProjectFooterNoteOf(status = status, folder = folder)

            // THEN
            result shouldBe CurrentProjectFooterNote.Message(text = DiffyBundle.message("main.project.noBasePath"))
        }

        @Test
        fun `currentProjectFooterNoteOf - should return the check failed messages with and without a url`() {
            // GIVEN
            val withUrl = ProjectRepositoryStatus.CheckFailed(repositoryWebUrl = "https://bitbucket.org/ws/diffy")
            val withoutUrl = ProjectRepositoryStatus.CheckFailed(repositoryWebUrl = null)

            // WHEN
            val withUrlResult = currentProjectFooterNoteOf(status = withUrl, folder = folder)
            val withoutUrlResult = currentProjectFooterNoteOf(status = withoutUrl, folder = folder)

            // THEN
            assertSoftly {
                withUrlResult shouldBe CurrentProjectFooterNote.Message(
                    text = DiffyBundle.message("main.project.checkFailed", "https://bitbucket.org/ws/diffy")
                )
                withoutUrlResult shouldBe CurrentProjectFooterNote.Message(
                    text = DiffyBundle.message("main.project.checkFailedGeneric")
                )
            }
        }
    }

    @Nested
    inner class ProjectFolderLabelOf {
        @Test
        fun `projectFolderLabelOf - should use the last path segment and the full path`() {
            // GIVEN
            val basePath = "/Users/me/Projects/diffy"

            // WHEN
            val result = projectFolderLabelOf(basePath = basePath, projectName = "Other Name")

            // THEN
            result shouldBe ProjectFolderLabel(name = "diffy", fullPath = FileUtil.toSystemDependentName(basePath))
        }

        @Test
        fun `projectFolderLabelOf - should ignore a trailing slash`() {
            // GIVEN
            val basePath = "/Users/me/Projects/diffy/"

            // WHEN
            val result = projectFolderLabelOf(basePath = basePath, projectName = "Other Name")

            // THEN
            result.name shouldBe "diffy"
        }

        @Test
        fun `projectFolderLabelOf - should fall back to the project name without a base path`() {
            // GIVEN
            val missing: String? = null
            val blank = ""

            // WHEN
            val missingResult = projectFolderLabelOf(basePath = missing, projectName = "diffy")
            val blankResult = projectFolderLabelOf(basePath = blank, projectName = "diffy")

            // THEN
            assertSoftly {
                missingResult shouldBe ProjectFolderLabel(name = "diffy", fullPath = null)
                blankResult shouldBe ProjectFolderLabel(name = "diffy", fullPath = null)
            }
        }
    }

    @Test
    fun `bundle - should phrase the scope note prefix and the warning suffix`() {
        // GIVEN
        val prefixKey = "otherProjects.attention.scopeNote.prefix"
        val suffixKey = "pullRequests.footer.notBitbucketProject.suffix"

        // WHEN
        val prefix = DiffyBundle.message(prefixKey)
        val suffix = DiffyBundle.message(suffixKey)

        // THEN
        assertSoftly {
            prefix shouldEndWith " "
            suffix shouldBe "is not a Bitbucket project, plugin functionality reduced"
        }
    }
}