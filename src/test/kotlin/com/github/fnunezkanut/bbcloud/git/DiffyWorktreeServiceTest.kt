package com.github.fnunezkanut.bbcloud.git

import com.github.fnunezkanut.bbcloud.project.BranchWorktreeLayout.LeftoverAction
import com.github.fnunezkanut.bbcloud.project.PullRequestWorktreeRecentProjects
import com.github.fnunezkanut.bbcloud.project.RecentProjectsGateway
import com.intellij.ide.ProjectGroup
import com.intellij.openapi.project.Project
import git4idea.commands.GitCommand
import io.kotest.assertions.assertSoftly
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFileAttributeView
import java.nio.file.attribute.PosixFilePermissions
import kotlin.coroutines.cancellation.CancellationException
import kotlin.io.path.invariantSeparatorsPathString

/**
 * Drives [DiffyWorktreeService] through its reconciliation logic by injecting a scripted [GitCommandRunner] and a
 * no-project [OpenProjectLocator], so the branch-collision classification can be verified without a platform fixture.
 */
@Tag("unit")
class DiffyWorktreeServiceTest {
    private val sourceRoot: Path = Path.of("/tmp/clone")
    private val worktreePath: Path = Path.of("/tmp/.worktrees/clone--pr-9")
    private val prBranch = "feature-test1"

    /** A [GitCommandRunner] that returns scripted results keyed by working directory, git command, and parameters. */
    private class ScriptedGitRunner(private val script: (Path, GitCommand, List<String>) -> GitCommandResult) : GitCommandRunner {
        override fun run(
            project: Project?,
            workingDir: Path,
            command: GitCommand,
            parameters: List<String>,
            remoteUrl: String?,
            background: Boolean
        ): GitCommandResult {
            return script(workingDir, command, parameters)
        }
    }

    private class RecordingCopier(var result: WorktreeIncludeCopyResult = WorktreeIncludeCopyResult.Copied(fileCount = 0), var thrown: Exception? = null) :
        WorktreeIncludeCopier {
        data class Call(val sourceCheckoutRoot: Path, val worktreePath: Path)

        val calls = mutableListOf<Call>()

        override suspend fun copy(project: Project, sourceCheckoutRoot: Path, worktreePath: Path): WorktreeIncludeCopyResult {
            calls += Call(sourceCheckoutRoot = sourceCheckoutRoot, worktreePath = worktreePath)
            thrown?.let { exception -> throw exception }
            return result
        }
    }

    private val noProjectLocator = OpenProjectLocator { null }

    private fun success(output: String = ""): GitCommandResult = GitCommandResult(success = true, combinedOutput = output)

    private fun failure(output: String): GitCommandResult = GitCommandResult(success = false, combinedOutput = output)

    private fun serviceWith(script: (Path, GitCommand, List<String>) -> GitCommandResult): DiffyWorktreeService {
        return DiffyWorktreeService.forTesting(
            gitRunner = ScriptedGitRunner(script = script),
            openProjectLocator = noProjectLocator
        )
    }

    @Test
    fun `ensureWorktree - should return BranchCheckedOutInSource when the fresh add fails and the source clone is on the PR branch`() {
        // GIVEN a fresh add that fails, and the source clone currently sitting on the PR branch
        val service = serviceWith { _, command, parameters ->
            when {
                command == GitCommand.FETCH -> {
                    success()
                }
                command == GitCommand.WORKTREE && parameters.firstOrNull() == "prune" -> {
                    success()
                }
                command == GitCommand.WORKTREE && parameters.firstOrNull() == "list" -> {
                    success()
                }
                command == GitCommand.REV_PARSE && parameters.contains("--verify") -> {
                    success("refs/heads/$prBranch")
                }
                command == GitCommand.WORKTREE && parameters.firstOrNull() == "add" -> {
                    failure("'$prBranch' is already used by worktree at '/tmp/clone'")
                }
                command == GitCommand.REV_PARSE && parameters.contains("--abbrev-ref") -> {
                    success(prBranch)
                }
                else -> {
                    failure("unexpected command $command $parameters")
                }
            }
        }

        // WHEN
        val result = runBlocking {
            service.ensureWorktree(
                sourceCheckoutRoot = sourceRoot,
                worktreePath = worktreePath,
                remoteUrl = "https://example.invalid/clone.git",
                prNumber = 9,
                sourceBranch = prBranch,
                destinationBranch = "main",
                separateLocalBranch = false
            )
        }

        // THEN
        val collision = result.shouldBeInstanceOf<WorktreeSetupResult.BranchCheckedOutInSource>()
        assertSoftly(collision) {
            branchName shouldBe prBranch
            sourceCheckoutPath shouldBe sourceRoot.toAbsolutePath().normalize()
        }
    }

    @Test
    fun `ensureWorktree - should return Failed for a fresh add failure when the source clone is on a different branch`() {
        // GIVEN a fresh add that fails, but the source clone is on a different branch (not a collision)
        val service = serviceWith { _, command, parameters ->
            when {
                command == GitCommand.FETCH -> success()
                command == GitCommand.WORKTREE && parameters.firstOrNull() == "prune" -> success()
                command == GitCommand.WORKTREE && parameters.firstOrNull() == "list" -> success()
                command == GitCommand.REV_PARSE && parameters.contains("--verify") -> success("refs/heads/$prBranch")
                command == GitCommand.WORKTREE && parameters.firstOrNull() == "add" -> failure("some other git error")
                command == GitCommand.REV_PARSE && parameters.contains("--abbrev-ref") -> success("main")
                else -> failure("unexpected command $command $parameters")
            }
        }

        // WHEN
        val result = runBlocking {
            service.ensureWorktree(
                sourceCheckoutRoot = sourceRoot,
                worktreePath = worktreePath,
                remoteUrl = "https://example.invalid/clone.git",
                prNumber = 9,
                sourceBranch = prBranch,
                destinationBranch = "main",
                separateLocalBranch = false
            )
        }

        // THEN
        val failed = result.shouldBeInstanceOf<WorktreeSetupResult.Failed>()
        failed.output shouldBe "some other git error"
    }

    @Test
    fun `ensureWorktree - should still return Success when the branch sync after a successful add fails`() {
        // GIVEN a fresh add that succeeds, while every git command of the branch sync fails or throws. The first fetch
        // prepares the worktree; every later fetch belongs to the branch sync.
        var fetchCount = 0
        val service = serviceWith { _, command, parameters ->
            when {
                command == GitCommand.FETCH && fetchCount++ > 0 -> {
                    throw IllegalStateException("network down")
                }
                command == GitCommand.FETCH -> {
                    success()
                }
                command == GitCommand.WORKTREE && parameters.firstOrNull() == "prune" -> {
                    success()
                }
                command == GitCommand.WORKTREE && parameters.firstOrNull() == "list" -> {
                    success()
                }
                command == GitCommand.REV_PARSE && parameters.contains("--verify") -> {
                    failure("not a branch")
                }
                command == GitCommand.WORKTREE && parameters.firstOrNull() == "add" -> {
                    success()
                }
                else -> {
                    failure("unexpected command $command $parameters")
                }
            }
        }

        // WHEN
        val result = runBlocking {
            service.ensureWorktree(
                sourceCheckoutRoot = sourceRoot,
                worktreePath = worktreePath,
                remoteUrl = "https://example.invalid/clone.git",
                prNumber = 9,
                sourceBranch = prBranch,
                destinationBranch = "main",
                separateLocalBranch = false
            )
        }

        // THEN the sync is best-effort and does not change the result
        result.shouldBeInstanceOf<WorktreeSetupResult.Success>()
    }

    @Test
    fun `ensureWorktree - should fetch into the remote-tracking ref and set the upstream of a new branch`() {
        // GIVEN a fresh add of a branch that does not exist yet and therefore has no upstream
        val calls = mutableListOf<Pair<GitCommand, List<String>>>()
        val service = serviceWith { _, command, parameters ->
            calls += command to parameters
            when {
                command == GitCommand.FETCH -> success()
                command == GitCommand.WORKTREE && parameters.firstOrNull() == "prune" -> success()
                command == GitCommand.WORKTREE && parameters.firstOrNull() == "list" -> success()
                command == GitCommand.REV_PARSE && parameters.contains("--verify") -> failure("not a branch")
                command == GitCommand.WORKTREE && parameters.firstOrNull() == "add" -> success()
                command == GitCommand.FOR_EACH_REF -> success("$ git for-each-ref --format=%(upstream) refs/heads/$prBranch")
                command == GitCommand.BRANCH -> success()
                else -> failure("unexpected command $command $parameters")
            }
        }

        // WHEN
        val result = runBlocking {
            service.ensureWorktree(
                sourceCheckoutRoot = sourceRoot,
                worktreePath = worktreePath,
                remoteUrl = "https://example.invalid/clone.git",
                prNumber = 9,
                sourceBranch = prBranch,
                destinationBranch = "main",
                separateLocalBranch = false
            )
        }

        // THEN
        result.shouldBeInstanceOf<WorktreeSetupResult.Success>()
        val firstFetch = calls.first { (command, _) -> command == GitCommand.FETCH }.second
        val upstreamCalls = calls
            .filter { (command, parameters) -> command == GitCommand.BRANCH && parameters.any { parameter -> parameter.startsWith("--set-upstream-to=") } }
            .map { (_, parameters) -> parameters }
        assertSoftly {
            firstFetch shouldContainExactly listOf("origin", "+refs/heads/$prBranch:refs/remotes/origin/$prBranch")
            upstreamCalls shouldContainExactly listOf(listOf("--set-upstream-to=refs/remotes/origin/$prBranch", prBranch))
        }
    }

    @Test
    fun `ensureWorktree - should keep an upstream the branch already has`() {
        // GIVEN an existing branch whose upstream is already configured
        val calls = mutableListOf<Pair<GitCommand, List<String>>>()
        val service = serviceWith { _, command, parameters ->
            calls += command to parameters
            when {
                command == GitCommand.FETCH -> success()
                command == GitCommand.WORKTREE && parameters.firstOrNull() == "prune" -> success()
                command == GitCommand.WORKTREE && parameters.firstOrNull() == "list" -> success()
                command == GitCommand.REV_PARSE && parameters.contains("--verify") -> success("refs/heads/$prBranch")
                command == GitCommand.WORKTREE && parameters.firstOrNull() == "add" -> success()
                command == GitCommand.FOR_EACH_REF -> success("refs/remotes/upstream/$prBranch")
                command == GitCommand.BRANCH -> success()
                else -> failure("unexpected command $command $parameters")
            }
        }

        // WHEN
        val result = runBlocking {
            service.ensureWorktree(
                sourceCheckoutRoot = sourceRoot,
                worktreePath = worktreePath,
                remoteUrl = "https://example.invalid/clone.git",
                prNumber = 9,
                sourceBranch = prBranch,
                destinationBranch = "main",
                separateLocalBranch = false
            )
        }

        // THEN
        result.shouldBeInstanceOf<WorktreeSetupResult.Success>()
        calls.filter { (command, parameters) -> command == GitCommand.BRANCH && parameters.any { parameter -> parameter.startsWith("--set-upstream-to=") } }
            .shouldBeEmpty()
    }

