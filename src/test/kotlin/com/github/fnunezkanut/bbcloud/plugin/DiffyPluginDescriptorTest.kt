package com.github.fnunezkanut.bbcloud.plugin

import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.ui.components.DiffyPluginIcons
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.ints.shouldBeLessThan
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.w3c.dom.Element
import java.io.InputStream
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Guards the plugin descriptor against the duplicate service registration that made the IDE log
 * `Conflicting component name 'DiffySettings'` and fail to build the tool window at startup. Two
 * `<applicationService>` entries pointing at the same implementation register two light services with
 * the same `@State` name, which the platform rejects at runtime only, so it is checked here instead.
 */
@Tag("unit")
class DiffyPluginDescriptorTest {
    @Test
    fun `plugin xml - should declare each service implementation only once`() {
        // GIVEN
        val descriptor = pluginDescriptor()

        // WHEN
        val implementations = serviceRegistrations(descriptor).map { it.implementation }

        // THEN
        assertSoftly {
            val duplicates = implementations.groupingBy { it }.eachCount().filterValues { it > 1 }.keys
            duplicates shouldBe emptySet()
            implementations shouldContainExactlyInAnyOrder listOf(
                "com.github.fnunezkanut.bbcloud.settings.DiffySettings",
                "com.github.fnunezkanut.bbcloud.review.DiffyKnownUsersState",
                "com.github.fnunezkanut.bbcloud.cache.DiffyPullRequestCacheState",
                "com.github.fnunezkanut.bbcloud.cache.DiffyWorkspaceRepositoryCacheState",
                "com.github.fnunezkanut.bbcloud.workthread.DiffyWorkThreadRegistryState",
                "com.github.fnunezkanut.bbcloud.external.DiffyNotificationsState",
                "com.github.fnunezkanut.bbcloud.git.DiffyWorktreeService",
                "com.github.fnunezkanut.bbcloud.ui.pullrequest.decline.DiffyPullRequestDeclineCoordinator",
                "com.github.fnunezkanut.bbcloud.credentials.PasswordSafeDiffyCredentialStore",
                "com.github.fnunezkanut.bbcloud.auth.DiffyAuthService",
                "com.github.fnunezkanut.bbcloud.auth.DiffyOAuthLoginService",
                "com.github.fnunezkanut.bbcloud.external.DiffyBrowserSnapshotStore",
                "com.github.fnunezkanut.bbcloud.external.DiffyBrowserSnapshotCacheService",
                "com.github.fnunezkanut.bbcloud.git.DiffyMainBranchAutoUpdateService",
                "com.github.fnunezkanut.bbcloud.git.DiffyRebaseBackupPruneService",
                "com.github.fnunezkanut.bbcloud.review.DiffyPullRequestReviewState",
                "com.github.fnunezkanut.bbcloud.review.DiffyPullRequestViewedFiles",
                "com.github.fnunezkanut.bbcloud.review.DiffyPullRequestViewedThreads",
                "com.github.fnunezkanut.bbcloud.review.DiffyWorktreePullRequestContext",
                "com.github.fnunezkanut.bbcloud.review.WorktreeTodoBannerViewModel",
                "com.github.fnunezkanut.bbcloud.review.WorktreePullRequestPageReloader",
                "com.github.fnunezkanut.bbcloud.git.DiffyPrBranchSyncService",
                "com.github.fnunezkanut.bbcloud.ui.diff.DiffyPullRequestDiffCommentService",
                "com.github.fnunezkanut.bbcloud.ui.pullrequest.editor.DiffyPullRequestEditorOpener",
                "com.github.fnunezkanut.bbcloud.ui.pullrequest.create.DiffyNewPullRequestEditorOpener",
                "com.github.fnunezkanut.bbcloud.ui.pullrequest.board.DiffyPullRequestBoardEditorOpener",
                "com.github.fnunezkanut.bbcloud.ui.pullrequest.help.DiffyWorktreesHelpEditorOpener",
                "com.github.fnunezkanut.bbcloud.ui.pullrequest.help.DiffyNotificationsHelpEditorOpener",
                "com.github.fnunezkanut.bbcloud.ui.markdowndiff.DiffyMarkdownDiffEditorOpener",
                "com.github.fnunezkanut.bbcloud.ui.DiffyToolWindowPanel",
                "com.github.fnunezkanut.bbcloud.ui.gitview.GitViewRepositoryLocator",
                "com.github.fnunezkanut.bbcloud.ui.gitview.DiffyGitViewEditorOpener"
            )
        }
    }

