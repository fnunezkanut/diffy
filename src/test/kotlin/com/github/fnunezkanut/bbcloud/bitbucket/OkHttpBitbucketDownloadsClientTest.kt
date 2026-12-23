package com.github.fnunezkanut.bbcloud.bitbucket

import com.github.fnunezkanut.bbcloud.auth.DiffyBearerRetryAuthenticator
import com.sun.net.httpserver.HttpServer
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.asResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.io.IOException
import java.net.InetSocketAddress
import java.util.Collections

@Tag("unit")
class OkHttpBitbucketDownloadsClientTest {
    private val ref = RepositoryDownloadRef(workspace = "ws", repoSlug = "my-repo", fileName = "diffy-7-abc.png")

    @Nested
    inner class UploadTests {
        @Test
        fun `uploadFile - should post a multipart files part with the bearer token`(): Unit =
            runBlocking {
                // GIVEN
                val requests = mutableListOf<Request>()
                val client = OkHttpBitbucketDownloadsClient(httpClient = respondingClient(requests = requests, code = 201))

                // WHEN
                val result = client.uploadFile(
                    workspace = "ws",
                    repoSlug = "my-repo",
                    apiToken = "secret",
                    fileName = "diffy-7-abc.png",
                    bytes = byteArrayOf(1, 2, 3),
                    mediaType = "image/png"
                )

                // THEN
                val request = requests.single()
                val body = request.body.shouldBeInstanceOf<MultipartBody>()
                val part = body.parts.single()
                assertSoftly {
                    result shouldBe DownloadUploadResult.Uploaded(fileName = "diffy-7-abc.png")
                    request.method shouldBe "POST"
                    request.url.toString() shouldBe "https://api.bitbucket.org/2.0/repositories/ws/my-repo/downloads"
                    request.header("Authorization") shouldBe "Bearer secret"
                    body.type.toString() shouldBe "multipart/form-data"
                    part.headers?.get("Content-Disposition") shouldBe "form-data; name=\"files\"; filename=\"diffy-7-abc.png\""
                    part.body.contentType().toString() shouldBe "image/png"
                    part.body.contentLength() shouldBe 3L
                }
            }

        @Test
        fun `uploadFile - should map unexpected statuses to failure reasons`(): Unit =
            runBlocking {
                // GIVEN
                val expected = mapOf(
                    401 to DownloadFailureReason.Unauthorized,
                    403 to DownloadFailureReason.Forbidden,
                    413 to DownloadFailureReason.TooLarge,
                    429 to DownloadFailureReason.RateLimited,
                    500 to DownloadFailureReason.Other
                )

                // WHEN
                val actual = expected.keys.associateWith { code ->
                    val client = OkHttpBitbucketDownloadsClient(httpClient = respondingClient(requests = mutableListOf(), code = code))
                    val result = client.uploadFile(
                        workspace = "ws",
                        repoSlug = "my-repo",
                        apiToken = "secret",
                        fileName = "diffy-7-abc.png",
                        bytes = byteArrayOf(1),
                        mediaType = "image/png"
                    )
                    (result as DownloadUploadResult.Failed).reason
                }

                // THEN
                actual shouldBe expected
            }

        @Test
        fun `uploadFile - should carry Bitbucket's error message`(): Unit =
            runBlocking {
                // GIVEN
                val body = """{"type":"error","error":{"message":"Access denied","detail":"repository:write required"}}"""
                val client = OkHttpBitbucketDownloadsClient(httpClient = respondingClient(requests = mutableListOf(), code = 403, body = body))

                // WHEN
                val result = client.uploadFile(
                    workspace = "ws",
                    repoSlug = "my-repo",
                    apiToken = "secret",
                    fileName = "diffy-7-abc.png",
                    bytes = byteArrayOf(1),
                    mediaType = "image/png"
                )

                // THEN
                result shouldBe DownloadUploadResult.Failed(
                    reason = DownloadFailureReason.Forbidden,
                    message = "Access denied (repository:write required)"
                )
            }

        @Test
        fun `uploadFile - should map an IOException to a network failure`(): Unit =
            runBlocking {
                // GIVEN
                val failure = IOException("offline")
                val client = OkHttpBitbucketDownloadsClient(httpClient = failingClient(failure = failure))

                // WHEN
                val result = client.uploadFile(
                    workspace = "ws",
                    repoSlug = "my-repo",
                    apiToken = "secret",
                    fileName = "diffy-7-abc.png",
                    bytes = byteArrayOf(1),
                    mediaType = "image/png"
                )

                // THEN
                result shouldBe DownloadUploadResult.Failed(reason = DownloadFailureReason.Network, cause = failure)
            }
    }

