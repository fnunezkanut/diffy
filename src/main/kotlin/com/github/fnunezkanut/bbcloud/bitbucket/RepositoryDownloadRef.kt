package com.github.fnunezkanut.bbcloud.bitbucket

/**
 * Identifies one file in the Downloads of the repository [workspace]/[repoSlug]. [fileName] is the decoded file name, as
 * Bitbucket stores it.
 */
data class RepositoryDownloadRef(val workspace: String, val repoSlug: String, val fileName: String) {
    /**
     * The API address of the file, `https://api.bitbucket.org/2.0/repositories/{ws}/{repo}/downloads/{file}`. This is the
     * address Diffy fetches with the access token; Bitbucket answers it with a redirect to a signed storage URL.
     */
    fun apiUrl(): String {
        return BitbucketRepositoryUrls.repositoryDownloadApiUrl(ref = this)
    }
}