    @Test
    fun `ensureWorktree - should still return Success when setting the upstream fails`() {
        // GIVEN a fresh add whose upstream cannot be set, as when the remote's fetch refspec does not cover the branch
        val service = serviceWith { _, command, parameters ->
            when {
                command == GitCommand.FETCH -> success()
                command == GitCommand.WORKTREE && parameters.firstOrNull() == "prune" -> success()
                command == GitCommand.WORKTREE && parameters.firstOrNull() == "list" -> success()
                command == GitCommand.REV_PARSE && parameters.contains("--verify") -> failure("not a branch")
                command == GitCommand.WORKTREE && parameters.firstOrNull() == "add" -> success()
                command == GitCommand.FOR_EACH_REF -> success()
                command == GitCommand.BRANCH -> failure("fatal: cannot set up tracking information")
                else -> failure("unexpected command $command $parameters")
            }
        }

        // WHEN
        val result = runBlocking {
            service.ensureWorktree(
                sourceCheckoutRoot = sourceRoot,
                worktreePath = worktreePath,
                remoteUrl = "https://example.invalid/clone.git",
                prNumber = 9,
                sourceBranch = prBranch,
                destinationBranch = "main",
                separateLocalBranch = false
            )
        }

        // THEN
        result.shouldBeInstanceOf<WorktreeSetupResult.Success>()
    }

    @Test
    fun `ensureWorktree - should return Failed when the add fails for a branch that does not yet exist`() {
        // GIVEN a fresh -b creation path (branch does not exist) that fails even though the source is on the PR branch
        val service = serviceWith { _, command, parameters ->
            when {
                command == GitCommand.FETCH -> success()
                command == GitCommand.WORKTREE && parameters.firstOrNull() == "prune" -> success()
                command == GitCommand.WORKTREE && parameters.firstOrNull() == "list" -> success()
                command == GitCommand.REV_PARSE && parameters.contains("--verify") -> failure("not a branch")
                command == GitCommand.WORKTREE && parameters.firstOrNull() == "add" -> failure("fatal: could not create")
                command == GitCommand.REV_PARSE && parameters.contains("--abbrev-ref") -> success(prBranch)
                else -> failure("unexpected command $command $parameters")
            }
        }

        // WHEN
        val result = runBlocking {
            service.ensureWorktree(
                sourceCheckoutRoot = sourceRoot,
                worktreePath = worktreePath,
                remoteUrl = "https://example.invalid/clone.git",
                prNumber = 9,
                sourceBranch = prBranch,
                destinationBranch = "main",
                separateLocalBranch = false
            )
        }

        // THEN a non-existent branch cannot collide, so the generic failure is returned
        val failed = result.shouldBeInstanceOf<WorktreeSetupResult.Failed>()
        failed.output shouldBe "fatal: could not create"
    }

    @Test
    fun `ensureWorktree - should return BranchCheckedOutInSource on the reuse path when the checkout fails and the source is on the PR branch`(
        @TempDir tempDir: Path
    ) {
        // GIVEN an already-registered worktree folder that exists on disk, whose checkout onto the PR branch fails
        // because the source clone is on that same branch (decision D4: the reuse-checkout path also collides).
        val source = tempDir.resolve("clone").also { Files.createDirectories(it) }
        val existingWorktree = tempDir.resolve(".worktrees/clone--pr-9").also { Files.createDirectories(it) }
        val worktreeLine = "worktree ${existingWorktree.toAbsolutePath().normalize()}"
        val porcelain = "$ git worktree list --porcelain\n$worktreeLine\nHEAD abc123\nbranch refs/heads/main"

        val service = serviceWith { workingDir, command, parameters ->
            val inWorktree = workingDir.toAbsolutePath().normalize() == existingWorktree.toAbsolutePath().normalize()
            when {
                command == GitCommand.FETCH -> success()
                command == GitCommand.WORKTREE && parameters.firstOrNull() == "prune" -> success()
                command == GitCommand.WORKTREE && parameters.firstOrNull() == "list" -> success(porcelain)
                // The reused worktree reports a different current branch, so a checkout onto the PR branch is attempted.
                command == GitCommand.REV_PARSE && parameters.contains("--abbrev-ref") && inWorktree -> success("main")
                // A clean worktree (no uncommitted changes) so the checkout is attempted.
                command == GitCommand.STATUS -> success()
                command == GitCommand.CHECKOUT -> failure("'$prBranch' is already used by worktree at '$source'")
                // The source clone is on the PR branch, which is the collision.
                command == GitCommand.REV_PARSE && parameters.contains("--abbrev-ref") -> success(prBranch)
                else -> failure("unexpected command $command $parameters in $workingDir")
            }
        }

        // WHEN
        val result = runBlocking {
            service.ensureWorktree(
                sourceCheckoutRoot = source,
                worktreePath = existingWorktree,
                remoteUrl = "https://example.invalid/clone.git",
                prNumber = 9,
                sourceBranch = prBranch,
                destinationBranch = "main",
                separateLocalBranch = false
            )
        }

        // THEN
        val collision = result.shouldBeInstanceOf<WorktreeSetupResult.BranchCheckedOutInSource>()
        assertSoftly(collision) {
            branchName shouldBe prBranch
            sourceCheckoutPath shouldBe source.toAbsolutePath().normalize()
        }
    }

    @Test
    fun `removeWorktree - should forget the worktree in recent projects after a successful removal`(
        @TempDir tempDir: Path
    ) {
        // GIVEN an existing pull request worktree folder, and git remove and prune that both succeed
        val workTreeDirectory = tempDir.resolve(".worktrees")
        val worktree = workTreeDirectory.resolve("clone--pr-9").also { Files.createDirectories(it) }
        val gateway = RecordingRecentProjectsGateway()
        val service = serviceWithRecentProjects(gateway = gateway) { _, command, parameters ->
            if (command == GitCommand.WORKTREE && parameters.firstOrNull() in setOf("remove", "prune")) {
                success()
            } else {
                failure("unexpected command $command $parameters")
            }
        }

        // WHEN
        val result = runBlocking {
            service.removeWorktree(sourceCheckoutRoot = sourceRoot, worktreePath = worktree, workTreeDirectory = workTreeDirectory)
        }

        // THEN the removed worktree is forgotten
        assertSoftly {
            result shouldBe WorktreeRemovalResult.Success
            gateway.removedPaths shouldContainExactly listOf(worktree.toAbsolutePath().normalize().invariantSeparatorsPathString)
        }
    }

    @Test
    fun `removeWorktree - should forget the worktree when the folder no longer exists`(
        @TempDir tempDir: Path
    ) {
        // GIVEN a worktree folder that was already deleted by hand, and a prune that succeeds
        val workTreeDirectory = tempDir.resolve(".worktrees")
        val worktree = workTreeDirectory.resolve("clone--pr-9")
        val gateway = RecordingRecentProjectsGateway()
        val service = serviceWithRecentProjects(gateway = gateway) { _, command, parameters ->
            if (command == GitCommand.WORKTREE && parameters.firstOrNull() == "prune") {
                success()
            } else {
                failure("unexpected command $command $parameters")
            }
        }

        // WHEN
        val result = runBlocking {
            service.removeWorktree(sourceCheckoutRoot = sourceRoot, worktreePath = worktree, workTreeDirectory = workTreeDirectory)
        }

        // THEN the stale entry is still forgotten
        assertSoftly {
            result shouldBe WorktreeRemovalResult.Success
            gateway.removedPaths shouldContainExactly listOf(worktree.toAbsolutePath().normalize().invariantSeparatorsPathString)
        }
    }

    @Test
    fun `removeWorktree - should not forget the worktree when git removal fails`(
        @TempDir tempDir: Path
    ) {
        // GIVEN an existing worktree folder where git remove fails
        val workTreeDirectory = tempDir.resolve(".worktrees")
        val worktree = workTreeDirectory.resolve("clone--pr-9").also { Files.createDirectories(it) }
        val gateway = RecordingRecentProjectsGateway()
        val service = serviceWithRecentProjects(gateway = gateway) { _, command, parameters ->
            if (command == GitCommand.WORKTREE && parameters.firstOrNull() == "remove") {
                failure("fatal: locked worktree")
            } else {
                success()
            }
        }

        // WHEN
        val result = runBlocking {
            service.removeWorktree(sourceCheckoutRoot = sourceRoot, worktreePath = worktree, workTreeDirectory = workTreeDirectory)
        }

        // THEN the entry stays so the user can still reach the worktree
        assertSoftly {
            result.shouldBeInstanceOf<WorktreeRemovalResult.Failed>()
            gateway.removedPaths.shouldBeEmpty()
        }
    }

    @Test
    fun `removeWorktree - should not forget anything for a refused unexpected path`(
        @TempDir tempDir: Path
    ) {
        // GIVEN a folder that is not directly under the work tree root
        val workTreeDirectory = tempDir.resolve(".worktrees")
        val unexpectedWorktree = tempDir.resolve("elsewhere/clone--pr-9").also { Files.createDirectories(it) }
        val gateway = RecordingRecentProjectsGateway()
        val service = serviceWithRecentProjects(gateway = gateway) { _, _, _ -> success() }

        // WHEN
        val result = runBlocking {
            service.removeWorktree(sourceCheckoutRoot = sourceRoot, worktreePath = unexpectedWorktree, workTreeDirectory = workTreeDirectory)
        }

        // THEN the removal is refused and Recent Projects is untouched
        assertSoftly {
            result.shouldBeInstanceOf<WorktreeRemovalResult.Failed>()
            gateway.removedPaths.shouldBeEmpty()
        }
    }

    private fun serviceWithRecentProjects(gateway: RecentProjectsGateway, script: (Path, GitCommand, List<String>) -> GitCommandResult): DiffyWorktreeService {
        return DiffyWorktreeService.forTesting(
            gitRunner = ScriptedGitRunner(script = script),
            openProjectLocator = noProjectLocator,
            recentProjects = PullRequestWorktreeRecentProjects(gateway = gateway)
        )
    }

    /** Records the paths removed from Recent Projects. These tests never create groups, so group lookups find nothing. */
    private class RecordingRecentProjectsGateway : RecentProjectsGateway {
        val removedPaths = mutableListOf<String>()

        override fun findGroup(name: String): ProjectGroup? {
            return null
        }

        override fun addGroup(group: ProjectGroup) {
            throw IllegalStateException("addGroup is not expected in removal tests")
        }

        override fun removeGroup(group: ProjectGroup) {
            throw IllegalStateException("removeGroup is not expected without a group")
        }

        override fun moveProjectToGroup(path: String, group: ProjectGroup) {
            throw IllegalStateException("moveProjectToGroup is not expected in removal tests")
        }

        override fun removePath(path: String) {
            removedPaths.add(path)
        }
    }

    @Test
    fun `registeredWorktrees - should parse registered paths from porcelain output`() {
        // GIVEN
        val service = serviceWith { _, command, parameters ->
            if (command == GitCommand.WORKTREE && parameters == listOf("list", "--porcelain")) {
                success("worktree /tmp/clone\nHEAD abc\nbranch refs/heads/main\n\nworktree /tmp/.worktrees/clone--pr-9\nHEAD def\n")
            } else {
                failure("unexpected command $command $parameters")
            }
        }

        // WHEN
        val paths = runBlocking { service.registeredWorktrees(sourceCheckoutRoot = sourceRoot) }

        // THEN
        paths shouldContainExactly listOf(Path.of("/tmp/clone"), Path.of("/tmp/.worktrees/clone--pr-9"))
    }

    @Test
    fun `registeredWorktrees - should return an empty list when git fails`() {
        // GIVEN
        val service = serviceWith { _, _, _ -> failure("fatal: not a git repository") }

        // WHEN
        val paths = runBlocking { service.registeredWorktrees(sourceCheckoutRoot = sourceRoot) }

        // THEN
        paths.shouldBeEmpty()
    }

    /** A [FolderTrash] that records calls and deletes the folder when the move succeeds. */
    private class RecordingTrash : FolderTrash {
        var available = true
        var failure: IOException? = null
        val trashed = mutableListOf<Path>()

