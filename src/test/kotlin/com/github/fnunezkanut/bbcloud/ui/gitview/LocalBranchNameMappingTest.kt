package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.git.view.GitRefEntry
import com.github.fnunezkanut.bbcloud.git.view.GitRefKind
import com.github.fnunezkanut.bbcloud.ui.components.DiffyPluginIcons
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Path
import java.util.Properties

@Tag("unit")
class LocalBranchNameMappingTest {
    @Test
    fun `localBranchNameMapping - should map a local alias to a differently named upstream branch`() {
        // GIVEN
        val ref = localRef(
            name = "feature/alias",
            isHead = false,
            upstream = "origin/feature/server",
            upstreamRemote = "origin",
            upstreamBranch = "feature/server"
        )

        // WHEN
        val mapping = localBranchNameMapping(ref = ref)

        // THEN
        mapping shouldBe LocalBranchNameMapping(localName = "feature/alias", remoteName = "feature/server")
    }

    @Test
    fun `localBranchNameMapping - should hide the banner when local and upstream names match`() {
        // GIVEN
        val ref = localRef(
            name = "feature/x",
            isHead = true,
            upstream = "origin/feature/x",
            upstreamRemote = "origin",
            upstreamBranch = "feature/x"
        )

        // WHEN
        val mapping = localBranchNameMapping(ref = ref)

        // THEN
        mapping shouldBe null
    }

    @Test
    fun `localBranchNameMapping - should hide the banner when no upstream is configured`() {
        // GIVEN
        val ref = localRef(name = "feature/alias", isHead = false)

        // WHEN
        val mapping = localBranchNameMapping(ref = ref)

        // THEN
        mapping shouldBe null
    }

    @Test
    fun `localBranchNameMapping - should hide the banner when the upstream is gone`() {
        // GIVEN
        val ref = localRef(
            name = "feature/alias",
            isHead = false,
            upstream = "origin/feature/server",
            upstreamGone = true,
            upstreamRemote = "origin",
            upstreamBranch = "feature/server"
        )

        // WHEN
        val mapping = localBranchNameMapping(ref = ref)

        // THEN
        mapping shouldBe null
    }

    @Test
    fun `localBranchNameMapping - should hide the banner for a local upstream`() {
        // GIVEN
        val ref = localRef(
            name = "feature/alias",
            isHead = false,
            upstream = "main",
            upstreamRemote = ".",
            upstreamBranch = "main"
        )

        // WHEN
        val mapping = localBranchNameMapping(ref = ref)

        // THEN
        mapping shouldBe null
    }

    @Test
    fun `localBranchNameMapping - should preserve slash paths and show case-only differences`() {
        // GIVEN
        val slashPath = localRef(
            name = "alias",
            isHead = false,
            upstream = "origin/feature/server",
            upstreamRemote = "origin",
            upstreamBranch = "feature/server"
        )
        val caseOnlyDifference = localRef(
            name = "Feature/x",
            isHead = false,
            upstream = "origin/feature/x",
            upstreamRemote = "origin",
            upstreamBranch = "feature/x"
        )

        // WHEN
        val slashPathMapping = localBranchNameMapping(ref = slashPath)
        val caseOnlyMapping = localBranchNameMapping(ref = caseOnlyDifference)

        // THEN
        assertSoftly {
            slashPathMapping?.remoteName shouldBe "feature/server"
            caseOnlyMapping shouldBe LocalBranchNameMapping(localName = "Feature/x", remoteName = "feature/x")
        }
    }

    @Test
    fun `localBranchNameMapping - should ignore non-local refs and blank structured upstream values`() {
        // GIVEN
        val remoteRef = localRef(
            name = "feature/alias",
            isHead = false,
            upstream = "origin/feature/server",
            upstreamRemote = "origin",
            upstreamBranch = "feature/server"
        ).copy(kind = GitRefKind.REMOTE)
        val blankRemote = localRef(
            name = "feature/alias",
            isHead = false,
            upstream = "origin/feature/server",
            upstreamRemote = " ",
            upstreamBranch = "feature/server"
        )
        val blankBranch = localRef(
            name = "feature/alias",
            isHead = false,
            upstream = "origin/feature/server",
            upstreamRemote = "origin",
            upstreamBranch = " "
        )

        // WHEN
        val remoteMapping = localBranchNameMapping(ref = remoteRef)
        val blankRemoteMapping = localBranchNameMapping(ref = blankRemote)
        val blankBranchMapping = localBranchNameMapping(ref = blankBranch)

        // THEN
        assertSoftly {
            remoteMapping shouldBe null
            blankRemoteMapping shouldBe null
            blankBranchMapping shouldBe null
        }
    }

    @Test
    fun `currentBranchNameMapping - should map only the checked out branch`() {
        // GIVEN
        val current = localRef(
            name = "alias/current",
            isHead = true,
            upstream = "origin/feature/current",
            upstreamRemote = "origin",
            upstreamBranch = "feature/current"
        )
        val other = localRef(
            name = "alias/other",
            isHead = false,
            upstream = "origin/feature/other",
            upstreamRemote = "origin",
            upstreamBranch = "feature/other"
        )
        val state = GitViewUiState(repository = GitViewRepository(root = Path.of("/repo")), refs = listOf(other, current))

        // WHEN
        val mapping = currentBranchNameMapping(state = state)

        // THEN
        mapping shouldBe LocalBranchNameMapping(localName = "alias/current", remoteName = "feature/current")
    }

    @Test
    fun `currentBranchNameMapping - should hide the banner when HEAD is detached`() {
        // GIVEN
        val other = localRef(
            name = "alias/other",
            isHead = false,
            upstream = "origin/feature/other",
            upstreamRemote = "origin",
            upstreamBranch = "feature/other"
        )
        val state = GitViewUiState(repository = GitViewRepository(root = Path.of("/repo")), refs = listOf(other))

        // WHEN
        val mapping = currentBranchNameMapping(state = state)

        // THEN
        mapping shouldBe null
    }

    @Test
    fun `local branch alias banner bundle - should describe the local alias and origin remote branch`() {
        // GIVEN
        val properties = Properties()
        val stream = checkNotNull(DiffyPluginIcons::class.java.getResourceAsStream("/messages/DiffyBundle.properties"))
        stream.use { properties.load(it) }

        // THEN
        assertSoftly {
            properties.getProperty("gitView.header.branch.alias") shouldBe "Local Branch Alias: {0}"
            properties.getProperty("gitView.header.branch.alias.remote") shouldBe "origin/{0}"
        }
    }

    private fun localRef(
        name: String,
        isHead: Boolean,
        upstream: String? = null,
        upstreamGone: Boolean = false,
        upstreamRemote: String? = null,
        upstreamBranch: String? = null
    ): GitRefEntry {
        return GitRefEntry(
            kind = GitRefKind.LOCAL,
            fullName = "refs/heads/$name",
            shortName = name,
            remote = null,
            targetHash = "abc",
            isHead = isHead,
            upstream = upstream,
            ahead = 0,
            behind = 0,
            upstreamGone = upstreamGone,
            upstreamRemote = upstreamRemote,
            upstreamBranch = upstreamBranch
        )
    }
}