package com.github.fnunezkanut.bbcloud.git.view

import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class RemoteRefTreeTest {
    private fun remote(shortName: String): GitRefEntry {
        return GitRefEntry(
            kind = GitRefKind.REMOTE,
            fullName = "refs/remotes/$shortName",
            shortName = shortName,
            remote = shortName.substringBefore('/'),
            targetHash = "h",
            isHead = false,
            upstream = null,
            ahead = 0,
            behind = 0,
            upstreamGone = false
        )
    }

    private fun describe(nodes: List<RemoteRefNode>, indent: String = ""): List<String> {
        return nodes.flatMap { node ->
            when (node) {
                is RemoteRefNode.Folder -> listOf("$indent${node.name}/") + describe(nodes = node.children, indent = "$indent  ")
                is RemoteRefNode.Leaf -> listOf("$indent${node.name}")
            }
        }
    }

    @Test
    fun `build - should nest folders before branches and sort case-insensitively`() {
        // GIVEN
        val refs = listOf(
            remote("origin/main"),
            remote("origin/HEAD"),
            remote("origin/1.17.0"),
            remote("origin/dependabot/gradle/org.jetbrains.compose-1.12.2"),
            remote("origin/dependabot/gradle/Alpha"),
            remote("backup/x")
        )

        // WHEN
        val tree = RemoteRefTree.build(remoteRefs = refs)

        // THEN
        describe(nodes = tree) shouldContainExactly listOf(
            "backup/",
            "  x",
            "origin/",
            "  dependabot/",
            "    gradle/",
            "      Alpha",
            "      org.jetbrains.compose-1.12.2",
            "  1.17.0",
            "  HEAD",
            "  main"
        )
        tree.first().shouldBeInstanceOf<RemoteRefNode.Folder>()
    }

    @Test
    fun `remoteBranchName - should strip the remote prefix and keep nested path segments`() {
        // THEN
        remoteBranchName(ref = remote("origin/feature/nested/branch")) shouldBe "feature/nested/branch"
    }

    @Test
    fun `isRemoteHead - should recognize only the remote HEAD pointer`() {
        // THEN
        isRemoteHead(ref = remote("origin/HEAD")) shouldBe true
        isRemoteHead(ref = remote("origin/main")) shouldBe false
        isRemoteHead(ref = remote("origin/feature/HEAD")) shouldBe false
    }
}