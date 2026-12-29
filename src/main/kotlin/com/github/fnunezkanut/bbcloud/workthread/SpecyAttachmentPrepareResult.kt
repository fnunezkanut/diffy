package com.github.fnunezkanut.bbcloud.workthread

/**
 * What [SpecyPromptAttachmentStore.prepare] kept for sending and how many files it had to skip: [skippedMissing] no longer
 * exist, [skippedTooLarge] are bigger than the copy limit and [failed] could not be copied.
 */
data class SpecyAttachmentPrepareResult(val attachments: List<SpecyPromptAttachment>, val skippedMissing: Int, val skippedTooLarge: Int, val failed: Int) {
    val notSent: Int
        get() = skippedMissing + skippedTooLarge + failed
}