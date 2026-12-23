package com.github.fnunezkanut.bbcloud.bitbucket

/**
 * Reads and writes files in a repository's Downloads. Bitbucket Cloud has no API for pull request comment attachments,
 * so comment images are stored there and linked from the comment Markdown. Implementations return results and never
 * throw.
 */
interface BitbucketDownloadsClient {
    /** Stores [bytes] as [fileName] in the Downloads of [workspace]/[repoSlug]; a file with the same name is replaced. */
    suspend fun uploadFile(workspace: String, repoSlug: String, apiToken: String, fileName: String, bytes: ByteArray, mediaType: String): DownloadUploadResult

    /** Fetches the file [ref] names, refusing anything larger than [maxBytes]. */
    suspend fun fetchFile(ref: RepositoryDownloadRef, apiToken: String, maxBytes: Long): DownloadFetchResult
}