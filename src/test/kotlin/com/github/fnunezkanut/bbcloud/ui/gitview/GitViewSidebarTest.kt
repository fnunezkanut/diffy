package com.github.fnunezkanut.bbcloud.ui.gitview

import androidx.compose.ui.graphics.Color
import com.github.fnunezkanut.bbcloud.git.view.GitRefEntry
import com.github.fnunezkanut.bbcloud.git.view.GitRefKind
import com.github.fnunezkanut.bbcloud.git.view.GitRemoteProvider
import com.github.fnunezkanut.bbcloud.ui.components.DiffyPluginIcons
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.jetbrains.jewel.ui.icons.AllIconsKeys
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.w3c.dom.Element
import java.util.Properties
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.time.Instant

@Tag("unit")
class GitViewSidebarTest {
    @Test
    fun `remotesSectionIcon - should pick the icon of the hosting service and a globe otherwise`() {
        // WHEN
        val icons = GitRemoteProvider.entries.associateWith { provider -> remotesSectionIcon(provider = provider) }

        // THEN
        icons shouldBe mapOf(
            GitRemoteProvider.BITBUCKET to DiffyPluginIcons.remoteBitbucket,
            GitRemoteProvider.GITHUB to AllIconsKeys.Vcs.Vendors.Github,
            GitRemoteProvider.GITLAB to DiffyPluginIcons.remoteGitlab,
            GitRemoteProvider.OTHER to AllIconsKeys.General.Web
        )
    }

    @Test
    fun `worktreeFolderIcon - should pick the main or linked icon and a grey variant when missing`() {
        // THEN
        assertSoftly {
            worktreeFolderIcon(isMainWorktree = true, isMissing = false) shouldBe DiffyPluginIcons.worktreeMain
            worktreeFolderIcon(isMainWorktree = false, isMissing = false) shouldBe DiffyPluginIcons.worktreeLinked
            worktreeFolderIcon(isMainWorktree = true, isMissing = true) shouldBe DiffyPluginIcons.worktreeMainMissing
            worktreeFolderIcon(isMainWorktree = false, isMissing = true) shouldBe DiffyPluginIcons.worktreeLinkedMissing
        }
    }

    @Test
    fun `SidebarSection - should list PULL_REQUESTS first`() {
        // THEN
        SidebarSection.entries shouldContainExactly listOf(
            SidebarSection.PULL_REQUESTS,
            SidebarSection.LOCAL,
            SidebarSection.REMOTES,
            SidebarSection.TAGS,
            SidebarSection.STASHES,
            SidebarSection.REBASE_BACKUPS
        )
    }

    @Test
    fun `sidebarRowBackground - should keep the context menu highlight while the menu is open`() {
        // THEN
        assertSoftly {
            sidebarRowBackground(highlighted = false, contextMenuOpen = true) shouldBe SidebarRowBackground.CONTEXT_MENU
            sidebarRowBackground(highlighted = true, contextMenuOpen = true) shouldBe SidebarRowBackground.CONTEXT_MENU
        }
    }

    @Test
    fun `sidebarRowBackground - should use the regular highlight only without a context menu`() {
        // THEN
        assertSoftly {
            sidebarRowBackground(highlighted = true, contextMenuOpen = false) shouldBe SidebarRowBackground.SELECTED
            sidebarRowBackground(highlighted = false, contextMenuOpen = false) shouldBe SidebarRowBackground.DEFAULT
        }
    }

    @Test
    fun `pullRequestsSectionIcon - should use the plugin icon`() {
        // THEN
        pullRequestsSectionIcon() shouldBe DiffyPluginIcons.pr
    }

    @Test
    fun `sidebarPullRequestAnnotatedLabel - should color only the number prefix`() {
        // GIVEN
        val pullRequest = SidebarPullRequest(
            id = 839,
            title = "Add filter",
            updatedOn = Instant.parse("2026-01-02T00:00:00Z"),
            isDraft = false,
            webUrl = "https://example.test/pull-requests/839"
        )

        // WHEN
        val label = sidebarPullRequestAnnotatedLabel(pullRequest = pullRequest, numberColor = Color.Red)

        // THEN
        val span = label.spanStyles.single()
        assertSoftly {
            label.text shouldBe "#839 Add filter"
            span.start shouldBe 0
            span.end shouldBe 4
            span.item.color shouldBe Color.Red
        }
    }

    @Test
    fun `sidebar headers - should be title case`() {
        // GIVEN
        val properties = Properties()
        val stream = checkNotNull(DiffyPluginIcons::class.java.getResourceAsStream("/messages/DiffyBundle.properties"))
        stream.use { properties.load(it) }
        val headers = mapOf(
            "gitView.sidebar.pullRequests" to "Pull Requests",
            "gitView.sidebar.local" to "Local",
            "gitView.sidebar.remotes" to "Remotes",
            "gitView.sidebar.tags" to "Tags",
            "gitView.sidebar.stashes" to "Stashes"
        )

        // THEN
        assertSoftly {
            headers.forEach { (key, title) -> properties.getProperty(key) shouldBe title }
        }
    }