    @Test
    fun `plugin xml - should declare an interface only when the registration names one`() {
        // GIVEN
        val descriptor = pluginDescriptor()

        // WHEN
        val registrations = serviceRegistrations(descriptor)

        // THEN
        assertSoftly {
            val interfaces = registrations.mapNotNull { it.serviceInterface }
            interfaces shouldContainExactlyInAnyOrder listOf(
                "com.github.fnunezkanut.bbcloud.credentials.DiffyCredentialStore",
                "com.github.fnunezkanut.bbcloud.auth.DiffyAccessTokenProvider"
            )
            registrations.filter { it.serviceInterface == null }.map { it.implementation } shouldContainExactly listOf(
                "com.github.fnunezkanut.bbcloud.review.DiffyPullRequestViewedThreads",
                "com.github.fnunezkanut.bbcloud.git.DiffyWorktreeService",
                "com.github.fnunezkanut.bbcloud.ui.pullrequest.decline.DiffyPullRequestDeclineCoordinator",
                "com.github.fnunezkanut.bbcloud.settings.DiffySettings",
                "com.github.fnunezkanut.bbcloud.review.DiffyKnownUsersState",
                "com.github.fnunezkanut.bbcloud.cache.DiffyPullRequestCacheState",
                "com.github.fnunezkanut.bbcloud.cache.DiffyWorkspaceRepositoryCacheState",
                "com.github.fnunezkanut.bbcloud.workthread.DiffyWorkThreadRegistryState",
                "com.github.fnunezkanut.bbcloud.external.DiffyNotificationsState",
                "com.github.fnunezkanut.bbcloud.auth.DiffyOAuthLoginService",
                "com.github.fnunezkanut.bbcloud.external.DiffyBrowserSnapshotStore",
                "com.github.fnunezkanut.bbcloud.external.DiffyBrowserSnapshotCacheService",
                "com.github.fnunezkanut.bbcloud.git.DiffyMainBranchAutoUpdateService",
                "com.github.fnunezkanut.bbcloud.git.DiffyRebaseBackupPruneService",
                "com.github.fnunezkanut.bbcloud.review.DiffyPullRequestReviewState",
                "com.github.fnunezkanut.bbcloud.review.DiffyPullRequestViewedFiles",
                "com.github.fnunezkanut.bbcloud.review.DiffyWorktreePullRequestContext",
                "com.github.fnunezkanut.bbcloud.review.WorktreeTodoBannerViewModel",
                "com.github.fnunezkanut.bbcloud.review.WorktreePullRequestPageReloader",
                "com.github.fnunezkanut.bbcloud.git.DiffyPrBranchSyncService",
                "com.github.fnunezkanut.bbcloud.ui.diff.DiffyPullRequestDiffCommentService",
                "com.github.fnunezkanut.bbcloud.ui.pullrequest.editor.DiffyPullRequestEditorOpener",
                "com.github.fnunezkanut.bbcloud.ui.pullrequest.create.DiffyNewPullRequestEditorOpener",
                "com.github.fnunezkanut.bbcloud.ui.pullrequest.board.DiffyPullRequestBoardEditorOpener",
                "com.github.fnunezkanut.bbcloud.ui.pullrequest.help.DiffyWorktreesHelpEditorOpener",
                "com.github.fnunezkanut.bbcloud.ui.pullrequest.help.DiffyNotificationsHelpEditorOpener",
                "com.github.fnunezkanut.bbcloud.ui.markdowndiff.DiffyMarkdownDiffEditorOpener",
                "com.github.fnunezkanut.bbcloud.ui.DiffyToolWindowPanel",
                "com.github.fnunezkanut.bbcloud.ui.gitview.GitViewRepositoryLocator",
                "com.github.fnunezkanut.bbcloud.ui.gitview.DiffyGitViewEditorOpener"
            )
        }
    }

