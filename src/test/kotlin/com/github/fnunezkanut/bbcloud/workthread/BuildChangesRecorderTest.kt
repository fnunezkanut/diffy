package com.github.fnunezkanut.bbcloud.workthread

import com.github.fnunezkanut.bbcloud.git.view.GitProcessOutput
import com.github.fnunezkanut.bbcloud.git.view.GitViewProcessRunner
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

@Tag("unit")
class BuildChangesRecorderTest {
    @TempDir
    lateinit var repositoryRoot: Path

    private data class Call(val arguments: List<String>, val environment: Map<String, String>)

    /** Answers git commands with [handler] and records every call. */
    private class FakeRunner(private val handler: (List<String>, Map<String, String>) -> GitProcessOutput) : GitViewProcessRunner {
        val calls = mutableListOf<Call>()

        override fun run(workingDir: Path, arguments: List<String>): GitProcessOutput {
            return run(workingDir = workingDir, arguments = arguments, environment = emptyMap())
        }

        override fun run(workingDir: Path, arguments: List<String>, environment: Map<String, String>): GitProcessOutput {
            calls += Call(arguments = arguments, environment = environment)
            return handler(arguments, environment)
        }
    }

    private fun ok(stdout: String = ""): GitProcessOutput {
        return GitProcessOutput(exitCode = 0, stdout = stdout.toByteArray(), stderr = "", timedOut = false)
    }

    private fun failed(): GitProcessOutput {
        return GitProcessOutput(exitCode = 128, stdout = ByteArray(0), stderr = "fatal", timedOut = false)
    }

    /** A runner whose `write-tree` prints the next hash of [trees]; [other] answers everything else. */
    private fun snapshotRunner(trees: List<String>, other: (List<String>) -> GitProcessOutput = { ok() }): FakeRunner {
        val remaining = ArrayDeque(trees)
        return FakeRunner { arguments, _ ->
            when (arguments.first()) {
                "rev-parse" -> ok(stdout = ".git/index\n")
                "add" -> ok()
                "write-tree" -> ok(stdout = remaining.removeFirst() + "\n")
                else -> other(arguments)
            }
        }
    }

    @Nested
    inner class SnapshotTree {
        @Test
        fun `snapshotTree - should hash a copy of the index and delete the copy`() {
            // GIVEN
            Files.createDirectories(repositoryRoot.resolve(".git"))
            Files.write(repositoryRoot.resolve(".git/index"), byteArrayOf(1, 2, 3))
            var copied: ByteArray? = null
            var tempIndex: Path? = null
            val runner = FakeRunner { arguments, environment ->
                when (arguments.first()) {
                    "rev-parse" -> {
                        ok(stdout = ".git/index\n")
                    }
                    "add" -> {
                        tempIndex = Path.of(environment.getValue("GIT_INDEX_FILE"))
                        copied = Files.readAllBytes(tempIndex)
                        ok()
                    }
                    else -> {
                        ok(stdout = "${TREE_A}\n")
                    }
                }
            }

            // WHEN
            val hash = BuildChangesRecorder(runner = runner).snapshotTree(repositoryRoot = repositoryRoot)

            // THEN
            assertSoftly {
                hash shouldBe TREE_A
                runner.calls.map { call -> call.arguments } shouldContainExactly listOf(
                    listOf("rev-parse", "--git-path", "index"),
                    listOf("add", "-A", "--", "."),
                    listOf("write-tree")
                )
                runner.calls[0].environment shouldBe emptyMap()
                runner.calls[1].environment.keys shouldContainExactly setOf("GIT_INDEX_FILE")
                runner.calls[2].environment shouldBe runner.calls[1].environment
                copied.shouldNotBeNull().toList() shouldContainExactly listOf<Byte>(1, 2, 3)
                Files.exists(tempIndex.shouldNotBeNull()) shouldBe false
            }
        }

        @Test
        fun `snapshotTree - should start from no index when the repository has none`() {
            // GIVEN
            var indexExisted: Boolean? = null
            val runner = FakeRunner { arguments, environment ->
                when (arguments.first()) {
                    "rev-parse" -> {
                        ok(stdout = ".git/index\n")
                    }
                    "add" -> {
                        indexExisted = Files.exists(Path.of(environment.getValue("GIT_INDEX_FILE")))
                        ok()
                    }
                    else -> {
                        ok(stdout = "${TREE_A}\n")
                    }
                }
            }

            // WHEN
            val hash = BuildChangesRecorder(runner = runner).snapshotTree(repositoryRoot = repositoryRoot)

            // THEN
            hash shouldBe TREE_A
            indexExisted shouldBe false
        }

        @Test
        fun `snapshotTree - should return null when write-tree fails and still delete the copy`() {
            // GIVEN
            var tempIndex: Path? = null
            val runner = FakeRunner { arguments, environment ->
                when (arguments.first()) {
                    "rev-parse" -> {
                        ok(stdout = ".git/index\n")
                    }
                    "add" -> {
                        tempIndex = Path.of(environment.getValue("GIT_INDEX_FILE"))
                        ok()
                    }
                    else -> {
                        failed()
                    }
                }
            }

            // WHEN
            val hash = BuildChangesRecorder(runner = runner).snapshotTree(repositoryRoot = repositoryRoot)

            // THEN
            hash.shouldBeNull()
            Files.exists(tempIndex.shouldNotBeNull()) shouldBe false
        }
    }