        override fun canMoveToTrash(path: Path): Boolean {
            return available
        }

        override fun moveToTrash(path: Path) {
            failure?.let { throw it }
            trashed.add(path)
            path.toFile().deleteRecursively()
        }
    }

    @Nested
    inner class AddBranchWorktree {
        @TempDir
        lateinit var root: Path

        private val branch = "feat"
        private val commands = mutableListOf<Pair<GitCommand, List<String>>>()
        private val trash = RecordingTrash()
        private var branchExists = true
        private var worktreeListOutput = ""
        private var addResult: GitCommandResult = success()
        private var folderStateAtAdd: String? = null
        private var openProjectPath: Path? = null

        private val target: Path
            get() = root.resolve("clone--feat")

        private fun service(): DiffyWorktreeService {
            val runner = ScriptedGitRunner { _, command, parameters ->
                commands += command to parameters
                when {
                    command == GitCommand.WORKTREE && parameters == listOf("prune") -> {
                        success()
                    }
                    command == GitCommand.WORKTREE && parameters == listOf("list", "--porcelain") -> {
                        success(worktreeListOutput)
                    }
                    command == GitCommand.REV_PARSE && parameters.contains("--verify") -> {
                        if (branchExists) success("refs/heads/$branch") else failure("")
                    }
                    command == GitCommand.WORKTREE && parameters.firstOrNull() == "add" -> {
                        folderStateAtAdd = if (Files.exists(target)) "present" else "absent"
                        addResult
                    }
                    command == GitCommand.FOR_EACH_REF -> {
                        success("refs/remotes/origin/$branch\n")
                    }
                    else -> {
                        failure("unexpected command $command $parameters")
                    }
                }
            }
            val projectLocator = OpenProjectLocator { path ->
                if (openProjectPath != null && path == openProjectPath) mockk<Project>(relaxed = true) else null
            }
            return DiffyWorktreeService.forTesting(
                gitRunner = runner,
                openProjectLocator = projectLocator,
                folderTrash = trash
            )
        }

        private fun attach(
            leftoverAction: LeftoverAction = LeftoverAction.NONE,
            worktreePath: Path = target,
            branchName: String = branch
        ): BranchWorktreeAddResult {
            val service = service()
            return runBlocking {
                service.addBranchWorktree(
                    sourceCheckoutRoot = sourceRoot,
                    worktreePath = worktreePath,
                    workTreeDirectory = root,
                    branchName = branchName,
                    leftoverAction = leftoverAction
                )
            }
        }

        private fun addCommands(): List<List<String>> {
            return commands.filter { (command, parameters) ->
                command == GitCommand.WORKTREE && parameters.firstOrNull() == "add"
            }.map { (_, parameters) -> parameters }
        }

        private fun nonEmptyFolder(): Path {
            val folder = Files.createDirectory(target)
            Files.writeString(folder.resolve("file.txt"), "x")
            return folder
        }

        @Test
        fun `addBranchWorktree - should add the work tree for an absent folder without force, -b or fetch`() {
            // WHEN
            val result = attach()

            // THEN the exact add command ran and nothing forced or fetched
            assertSoftly {
                result shouldBe BranchWorktreeAddResult.Success(worktreePath = target, leftoverAction = LeftoverAction.NONE)
                addCommands() shouldContainExactly listOf(listOf("add", target.toString(), branch))
                commands.none { (command, _) -> command == GitCommand.FETCH } shouldBe true
                commands.none { (_, parameters) -> "--force" in parameters || "-b" in parameters } shouldBe true
            }
        }

        @Test
        fun `addBranchWorktree - should use an empty folder as it is`() {
            // GIVEN an empty folder
            Files.createDirectory(target)

            // WHEN
            val result = attach()

            // THEN no Trash call, and the add ran
            assertSoftly {
                result shouldBe BranchWorktreeAddResult.Success(worktreePath = target, leftoverAction = LeftoverAction.NONE)
                trash.trashed.shouldBeEmpty()
                addCommands().size shouldBe 1
            }
        }

        @Test
        fun `addBranchWorktree - should return PathAlreadyExists for a non-empty folder without consent`() {
            // GIVEN
            nonEmptyFolder()

            // WHEN
            val result = attach(leftoverAction = LeftoverAction.NONE)

            // THEN
            assertSoftly {
                result shouldBe BranchWorktreeAddResult.PathAlreadyExists(worktreePath = target)
                addCommands().shouldBeEmpty()
                Files.exists(target) shouldBe true
            }
        }

        @Test
        fun `addBranchWorktree - should move a non-empty folder to the Trash before the add`() {
            // GIVEN
            nonEmptyFolder()

            // WHEN
            val result = attach(leftoverAction = LeftoverAction.MOVE_TO_TRASH)

            // THEN the folder was trashed before the add ran
            assertSoftly {
                result shouldBe BranchWorktreeAddResult.Success(worktreePath = target, leftoverAction = LeftoverAction.MOVE_TO_TRASH)
                trash.trashed shouldContainExactly listOf(target)
                folderStateAtAdd shouldBe "absent"
            }
        }

        @Test
        fun `addBranchWorktree - should return TrashUnavailable when the Trash cannot be used`() {
            // GIVEN
            nonEmptyFolder()
            trash.available = false

            // WHEN
            val result = attach(leftoverAction = LeftoverAction.MOVE_TO_TRASH)

            // THEN
            assertSoftly {
                result shouldBe BranchWorktreeAddResult.TrashUnavailable(worktreePath = target)
                addCommands().shouldBeEmpty()
                Files.exists(target) shouldBe true
            }
        }

        @Test
        fun `addBranchWorktree - should return TrashUnavailable with the cause when moving to the Trash fails`() {
            // GIVEN
            nonEmptyFolder()
            val failure = IOException("trash failed")
            trash.failure = failure

            // WHEN
            val result = attach(leftoverAction = LeftoverAction.MOVE_TO_TRASH)

            // THEN
            val unavailable = result.shouldBeInstanceOf<BranchWorktreeAddResult.TrashUnavailable>()
            assertSoftly {
                unavailable.cause shouldBe failure
                addCommands().shouldBeEmpty()
            }
        }

        @Test
        fun `addBranchWorktree - should delete a non-empty folder permanently before the add`() {
            // GIVEN
            nonEmptyFolder()

            // WHEN
            val result = attach(leftoverAction = LeftoverAction.DELETE_PERMANENTLY)

            // THEN
            assertSoftly {
                result shouldBe BranchWorktreeAddResult.Success(worktreePath = target, leftoverAction = LeftoverAction.DELETE_PERMANENTLY)
                folderStateAtAdd shouldBe "absent"
                trash.trashed.shouldBeEmpty()
            }
        }

        @Test
        fun `addBranchWorktree - should hand a plain file at the target to the Trash`() {
            // GIVEN a plain file named like the work tree
            Files.writeString(target, "x")

            // WHEN
            val result = attach(leftoverAction = LeftoverAction.MOVE_TO_TRASH)

            // THEN
            assertSoftly {
                result shouldBe BranchWorktreeAddResult.Success(worktreePath = target, leftoverAction = LeftoverAction.MOVE_TO_TRASH)
                trash.trashed shouldContainExactly listOf(target)
                addCommands().size shouldBe 1
            }
        }

        @Test
        fun `addBranchWorktree - should delete a plain file at the target permanently`() {
            // GIVEN
            Files.writeString(target, "x")

            // WHEN
            val result = attach(leftoverAction = LeftoverAction.DELETE_PERMANENTLY)

            // THEN
            assertSoftly {
                result shouldBe BranchWorktreeAddResult.Success(worktreePath = target, leftoverAction = LeftoverAction.DELETE_PERMANENTLY)
                folderStateAtAdd shouldBe "absent"
            }
        }

        @Test
        fun `addBranchWorktree - should return Failed and not add when the permanent deletion fails`() {
            // GIVEN a folder whose child directory cannot be modified (POSIX, not running as root)
            val posix = Files.getFileAttributeView(root, PosixFileAttributeView::class.java)
            assumeTrue(posix != null && System.getProperty("user.name") != "root")
            val folder = nonEmptyFolder()
            val child = Files.createDirectory(folder.resolve("child"))
            Files.writeString(child.resolve("locked.txt"), "x")
            Files.setPosixFilePermissions(child, PosixFilePermissions.fromString("r-xr-xr-x"))

            try {
                // WHEN
                val result = attach(leftoverAction = LeftoverAction.DELETE_PERMANENTLY)

                // THEN
                assertSoftly {
                    result.shouldBeInstanceOf<BranchWorktreeAddResult.Failed>()
                    addCommands().shouldBeEmpty()
                }
            } finally {
                Files.setPosixFilePermissions(child, PosixFilePermissions.fromString("rwxr-xr-x"))
            }
        }

        @Test
        fun `addBranchWorktree - should never remove a folder that holds a git directory`() {
            // GIVEN a full clone at the target
            val folder = nonEmptyFolder()
            Files.createDirectory(folder.resolve(".git"))

            // WHEN
            val result = attach(leftoverAction = LeftoverAction.MOVE_TO_TRASH)

            // THEN
            assertSoftly {
                result shouldBe BranchWorktreeAddResult.LeftoverNotRemovable(reason = LeftoverRefusal.REPOSITORY)
                trash.trashed.shouldBeEmpty()
                addCommands().shouldBeEmpty()
                Files.exists(folder.resolve("file.txt")) shouldBe true
            }
        }

        @Test
        fun `addBranchWorktree - should refuse a symbolic link and leave its target alone`() {
            // GIVEN a symbolic link to a folder with a file
            val linkTarget = Files.createDirectory(root.resolve("elsewhere"))
            Files.writeString(linkTarget.resolve("keep.txt"), "x")
            val linked = runCatching { Files.createSymbolicLink(target, linkTarget) }.isSuccess
            assumeTrue(linked)

            // WHEN
            val result = attach(leftoverAction = LeftoverAction.DELETE_PERMANENTLY)

            // THEN
            assertSoftly {
                result shouldBe BranchWorktreeAddResult.LeftoverNotRemovable(reason = LeftoverRefusal.SYMBOLIC_LINK)
                Files.exists(linkTarget.resolve("keep.txt")) shouldBe true
                addCommands().shouldBeEmpty()
            }
        }

        @Test
        fun `addBranchWorktree - should refuse to remove a folder that is open in the IDE`() {
            // GIVEN a non-empty folder that an open project uses
            nonEmptyFolder()
            openProjectPath = target

            // WHEN
            val result = attach(leftoverAction = LeftoverAction.MOVE_TO_TRASH)

            // THEN
            assertSoftly {
                result shouldBe BranchWorktreeAddResult.LeftoverNotRemovable(reason = LeftoverRefusal.OPEN_IN_IDE)
                trash.trashed.shouldBeEmpty()
                addCommands().shouldBeEmpty()
            }
        }

        @Test
        fun `addBranchWorktree - should return PathAlreadyExists when git lists the path`() {
            // GIVEN
            worktreeListOutput = "worktree $target\nHEAD abc\nbranch refs/heads/$branch\n"

            // WHEN
            val result = attach()

            // THEN
            assertSoftly {
                result shouldBe BranchWorktreeAddResult.PathAlreadyExists(worktreePath = target)
                addCommands().shouldBeEmpty()
            }
        }

        @Test
        fun `addBranchWorktree - should classify both already checked out wordings`() {
            // GIVEN each wording git uses
            val outputs = listOf(
                "fatal: '$branch' is already checked out at '/tmp/other'",
                "fatal: '$branch' is already used by worktree at '/tmp/other'"
            )

            for (output in outputs) {
                addResult = failure(output)

                // WHEN
                val result = attach()

                // THEN
                result shouldBe BranchWorktreeAddResult.BranchCheckedOutElsewhere(output = output)
            }
        }

        @Test
        fun `addBranchWorktree - should return Failed for any other add failure`() {
            // GIVEN
            addResult = failure("fatal: disk full")

            // WHEN
            val result = attach()

            // THEN
            result shouldBe BranchWorktreeAddResult.Failed(output = "fatal: disk full")
        }

        @Test
        fun `addBranchWorktree - should return Failed and not add when the branch does not exist`() {
            // GIVEN
            branchExists = false

            // WHEN
            val result = attach()

            // THEN
            assertSoftly {
                result.shouldBeInstanceOf<BranchWorktreeAddResult.Failed>()
                addCommands().shouldBeEmpty()
            }
        }

        @Test
        fun `addBranchWorktree - should run no git command for an invalid branch name`() {
            // WHEN
            val result = attach(branchName = "--upload-pack=x")

            // THEN
            assertSoftly {
                result.shouldBeInstanceOf<BranchWorktreeAddResult.Failed>()
                commands.shouldBeEmpty()
            }
        }

        @Test
        fun `addBranchWorktree - should run no git command for a path outside the layout`() {
            assertSoftly {
                // GIVEN a pull request style folder and a folder outside the work tree root
                attach(worktreePath = root.resolve("clone--pr-12")).shouldBeInstanceOf<BranchWorktreeAddResult.Failed>()
                attach(worktreePath = root.resolveSibling("clone--feat")).shouldBeInstanceOf<BranchWorktreeAddResult.Failed>()

                // THEN
                commands.shouldBeEmpty()
            }
        }
    }