    @Test
    fun `plugin xml - should register the Bitbucket branch review presenter`() {
        // GIVEN
        val descriptor = pluginDescriptor()

        // WHEN
        val extensionBlocks = descriptor.getElementsByTagName("extensions")
        val gitExtensions = (0 until extensionBlocks.length)
            .mapNotNull { index -> extensionBlocks.item(index) as? Element }
            .filter { element -> element.getAttribute("defaultExtensionNs") == "Git4Idea" }
        val presenters = gitExtensions.flatMap { element -> elements(element, "gitBranchReviewPresenter") }

        // THEN
        assertSoftly {
            gitExtensions.size shouldBe 1
            presenters.map { it.getAttribute("implementation") } shouldContainExactly listOf(
                "com.github.fnunezkanut.bbcloud.git.branchreview.DiffyBranchReviewPresenter"
            )
        }
    }

    private data class ServiceRegistration(val serviceInterface: String?, val implementation: String)

    /**
     * Bundled plugin dependencies ship their own `META-INF/plugin.xml`, and the plugin's own descriptor is
     * reachable both from the resources output directory and from the packaged jar, so every descriptor on the
     * classpath is scanned and the bbcloud one is selected by its `<id>` rather than by resource order.
     */
    private fun pluginDescriptor(): Element {
        val descriptors = javaClass.classLoader.getResources(DESCRIPTOR_RESOURCE).toList().filter { url ->
            url.openStream().use { stream -> readRoot(stream).pluginId() == PLUGIN_ID }
        }
        check(descriptors.isNotEmpty()) { "$DESCRIPTOR_RESOURCE with id '$PLUGIN_ID' is not on the test classpath" }
        val url = descriptors.first()
        return url.openStream().use { stream -> readRoot(stream) }
    }

    private fun readRoot(stream: InputStream): Element {
        return DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(stream).documentElement
    }

    private fun Element.pluginId(): String = getElementsByTagName("id").item(0).textContent.trim()

    @Test
    fun `plugin xml - should register the pull request editor infrastructure`() {
        // GIVEN
        val descriptor = pluginDescriptor()

        // WHEN
        val extensions = descriptor.getElementsByTagName("extensions").item(0) as Element
        val virtualFileSystems = elements(extensions, "virtualFileSystem")
        val fileEditorProviders = elements(extensions, "fileEditorProvider")
        val titleProviders = elements(extensions, "editorTabTitleProvider")

        // THEN
        assertSoftly {
            virtualFileSystems.map { it.getAttribute("key") } shouldContainExactly listOf("diffypr")
            virtualFileSystems.map { it.getAttribute("implementationClass") } shouldContainExactly listOf(
                "com.github.fnunezkanut.bbcloud.ui.pullrequest.editor.DiffyPullRequestVirtualFileSystem"
            )
            fileEditorProviders.map { it.getAttribute("implementationClass") } shouldContainExactly listOf(
                "com.github.fnunezkanut.bbcloud.ui.pullrequest.editor.DiffyPullRequestFileEditorProvider",
                "com.github.fnunezkanut.bbcloud.ui.pullrequest.create.DiffyNewPullRequestFileEditorProvider",
                "com.github.fnunezkanut.bbcloud.ui.pullrequest.board.DiffyPullRequestBoardFileEditorProvider",
                "com.github.fnunezkanut.bbcloud.ui.pullrequest.help.DiffyWorktreesHelpFileEditorProvider",
                "com.github.fnunezkanut.bbcloud.ui.pullrequest.help.DiffyNotificationsHelpFileEditorProvider",
                "com.github.fnunezkanut.bbcloud.ui.markdowndiff.DiffyMarkdownDiffFileEditorProvider",
                "com.github.fnunezkanut.bbcloud.ui.gitview.DiffyGitViewFileEditorProvider"
            )
            titleProviders.map { it.getAttribute("implementationClass") } shouldContainExactly listOf(
                "com.github.fnunezkanut.bbcloud.ui.pullrequest.editor.DiffyPullRequestEditorTabTitleProvider"
            )
        }
    }

    @Test
    fun `plugin xml - should register the Visual Git tool window`() {
        // GIVEN
        val descriptor = pluginDescriptor()

        // WHEN
        val extensions = descriptor.getElementsByTagName("extensions").item(0) as Element
        val toolWindow = elements(extensions, "toolWindow")
            .first { element -> element.getAttribute("id") == "Diffy - Visual Git" }

        // THEN
        assertSoftly {
            toolWindow.getAttribute("anchor") shouldBe "left"
            toolWindow.getAttribute("doNotActivateOnStart") shouldBe "true"
            toolWindow.getAttribute("icon") shouldBe "/icons/gitView.svg"
            toolWindow.getAttribute("factoryClass") shouldBe
                "com.github.fnunezkanut.bbcloud.ui.gitview.GitViewSidebarToolWindowFactory"
        }
    }

