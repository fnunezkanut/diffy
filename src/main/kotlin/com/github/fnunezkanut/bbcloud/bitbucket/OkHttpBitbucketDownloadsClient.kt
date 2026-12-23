package com.github.fnunezkanut.bbcloud.bitbucket

import com.intellij.openapi.diagnostic.logger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.Buffer
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * The OkHttp implementation of [BitbucketDownloadsClient]. The default client is derived from the shared Bitbucket API
 * client, so it keeps the connection pool, the bearer retry authenticator and redirect following, with longer read and
 * write timeouts for image uploads and downloads.
 *
 * A Downloads fetch is answered with a 302 to a signed storage URL on another host. OkHttp drops the `Authorization`
 * header when it follows a redirect to a different host, so the access token never reaches the storage host;
 * `OkHttpBitbucketDownloadsClientTest` asserts this.
 */
class OkHttpBitbucketDownloadsClient(private val httpClient: OkHttpClient = defaultHttpClient) : BitbucketDownloadsClient {
    override suspend fun uploadFile(
        workspace: String,
        repoSlug: String,
        apiToken: String,
        fileName: String,
        bytes: ByteArray,
        mediaType: String
    ): DownloadUploadResult {
        val url = BitbucketRepositoryUrls.buildDownloadsUploadUrl(workspace = workspace, repoSlug = repoSlug)
        if (!BitbucketApiUrlPolicy.isTrustedApiUrl(url)) {
            LOG.warn("Refusing to send the access token to an untrusted URL (${BitbucketApiUrlPolicy.describeRejected(url)})")
            return DownloadUploadResult.Failed(reason = DownloadFailureReason.Other)
        }
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart(name = FILES_FORM_FIELD, filename = fileName, body = bytes.toRequestBody(mediaType.toMediaType()))
            .build()
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $apiToken")
            .post(body)
            .build()
        return withContext(Dispatchers.IO) {
            executeUpload(request = request, fileName = fileName, size = bytes.size)
        }
    }

    override suspend fun fetchFile(ref: RepositoryDownloadRef, apiToken: String, maxBytes: Long): DownloadFetchResult {
        val url = ref.apiUrl()
        if (!BitbucketApiUrlPolicy.isTrustedApiUrl(url)) {
            LOG.warn("Refusing to send the access token to an untrusted URL (${BitbucketApiUrlPolicy.describeRejected(url)})")
            return DownloadFetchResult.Failed(reason = DownloadFailureReason.Other)
        }
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $apiToken")
            .get()
            .build()
        return withContext(Dispatchers.IO) {
            executeFetch(request = request, maxBytes = maxBytes)
        }
    }

    private fun executeUpload(request: Request, fileName: String, size: Int): DownloadUploadResult {
        val description = "${request.method} ${request.url}"
        LOG.debug("$description (extension=${fileName.substringAfterLast('.', missingDelimiterValue = "")}, size=$size bytes)")
        val startNanos = System.nanoTime()
        return try {
            httpClient.newCall(request).execute().use { response ->
                LOG.debug("$description -> ${response.code} in ${elapsedMillis(startNanos = startNanos)} ms")
                if (response.isSuccessful) {
                    DownloadUploadResult.Uploaded(fileName = fileName)
                } else {
                    LOG.warn("Unexpected HTTP status ${response.code} for $description${BitbucketHttpErrors.describe(response)}")
                    DownloadUploadResult.Failed(reason = failureReasonFor(code = response.code), message = errorMessageOf(response = response))
                }
            }
        } catch (exception: IOException) {
            LOG.debug("$description failed after ${elapsedMillis(startNanos = startNanos)} ms", exception)
            DownloadUploadResult.Failed(reason = DownloadFailureReason.Network, cause = exception)
        } catch (exception: RuntimeException) {
            LOG.debug("$description failed after ${elapsedMillis(startNanos = startNanos)} ms", exception)
            DownloadUploadResult.Failed(reason = DownloadFailureReason.Other, cause = exception)
        }
    }