    @Nested
    inner class FetchTests {
        @Test
        fun `fetchFile - should get the API address with the bearer token and return the bytes`(): Unit =
            runBlocking {
                // GIVEN
                val requests = mutableListOf<Request>()
                val responseBody = byteArrayOf(9, 8, 7).toResponseBody("image/png".toMediaType())
                val client = OkHttpBitbucketDownloadsClient(httpClient = respondingClient(requests = requests, code = 200, responseBody = responseBody))

                // WHEN
                val result = client.fetchFile(ref = ref, apiToken = "secret", maxBytes = 10)

                // THEN
                val loaded = result.shouldBeInstanceOf<DownloadFetchResult.Loaded>()
                val request = requests.single()
                assertSoftly {
                    loaded.bytes.toList() shouldBe listOf<Byte>(9, 8, 7)
                    loaded.contentType shouldBe "image/png"
                    request.method shouldBe "GET"
                    request.url.toString() shouldBe "https://api.bitbucket.org/2.0/repositories/ws/my-repo/downloads/diffy-7-abc.png"
                    request.header("Authorization") shouldBe "Bearer secret"
                }
            }

        @Test
        fun `fetchFile - should map 404 to not found`(): Unit =
            runBlocking {
                // GIVEN
                val client = OkHttpBitbucketDownloadsClient(httpClient = respondingClient(requests = mutableListOf(), code = 404))

                // WHEN
                val result = client.fetchFile(ref = ref, apiToken = "secret", maxBytes = 10)

                // THEN
                result shouldBe DownloadFetchResult.Failed(reason = DownloadFailureReason.NotFound)
            }

        @Test
        fun `fetchFile - should refuse a declared length above the limit`(): Unit =
            runBlocking {
                // GIVEN
                val responseBody = ByteArray(11).toResponseBody("image/png".toMediaType())
                val client = OkHttpBitbucketDownloadsClient(httpClient = respondingClient(requests = mutableListOf(), code = 200, responseBody = responseBody))

                // WHEN
                val result = client.fetchFile(ref = ref, apiToken = "secret", maxBytes = 10)

                // THEN
                result shouldBe DownloadFetchResult.Failed(reason = DownloadFailureReason.TooLarge)
            }

        @Test
        fun `fetchFile - should refuse a streamed body above the limit`(): Unit =
            runBlocking {
                // GIVEN a body of unknown length
                val responseBody = Buffer().write(ByteArray(11)).asResponseBody(contentType = "image/png".toMediaType(), contentLength = -1L)
                val client = OkHttpBitbucketDownloadsClient(httpClient = respondingClient(requests = mutableListOf(), code = 200, responseBody = responseBody))

                // WHEN
                val result = client.fetchFile(ref = ref, apiToken = "secret", maxBytes = 10)

                // THEN
                result shouldBe DownloadFetchResult.Failed(reason = DownloadFailureReason.TooLarge)
            }

        @Test
        fun `fetchFile - should accept a streamed body at the limit`(): Unit =
            runBlocking {
                // GIVEN
                val responseBody = Buffer().write(ByteArray(10)).asResponseBody(contentType = "image/png".toMediaType(), contentLength = -1L)
                val client = OkHttpBitbucketDownloadsClient(httpClient = respondingClient(requests = mutableListOf(), code = 200, responseBody = responseBody))

                // WHEN
                val result = client.fetchFile(ref = ref, apiToken = "secret", maxBytes = 10)

                // THEN
                result.shouldBeInstanceOf<DownloadFetchResult.Loaded>().bytes.size shouldBe 10
            }
    }

    @Nested
    inner class RedirectTests {
        /**
         * Bitbucket answers a Downloads fetch with a 302 to a signed storage URL on another host. The two hosts here are
         * `127.0.0.1` and `localhost` on one local server; OkHttp treats them as different hosts, as it does
         * `api.bitbucket.org` and the storage host.
         */
        @Test
        fun `defaultHttpClient - should drop the Authorization header on a cross-host redirect`() {
            // GIVEN
            val authorizationByPath = Collections.synchronizedMap(mutableMapOf<String, String?>())
            val server = HttpServer.create(InetSocketAddress(0), 0)
            val port = server.address.port
            server.createContext("/start") { exchange ->
                authorizationByPath["/start"] = exchange.requestHeaders.getFirst("Authorization")
                exchange.responseHeaders.add("Location", "http://localhost:$port/file")
                exchange.sendResponseHeaders(302, -1)
                exchange.close()
            }
            server.createContext("/file") { exchange ->
                authorizationByPath["/file"] = exchange.requestHeaders.getFirst("Authorization")
                val bytes = byteArrayOf(1, 2, 3)
                exchange.sendResponseHeaders(200, bytes.size.toLong())
                exchange.responseBody.use { output -> output.write(bytes) }
            }
            server.start()
            try {
                val request = Request.Builder()
                    .url("http://127.0.0.1:$port/start")
                    .header("Authorization", "Bearer secret")
                    .build()

                // WHEN
                val code = OkHttpBitbucketDownloadsClient.defaultHttpClient.newCall(request).execute().use { response -> response.code }

                // THEN
                assertSoftly {
                    code shouldBe 200
                    authorizationByPath["/start"] shouldBe "Bearer secret"
                    authorizationByPath.containsKey("/file") shouldBe true
                    authorizationByPath["/file"] shouldBe null
                }
            } finally {
                server.stop(0)
            }
        }

        @Test
        fun `defaultHttpClient - should use the longer transfer timeouts`() {
            // WHEN
            val client = OkHttpBitbucketDownloadsClient.defaultHttpClient

            // THEN
            assertSoftly {
                client.readTimeoutMillis shouldBe 60_000
                client.writeTimeoutMillis shouldBe 60_000
                client.followRedirects shouldBe true
                client.authenticator.shouldBeInstanceOf<DiffyBearerRetryAuthenticator>()
            }
        }
    }

    private fun respondingClient(
        requests: MutableList<Request>,
        code: Int,
        body: String = "{}",
        responseBody: ResponseBody = body.toResponseBody("application/json".toMediaType())
    ): OkHttpClient {
        return OkHttpClient.Builder()
            .addInterceptor(
                Interceptor { chain ->
                    val request = chain.request()
                    requests += request
                    Response.Builder()
                        .request(request)
                        .protocol(Protocol.HTTP_1_1)
                        .code(code)
                        .message("status")
                        .body(responseBody)
                        .build()
                }
            )
            .build()
    }

    private fun failingClient(failure: IOException): OkHttpClient {
        return OkHttpClient.Builder()
            .addInterceptor(Interceptor { throw failure })
            .build()
    }
}