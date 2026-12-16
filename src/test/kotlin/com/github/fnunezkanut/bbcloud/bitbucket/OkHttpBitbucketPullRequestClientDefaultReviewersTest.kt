package com.github.fnunezkanut.bbcloud.bitbucket

import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class OkHttpBitbucketPullRequestClientDefaultReviewersTest {
    @Test
    fun `listEffectiveDefaultReviewers - should parse the reviewers from a successful response`(): Unit =
        runBlocking {
            // GIVEN
            val requests = mutableListOf<Request>()
            val client = clientReturning(
                code = 200,
                body =
                    """
                    {
                      "values": [
                        {
                          "user": {
                            "uuid": "{a}",
                            "display_name": "Anna Lee",
                            "nickname": "alee",
                            "links": { "avatar": { "href": "https://avatar/a" } }
                          }
                        }
                      ]
                    }
                    """.trimIndent(),
                captured = requests
            )

            // WHEN
            val reviewers = client.listEffectiveDefaultReviewers(
                workspace = "my-workspace",
                repoSlug = "examplerepo",
                apiToken = "token"
            )

            // THEN
            reviewers shouldBe listOf(
                ReviewerCandidate(
                    uuid = "{a}",
                    displayName = "Anna Lee",
                    nickname = "alee",
                    avatarUrl = "https://avatar/a"
                )
            )
            requests.single().url.toString().contains("effective-default-reviewers") shouldBe true
        }

    @Test
    fun `listEffectiveDefaultReviewers - should return null when the request fails`(): Unit =
        runBlocking {
            // GIVEN
            val client = clientReturning(code = 500, body = "")

            // WHEN
            val reviewers = client.listEffectiveDefaultReviewers(
                workspace = "my-workspace",
                repoSlug = "examplerepo",
                apiToken = "token"
            )

            // THEN
            reviewers.shouldBeNull()
        }

    @Test
    fun `listEffectiveDefaultReviewers - should return null on a body that cannot be parsed`(): Unit =
        runBlocking {
            // GIVEN
            val client = clientReturning(code = 200, body = "not json")

            // WHEN
            val reviewers = client.listEffectiveDefaultReviewers(
                workspace = "my-workspace",
                repoSlug = "examplerepo",
                apiToken = "token"
            )

            // THEN
            reviewers.shouldBeNull()
        }

    private fun clientReturning(code: Int, body: String, captured: MutableList<Request> = mutableListOf()): BitbucketPullRequestClient {
        val interceptor = Interceptor { chain ->
            captured.add(chain.request())
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message("")
                .body(body.toResponseBody("application/json".toMediaType()))
                .build()
        }
        return OkHttpBitbucketPullRequestClient(OkHttpClient.Builder().addInterceptor(interceptor).build())
    }
}