    @Test
    fun `plugin xml - should register the Branch Comparison tool window`() {
        // GIVEN
        val descriptor = pluginDescriptor()

        // WHEN
        val extensions = descriptor.getElementsByTagName("extensions").item(0) as Element
        val toolWindow = elements(extensions, "toolWindow")
            .first { element -> element.getAttribute("id") == "Diffy - Branch Comparison" }

        // THEN
        assertSoftly {
            toolWindow.getAttribute("anchor") shouldBe "left"
            toolWindow.getAttribute("doNotActivateOnStart") shouldBe "true"
            toolWindow.getAttribute("icon") shouldBe "/icons/prChangesToolWindow.svg"
            toolWindow.getAttribute("factoryClass") shouldBe
                "com.github.fnunezkanut.bbcloud.ui.gitview.GitViewBranchComparisonToolWindowFactory"
        }
    }

    @Test
    fun `plugin xml - should register the post startup activities`() {
        // GIVEN
        val descriptor = pluginDescriptor()

        // WHEN
        val extensions = descriptor.getElementsByTagName("extensions").item(0) as Element
        val activities = elements(extensions, "postStartupActivity")

        // THEN
        assertSoftly {
            activities.map { it.getAttribute("implementation") } shouldContainExactly listOf(
                "com.github.fnunezkanut.bbcloud.ui.pullrequest.editor.DiffyPullRequestEditorStartupActivity",
                "com.github.fnunezkanut.bbcloud.review.DiffyWorktreePullRequestContextStartupActivity",
                "com.github.fnunezkanut.bbcloud.external.DiffyBrowserSnapshotCacheStartupActivity",
                "com.github.fnunezkanut.bbcloud.git.DiffyMainBranchAutoUpdateStartupActivity",
                "com.github.fnunezkanut.bbcloud.git.DiffyRebaseBackupPruneStartupActivity",
                "com.github.fnunezkanut.bbcloud.ui.gitview.GitViewSidebarSwapStartupActivity",
                "com.github.fnunezkanut.bbcloud.ui.gitview.GitViewPendingOpenStartupActivity",
                "com.github.fnunezkanut.bbcloud.ui.specy.DiffySpecyStartupActivity",
                "com.github.fnunezkanut.bbcloud.ui.pullrequest.projectView.DiffyPullRequestProjectViewRefreshStartupActivity"
            )
        }
    }

    @Test
    fun `plugin xml - should register the REST open endpoint as an http request handler`() {
        // GIVEN
        val descriptor = pluginDescriptor()

        // WHEN
        val extensions = descriptor.getElementsByTagName("extensions").item(0) as Element
        val handlers = elements(extensions, "httpRequestHandler")

        // THEN
        handlers.map { it.getAttribute("implementation") } shouldContainExactly listOf(
            "com.github.fnunezkanut.bbcloud.external.DiffyOpenPullRequestRestService",
            "com.github.fnunezkanut.bbcloud.external.DiffyBrowserSnapshotRestService",
            "com.github.fnunezkanut.bbcloud.external.DiffyWorkspaceRestService",
            "com.github.fnunezkanut.bbcloud.external.DiffyOpenStatusRestService",
            "com.github.fnunezkanut.bbcloud.external.DiffyCloneRepositoryRestService"
        )
    }

    @Test
    fun `plugin xml - should register the separate local branch pre-push handler`() {
        // GIVEN
        val descriptor = pluginDescriptor()

        // WHEN
        val extensions = descriptor.getElementsByTagName("extensions").item(0) as Element
        val handlers = elements(extensions, "prePushHandler")

        // THEN
        handlers.map { it.getAttribute("implementation") } shouldContainExactly listOf(
            "com.github.fnunezkanut.bbcloud.git.DiffyAliasPrePushHandler"
        )
    }

    private fun elements(parent: Element, tagName: String): List<Element> {
        val children = parent.childNodes
        return (0 until children.length).mapNotNull { index ->
            children.item(index).takeIf { node -> node is Element && node.tagName == tagName } as? Element
        }
    }

