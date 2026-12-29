package com.github.fnunezkanut.bbcloud.ui.components

import com.intellij.openapi.util.IconLoader
import org.jetbrains.jewel.ui.icon.IntelliJIconKey
import javax.swing.Icon

/**
 * The plugin's green and purple pull-request merge icon. [prIcon] is the shared 16×16 Swing icon for the `.pr` file type
 * and classic tool-window registration; [pr] is the Jewel [IntelliJIconKey] for Compose bars (`icons/prToolWindow.svg` on
 * the classic UI and `icons/expui/toolwindow/prToolWindow.svg` on the new UI).
 */
internal object DiffyPluginIcons {
    val prIcon: Icon
        get() = IconLoader.getIcon("/icons/prToolWindow.svg", DiffyPluginIcons::class.java)

    /** The PR Kanban glyph: green outer board columns and a purple middle column. */
    val prKanbanIcon: Icon
        get() = IconLoader.getIcon("/icons/prKanban.svg", DiffyPluginIcons::class.java)

    /** The Plan -> PR glyph: a green plan sheet whose line runs into a purple pull request. Used by the `.plan` tabs. */
    val planToPrIcon: Icon
        get() = IconLoader.getIcon("/icons/planToPr.svg", DiffyPluginIcons::class.java)

    /**
     * The Visual Git glyph: a commit graph with a green trunk (two commit rings joined by a straight line) and a purple
     * branch that curves from its own commit ring down to the lower trunk ring. It has no arrow. The rings have the same
     * radius as the plugin's merge icon, and the colors are the plugin's brand colors. It is drawn for this plugin and
     * is not copied from the Git logo or the JetBrains icons. `_dark` variants keep the same colors.
     */
    val gitViewIcon: Icon
        get() = IconLoader.getIcon("/icons/gitView.svg", DiffyPluginIcons::class.java)

    /**
     * The Jewel key of [gitViewIcon] for Compose. Both UI generations use the same glyph. The New UI toolbar resource
     * (`icons/expui/toolbar/gitView.svg`) has a 20x20 variant that is drawn on its own 20-unit grid and is selected by
     * the platform.
     */
    val gitView: IntelliJIconKey = IntelliJIconKey(
        oldUiPath = "icons/gitView.svg",
        newUiPath = "icons/expui/toolbar/gitView.svg",
        iconClass = DiffyPluginIcons::class.java
    )

    /**
     * The Commit button glyph of the git view toolbar: a plus inside a circle. It is drawn for this plugin and is not
     * copied from the JetBrains icons. `_dark` variants use lighter tints.
     */
    val gitViewCommit: IntelliJIconKey = IntelliJIconKey(
        oldUiPath = "icons/gitViewCommit.svg",
        newUiPath = "icons/expui/toolbar/gitViewCommit.svg",
        iconClass = DiffyPluginIcons::class.java
    )

    /**
     * The Squash button glyph: three commit circles on the left joined by lines into one larger circle on the right.
     * It is drawn for this plugin and is not copied from the JetBrains icons. `_dark` variants use lighter tints.
     */
    val gitViewSquash: IntelliJIconKey = IntelliJIconKey(
        oldUiPath = "icons/gitViewSquash.svg",
        newUiPath = "icons/expui/toolbar/gitViewSquash.svg",
        iconClass = DiffyPluginIcons::class.java
    )

    /**
     * The chain-link glyph shared by the comment composer's Markdown link button and Visual Git's local/upstream
     * name-mapping row. It reuses the vendored Markdown plugin SVG and its `_dark` variant.
     */
    val linkChain: IntelliJIconKey = IntelliJIconKey(
        oldUiPath = "icons/expui/commentToolbar/link.svg",
        newUiPath = "icons/expui/commentToolbar/link.svg",
        iconClass = DiffyPluginIcons::class.java
    )

    /** The Bitbucket glyph of the Remotes header in Visual Git: a bucket with a diamond. It is drawn for this plugin. */
    val remoteBitbucket: IntelliJIconKey = IntelliJIconKey(
        oldUiPath = "icons/expui/gitview/remoteBitbucket.svg",
        newUiPath = "icons/expui/gitview/remoteBitbucket.svg",
        iconClass = DiffyPluginIcons::class.java
    )

