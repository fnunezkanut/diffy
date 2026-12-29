package com.github.fnunezkanut.bbcloud.workthread

import java.nio.file.Path

/** Which files can be attached to a Specy prompt and how big they may be. */
object SpecyPromptAttachmentPolicy {
    const val MAX_ATTACHMENTS = 10

    /** The largest file copied into the attachments folder. */
    const val MAX_COPY_BYTES = 10L * 1024 * 1024
    const val MAX_INLINE_IMAGE_BYTES = 10L * 1024 * 1024
    const val MAX_INLINE_TOTAL_BYTES = 20L * 1024 * 1024

    val IMAGE_MEDIA_TYPES: Map<String, String> = mapOf(
        "png" to "image/png",
        "jpg" to "image/jpeg",
        "jpeg" to "image/jpeg",
        "gif" to "image/gif",
        "webp" to "image/webp"
    )

    /** The image media type for [fileName] by its extension, or null when it is not an image kiro-cli takes inline. */
    fun mimeTypeOf(fileName: String): String? {
        val extension = fileName.substringAfterLast(delimiter = ".", missingDelimiterValue = "").lowercase()
        return IMAGE_MEDIA_TYPES[extension]
    }

    /**
     * Picks the [candidates] that can be added to [current]: regular files only, no duplicates, at most
     * [MAX_ATTACHMENTS] in total.
     */
    fun accept(current: List<Path>, candidates: List<Path>, isRegularFile: (Path) -> Boolean): SpecyAttachmentAddResult {
        val known = current.map { it.toAbsolutePath().normalize() }.toMutableSet()
        val accepted = mutableListOf<Path>()
        var skippedNotFiles = 0
        var skippedOverLimit = 0
        for (candidate in candidates) {
            val path = candidate.toAbsolutePath().normalize()
            if (!isRegularFile(path)) {
                skippedNotFiles++
            } else if (path in known) {
                continue
            } else if (known.size >= MAX_ATTACHMENTS) {
                skippedOverLimit++
            } else {
                known.add(path)
                accepted.add(path)
            }
        }
        return SpecyAttachmentAddResult(
            accepted = accepted,
            skippedNotFiles = skippedNotFiles,
            skippedOverLimit = skippedOverLimit
        )
    }
}