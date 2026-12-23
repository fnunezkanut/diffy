package com.github.fnunezkanut.bbcloud.ui.main

import androidx.compose.ui.graphics.ImageBitmap
import com.github.fnunezkanut.bbcloud.bitbucket.BitbucketDownloadsClient
import com.github.fnunezkanut.bbcloud.bitbucket.DownloadFailureReason
import com.github.fnunezkanut.bbcloud.bitbucket.DownloadFetchResult
import com.github.fnunezkanut.bbcloud.bitbucket.DownloadUploadResult
import com.github.fnunezkanut.bbcloud.bitbucket.RepositoryDownloadRef
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

@Tag("unit")
class DiffyRepositoryImageLoaderTest {
    private val ref = RepositoryDownloadRef(workspace = "ws", repoSlug = "my-repo", fileName = "a.png")
    private val otherRef = RepositoryDownloadRef(workspace = "ws", repoSlug = "my-repo", fileName = "b.png")

    @Test
    fun `load - should serve a cached image without fetching it again`(): Unit =
        runBlocking {
            // GIVEN
            val client = FakeDownloadsClient()
            val loader = loader(client = client, scope = this)

            // WHEN
            val first = loader.load(ref = ref)
            val second = loader.load(ref = ref)

            // THEN
            assertSoftly {
                first.shouldBeInstanceOf<RepositoryImageResult.Loaded>()
                second.shouldBeInstanceOf<RepositoryImageResult.Loaded>()
                client.fetchCount shouldBe 1
                client.tokens shouldBe listOf("token")
            }
        }

    @Test
    fun `load - should share one fetch between concurrent loads`(): Unit =
        runBlocking {
            // GIVEN a fetch that waits for the gate
            val gate = CompletableDeferred<Unit>()
            val client = FakeDownloadsClient(gate = gate)
            val loader = loader(client = client, scope = this)

            // WHEN
            val first = async { loader.load(ref = ref) }
            val second = async { loader.load(ref = ref) }
            repeat(times = 5) { yield() }
            gate.complete(Unit)

            // THEN
            assertSoftly {
                first.await().shouldBeInstanceOf<RepositoryImageResult.Loaded>()
                second.await().shouldBeInstanceOf<RepositoryImageResult.Loaded>()
                client.fetchCount shouldBe 1
            }
        }

    @Test
    fun `load - should not refetch a failure within 60 seconds and refetch it after`(): Unit =
        runBlocking {
            // GIVEN
            val timeSource = TestTimeSource()
            val client = FakeDownloadsClient(result = DownloadFetchResult.Failed(reason = DownloadFailureReason.NotFound))
            val loader = loader(client = client, scope = this, timeSource = timeSource)

            // WHEN
            val first = loader.load(ref = ref)
            timeSource += 59.seconds
            val second = loader.load(ref = ref)
            val countWithinWindow = client.fetchCount
            timeSource += 2.seconds
            val third = loader.load(ref = ref)

            // THEN
            assertSoftly {
                first shouldBe RepositoryImageResult.Failed(reason = DownloadFailureReason.NotFound)
                second shouldBe RepositoryImageResult.Failed(reason = DownloadFailureReason.NotFound)
                third shouldBe RepositoryImageResult.Failed(reason = DownloadFailureReason.NotFound)
                countWithinWindow shouldBe 1
                client.fetchCount shouldBe 2
            }
        }

    @Test
    fun `load - should fail without a request when there is no token, and not remember it`(): Unit =
        runBlocking {
            // GIVEN
            val client = FakeDownloadsClient()
            var token: String? = null
            val loader = DiffyRepositoryImageLoader(
                downloadsClient = client,
                tokenProvider = { token },
                decoder = { bitmap(width = 2, height = 2) },
                coroutineScope = this
            )

            // WHEN
            val signedOut = loader.load(ref = ref)
            val countSignedOut = client.fetchCount
            token = "token"
            val signedIn = loader.load(ref = ref)

            // THEN
            assertSoftly {
                signedOut shouldBe RepositoryImageResult.Failed(reason = DownloadFailureReason.Unauthorized)
                countSignedOut shouldBe 0
                signedIn.shouldBeInstanceOf<RepositoryImageResult.Loaded>()
                client.fetchCount shouldBe 1
            }
        }

