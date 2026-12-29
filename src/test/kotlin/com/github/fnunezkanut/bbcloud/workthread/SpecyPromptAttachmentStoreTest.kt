package com.github.fnunezkanut.bbcloud.workthread

import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

@Tag("unit")
class SpecyPromptAttachmentStoreTest {
    @TempDir
    lateinit var dir: Path

    private fun file(relative: String, text: String = "x"): Path {
        val path = dir.resolve(relative)
        Files.createDirectories(path.parent)
        Files.writeString(path, text)
        return path
    }

    private fun store(size: (Path) -> Long = { Files.size(it) }): SpecyPromptAttachmentStore {
        return SpecyPromptAttachmentStore(
            tempRoot = dir.resolve("temp"),
            size = size
        )
    }

    @Test
    fun `prepare - should keep a file inside the project where it is`() {
        // GIVEN
        val project = dir.resolve("project")
        val inside = file("project/src/Foo.kt")

        // WHEN
        val result = store().prepare(projectRoot = project, planFileName = "20261229-105019.plan.md", files = listOf(inside))

        // THEN
        result.attachments.map { it.path } shouldBe listOf(inside)
    }

    @Test
    fun `prepare - should copy an outside file and rename clashes`() {
        // GIVEN
        val project = dir.resolve("project")
        val first = file("a/shot.png", "one")
        val second = file("b/shot.png", "two")

        // WHEN
        val result = store().prepare(
            projectRoot = project,
            planFileName = "20261229-105019.plan.md",
            files = listOf(first, second)
        )

        // THEN
        val folder = dir.resolve("temp/diffy-specy-attachments/20261229-105019")
        assertSoftly {
            result.attachments.map { it.path } shouldBe listOf(folder.resolve("shot.png"), folder.resolve("shot (2).png"))
            result.attachments.map { it.displayName } shouldBe listOf("shot.png", "shot.png")
            result.attachments.all { it.isImage } shouldBe true
            Files.readString(folder.resolve("shot (2).png")) shouldBe "two"
        }
    }

    @Test
    fun `prepare - should skip missing and too large files with counts`() {
        // GIVEN
        val project = dir.resolve("project")
        val big = file("big.bin")
        val missing = dir.resolve("gone.png")

        // WHEN
        val result = store(size = { SpecyPromptAttachmentPolicy.MAX_COPY_BYTES + 1 }).prepare(
            projectRoot = project,
            planFileName = "20261229-105019.plan.md",
            files = listOf(big, missing)
        )

        // THEN
        assertSoftly {
            result.attachments shouldBe emptyList()
            result.skippedMissing shouldBe 1
            result.skippedTooLarge shouldBe 1
            result.notSent shouldBe 2
        }
    }

    @Test
    fun `deleteFolder - should remove the folder unless another plan shares it`() {
        // GIVEN
        val store = store()
        val project = dir.resolve("project")
        store.prepare(projectRoot = project, planFileName = "20261229-105019.plan.md", files = listOf(file("a/x.txt")))
        val folder = store.folder(planFileName = "20261229-105019.plan.md")

        // WHEN
        store.deleteFolder(planFileName = "20261229-105019.plan.md", otherPlanFileNames = listOf("20261229-105019.Login.plan.md"))
        val keptWhileShared = Files.exists(folder)
        store.deleteFolder(planFileName = "20261229-105019.plan.md", otherPlanFileNames = listOf("20261230-101010.plan.md"))

        // THEN
        assertSoftly {
            keptWhileShared shouldBe true
            Files.exists(folder) shouldBe false
        }
    }

    @Test
    fun `folderName - should use the timestamp prefix or the stem`() {
        // GIVEN
        val store = store()

        // WHEN
        val names = listOf(
            "20261229-105019.plan.md",
            "20261229-105019.AddLogin.plan.md",
            "20261229-105019-2.plan.md",
            "plan_1798449491_x.md",
            "notes.md"
        ).map { store.folderName(planFileName = it) }

        // THEN
        names shouldBe listOf("20261229-105019", "20261229-105019", "20261229-105019-2", "plan_1798449491_x", "notes")
    }
}