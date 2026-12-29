package com.github.fnunezkanut.bbcloud.workthread

import com.github.fnunezkanut.bbcloud.git.FolderTrash
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.time.Instant

@Tag("unit")
class SpecyPlanDeleterTest {
    @TempDir
    lateinit var root: Path

    private val trashed = mutableListOf<Path>()
    private val closed = mutableListOf<Path>()
    private val refreshed = mutableListOf<Path>()

    private class FakeTrash(private val available: Boolean, private val fails: Boolean, private val trashed: MutableList<Path>) : FolderTrash {
        override fun canMoveToTrash(path: Path): Boolean {
            return available
        }

        override fun moveToTrash(path: Path) {
            if (fails) {
                throw IOException("Trash refused")
            }
            Files.delete(path)
            trashed.add(path)
        }
    }

    private fun deleter(available: Boolean = true, fails: Boolean = false): SpecyPlanDeleter {
        return SpecyPlanDeleter(
            trash = FakeTrash(available = available, fails = fails, trashed = trashed),
            closeEditors = { path -> closed.add(path) },
            refreshFolder = { folder -> refreshed.add(folder) }
        )
    }

    private fun entry(path: Path): SpecyPlanEntry {
        return SpecyPlanEntry(
            path = path,
            fileName = path.fileName.toString(),
            recordName = path.fileName.toString().removeSuffix(".md"),
            planFileName = path.fileName.toString(),
            time = Instant.parse("2026-12-28T10:00:00Z")
        )
    }

    private fun plan(name: String): Path {
        val folder = WorkThreadPlanFile.plansFolder(projectRoot = root)
        Files.createDirectories(folder)
        return Files.writeString(folder.resolve(name), "# Plan\n")
    }

    @Test
    fun `moveToTrash - should close the editors, trash the file and refresh the folder`() {
        // GIVEN
        val path = plan(name = "notes.md")

        // WHEN
        val result = runBlocking { deleter().moveToTrash(projectRoot = root, entry = entry(path = path)) }

        // THEN
        assertSoftly {
            result shouldBe SpecyPlanDeleteResult.Trashed
            Files.exists(path) shouldBe false
            trashed shouldBe listOf(path.toAbsolutePath().normalize())
            closed shouldBe listOf(path.toAbsolutePath().normalize())
            refreshed shouldBe listOf(WorkThreadPlanFile.plansFolder(projectRoot = root).toAbsolutePath().normalize())
        }
    }

    @Test
    fun `moveToTrash - should delete nothing when the Trash is not available`() {
        // GIVEN
        val path = plan(name = "notes.md")

        // WHEN
        val result = runBlocking { deleter(available = false).moveToTrash(projectRoot = root, entry = entry(path = path)) }

        // THEN
        assertSoftly {
            result shouldBe SpecyPlanDeleteResult.TrashUnavailable
            Files.exists(path) shouldBe true
            closed shouldBe emptyList()
        }
    }

    @Test
    fun `moveToTrash - should refuse files outside the plans folder and symbolic links`() {
        // GIVEN
        val outside = Files.writeString(root.resolve("README.md"), "# Read me\n")
        val target = plan(name = "target.md")
        val link = Files.createSymbolicLink(WorkThreadPlanFile.plansFolder(projectRoot = root).resolve("link.md"), target)

        // WHEN
        val outsideResult = runBlocking { deleter().moveToTrash(projectRoot = root, entry = entry(path = outside)) }
        val linkResult = runBlocking { deleter().moveToTrash(projectRoot = root, entry = entry(path = link)) }

        // THEN
        assertSoftly {
            outsideResult shouldBe SpecyPlanDeleteResult.Refused
            linkResult shouldBe SpecyPlanDeleteResult.Refused
            Files.exists(outside) shouldBe true
            Files.exists(target) shouldBe true
            trashed shouldBe emptyList()
        }
    }

    @Test
    fun `moveToTrash - should report a file that is already gone`() {
        // GIVEN
        val path = WorkThreadPlanFile.plansFolder(projectRoot = root).resolve("gone.md")

        // WHEN
        val result = runBlocking { deleter().moveToTrash(projectRoot = root, entry = entry(path = path)) }

        // THEN
        result shouldBe SpecyPlanDeleteResult.Missing
    }

    @Test
    fun `moveToTrash - should report a failed move and keep the file`() {
        // GIVEN
        val path = plan(name = "notes.md")

        // WHEN
        val result = runBlocking { deleter(fails = true).moveToTrash(projectRoot = root, entry = entry(path = path)) }

        // THEN
        assertSoftly {
            result.shouldBeInstanceOf<SpecyPlanDeleteResult.Failed>()
            Files.exists(path) shouldBe true
        }
    }
}