    @Test
    fun `load - should fail when the bytes cannot be decoded`(): Unit =
        runBlocking {
            // GIVEN
            val loader = DiffyRepositoryImageLoader(
                downloadsClient = FakeDownloadsClient(),
                tokenProvider = { "token" },
                decoder = { throw IllegalArgumentException("not an image") },
                coroutineScope = this
            )

            // WHEN
            val result = loader.load(ref = ref)

            // THEN
            result shouldBe RepositoryImageResult.Failed(reason = null)
        }

    @Test
    fun `load - should not render an SVG response`(): Unit =
        runBlocking {
            // GIVEN
            val client = FakeDownloadsClient(result = DownloadFetchResult.Loaded(bytes = byteArrayOf(1), contentType = "image/svg+xml"))
            val loader = loader(client = client, scope = this)

            // WHEN
            val result = loader.load(ref = ref)

            // THEN
            result shouldBe RepositoryImageResult.Failed(reason = null)
        }

    @Test
    fun `load - should evict the least recently used image when the cache is full`(): Unit =
        runBlocking {
            // GIVEN room for one 10 x 10 image (400 bytes)
            val client = FakeDownloadsClient()
            val loader = DiffyRepositoryImageLoader(
                downloadsClient = client,
                tokenProvider = { "token" },
                decoder = { bitmap(width = 10, height = 10) },
                maxCacheBytes = 500,
                coroutineScope = this
            )

            // WHEN
            loader.load(ref = ref)
            loader.load(ref = otherRef)
            loader.load(ref = otherRef)
            loader.load(ref = ref)

            // THEN the first image was evicted by the second, so it was fetched twice
            client.fetchCount shouldBe 3
        }

    @Test
    fun `clear - should drop the cached images`(): Unit =
        runBlocking {
            // GIVEN
            val client = FakeDownloadsClient()
            val loader = loader(client = client, scope = this)
            loader.load(ref = ref)

            // WHEN
            loader.clear()
            loader.load(ref = ref)

            // THEN
            client.fetchCount shouldBe 2
        }

    private fun loader(client: BitbucketDownloadsClient, scope: CoroutineScope, timeSource: TestTimeSource = TestTimeSource()): DiffyRepositoryImageLoader {
        return DiffyRepositoryImageLoader(
            downloadsClient = client,
            tokenProvider = { "token" },
            decoder = { bitmap(width = 2, height = 2) },
            timeSource = timeSource,
            coroutineScope = scope
        )
    }

    private fun bitmap(width: Int, height: Int): ImageBitmap {
        val bitmap = mockk<ImageBitmap>()
        every { bitmap.width } returns width
        every { bitmap.height } returns height
        return bitmap
    }

    private class FakeDownloadsClient(
        private val result: DownloadFetchResult = DownloadFetchResult.Loaded(bytes = byteArrayOf(1), contentType = "image/png"),
        private val gate: CompletableDeferred<Unit>? = null
    ) : BitbucketDownloadsClient {
        var fetchCount = 0
        val tokens = mutableListOf<String>()

        override suspend fun uploadFile(
            workspace: String,
            repoSlug: String,
            apiToken: String,
            fileName: String,
            bytes: ByteArray,
            mediaType: String
        ): DownloadUploadResult {
            return DownloadUploadResult.Failed(reason = DownloadFailureReason.Other)
        }

        override suspend fun fetchFile(ref: RepositoryDownloadRef, apiToken: String, maxBytes: Long): DownloadFetchResult {
            fetchCount++
            tokens += apiToken
            gate?.await()
            return result
        }
    }
}