    /** The GitLab glyph of the Remotes header in Visual Git: a fox head. It is drawn for this plugin. */
    val remoteGitlab: IntelliJIconKey = IntelliJIconKey(
        oldUiPath = "icons/expui/gitview/remoteGitlab.svg",
        newUiPath = "icons/expui/gitview/remoteGitlab.svg",
        iconClass = DiffyPluginIcons::class.java
    )

    /**
     * The main checkout glyph of the Visual Git sidebar: a blue folder with a git tree. It is drawn for this plugin.
     * The `_dark` variant uses a lighter blue and a dark tree for contrast.
     */
    val worktreeMain: IntelliJIconKey = IntelliJIconKey(
        oldUiPath = "icons/expui/gitview/worktreeMain.svg",
        newUiPath = "icons/expui/gitview/worktreeMain.svg",
        iconClass = DiffyPluginIcons::class.java
    )

    /**
     * The linked or pull request worktree glyph of the Visual Git sidebar: an orange folder with a git tree. It is
     * drawn for this plugin. The `_dark` variant uses a lighter orange and a dark tree for contrast.
     */
    val worktreeLinked: IntelliJIconKey = IntelliJIconKey(
        oldUiPath = "icons/expui/gitview/worktreeLinked.svg",
        newUiPath = "icons/expui/gitview/worktreeLinked.svg",
        iconClass = DiffyPluginIcons::class.java
    )

    /**
     * The missing main checkout glyph of the Visual Git sidebar: a grey folder with a git tree. It is drawn for this
     * plugin. The `_dark` variant uses a light grey folder and a dark tree for contrast.
     */
    val worktreeMainMissing: IntelliJIconKey = IntelliJIconKey(
        oldUiPath = "icons/expui/gitview/worktreeMainMissing.svg",
        newUiPath = "icons/expui/gitview/worktreeMainMissing.svg",
        iconClass = DiffyPluginIcons::class.java
    )

    /**
     * The missing linked or pull request worktree glyph of the Visual Git sidebar: a grey folder with a git tree. It is
     * drawn for this plugin. The `_dark` variant uses a light grey folder and a dark tree for contrast.
     */
    val worktreeLinkedMissing: IntelliJIconKey = IntelliJIconKey(
        oldUiPath = "icons/expui/gitview/worktreeLinkedMissing.svg",
        newUiPath = "icons/expui/gitview/worktreeLinkedMissing.svg",
        iconClass = DiffyPluginIcons::class.java
    )

    val pr: IntelliJIconKey = IntelliJIconKey(
        oldUiPath = "icons/prToolWindow.svg",
        newUiPath = "icons/expui/toolwindow/prToolWindow.svg",
        iconClass = DiffyPluginIcons::class.java
    )

    /** The PR Kanban glyph for Compose buttons (the Pull Requests tab header button). */
    val prKanban: IntelliJIconKey = IntelliJIconKey(
        oldUiPath = "icons/prKanban.svg",
        newUiPath = "icons/prKanban.svg",
        iconClass = DiffyPluginIcons::class.java
    )

    /** The Plan -> PR glyph for Compose (the Pull Requests tab header button and the `.plan` tabs). */
    val planToPr: IntelliJIconKey = IntelliJIconKey(
        oldUiPath = "icons/planToPr.svg",
        newUiPath = "icons/planToPr.svg",
        iconClass = DiffyPluginIcons::class.java
    )

    /**
     * The kiro-cli glyph in the Plan step footer: the ghost of the official Kiro logo (https://kiro.dev/icon.svg)
     * without its purple square, in gray with the eyes cut out, so it labels kiro-cli next to gray text. Only the
     * color and the crop differ from the logo. The `_dark` variant uses a lighter gray.
     */
    val kiro: IntelliJIconKey = IntelliJIconKey(
        oldUiPath = "icons/kiro.svg",
        newUiPath = "icons/kiro.svg",
        iconClass = DiffyPluginIcons::class.java
    )

    /**
     * The memory reflection toggle in the Plan step footer while it is on: a brain drawn for this plugin in plugin
     * purple #8E44AD (`_dark`: #B57EDC).
     */
    val memoryReflectionOn: IntelliJIconKey = IntelliJIconKey(
        oldUiPath = "icons/memoryReflectionOn.svg",
        newUiPath = "icons/memoryReflectionOn.svg",
        iconClass = DiffyPluginIcons::class.java
    )

