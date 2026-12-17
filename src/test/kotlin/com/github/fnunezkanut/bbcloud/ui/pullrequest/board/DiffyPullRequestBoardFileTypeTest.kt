package com.github.fnunezkanut.bbcloud.ui.pullrequest.board

import com.github.fnunezkanut.bbcloud.DiffyBundle
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class DiffyPullRequestBoardFileTypeTest {
    @Test
    fun `file type - should describe the read-only in-memory Kanban tab`() {
        // GIVEN the board file type
        val fileType = DiffyPullRequestBoardFileType

        // WHEN its metadata is read
        val name = fileType.name
        val description = fileType.description
        val extension = fileType.defaultExtension
        val binary = fileType.isBinary
        val readOnly = fileType.isReadOnly

        // THEN it is a non-binary read-only type with the board name and extension
        assertSoftly {
            name shouldBe "Bitbucket Cloud PR Kanban"
            description shouldBe DiffyBundle.message("fileType.pullRequestBoard.description")
            extension shouldBe "prkanban"
            binary shouldBe false
            readOnly shouldBe true
            DiffyPullRequestBoardVirtualFile.FILE_NAME shouldBe "kanban.pr"
        }
    }
}