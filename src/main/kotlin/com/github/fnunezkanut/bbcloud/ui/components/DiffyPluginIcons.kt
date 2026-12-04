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

    /**
     * The Bitbucket Git View glyph of the main toolbar action and the `.bitbucket` tab: a purple diamond around a green
     * commit graph (a trunk with two commits and one branch). It is drawn for this plugin and is not copied from the Git
     * logo or the JetBrains icons. `_dark` variants use lighter tints.
     */
    val gitViewIcon: Icon
        get() = IconLoader.getIcon("/icons/gitView.svg", DiffyPluginIcons::class.java)

    /** The Jewel key of [gitViewIcon] for Compose (`icons/expui/toolbar/gitView.svg` on the new UI). */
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

    val pr: IntelliJIconKey = IntelliJIconKey(
        oldUiPath = "icons/prToolWindow.svg",
        newUiPath = "icons/expui/toolwindow/prToolWindow.svg",
        iconClass = DiffyPluginIcons::class.java
    )

    /** The Send to Air glyph. It is drawn for this plugin and is not copied from the JetBrains Air plugin. */
    val sendToAir: IntelliJIconKey = IntelliJIconKey(
        oldUiPath = "icons/sendToAir.svg",
        newUiPath = "icons/sendToAir.svg",
        iconClass = DiffyPluginIcons::class.java
    )

    /** The Review with AI glyph: a magnifying glass with a sparkle. It is drawn for this plugin and is not copied from JetBrains icons. */
    val reviewWithAi: IntelliJIconKey = IntelliJIconKey(
        oldUiPath = "icons/reviewWithAi.svg",
        newUiPath = "icons/reviewWithAi.svg",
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
}