    @Nested
    inner class WorktreeIncludeCopy {
        @TempDir
        lateinit var root: Path

        private val source: Path
            get() = root.resolve("clone")
        private val prWorktree: Path
            get() = root.resolve(".worktrees/clone--pr-9")
        private val branchWorktree: Path
            get() = root.resolve("clone--feat")
        private val branch = "feat"
        private val openProject = mockk<Project>(relaxed = true)

        private fun prScript(commands: MutableList<Pair<GitCommand, List<String>>>? = null): (Path, GitCommand, List<String>) -> GitCommandResult {
            return { _, command, parameters ->
                commands?.add(command to parameters)
                when {
                    command == GitCommand.FETCH -> {
                        success()
                    }
                    command == GitCommand.WORKTREE && parameters.firstOrNull() == "prune" -> {
                        success()
                    }
                    command == GitCommand.WORKTREE && parameters.firstOrNull() == "list" -> {
                        success()
                    }
                    command == GitCommand.REV_PARSE && parameters.contains("--verify") -> {
                        success("refs/heads/$prBranch")
                    }
                    command == GitCommand.WORKTREE && parameters.firstOrNull() == "add" -> {
                        success()
                    }
                    command == GitCommand.FOR_EACH_REF -> {
                        success("refs/remotes/origin/$prBranch\n")
                    }
                    else -> {
                        failure("unexpected command $command $parameters")
                    }
                }
            }
        }

        private fun serviceWithCopy(
            copier: WorktreeIncludeCopier,
            copyEnabled: Boolean = true,
            openProjects: List<Project> = listOf(openProject),
            locatorProject: Project? = openProject,
            script: (Path, GitCommand, List<String>) -> GitCommandResult = prScript()
        ): DiffyWorktreeService {
            return DiffyWorktreeService.forTesting(
                gitRunner = ScriptedGitRunner(script = script),
                openProjectLocator = OpenProjectLocator { path ->
                    if (path.toAbsolutePath().normalize() == source.toAbsolutePath().normalize()) locatorProject else null
                },
                worktreeIncludeCopier = copier,
                copyWorktreeIncludeEnabled = { copyEnabled },
                openProjects = { openProjects }
            )
        }

        private fun createInclude() {
            Files.createDirectories(source)
            Files.writeString(source.resolve(".worktreeinclude"), ".env\n")
        }

        private fun ensure(service: DiffyWorktreeService): WorktreeSetupResult {
            return runBlocking {
                service.ensureWorktree(
                    sourceCheckoutRoot = source,
                    worktreePath = prWorktree,
                    remoteUrl = "https://example.invalid/clone.git",
                    prNumber = 9,
                    sourceBranch = prBranch,
                    destinationBranch = "main",
                    separateLocalBranch = false
                )
            }
        }

        private fun addBranch(service: DiffyWorktreeService, leftoverAction: LeftoverAction = LeftoverAction.NONE): BranchWorktreeAddResult {
            return runBlocking {
                service.addBranchWorktree(
                    sourceCheckoutRoot = source,
                    worktreePath = branchWorktree,
                    workTreeDirectory = root,
                    branchName = branch,
                    leftoverAction = leftoverAction
                )
            }
        }

        private fun branchScript(listOutput: String = "", addResult: GitCommandResult = success()): (Path, GitCommand, List<String>) -> GitCommandResult {
            return { _, command, parameters ->
                when {
                    command == GitCommand.WORKTREE && parameters.firstOrNull() == "prune" -> {
                        success()
                    }
                    command == GitCommand.WORKTREE && parameters.firstOrNull() == "list" -> {
                        success(listOutput)
                    }
                    command == GitCommand.REV_PARSE && parameters.contains("--verify") -> {
                        success("refs/heads/$branch")
                    }
                    command == GitCommand.WORKTREE && parameters.firstOrNull() == "add" -> {
                        addResult
                    }
                    command == GitCommand.FOR_EACH_REF -> {
                        success("refs/remotes/origin/$branch\n")
                    }
                    else -> {
                        failure("unexpected command $command $parameters")
                    }
                }
            }
        }

        @Test
        fun `copyWorktreeInclude - should copy into a fresh pull request work tree`() {
            // GIVEN
            createInclude()
            val copier = RecordingCopier()
            val service = serviceWithCopy(copier = copier)

            // WHEN
            val result = ensure(service = service)

            // THEN
            result.shouldBeInstanceOf<WorktreeSetupResult.Success>()
            copier.calls shouldContainExactly listOf(
                RecordingCopier.Call(
                    sourceCheckoutRoot = source.toAbsolutePath().normalize(),
                    worktreePath = prWorktree.toAbsolutePath().normalize()
                )
            )
        }

        @Test
        fun `copyWorktreeInclude - should not copy into a reused pull request work tree`() {
            // GIVEN
            createInclude()
            Files.createDirectories(prWorktree)
            val porcelain = "worktree ${prWorktree.toAbsolutePath().normalize()}\nHEAD abc\nbranch refs/heads/$prBranch"
            val copier = RecordingCopier()
            val service = serviceWithCopy(
                copier = copier,
                script = { workingDir, command, parameters ->
                    val inWorktree = workingDir.toAbsolutePath().normalize() == prWorktree.toAbsolutePath().normalize()
                    when {
                        command == GitCommand.FETCH -> {
                            success()
                        }
                        command == GitCommand.WORKTREE && parameters.firstOrNull() == "prune" -> {
                            success()
                        }
                        command == GitCommand.WORKTREE && parameters.firstOrNull() == "list" -> {
                            success(porcelain)
                        }
                        command == GitCommand.REV_PARSE && parameters.contains("--abbrev-ref") && inWorktree -> {
                            success(prBranch)
                        }
                        command == GitCommand.FOR_EACH_REF -> {
                            success()
                        }
                        command == GitCommand.BRANCH -> {
                            success()
                        }
                        else -> {
                            failure("unexpected command $command $parameters")
                        }
                    }
                }
            )

            // WHEN
            val result = ensure(service = service)

            // THEN
            result.shouldBeInstanceOf<WorktreeSetupResult.Success>()
            copier.calls.shouldBeEmpty()
        }

        @Test
        fun `copyWorktreeInclude - should not copy when the setting is off`() {
            // GIVEN
            createInclude()
            val copier = RecordingCopier()
            val service = serviceWithCopy(copier = copier, copyEnabled = false)

            // WHEN
            val result = ensure(service = service)

            // THEN
            result.shouldBeInstanceOf<WorktreeSetupResult.Success>()
            copier.calls.shouldBeEmpty()
        }

        @Test
        fun `copyWorktreeInclude - should not copy without a worktreeinclude file`() {
            // GIVEN
            Files.createDirectories(source)
            val copier = RecordingCopier()
            val service = serviceWithCopy(copier = copier)

            // WHEN
            val result = ensure(service = service)

            // THEN
            result.shouldBeInstanceOf<WorktreeSetupResult.Success>()
            copier.calls.shouldBeEmpty()
        }

        @Test
        fun `copyWorktreeInclude - should not copy without a usable project`() {
            // GIVEN
            createInclude()
            val copier = RecordingCopier()
            val service = serviceWithCopy(
                copier = copier,
                openProjects = emptyList(),
                locatorProject = null
            )

            // WHEN
            val result = ensure(service = service)

            // THEN
            result.shouldBeInstanceOf<WorktreeSetupResult.Success>()
            copier.calls.shouldBeEmpty()
        }

        @Test
        fun `copyWorktreeInclude - should keep Success when the copy is unavailable or fails`() {
            // GIVEN
            createInclude()
            val outcomes = listOf(
                WorktreeIncludeCopyResult.Unavailable,
                WorktreeIncludeCopyResult.Failed(cause = IOException("copy failed"))
            )

            for (outcome in outcomes) {
                val copier = RecordingCopier(result = outcome)
                val service = serviceWithCopy(copier = copier)

                // WHEN
                val result = ensure(service = service)

                // THEN
                result.shouldBeInstanceOf<WorktreeSetupResult.Success>()
                copier.calls.size shouldBe 1
            }
        }

        @Test
        fun `copyWorktreeInclude - should propagate cancellation without removing the work tree`() {
            // GIVEN
            createInclude()
            val commands = mutableListOf<Pair<GitCommand, List<String>>>()
            val copier = RecordingCopier(thrown = CancellationException("cancelled"))
            val service = serviceWithCopy(copier = copier, script = prScript(commands = commands))

            // WHEN / THEN
            shouldThrow<CancellationException> {
                ensure(service = service)
            }
            commands.none { (command, parameters) ->
                command == GitCommand.WORKTREE && parameters.firstOrNull() == "remove"
            } shouldBe true
        }

        @Test
        fun `copyWorktreeInclude - should copy into a fresh branch work tree`() {
            // GIVEN
            createInclude()
            val copier = RecordingCopier()
            val service = serviceWithCopy(copier = copier, script = branchScript())

            // WHEN
            val result = addBranch(service = service)

            // THEN
            result shouldBe BranchWorktreeAddResult.Success(
                worktreePath = branchWorktree,
                leftoverAction = LeftoverAction.NONE
            )
            copier.calls shouldContainExactly listOf(
                RecordingCopier.Call(
                    sourceCheckoutRoot = source.toAbsolutePath().normalize(),
                    worktreePath = branchWorktree.toAbsolutePath().normalize()
                )
            )
        }

        @Test
        fun `copyWorktreeInclude - should not copy when the branch add fails or the path exists`() {
            // GIVEN
            createInclude()
            val failedCopier = RecordingCopier()
            val failedService = serviceWithCopy(
                copier = failedCopier,
                script = branchScript(addResult = failure("fatal: cannot add"))
            )
            val existingCopier = RecordingCopier()
            val existingService = serviceWithCopy(
                copier = existingCopier,
                script = branchScript(listOutput = "worktree $branchWorktree\nHEAD abc\nbranch refs/heads/$branch")
            )

            // WHEN
            val failed = addBranch(service = failedService)
            val existing = addBranch(service = existingService)

            // THEN
            failed.shouldBeInstanceOf<BranchWorktreeAddResult.Failed>()
            existing shouldBe BranchWorktreeAddResult.PathAlreadyExists(worktreePath = branchWorktree)
            assertSoftly {
                failedCopier.calls.shouldBeEmpty()
                existingCopier.calls.shouldBeEmpty()
            }
        }

        @Test
        fun `copyWorktreeInclude - should keep the branch Success and leftover action when the copy fails`() {
            // GIVEN
            createInclude()
            Files.createDirectory(branchWorktree)
            Files.writeString(branchWorktree.resolve("leftover.txt"), "x")
            val copier = RecordingCopier(
                result = WorktreeIncludeCopyResult.Failed(cause = IOException("copy failed"))
            )
            val service = serviceWithCopy(copier = copier, script = branchScript())

            // WHEN
            val result = addBranch(service = service, leftoverAction = LeftoverAction.DELETE_PERMANENTLY)

            // THEN
            result shouldBe BranchWorktreeAddResult.Success(
                worktreePath = branchWorktree,
                leftoverAction = LeftoverAction.DELETE_PERMANENTLY
            )
            copier.calls.size shouldBe 1
        }
    }