    private fun serviceRegistrations(root: Element): List<ServiceRegistration> {
        val services = mutableListOf<ServiceRegistration>()
        val extensions = root.getElementsByTagName("extensions").item(0) as Element
        val children = extensions.childNodes
        for (index in 0 until children.length) {
            val node = children.item(index)
            if (node !is Element) {
                continue
            }
            if (node.tagName != "applicationService" && node.tagName != "projectService") {
                continue
            }
            services.add(
                ServiceRegistration(
                    serviceInterface = node.getAttribute("serviceInterface").takeIf { it.isNotBlank() },
                    implementation = node.getAttribute("serviceImplementation")
                )
            )
        }
        return services
    }

    @Test
    fun `plugin xml - should register Visual Git`() {
        // GIVEN
        val descriptor = pluginDescriptor()

        // WHEN
        val extensions = descriptor.getElementsByTagName("extensions").item(0) as Element
        val fileType = elements(extensions, "fileType").single { it.getAttribute("name") == "Diffy Visual Git" }
        val actions = descriptor.getElementsByTagName("actions").item(0) as Element
        val action = elements(actions, "action").single { it.getAttribute("id") == "Diffy.GitView.Open" }
        val groupElements = elements(action, "add-to-group")
        val groups = groupElements.map { it.getAttribute("group-id") }
        val menuGroup = groupElements.single { it.getAttribute("group-id") == "Git.MainMenu" }

        // THEN
        assertSoftly {
            action.getAttribute("class") shouldBe "com.github.fnunezkanut.bbcloud.ui.gitview.OpenGitViewAction"
            action.getAttribute("icon") shouldBe "/icons/gitView.svg"
            groups shouldContainExactly listOf("Git.MainMenu")
            menuGroup.getAttribute("anchor") shouldBe "last"
            fileType.getAttribute("implementationClass") shouldBe "com.github.fnunezkanut.bbcloud.ui.gitview.DiffyGitViewFileType"
            fileType.hasAttribute("extensions") shouldBe false
            elements(extensions, "fileEditorProvider").map { it.getAttribute("implementationClass") } shouldContain
                "com.github.fnunezkanut.bbcloud.ui.gitview.DiffyGitViewFileEditorProvider"
            elements(extensions, "treeStructureProvider").map { it.getAttribute("implementation") } shouldContain
                "com.github.fnunezkanut.bbcloud.ui.gitview.DiffyGitViewTreeStructureProvider"
            serviceRegistrations(descriptor).map { it.implementation } shouldContainAll listOf(
                "com.github.fnunezkanut.bbcloud.ui.gitview.GitViewRepositoryLocator",
                "com.github.fnunezkanut.bbcloud.ui.gitview.DiffyGitViewEditorOpener"
            )
        }
    }

    @Test
    fun `plugin xml - should register the PR overview action before the run widget`() {
        // GIVEN
        val descriptor = pluginDescriptor()

        // WHEN
        val actions = descriptor.getElementsByTagName("actions").item(0) as Element
        val action = elements(actions, "action").single { it.getAttribute("id") == "Diffy.PullRequest.OpenOverview" }
        val group = elements(action, "add-to-group").single()

        // THEN
        assertSoftly {
            action.getAttribute("class") shouldBe "com.github.fnunezkanut.bbcloud.ui.pullrequest.editor.OpenPullRequestOverviewAction"
            action.getAttribute("icon") shouldBe "/icons/prToolWindow.svg"
            group.getAttribute("group-id") shouldBe "MainToolbarRight"
            group.getAttribute("anchor") shouldBe "before"
            group.getAttribute("relative-to-action") shouldBe "NewUiRunWidget"
        }
    }

    @Test
    fun `plugin xml - should register Visual Git before PR Overview`() {
        // GIVEN
        val descriptor = pluginDescriptor()

        // WHEN
        val actions = descriptor.getElementsByTagName("actions").item(0) as Element
        val ids = elements(actions, "action").map { it.getAttribute("id") }

        // THEN
        ids.indexOf("Diffy.GitView.Open") shouldBeLessThan ids.indexOf("Diffy.PullRequest.OpenOverview")
    }

