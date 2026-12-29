package com.github.fnunezkanut.bbcloud.workthread

import java.nio.file.Path

/**
 * What [SpecyPromptAttachmentPolicy.accept] decided: the files to add and how many candidates were skipped, either because
 * they are not regular files or because the prompt is full.
 */
data class SpecyAttachmentAddResult(val accepted: List<Path>, val skippedNotFiles: Int, val skippedOverLimit: Int) {
    val skipped: Int
        get() = skippedNotFiles + skippedOverLimit
}