    @Test
    fun `worktree folder svg assets - should exist and declare a 16x16 viewBox`() {
        // GIVEN
        val iconNames = listOf("worktreeMain", "worktreeLinked", "worktreeMainMissing", "worktreeLinkedMissing")
        val resourcePaths = iconNames.flatMap { name ->
            listOf("/icons/expui/gitview/$name.svg", "/icons/expui/gitview/${name}_dark.svg")
        }

        // THEN
        assertSoftly {
            resourcePaths.forEach { path ->
                svgRoot(path = path).getAttribute("viewBox") shouldBe "0 0 16 16"
            }
        }
    }

    @Test
    fun `localBranchTint - should be trunk for main and master whether or not they are checked out`() {
        // GIVEN
        val refs = listOf(
            localRef(name = "main", isHead = true),
            localRef(name = "main", isHead = false),
            localRef(name = "master", isHead = true),
            localRef(name = "master", isHead = false)
        )

        // WHEN
        val tints = refs.map { ref -> localBranchTint(ref = ref) }

        // THEN
        assertSoftly {
            tints shouldBe List(4) { LocalBranchTint.TRUNK }
        }
    }

    @Test
    fun `localBranchTint - should be current for a checked out feature branch`() {
        // WHEN
        val tint = localBranchTint(ref = localRef(name = "feature/x", isHead = true))

        // THEN
        tint shouldBe LocalBranchTint.CURRENT
    }

    @Test
    fun `localBranchTint - should be default for a feature branch that is not checked out`() {
        // WHEN
        val tint = localBranchTint(ref = localRef(name = "feature/x", isHead = false))

        // THEN
        tint shouldBe LocalBranchTint.DEFAULT
    }

    @Test
    fun `localBranchTint - should not treat names that only contain main as trunk`() {
        // GIVEN
        val refs = listOf("feature/main", "main-old", "Main").map { name -> localRef(name = name, isHead = false) }

        // WHEN
        val tints = refs.map { ref -> localBranchTint(ref = ref) }

        // THEN
        tints shouldBe List(3) { LocalBranchTint.DEFAULT }
    }

    @Test
    fun `branch checkout bundle - should contain the locked and dirty confirmation texts`() {
        // GIVEN
        val properties = Properties()
        val stream = checkNotNull(DiffyPluginIcons::class.java.getResourceAsStream("/messages/DiffyBundle.properties"))
        stream.use { properties.load(it) }
        val keys = listOf(
            "gitView.branch.checkout.locked.title",
            "gitView.branch.checkout.locked.message",
            "gitView.branch.checkout.dirty.title",
            "gitView.branch.checkout.dirty.message",
            "gitView.branch.checkout.dirty.confirm",
            "gitView.branch.checkout.dirty.cancel",
            "gitView.branch.checkout.statusUnknown.title",
            "gitView.branch.checkout.statusUnknown.message",
            "gitView.branch.checkout.progress",
            "gitView.branch.checkout.done",
            "gitView.branch.checkout.cancelled"
        )

        // THEN
        assertSoftly {
            keys.forEach { key -> properties.getProperty(key, "").isNotBlank() shouldBe true }
        }
    }

    @Test
    fun `remote branch menu bundle - should contain the four action labels and deletion texts`() {
        // GIVEN
        val properties = Properties()
        val stream = checkNotNull(DiffyPluginIcons::class.java.getResourceAsStream("/messages/DiffyBundle.properties"))
        stream.use { properties.load(it) }
        val labels = mapOf(
            "gitView.sidebar.remoteBranch.checkout" to "Checkout",
            "gitView.sidebar.remoteBranch.copyName" to "Copy Branch Name",
            "gitView.sidebar.remoteBranch.delete" to "Delete",
            "main.pullRequests.create" to "Create Pull Request"
        )
        val deletionKeys = listOf(
            "gitView.remoteBranch.delete.dialog.title",
            "gitView.remoteBranch.delete.confirm",
            "gitView.remoteBranch.delete.progress",
            "gitView.remoteBranch.delete.done",
            "gitView.remoteBranch.delete.cancelled"
        )

        // THEN
        assertSoftly {
            labels.forEach { (key, label) -> properties.getProperty(key) shouldBe label }
            deletionKeys.forEach { key -> properties.getProperty(key, "").isNotBlank() shouldBe true }
        }
    }

    @Test
    fun `local branch menu bundle - should contain the action labels`() {
        // GIVEN
        val properties = Properties()
        val stream = checkNotNull(DiffyPluginIcons::class.java.getResourceAsStream("/messages/DiffyBundle.properties"))
        stream.use { properties.load(it) }
        val labels = mapOf(
            "gitView.sidebar.branch.checkout" to "Checkout",
            "gitView.sidebar.branch.copyName" to "Copy Branch Name"
        )

        // THEN
        assertSoftly {
            labels.forEach { (key, label) -> properties.getProperty(key) shouldBe label }
        }
    }

    private fun svgRoot(path: String): Element {
        val stream = checkNotNull(DiffyPluginIcons::class.java.getResourceAsStream(path)) {
            "Missing resource $path"
        }
        return DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(stream).documentElement
    }

    private fun localRef(name: String, isHead: Boolean): GitRefEntry {
        return GitRefEntry(
            kind = GitRefKind.LOCAL,
            fullName = "refs/heads/$name",
            shortName = name,
            remote = null,
            targetHash = "abc",
            isHead = isHead,
            upstream = null,
            ahead = 0,
            behind = 0,
            upstreamGone = false
        )
    }
}