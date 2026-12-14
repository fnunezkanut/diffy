package com.github.fnunezkanut.bbcloud.ui.gitview

import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class GitViewPendingFileDialogsTest {
    private val message: (key: String, arguments: Array<out Any>) -> String = { key, arguments ->
        (listOf(key) + arguments.map { it.toString() }).joinToString(separator = "|")
    }

    @Test
    fun `confirmationMessage - single discard should include the path`() {
        // GIVEN
        val path = "src/main/kotlin/App.kt"

        // WHEN
        val result = confirmationMessage(
            paths = listOf(path),
            extraCount = 0,
            oneMessageKey = DISCARD_ONE_KEY,
            manyMessageKey = DISCARD_MANY_KEY,
            extraMessageKey = DISCARD_SKIPPED_KEY,
            message = message
        )

        // THEN
        result shouldBe "$DISCARD_ONE_KEY|$path"
    }

    @Test
    fun `confirmationMessage - single remove should include the path`() {
        // GIVEN
        val path = "src/main/kotlin/NewFile.kt"

        // WHEN
        val result = confirmationMessage(
            paths = listOf(path),
            extraCount = 0,
            oneMessageKey = REMOVE_ONE_KEY,
            manyMessageKey = REMOVE_MANY_KEY,
            extraMessageKey = REMOVE_KEPT_KEY,
            message = message
        )

        // THEN
        result shouldBe "$REMOVE_ONE_KEY|$path"
    }

    @Test
    fun `confirmationMessage - many files should list at most ten paths and count the rest`() {
        // GIVEN
        val paths = (1..12).map { index ->
            "src/main/kotlin/File${index.toString().padStart(length = 2, padChar = '0')}.kt"
        }

        // WHEN
        val result = confirmationMessage(
            paths = paths,
            extraCount = 0,
            oneMessageKey = DISCARD_ONE_KEY,
            manyMessageKey = DISCARD_MANY_KEY,
            extraMessageKey = DISCARD_SKIPPED_KEY,
            message = message
        )

        // THEN
        val expectedPathList = paths.take(10).joinToString(separator = "\n") { path -> "- $path" } +
            "\n$MORE_MESSAGE_KEY|2"
        assertSoftly {
            result shouldBe "$DISCARD_MANY_KEY|12|$expectedPathList"
            expectedPathList.lines().count { line -> line.startsWith(prefix = "- ") } shouldBe 10
            result shouldNotContain "File11.kt"
            result shouldNotContain "File12.kt"
            result shouldContain "$MORE_MESSAGE_KEY|2"
        }
    }

    @Test
    fun `confirmationMessage - should append skipped or kept line only for a positive count`() {
        // GIVEN
        val paths = listOf("src/main/kotlin/App.kt", "src/main/kotlin/NewFile.kt")

        // WHEN
        val discardWithoutSkipped = confirmationMessage(
            paths = paths,
            extraCount = 0,
            oneMessageKey = DISCARD_ONE_KEY,
            manyMessageKey = DISCARD_MANY_KEY,
            extraMessageKey = DISCARD_SKIPPED_KEY,
            message = message
        )
        val discardWithSkipped = confirmationMessage(
            paths = paths,
            extraCount = 2,
            oneMessageKey = DISCARD_ONE_KEY,
            manyMessageKey = DISCARD_MANY_KEY,
            extraMessageKey = DISCARD_SKIPPED_KEY,
            message = message
        )
        val removeWithoutKept = confirmationMessage(
            paths = paths,
            extraCount = 0,
            oneMessageKey = REMOVE_ONE_KEY,
            manyMessageKey = REMOVE_MANY_KEY,
            extraMessageKey = REMOVE_KEPT_KEY,
            message = message
        )
        val removeWithKept = confirmationMessage(
            paths = paths,
            extraCount = 1,
            oneMessageKey = REMOVE_ONE_KEY,
            manyMessageKey = REMOVE_MANY_KEY,
            extraMessageKey = REMOVE_KEPT_KEY,
            message = message
        )

        // THEN
        assertSoftly {
            discardWithoutSkipped shouldNotContain DISCARD_SKIPPED_KEY
            discardWithSkipped shouldContain "\n$DISCARD_SKIPPED_KEY|2"
            removeWithoutKept shouldNotContain REMOVE_KEPT_KEY
            removeWithKept shouldContain "\n$REMOVE_KEPT_KEY|1"
        }
    }

    private companion object {
        const val DISCARD_ONE_KEY = "test.discard.one"
        const val DISCARD_MANY_KEY = "test.discard.many"
        const val DISCARD_SKIPPED_KEY = "test.discard.skipped"
        const val REMOVE_ONE_KEY = "test.remove.one"
        const val REMOVE_MANY_KEY = "test.remove.many"
        const val REMOVE_KEPT_KEY = "test.remove.kept"
        const val MORE_MESSAGE_KEY = "gitView.files.confirm.more"
    }
}