    @Nested
    inner class DetachWorktree {
        @TempDir
        lateinit var root: Path

        private val source: Path = sourceRoot
        private val workTreeDirectory: Path
            get() = root.resolve(".worktrees")
        private val target: Path
            get() = workTreeDirectory.resolve("clone--feat")

        private val commands = mutableListOf<Triple<Path, GitCommand, List<String>>>()
        private var listOutput = ""
        private var removeResult: GitCommandResult = success()
        private var pruneResult: GitCommandResult = success()
        private var stashResult: GitCommandResult = success("Saved working directory and index state")
        private var unlockResult: GitCommandResult = success()

        private fun service(): DiffyWorktreeService {
            return serviceWith { workingDirectory, command, parameters ->
                commands += Triple(workingDirectory, command, parameters)
                when {
                    command == GitCommand.WORKTREE && parameters == listOf("list", "--porcelain") -> success(listOutput)
                    command == GitCommand.WORKTREE && parameters.firstOrNull() == "remove" -> removeResult
                    command == GitCommand.WORKTREE && parameters == listOf("prune") -> pruneResult
                    command == GitCommand.WORKTREE && parameters.firstOrNull() == "unlock" -> unlockResult
                    command == GitCommand.STASH -> stashResult
                    else -> failure("unexpected command $command $parameters")
                }
            }
        }

        private fun block(path: Path, branch: String?, isBare: Boolean = false, isLocked: Boolean = false, isPrunable: Boolean = false): String {
            return buildString {
                append("worktree ").append(path).append('\n')
                append("HEAD abc1234\n")
                if (branch != null) {
                    append("branch refs/heads/").append(branch).append('\n')
                }
                if (isBare) {
                    append("bare\n")
                }
                if (isLocked) {
                    append("locked\n")
                }
                if (isPrunable) {
                    append("prunable\n")
                }
            }.trimEnd()
        }

        private fun listWithTarget(
            targetPath: Path = target,
            targetBranch: String? = "feat",
            targetBare: Boolean = false,
            targetLocked: Boolean = false,
            targetPrunable: Boolean = false
        ): String {
            return listOf(
                block(path = source, branch = "main"),
                block(
                    path = targetPath,
                    branch = targetBranch,
                    isBare = targetBare,
                    isLocked = targetLocked,
                    isPrunable = targetPrunable
                )
            ).joinToString(separator = "\n\n")
        }

        private fun removeBranchWorktree(service: DiffyWorktreeService, targetPath: Path = target): WorktreeRemovalResult {
            return runBlocking {
                service.removeBranchWorktree(
                    sourceCheckoutRoot = source,
                    worktreePath = targetPath,
                    workTreeDirectory = workTreeDirectory
                )
            }
        }

        @Test
        fun `removeBranchWorktree - should remove without force and then prune`() {
            // GIVEN a present linked work tree
            Files.createDirectories(target)
            listOutput = listWithTarget()
            val service = service()

            // WHEN
            val result = removeBranchWorktree(service = service)

            // THEN
            val worktreeCommands = commands.filter { (_, command, _) -> command == GitCommand.WORKTREE }
                .map { (_, _, parameters) -> parameters }
            assertSoftly {
                result shouldBe WorktreeRemovalResult.Success
                worktreeCommands shouldContainExactly listOf(
                    listOf("list", "--porcelain"),
                    listOf("remove", target.toString()),
                    listOf("prune")
                )
            }
        }

        @Test
        fun `removeBranchWorktree - should accept a pull request work tree`() {
            // GIVEN a present PR work tree, which has no branch-work-tree folder restriction
            val prWorktree = workTreeDirectory.resolve("clone--pr-9").also { Files.createDirectories(it) }
            listOutput = listWithTarget(targetPath = prWorktree, targetBranch = "feature-test")
            val service = service()

            // WHEN
            val result = removeBranchWorktree(service = service, targetPath = prWorktree)

            // THEN
            result shouldBe WorktreeRemovalResult.Success
            commands.map { (_, _, parameters) -> parameters }
                .contains(listOf("remove", prWorktree.toString())) shouldBe true
        }

        @Test
        fun `removeBranchWorktree - should only prune when the folder is already missing`() {
            // GIVEN a missing but still registered work tree
            listOutput = listWithTarget(targetPrunable = true)
            val service = service()

            // WHEN
            val result = removeBranchWorktree(service = service)

            // THEN
            val worktreeCommands = commands.filter { (_, command, _) -> command == GitCommand.WORKTREE }
                .map { (_, _, parameters) -> parameters }
            assertSoftly {
                result shouldBe WorktreeRemovalResult.Success
                worktreeCommands shouldContainExactly listOf(
                    listOf("list", "--porcelain"),
                    listOf("prune")
                )
            }
        }

        @Test
        fun `removeBranchWorktree - should return the git error when remove fails`() {
            // GIVEN
            Files.createDirectories(target)
            listOutput = listWithTarget()
            removeResult = failure("fatal: dirty work tree")
            val service = service()

            // WHEN
            val result = removeBranchWorktree(service = service)

            // THEN
            assertSoftly {
                result.shouldBeInstanceOf<WorktreeRemovalResult.Failed>()
                commands.none { (_, _, parameters) -> parameters == listOf("prune") } shouldBe true
            }
        }

        @Test
        fun `removeBranchWorktree - should return the git error when prune fails`() {
            // GIVEN
            Files.createDirectories(target)
            listOutput = listWithTarget()
            pruneResult = failure("fatal: prune failed")
            val service = service()

            // WHEN
            val result = removeBranchWorktree(service = service)

            // THEN
            result.shouldBeInstanceOf<WorktreeRemovalResult.Failed>()
        }

        @Test
        fun `removeBranchWorktree - should refuse an unregistered path`() {
            // GIVEN a folder that git does not list
            Files.createDirectories(target)
            listOutput = block(path = source, branch = "main")
            val service = service()

            // WHEN
            val result = removeBranchWorktree(service = service)

            // THEN
            assertSoftly {
                result.shouldBeInstanceOf<WorktreeRemovalResult.Failed>()
                commands.none { (_, _, parameters) -> parameters.firstOrNull() == "remove" } shouldBe true
            }
        }

        @Test
        fun `removeBranchWorktree - should refuse the source checkout`() {
            // GIVEN
            val service = service()

            // WHEN
            val result = removeBranchWorktree(service = service, targetPath = source)

            // THEN
            assertSoftly {
                result.shouldBeInstanceOf<WorktreeRemovalResult.Failed>()
                commands.shouldBeEmpty()
            }
        }

        @Test
        fun `removeBranchWorktree - should refuse a bare registration`() {
            // GIVEN
            Files.createDirectories(target)
            listOutput = listWithTarget(targetBranch = null, targetBare = true)
            val service = service()

            // WHEN
            val result = removeBranchWorktree(service = service)

            // THEN
            assertSoftly {
                result.shouldBeInstanceOf<WorktreeRemovalResult.Failed>()
                commands.none { (_, _, parameters) -> parameters.firstOrNull() == "remove" } shouldBe true
            }
        }

        @Test
        fun `removeBranchWorktree - should refuse a filesystem root`() {
            // GIVEN
            val service = service()

            // WHEN
            val result = removeBranchWorktree(service = service, targetPath = Path.of("/"))

            // THEN
            assertSoftly {
                result.shouldBeInstanceOf<WorktreeRemovalResult.Failed>()
                commands.shouldBeEmpty()
            }
        }

        @Test
        fun `removeBranchWorktree - should refuse a path containing the source checkout`() {
            // GIVEN a work tree path that is the parent of the source checkout
            val parent = source.parent
            val service = service()

            // WHEN
            val result = removeBranchWorktree(service = service, targetPath = parent)

            // THEN
            assertSoftly {
                result.shouldBeInstanceOf<WorktreeRemovalResult.Failed>()
                commands.shouldBeEmpty()
            }
        }

        @Test
        fun `stashWorktreeChanges - should run an include-untracked stash with the message`() {
            // GIVEN
            Files.createDirectories(target)
            val service = service()

            // WHEN
            val result = runBlocking {
                service.stashWorktreeChanges(worktreePath = target, message = "diffy: detach feat")
            }

            // THEN
            assertSoftly {
                result shouldBe StashOutcome.Stashed
                commands shouldContainExactly listOf(
                    Triple(
                        target,
                        GitCommand.STASH,
                        listOf("push", "--include-untracked", "-m", "diffy: detach feat")
                    )
                )
            }
        }

        @Test
        fun `stashWorktreeChanges - should report a clean work tree`() {
            // GIVEN
            Files.createDirectories(target)
            stashResult = success("No local changes to save")
            val service = service()

            // WHEN
            val result = runBlocking {
                service.stashWorktreeChanges(worktreePath = target, message = "message")
            }

            // THEN
            result shouldBe StashOutcome.NothingToStash
        }

        @Test
        fun `stashWorktreeChanges - should return the git error`() {
            // GIVEN
            Files.createDirectories(target)
            stashResult = failure("fatal: stash failed")
            val service = service()

            // WHEN
            val result = runBlocking {
                service.stashWorktreeChanges(worktreePath = target, message = "message")
            }

            // THEN
            result shouldBe StashOutcome.Failed(output = "fatal: stash failed")
        }

        @Test
        fun `unlockWorktree - should unlock the registered path`() {
            // GIVEN
            val service = service()

            // WHEN
            val result = runBlocking {
                service.unlockWorktree(sourceCheckoutRoot = source, worktreePath = target)
            }

            // THEN
            assertSoftly {
                result shouldBe WorktreeRemovalResult.Success
                commands shouldContainExactly listOf(
                    Triple(source, GitCommand.WORKTREE, listOf("unlock", target.toString()))
                )
            }
        }
    }

