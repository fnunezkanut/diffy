package com.github.fnunezkanut.bbcloud.ui.main

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.github.fnunezkanut.bbcloud.auth.DiffyAccessTokenProvider
import com.github.fnunezkanut.bbcloud.bitbucket.BitbucketDownloadsClient
import com.github.fnunezkanut.bbcloud.bitbucket.CommentImagePolicy
import com.github.fnunezkanut.bbcloud.bitbucket.DownloadFailureReason
import com.github.fnunezkanut.bbcloud.bitbucket.DownloadFetchResult
import com.github.fnunezkanut.bbcloud.bitbucket.OkHttpBitbucketDownloadsClient
import com.github.fnunezkanut.bbcloud.bitbucket.RepositoryDownloadRef
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import org.jetbrains.skia.Image
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** The outcome of loading one repository Downloads image. */
sealed class RepositoryImageResult {
    /** The decoded image. A plain class, so the bitmap is never compared. */
    class Loaded(val bitmap: ImageBitmap) : RepositoryImageResult()

    /** [reason] is null when the bytes arrived but could not be decoded as an image. */
    data class Failed(val reason: DownloadFailureReason?) : RepositoryImageResult()
}

/**
 * Loads repository Downloads images for inline rendering in Markdown, through the Bitbucket API with the access token.
 *
 * Decoded images are kept in a least-recently-used cache bounded by their estimated decoded size ([maxCacheBytes],
 * `width * height * 4` bytes each). A failure is remembered for [failureRetryAfter], so a broken image is not fetched
 * again on every recomposition. Concurrent loads of the same image share one fetch, and at most
 * [MAX_CONCURRENT_FETCHES] fetches run at once.
 *
 * The cache lives for the IDE session. The Reset Plugin flow, which is the only way to sign out, clears it through
 * [clearIfAvailable]; no other sign-out or account-change hook exists.
 */
