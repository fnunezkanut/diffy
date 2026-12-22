@file:Suppress("ktlint:standard:function-naming")
@file:OptIn(org.jetbrains.jewel.foundation.ExperimentalJewelApi::class)

package com.github.fnunezkanut.bbcloud.ui.main

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.bitbucket.BitbucketRepositoryUrls
import com.github.fnunezkanut.bbcloud.bitbucket.CommentEmojiResolver
import com.github.fnunezkanut.bbcloud.bitbucket.MarkdownCodeRegions
import com.intellij.ide.BrowserUtil
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.util.text.StringUtil
import org.jetbrains.jewel.intui.markdown.bridge.ProvideMarkdownStyling
import org.jetbrains.jewel.intui.markdown.bridge.create
import org.jetbrains.jewel.intui.markdown.bridge.styling.create
import org.jetbrains.jewel.markdown.Markdown
import org.jetbrains.jewel.markdown.processing.MarkdownProcessor
import org.jetbrains.jewel.markdown.rendering.MarkdownBlockRenderer
import org.jetbrains.jewel.markdown.rendering.MarkdownStyling
import java.net.URI
import java.net.URISyntaxException

/**
 * Renders pull-request Markdown. Images stored in a repository's Downloads (`https://bitbucket.org/{ws}/{repo}/downloads/{file}`)
 * render inline: [DiffyDownloadImageRendererExtension] loads them through the Bitbucket API with the access token, and
 * one that fails to load shows as a link. Every other image reference shows as a clickable link, because Bitbucket serves
 * those images only to an authenticated browser session and exposes no plugin-usable download endpoint. Clicking a link
 * opens the image URL in the browser, where the user's session can resolve it. Raw HTML images remain sanitized as plain
 * text.
 *
 * Bitbucket smart links (`{: data-inline-card='' }` and other kramdown attribute lists after a link) render as plain
 * links, because Jewel has no attribute-list support and the plugin cannot fetch the card preview.
 *
 * The rendered text is selectable, so users can copy descriptions, comment bodies and composer previews. Link clicks
 * still open in the browser.
 */
@Composable
internal fun MarkdownDescription(markdown: String) {
    val content = remember(markdown) { normalizeDescription(markdown) }
    val processor = remember { MarkdownProcessor() }
    // Same styling and (no) extensions as the bridge's default renderer, plus the Downloads image renderer.
    val blockRenderer = remember {
        MarkdownBlockRenderer.create(
            styling = MarkdownStyling.create(),
            rendererExtensions = listOf(DiffyDownloadImageRendererExtension(loader = DiffyRepositoryImageLoader.instance()))
        )
    }
    ProvideMarkdownStyling(markdownBlockRenderer = blockRenderer) {
        Markdown(
            markdown = content,
            modifier = Modifier.fillMaxWidth(),
            selectable = true,
            onUrlClick = { url: String ->
                LOG.info("User opened a pull-request description link in browser")
                BrowserUtil.browse(url)
            },
            processor = processor,
            blockRenderer = blockRenderer
        )
    }
}

internal fun normalizeDescription(markdown: String): String {
    // Replace Bitbucket emoji markup (`:name:{: data-emoji-text='…' }`) with the emoji first, so the image attribute regex
    // below never sees an emoji fragment (the link attribute regex runs after this).
    val withEmoji = CommentEmojiResolver.resolveEmoji(body = markdown)
    // The image and HTML rewrites apply to prose only. Inline code spans and fenced blocks are copied through unchanged,
    // so code such as `branch/<CID>-v<N>` keeps its angle brackets instead of being stripped as HTML tags.
    val segments = MarkdownCodeRegions.splitCodeRegions(body = withEmoji).map { segment ->
        if (segment.isCode) segment else segment.copy(text = normalizeProse(text = segment.text))
    }
    val hasHtml = segments.any { segment -> !segment.isCode && HTML_TAG.containsMatchIn(segment.text) }
    if (!hasHtml) {
        return segments.joinToString(separator = "") { segment -> segment.text }
    }
    val stripped = segments.joinToString(separator = "") { segment ->
        if (segment.isCode) segment.text else StringUtil.stripHtml(segment.text, " ")
    }
    return stripped.trim()
}