    private fun executeFetch(request: Request, maxBytes: Long): DownloadFetchResult {
        val description = "${request.method} ${request.url}"
        LOG.debug(description)
        val startNanos = System.nanoTime()
        return try {
            httpClient.newCall(request).execute().use { response ->
                LOG.debug("$description -> ${response.code} in ${elapsedMillis(startNanos = startNanos)} ms")
                if (response.isSuccessful) {
                    readLimited(response = response, maxBytes = maxBytes, description = description)
                } else {
                    LOG.warn("Unexpected HTTP status ${response.code} for $description${BitbucketHttpErrors.describe(response)}")
                    DownloadFetchResult.Failed(reason = failureReasonFor(code = response.code), message = errorMessageOf(response = response))
                }
            }
        } catch (exception: IOException) {
            LOG.debug("$description failed after ${elapsedMillis(startNanos = startNanos)} ms", exception)
            DownloadFetchResult.Failed(reason = DownloadFailureReason.Network, cause = exception)
        } catch (exception: RuntimeException) {
            LOG.debug("$description failed after ${elapsedMillis(startNanos = startNanos)} ms", exception)
            DownloadFetchResult.Failed(reason = DownloadFailureReason.Other, cause = exception)
        }
    }

    /**
     * Reads the body of a successful fetch, refusing it when the declared or the actual length is above [maxBytes]. At
     * most [maxBytes] + 1 bytes are buffered, so an oversized body is never read in full.
     */
    private fun readLimited(response: Response, maxBytes: Long, description: String): DownloadFetchResult {
        val body = response.body
        val declaredLength = body.contentLength()
        if (declaredLength > maxBytes) {
            LOG.debug("$description declared $declaredLength bytes, above the $maxBytes byte limit")
            return DownloadFetchResult.Failed(reason = DownloadFailureReason.TooLarge)
        }
        val source = body.source()
        val buffer = Buffer()
        while (buffer.size <= maxBytes) {
            val read = source.read(buffer, READ_CHUNK_BYTES)
            if (read == -1L) {
                break
            }
        }
        if (buffer.size > maxBytes) {
            LOG.debug("$description streamed more than the $maxBytes byte limit")
            return DownloadFetchResult.Failed(reason = DownloadFailureReason.TooLarge)
        }
        val contentType = body.contentType()?.toString()
        LOG.debug("$description read ${buffer.size} bytes (contentType=$contentType)")
        return DownloadFetchResult.Loaded(bytes = buffer.readByteArray(), contentType = contentType)
    }

    private fun failureReasonFor(code: Int): DownloadFailureReason {
        return when (code) {
            HTTP_UNAUTHORIZED -> DownloadFailureReason.Unauthorized
            HTTP_FORBIDDEN -> DownloadFailureReason.Forbidden
            HTTP_NOT_FOUND -> DownloadFailureReason.NotFound
            HTTP_PAYLOAD_TOO_LARGE -> DownloadFailureReason.TooLarge
            HTTP_TOO_MANY_REQUESTS -> DownloadFailureReason.RateLimited
            else -> DownloadFailureReason.Other
        }
    }

    private fun errorMessageOf(response: Response): String? {
        return runCatching {
            BitbucketPullRequestResponseParser.parseErrorMessage(response.peekBody(MAX_ERROR_BODY_BYTES).string())
        }.getOrNull()
    }

    companion object {
        private val LOG = logger<OkHttpBitbucketDownloadsClient>()

        /** The multipart form field Bitbucket reads the uploaded file from. */
        private const val FILES_FORM_FIELD = "files"

        /** The read and write timeout of image uploads and downloads, longer than the shared client's 30 seconds. */
        internal const val TRANSFER_TIMEOUT_SECONDS = 60L

        private const val READ_CHUNK_BYTES = 8_192L
        private const val MAX_ERROR_BODY_BYTES = 64L * 1024L

        private const val HTTP_UNAUTHORIZED = 401
        private const val HTTP_FORBIDDEN = 403
        private const val HTTP_NOT_FOUND = 404
        private const val HTTP_PAYLOAD_TOO_LARGE = 413
        private const val HTTP_TOO_MANY_REQUESTS = 429

        /** Shares the connection pool and authenticator of the API client; redirects are followed (the OkHttp default). */
        internal val defaultHttpClient: OkHttpClient by lazy {
            OkHttpBitbucketPullRequestClient.sharedHttpClient.newBuilder()
                .readTimeout(TRANSFER_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .writeTimeout(TRANSFER_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .followRedirects(true)
                .build()
        }

        private fun elapsedMillis(startNanos: Long): Long {
            return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos)
        }
    }
}