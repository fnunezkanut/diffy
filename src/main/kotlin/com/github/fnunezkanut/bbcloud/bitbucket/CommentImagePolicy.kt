package com.github.fnunezkanut.bbcloud.bitbucket

import java.util.UUID

/** The rules for comment images: the accepted types, the size limits and the Downloads file name. */
object CommentImagePolicy {
    /** The extensions the Upload image button accepts, lower case. */
    val SUPPORTED_EXTENSIONS: Set<String> = setOf("png", "jpg", "jpeg", "gif", "webp")

    /** The media type sent with each accepted extension. */
    val MEDIA_TYPES: Map<String, String> = mapOf(
        "png" to "image/png",
        "jpg" to "image/jpeg",
        "jpeg" to "image/jpeg",
        "gif" to "image/gif",
        "webp" to "image/webp"
    )

    const val MAX_UPLOAD_BYTES: Long = 10L * 1024 * 1024
    const val MAX_FETCH_BYTES: Long = 10L * 1024 * 1024

    /** The alt text of every inserted image. It is a fixed Markdown token, so the user's file name never reaches the comment. */
    const val COMMENT_IMAGE_ALT_TEXT: String = "image"

    /** Supplies the random part of the Downloads file name. */
    val DEFAULT_UUID_PROVIDER: () -> String = { UUID.randomUUID().toString() }

    /**
     * The Downloads file name of a comment image: `diffy-<pullRequestId>-<uuid>.<extension>`, or `diffy-new-<uuid>.<extension>`
     * when the pull request does not exist yet (the new pull request form).
     *
     * The extension is kept as given, lower-cased, so `.jpeg` stays `.jpeg` and `.JPG` becomes `.jpg`. The user's own file
     * name is not part of it. Bitbucket replaces a Downloads file that has the same name, so the random [uuid] keeps one
     * upload from overwriting another.
     */
    fun downloadFileName(pullRequestId: Long?, extension: String, uuid: String): String {
        val owner = pullRequestId?.toString() ?: NEW_PULL_REQUEST_OWNER
        return "diffy-$owner-$uuid.${extension.lowercase()}"
    }

    /** The lower-case extension of [fileName], or an empty string when it has none. */
    fun extensionOf(fileName: String): String {
        return fileName.substringAfterLast(delimiter = '.', missingDelimiterValue = "").lowercase()
    }

    private const val NEW_PULL_REQUEST_OWNER = "new"
}