@file:Suppress("ktlint:standard:function-naming")
@file:OptIn(org.jetbrains.jewel.foundation.ExperimentalJewelApi::class)

package com.github.fnunezkanut.bbcloud.ui.main

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import com.intellij.ide.BrowserUtil
import com.intellij.openapi.diagnostic.logger
import org.jetbrains.jewel.intui.markdown.bridge.ProvideMarkdownStyling
import org.jetbrains.jewel.intui.markdown.bridge.create
import org.jetbrains.jewel.intui.markdown.bridge.styling.create
import org.jetbrains.jewel.markdown.Markdown
import org.jetbrains.jewel.markdown.processing.MarkdownProcessor
import org.jetbrains.jewel.markdown.rendering.MarkdownBlockRenderer
import org.jetbrains.jewel.markdown.rendering.MarkdownStyling

/**
 * Renders Markdown written by an agent, such as kiro-cli's messages in the Plan step: the bridge's default styling with
 * no extensions and no Bitbucket handling. Text is selectable and links open in the browser.
 */
@Composable
internal fun PlainMarkdown(markdown: String, modifier: Modifier = Modifier) {
    val processor = remember { MarkdownProcessor() }
    val blockRenderer = remember { MarkdownBlockRenderer.create(styling = MarkdownStyling.create()) }
    ProvideMarkdownStyling(markdownBlockRenderer = blockRenderer) {
        Markdown(
            markdown = markdown,
            modifier = modifier.fillMaxWidth(),
            selectable = true,
            onUrlClick = { url: String ->
                LOG.info("User opened a link in a kiro-cli message")
                BrowserUtil.browse(url)
            },
            processor = processor,
            blockRenderer = blockRenderer
        )
    }
}

private object PlainMarkdownLogCategory

private val LOG = logger<PlainMarkdownLogCategory>()