    @Nested
    inner class SeparateLocalBranch {
        private val alias = "diffy/pr9__feature-test1"

        private fun ensure(
            service: DiffyWorktreeService,
            source: Path = sourceRoot,
            worktree: Path = worktreePath,
            separate: Boolean = true,
            sourceBranch: String = prBranch
        ): WorktreeSetupResult {
            return runBlocking {
                service.ensureWorktree(
                    sourceCheckoutRoot = source,
                    worktreePath = worktree,
                    remoteUrl = "https://example.invalid/clone.git",
                    prNumber = 9,
                    sourceBranch = sourceBranch,
                    destinationBranch = "main",
                    separateLocalBranch = separate
                )
            }
        }

        private fun freshScript(
            calls: MutableList<Pair<GitCommand, List<String>>>,
            aliasExists: Boolean = false,
            sourceBranch: String = prBranch,
            onAdd: () -> GitCommandResult = { success() }
        ): (Path, GitCommand, List<String>) -> GitCommandResult {
            return { _, command, parameters ->
                calls += command to parameters
                when {
                    command == GitCommand.FETCH -> {
                        success()
                    }
                    command == GitCommand.WORKTREE && parameters.firstOrNull() == "prune" -> {
                        success()
                    }
                    command == GitCommand.WORKTREE && parameters.firstOrNull() == "list" -> {
                        success()
                    }
                    command == GitCommand.REV_PARSE && parameters.contains("--verify") -> {
                        if (aliasExists) success("refs/heads/$alias") else failure("not a branch")
                    }
                    command == GitCommand.WORKTREE && parameters.firstOrNull() == "add" -> {
                        onAdd()
                    }
                    command == GitCommand.FOR_EACH_REF -> {
                        success()
                    }
                    command == GitCommand.BRANCH -> {
                        success()
                    }
                    command == GitCommand.REV_LIST -> {
                        failure("no revision")
                    }
                    command == GitCommand.REV_PARSE -> {
                        success("deadbeef")
                    }
                    else -> {
                        failure("unexpected command $command $parameters for $sourceBranch")
                    }
                }
            }
        }

        @Test
        fun `ensureWorktree - should create the separate alias from FETCH_HEAD and track the remote source branch`() {
            // GIVEN the separate local branch setting and no alias yet
            val calls = mutableListOf<Pair<GitCommand, List<String>>>()
            val service = serviceWith(freshScript(calls = calls))

            // WHEN
            val result = ensure(service = service)

            // THEN
            result.shouldBeInstanceOf<WorktreeSetupResult.Success>()
            val add = calls.first { (command, parameters) -> command == GitCommand.WORKTREE && parameters.firstOrNull() == "add" }.second
            val upstream = calls
                .filter { (command, parameters) -> command == GitCommand.BRANCH && parameters.any { parameter -> parameter.startsWith("--set-upstream-to=") } }
                .map { (_, parameters) -> parameters }
            assertSoftly {
                add shouldContainExactly listOf("add", "-b", alias, worktreePath.toString(), "FETCH_HEAD")
                upstream shouldContainExactly listOf(listOf("--set-upstream-to=refs/remotes/origin/$prBranch", alias))
            }
        }

        @Test
        fun `ensureWorktree - should check out an existing alias`() {
            // GIVEN the separate local branch setting and an alias left by an earlier work tree
            val calls = mutableListOf<Pair<GitCommand, List<String>>>()
            val service = serviceWith(freshScript(calls = calls, aliasExists = true))

            // WHEN
            val result = ensure(service = service)

            // THEN
            result.shouldBeInstanceOf<WorktreeSetupResult.Success>()
            val add = calls.first { (command, parameters) -> command == GitCommand.WORKTREE && parameters.firstOrNull() == "add" }.second
            add shouldContainExactly listOf("add", worktreePath.toString(), alias)
        }

        @Test
        fun `ensureWorktree - should not collide when the source clone is on the pull request branch`() {
            // GIVEN the source clone is on the pull request source branch, which only blocks the legacy naming
            val calls = mutableListOf<Pair<GitCommand, List<String>>>()
            val service = serviceWith { workingDir, command, parameters ->
                val result = freshScript(calls = calls)(workingDir, command, parameters)
                if (command == GitCommand.REV_PARSE && parameters.contains("--abbrev-ref")) success(prBranch) else result
            }

            // WHEN
            val result = ensure(service = service)

            // THEN
            result.shouldBeInstanceOf<WorktreeSetupResult.Success>()
        }

        @Test
        fun `ensureWorktree - should reuse a worktree on the legacy branch without checking another branch out`(
            @TempDir tempDir: Path
        ) {
            // GIVEN a work tree created by an earlier version on the pull request source branch, with the setting on
            val source = tempDir.resolve("clone").also { Files.createDirectories(it) }
            val existingWorktree = tempDir.resolve(".worktrees/clone--pr-9").also { Files.createDirectories(it) }
            val porcelain = "worktree ${existingWorktree.toAbsolutePath().normalize()}\nHEAD abc123\nbranch refs/heads/$prBranch"
            val calls = mutableListOf<Pair<GitCommand, List<String>>>()
            val service = serviceWith { workingDir, command, parameters ->
                calls += command to parameters
                val inWorktree = workingDir.toAbsolutePath().normalize() == existingWorktree.toAbsolutePath().normalize()
                when {
                    command == GitCommand.FETCH -> success()
                    command == GitCommand.WORKTREE && parameters.firstOrNull() == "prune" -> success()
                    command == GitCommand.WORKTREE && parameters.firstOrNull() == "list" -> success(porcelain)
                    command == GitCommand.REV_PARSE && parameters.contains("--abbrev-ref") && inWorktree -> success(prBranch)
                    command == GitCommand.FOR_EACH_REF -> success()
                    command == GitCommand.BRANCH -> success()
                    else -> failure("unexpected command $command $parameters")
                }
            }

            // WHEN
            val result = ensure(service = service, source = source, worktree = existingWorktree)

            // THEN
            result.shouldBeInstanceOf<WorktreeSetupResult.Success>()
            calls.none { (command, _) -> command == GitCommand.CHECKOUT } shouldBe true
        }

        @Test
        fun `ensureWorktree - should reuse a worktree on the alias when the setting is off`(
            @TempDir tempDir: Path
        ) {
            // GIVEN a work tree already on the alias and the setting turned back off
            val source = tempDir.resolve("clone").also { Files.createDirectories(it) }
            val existingWorktree = tempDir.resolve(".worktrees/clone--pr-9").also { Files.createDirectories(it) }
            val porcelain = "worktree ${existingWorktree.toAbsolutePath().normalize()}\nHEAD abc123\nbranch refs/heads/$alias"
            val calls = mutableListOf<Pair<GitCommand, List<String>>>()
            val service = serviceWith { workingDir, command, parameters ->
                calls += command to parameters
                val inWorktree = workingDir.toAbsolutePath().normalize() == existingWorktree.toAbsolutePath().normalize()
                when {
                    command == GitCommand.FETCH -> success()
                    command == GitCommand.WORKTREE && parameters.firstOrNull() == "prune" -> success()
                    command == GitCommand.WORKTREE && parameters.firstOrNull() == "list" -> success(porcelain)
                    command == GitCommand.REV_PARSE && parameters.contains("--abbrev-ref") && inWorktree -> success(alias)
                    command == GitCommand.FOR_EACH_REF -> success()
                    command == GitCommand.BRANCH -> success()
                    else -> failure("unexpected command $command $parameters")
                }
            }

            // WHEN
            val result = ensure(service = service, source = source, worktree = existingWorktree, separate = false)

            // THEN
            result.shouldBeInstanceOf<WorktreeSetupResult.Success>()
            calls.none { (command, _) -> command == GitCommand.CHECKOUT } shouldBe true
        }

        @Test
        fun `ensureWorktree - should create a missing alias in a clean worktree on another branch`(
            @TempDir tempDir: Path
        ) {
            // GIVEN a clean worktree on main, the setting on, and no alias yet
            val source = tempDir.resolve("clone").also { Files.createDirectories(it) }
            val existingWorktree = tempDir.resolve(".worktrees/clone--pr-9").also { Files.createDirectories(it) }
            val porcelain = "worktree ${existingWorktree.toAbsolutePath().normalize()}\nHEAD abc123\nbranch refs/heads/main"
            val calls = mutableListOf<Pair<GitCommand, List<String>>>()
            val service = serviceWith { workingDir, command, parameters ->
                calls += command to parameters
                val inWorktree = workingDir.toAbsolutePath().normalize() == existingWorktree.toAbsolutePath().normalize()
                when {
                    command == GitCommand.FETCH -> success()
                    command == GitCommand.WORKTREE && parameters.firstOrNull() == "prune" -> success()
                    command == GitCommand.WORKTREE && parameters.firstOrNull() == "list" -> success(porcelain)
                    command == GitCommand.REV_PARSE && parameters.contains("--abbrev-ref") && inWorktree -> success("main")
                    command == GitCommand.STATUS -> success()
                    command == GitCommand.REV_PARSE && parameters.contains("--verify") -> failure("not a branch")
                    command == GitCommand.CHECKOUT -> success()
                    command == GitCommand.FOR_EACH_REF -> success()
                    command == GitCommand.BRANCH -> success()
                    else -> failure("unexpected command $command $parameters")
                }
            }

            // WHEN
            val result = ensure(service = service, source = source, worktree = existingWorktree)

            // THEN
            result.shouldBeInstanceOf<WorktreeSetupResult.Success>()
            val checkout = calls.first { (command, _) -> command == GitCommand.CHECKOUT }.second
            checkout shouldContainExactly listOf("-b", alias, "refs/remotes/origin/$prBranch")
        }

        @Test
        fun `ensureWorktree - should report the work tree that holds the alias`(
            @TempDir tempDir: Path
        ) {
            // GIVEN an alias checked out in another existing work tree
            val source = tempDir.resolve("clone").also { Files.createDirectories(it) }
            val target = tempDir.resolve(".worktrees/clone--pr-9")
            val other = tempDir.resolve("elsewhere/clone--pr-9").also { Files.createDirectories(it) }
            val porcelain = "worktree ${other.toAbsolutePath().normalize()}\nHEAD abc123\nbranch refs/heads/$alias"
            val service = serviceWith { _, command, parameters ->
                when {
                    command == GitCommand.FETCH -> {
                        success()
                    }
                    command == GitCommand.WORKTREE && parameters.firstOrNull() == "prune" -> {
                        success()
                    }
                    command == GitCommand.WORKTREE && parameters.firstOrNull() == "list" -> {
                        success(porcelain)
                    }
                    command == GitCommand.REV_PARSE && parameters.contains("--verify") -> {
                        success("refs/heads/$alias")
                    }
                    command == GitCommand.WORKTREE && parameters.firstOrNull() == "add" -> {
                        failure("'$alias' is already used by worktree at '$other'")
                    }
                    command == GitCommand.REV_PARSE && parameters.contains("--abbrev-ref") -> {
                        success("main")
                    }
                    else -> {
                        failure("unexpected command $command $parameters")
                    }
                }
            }

            // WHEN
            val result = ensure(service = service, source = source, worktree = target)

            // THEN
            val outcome = result.shouldBeInstanceOf<WorktreeSetupResult.BranchCheckedOutInOtherWorktree>()
            assertSoftly(outcome) {
                branchName shouldBe alias
                existingWorktreePath shouldBe other.toAbsolutePath().normalize()
            }
        }

        @Test
        fun `ensureWorktree - should report the generic failure when the work tree holding the alias is gone`(
            @TempDir tempDir: Path
        ) {
            // GIVEN an alias checked out in a work tree whose folder no longer exists
            val source = tempDir.resolve("clone").also { Files.createDirectories(it) }
            val target = tempDir.resolve(".worktrees/clone--pr-9")
            val other = tempDir.resolve("missing/clone--pr-9")
            val porcelain = "worktree ${other.toAbsolutePath().normalize()}\nHEAD abc123\nbranch refs/heads/$alias"
            val service = serviceWith { _, command, parameters ->
                when {
                    command == GitCommand.FETCH -> {
                        success()
                    }
                    command == GitCommand.WORKTREE && parameters.firstOrNull() == "prune" -> {
                        success()
                    }
                    command == GitCommand.WORKTREE && parameters.firstOrNull() == "list" -> {
                        success(porcelain)
                    }
                    command == GitCommand.REV_PARSE && parameters.contains("--verify") -> {
                        success("refs/heads/$alias")
                    }
                    command == GitCommand.WORKTREE && parameters.firstOrNull() == "add" -> {
                        failure("'$alias' is already used by worktree at '$other'")
                    }
                    command == GitCommand.REV_PARSE && parameters.contains("--abbrev-ref") -> {
                        success("main")
                    }
                    else -> {
                        failure("unexpected command $command $parameters")
                    }
                }
            }

            // WHEN
            val result = ensure(service = service, source = source, worktree = target)

            // THEN
            result.shouldBeInstanceOf<WorktreeSetupResult.Failed>()
        }

        @Test
        fun `ensureWorktree - should cap a long source branch in the alias`() {
            // GIVEN a source branch whose suffix exceeds the readability cap
            val calls = mutableListOf<Pair<GitCommand, List<String>>>()
            val longBranch = "PROJ-482_" + "c".repeat(80)
            val service = serviceWith(freshScript(calls = calls, sourceBranch = longBranch))

            // WHEN
            val result = ensure(service = service, sourceBranch = longBranch)

            // THEN
            result.shouldBeInstanceOf<WorktreeSetupResult.Success>()
            val add = calls.first { (command, parameters) -> command == GitCommand.WORKTREE && parameters.firstOrNull() == "add" }.second
            val expectedAlias = "diffy/pr9__PROJ-482_" + "c".repeat(41)
            add shouldContainExactly listOf("add", "-b", expectedAlias, worktreePath.toString(), "FETCH_HEAD")
        }
    }

