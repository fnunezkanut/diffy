@file:Suppress("ktlint:standard:function-naming")
@file:OptIn(org.jetbrains.jewel.foundation.ExperimentalJewelApi::class)

package com.github.fnunezkanut.bbcloud.ui.main

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.github.fnunezkanut.bbcloud.bitbucket.BitbucketRepositoryUrls
import com.intellij.ide.BrowserUtil
import com.intellij.openapi.diagnostic.logger
import org.jetbrains.jewel.markdown.InlineMarkdown
import org.jetbrains.jewel.markdown.extensions.ImageRenderResult
import org.jetbrains.jewel.markdown.extensions.ImageRendererExtension
import org.jetbrains.jewel.markdown.extensions.MarkdownRendererExtension
import org.jetbrains.jewel.ui.component.CircularProgressIndicator

/** The tallest an inline image is drawn, in dp; taller images are shrunk, keeping their aspect ratio. */
private const val MAX_INLINE_IMAGE_HEIGHT_DP = 400f

/** The size of the spinner shown while an image loads, in dp. */
private const val LOADING_PLACEHOLDER_SIZE_DP = 16f

/**
 * Renders repository Downloads images (`https://bitbucket.org/{ws}/{repo}/downloads/{file}`) inline in Jewel Markdown,
 * loading them through [loader] with the access token. Every other image source, and any Downloads image that fails to
 * load, is reported as failed, so Jewel renders it as a link.
 *
 * An image is drawn at its pixel size divided by the screen density, so a 2x screenshot appears at its real size, and is
 * shrunk to [MAX_INLINE_IMAGE_HEIGHT_DP]; Jewel shrinks content wider than the text further. Clicking it opens the
 * bitbucket.org address in the browser.
 */
internal class DiffyDownloadImageRendererExtension(private val loader: DiffyRepositoryImageLoader) : MarkdownRendererExtension {
    override val imageRendererExtension: ImageRendererExtension = DownloadImageRenderer(loader = loader)
}

private class DownloadImageRenderer(private val loader: DiffyRepositoryImageLoader) : ImageRendererExtension {
    @Composable
    override fun renderImage(image: InlineMarkdown.Image): ImageRenderResult {
        val source = image.source
        val ref = remember(source) { BitbucketRepositoryUrls.parseRepositoryDownloadUrl(url = source) }
        val state by produceState<RepositoryImageResult?>(initialValue = null, key1 = source) {
            value = if (ref == null) RepositoryImageResult.Failed(reason = null) else loader.load(ref = ref)
        }
        val density = LocalDensity.current
        return when (val current = state) {
            null -> {
                ImageRenderResult.Loading(content = remember(density) { loadingContent(density = density) })
            }
            is RepositoryImageResult.Failed -> {
                ImageRenderResult.Failed
            }
            is RepositoryImageResult.Loaded -> {
                val content = remember(current, density) {
                    imageContent(bitmap = current.bitmap, alt = image.alt, source = source, density = density)
                }
                ImageRenderResult.Success(content = content)
            }
        }
    }
}

private fun loadingContent(density: Density): InlineTextContent {
    val size = with(density) { LOADING_PLACEHOLDER_SIZE_DP.dp.toSp() }
    return InlineTextContent(
        placeholder = Placeholder(width = size, height = size, placeholderVerticalAlign = PlaceholderVerticalAlign.TextBottom)
    ) { _ ->
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
    }
}

private fun imageContent(bitmap: ImageBitmap, alt: String, source: String, density: Density): InlineTextContent {
    val size = inlineImageSizeDp(widthPx = bitmap.width, heightPx = bitmap.height, density = density.density)
    val placeholder = with(density) {
        Placeholder(
            width = size.first.dp.toSp(),
            height = size.second.dp.toSp(),
            placeholderVerticalAlign = PlaceholderVerticalAlign.TextBottom
        )
    }
    return InlineTextContent(placeholder = placeholder) { _ ->
        Image(
            bitmap = bitmap,
            contentDescription = alt,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxSize()
                .pointerHoverIcon(PointerIcon.Hand)
                .clickable {
                    LOG.info("User opened a comment image in browser")
                    BrowserUtil.browse(source)
                }
        )
    }
}

/**
 * The display size, in dp, of an image of [widthPx] by [heightPx] pixels on a screen of [density]: its pixel size divided
 * by the density, then shrunk to [MAX_INLINE_IMAGE_HEIGHT_DP] tall, keeping the aspect ratio.
 */
internal fun inlineImageSizeDp(widthPx: Int, heightPx: Int, density: Float): Pair<Float, Float> {
    val safeDensity = if (density > 0f) density else 1f
    val widthDp = widthPx / safeDensity
    val heightDp = heightPx / safeDensity
    if (heightDp <= MAX_INLINE_IMAGE_HEIGHT_DP) {
        return widthDp to heightDp
    }
    val scale = MAX_INLINE_IMAGE_HEIGHT_DP / heightDp
    return (widthDp * scale) to MAX_INLINE_IMAGE_HEIGHT_DP
}

private object DiffyDownloadImageRendererLogCategory

private val LOG = logger<DiffyDownloadImageRendererLogCategory>()