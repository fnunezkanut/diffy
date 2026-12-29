package com.github.fnunezkanut.bbcloud.workthread

import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Path

@Tag("unit")
class SpecyPromptAttachmentPolicyTest {
    @Test
    fun `mimeTypeOf - should map image extensions case-insensitively`() {
        // GIVEN
        val names = listOf("a.PNG", "b.jpg", "c.JPeg", "d.gif", "e.webp", "f.txt", "noext")

        // WHEN
        val types = names.map { SpecyPromptAttachmentPolicy.mimeTypeOf(fileName = it) }

        // THEN
        types shouldBe listOf("image/png", "image/jpeg", "image/jpeg", "image/gif", "image/webp", null, null)
    }

    @Test
    fun `accept - should drop folders, missing files and duplicates`() {
        // GIVEN
        val current = listOf(Path.of("/tmp/a.png"))
        val candidates = listOf(Path.of("/tmp/a.png"), Path.of("/tmp/b.png"), Path.of("/tmp/b.png"), Path.of("/tmp/dir"))

        // WHEN
        val result = SpecyPromptAttachmentPolicy.accept(
            current = current,
            candidates = candidates,
            isRegularFile = { it.fileName.toString() != "dir" }
        )

        // THEN
        assertSoftly {
            result.accepted shouldBe listOf(Path.of("/tmp/b.png"))
            result.skippedNotFiles shouldBe 1
            result.skippedOverLimit shouldBe 0
        }
    }

    @Test
    fun `accept - should cap the total at the maximum`() {
        // GIVEN
        val current = (1..8).map { Path.of("/tmp/c$it.png") }
        val candidates = (1..5).map { Path.of("/tmp/n$it.png") }

        // WHEN
        val result = SpecyPromptAttachmentPolicy.accept(current = current, candidates = candidates, isRegularFile = { true })

        // THEN
        assertSoftly {
            result.accepted.size shouldBe 2
            result.skippedOverLimit shouldBe 3
            result.skipped shouldBe 3
        }
    }
}