private fun normalizeProse(text: String): String {
    // Strip the trailing `{: ... }` attribute fragment after links and images first, so smart links render as plain links
    // and the image -> link transform sees a clean `![alt](url)`.
    val withoutAttributes = text.replace(LINK_ATTRIBUTE_FRAGMENT) { it.groupValues[1] }
    // Convert Markdown images into Markdown links, except repository Downloads images, which the authenticated loader
    // renders inline. Other Bitbucket images are not fetchable by the plugin, so they never render inline.
    val withLinks = imagesToLinks(withoutAttributes)
    // HTML `<img>` tags are intentionally dropped (no reliable alt/label, and the Swing precedent
    // `ConversationThreadRules.removeImages` already removes them for the same authentication reason).
    return withLinks.replace(IMAGE_TAG, "")
}

/**
 * Rewrites every Markdown image `![alt](url)` into a Markdown link `[label](url)`, except a repository Downloads image
 * ([BitbucketRepositoryUrls.parseRepositoryDownloadUrl]), which is kept unchanged so it renders inline. The label is the
 * alt text when it is non-blank, otherwise the decoded file name taken from the URL, otherwise a localized generic label.
 * The URL is preserved exactly as received so the browser session can resolve the real image. Malformed URLs never
 * throw; they fall back to the generic label.
 */
internal fun imagesToLinks(markdown: String): String {
    val matches = MARKDOWN_IMAGE.findAll(markdown).toList()
    val inlineCount = matches.count { match -> isInlineImage(url = match.groupValues[2]) }
    LOG.debug("Converting pull-request description images to links with conversionCount=${matches.size - inlineCount}")
    LOG.debug("Keeping repository Downloads images inline with inlineCount=$inlineCount")
    return MARKDOWN_IMAGE.replace(markdown) { match ->
        val alt = match.groupValues[1]
        val url = match.groupValues[2]
        if (isInlineImage(url = url)) {
            match.value
        } else {
            val label = linkLabel(alt = alt, url = url)
            "[$label]($url)"
        }
    }
}

private fun isInlineImage(url: String): Boolean {
    return BitbucketRepositoryUrls.parseRepositoryDownloadUrl(url = url.trim()) != null
}

private fun linkLabel(alt: String, url: String): String {
    if (alt.isNotBlank()) {
        return alt
    }
    val fileName = decodedFileName(url = url)
    if (fileName != null && fileName.isNotBlank()) {
        return fileName
    }
    return DiffyBundle.message("main.branch.overview.description.imageLink")
}

/**
 * Extracts the decoded file name from a URL, returning null when none can be derived. Never throws on a malformed URL;
 * a parse failure yields null so the caller can fall back to the generic label.
 */
private fun decodedFileName(url: String): String? {
    return try {
        // URI#getPath() already percent-decodes the path, so no extra URLDecoder pass is needed (and double-decoding
        // could corrupt a file name that legitimately contains a percent sign).
        val path = URI(url).path
        if (path.isNullOrBlank()) {
            null
        } else {
            val lastSegment = path.substringAfterLast(delimiter = '/')
            if (lastSegment.isBlank()) {
                null
            } else {
                lastSegment
            }
        }
    } catch (failure: URISyntaxException) {
        LOG.debug("Could not derive a file name from a description image URL", failure)
        null
    } catch (failure: IllegalArgumentException) {
        LOG.debug("Could not derive a file name from a description image URL", failure)
        null
    }
}

private object MarkdownDescriptionLogCategory

private val LOG = logger<MarkdownDescriptionLogCategory>()
private val HTML_TAG = Regex("<[^>]+>")
private val IMAGE_TAG = Regex("(?is)<img\\b[^>]*>")
private val MARKDOWN_IMAGE = Regex("!\\[([^]]*)]\\(([^)]*)\\)")

// A Markdown link or image followed directly by a kramdown inline attribute list, for example
// `[url](url){: data-inline-card='' }` (a Bitbucket smart link) or `![](url){: data-layout='center' }`.
private val LINK_ATTRIBUTE_FRAGMENT = Regex("(!?\\[[^]]*]\\([^)]*\\))\\{:[^}]*}")