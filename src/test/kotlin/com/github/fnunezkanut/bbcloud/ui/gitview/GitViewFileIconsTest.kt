package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.ui.components.DiffyPluginIcons
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class GitViewFileIconsTest {
    @Test
    fun `fileKindIconKey - should return a distinct plugin icon for every kind`() {
        // WHEN
        val keys = PendingFileIconKind.entries.map { kind -> fileKindIconKey(kind = kind) }

        // THEN
        assertSoftly {
            keys.toSet().size shouldBe PendingFileIconKind.entries.size
            fileKindIconKey(kind = PendingFileIconKind.ADDED) shouldBe DiffyPluginIcons.fileAdded
            fileKindIconKey(kind = PendingFileIconKind.MODIFIED) shouldBe DiffyPluginIcons.fileModified
            fileKindIconKey(kind = PendingFileIconKind.DELETED) shouldBe DiffyPluginIcons.fileDeleted
            fileKindIconKey(kind = PendingFileIconKind.RENAMED) shouldBe DiffyPluginIcons.fileRenamed
            fileKindIconKey(kind = PendingFileIconKind.CONFLICTED) shouldBe DiffyPluginIcons.fileConflicted
        }
    }
}