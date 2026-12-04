package com.github.fnunezkanut.bbcloud.ui.gitview

import io.kotest.assertions.assertSoftly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class DiffPaneMessageTest {
    private val text = "plain text\n".toByteArray()

    @Test
    fun `diffPaneMessageFor - should report a binary file type`() {
        // WHEN
        val message = diffPaneMessageFor(isBinaryFileType = true, isSubmodule = false, headBytes = text, workTreeSample = text, workTreeSize = 11)

        // THEN
        message shouldBe DiffPaneMessage.BINARY
    }

    @Test
    fun `diffPaneMessageFor - should report a NUL byte in the first 8000 bytes of a text-typed file`() {
        // GIVEN
        val withNul = ByteArray(100) { index -> if (index == 50) 0 else 'a'.code.toByte() }
        val lateNul = ByteArray(BINARY_SNIFF_BYTES + 10) { index -> if (index == BINARY_SNIFF_BYTES + 5) 0 else 'a'.code.toByte() }

        // THEN
        assertSoftly {
            diffPaneMessageFor(isBinaryFileType = false, isSubmodule = false, headBytes = withNul, workTreeSample = null, workTreeSize = 0) shouldBe
                DiffPaneMessage.BINARY
            diffPaneMessageFor(isBinaryFileType = false, isSubmodule = false, headBytes = null, workTreeSample = withNul, workTreeSize = 100) shouldBe
                DiffPaneMessage.BINARY
            diffPaneMessageFor(isBinaryFileType = false, isSubmodule = false, headBytes = lateNul, workTreeSample = null, workTreeSize = 0).shouldBeNull()
        }
    }

    @Test
    fun `diffPaneMessageFor - should apply the 5 MB limit to each side`() {
        // GIVEN
        val large = ByteArray((MAX_DIFF_BYTES + 1).toInt()) { 'a'.code.toByte() }

        // THEN
        assertSoftly {
            diffPaneMessageFor(isBinaryFileType = false, isSubmodule = false, headBytes = large, workTreeSample = text, workTreeSize = 11) shouldBe
                DiffPaneMessage.TOO_LARGE
            diffPaneMessageFor(
                isBinaryFileType = false,
                isSubmodule = false,
                headBytes = text,
                workTreeSample = text,
                workTreeSize = MAX_DIFF_BYTES + 1
            ) shouldBe
                DiffPaneMessage.TOO_LARGE
            diffPaneMessageFor(
                isBinaryFileType = false,
                isSubmodule = false,
                headBytes = text,
                workTreeSample = text,
                workTreeSize = MAX_DIFF_BYTES
            ).shouldBeNull()
        }
    }

    @Test
    fun `diffPaneMessageFor - should report a submodule and accept normal text`() {
        // THEN
        assertSoftly {
            diffPaneMessageFor(isBinaryFileType = false, isSubmodule = true, headBytes = null, workTreeSample = null, workTreeSize = 0) shouldBe
                DiffPaneMessage.SUBMODULE
            diffPaneMessageFor(isBinaryFileType = false, isSubmodule = false, headBytes = text, workTreeSample = text, workTreeSize = 11).shouldBeNull()
        }
    }
}