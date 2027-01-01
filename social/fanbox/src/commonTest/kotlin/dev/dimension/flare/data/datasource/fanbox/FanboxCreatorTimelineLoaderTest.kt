package dev.dimension.flare.data.datasource.fanbox

import dev.dimension.flare.common.JSON
import dev.dimension.flare.data.datasource.microblog.paging.PagingRequest
import dev.dimension.flare.data.network.fanbox.FanboxService
import dev.dimension.flare.data.network.nullableFallbackJson
import dev.dimension.flare.data.platform.FanboxCredential
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.model.UiTimelineV2
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class FanboxCreatorTimelineLoaderTest {
    @Test
    fun creatorTimelineCachesPaginationAcrossAppends() =
        runTest {
            var paginateCalls = 0
            val listCreatorRequests = mutableListOf<String>()

            val engine =
                MockEngine { request ->
                    when (request.url.encodedPath) {
                        "/post.paginateCreator" -> {
                            paginateCalls += 1
                            respond(
                                content =
                                    """
                                    {
                                      "body": {
                                        "pageUrls": [
                                          "https://api.fanbox.cc/post.listCreator?creatorId=artist&maxPublishedDatetime=2026-02-01%2000%3A00%3A00&maxId=200&limit=10",
                                          "https://api.fanbox.cc/post.listCreator?creatorId=artist&maxPublishedDatetime=2026-01-01%2000%3A00%3A00&maxId=100&limit=10"
                                        ]
                                      }
                                    }
                                    """.trimIndent(),
                                status = HttpStatusCode.OK,
                                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                            )
                        }

                        "/post.listCreator" -> {
                            val maxId = request.url.parameters["maxId"]
                            listCreatorRequests += maxId.orEmpty()
                            val postId = if (maxId == "200") "p2" else "p1"
                            respond(
                                content =
                                    """
                                    {
                                      "body": {
                                        "posts": [
                                          {
                                            "id": "$postId",
                                            "creatorId": "artist",
                                            "title": "Post $postId",
                                            "publishedDatetime": "2026-01-01T00:00:00+00:00"
                                          }
                                        ]
                                      }
                                    }
                                    """.trimIndent(),
                                status = HttpStatusCode.OK,
                                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                            )
                        }

                        else -> {
                            error("Unexpected path: ${request.url}")
                        }
                    }
                }

            val service =
                FanboxService(
                    credentialFlow = flowOf(FanboxCredential(sessionId = "s", userId = "1")),
                    httpClientFactory = { config ->
                        HttpClient(engine) {
                            install(ContentNegotiation) {
                                nullableFallbackJson(JSON)
                            }
                            config()
                        }
                    },
                )
            val loader =
                FanboxCreatorTimelineLoader(
                    service = service,
                    accountKey = MicroBlogKey("1", "fanbox.cc"),
                    creatorKey = MicroBlogKey("artist", "fanbox.cc"),
                )

            val page1 = loader.load(pageSize = 10, request = PagingRequest.Refresh)
            assertEquals(1, paginateCalls)
            assertEquals("Post p2", (page1.data.single() as UiTimelineV2.Feed).title)
            val nextKey = assertNotNull(page1.nextKey)

            val page2 = loader.load(pageSize = 10, request = PagingRequest.Append(nextKey))
            assertEquals(1, paginateCalls)
            assertEquals("Post p1", (page2.data.single() as UiTimelineV2.Feed).title)
            assertNull(page2.nextKey)
            assertEquals(listOf("200", "100"), listCreatorRequests)
            service.close()
        }

    @Test
    fun coldAppendOnRecreatedLoaderPreservesOriginalBoundaryEvenAfterPostsShift() =
        runTest {
            var paginateCalls = 0
            val requestedMaxIds = mutableListOf<String>()
            val engine =
                MockEngine { request ->
                    when (request.url.encodedPath) {
                        "/post.paginateCreator" -> {
                            paginateCalls += 1
                            val pageUrls =
                                if (paginateCalls == 1) {
                                    """
                                    [
                                      "https://api.fanbox.cc/post.listCreator?creatorId=artist&maxId=200&limit=10",
                                      "https://api.fanbox.cc/post.listCreator?creatorId=artist&maxId=100&limit=10",
                                      "https://api.fanbox.cc/post.listCreator?creatorId=artist&maxId=50&limit=10"
                                    ]
                                    """.trimIndent()
                                } else {
                                    // Shifted / shrunk server pagination should not affect persisted cursors
                                    """["https://api.fanbox.cc/post.listCreator?creatorId=artist&maxId=250&limit=10"]"""
                                }
                            respond(
                                content = """{"body":{"pageUrls":$pageUrls}}""",
                                status = HttpStatusCode.OK,
                                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                            )
                        }

                        "/post.listCreator" -> {
                            val maxId = request.url.parameters["maxId"].orEmpty()
                            requestedMaxIds += maxId
                            respond(
                                content =
                                    """
                                    {
                                      "body": {
                                        "posts": [
                                          {
                                            "id": "p-$maxId",
                                            "creatorId": "artist",
                                            "title": "Post $maxId",
                                            "publishedDatetime": "2026-01-01T00:00:00+00:00"
                                          }
                                        ]
                                      }
                                    }
                                    """.trimIndent(),
                                status = HttpStatusCode.OK,
                                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                            )
                        }

                        else -> {
                            error("Unexpected path: ${request.url}")
                        }
                    }
                }

            val service =
                FanboxService(
                    credentialFlow = flowOf(FanboxCredential(sessionId = "s", userId = "1")),
                    httpClientFactory = { config ->
                        HttpClient(engine) {
                            install(ContentNegotiation) {
                                nullableFallbackJson(JSON)
                            }
                            config()
                        }
                    },
                )
            val initialLoader =
                FanboxCreatorTimelineLoader(
                    service = service,
                    accountKey = MicroBlogKey("1", "fanbox.cc"),
                    creatorKey = MicroBlogKey("artist", "fanbox.cc"),
                )

            val page1 = initialLoader.load(pageSize = 10, request = PagingRequest.Refresh)
            assertEquals("Post 200", (page1.data.single() as UiTimelineV2.Feed).title)
            val nextAfterPage1 = assertNotNull(page1.nextKey)

            // Recreate loader to simulate reopening the profile / cold restart after server boundaries shifted
            val recreatedLoader =
                FanboxCreatorTimelineLoader(
                    service = service,
                    accountKey = MicroBlogKey("1", "fanbox.cc"),
                    creatorKey = MicroBlogKey("artist", "fanbox.cc"),
                )
            val page2 = recreatedLoader.load(pageSize = 10, request = PagingRequest.Append(nextAfterPage1))
            assertEquals("Post 100", (page2.data.single() as UiTimelineV2.Feed).title)
            val nextAfterPage2 = assertNotNull(page2.nextKey)

            val page3 = recreatedLoader.load(pageSize = 10, request = PagingRequest.Append(nextAfterPage2))
            assertEquals("Post 50", (page3.data.single() as UiTimelineV2.Feed).title)
            assertNull(page3.nextKey)
            assertEquals(1, paginateCalls)
            assertEquals(listOf("200", "100", "50"), requestedMaxIds)
            service.close()
        }

    @Test
    fun legacyUrlCursorAppendContinuesPaginationIncludingShiftedBoundaries() =
        runTest {
            val legacyPage1Url =
                "https://api.fanbox.cc/post.listCreator?creatorId=artist&maxPublishedDatetime=2026-02-01%2000%3A00%3A00&maxId=200&limit=10"
            val shiftedNewPage1Url =
                "https://api.fanbox.cc/post.listCreator?creatorId=artist&maxPublishedDatetime=2026-03-01%2000%3A00%3A00&maxId=300&limit=10"
            val olderPage2Url =
                "https://api.fanbox.cc/post.listCreator?creatorId=artist&maxPublishedDatetime=2026-01-01%2000%3A00%3A00&maxId=100&limit=10"
            var paginateCalls = 0
            val engine =
                MockEngine { request ->
                    when (request.url.encodedPath) {
                        "/post.paginateCreator" -> {
                            paginateCalls += 1
                            respond(
                                content = """{"body":{"pageUrls":["$shiftedNewPage1Url","$olderPage2Url"]}}""",
                                status = HttpStatusCode.OK,
                                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                            )
                        }

                        "/post.listCreator" -> {
                            val postId = if (request.url.parameters["maxId"] == "200") "p2" else "p1"
                            respond(
                                content =
                                    """
                                    {
                                      "body": {
                                        "posts": [
                                          {
                                            "id": "$postId",
                                            "creatorId": "artist",
                                            "title": "Post $postId",
                                            "publishedDatetime": "2026-01-01T00:00:00+00:00"
                                          }
                                        ]
                                      }
                                    }
                                    """.trimIndent(),
                                status = HttpStatusCode.OK,
                                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                            )
                        }

                        else -> {
                            error("Unexpected path: ${request.url}")
                        }
                    }
                }

            val service =
                FanboxService(
                    credentialFlow = flowOf(FanboxCredential(sessionId = "s", userId = "1")),
                    httpClientFactory = { config ->
                        HttpClient(engine) {
                            install(ContentNegotiation) {
                                nullableFallbackJson(JSON)
                            }
                            config()
                        }
                    },
                )
            val loader =
                FanboxCreatorTimelineLoader(
                    service = service,
                    accountKey = MicroBlogKey("1", "fanbox.cc"),
                    creatorKey = MicroBlogKey("artist", "fanbox.cc"),
                )

            val page1 = loader.load(pageSize = 10, request = PagingRequest.Append(legacyPage1Url))
            assertEquals("Post p2", (page1.data.single() as UiTimelineV2.Feed).title)
            val nextKey = assertNotNull(page1.nextKey)

            val page2 = loader.load(pageSize = 10, request = PagingRequest.Append(nextKey))
            assertEquals("Post p1", (page2.data.single() as UiTimelineV2.Feed).title)
            assertNull(page2.nextKey)
            assertEquals(1, paginateCalls)
            service.close()
        }
}
