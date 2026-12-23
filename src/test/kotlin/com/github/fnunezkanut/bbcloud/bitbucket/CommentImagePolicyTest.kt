package com.github.fnunezkanut.bbcloud.bitbucket

import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class CommentImagePolicyTest {
    private val uuid = "3f2c9a1e-7b4d-4c1a-9e2f-0a1b2c3d4e5f"

    @Test
    fun `downloadFileName - should name the file after the pull request`() {
        // WHEN
        val name = CommentImagePolicy.downloadFileName(pullRequestId = 303, extension = "png", uuid = uuid)

        // THEN
        name shouldBe "diffy-303-$uuid.png"
    }

    @Test
    fun `downloadFileName - should use new when the pull request does not exist yet`() {
        // WHEN
        val name = CommentImagePolicy.downloadFileName(pullRequestId = null, extension = "png", uuid = uuid)

        // THEN
        name shouldBe "diffy-new-$uuid.png"
    }

    @Test
    fun `downloadFileName - should lower-case the extension and keep jpeg as jpeg`() {
        // WHEN
        val upperPng = CommentImagePolicy.downloadFileName(pullRequestId = 1, extension = "PNG", uuid = uuid)
        val upperJpg = CommentImagePolicy.downloadFileName(pullRequestId = 1, extension = "JPG", uuid = uuid)
        val jpeg = CommentImagePolicy.downloadFileName(pullRequestId = 1, extension = "jpeg", uuid = uuid)

        // THEN
        assertSoftly {
            upperPng shouldBe "diffy-1-$uuid.png"
            upperJpg shouldBe "diffy-1-$uuid.jpg"
            jpeg shouldBe "diffy-1-$uuid.jpeg"
        }
    }

    @Test
    fun `downloadFileName - should not contain the original file name`() {
        // GIVEN
        val originalName = "Screenshot 2026-12-23 at 10.00.00.png"
        val extension = CommentImagePolicy.extensionOf(fileName = originalName)

        // WHEN
        val name = CommentImagePolicy.downloadFileName(pullRequestId = 1, extension = extension, uuid = uuid)

        // THEN
        assertSoftly {
            name shouldBe "diffy-1-$uuid.png"
            name shouldNotContain "Screenshot"
        }
    }

    @Test
    fun `extensionOf - should return the lower-case extension or an empty string`() {
        assertSoftly {
            CommentImagePolicy.extensionOf(fileName = "a.WebP") shouldBe "webp"
            CommentImagePolicy.extensionOf(fileName = "archive.tar.gz") shouldBe "gz"
            CommentImagePolicy.extensionOf(fileName = "README") shouldBe ""
        }
    }
}