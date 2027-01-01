package dev.dimension.flare.data.datasource.pixiv

import de.jensklingenberg.ktorfit.converter.ResponseConverterFactory
import de.jensklingenberg.ktorfit.ktorfit
import dev.dimension.flare.data.datasource.microblog.SearchSuggestions
import dev.dimension.flare.data.datasource.microblog.SearchTabKind
import dev.dimension.flare.data.datasource.microblog.paging.CacheableRemoteLoader
import dev.dimension.flare.data.datasource.microblog.paging.PagingRequest
import dev.dimension.flare.data.network.nullableFallbackJson
import dev.dimension.flare.data.network.pixiv.PixivService
import dev.dimension.flare.data.network.pixiv.api.createPixivAppResources
import dev.dimension.flare.data.network.pixiv.api.createPixivAuthResources
import dev.dimension.flare.data.platform.PixivCredential
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.model.UiHashtag
import dev.dimension.flare.ui.model.UiStrings
import dev.dimension.flare.ui.model.asText
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.encodedPath
import io.ktor.http.headersOf
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class PixivSearchTabsTest {
    private val accountKey = MicroBlogKey("100", "pixiv.net")

    @Test
    fun searchTabsExposeIllustsFilterAndRoutePopularByPremiumStatus() =
        runTest {
            val requests = mutableListOf<String>()
            val engine =
                MockEngine { request ->
                    requests += "${request.url.encodedPath}?sort=${request.url.parameters["sort"].orEmpty()}"
                    respond(
                        """{"illusts":[],"next_url":null}""",
                        HttpStatusCode.OK,
                        headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                }
            HttpClient(engine) { install(ContentNegotiation) { nullableFallbackJson() } }.use { client ->
                val service = createService(client)
                val premiumSource =
                    PixivDataSource(
                        accountKey = accountKey,
                        credentialFlow = flowOf(credential(isPremium = true)),
                        updateCredential = {},
                        service = service,
                    )

                assertEquals(listOf("illusts", "users"), premiumSource.searchTabs("").map { it.id })

                val tabs = premiumSource.searchTabs("original")
                assertEquals(listOf("illusts", "users"), tabs.map { it.id })
                assertEquals(listOf(SearchTabKind.Gallery, SearchTabKind.Users), tabs.map { it.kind })
                val filter = assertNotNull(tabs[0].filter)
                assertEquals(listOf("date_desc", "popular", "date_asc"), filter.options.map { it.id })
                assertEquals(
                    listOf(UiStrings.Latest, UiStrings.Popular, UiStrings.Oldest).map { it.asText() },
                    filter.options.map { it.title },
                )
                assertEquals("date_desc", filter.defaultOptionId)

                val dateDescLoader = tabs[0].timelineLoader!!.invoke("date_desc") as CacheableRemoteLoader<*>
                val popularLoader = tabs[0].timelineLoader!!.invoke("popular") as CacheableRemoteLoader<*>
                val dateAscLoader = tabs[0].timelineLoader!!.invoke("date_asc") as CacheableRemoteLoader<*>
                assertEquals(3, setOf(dateDescLoader.pagingKey, popularLoader.pagingKey, dateAscLoader.pagingKey).size)

                dateDescLoader.load(30, PagingRequest.Refresh)
                popularLoader.load(30, PagingRequest.Refresh)
                dateAscLoader.load(30, PagingRequest.Refresh)

                val freeSource =
                    PixivDataSource(
                        accountKey = accountKey,
                        credentialFlow = flowOf(credential(isPremium = false)),
                        updateCredential = {},
                        service = service,
                    )
                freeSource
                    .searchTabs("original")[0]
                    .timelineLoader!!
                    .invoke("popular")
                    .load(30, PagingRequest.Refresh)

                assertEquals(
                    listOf(
                        "/v1/search/illust?sort=date_desc",
                        "/v1/search/illust?sort=popular_desc",
                        "/v1/search/illust?sort=date_asc",
                        "/v1/search/popular-preview/illust?sort=",
                    ),
                    requests,
                )
            }
        }

    @Test
    fun searchSuggestionsMergesTagsAndUsersWithPartialFailureTolerance() =
        runTest {
            val tagsJson =
                (1..6).joinToString(",") { i ->
                    """{"name":"orig_$i","translated_name":"Original $i"}"""
                }
            val usersJson =
                (1..6).joinToString(",") { i ->
                    """{"user":{"id":$i,"name":"Artist $i","account":"artist_$i"}}"""
                }

            var failTags = false
            var failUsers = false
            val engine =
                MockEngine { request ->
                    when (request.url.encodedPath) {
                        "/v2/search/autocomplete" -> {
                            assertEquals("orig", request.url.parameters["word"])
                            if (failTags) {
                                respond("""{"error":"boom"}""", HttpStatusCode.InternalServerError)
                            } else {
                                respond(
                                    """{"tags":[$tagsJson]}""",
                                    HttpStatusCode.OK,
                                    headersOf(HttpHeaders.ContentType, "application/json"),
                                )
                            }
                        }

                        "/v1/search/user" -> {
                            assertEquals("orig", request.url.parameters["word"])
                            if (failUsers) {
                                respond("""{"error":"boom"}""", HttpStatusCode.InternalServerError)
                            } else {
                                respond(
                                    """{"user_previews":[$usersJson]}""",
                                    HttpStatusCode.OK,
                                    headersOf(HttpHeaders.ContentType, "application/json"),
                                )
                            }
                        }

                        else -> {
                            error("Unexpected path ${request.url.encodedPath}")
                        }
                    }
                }
            HttpClient(engine) { install(ContentNegotiation) { nullableFallbackJson() } }.use { client ->
                val source =
                    PixivDataSource(
                        accountKey = accountKey,
                        credentialFlow = flowOf(credential(isPremium = false)),
                        updateCredential = {},
                        service = createService(client),
                    )

                val both = assertNotNull(source.searchSuggestions("orig"))
                assertEquals(5, both.hashtags.size)
                assertEquals(5, both.users.size)
                assertEquals(
                    UiHashtag(hashtag = "orig_1", description = "Original 1", searchContent = "orig_1"),
                    both.hashtags.first(),
                )
                assertEquals("artist_1", both.users.first().handle.raw)

                failTags = true
                failUsers = false
                val usersOnly = assertNotNull(source.searchSuggestions("orig"))
                assertTrue(usersOnly.hashtags.isEmpty())
                assertEquals(5, usersOnly.users.size)

                failTags = false
                failUsers = true
                val tagsOnly = assertNotNull(source.searchSuggestions("orig"))
                assertEquals(5, tagsOnly.hashtags.size)
                assertTrue(tagsOnly.users.isEmpty())

                failTags = true
                failUsers = true
                assertEquals(SearchSuggestions(), assertNotNull(source.searchSuggestions("orig")))
            }
        }

    private fun createService(client: HttpClient): PixivService {
        val api =
            ktorfit {
                baseUrl("https://example.com/")
                httpClient(client)
                converterFactories(ResponseConverterFactory())
            }
        return PixivService(api.createPixivAuthResources(), api.createPixivAppResources(), client)
    }

    private fun credential(isPremium: Boolean) =
        PixivCredential(
            accessToken = "token",
            refreshToken = "refresh",
            expiresAtEpochSeconds = Long.MAX_VALUE,
            userId = 100L,
            userName = "tester",
            userAccount = "tester",
            userIsPremium = isPremium,
        )
}
