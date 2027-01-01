package dev.dimension.flare.data.datasource.mastodon

import de.jensklingenberg.ktorfit.converter.ResponseConverterFactory
import de.jensklingenberg.ktorfit.ktorfit
import dev.dimension.flare.common.JSON
import dev.dimension.flare.data.datasource.guest.mastodon.GuestMastodonDataSource
import dev.dimension.flare.data.datasource.microblog.CachedProfileTab
import dev.dimension.flare.data.datasource.microblog.ProfileTab
import dev.dimension.flare.data.datasource.microblog.capabilities
import dev.dimension.flare.data.datasource.microblog.datasource.restoreProfileTabs
import dev.dimension.flare.data.datasource.microblog.paging.CacheableRemoteLoader
import dev.dimension.flare.data.datasource.microblog.paging.PagingRequest
import dev.dimension.flare.data.datasource.pleroma.PleromaDataSource
import dev.dimension.flare.data.datasource.pleroma.PleromaUserFavouriteTimelineRemoteMediator
import dev.dimension.flare.data.network.mastodon.MastodonException
import dev.dimension.flare.data.network.mastodon.api.createLookupResources
import dev.dimension.flare.data.network.mastodon.api.createTimelineResources
import dev.dimension.flare.data.network.mastodon.api.model.MastodonPagingConverterFactory
import dev.dimension.flare.data.network.mastodon.installMastodonErrorHandler
import dev.dimension.flare.data.platform.MASTODON_PLATFORM_ID
import dev.dimension.flare.data.platform.MastodonCredential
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
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import io.ktor.http.encodedPath
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MastodonProfileTabsTest {
    private val host = "example.social"
    private val accountKey = MicroBlogKey("1", host)
    private val otherKey = MicroBlogKey("2", host)

    @Test
    fun mastodonAndGuestExposeOriginalAndSelfFavouriteBookmarkTabs() =
        runTest {
            val requestedUrls = mutableListOf<Url>()
            val engine =
                MockEngine { request ->
                    requestedUrls += request.url
                    respond(
                        content = "[]",
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                }

            newClient(engine).use { client ->
                val ktorfit = newKtorfit(client)
                val timelineResources = ktorfit.createTimelineResources()
                val lookupResources = ktorfit.createLookupResources()
                val source =
                    MastodonDataSource(
                        accountKey = accountKey,
                        instance = host,
                        credentialFlow = flowOf(MastodonCredential(instance = host, accessToken = "token")),
                        timelineResources = timelineResources,
                        lookupResources = lookupResources,
                    )
                val guest =
                    GuestMastodonDataSource(
                        host = host,
                        locale = "en",
                        timelineResources = timelineResources,
                        lookupResources = lookupResources,
                    )

                val otherTabs = source.profileTabs(otherKey)
                assertEquals(
                    listOf(UiStrings.Posts, UiStrings.PostsWithReplies, UiStrings.Original, UiStrings.Media).map { it.asText() },
                    otherTabs.map { it.name },
                )
                assertEquals(otherTabs.size, otherTabs.map { it.id }.distinct().size)

                val ownTabs = source.profileTabs(accountKey)
                assertEquals(
                    listOf(
                        UiStrings.Posts,
                        UiStrings.PostsWithReplies,
                        UiStrings.Original,
                        UiStrings.Media,
                        UiStrings.Favourite,
                        UiStrings.Bookmark,
                    ).map { it.asText() },
                    ownTabs.map { it.name },
                )
                assertEquals(ownTabs.size, ownTabs.map { it.id }.distinct().size)

                val guestTabs = guest.profileTabs(otherKey)
                assertEquals(
                    listOf(UiStrings.Posts, UiStrings.PostsWithReplies, UiStrings.Original, UiStrings.Media).map { it.asText() },
                    guestTabs.map { it.name },
                )
                assertEquals(guestTabs.size, guestTabs.map { it.id }.distinct().size)

                // Verify exclude_reblogs query parameter behavior for Posts vs Original on Mastodon and Guest
                requestedUrls.clear()
                otherTabs[0].loader.load(20, PagingRequest.Refresh)
                val postsMainUrl = requestedUrls.last()
                assertNull(postsMainUrl.parameters["exclude_reblogs"])

                requestedUrls.clear()
                otherTabs[2].loader.load(20, PagingRequest.Refresh)
                otherTabs[2].loader.load(20, PagingRequest.Append("99"))
                val originalNonPinnedUrls = requestedUrls.filter { it.parameters["pinned"] != "true" }
                assertEquals(2, originalNonPinnedUrls.size)
                assertTrue(originalNonPinnedUrls.all { it.parameters["exclude_reblogs"] == "true" })
                assertEquals("99", originalNonPinnedUrls.last().parameters["max_id"])

                requestedUrls.clear()
                guestTabs[2].loader.load(20, PagingRequest.Refresh)
                guestTabs[2].loader.load(20, PagingRequest.Append("88"))
                val guestOriginalNonPinnedUrls = requestedUrls.filter { it.parameters["pinned"] != "true" }
                assertEquals(2, guestOriginalNonPinnedUrls.size)
                assertTrue(guestOriginalNonPinnedUrls.all { it.parameters["exclude_reblogs"] == "true" })
                assertEquals("88", guestOriginalNonPinnedUrls.last().parameters["max_id"])
            }
        }

    @Test
    fun mastodonAndGuestDynamicallyExposeFeaturedTagsAndRouteTaggedTimelinePage() =
        runTest {
            var featuredTagsStatus = HttpStatusCode.OK
            var featuredTagsBody =
                """
                [
                  {
                    "id": "10",
                    "name": "kotlin",
                    "url": "https://$host/@bob/tagged/kotlin",
                    "statuses_count": "12",
                    "last_status_at": "2025-02-01"
                  },
                  {
                    "id": "11",
                    "name": "compose",
                    "statuses_count": 5,
                    "last_status_at": "2025-02-02T10:00:00.000Z"
                  }
                ]
                """.trimIndent()
            val requestedUrls = mutableListOf<Url>()
            val engine =
                MockEngine { request ->
                    requestedUrls += request.url
                    when (request.url.encodedPath) {
                        "/api/v1/accounts/2/featured_tags" -> {
                            respond(
                                content = featuredTagsBody,
                                status = featuredTagsStatus,
                                headers = headersOf(HttpHeaders.ContentType, "application/json"),
                            )
                        }

                        "/api/v1/accounts/2/statuses" -> {
                            respond(
                                content = "[]",
                                status = HttpStatusCode.OK,
                                headers = headersOf(HttpHeaders.ContentType, "application/json"),
                            )
                        }

                        else -> {
                            error("Unexpected request: ${request.url}")
                        }
                    }
                }

            newClient(engine).use { client ->
                val ktorfit = newKtorfit(client)
                val source =
                    MastodonDataSource(
                        accountKey = accountKey,
                        instance = host,
                        credentialFlow = flowOf(MastodonCredential(instance = host, accessToken = "token")),
                        timelineResources = ktorfit.createTimelineResources(),
                        lookupResources = ktorfit.createLookupResources(),
                    )
                val guest =
                    GuestMastodonDataSource(
                        host = host,
                        locale = "en",
                        timelineResources = ktorfit.createTimelineResources(),
                        lookupResources = ktorfit.createLookupResources(),
                    )

                assertNotNull(source.capabilities.profile?.dynamicProfileTabs)
                assertNotNull(guest.capabilities.profile?.dynamicProfileTabs)

                val mastodonTabs = source.profileTabs(otherKey)
                assertEquals(
                    listOf(
                        UiStrings.Posts,
                        UiStrings.PostsWithReplies,
                        UiStrings.Original,
                        UiStrings.Media,
                        UiStrings.Hashtags,
                    ).map { it.asText() },
                    mastodonTabs.map { it.name },
                )
                val mastodonCached = mastodonTabs.map { it.toCached() }
                assertEquals(mastodonCached, source.restoreProfileTabs(otherKey, mastodonCached)?.map { it.toCached() })
                assertEquals(
                    mastodonCached.dropLast(1),
                    source.restoreProfileTabs(otherKey, mastodonCached.dropLast(1))?.map { it.toCached() },
                )

                val guestTabs = guest.profileTabs(otherKey)
                assertEquals(
                    listOf(
                        UiStrings.Posts,
                        UiStrings.PostsWithReplies,
                        UiStrings.Original,
                        UiStrings.Media,
                        UiStrings.Hashtags,
                    ).map { it.asText() },
                    guestTabs.map { it.name },
                )
                val guestCached = guestTabs.map { it.toCached() }
                assertEquals(guestCached, guest.restoreProfileTabs(otherKey, guestCached)?.map { it.toCached() })

                // Load featured tags and verify cards + Timeline.Page routes
                val loadedTags = mastodonTabs.last().loader.load(20, PagingRequest.Refresh)
                assertEquals(2, loadedTags.data.size)
                val firstTagCard = assertIs<UiTimelineV2.Feed>(loadedTags.data[0])
                assertEquals("#kotlin", firstTagCard.title)
                assertEquals("https://$host/@bob/tagged/kotlin", firstTagCard.url)
                assertNotNull(firstTagCard.actualCreatedAt)
                val firstTagRoute =
                    assertIs<DeeplinkRoute.Timeline.Page>(
                        DeeplinkRoute.parse(assertIs<ClickEvent.Deeplink>(firstTagCard.clickEvent).url),
                    )
                assertEquals(AccountType.Specific(accountKey), firstTagRoute.accountType)
                assertEquals(MASTODON_PLATFORM_ID, firstTagRoute.pluginId)
                assertEquals(MASTODON_USER_TAG_PAGE_ID, firstTagRoute.pageId)
                assertEquals(
                    mapOf(
                        MASTODON_USER_ID_PARAM to otherKey.id,
                        MASTODON_USER_HOST_PARAM to otherKey.host,
                        MASTODON_TAG_PARAM to "kotlin",
                    ),
                    firstTagRoute.parameters,
                )

                val guestTags = guestTabs.last().loader.load(20, PagingRequest.Refresh)
                val guestTagCard = assertIs<UiTimelineV2.Feed>(guestTags.data[1])
                assertEquals("#compose", guestTagCard.title)
                val guestTagRoute =
                    assertIs<DeeplinkRoute.Timeline.Page>(
                        DeeplinkRoute.parse(assertIs<ClickEvent.Deeplink>(guestTagCard.clickEvent).url),
                    )
                assertEquals(AccountType.GuestHost(host), guestTagRoute.accountType)

                // Verify tagged user timelinePage requests tagged=<tag> and has distinct pagingKeys per tag
                val taggedLoaderA = source.timelinePage(firstTagRoute.pageId, firstTagRoute.parameters)
                val taggedLoaderB =
                    source.timelinePage(
                        firstTagRoute.pageId,
                        firstTagRoute.parameters + (MASTODON_TAG_PARAM to "compose"),
                    )
                assertNotEquals(
                    assertIs<CacheableRemoteLoader<UiTimelineV2>>(taggedLoaderA).pagingKey,
                    assertIs<CacheableRemoteLoader<UiTimelineV2>>(taggedLoaderB).pagingKey,
                )
                requestedUrls.clear()
                taggedLoaderA.load(20, PagingRequest.Refresh)
                taggedLoaderA.load(20, PagingRequest.Append("55"))
                assertEquals(listOf<String?>("kotlin", "kotlin"), requestedUrls.map { it.parameters["tagged"] })
                assertEquals(listOf<String?>(null, "55"), requestedUrls.map { it.parameters["max_id"] })

                requestedUrls.clear()
                val guestTaggedLoader = guest.timelinePage(guestTagRoute.pageId, guestTagRoute.parameters)
                guestTaggedLoader.load(20, PagingRequest.Refresh)
                guestTaggedLoader.load(20, PagingRequest.Append("66"))
                assertEquals(listOf<String?>("compose", "compose"), requestedUrls.map { it.parameters["tagged"] })
                assertEquals(listOf<String?>(null, "66"), requestedUrls.map { it.parameters["max_id"] })

                assertFailsWith<IllegalArgumentException> { source.timelinePage("unknown", firstTagRoute.parameters) }
                assertFailsWith<IllegalArgumentException> { guest.timelinePage(MASTODON_USER_TAG_PAGE_ID, emptyMap()) }

                // 404 on featured_tags degrades gracefully without breaking profileTabs
                featuredTagsStatus = HttpStatusCode.NotFound
                featuredTagsBody = """{"error":"Not found"}"""
                assertEquals(
                    listOf(UiStrings.Posts, UiStrings.PostsWithReplies, UiStrings.Original, UiStrings.Media).map { it.asText() },
                    source.profileTabs(otherKey).map { it.name },
                )
                assertEquals(
                    listOf(UiStrings.Posts, UiStrings.PostsWithReplies, UiStrings.Original, UiStrings.Media).map { it.asText() },
                    guest.profileTabs(otherKey).map { it.name },
                )

                // Transient 5xx propagates so cached profile tabs are not overwritten offline/on server outage
                featuredTagsStatus = HttpStatusCode.InternalServerError
                featuredTagsBody = """{"error":"Server error"}"""
                assertFailsWith<MastodonException> { source.profileTabs(otherKey) }
                assertFailsWith<MastodonException> { guest.profileTabs(otherKey) }
            }
        }

    @Test
    fun pleromaExposesPublicOtherUserFavouritesFeaturedTagsAndValidatesCachedTabs() =
        runTest {
            var accountBody = """{"id":"2","username":"bob","acct":"bob","pleroma":{"hide_favorites":false}}"""
            var featuredTagsBody = "[]"
            val requestedUrls = mutableListOf<Url>()
            val engine =
                MockEngine { request ->
                    requestedUrls += request.url
                    when (request.url.encodedPath) {
                        "/api/v1/accounts/2" -> {
                            respond(
                                content = accountBody,
                                status = HttpStatusCode.OK,
                                headers = headersOf(HttpHeaders.ContentType, "application/json"),
                            )
                        }

                        "/api/v1/accounts/1/featured_tags",
                        "/api/v1/accounts/2/featured_tags",
                        -> {
                            respond(
                                content = featuredTagsBody,
                                status = HttpStatusCode.OK,
                                headers = headersOf(HttpHeaders.ContentType, "application/json"),
                            )
                        }

                        "/api/v1/pleroma/accounts/2/favourites" -> {
                            respond(
                                content = "[]",
                                status = HttpStatusCode.OK,
                                headers = headersOf(HttpHeaders.ContentType, "application/json"),
                            )
                        }

                        else -> {
                            error("Unexpected request: ${request.url}")
                        }
                    }
                }

            newClient(engine).use { client ->
                val ktorfit = newKtorfit(client)
                val source =
                    PleromaDataSource(
                        accountKey = accountKey,
                        instance = host,
                        credentialFlow = flowOf(MastodonCredential(instance = host, accessToken = "token")),
                        timelineResources = ktorfit.createTimelineResources(),
                        lookupResources = ktorfit.createLookupResources(),
                    )

                // Self profile skips lookupUser and exposes Favourite + Bookmark
                val ownTabs = source.profileTabs(accountKey)
                assertEquals(listOf("/api/v1/accounts/1/featured_tags"), requestedUrls.map { it.encodedPath })
                assertEquals(
                    listOf(
                        UiStrings.Posts,
                        UiStrings.PostsWithReplies,
                        UiStrings.Original,
                        UiStrings.Media,
                        UiStrings.Favourite,
                        UiStrings.Bookmark,
                    ).map { it.asText() },
                    ownTabs.map { it.name },
                )
                val ownCached = ownTabs.map { it.toCached() }
                assertEquals(ownCached, source.restoreProfileTabs(accountKey, ownCached)?.map { it.toCached() })
                assertNull(source.restoreProfileTabs(accountKey, ownCached.dropLast(1)))

                // Other user with hide_favorites = false and featured tags exposes both Hashtags and Favourite
                featuredTagsBody = """[{"id":"1","name":"fediverse"}]"""
                val publicFavTabs = source.profileTabs(otherKey)
                assertEquals(
                    listOf(
                        UiStrings.Posts,
                        UiStrings.PostsWithReplies,
                        UiStrings.Original,
                        UiStrings.Media,
                        UiStrings.Hashtags,
                        UiStrings.Favourite,
                    ).map { it.asText() },
                    publicFavTabs.map { it.name },
                )
                assertEquals(
                    PleromaUserFavouriteTimelineRemoteMediator.pagingKey(otherKey, accountKey),
                    publicFavTabs.last().id,
                )

                requestedUrls.clear()
                publicFavTabs.last().loader.load(20, PagingRequest.Refresh)
                publicFavTabs.last().loader.load(20, PagingRequest.Append("10"))
                publicFavTabs.last().loader.load(20, PagingRequest.Prepend("20"))
                assertEquals(
                    listOf(
                        "/api/v1/pleroma/accounts/2/favourites" to (null to null),
                        "/api/v1/pleroma/accounts/2/favourites" to ("10" to null),
                        "/api/v1/pleroma/accounts/2/favourites" to (null to "20"),
                    ),
                    requestedUrls.map { it.encodedPath to (it.parameters["max_id"] to it.parameters["min_id"]) },
                )

                val publicCached = publicFavTabs.map { it.toCached() }
                assertEquals(publicCached, source.restoreProfileTabs(otherKey, publicCached)?.map { it.toCached() })
                val withoutDynamicCached = publicCached.dropLast(2)
                assertEquals(withoutDynamicCached, source.restoreProfileTabs(otherKey, withoutDynamicCached)?.map { it.toCached() })
                assertNull(source.restoreProfileTabs(otherKey, withoutDynamicCached + CachedProfileTab("bookmark_$accountKey")))
                assertNull(
                    source.restoreProfileTabs(
                        otherKey,
                        withoutDynamicCached.dropLast(1) + withoutDynamicCached.last().copy(displayType = ProfileTab.DisplayType.Timeline),
                    ),
                )

                // Other user with hide_favorites = true and no featured tags omits both
                featuredTagsBody = "[]"
                accountBody = """{"id":"2","username":"bob","acct":"bob","pleroma":{"hide_favorites":true}}"""
                assertEquals(
                    listOf(UiStrings.Posts, UiStrings.PostsWithReplies, UiStrings.Original, UiStrings.Media).map { it.asText() },
                    source.profileTabs(otherKey).map { it.name },
                )

                // Missing pleroma extension omits Favourite tab
                accountBody = """{"id":"2","username":"bob","acct":"bob"}"""
                assertEquals(
                    listOf(UiStrings.Posts, UiStrings.PostsWithReplies, UiStrings.Original, UiStrings.Media).map { it.asText() },
                    source.profileTabs(otherKey).map { it.name },
                )
            }
        }

    private fun newClient(engine: MockEngine): HttpClient =
        HttpClient(engine) {
            expectSuccess = true
            install(ContentNegotiation) {
                json(JSON)
            }
            installMastodonErrorHandler()
        }

    private fun newKtorfit(client: HttpClient) =
        ktorfit {
            baseUrl("https://$host/")
            httpClient(client)
            converterFactories(
                ResponseConverterFactory(),
                MastodonPagingConverterFactory(),
            )
        }
}
