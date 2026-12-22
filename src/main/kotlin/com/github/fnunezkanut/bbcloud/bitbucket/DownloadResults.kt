package com.github.fnunezkanut.bbcloud.bitbucket

/** Why a repository Downloads request failed. */
enum class DownloadFailureReason {
    Unauthorized,
    Forbidden,
    NotFound,
    TooLarge,
    RateLimited,
    Network,
    Other
}

/** The outcome of uploading one file to the repository Downloads. */
sealed class DownloadUploadResult {
    /** Bitbucket stored the file under [fileName]. */
    data class Uploaded(val fileName: String) : DownloadUploadResult()

    /** [message] is Bitbucket's structured error message, when it sent one. */
    data class Failed(val reason: DownloadFailureReason, val message: String? = null, val cause: Throwable? = null) : DownloadUploadResult()
}

/** The outcome of fetching one file from the repository Downloads. */
sealed class DownloadFetchResult {
    /** The file content. A plain class, so the bytes are never compared or printed. */
    class Loaded(val bytes: ByteArray, val contentType: String?) : DownloadFetchResult() {
        override fun toString(): String {
            return "Loaded(size=${bytes.size}, contentType=$contentType)"
        }
    }

    /** [message] is Bitbucket's structured error message, when it sent one. */
    data class Failed(val reason: DownloadFailureReason, val message: String? = null, val cause: Throwable? = null) : DownloadFetchResult()
}