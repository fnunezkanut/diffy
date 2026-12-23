package com.github.fnunezkanut.bbcloud.bitbucket

/** Why a comment image was refused before anything was sent to Bitbucket. */
enum class CommentImageRejection {
    UnsupportedType,
    TooLarge,
    Unreadable,
    NoRepository,
    NoToken
}

/** The outcome of uploading a comment image to the repository Downloads. */
sealed class CommentImageUploadResult {
    /** The image is stored; the comment embeds it as `![altText](markdownUrl)`. */
    data class Uploaded(val markdownUrl: String, val altText: String) : CommentImageUploadResult()

    /** The image was refused locally; nothing was uploaded. */
    data class Rejected(val reason: CommentImageRejection) : CommentImageUploadResult()

    /** Bitbucket refused the upload, or the request failed. */
    data class Failed(val reason: DownloadFailureReason, val cause: Throwable? = null) : CommentImageUploadResult()
}