    @Nested
    inner class Compare {
        private val planFile: Path
            get() = repositoryRoot.resolve(".agents/plans/x.plan.md")

        @Test
        fun `compare - should not diff and return null when the tree did not change`() {
            // GIVEN
            val runner = snapshotRunner(trees = listOf(TREE_A))
            val baselines = listOf(BuildBaseline(repositoryRoot = repositoryRoot, treeHash = TREE_A))

            // WHEN
            val changes = BuildChangesRecorder(runner = runner).compare(baselines = baselines, projectRoot = repositoryRoot, planFile = planFile)

            // THEN
            changes.shouldBeNull()
            runner.calls.none { call -> call.arguments.first() == "diff" } shouldBe true
        }

        @Test
        fun `compare - should return null when only the plan file changed`() {
            // GIVEN
            val runner = snapshotRunner(trees = listOf(TREE_B)) { arguments ->
                if ("--name-status" in arguments) ok(stdout = "M\u0000.agents/plans/x.plan.md\u0000") else ok(stdout = "1\t0\t.agents/plans/x.plan.md\u0000")
            }
            val baselines = listOf(BuildBaseline(repositoryRoot = repositoryRoot, treeHash = TREE_A))

            // WHEN
            val changes = BuildChangesRecorder(runner = runner).compare(baselines = baselines, projectRoot = repositoryRoot, planFile = planFile)

            // THEN
            changes.shouldBeNull()
        }

        @Test
        fun `compare - should list the changed files and record the tree at the end`() {
            // GIVEN
            val runner = snapshotRunner(trees = listOf(TREE_B)) { arguments ->
                if ("--name-status" in arguments) ok(stdout = "A\u0000src/New.kt\u0000") else ok(stdout = "4\t0\tsrc/New.kt\u0000")
            }
            val baselines = listOf(BuildBaseline(repositoryRoot = repositoryRoot, treeHash = TREE_A))

            // WHEN
            val changes = BuildChangesRecorder(runner = runner).compare(baselines = baselines, projectRoot = repositoryRoot, planFile = planFile)

            // THEN
            assertSoftly(changes.shouldNotBeNull()) {
                this.baselines shouldContainExactly listOf(BuildBaseline(repositoryRoot = repositoryRoot, treeHash = TREE_A, afterTreeHash = TREE_B))
                files.map { file -> file.path } shouldContainExactly listOf("src/New.kt")
                files[0].status shouldBe BuildFileStatus.Added
                files[0].linesAdded shouldBe 4
            }
            runner.calls.filter { call -> call.arguments.first() == "diff" }.map { call -> call.arguments } shouldContainExactly listOf(
                listOf("diff", "--name-status", "-z", "--no-renames", TREE_A, TREE_B),
                listOf("diff", "--numstat", "-z", "--no-renames", TREE_A, TREE_B)
            )
        }
    }