    @Nested
    inner class BranchCleanup {
        private val alias = "diffy/pr9__feature-test1"
        private val tip = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        private val unpublished = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"

        private fun cleanup(service: DiffyWorktreeService, branchName: String = alias, hashes: List<String>? = emptyList()): PullRequestBranchCleanup {
            return runBlocking {
                service.cleanUpPullRequestBranch(
                    sourceCheckoutRoot = sourceRoot,
                    prNumber = 9,
                    branchName = branchName,
                    pullRequestCommitHashes = hashes
                )
            }
        }

        private fun script(
            listOutput: String = "",
            tipSucceeds: Boolean = true,
            localOnly: List<String> = emptyList(),
            revListSucceeds: Boolean = true,
            deleteSucceeds: Boolean = true,
            calls: MutableList<Pair<GitCommand, List<String>>> = mutableListOf()
        ): (Path, GitCommand, List<String>) -> GitCommandResult {
            return { _, command, parameters ->
                calls += command to parameters
                when {
                    command == GitCommand.WORKTREE && parameters.firstOrNull() == "list" -> {
                        success(listOutput)
                    }
                    command == GitCommand.REV_PARSE && parameters.contains("--verify") -> {
                        if (tipSucceeds) success("$ git rev-parse\n$tip") else failure("unknown revision")
                    }
                    command == GitCommand.REV_LIST -> {
                        if (revListSucceeds) success((listOf("$ git rev-list") + localOnly).joinToString("\n")) else failure("no")
                    }
                    command == GitCommand.BRANCH && parameters.firstOrNull() == "-D" -> {
                        if (deleteSucceeds) success() else failure("cannot delete")
                    }
                    else -> {
                        failure("unexpected command $command $parameters")
                    }
                }
            }
        }

        @Test
        fun `cleanup - should never touch the legacy branch`() {
            // GIVEN
            val service = serviceWith(script())

            // WHEN
            val result = cleanup(service = service, branchName = prBranch)

            // THEN
            result shouldBe PullRequestBranchCleanup.NotAlias
        }

        @Test
        fun `cleanup - should never touch another pull request alias`() {
            // GIVEN
            val service = serviceWith(script())

            // WHEN
            val result = cleanup(service = service, branchName = "diffy/pr10__feature-test1")

            // THEN
            result shouldBe PullRequestBranchCleanup.NotAlias
        }

        @Test
        fun `cleanup - should report AlreadyGone when the branch does not exist`() {
            // GIVEN
            val service = serviceWith(script(tipSucceeds = false))

            // WHEN
            val result = cleanup(service = service)

            // THEN
            result shouldBe PullRequestBranchCleanup.AlreadyGone
        }

        @Test
        fun `cleanup - should keep a branch that is checked out in a work tree`() {
            // GIVEN
            val porcelain = "worktree /tmp/elsewhere\nHEAD abc\nbranch refs/heads/$alias"
            val service = serviceWith(script(listOutput = porcelain))

            // WHEN
            val result = cleanup(service = service)

            // THEN
            result shouldBe PullRequestBranchCleanup.CheckedOutElsewhere
        }

        @Test
        fun `cleanup - should force-delete a branch whose local-only commits are all in the pull request`() {
            // GIVEN the squash-merge case: the commit is not on any remote-tracking ref, but Bitbucket lists it
            val calls = mutableListOf<Pair<GitCommand, List<String>>>()
            val service = serviceWith(
                script(
                    localOnly = listOf(tip),
                    calls = calls
                )
            )

            // WHEN
            val result = cleanup(service = service, hashes = listOf(tip))

            // THEN
            result shouldBe PullRequestBranchCleanup.Deleted(branchName = alias)
            calls.first { (command, parameters) -> command == GitCommand.BRANCH && parameters.firstOrNull() == "-D" }
                .second shouldContainExactly listOf("-D", alias)
        }

        @Test
        fun `cleanup - should force-delete a branch with no local-only commits without a commit list`() {
            // GIVEN
            val service = serviceWith(script(localOnly = emptyList()))

            // WHEN
            val result = cleanup(service = service, hashes = null)

            // THEN
            result shouldBe PullRequestBranchCleanup.Deleted(branchName = alias)
        }

        @Test
        fun `cleanup - should keep unpublished commits and count them`() {
            // GIVEN
            val service = serviceWith(script(localOnly = listOf(tip, unpublished)))

            // WHEN
            val result = cleanup(service = service, hashes = listOf(tip))

            // THEN
            result shouldBe PullRequestBranchCleanup.KeptUnpublished(branchName = alias, count = 1)
        }

        @Test
        fun `cleanup - should keep the branch as unverified when the commit list is missing`() {
            // GIVEN
            val service = serviceWith(script(localOnly = listOf(unpublished)))

            // WHEN
            val result = cleanup(service = service, hashes = null)

            // THEN
            result shouldBe PullRequestBranchCleanup.KeptUnverified(branchName = alias, localOnlyCount = 1)
        }

        @Test
        fun `cleanup - should keep the branch as unverified when rev-list fails`() {
            // GIVEN
            val service = serviceWith(script(revListSucceeds = false))

            // WHEN
            val result = cleanup(service = service, hashes = listOf(tip))

            // THEN
            result shouldBe PullRequestBranchCleanup.KeptUnverified(branchName = alias, localOnlyCount = 0)
        }

        @Test
        fun `cleanup - should report a failed delete`() {
            // GIVEN
            val service = serviceWith(script(localOnly = emptyList(), deleteSucceeds = false))

            // WHEN
            val result = cleanup(service = service)

            // THEN
            result shouldBe PullRequestBranchCleanup.Failed(branchName = alias, output = "cannot delete")
        }

        @Test
        fun `worktreeBranch - should read the branch of the registered work tree`() {
            // GIVEN
            val porcelain = "worktree $worktreePath\nHEAD abc\nbranch refs/heads/$alias"
            val service = serviceWith { _, command, parameters ->
                if (command == GitCommand.WORKTREE && parameters.firstOrNull() == "list") {
                    success(porcelain)
                } else {
                    failure("unexpected command $command $parameters")
                }
            }

            // WHEN
            val branch = runBlocking {
                service.worktreeBranch(sourceCheckoutRoot = sourceRoot, worktreePath = worktreePath)
            }

            // THEN
            branch shouldBe alias
        }
    }

    @Nested
    inner class DeletePullRequestBranch {
        private val alias = "diffy/pr9__feature-test1"
        private val tip = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"

        private fun script(
            listSucceeds: Boolean = true,
            listOutput: String = "",
            tipSucceeds: Boolean = true,
            deleteSucceeds: Boolean = true,
            calls: MutableList<Pair<GitCommand, List<String>>> = mutableListOf()
        ): (Path, GitCommand, List<String>) -> GitCommandResult {
            return { _, command, parameters ->
                calls += command to parameters
                when {
                    command == GitCommand.WORKTREE && parameters.firstOrNull() == "list" -> {
                        if (listSucceeds) success(listOutput) else failure("list failed")
                    }
                    command == GitCommand.REV_PARSE && parameters.contains("--verify") -> {
                        if (tipSucceeds) success("$ git rev-parse\n$tip") else failure("unknown revision")
                    }
                    command == GitCommand.BRANCH && parameters.firstOrNull() == "-D" -> {
                        if (deleteSucceeds) success() else failure("cannot delete")
                    }
                    else -> {
                        failure("unexpected command $command $parameters")
                    }
                }
            }
        }

        @Test
        fun `delete - should not touch a non-alias and should make no git call`() {
            // GIVEN
            var gitCalled = false
            val service = serviceWith { _, _, _ ->
                gitCalled = true
                success()
            }

            // WHEN
            val result = runBlocking {
                service.deletePullRequestBranch(
                    sourceCheckoutRoot = sourceRoot,
                    prNumber = 9,
                    branchName = prBranch
                )
            }

            // THEN
            assertSoftly {
                result shouldBe PullRequestBranchCleanup.NotAlias
                gitCalled shouldBe false
            }
        }

        @Test
        fun `delete - should keep a branch checked out in another work tree`() {
            // GIVEN
            val calls = mutableListOf<Pair<GitCommand, List<String>>>()
            val porcelain = "worktree /tmp/elsewhere\nHEAD abc\nbranch refs/heads/$alias"
            val service = serviceWith(script(listOutput = porcelain, calls = calls))

            // WHEN
            val result = runBlocking {
                service.deletePullRequestBranch(sourceCheckoutRoot = sourceRoot, prNumber = 9, branchName = alias)
            }

            // THEN
            assertSoftly {
                result shouldBe PullRequestBranchCleanup.CheckedOutElsewhere
                calls.none { (command, _) -> command == GitCommand.BRANCH } shouldBe true
            }
        }

        @Test
        fun `delete - should report AlreadyGone for a missing tip`() {
            // GIVEN
            val service = serviceWith(script(tipSucceeds = false))

            // WHEN
            val result = runBlocking {
                service.deletePullRequestBranch(sourceCheckoutRoot = sourceRoot, prNumber = 9, branchName = alias)
            }

            // THEN
            result shouldBe PullRequestBranchCleanup.AlreadyGone
        }

        @Test
        fun `delete - should force-delete the alias even with local-only commits`() {
            // GIVEN
            val calls = mutableListOf<Pair<GitCommand, List<String>>>()
            val service = serviceWith(script(calls = calls))

            // WHEN
            val result = runBlocking {
                service.deletePullRequestBranch(sourceCheckoutRoot = sourceRoot, prNumber = 9, branchName = alias)
            }

            // THEN
            assertSoftly {
                result shouldBe PullRequestBranchCleanup.Deleted(branchName = alias)
                calls.first { (command, _) -> command == GitCommand.BRANCH }.second shouldContainExactly listOf("-D", alias)
                calls.none { (command, _) -> command == GitCommand.REV_LIST } shouldBe true
            }
        }

        @Test
        fun `delete - should report a failed delete`() {
            // GIVEN
            val service = serviceWith(script(deleteSucceeds = false))

            // WHEN
            val result = runBlocking {
                service.deletePullRequestBranch(sourceCheckoutRoot = sourceRoot, prNumber = 9, branchName = alias)
            }

            // THEN
            result shouldBe PullRequestBranchCleanup.Failed(branchName = alias, output = "cannot delete")
        }

        @Test
        fun `delete - should report a failed worktree list`() {
            // GIVEN
            val service = serviceWith(script(listSucceeds = false))

            // WHEN
            val result = runBlocking {
                service.deletePullRequestBranch(sourceCheckoutRoot = sourceRoot, prNumber = 9, branchName = alias)
            }

            // THEN
            result shouldBe PullRequestBranchCleanup.Failed(branchName = alias, output = "list failed")
        }
    }

