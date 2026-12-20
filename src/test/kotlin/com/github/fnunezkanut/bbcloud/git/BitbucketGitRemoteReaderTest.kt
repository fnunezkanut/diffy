package com.github.fnunezkanut.bbcloud.git

import com.github.fnunezkanut.bbcloud.project.ProjectRepositoryResolver
import com.github.fnunezkanut.bbcloud.project.ResolvedProjectRepository
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

@Tag("unit")
class BitbucketGitRemoteReaderTest {
    @TempDir
    lateinit var tempDir: Path

    @Test
    fun `readRemoteUrl - should read origin url from a normal git directory`() {
        val checkout = createCheckout(checkoutName = "myrepo")
        writeGitConfig(
            dir = checkout,
            sections = mapOf(
                "origin" to mapOf("url" to "git@bitbucket.org:workspace/myrepo.git")
            )
        )

        BitbucketGitRemoteReader.readRemoteUrl(checkout) shouldBe "git@bitbucket.org:workspace/myrepo.git"
    }

    @Test
    fun `readRemoteUrl - should fall back to pushurl when url is absent`() {
        val checkout = createCheckout(checkoutName = "myrepo")
        writeGitConfig(
            dir = checkout,
            sections = mapOf(
                "origin" to mapOf("pushurl" to "git@bitbucket.org:workspace/myrepo.git")
            )
        )

        BitbucketGitRemoteReader.readRemoteUrl(checkout) shouldBe "git@bitbucket.org:workspace/myrepo.git"
    }

    @Test
    fun `readRemoteUrl - should fall back to the first remote when origin is absent`() {
        val checkout = createCheckout(checkoutName = "myrepo")
        writeGitConfig(
            dir = checkout,
            sections = mapOf(
                "upstream" to mapOf("url" to "git@bitbucket.org:workspace/myrepo.git")
            )
        )

        BitbucketGitRemoteReader.readRemoteUrl(checkout) shouldBe "git@bitbucket.org:workspace/myrepo.git"
    }

    @Test
    fun `readRemoteUrl - should prefer origin over other remotes`() {
        val checkout = createCheckout(checkoutName = "myrepo")
        writeGitConfig(
            dir = checkout,
            sections = mapOf(
                "origin" to mapOf("url" to "git@bitbucket.org:workspace/myrepo.git"),
                "upstream" to mapOf("url" to "git@bitbucket.org:workspace/other.git")
            )
        )

        BitbucketGitRemoteReader.readRemoteUrl(checkout) shouldBe "git@bitbucket.org:workspace/myrepo.git"
    }

    @Test
    fun `readRemoteUrl - should return null when no remote exists`() {
        val checkout = createCheckout(checkoutName = "myrepo")
        writeGitConfig(dir = checkout, sections = emptyMap())

        BitbucketGitRemoteReader.readRemoteUrl(checkout) shouldBe null
    }

    @Test
    fun `readRemoteUrl - should return null when no git directory is present`() {
        val checkout = tempDir.resolve("no-git-dir")
        Files.createDirectory(checkout)

        BitbucketGitRemoteReader.readRemoteUrl(checkout) shouldBe null
    }

    @Test
    fun `readRemoteUrl - should read the gitdir config when there is no commondir`() {
        val checkout = createCheckout(checkoutName = "myrepo", dotGitIsFile = true)
        val gitDir = tempDir.resolve("myrepo.git")
        Files.createDirectory(gitDir)
        writeGitConfig(
            dir = gitDir,
            sections = mapOf("origin" to mapOf("url" to "git@bitbucket.org:workspace/myrepo.git"))
        )
        writeGitfile(checkout = checkout, gitDirPath = gitDir)

        BitbucketGitRemoteReader.readRemoteUrl(checkout) shouldBe "git@bitbucket.org:workspace/myrepo.git"
    }

    @Test
    fun `readRemoteUrl - should read the common config for a linked worktree`() {
        // GIVEN a linked work tree whose gitdir has no config and whose commondir points at the clone's common dir
        val mainGitDir = Files.createDirectories(tempDir.resolve("main").resolve(".git"))
        writeGitConfig(
            dir = mainGitDir.parent,
            sections = mapOf("origin" to mapOf("url" to "git@bitbucket.org:workspace/myrepo.git"))
        )
        val checkout = createLinkedWorktree(checkoutName = "myrepo--feature-x", mainGitDir = mainGitDir)

        // WHEN the remote is read
        val result = BitbucketGitRemoteReader.readRemoteUrl(checkout)

        // THEN the shared config of the clone is used
        result shouldBe "git@bitbucket.org:workspace/myrepo.git"
    }

    @Test
    fun `readRemoteUrl - should resolve a relative gitdir pointer against the checkout root`() {
        // GIVEN a work tree whose .git pointer is relative to the work tree folder
        val mainGitDir = Files.createDirectories(tempDir.resolve("main").resolve(".git"))
        writeGitConfig(
            dir = mainGitDir.parent,
            sections = mapOf("origin" to mapOf("url" to "git@bitbucket.org:workspace/myrepo.git"))
        )
        val checkout = createLinkedWorktree(checkoutName = "myrepo--feature-x", mainGitDir = mainGitDir)
        Files.writeString(checkout.resolve(".git"), "gitdir: ../main/.git/worktrees/myrepo--feature-x\n")

        // WHEN the remote is read
        val result = BitbucketGitRemoteReader.readRemoteUrl(checkout)

        // THEN the pointer is resolved against the work tree, not the process working directory
        result shouldBe "git@bitbucket.org:workspace/myrepo.git"
    }

