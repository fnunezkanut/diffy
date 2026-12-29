package com.github.fnunezkanut.bbcloud.workthread

import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.io.IOException
import java.nio.file.Path

@Tag("unit")
class SpecyPromptImagesTest {
    private fun image(name: String): SpecyPromptAttachment {
        return SpecyPromptAttachment(path = Path.of("/tmp/$name"), displayName = name, mimeType = "image/png")
    }

    private val megabyte = 1024L * 1024

    @Test
    fun `inline - should send images in order with base64 data and a file uri`() {
        // GIVEN
        val attachments = listOf(image("a.png"), SpecyPromptAttachment(path = Path.of("/tmp/n.txt"), displayName = "n.txt", mimeType = null))

        // WHEN
        val images = SpecyPromptImages.inline(attachments = attachments, enabled = true, size = { 3L }, read = { byteArrayOf(1, 2, 3) })

        // THEN
        assertSoftly {
            images.size shouldBe 1
            images.single().base64Data shouldBe "AQID"
            images.single().mimeType shouldBe "image/png"
            images.single().uri shouldBe "file:///tmp/a.png"
        }
    }

    @Test
    fun `inline - should send nothing when kiro-cli takes no images`() {
        // WHEN
        val images = SpecyPromptImages.inline(attachments = listOf(image("a.png")), enabled = false, size = { 1L }, read = { byteArrayOf(1) })

        // THEN
        images shouldBe emptyList()
    }

    @Test
    fun `inline - should skip an image over the single limit and those past the total limit`() {
        // GIVEN
        val attachments = listOf(image("big.png"), image("a.png"), image("b.png"), image("c.png"))
        val sizes = mapOf("big.png" to 11 * megabyte, "a.png" to 9 * megabyte, "b.png" to 9 * megabyte, "c.png" to 9 * megabyte)

        // WHEN
        val images = SpecyPromptImages.inline(
            attachments = attachments,
            enabled = true,
            size = { sizes.getValue(it.fileName.toString()) },
            read = { ByteArray(sizes.getValue(it.fileName.toString()).toInt()) }
        )

        // THEN
        images.map { it.uri } shouldBe listOf("file:///tmp/a.png", "file:///tmp/b.png")
    }

    @Test
    fun `inline - should skip an image that cannot be read`() {
        // WHEN
        val images = SpecyPromptImages.inline(
            attachments = listOf(image("a.png")),
            enabled = true,
            size = { 1L },
            read = { throw IOException("gone") }
        )

        // THEN
        images shouldBe emptyList()
    }
}