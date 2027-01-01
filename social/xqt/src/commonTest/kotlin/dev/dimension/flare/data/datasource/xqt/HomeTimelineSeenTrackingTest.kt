package dev.dimension.flare.data.datasource.xqt

import de.jensklingenberg.ktorfit.converter.ResponseConverterFactory
import de.jensklingenberg.ktorfit.ktorfit
import dev.dimension.flare.data.datasource.microblog.paging.PagingRequest
import dev.dimension.flare.data.network.nullableFallbackJson
import dev.dimension.flare.data.network.xqt.XQT_JSON
import dev.dimension.flare.data.network.xqt.api.HomeTimelineApi
import dev.dimension.flare.data.network.xqt.api.PinnableTimelineApi
import dev.dimension.flare.data.network.xqt.api.createHomeTimelineApi
import dev.dimension.flare.data.network.xqt.api.createPinnableTimelineApi
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.model.mapper.XqtRenderTestModule
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.plugin.module.dsl.modules
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HomeTimelineSeenTrackingTest {
    private val accountKey = MicroBlogKey("1", "x.com")

    @BeforeTest
    fun setup() {
        startKoin {
            modules(XqtRenderTestModule::class)
        }
    }

    @AfterTest
    fun tearDown() {
        stopKoin()
    }

    @Test
    fun featuredTimelineUsesPostTracksSeenTweetsAndSendsPtrWithTopCursorAndFallback() =
        runTest {
            val captured = mutableListOf<JsonObject>()
            var step = 0
            withHomeApi(
                handler = { request ->
                    assertEquals(HttpMethod.Post, request.method)
                    assertEquals("HomeTimeline", request.url.segments.last())
                    val body = request.jsonBody()
                    captured += body
                    step++
                    when (step) {
                        1 -> {
                            HttpStatusCode.OK to
                                timelinePage(
                                    addEntries(
                                        topCursor("top-1"),
                                        tweetEntry(101, retweetedId = 100),
                                        bottomCursor("bottom-1"),
                                    ),
                                )
                        }

                        2 -> {
                            HttpStatusCode.TooManyRequests to "{}"
                        }

                        3 -> {
                            HttpStatusCode.OK to
                                timelinePage(
                                    addEntries(
                                        tweetEntry(201),
                                        bottomCursor("bottom-2"),
                                    ),
                                    replaceEntry("cursor-top", topCursor("top-2")),
                                )
                        }

                        4 -> {
                            HttpStatusCode.OK to
                                timelinePage(
                                    addEntries(
                                        topCursor("top-3"),
                                        tweetEntry(301),
                                        bottomCursor("bottom-3"),
                                    ),
                                )
                        }

                        5 -> {
                            // Simulate stale top cursor returning empty entries -> retry with cursor=null.
                            HttpStatusCode.OK to timelinePage(addEntries(topCursor("empty-top"), bottomCursor("empty-bottom")))
                        }

                        6 -> {
                            HttpStatusCode.OK to
                                timelinePage(
                                    addEntries(
                                        topCursor("top-4"),
                                        tweetEntry(401),
                                        bottomCursor("bottom-4"),
                                    ),
                                )
                        }

                        else -> {
                            error("Unexpected request step $step")
                        }
                    }
                },
            ) { api ->
                val loader = FeaturedTimelineRemoteMediator(api, accountKey)

                // 1. Initial launch refresh
                val first = loader.load(20, PagingRequest.Refresh)
                assertEquals(listOf("101"), first.data.map { it.statusKey.id })
                assertEquals("bottom-1", first.nextKey)
                val v1 = captured[0].getValue("variables").jsonObject
                assertEquals("launch", v1.getValue("requestContext").jsonPrimitive.content)
                assertNull(v1["cursor"])
                assertEquals(emptyList(), v1.getValue("seenTweetIds").jsonArray.map { it.jsonPrimitive.content })

                // Simulate user seeing the retweet (records both outer 101 and source 100).
                loader.onItemAccessed(first.data.single())

                // 2. Failed ptr refresh: must preserve pending seenTweetIds and topCursor.
                val failed = loader.load(20, PagingRequest.Refresh)
                assertTrue(failed.data.isEmpty())
                val v2 = captured[1].getValue("variables").jsonObject
                assertEquals("ptr", v2.getValue("requestContext").jsonPrimitive.content)
                assertEquals("top-1", v2.getValue("cursor").jsonPrimitive.content)
                assertEquals(listOf("101", "100"), v2.getValue("seenTweetIds").jsonArray.map { it.jsonPrimitive.content })

                // 3. Subsequent successful ptr refresh receives top-1 and still sends pending seenTweetIds.
                val second = loader.load(20, PagingRequest.Refresh)
                assertEquals(listOf("201"), second.data.map { it.statusKey.id })
                val v3 = captured[2].getValue("variables").jsonObject
                assertEquals("ptr", v3.getValue("requestContext").jsonPrimitive.content)
                assertEquals("top-1", v3.getValue("cursor").jsonPrimitive.content)
                assertEquals(listOf("101", "100"), v3.getValue("seenTweetIds").jsonArray.map { it.jsonPrimitive.content })

                // 4. Append sends bottom cursor, omits requestContext, includes seenTweetIds, and does NOT clobber top-2.
                loader.onItemAccessed(second.data.single())
                val appended = loader.load(20, PagingRequest.Append("bottom-2"))
                assertEquals(listOf("301"), appended.data.map { it.statusKey.id })
                val v4 = captured[3].getValue("variables").jsonObject
                assertFalse(v4.containsKey("requestContext"))
                assertEquals("bottom-2", v4.getValue("cursor").jsonPrimitive.content)
                assertEquals(listOf("201", "101", "100"), v4.getValue("seenTweetIds").jsonArray.map { it.jsonPrimitive.content })

                // 5-6. Refresh with top-2 returning empty retries once with cursor=null.
                val retried = loader.load(20, PagingRequest.Refresh)
                assertEquals(listOf("401"), retried.data.map { it.statusKey.id })
                val v5 = captured[4].getValue("variables").jsonObject
                val v6 = captured[5].getValue("variables").jsonObject
                assertEquals("top-2", v5.getValue("cursor").jsonPrimitive.content)
                assertEquals("ptr", v5.getValue("requestContext").jsonPrimitive.content)
                assertNull(v6["cursor"])
                assertEquals("ptr", v6.getValue("requestContext").jsonPrimitive.content)
            }
        }

    @Test
    fun popularTimelineUsesEnableRankingWithTopCursorWhileFollowingOmitsTopCursor() =
        runTest {
            val popularVariables = mutableListOf<JsonObject>()
            val followingVariables = mutableListOf<JsonObject>()
            withHomeApi(
                handler = { request ->
                    assertEquals(HttpMethod.Post, request.method)
                    assertEquals("HomeLatestTimeline", request.url.segments.last())
                    val variables = request.jsonBody().getValue("variables").jsonObject
                    val isPopular = variables["enableRanking"]?.jsonPrimitive?.boolean == true
                    if (isPopular) popularVariables += variables else followingVariables += variables
                    val count = if (isPopular) popularVariables.size else followingVariables.size
                    val body =
                        timelinePage(
                            addEntries(
                                topCursor(if (isPopular) "pop-top-$count" else "fol-top-$count"),
                                tweetEntry(if (isPopular) 500 + count else 600 + count),
                                bottomCursor("bottom-$count"),
                            ),
                        )
                    HttpStatusCode.OK to body
                },
            ) { api ->
                val tracker = XQTSeenTweetTracker(accountKey)
                val popular = HomeTimelineRemoteMediator(api, accountKey, enableRanking = true, seenTweetTracker = tracker)
                val following = HomeTimelineRemoteMediator(api, accountKey, enableRanking = false, seenTweetTracker = tracker)

                val pop1 = popular.load(20, PagingRequest.Refresh)
                popular.onItemAccessed(pop1.data.single())
                popular.load(20, PagingRequest.Refresh)

                assertEquals(2, popularVariables.size)
                assertTrue(popularVariables[0].getValue("enableRanking").jsonPrimitive.boolean)
                assertEquals("launch", popularVariables[0].getValue("requestContext").jsonPrimitive.content)
                assertNull(popularVariables[0]["cursor"])
                assertEquals("ptr", popularVariables[1].getValue("requestContext").jsonPrimitive.content)
                assertEquals("pop-top-1", popularVariables[1].getValue("cursor").jsonPrimitive.content)
                assertEquals(listOf("501"), popularVariables[1].getValue("seenTweetIds").jsonArray.map { it.jsonPrimitive.content })

                // Shared tracker carries over accessed items from Popular into Following as well.
                val fol1 = following.load(20, PagingRequest.Refresh)
                following.onItemAccessed(fol1.data.single())
                following.load(20, PagingRequest.Refresh)

                assertEquals(2, followingVariables.size)
                assertFalse(followingVariables[0].containsKey("enableRanking"))
                assertEquals("launch", followingVariables[0].getValue("requestContext").jsonPrimitive.content)
                assertNull(followingVariables[0]["cursor"])
                assertEquals("ptr", followingVariables[1].getValue("requestContext").jsonPrimitive.content)
                // Chronological Following must never send Top cursor on refresh.
                assertNull(followingVariables[1]["cursor"])
                assertEquals(
                    listOf("601", "501"),
                    followingVariables[1].getValue("seenTweetIds").jsonArray.map { it.jsonPrimitive.content },
                )
            }
        }

    @Test
    fun tagTimelineSendsSeenTweetIdsPtrRequestContextAndTopCursorWithRetry() =
        runTest {
            val captured = mutableListOf<JsonObject>()
            var callCount = 0
            withPinnableApi(
                handler = { request ->
                    assertEquals(HttpMethod.Post, request.method)
                    assertEquals("HomeTimeline", request.url.segments.last())
                    val variables = request.jsonBody().getValue("variables").jsonObject
                    captured += variables
                    callCount++
                    val body =
                        when (callCount) {
                            1 -> timelinePage(addEntries(topCursor("tag-top-1"), tweetEntry(701), bottomCursor("tag-bottom-1")))
                            2 -> timelinePage(addEntries(topCursor("tag-empty-top"), bottomCursor("tag-empty-bottom")))
                            3 -> timelinePage(addEntries(topCursor("tag-top-2"), tweetEntry(702), bottomCursor("tag-bottom-2")))
                            else -> error("Unexpected call $callCount")
                        }
                    HttpStatusCode.OK to body
                },
            ) { api ->
                val loader = TagTimelineRemoteMediator(tag = "1925949503837798401", service = api, accountKey = accountKey)
                val first = loader.load(20, PagingRequest.Refresh)
                assertEquals(listOf("701"), first.data.map { it.statusKey.id })

                loader.onItemAccessed(first.data.single())
                val second = loader.load(20, PagingRequest.Refresh)
                assertEquals(listOf("702"), second.data.map { it.statusKey.id })

                assertEquals("launch", captured[0].getValue("requestContext").jsonPrimitive.content)
                assertNull(captured[0]["cursor"])
                assertEquals("ptr", captured[1].getValue("requestContext").jsonPrimitive.content)
                assertEquals("tag-top-1", captured[1].getValue("cursor").jsonPrimitive.content)
                assertEquals(listOf("701"), captured[1].getValue("seenTweetIds").jsonArray.map { it.jsonPrimitive.content })
                assertEquals("ptr", captured[2].getValue("requestContext").jsonPrimitive.content)
                assertNull(captured[2]["cursor"])
            }
        }

    @Test
    fun failedInitialRefreshKeepsLaunchContextAndBlankTopCursorDoesNotOverwrite() =
        runTest {
            val captured = mutableListOf<JsonObject>()
            var step = 0
            withHomeApi(
                handler = { request ->
                    val variables = request.jsonBody().getValue("variables").jsonObject
                    captured += variables
                    step++
                    when (step) {
                        1 -> {
                            HttpStatusCode.InternalServerError to "{}"
                        }

                        2 -> {
                            HttpStatusCode.OK to
                                timelinePage(
                                    addEntries(
                                        topCursor("valid-top-1"),
                                        tweetEntry(101),
                                        bottomCursor("bottom-1"),
                                    ),
                                )
                        }

                        3 -> {
                            HttpStatusCode.OK to
                                timelinePage(
                                    addEntries(
                                        topCursor("   "),
                                        tweetEntry(102),
                                        bottomCursor("bottom-2"),
                                    ),
                                )
                        }

                        4 -> {
                            HttpStatusCode.OK to
                                timelinePage(
                                    addEntries(
                                        topCursor("valid-top-2"),
                                        tweetEntry(103),
                                        bottomCursor("bottom-3"),
                                    ),
                                )
                        }

                        else -> {
                            error("Unexpected step $step")
                        }
                    }
                },
            ) { api ->
                val loader = FeaturedTimelineRemoteMediator(api, accountKey)

                val failedInitial = loader.load(20, PagingRequest.Refresh)
                assertTrue(failedInitial.data.isEmpty())

                val firstOk = loader.load(20, PagingRequest.Refresh)
                assertEquals(listOf("101"), firstOk.data.map { it.statusKey.id })

                val blankTop = loader.load(20, PagingRequest.Refresh)
                assertEquals(listOf("102"), blankTop.data.map { it.statusKey.id })

                val afterBlank = loader.load(20, PagingRequest.Refresh)
                assertEquals(listOf("103"), afterBlank.data.map { it.statusKey.id })

                assertEquals("launch", captured[0].getValue("requestContext").jsonPrimitive.content)
                assertEquals("launch", captured[1].getValue("requestContext").jsonPrimitive.content)
                assertNull(captured[1]["cursor"])
                assertEquals("ptr", captured[2].getValue("requestContext").jsonPrimitive.content)
                assertEquals("valid-top-1", captured[2].getValue("cursor").jsonPrimitive.content)
                assertEquals("ptr", captured[3].getValue("requestContext").jsonPrimitive.content)
                assertEquals("valid-top-1", captured[3].getValue("cursor").jsonPrimitive.content)
            }
        }

    @Test
    fun topCursorReturningOnlyUnrenderableTweetsRetriesOnceWithNullCursor() =
        runTest {
            val captured = mutableListOf<JsonObject>()
            var step = 0
            withHomeApi(
                handler = { request ->
                    val variables = request.jsonBody().getValue("variables").jsonObject
                    captured += variables
                    step++
                    when (step) {
                        1 -> {
                            HttpStatusCode.OK to
                                timelinePage(
                                    addEntries(
                                        topCursor("top-1"),
                                        tweetEntry(801),
                                        bottomCursor("bottom-1"),
                                    ),
                                )
                        }

                        2 -> {
                            HttpStatusCode.OK to
                                timelinePage(
                                    addEntries(
                                        topCursor("tombstone-top"),
                                        tombstoneEntry(802),
                                        bottomCursor("tombstone-bottom"),
                                    ),
                                )
                        }

                        3 -> {
                            HttpStatusCode.OK to
                                timelinePage(
                                    addEntries(
                                        topCursor("top-2"),
                                        tweetEntry(803),
                                        bottomCursor("bottom-2"),
                                    ),
                                )
                        }

                        else -> {
                            error("Unexpected step $step")
                        }
                    }
                },
            ) { api ->
                val loader = FeaturedTimelineRemoteMediator(api, accountKey)

                val first = loader.load(20, PagingRequest.Refresh)
                assertEquals(listOf("801"), first.data.map { it.statusKey.id })

                val retried = loader.load(20, PagingRequest.Refresh)
                assertEquals(listOf("803"), retried.data.map { it.statusKey.id })

                assertEquals("top-1", captured[1].getValue("cursor").jsonPrimitive.content)
                assertNull(captured[2]["cursor"])
            }
        }

    @Test
    fun appendWithOnlyUnrenderableTweetsPreservesAdvancingBottomCursorAndStopsWhenUnchanged() =
        runTest {
            var step = 0
            withHomeApi(
                handler = { _ ->
                    step++
                    when (step) {
                        1 -> {
                            HttpStatusCode.OK to
                                timelinePage(
                                    addEntries(
                                        topCursor("tombstone-top-1"),
                                        tombstoneEntry(901),
                                        bottomCursor("bottom-2"),
                                    ),
                                )
                        }

                        2 -> {
                            HttpStatusCode.OK to
                                timelinePage(
                                    addEntries(
                                        topCursor("tombstone-top-2"),
                                        tombstoneEntry(902),
                                        bottomCursor("bottom-2"),
                                    ),
                                )
                        }

                        else -> {
                            error("Unexpected step $step")
                        }
                    }
                },
            ) { api ->
                val loader = FeaturedTimelineRemoteMediator(api, accountKey)

                val advancing = loader.load(20, PagingRequest.Append("bottom-1"))
                assertTrue(advancing.data.isEmpty())
                assertEquals("bottom-2", advancing.nextKey)

                val unchanged = loader.load(20, PagingRequest.Append("bottom-2"))
                assertTrue(unchanged.data.isEmpty())
                assertNull(unchanged.nextKey)
            }
        }

    private suspend fun withHomeApi(
        handler: (HttpRequestData) -> Pair<HttpStatusCode, String>,
        block: suspend (HomeTimelineApi) -> Unit,
    ) = withKtorfit(handler) { block(it.createHomeTimelineApi()) }

    private suspend fun withPinnableApi(
        handler: (HttpRequestData) -> Pair<HttpStatusCode, String>,
        block: suspend (PinnableTimelineApi) -> Unit,
    ) = withKtorfit(handler) { block(it.createPinnableTimelineApi()) }

    private suspend fun withKtorfit(
        handler: (HttpRequestData) -> Pair<HttpStatusCode, String>,
        block: suspend (de.jensklingenberg.ktorfit.Ktorfit) -> Unit,
    ) {
        val client =
            HttpClient(MockEngine) {
                engine {
                    addHandler { request ->
                        val (status, body) = handler(request)
                        respond(body, status, headersOf(HttpHeaders.ContentType, "application/json"))
                    }
                }
                install(ContentNegotiation) { nullableFallbackJson(XQT_JSON) }
            }
        try {
            val ktorfit =
                ktorfit {
                    baseUrl("https://example.com/")
                    httpClient(client)
                    converterFactories(ResponseConverterFactory())
                }
            block(ktorfit)
        } finally {
            client.close()
        }
    }

    private fun HttpRequestData.jsonBody(): JsonObject = XQT_JSON.parseToJsonElement((body as TextContent).text).jsonObject

    private fun timelinePage(vararg instructions: String): String =
        """{"data":{"home":{"home_timeline_urt":{"instructions":[${instructions.joinToString()}]}}}}"""

    private fun addEntries(vararg entries: String): String = """{"type":"TimelineAddEntries","entries":[${entries.joinToString()}]}"""

    private fun replaceEntry(
        entryIdToReplace: String,
        entry: String,
    ): String = """{"type":"TimelineReplaceEntry","entry_id_to_replace":"$entryIdToReplace","entry":$entry}"""

    private fun topCursor(value: String): String =
        """{"entryId":"cursor-top","sortIndex":"999","content":{"entryType":"TimelineTimelineCursor","cursorType":"Top","value":"$value"}}"""

    private fun bottomCursor(value: String): String =
        """{"entryId":"cursor-bottom","sortIndex":"1","content":{"entryType":"TimelineTimelineCursor","cursorType":"Bottom","value":"$value"}}"""

    private fun tombstoneEntry(id: Int): String =
        """{"entryId":"tweet-$id","sortIndex":"$id","content":{"entryType":"TimelineTimelineItem","itemContent":{"__typename":"TimelineTweet","itemType":"TimelineTweet","tweet_results":{"result":{"__typename":"TweetTombstone"}}}}}"""

    private fun tweetEntry(
        id: Int,
        retweetedId: Int? = null,
    ): String {
        val retweeted =
            if (retweetedId != null) {
                ""","retweeted_status_result":{"result":{"__typename":"Tweet","rest_id":"$retweetedId","legacy":{"id_str":"$retweetedId","conversation_id_str":"$retweetedId","created_at":"Tue Oct 10 20:19:24 +0000 2023","display_text_range":[0,6],"entities":{},"favorite_count":0,"favorited":false,"full_text":"Source","is_quote_status":false,"lang":"en","quote_count":0,"reply_count":0,"retweet_count":0,"retweeted":false}}}"""
            } else {
                ""
            }
        return """
            {
              "entryId":"tweet-$id","sortIndex":"$id",
              "content":{"entryType":"TimelineTimelineItem","itemContent":{"__typename":"TimelineTweet","itemType":"TimelineTweet","tweet_results":{"result":{
                "__typename":"Tweet","rest_id":"$id",
                "legacy":{
                  "id_str":"$id","conversation_id_str":"$id","created_at":"Tue Oct 10 20:19:24 +0000 2023",
                  "display_text_range":[0,4],"entities":{},"favorite_count":0,"favorited":false,"full_text":"Post",
                  "is_quote_status":false,"lang":"en","quote_count":0,"reply_count":0,
                  "retweet_count":0,"retweeted":false$retweeted
                }
              }}}}
            }
            """.trimIndent()
    }
}