    @Test
    fun `readRemoteUrl - should resolve an absolute commondir`() {
        // GIVEN a work tree whose commondir holds the absolute path of the clone's common dir
        val mainGitDir = Files.createDirectories(tempDir.resolve("main").resolve(".git"))
        writeGitConfig(
            dir = mainGitDir.parent,
            sections = mapOf("origin" to mapOf("url" to "git@bitbucket.org:workspace/myrepo.git"))
        )
        val checkout = createLinkedWorktree(
            checkoutName = "myrepo--feature-x",
            mainGitDir = mainGitDir,
            commonDirContent = mainGitDir.toAbsolutePath().toString()
        )

        // WHEN the remote is read
        val result = BitbucketGitRemoteReader.readRemoteUrl(checkout)

        // THEN the shared config of the clone is used
        result shouldBe "git@bitbucket.org:workspace/myrepo.git"
    }

    @Test
    fun `readRemoteUrl - should return null when the commondir target has no config`() {
        // GIVEN a work tree whose commondir points at a folder without a config
        val mainGitDir = Files.createDirectories(tempDir.resolve("main").resolve(".git"))
        val emptyCommonDir = Files.createDirectory(tempDir.resolve("empty-common"))
        val checkout = createLinkedWorktree(
            checkoutName = "myrepo--feature-x",
            mainGitDir = mainGitDir,
            commonDirContent = emptyCommonDir.toAbsolutePath().toString()
        )

        // WHEN the remote is read
        val result = BitbucketGitRemoteReader.readRemoteUrl(checkout)

        // THEN no remote is found
        result shouldBe null
    }

    @Test
    fun `readRemoteUrl - should resolve the repository of a branch worktree from its shared git config`() {
        // GIVEN a branch work tree under the configured work tree root, with its origin only in the clone's config
        val mainGitDir = Files.createDirectories(tempDir.resolve("main").resolve(".git"))
        writeGitConfig(
            dir = mainGitDir.parent,
            sections = mapOf("origin" to mapOf("url" to "git@bitbucket.org:remote-workspace/myrepo.git"))
        )
        val workTreeDirectory = tempDir.resolve(".worktrees")
        val checkout = createLinkedWorktree(
            checkoutName = "myrepo--feature-x",
            mainGitDir = mainGitDir,
            checkoutParent = workTreeDirectory
        )

        // WHEN the repository is resolved with the real remote reader
        val result = ProjectRepositoryResolver.resolve(
            projectBasePath = checkout.toString(),
            configuredWorkspace = "configured-workspace",
            readRemoteUrl = BitbucketGitRemoteReader::readRemoteUrl,
            workTreeDirectory = workTreeDirectory.toString()
        )

        // THEN the remote slug and workspace are used, not the work tree folder name
        result shouldBe ResolvedProjectRepository(workspace = "remote-workspace", repoSlug = "myrepo")
    }

    @Test
    fun `readRemoteUrl - should ignore non-remote ini sections`() {
        val checkout = createCheckout(checkoutName = "myrepo")
        writeGitConfig(
            dir = checkout,
            sections = mapOf(
                "core" to mapOf("repositoryformatversion" to "0"),
                "origin" to mapOf("url" to "git@bitbucket.org:workspace/myrepo.git")
            )
        )

        BitbucketGitRemoteReader.readRemoteUrl(checkout) shouldBe "git@bitbucket.org:workspace/myrepo.git"
    }

    private fun createCheckout(checkoutName: String, dotGitIsFile: Boolean = false): Path {
        val checkout = tempDir.resolve(checkoutName)
        Files.createDirectory(checkout)
        if (dotGitIsFile) {
            Files.createTempFile(checkout, ".git", "")
        } else {
            Files.createDirectory(checkout.resolve(".git"))
        }
        return checkout
    }

    private fun writeGitConfig(dir: Path, sections: Map<String, Map<String, String>>) {
        val configPath = if (Files.isDirectory(dir.resolve(".git"))) {
            dir.resolve(".git").resolve("config")
        } else {
            dir.resolve("config")
        }
        val lines = sections.flatMap { (name, kv) ->
            listOf("[remote \"$name\"]") + kv.map { (k, v) -> "$k = $v" }
        }
        Files.write(configPath, lines)
    }

    private fun writeGitfile(checkout: Path, gitDirPath: Path) {
        val gitfile = checkout.resolve(".git")
        Files.writeString(gitfile, "gitdir: ${gitDirPath.toAbsolutePath()}")
    }

    /** Builds `<main>/.git/worktrees/<checkoutName>` with a `commondir`, and a work tree checkout holding the `.git` file. */
    private fun createLinkedWorktree(checkoutName: String, mainGitDir: Path, commonDirContent: String = "../..", checkoutParent: Path = tempDir): Path {
        val worktreeGitDir = Files.createDirectories(mainGitDir.resolve("worktrees").resolve(checkoutName))
        Files.writeString(worktreeGitDir.resolve("commondir"), "$commonDirContent\n")
        Files.writeString(worktreeGitDir.resolve("HEAD"), "ref: refs/heads/feature\n")
        Files.createDirectories(checkoutParent)
        val checkout = Files.createDirectory(checkoutParent.resolve(checkoutName))
        writeGitfile(checkout = checkout, gitDirPath = worktreeGitDir)
        return checkout
    }
}