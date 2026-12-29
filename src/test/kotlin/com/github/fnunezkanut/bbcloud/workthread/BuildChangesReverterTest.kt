package com.github.fnunezkanut.bbcloud.workthread

import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

@Tag("unit")
class BuildChangesReverterTest {
    @TempDir
    lateinit var repositoryRoot: Path

    private fun file(path: String, status: BuildFileStatus): BuildChangedFile {
        return BuildChangedFile(
            repositoryRoot = repositoryRoot,
            path = path,
            displayPath = path,
            status = status,
            linesAdded = 1,
            linesRemoved = 1,
            isBinary = false
        )
    }

    private fun actionFor(path: String, status: BuildFileStatus, mode: String?): BuildRevertAction {
        return revertActionFor(
            file = file(path = path, status = status),
            mode = mode,
            target = repositoryRoot.resolve(path),
            repositoryRoot = repositoryRoot
        )
    }

    @Test
    fun `revertActionFor - should delete an added file`() {
        // WHEN
        val action = actionFor(path = "src/New.kt", status = BuildFileStatus.Added, mode = null)

        // THEN
        action shouldBe BuildRevertAction.Delete
    }

    @Test
    fun `revertActionFor - should refuse an added folder`() {
        // GIVEN
        Files.createDirectories(repositoryRoot.resolve("generated"))

        // WHEN
        val action = actionFor(path = "generated", status = BuildFileStatus.Added, mode = null)

        // THEN
        action.shouldBeInstanceOf<BuildRevertAction.Refuse>()
    }

    @Test
    fun `revertActionFor - should write a modified file and keep it not executable`() {
        // WHEN
        val action = actionFor(path = "src/Main.kt", status = BuildFileStatus.Modified, mode = "100644")

        // THEN
        action shouldBe BuildRevertAction.Write(executable = false)
    }

    @Test
    fun `revertActionFor - should restore a deleted executable file with its executable bit`() {
        // WHEN
        val action = actionFor(path = "bin/run.sh", status = BuildFileStatus.Deleted, mode = "100755")

        // THEN
        action shouldBe BuildRevertAction.Write(executable = true)
    }

    @Test
    fun `revertActionFor - should refuse symlinks and submodules`() {
        // WHEN
        val symlink = actionFor(path = "link", status = BuildFileStatus.Modified, mode = "120000")
        val submodule = actionFor(path = "libs/sub", status = BuildFileStatus.Deleted, mode = "160000")

        // THEN
        symlink.shouldBeInstanceOf<BuildRevertAction.Refuse>()
        submodule.shouldBeInstanceOf<BuildRevertAction.Refuse>()
    }

    @Test
    fun `revertActionFor - should refuse a path outside the repository`() {
        // WHEN
        val action = actionFor(path = "../x", status = BuildFileStatus.Modified, mode = "100644")

        // THEN
        action.shouldBeInstanceOf<BuildRevertAction.Refuse>()
    }

    @Test
    fun `revertActionFor - should refuse a file without content before the build`() {
        // WHEN
        val action = actionFor(path = "src/Main.kt", status = BuildFileStatus.Modified, mode = null)

        // THEN
        action.shouldBeInstanceOf<BuildRevertAction.Refuse>()
    }
}