    @Test
    fun `air xml - should register no actions`() {
        // GIVEN
        val descriptor = javaClass.classLoader.getResourceAsStream(AIR_DESCRIPTOR_RESOURCE).use { stream ->
            readRoot(checkNotNull(stream) { "$AIR_DESCRIPTOR_RESOURCE is not on the test classpath" })
        }

        // WHEN
        val actionsElements = descriptor.getElementsByTagName("actions")
        val actionElements = descriptor.getElementsByTagName("action")

        // THEN
        assertSoftly {
            actionsElements.length shouldBe 0
            actionElements.length shouldBe 0
        }
    }

    @Test
    fun `mcp server xml - should register only the IDE MCP endpoint provider`() {
        // GIVEN
        val descriptor = javaClass.classLoader.getResourceAsStream(MCP_SERVER_DESCRIPTOR_RESOURCE).use { stream ->
            readRoot(checkNotNull(stream) { "$MCP_SERVER_DESCRIPTOR_RESOURCE is not on the test classpath" })
        }

        // WHEN
        val services = descriptor.getElementsByTagName("applicationService")
        val service = services.item(0) as Element
        val actionElements = descriptor.getElementsByTagName("action")

        // THEN
        assertSoftly {
            services.length shouldBe 1
            service.getAttribute("serviceInterface") shouldBe "com.github.fnunezkanut.bbcloud.kiro.IdeMcpServerEndpointProvider"
            service.getAttribute("serviceImplementation") shouldBe "com.github.fnunezkanut.bbcloud.kiro.mcpserver.McpServerPluginEndpointProvider"
            actionElements.length shouldBe 0
        }
    }

    @Test
    fun `plugin xml - should depend on the MCP Server plugin optionally`() {
        // GIVEN
        val descriptor = pluginDescriptor()

        // WHEN
        val dependency = elements(descriptor, "depends").single { depends -> depends.textContent.trim() == "com.intellij.mcpServer" }

        // THEN
        assertSoftly {
            dependency.getAttribute("optional") shouldBe "true"
            dependency.getAttribute("config-file") shouldBe MCP_SERVER_DESCRIPTOR_RESOURCE.removePrefix("META-INF/")
        }
    }

    @Test
    fun `plugin xml - should register PR Kanban after PR Overview in the main toolbar`() {
        // GIVEN
        val descriptor = pluginDescriptor()

        // WHEN
        val actions = descriptor.getElementsByTagName("actions").item(0) as Element
        val action = elements(actions, "action")
            .single { it.getAttribute("id") == "Diffy.PullRequestBoard.Open" }
        val group = elements(action, "add-to-group").single()
        val ids = elements(actions, "action").map { it.getAttribute("id") }

        // THEN the action is directly after PR Overview and uses the green/purple Kanban icon
        assertSoftly {
            action.getAttribute("class") shouldBe
                "com.github.fnunezkanut.bbcloud.ui.pullrequest.board.OpenPullRequestBoardAction"
            action.getAttribute("icon") shouldBe "/icons/prKanban.svg"
            group.getAttribute("group-id") shouldBe "MainToolbarRight"
            group.getAttribute("anchor") shouldBe "after"
            group.getAttribute("relative-to-action") shouldBe "Diffy.PullRequest.OpenOverview"
            ids.indexOf("Diffy.PullRequest.OpenOverview") shouldBeLessThan
                ids.indexOf("Diffy.PullRequestBoard.Open")
        }
    }

    @Test
    fun `plugin xml - should register the PR Kanban editor`() {
        // GIVEN
        val descriptor = pluginDescriptor()

        // WHEN
        val extensions = descriptor.getElementsByTagName("extensions").item(0) as Element
        val services = serviceRegistrations(descriptor).map { it.implementation }
        val providers = elements(extensions, "fileEditorProvider")
            .map { it.getAttribute("implementationClass") }
        val fileType = elements(extensions, "fileType")
            .single { it.getAttribute("name") == "Bitbucket Cloud PR Kanban" }

        // THEN opener, provider and file type are all registered
        assertSoftly {
            services shouldContain
                "com.github.fnunezkanut.bbcloud.ui.pullrequest.board.DiffyPullRequestBoardEditorOpener"
            providers shouldContain
                "com.github.fnunezkanut.bbcloud.ui.pullrequest.board.DiffyPullRequestBoardFileEditorProvider"
            fileType.getAttribute("implementationClass") shouldBe
                "com.github.fnunezkanut.bbcloud.ui.pullrequest.board.DiffyPullRequestBoardFileType"
            fileType.getAttribute("fieldName") shouldBe "INSTANCE"
        }
    }