    /**
     * The memory reflection toggle in the Plan step footer while it is off: the same brain in gray, crossed by a
     * slash, so it does not look like the dimmed toggle shown while kiro-cli works.
     */
    val memoryReflectionOff: IntelliJIconKey = IntelliJIconKey(
        oldUiPath = "icons/memoryReflectionOff.svg",
        newUiPath = "icons/memoryReflectionOff.svg",
        iconClass = DiffyPluginIcons::class.java
    )

    /**
     * The AI action glyph: a plugin green four-point star with a plugin purple dot in its bottom-right corner. It
     * marks every action that hands work to an AI agent (Explain this PR, Review this PR, Send this comment to Air,
     * Rebase onto latest with AI and the Checks card's Rebase with AI). It is drawn for this plugin and is not
     * copied from any vendor logo. `_dark` variants use a lighter green #5FB870 and purple #B57EDC for contrast on
     * dark themes. `@20x20` and `@32x32` variants are drawn on their own grids for future toolbar and 32 px uses.
     */
    val aiSparkle: IntelliJIconKey = IntelliJIconKey(
        oldUiPath = "icons/aiSparkle.svg",
        newUiPath = "icons/aiSparkle.svg",
        iconClass = DiffyPluginIcons::class.java
    )

    /**
     * The "local branch is behind Bitbucket" glyph of the red bar: a local branch (grey) and a red arrow that points
     * down onto a bar. It is drawn for this plugin and is not copied from the JetBrains icons.
     */
    val localBehindRemote: IntelliJIconKey = IntelliJIconKey(
        oldUiPath = "icons/localBehindRemote.svg",
        newUiPath = "icons/localBehindRemote.svg",
        iconClass = DiffyPluginIcons::class.java
    )

    /**
     * The "pull request is behind its destination branch" glyph of the yellow bar: a branch (grey) that is missing two
     * commits (amber) of the destination branch. It is drawn for this plugin and is not copied from the JetBrains icons.
     */
    val behindDestination: IntelliJIconKey = IntelliJIconKey(
        oldUiPath = "icons/behindDestination.svg",
        newUiPath = "icons/behindDestination.svg",
        iconClass = DiffyPluginIcons::class.java
    )

    /**
     * The GitHub style change glyphs of the Visual Git file lists, drawn for this plugin (`_dark` variants use lighter
     * tints): green added, blue modified, orange deleted, purple renamed, red conflicted. This is the added glyph: a
     * rounded square with a plus.
     */
    val fileAdded: IntelliJIconKey = IntelliJIconKey(
        oldUiPath = "icons/expui/gitview/fileAdded.svg",
        newUiPath = "icons/expui/gitview/fileAdded.svg",
        iconClass = DiffyPluginIcons::class.java
    )

    /** The modified glyph of the Visual Git file lists: a rounded square with a dot. It is drawn for this plugin. */
    val fileModified: IntelliJIconKey = IntelliJIconKey(
        oldUiPath = "icons/expui/gitview/fileModified.svg",
        newUiPath = "icons/expui/gitview/fileModified.svg",
        iconClass = DiffyPluginIcons::class.java
    )

    /** The deleted glyph of the Visual Git file lists: a rounded square with a minus. It is drawn for this plugin. */
    val fileDeleted: IntelliJIconKey = IntelliJIconKey(
        oldUiPath = "icons/expui/gitview/fileDeleted.svg",
        newUiPath = "icons/expui/gitview/fileDeleted.svg",
        iconClass = DiffyPluginIcons::class.java
    )

    /** The renamed glyph of the Visual Git file lists: a rounded square with a right arrow. It is drawn for this plugin. */
    val fileRenamed: IntelliJIconKey = IntelliJIconKey(
        oldUiPath = "icons/expui/gitview/fileRenamed.svg",
        newUiPath = "icons/expui/gitview/fileRenamed.svg",
        iconClass = DiffyPluginIcons::class.java
    )

    /** The conflicted glyph of the Visual Git file lists: a red alert triangle. It is drawn for this plugin. */
    val fileConflicted: IntelliJIconKey = IntelliJIconKey(
        oldUiPath = "icons/expui/gitview/fileConflicted.svg",
        newUiPath = "icons/expui/gitview/fileConflicted.svg",
        iconClass = DiffyPluginIcons::class.java
    )
}