    @Nested
    inner class LocalOnlyCommitCount {
        private val alias = "diffy/pr9__feature-test1"
        private val tip = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"

        private fun script(
            tipSucceeds: Boolean = true,
            revListSucceeds: Boolean = true,
            revListLines: List<String> = emptyList()
        ): (Path, GitCommand, List<String>) -> GitCommandResult {
            return { _, command, _ ->
                when (command) {
                    GitCommand.REV_PARSE -> {
                        if (tipSucceeds) success("$ git rev-parse\n$tip") else failure("unknown revision")
                    }
                    GitCommand.REV_LIST -> {
                        if (revListSucceeds) {
                            success((listOf("$ git rev-list") + revListLines).joinToString("\n"))
                        } else {
                            failure("rev-list failed")
                        }
                    }
                    else -> {
                        failure("unexpected command $command")
                    }
                }
            }
        }

        @Test
        fun `count - should count non-blank rev-list lines`() {
            // GIVEN
            val service = serviceWith(
                script(revListLines = listOf(tip, "", "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"))
            )

            // WHEN
            val count = runBlocking {
                service.localOnlyCommitCount(sourceCheckoutRoot = sourceRoot, branchName = alias)
            }

            // THEN
            count shouldBe 2
        }

        @Test
        fun `count - should be zero for a missing branch`() {
            // GIVEN
            val service = serviceWith(script(tipSucceeds = false))

            // WHEN
            val count = runBlocking {
                service.localOnlyCommitCount(sourceCheckoutRoot = sourceRoot, branchName = alias)
            }

            // THEN
            count shouldBe 0
        }

        @Test
        fun `count - should be null when rev-list fails`() {
            // GIVEN
            val service = serviceWith(script(revListSucceeds = false))

            // WHEN
            val count = runBlocking {
                service.localOnlyCommitCount(sourceCheckoutRoot = sourceRoot, branchName = alias)
            }

            // THEN
            count shouldBe null
        }
    }

    @Nested
    inner class WorktreeEntry {
        @Test
        fun `entry - should return branch, locked and prunable flags`() {
            // GIVEN
            val porcelain =
                """
                worktree $worktreePath
                HEAD abc
                branch refs/heads/diffy/pr9__feature-test1
                locked
                prunable gitdir file points to non-existent location
                """.trimIndent()
            val service = serviceWith { _, command, parameters ->
                if (command == GitCommand.WORKTREE && parameters.firstOrNull() == "list") {
                    success(porcelain)
                } else {
                    failure("unexpected command $command $parameters")
                }
            }

            // WHEN
            val entry = runBlocking {
                service.worktreeEntry(sourceCheckoutRoot = sourceRoot, worktreePath = worktreePath)
            }

            // THEN
            entry shouldBe WorktreeEntry(
                path = worktreePath,
                head = "abc",
                branchName = "diffy/pr9__feature-test1",
                isBare = false,
                isDetached = false,
                isLocked = true,
                lockReason = null,
                isPrunable = true
            )
        }

        @Test
        fun `entry - should be null for an unknown path`() {
            // GIVEN
            val porcelain = "worktree /tmp/other\nHEAD abc\nbranch refs/heads/main"
            val service = serviceWith { _, command, _ ->
                if (command == GitCommand.WORKTREE) success(porcelain) else failure("unexpected")
            }

            // WHEN
            val entry = runBlocking {
                service.worktreeEntry(sourceCheckoutRoot = sourceRoot, worktreePath = worktreePath)
            }

            // THEN
            entry shouldBe null
        }

        @Test
        fun `entry - should be null when the list fails`() {
            // GIVEN
            val service = serviceWith { _, _, _ -> failure("list failed") }

            // WHEN
            val entry = runBlocking {
                service.worktreeEntry(sourceCheckoutRoot = sourceRoot, worktreePath = worktreePath)
            }

            // THEN
            entry shouldBe null
        }
    }

    @Nested
    inner class CleanupWorktree {
        @TempDir
        lateinit var root: Path

        private val source: Path = sourceRoot
        private val workTreeDirectory: Path
            get() = root.resolve(".worktrees")
        private val target: Path
            get() = workTreeDirectory.resolve("clone--feat")

        private val commands = mutableListOf<Triple<Path, GitCommand, List<String>>>()
        private var listOutput = ""
        private var removeResult: GitCommandResult = success()
        private var pruneResult: GitCommandResult = success()
        private var unlockResult: GitCommandResult = success()

        private fun service(): DiffyWorktreeService {
            return serviceWith { workingDirectory, command, parameters ->
                commands += Triple(workingDirectory, command, parameters)
                when {
                    command == GitCommand.WORKTREE && parameters == listOf("list", "--porcelain") -> success(listOutput)
                    command == GitCommand.WORKTREE && parameters.firstOrNull() == "remove" -> removeResult
                    command == GitCommand.WORKTREE && parameters == listOf("prune") -> pruneResult
                    command == GitCommand.WORKTREE && parameters.firstOrNull() == "unlock" -> unlockResult
                    else -> failure("unexpected command $command $parameters")
                }
            }
        }

        private fun block(path: Path, branch: String?, isBare: Boolean = false, isLocked: Boolean = false, isPrunable: Boolean = false): String {
            return buildString {
                append("worktree ").append(path).append('\n')
                append("HEAD abc1234\n")
                if (branch != null) {
                    append("branch refs/heads/").append(branch).append('\n')
                }
                if (isBare) {
                    append("bare\n")
                }
                if (isLocked) {
                    append("locked\n")
                }
                if (isPrunable) {
                    append("prunable\n")
                }
            }.trimEnd()
        }

        private fun listWithTarget(
            targetPath: Path = target,
            targetBranch: String? = "feat",
            targetBare: Boolean = false,
            targetLocked: Boolean = false,
            targetPrunable: Boolean = false
        ): String {
            return listOf(
                block(path = source, branch = "main"),
                block(
                    path = targetPath,
                    branch = targetBranch,
                    isBare = targetBare,
                    isLocked = targetLocked,
                    isPrunable = targetPrunable
                )
            ).joinToString(separator = "\n\n")
        }

        private fun removeForCleanup(service: DiffyWorktreeService, targetPath: Path = target, directory: Path? = workTreeDirectory): WorktreeRemovalResult {
            return runBlocking {
                service.removeLinkedWorktreeForCleanup(
                    sourceCheckoutRoot = source,
                    worktreePath = targetPath,
                    workTreeDirectory = directory
                )
            }
        }

        @Test
        fun `removeLinkedWorktreeForCleanup - should force remove and prune`() {
            // GIVEN a present linked work tree
            Files.createDirectories(target)
            listOutput = listWithTarget()
            val service = service()

            // WHEN
            val result = removeForCleanup(service = service)

            // THEN
            val worktreeCommands = commands.filter { (_, command, _) -> command == GitCommand.WORKTREE }
                .map { (_, _, parameters) -> parameters }
            assertSoftly {
                result shouldBe WorktreeRemovalResult.Success
                worktreeCommands shouldContainExactly listOf(
                    listOf("list", "--porcelain"),
                    listOf("remove", "--force", target.toString()),
                    listOf("prune")
                )
            }
        }

        @Test
        fun `removeLinkedWorktreeForCleanup - should unlock a locked work tree first`() {
            // GIVEN a locked linked work tree
            Files.createDirectories(target)
            listOutput = listWithTarget(targetLocked = true)
            val service = service()

            // WHEN
            val result = removeForCleanup(service = service)

            // THEN
            val worktreeCommands = commands.filter { (_, command, _) -> command == GitCommand.WORKTREE }
                .map { (_, _, parameters) -> parameters }
            assertSoftly {
                result shouldBe WorktreeRemovalResult.Success
                worktreeCommands shouldContainExactly listOf(
                    listOf("list", "--porcelain"),
                    listOf("unlock", target.toString()),
                    listOf("remove", "--force", target.toString()),
                    listOf("prune")
                )
            }
        }

        @Test
        fun `removeLinkedWorktreeForCleanup - should only prune a missing work tree`() {
            // GIVEN a missing but registered work tree
            listOutput = listWithTarget(targetPrunable = true)
            val service = service()

            // WHEN
            val result = removeForCleanup(service = service)

            // THEN
            val worktreeCommands = commands.filter { (_, command, _) -> command == GitCommand.WORKTREE }
                .map { (_, _, parameters) -> parameters }
            assertSoftly {
                result shouldBe WorktreeRemovalResult.Success
                worktreeCommands shouldContainExactly listOf(
                    listOf("list", "--porcelain"),
                    listOf("prune")
                )
            }
        }

        @Test
        fun `removeLinkedWorktreeForCleanup - should allow a work tree outside the work tree root`() {
            // GIVEN a work tree created by hand outside the configured root
            val outside = root.resolve("elsewhere/clone--feat").also { path -> Files.createDirectories(path) }
            listOutput = listWithTarget(targetPath = outside)
            val service = service()

            // WHEN
            val result = removeForCleanup(service = service, targetPath = outside)

            // THEN
            result shouldBe WorktreeRemovalResult.Success
        }

        @Test
        fun `removeLinkedWorktreeForCleanup - should work without a configured work tree root`() {
            // GIVEN a work tree and no projects directory
            Files.createDirectories(target)
            listOutput = listWithTarget()
            val service = service()

            // WHEN
            val result = removeForCleanup(service = service, directory = null)

            // THEN
            result shouldBe WorktreeRemovalResult.Success
        }

        @Test
        fun `removeLinkedWorktreeForCleanup - should refuse the main work tree`() {
            // GIVEN
            val service = service()

            // WHEN
            val result = removeForCleanup(service = service, targetPath = source)

            // THEN
            assertSoftly {
                result.shouldBeInstanceOf<WorktreeRemovalResult.Failed>()
                commands.shouldBeEmpty()
            }
        }

        @Test
        fun `removeLinkedWorktreeForCleanup - should refuse a path containing the source checkout`() {
            // GIVEN
            val service = service()

            // WHEN
            val result = removeForCleanup(service = service, targetPath = source.parent)

            // THEN
            assertSoftly {
                result.shouldBeInstanceOf<WorktreeRemovalResult.Failed>()
                commands.shouldBeEmpty()
            }
        }

        @Test
        fun `removeLinkedWorktreeForCleanup - should return the git error when remove fails`() {
            // GIVEN
            Files.createDirectories(target)
            listOutput = listWithTarget()
            removeResult = failure("fatal: could not remove")
            val service = service()

            // WHEN
            val result = removeForCleanup(service = service)

            // THEN
            assertSoftly {
                result.shouldBeInstanceOf<WorktreeRemovalResult.Failed>()
                commands.none { (_, _, parameters) -> parameters == listOf("prune") } shouldBe true
            }
        }
    }
}