    @Test
    fun `plugin xml - should register the Specy tool window and no Plan to PR toolbar action`() {
        // GIVEN
        val descriptor = pluginDescriptor()

        // WHEN
        val extensions = descriptor.getElementsByTagName("extensions").item(0) as Element
        val services = serviceRegistrations(descriptor).map { it.implementation }
        val toolWindow = elements(extensions, "toolWindow")
            .single { element -> element.getAttribute("id") == "Specy" }
        val fileTypes = elements(extensions, "fileType").map { it.getAttribute("name") }
        val actions = descriptor.getElementsByTagName("actions").item(0) as Element
        val actionIds = elements(actions, "action").map { it.getAttribute("id") }

        // THEN Specy sits on the right with the Plan -> PR icon, and the old toolbar button and plan tab are gone
        assertSoftly {
            services shouldContain "com.github.fnunezkanut.bbcloud.workthread.DiffyWorkThreadRegistryState"
            toolWindow.getAttribute("anchor") shouldBe "right"
            toolWindow.getAttribute("doNotActivateOnStart") shouldBe "true"
            toolWindow.getAttribute("icon") shouldBe "/icons/planToPr.svg"
            toolWindow.getAttribute("factoryClass") shouldBe "com.github.fnunezkanut.bbcloud.ui.specy.SpecyToolWindowFactory"
            actionIds shouldNotContain "Diffy.WorkThread.New"
            fileTypes shouldNotContain "Diffy Work Thread Plan"
        }
    }

    @Test
    fun `resources - should ship the Plan to PR glyph with both plugin colors`() {
        // GIVEN both icon sizes
        val paths = listOf(
            "/icons/planToPr.svg",
            "/icons/planToPr@20x20.svg"
        )

        // WHEN the resources are read
        val svgs = paths.map { path ->
            checkNotNull(DiffyPluginIcons::class.java.getResourceAsStream(path)) {
                "$path is not on the test classpath"
            }.use { stream -> stream.readBytes().decodeToString() }
        }

        // THEN each glyph uses the green and purple plugin colors
        svgs.forEach { svg ->
            assertSoftly {
                svg.contains("#59A869") shouldBe true
                svg.contains("#8E44AD") shouldBe true
            }
        }
    }

    @Test
    fun `bundle - should label the Visual Git PR Overview and PR Kanban actions`() {
        // GIVEN
        val keys = listOf(
            "action.Diffy.GitView.Open.text",
            "action.Diffy.PullRequest.OpenOverview.text",
            "action.Diffy.PullRequestBoard.Open.text"
        )

        // WHEN
        val texts = keys.map { key -> DiffyBundle.message(key) }

        // THEN
        texts shouldBe listOf("Visual Git", "PR Overview", "PR Kanban")
    }

    @Test
    fun `resources - should ship the PR Kanban glyph with both plugin colors`() {
        // GIVEN both icon sizes
        val paths = listOf(
            "/icons/prKanban.svg",
            "/icons/prKanban@20x20.svg"
        )

        // WHEN the resources are read
        val svgs = paths.map { path ->
            checkNotNull(DiffyPluginIcons::class.java.getResourceAsStream(path)) {
                "$path is not on the test classpath"
            }.use { stream -> stream.readBytes().decodeToString() }
        }

        // THEN each glyph uses the green and purple plugin colors
        svgs.forEach { svg ->
            assertSoftly {
                svg.contains("#59A869") shouldBe true
                svg.contains("#8E44AD") shouldBe true
            }
        }
    }

    @Test
    fun `bundle - should title the git view tab visual git`() {
        // WHEN
        val title = DiffyBundle.message("gitView.tab.title")

        // THEN
        title shouldBe "visual.git"
    }

    companion object {
        private const val DESCRIPTOR_RESOURCE = "META-INF/plugin.xml"
        private const val AIR_DESCRIPTOR_RESOURCE = "META-INF/diffy-air.xml"
        private const val MCP_SERVER_DESCRIPTOR_RESOURCE = "META-INF/diffy-mcpServer.xml"
        private const val PLUGIN_ID = "com.github.fnunezkanut.bbcloud"
    }
}