class DiffyRepositoryImageLoader(
    private val downloadsClient: BitbucketDownloadsClient,
    private val tokenProvider: suspend () -> String?,
    private val decoder: (ByteArray) -> ImageBitmap? = ::decodeImageBitmap,
    private val timeSource: TimeSource = TimeSource.Monotonic,
    private val maxCacheBytes: Long = DEFAULT_MAX_CACHE_BYTES,
    private val failureRetryAfter: Duration = DEFAULT_FAILURE_RETRY_AFTER,
    private val coroutineScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
) {
    private val mutex = Mutex()
    private val fetchPermits = Semaphore(MAX_CONCURRENT_FETCHES)

    /** Access-ordered, so iteration starts at the least recently used image. Guarded by [mutex]. */
    private val loaded = LinkedHashMap<String, CachedImage>(INITIAL_CAPACITY, LOAD_FACTOR, true)
    private var loadedBytes = 0L
    private val failures = HashMap<String, CachedFailure>()
    private val inFlight = HashMap<String, Deferred<RepositoryImageResult>>()
    private val loggedMissingToken = AtomicBoolean(false)

    /** Loads the image [ref] names, from the cache when it is there. Never throws. */
    suspend fun load(ref: RepositoryDownloadRef): RepositoryImageResult {
        val key = ref.apiUrl()
        val pending = mutex.withLock {
            val cached = cachedLocked(key = key)
            if (cached != null) {
                return cached
            }
            inFlight.getOrPut(key) { coroutineScope.async { fetchAndStore(ref = ref, key = key) } }
        }
        return pending.await()
    }

    /** Drops every cached image and remembered failure. */
    suspend fun clear() {
        mutex.withLock {
            val count = loaded.size
            loaded.clear()
            loadedBytes = 0L
            failures.clear()
            LOG.debug("Cleared $count cached repository images")
        }
    }

    private fun cachedLocked(key: String): RepositoryImageResult? {
        loaded[key]?.let { image -> return RepositoryImageResult.Loaded(bitmap = image.bitmap) }
        val failure = failures[key] ?: return null
        if (failure.mark.elapsedNow() >= failureRetryAfter) {
            failures.remove(key)
            return null
        }
        return RepositoryImageResult.Failed(reason = failure.reason)
    }

    private suspend fun fetchAndStore(ref: RepositoryDownloadRef, key: String): RepositoryImageResult {
        val apiToken = tokenProvider()
        if (apiToken == null) {
            if (loggedMissingToken.compareAndSet(false, true)) {
                LOG.debug("Repository images show as links: no Bitbucket credentials")
            }
            // A missing token is not remembered, so the image loads as soon as the user signs in.
            mutex.withLock { inFlight.remove(key) }
            return RepositoryImageResult.Failed(reason = DownloadFailureReason.Unauthorized)
        }
        val result = try {
            fetchAndDecode(ref = ref, apiToken = apiToken)
        } catch (exception: RuntimeException) {
            LOG.debug("Could not load a repository image", exception)
            RepositoryImageResult.Failed(reason = DownloadFailureReason.Other)
        }
        mutex.withLock {
            inFlight.remove(key)
            store(key = key, result = result)
        }
        return result
    }

    private suspend fun fetchAndDecode(ref: RepositoryDownloadRef, apiToken: String): RepositoryImageResult {
        val fetched = fetchPermits.withPermit {
            downloadsClient.fetchFile(ref = ref, apiToken = apiToken, maxBytes = CommentImagePolicy.MAX_FETCH_BYTES)
        }
        return when (fetched) {
            is DownloadFetchResult.Failed -> {
                RepositoryImageResult.Failed(reason = fetched.reason)
            }
            is DownloadFetchResult.Loaded -> {
                decode(fetched = fetched)
            }
        }
    }

    private fun decode(fetched: DownloadFetchResult.Loaded): RepositoryImageResult {
        // SVG can carry active content and is never rendered; such an image stays a link.
        if (fetched.contentType?.startsWith(SVG_MEDIA_TYPE_PREFIX, ignoreCase = true) == true) {
            LOG.debug("Not rendering a repository image with content type ${fetched.contentType}")
            return RepositoryImageResult.Failed(reason = null)
        }
        val bitmap = try {
            decoder(fetched.bytes)
        } catch (exception: RuntimeException) {
            LOG.debug("Could not decode a repository image of ${fetched.bytes.size} bytes", exception)
            null
        }
        if (bitmap == null) {
            return RepositoryImageResult.Failed(reason = null)
        }
        return RepositoryImageResult.Loaded(bitmap = bitmap)
    }

    private fun store(key: String, result: RepositoryImageResult) {
        when (result) {
            is RepositoryImageResult.Loaded -> {
                val size = estimatedBytes(bitmap = result.bitmap)
                loaded.remove(key)?.let { previous -> loadedBytes -= previous.sizeBytes }
                loaded[key] = CachedImage(bitmap = result.bitmap, sizeBytes = size)
                loadedBytes += size
                evictLocked()
            }
            is RepositoryImageResult.Failed -> {
                failures[key] = CachedFailure(reason = result.reason, mark = timeSource.markNow())
            }
        }
    }

    /** Drops the least recently used images until the cache fits; the newest image is kept even when it alone is larger. */
    private fun evictLocked() {
        val iterator = loaded.entries.iterator()
        while (loadedBytes > maxCacheBytes && loaded.size > 1 && iterator.hasNext()) {
            val eldest = iterator.next()
            loadedBytes -= eldest.value.sizeBytes
            iterator.remove()
        }
    }

    private fun estimatedBytes(bitmap: ImageBitmap): Long {
        return bitmap.width.toLong() * bitmap.height.toLong() * BYTES_PER_PIXEL
    }

    private class CachedImage(val bitmap: ImageBitmap, val sizeBytes: Long)

    private data class CachedFailure(val reason: DownloadFailureReason?, val mark: TimeMark)

    companion object {
        private val LOG = logger<DiffyRepositoryImageLoader>()

        /** About 50 MiB of decoded pixels. */
        const val DEFAULT_MAX_CACHE_BYTES: Long = 50L * 1024 * 1024

        val DEFAULT_FAILURE_RETRY_AFTER: Duration = 60.seconds

        const val MAX_CONCURRENT_FETCHES = 4

        private const val BYTES_PER_PIXEL = 4L
        private const val INITIAL_CAPACITY = 16
        private const val LOAD_FACTOR = 0.75f
        private const val SVG_MEDIA_TYPE_PREFIX = "image/svg"

        @Volatile
        private var shared: DiffyRepositoryImageLoader? = null

        /** The loader every Markdown view shares, created on first use. */
        fun instance(): DiffyRepositoryImageLoader {
            shared?.let { existing -> return existing }
            return synchronized(this) {
                shared ?: DiffyRepositoryImageLoader(
                    downloadsClient = OkHttpBitbucketDownloadsClient(),
                    tokenProvider = { ApplicationManager.getApplication().service<DiffyAccessTokenProvider>().bearerTokenOrNull() }
                ).also { created -> shared = created }
            }
        }

        /** Clears the shared loader when it was created; used by the Reset Plugin flow. Does nothing otherwise. */
        suspend fun clearIfAvailable() {
            shared?.clear()
        }

        /** Decodes PNG, JPEG, GIF (first frame) and WebP bytes through Skia, without downscaling. */
        fun decodeImageBitmap(bytes: ByteArray): ImageBitmap? {
            return Image.makeFromEncoded(bytes).toComposeImageBitmap()
        }
    }
}