    @Nested
    inner class Reads {
        private val baseline: BuildBaseline
            get() = BuildBaseline(repositoryRoot = repositoryRoot, treeHash = TREE_A, afterTreeHash = TREE_B)

        @Test
        fun `readBefore - should read the blob from the tree the build started from`() {
            // GIVEN
            val runner = FakeRunner { _, _ -> ok(stdout = "old content") }

            // WHEN
            val bytes = BuildChangesRecorder(runner = runner).readBefore(baseline = baseline, path = "src/Main.kt")

            // THEN
            String(bytes.shouldNotBeNull()) shouldBe "old content"
            runner.calls.single().arguments shouldContainExactly listOf("cat-file", "blob", "$TREE_A:src/Main.kt")
        }

        @Test
        fun `readBefore - should return null when the file did not exist`() {
            // GIVEN
            val runner = FakeRunner { _, _ -> failed() }

            // WHEN
            val bytes = BuildChangesRecorder(runner = runner).readBefore(baseline = baseline, path = "src/New.kt")

            // THEN
            bytes.shouldBeNull()
        }

        @Test
        fun `readMode - should return the mode column of ls-tree`() {
            // GIVEN
            val runner = FakeRunner { _, _ -> ok(stdout = "100755 blob 1234567\tbin/run.sh\n") }

            // WHEN
            val mode = BuildChangesRecorder(runner = runner).readMode(baseline = baseline, path = "bin/run.sh")

            // THEN
            mode shouldBe "100755"
            runner.calls.single().arguments shouldContainExactly listOf("ls-tree", TREE_A, "--", "bin/run.sh")
        }

        @Test
        fun `readMode - should return null for a missing file`() {
            // GIVEN
            val runner = FakeRunner { _, _ -> ok(stdout = "") }

            // WHEN
            val mode = BuildChangesRecorder(runner = runner).readMode(baseline = baseline, path = "src/New.kt")

            // THEN
            mode.shouldBeNull()
        }

        @Test
        fun `changedSinceBuild - should list the paths changed after the build ended`() {
            // GIVEN
            val runner = snapshotRunner(trees = listOf(TREE_C)) { ok(stdout = "src/Main.kt\u0000docs/a b.md\u0000") }

            // WHEN
            val paths = BuildChangesRecorder(runner = runner).changedSinceBuild(baseline = baseline)

            // THEN
            paths shouldBe setOf("src/Main.kt", "docs/a b.md")
            runner.calls.last().arguments shouldContainExactly listOf("diff", "--name-only", "-z", "--no-renames", TREE_B, TREE_C)
        }

        @Test
        fun `changedSinceBuild - should be empty when nothing changed after the build`() {
            // GIVEN
            val runner = snapshotRunner(trees = listOf(TREE_B))

            // WHEN
            val paths = BuildChangesRecorder(runner = runner).changedSinceBuild(baseline = baseline)

            // THEN
            paths shouldBe emptySet()
        }

        @Test
        fun `changedSinceBuild - should be empty without the tree at the end of the build`() {
            // GIVEN
            val runner = snapshotRunner(trees = listOf(TREE_C))

            // WHEN
            val paths = BuildChangesRecorder(runner = runner).changedSinceBuild(baseline = baseline.copy(afterTreeHash = null))

            // THEN
            paths shouldBe emptySet()
            runner.calls.shouldBeEmpty()
        }
    }

    @Nested
    inner class RepositoryRoots {
        @Test
        fun `buildRepositoryRoots - should keep equal, nested and containing roots once and drop others`() {
            // GIVEN
            val projectRoot = Path.of("/tmp/workspace/project")
            val roots = listOf(
                Path.of("/tmp/workspace/project"),
                Path.of("/tmp/workspace/project/libs/clone"),
                Path.of("/tmp/workspace"),
                Path.of("/tmp/other"),
                Path.of("/tmp/workspace/project/")
            )

            // WHEN
            val result = buildRepositoryRoots(projectRoot = projectRoot, repositoryRoots = roots)

            // THEN
            result shouldContainExactly listOf(
                Path.of("/tmp/workspace/project"),
                Path.of("/tmp/workspace/project/libs/clone"),
                Path.of("/tmp/workspace")
            )
        }
    }

    private companion object {
        const val TREE_A = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        const val TREE_B = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
        const val TREE_C = "cccccccccccccccccccccccccccccccccccccccc"
    }
}