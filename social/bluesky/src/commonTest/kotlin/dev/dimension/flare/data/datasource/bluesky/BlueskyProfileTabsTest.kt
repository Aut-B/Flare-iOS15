package dev.dimension.flare.data.datasource.bluesky

import dev.dimension.flare.data.datasource.microblog.CachedProfileTab
import dev.dimension.flare.data.datasource.microblog.ProfileTab
import dev.dimension.flare.data.datasource.microblog.capabilities
import dev.dimension.flare.data.datasource.microblog.datasource.restoreProfileTabs
import dev.dimension.flare.data.datasource.microblog.paging.PagingRequest
import dev.dimension.flare.data.platform.BLUESKY_PLATFORM_ID
import dev.dimension.flare.model.AccountType
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.model.ClickEvent
import dev.dimension.flare.ui.model.UiStrings
import dev.dimension.flare.ui.model.UiTimelineV2
import dev.dimension.flare.ui.model.asText
import dev.dimension.flare.ui.route.DeeplinkRoute
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.encodedPath
import io.ktor.http.headersOf
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runTest
import sh.christian.ozone.XrpcBlueskyApi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class BlueskyProfileTabsTest {
    private val accountKey = MicroBlogKey("did:plc:me", "bsky.social")
    private val otherKey = MicroBlogKey("did:plc:other", "bsky.social")

    @Test
    fun profileTabsExposeVideosForAllUsersAndDynamicTabsFromProfileAssociated() =
        runTest {
            var associatedJson = """{"lists":0,"feedgens":0,"starterPacks":0}"""
            val engine =
                MockEngine { request ->
                    assertEquals("/xrpc/app.bsky.actor.getProfile", request.url.encodedPath)
                    val actor = request.url.parameters["actor"]
                    respond(
                        """
                        {
                          "did": "$actor",
                          "handle": "user.bsky.social",
                          "associated": $associatedJson
                        }
                        """.trimIndent(),
                        HttpStatusCode.OK,
                        headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                }

            HttpClient(engine).use { client ->
                val api = XrpcBlueskyApi(client)
                val source =
                    BlueskyDataSource(
                        accountKey = accountKey,
                        credentialFlow = emptyFlow(),
                        updateCredential = {},
                        suppliedApi = { api },
                    )
                assertNotNull(source.capabilities.profile?.dynamicProfileTabs)

                val otherTabs = source.profileTabs(otherKey)
                assertEquals(
                    listOf(UiStrings.Posts, UiStrings.PostsWithReplies, UiStrings.Media, UiStrings.Videos).map { it.asText() },
                    otherTabs.map { it.name },
                )
                assertEquals(
                    listOf(
                        ProfileTab.DisplayType.Timeline,
                        ProfileTab.DisplayType.Timeline,
                        ProfileTab.DisplayType.Gallery,
                        ProfileTab.DisplayType.Gallery,
                    ),
                    otherTabs.map { it.displayType },
                )
                assertEquals(otherTabs.size, otherTabs.map { it.id }.distinct().size)

                val ownTabs = source.profileTabs(accountKey)
                assertEquals(
                    listOf(
                        UiStrings.Posts,
                        UiStrings.PostsWithReplies,
                        UiStrings.Media,
                        UiStrings.Videos,
                        UiStrings.Liked,
                        UiStrings.Bookmark,
                    ).map { it.asText() },
                    ownTabs.map { it.name },
                )
                assertEquals(ownTabs.size, ownTabs.map { it.id }.distinct().size)

                // Dynamic tabs appear when associated counts > 0
                associatedJson = """{"lists":2,"feedgens":3,"starterPacks":1}"""
                val richOtherTabs = source.profileTabs(otherKey)
                assertEquals(
                    listOf(
                        UiStrings.Posts,
                        UiStrings.PostsWithReplies,
                        UiStrings.Media,
                        UiStrings.Videos,
                        UiStrings.Feeds,
                        UiStrings.List,
                        UiStrings.StarterPacks,
                    ).map { it.asText() },
                    richOtherTabs.map { it.name },
                )
                assertEquals(richOtherTabs.size, richOtherTabs.map { it.id }.distinct().size)

                val cachedRich = richOtherTabs.map { it.toCached() }
                assertEquals(cachedRich, source.restoreProfileTabs(otherKey, cachedRich)?.map { it.toCached() })
                val baseCached = otherTabs.map { it.toCached() }
                assertEquals(baseCached, source.restoreProfileTabs(otherKey, baseCached)?.map { it.toCached() })
                assertNull(source.restoreProfileTabs(otherKey, baseCached + CachedProfileTab("bookmark_$accountKey")))
                assertNull(source.restoreProfileTabs(accountKey, ownTabs.map { it.toCached() }.dropLast(1)))
            }
        }

    @Test
    fun feedsListsStarterPacksLoadersAndTimelinePageRoutingWorkEndToEnd() =
        runTest {
            val feedUri = "at://did:plc:other/app.bsky.feed.generator/whats-hot"
            val curateListUri = "at://did:plc:other/app.bsky.graph.list/curate1"
            val modListUri = "at://did:plc:other/app.bsky.graph.list/mod1"
            val starterPackUri = "at://did:plc:other/app.bsky.graph.starterpack/pack1"
            val starterPackNoListUri = "at://did:plc:other/app.bsky.graph.starterpack/pack2"
            val starterPackListUri = "at://did:plc:other/app.bsky.graph.list/ref1"
            val requestedPaths = mutableListOf<Pair<String, String?>>()

            val engine =
                MockEngine { request ->
                    val path = request.url.encodedPath
                    requestedPaths += path to (request.url.parameters["feed"] ?: request.url.parameters["list"])
                    val body =
                        when (path) {
                            "/xrpc/app.bsky.feed.getActorFeeds" -> {
                                """
                                {
                                  "feeds": [
                                    {
                                      "uri": "$feedUri",
                                      "cid": "bafyfeed1",
                                      "did": "did:web:feed.example",
                                      "creator": {
                                        "did": "did:plc:other",
                                        "handle": "alice.bsky.social",
                                        "displayName": "Alice"
                                      },
                                      "displayName": "Kotlin Feed",
                                      "description": "All Kotlin posts",
                                      "indexedAt": "2025-01-02T00:00:00.000Z"
                                    }
                                  ]
                                }
                                """.trimIndent()
                            }

                            "/xrpc/app.bsky.graph.getLists" -> {
                                """
                                {
                                  "lists": [
                                    {
                                      "uri": "$curateListUri",
                                      "cid": "bafylist1",
                                      "creator": {
                                        "did": "did:plc:other",
                                        "handle": "alice.bsky.social",
                                        "displayName": "Alice"
                                      },
                                      "name": "Devs",
                                      "purpose": "app.bsky.graph.defs#curatelist",
                                      "description": "Curated devs",
                                      "indexedAt": "2025-01-03T00:00:00.000Z"
                                    },
                                    {
                                      "uri": "$modListUri",
                                      "cid": "bafylist2",
                                      "creator": {
                                        "did": "did:plc:other",
                                        "handle": "alice.bsky.social"
                                      },
                                      "name": "Spam",
                                      "purpose": "app.bsky.graph.defs#modlist",
                                      "indexedAt": "2025-01-04T00:00:00.000Z"
                                    }
                                  ]
                                }
                                """.trimIndent()
                            }

                            "/xrpc/app.bsky.graph.getActorStarterPacks" -> {
                                """
                                {
                                  "starterPacks": [
                                    {
                                      "uri": "$starterPackUri",
                                      "cid": "bafypack1",
                                      "record": {
                                        "${'$'}type": "app.bsky.graph.starterpack",
                                        "name": "Compose Devs",
                                        "description": "Start here",
                                        "list": "$starterPackListUri",
                                        "createdAt": "2025-01-05T00:00:00.000Z"
                                      },
                                      "creator": {
                                        "did": "did:plc:other",
                                        "handle": "alice.bsky.social",
                                        "displayName": "Alice"
                                      },
                                      "indexedAt": "2025-01-05T00:00:00.000Z"
                                    },
                                    {
                                      "uri": "$starterPackNoListUri",
                                      "cid": "bafypack2",
                                      "record": {
                                        "${'$'}type": "app.bsky.graph.starterpack",
                                        "name": "Web Only Pack"
                                      },
                                      "creator": {
                                        "did": "did:plc:other",
                                        "handle": "alice.bsky.social"
                                      },
                                      "indexedAt": "2025-01-06T00:00:00.000Z"
                                    }
                                  ]
                                }
                                """.trimIndent()
                            }

                            "/xrpc/app.bsky.feed.getFeed",
                            "/xrpc/app.bsky.feed.getListFeed",
                            -> {
                                """{"feed":[]}"""
                            }

                            else -> {
                                error("Unexpected path: $path")
                            }
                        }
                    respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
                }

            HttpClient(engine).use { client ->
                val api = XrpcBlueskyApi(client)
                val source =
                    BlueskyDataSource(
                        accountKey = accountKey,
                        credentialFlow = emptyFlow(),
                        updateCredential = {},
                        suppliedApi = { api },
                    )

                // Feeds loader
                val feedsResult = BlueskyUserFeedsLoader({ api }, accountKey, otherKey).load(20, PagingRequest.Refresh)
                val feedCard = assertIs<UiTimelineV2.Feed>(feedsResult.data.single())
                assertEquals("Kotlin Feed", feedCard.title)
                assertEquals("All Kotlin posts", feedCard.description)
                assertEquals("https://bsky.app/profile/alice.bsky.social/feed/whats-hot", feedCard.url)
                val feedRoute =
                    assertIs<DeeplinkRoute.Timeline.Page>(
                        DeeplinkRoute.parse(assertIs<ClickEvent.Deeplink>(feedCard.clickEvent).url),
                    )
                assertEquals(AccountType.Specific(accountKey), feedRoute.accountType)
                assertEquals(BLUESKY_PLATFORM_ID, feedRoute.pluginId)
                assertEquals(BLUESKY_FEED_PAGE_ID, feedRoute.pageId)
                assertEquals(mapOf(BLUESKY_URI_PARAM to feedUri), feedRoute.parameters)

                // Lists loader (curatelist -> native timelinePage, modlist -> OpenLinkDirectly)
                val listsResult = BlueskyUserListsLoader({ api }, accountKey, otherKey).load(20, PagingRequest.Refresh)
                assertEquals(2, listsResult.data.size)
                val curateCard = assertIs<UiTimelineV2.Feed>(listsResult.data[0])
                val curateRoute =
                    assertIs<DeeplinkRoute.Timeline.Page>(
                        DeeplinkRoute.parse(assertIs<ClickEvent.Deeplink>(curateCard.clickEvent).url),
                    )
                assertEquals(BLUESKY_LIST_PAGE_ID, curateRoute.pageId)
                assertEquals(mapOf(BLUESKY_URI_PARAM to curateListUri), curateRoute.parameters)
                val modCard = assertIs<UiTimelineV2.Feed>(listsResult.data[1])
                val modRoute =
                    assertIs<DeeplinkRoute.OpenLinkDirectly>(
                        DeeplinkRoute.parse(assertIs<ClickEvent.Deeplink>(modCard.clickEvent).url),
                    )
                assertEquals("https://bsky.app/profile/alice.bsky.social/lists/mod1", modRoute.url)

                // Starter packs loader (with list -> native list timelinePage, without list -> OpenLinkDirectly)
                val packsResult = BlueskyUserStarterPacksLoader({ api }, accountKey, otherKey).load(20, PagingRequest.Refresh)
                assertEquals(2, packsResult.data.size)
                val packCard = assertIs<UiTimelineV2.Feed>(packsResult.data[0])
                assertEquals("Compose Devs", packCard.title)
                assertEquals("Start here", packCard.description)
                val packRoute =
                    assertIs<DeeplinkRoute.Timeline.Page>(
                        DeeplinkRoute.parse(assertIs<ClickEvent.Deeplink>(packCard.clickEvent).url),
                    )
                assertEquals(BLUESKY_LIST_PAGE_ID, packRoute.pageId)
                assertEquals(mapOf(BLUESKY_URI_PARAM to starterPackListUri), packRoute.parameters)
                val webPackCard = assertIs<UiTimelineV2.Feed>(packsResult.data[1])
                val webPackRoute =
                    assertIs<DeeplinkRoute.OpenLinkDirectly>(
                        DeeplinkRoute.parse(assertIs<ClickEvent.Deeplink>(webPackCard.clickEvent).url),
                    )
                assertEquals("https://bsky.app/starter-pack/alice.bsky.social/pack2", webPackRoute.url)

                // TimelinePageDataSource routing
                requestedPaths.clear()
                source.timelinePage(feedRoute.pageId, feedRoute.parameters).load(20, PagingRequest.Refresh)
                source.timelinePage(curateRoute.pageId, curateRoute.parameters).load(20, PagingRequest.Refresh)
                source.timelinePage(packRoute.pageId, packRoute.parameters).load(20, PagingRequest.Refresh)
                assertEquals(
                    listOf<Pair<String, String?>>(
                        "/xrpc/app.bsky.feed.getFeed" to feedUri,
                        "/xrpc/app.bsky.feed.getListFeed" to curateListUri,
                        "/xrpc/app.bsky.feed.getListFeed" to starterPackListUri,
                    ),
                    requestedPaths,
                )
                assertFailsWith<IllegalArgumentException> { source.timelinePage("unknown", mapOf(BLUESKY_URI_PARAM to feedUri)) }
                assertFailsWith<IllegalArgumentException> { source.timelinePage(BLUESKY_FEED_PAGE_ID, emptyMap()) }
            }
        }

    @Test
    fun videoUserTimelineRequestsPostsWithVideoFilter() =
        runTest {
            val capturedFilters = mutableListOf<String?>()
            val capturedCursors = mutableListOf<String?>()
            val engine =
                MockEngine { request ->
                    capturedFilters += request.url.parameters["filter"]
                    capturedCursors += request.url.parameters["cursor"]
                    respond(
                        """{"feed":[],"cursor":"c2"}""",
                        HttpStatusCode.OK,
                        headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                }

            HttpClient(engine).use { client ->
                val api = XrpcBlueskyApi(client)
                val loader =
                    UserTimelineRemoteMediator(
                        getService = { api },
                        accountKey = accountKey,
                        userKey = otherKey,
                        onlyVideo = true,
                    )
                loader.load(20, PagingRequest.Refresh)
                loader.load(20, PagingRequest.Append("c2"))
            }

            assertEquals(listOf<String?>("posts_with_video", "posts_with_video"), capturedFilters)
            assertEquals(listOf<String?>(null, "c2"), capturedCursors)
        }
}
