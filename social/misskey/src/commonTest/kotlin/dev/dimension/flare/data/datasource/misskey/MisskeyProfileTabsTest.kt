package dev.dimension.flare.data.datasource.misskey

import de.jensklingenberg.ktorfit.converter.ResponseConverterFactory
import de.jensklingenberg.ktorfit.ktorfit
import dev.dimension.flare.common.JSON
import dev.dimension.flare.common.TestFormatter
import dev.dimension.flare.data.datasource.microblog.CachedProfileTab
import dev.dimension.flare.data.datasource.microblog.ProfileTab
import dev.dimension.flare.data.datasource.microblog.capabilities
import dev.dimension.flare.data.datasource.microblog.datasource.restoreProfileTabs
import dev.dimension.flare.data.datasource.microblog.paging.PagingRequest
import dev.dimension.flare.data.network.misskey.MisskeyService
import dev.dimension.flare.data.network.misskey.api.AccountApi
import dev.dimension.flare.data.network.misskey.api.UsersApi
import dev.dimension.flare.data.network.misskey.api.createAccountApi
import dev.dimension.flare.data.network.misskey.api.createUsersApi
import dev.dimension.flare.data.network.misskey.api.model.MisskeyException
import dev.dimension.flare.data.network.misskey.installMisskeyPlugins
import dev.dimension.flare.data.network.nullableFallbackJson
import dev.dimension.flare.data.platform.MISSKEY_PLATFORM_ID
import dev.dimension.flare.model.AccountType
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.humanizer.PlatformFormatter
import dev.dimension.flare.ui.model.ClickEvent
import dev.dimension.flare.ui.model.UiStrings
import dev.dimension.flare.ui.model.UiTimelineV2
import dev.dimension.flare.ui.model.asText
import dev.dimension.flare.ui.model.contentPostOrNull
import dev.dimension.flare.ui.route.DeeplinkRoute
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.encodedPath
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class MisskeyProfileTabsTest {
    private val host = "misskey.io"
    private val accountKey = MicroBlogKey("me", host)
    private val otherKey = MicroBlogKey("other", host)

    @BeforeTest
    fun setup() {
        stopKoin()
        startKoin {
            modules(
                module {
                    single<PlatformFormatter> { TestFormatter() }
                },
            )
        }
    }

    @AfterTest
    fun tearDown() = stopKoin()

    @Test
    fun profileTabsDynamicallyExposeReactionsGalleryClipsPagesAndSelfFavourite() =
        runTest {
            withUsersApi(
                publicReactions = false,
                galleryPostsJson = "[]",
            ) { usersApi, _ ->
                val source = dataSource(usersApi)
                assertNotNull(source.capabilities.profile?.dynamicProfileTabs)

                val otherTabs = source.profileTabs(otherKey)
                assertEquals(
                    listOf(UiStrings.Posts, UiStrings.PostsWithReplies, UiStrings.Media).map { it.asText() },
                    otherTabs.map { it.name },
                )
                val otherCached = otherTabs.map { it.toCached() }
                assertEquals(otherCached, source.restoreProfileTabs(otherKey, otherCached)?.map { it.toCached() })
                assertNull(source.restoreProfileTabs(otherKey, otherCached + CachedProfileTab("favourite_$accountKey")))

                val ownTabs = source.profileTabs(accountKey)
                assertEquals(
                    listOf(
                        UiStrings.Posts,
                        UiStrings.PostsWithReplies,
                        UiStrings.Media,
                        UiStrings.Reactions,
                        UiStrings.Favourite,
                    ).map { it.asText() },
                    ownTabs.map { it.name },
                )
                val ownCached = ownTabs.map { it.toCached() }
                assertEquals(ownCached, source.restoreProfileTabs(accountKey, ownCached)?.map { it.toCached() })
                assertNull(source.restoreProfileTabs(accountKey, ownCached.dropLast(1)))
            }

            withUsersApi(
                publicReactions = true,
                galleryPostsJson = sampleGalleryJson("gal1"),
                clipsJson = sampleClipJson("clip1"),
                pagesJson = samplePageJson("page1"),
            ) { usersApi, _ ->
                val source = dataSource(usersApi)
                val otherTabs = source.profileTabs(otherKey)
                assertEquals(
                    listOf(
                        UiStrings.Posts,
                        UiStrings.PostsWithReplies,
                        UiStrings.Media,
                        UiStrings.Gallery,
                        UiStrings.Clips,
                        UiStrings.Pages,
                        UiStrings.Reactions,
                    ).map { it.asText() },
                    otherTabs.map { it.name },
                )
                assertEquals(
                    ProfileTab.DisplayType.Gallery,
                    otherTabs.first { it.name == UiStrings.Gallery.asText() }.displayType,
                )
                val cached = otherTabs.map { it.toCached() }
                assertEquals(cached, source.restoreProfileTabs(otherKey, cached)?.map { it.toCached() })
            }
        }

    @Test
    fun optionalTabApiErrorsDoNotBlockProfileTabs() =
        runTest {
            withUsersApi(
                publicReactions = true,
                galleryStatus = HttpStatusCode.NotFound,
                galleryPostsJson = """{"error":{"code":"NO_SUCH_ENDPOINT"}}""",
                clipsStatus = HttpStatusCode.NotFound,
                clipsJson = """{"error":{"code":"NO_SUCH_ENDPOINT"}}""",
                pagesStatus = HttpStatusCode.NotFound,
                pagesJson = """{"error":{"code":"NO_SUCH_ENDPOINT"}}""",
            ) { usersApi, _ ->
                val tabs = dataSource(usersApi).profileTabs(otherKey)
                assertEquals(
                    listOf(
                        UiStrings.Posts,
                        UiStrings.PostsWithReplies,
                        UiStrings.Media,
                        UiStrings.Reactions,
                    ).map { it.asText() },
                    tabs.map { it.name },
                )
            }

            // Server errors propagate so transient outages do not overwrite cached tabs
            withUsersApi(
                publicReactions = true,
                galleryStatus = HttpStatusCode.InternalServerError,
                galleryPostsJson = """{"error":{"code":"INTERNAL_ERROR","kind":"server"}}""",
            ) { usersApi, _ ->
                assertFailsWith<MisskeyException> {
                    dataSource(usersApi).profileTabs(otherKey)
                }
            }
        }

    @Test
    fun reactionsGalleryClipsPagesAndClipNotesLoadersDecodeAndPaginateProperly() =
        runTest {
            val reactionRequests = mutableListOf<String>()
            val galleryRequests = mutableListOf<String>()
            val clipsRequests = mutableListOf<String>()
            val pagesRequests = mutableListOf<String>()
            val clipNotesRequests = mutableListOf<String>()
            val engine =
                MockEngine { request ->
                    val path = request.url.encodedPath
                    val rawBody =
                        (request.body as? io.ktor.http.content.TextContent)?.text.orEmpty()
                    val body =
                        when (path) {
                            "/api/users/reactions" -> {
                                reactionRequests += rawBody
                                if (rawBody.contains("react1")) {
                                    "[]"
                                } else {
                                    """
                                    [
                                      {
                                        "id": "react1",
                                        "createdAt": "2025-01-02T00:00:00.000Z",
                                        "type": "❤️",
                                        "user": {
                                          "id": "other",
                                          "username": "other",
                                          "isBot": false,
                                          "isCat": false,
                                          "emojis": {}
                                        },
                                        "note": {
                                          "id": "note42",
                                          "createdAt": "2025-01-01T12:00:00.000Z",
                                          "text": "Reacted note",
                                          "userId": "author1",
                                          "user": {
                                            "id": "author1",
                                            "username": "author",
                                            "isBot": false,
                                            "isCat": false,
                                            "emojis": {}
                                          },
                                          "visibility": "public",
                                          "reactions": {"❤️": 1},
                                          "renoteCount": 0,
                                          "repliesCount": 0,
                                          "emojis": {}
                                        }
                                      }
                                    ]
                                    """.trimIndent()
                                }
                            }

                            "/api/users/gallery/posts" -> {
                                galleryRequests += rawBody
                                if (rawBody.contains("gal1")) {
                                    "[]"
                                } else {
                                    sampleGalleryJson("gal1")
                                }
                            }

                            "/api/users/clips" -> {
                                clipsRequests += rawBody
                                if (rawBody.contains("clip1")) {
                                    "[]"
                                } else {
                                    sampleClipJson("clip1")
                                }
                            }

                            "/api/users/pages" -> {
                                pagesRequests += rawBody
                                if (rawBody.contains("page1")) {
                                    "[]"
                                } else {
                                    samplePageJson("page1")
                                }
                            }

                            "/api/clips/notes" -> {
                                clipNotesRequests += rawBody
                                if (rawBody.contains("clippedNote1")) {
                                    "[]"
                                } else {
                                    """
                                    [
                                      {
                                        "id": "clippedNote1",
                                        "createdAt": "2025-01-03T12:00:00.000Z",
                                        "text": "Inside clip",
                                        "userId": "author1",
                                        "user": {
                                          "id": "author1",
                                          "username": "author",
                                          "isBot": false,
                                          "isCat": false,
                                          "emojis": {}
                                        },
                                        "visibility": "public",
                                        "reactions": {},
                                        "renoteCount": 0,
                                        "repliesCount": 0,
                                        "emojis": {}
                                      }
                                    ]
                                    """.trimIndent()
                                }
                            }

                            else -> {
                                error("Unexpected path: $path")
                            }
                        }
                    respond(body, headers = headersOf(HttpHeaders.ContentType, "application/json"))
                }
            HttpClient(engine) {
                install(ContentNegotiation) { nullableFallbackJson(JSON) }
                installMisskeyPlugins(accountKey = accountKey, accessTokenFlow = null)
            }.use { client ->
                val ktorfit =
                    ktorfit {
                        baseUrl("https://$host/api/")
                        httpClient(client)
                        converterFactories(ResponseConverterFactory())
                    }
                val usersApi = ktorfit.createUsersApi()
                val accountApi = ktorfit.createAccountApi()
                val source = dataSource(usersApi, accountApi)

                val reactionsLoader = UserReactionsTimelineRemoteMediator(accountKey, usersApi, otherKey)
                val reactionsPage = reactionsLoader.load(20, PagingRequest.Refresh)
                assertEquals(listOf("note42"), reactionsPage.data.map { it.contentPostOrNull()?.statusKey?.id })
                assertEquals("react1", reactionsPage.nextKey)
                val reactionsSecond = reactionsLoader.load(20, PagingRequest.Append(assertNotNull(reactionsPage.nextKey)))
                assertNull(reactionsSecond.nextKey)
                assertEquals(2, reactionRequests.size)

                val galleryLoader = UserGalleryTimelineRemoteMediator(accountKey, usersApi, otherKey)
                val galleryPage = galleryLoader.load(20, PagingRequest.Refresh)
                val galleryPost = assertNotNull(galleryPage.data.single().contentPostOrNull())
                assertEquals("gallery:gal1", galleryPost.statusKey.id)
                assertEquals("https://cdn.example/art.png", galleryPost.images.single().url)
                assertEquals(
                    "https://$host/gallery/gal1",
                    assertIs<ClickEvent.Deeplink>(galleryPost.clickEvent).url,
                )
                assertEquals("gal1", galleryPage.nextKey)
                val gallerySecond = galleryLoader.load(20, PagingRequest.Append(assertNotNull(galleryPage.nextKey)))
                assertNull(gallerySecond.nextKey)
                assertEquals(2, galleryRequests.size)

                // Clips loader + timelinePage clips/notes routing
                val clipsLoader = UserClipsTimelineRemoteMediator(accountKey, usersApi, otherKey)
                val clipsPage = clipsLoader.load(20, PagingRequest.Refresh)
                val clipFeed = assertIs<UiTimelineV2.Feed>(clipsPage.data.single())
                assertEquals("Favorites Clip", clipFeed.title)
                assertEquals("Great notes", clipFeed.description)
                assertEquals("https://$host/clips/clip1", clipFeed.url)
                val clipRoute =
                    assertIs<DeeplinkRoute.Timeline.Page>(
                        DeeplinkRoute.parse(assertIs<ClickEvent.Deeplink>(clipFeed.clickEvent).url),
                    )
                assertEquals(AccountType.Specific(accountKey), clipRoute.accountType)
                assertEquals(MISSKEY_PLATFORM_ID, clipRoute.pluginId)
                assertEquals(MISSKEY_CLIP_PAGE_ID, clipRoute.pageId)
                assertEquals(mapOf(MISSKEY_CLIP_ID_PARAM to "clip1"), clipRoute.parameters)
                assertEquals("clip1", clipsPage.nextKey)
                assertNull(clipsLoader.load(20, PagingRequest.Append("clip1")).nextKey)
                assertEquals(2, clipsRequests.size)

                val clipNotesLoader = source.timelinePage(clipRoute.pageId, clipRoute.parameters)
                val clipNotesPage = clipNotesLoader.load(20, PagingRequest.Refresh)
                assertEquals(listOf("clippedNote1"), clipNotesPage.data.map { it.contentPostOrNull()?.statusKey?.id })
                assertEquals("clippedNote1", clipNotesPage.nextKey)
                assertNull(clipNotesLoader.load(20, PagingRequest.Append("clippedNote1")).nextKey)
                assertEquals(2, clipNotesRequests.size)
                assertFailsWith<IllegalArgumentException> { source.timelinePage("unknown", mapOf(MISSKEY_CLIP_ID_PARAM to "clip1")) }
                assertFailsWith<IllegalArgumentException> { source.timelinePage(MISSKEY_CLIP_PAGE_ID, emptyMap()) }

                // Pages loader
                val pagesLoader = UserPagesTimelineRemoteMediator(accountKey, usersApi, otherKey)
                val pagesPage = pagesLoader.load(20, PagingRequest.Refresh)
                val pageFeed = assertIs<UiTimelineV2.Feed>(pagesPage.data.single())
                assertEquals("About Me", pageFeed.title)
                assertEquals("Short intro", pageFeed.description)
                assertEquals("https://$host/@other/pages/about-me", pageFeed.url)
                val pageRoute =
                    assertIs<DeeplinkRoute.OpenLinkDirectly>(
                        DeeplinkRoute.parse(assertIs<ClickEvent.Deeplink>(pageFeed.clickEvent).url),
                    )
                assertEquals("https://$host/@other/pages/about-me", pageRoute.url)
                assertEquals("page1", pagesPage.nextKey)
                assertNull(pagesLoader.load(20, PagingRequest.Append("page1")).nextKey)
                assertEquals(2, pagesRequests.size)
            }
        }

    private fun dataSource(
        usersApi: UsersApi,
        accountApi: AccountApi? = null,
    ): MisskeyDataSource =
        MisskeyDataSource(
            accountKey = accountKey,
            serviceProvider = lazy { MisskeyService(baseUrl = "https://$host/api/") },
            suppliedUsersApi = usersApi,
            suppliedAccountApi = accountApi,
        )

    private suspend fun withUsersApi(
        publicReactions: Boolean,
        galleryPostsJson: String,
        galleryStatus: HttpStatusCode = HttpStatusCode.OK,
        clipsJson: String = "[]",
        clipsStatus: HttpStatusCode = HttpStatusCode.OK,
        pagesJson: String = "[]",
        pagesStatus: HttpStatusCode = HttpStatusCode.OK,
        block: suspend (UsersApi, AccountApi) -> Unit,
    ) {
        val engine =
            MockEngine { request ->
                when (request.url.encodedPath) {
                    "/api/users/show" -> {
                        respond(
                            """
                            {
                              "id": "other",
                              "username": "other",
                              "createdAt": "2024-01-01T00:00:00.000Z",
                              "isLocked": false,
                              "isSilenced": false,
                              "isSuspended": false,
                              "fields": [],
                              "followersCount": 1,
                              "followingCount": 1,
                              "notesCount": 5,
                              "pinnedNoteIds": [],
                              "pinnedNotes": [],
                              "publicReactions": $publicReactions,
                              "emojis": {}
                            }
                            """.trimIndent(),
                            headers = headersOf(HttpHeaders.ContentType, "application/json"),
                        )
                    }

                    "/api/users/gallery/posts" -> {
                        respond(
                            galleryPostsJson,
                            status = galleryStatus,
                            headers = headersOf(HttpHeaders.ContentType, "application/json"),
                        )
                    }

                    "/api/users/clips" -> {
                        respond(
                            clipsJson,
                            status = clipsStatus,
                            headers = headersOf(HttpHeaders.ContentType, "application/json"),
                        )
                    }

                    "/api/users/pages" -> {
                        respond(
                            pagesJson,
                            status = pagesStatus,
                            headers = headersOf(HttpHeaders.ContentType, "application/json"),
                        )
                    }

                    else -> {
                        error("Unexpected path: ${request.url.encodedPath}")
                    }
                }
            }
        HttpClient(engine) {
            install(ContentNegotiation) { nullableFallbackJson(JSON) }
            installMisskeyPlugins(accountKey = accountKey, accessTokenFlow = null)
        }.use { client ->
            val ktorfit =
                ktorfit {
                    baseUrl("https://$host/api/")
                    httpClient(client)
                    converterFactories(ResponseConverterFactory())
                }
            block(ktorfit.createUsersApi(), ktorfit.createAccountApi())
        }
    }

    private fun sampleGalleryJson(id: String): String =
        """
        [
          {
            "id": "$id",
            "createdAt": "2025-01-02T00:00:00.000Z",
            "updatedAt": "2025-01-02T00:00:00.000Z",
            "title": "My Art",
            "description": "Painted today",
            "userId": "other",
            "user": {
              "id": "other",
              "username": "other",
              "isBot": false,
              "isCat": false,
              "emojis": {}
            },
            "isSensitive": false,
            "fileIds": ["f1"],
            "files": [
              {
                "id": "f1",
                "createdAt": "2025-01-02T00:00:00.000Z",
                "name": "art.png",
                "type": "image/png",
                "md5": "abc",
                "size": 1234,
                "isSensitive": false,
                "properties": {"width": 800, "height": 600},
                "url": "https://cdn.example/art.png",
                "thumbnailUrl": "https://cdn.example/art-thumb.png"
              }
            ],
            "tags": ["art"]
          }
        ]
        """.trimIndent()

    private fun sampleClipJson(id: String): String =
        """
        [
          {
            "id": "$id",
            "createdAt": "2025-01-02T00:00:00.000Z",
            "lastClippedAt": "2025-01-03T00:00:00.000Z",
            "userId": "other",
            "user": {
              "id": "other",
              "username": "other",
              "name": "Other User",
              "isBot": false,
              "isCat": false,
              "emojis": {}
            },
            "name": "Favorites Clip",
            "description": "Great notes",
            "isPublic": true,
            "favoritedCount": 3
          }
        ]
        """.trimIndent()

    private fun samplePageJson(id: String): String =
        """
        [
          {
            "id": "$id",
            "createdAt": "2025-01-01T00:00:00.000Z",
            "updatedAt": "2025-01-04T00:00:00.000Z",
            "title": "About Me",
            "name": "about-me",
            "summary": "Short intro",
            "content": [],
            "variables": [],
            "userId": "other",
            "user": {
              "id": "other",
              "username": "other",
              "name": "Other User",
              "isBot": false,
              "isCat": false,
              "emojis": {}
            }
          }
        ]
        """.trimIndent()
}
