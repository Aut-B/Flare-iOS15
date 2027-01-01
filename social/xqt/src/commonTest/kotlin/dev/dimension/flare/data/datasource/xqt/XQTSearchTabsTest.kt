package dev.dimension.flare.data.datasource.xqt

import de.jensklingenberg.ktorfit.converter.ResponseConverterFactory
import de.jensklingenberg.ktorfit.ktorfit
import dev.dimension.flare.data.datasource.microblog.SearchSuggestions
import dev.dimension.flare.data.datasource.microblog.SearchTabKind
import dev.dimension.flare.data.datasource.microblog.paging.CacheableRemoteLoader
import dev.dimension.flare.data.datasource.microblog.paging.PagingRequest
import dev.dimension.flare.data.network.nullableFallbackJson
import dev.dimension.flare.data.network.xqt.XQT_JSON
import dev.dimension.flare.data.network.xqt.api.V11GetApi
import dev.dimension.flare.data.network.xqt.api.createTweetApi
import dev.dimension.flare.data.network.xqt.api.createV11GetApi
import dev.dimension.flare.data.network.xqt.model.SearchTypeaheadResponse
import dev.dimension.flare.data.platform.XQTCredential
import dev.dimension.flare.data.platform.XQT_PLATFORM_ID
import dev.dimension.flare.data.repository.LoginExpiredException
import dev.dimension.flare.model.AccountType
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.model.ClickEvent
import dev.dimension.flare.ui.model.UiHashtag
import dev.dimension.flare.ui.model.UiStrings
import dev.dimension.flare.ui.model.asText
import dev.dimension.flare.ui.model.mapper.XqtRenderTestModule
import dev.dimension.flare.ui.route.DeeplinkRoute
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlinx.io.IOException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.plugin.module.dsl.modules
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class XQTSearchTabsTest {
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
    fun searchTabsExposeTopLatestUsersAndMediaWithDistinctPagingKeysAndProducts() =
        runTest {
            val source =
                XQTDataSource(
                    accountKey = accountKey,
                    sourceCredentialFlow = flowOf(XQTCredential(chocolate = "")),
                )

            val emptyTabs = source.searchTabs("")
            assertEquals(listOf("top", "latest", "users", "media"), emptyTabs.map { it.id })

            val tabs = source.searchTabs("swift")
            assertEquals(
                listOf("top", "latest", "users", "media"),
                tabs.map { it.id },
            )
            assertEquals(
                listOf(SearchTabKind.Timeline, SearchTabKind.Timeline, SearchTabKind.Users, SearchTabKind.Gallery),
                tabs.map { it.kind },
            )
            assertEquals(
                listOf(UiStrings.Top, UiStrings.Latest, UiStrings.Users, UiStrings.Media).map { it.asText() },
                tabs.map { it.title },
            )

            val topLoader = assertIs<CacheableRemoteLoader<*>>(tabs[0].timelineLoader!!.invoke(null))
            val latestLoader = assertIs<CacheableRemoteLoader<*>>(tabs[1].timelineLoader!!.invoke(null))
            val mediaLoader = assertIs<CacheableRemoteLoader<*>>(tabs[3].timelineLoader!!.invoke(null))

            assertEquals(3, setOf(topLoader.pagingKey, latestLoader.pagingKey, mediaLoader.pagingKey).size)
            assertTrue(topLoader.pagingKey.contains("Top"))
            assertTrue(latestLoader.pagingKey.contains("Latest"))
            assertTrue(mediaLoader.pagingKey.contains("Media"))

            val requestedProducts = mutableListOf<String>()
            val engine =
                MockEngine { request ->
                    val variables = request.url.parameters["variables"].orEmpty()
                    requestedProducts +=
                        Json
                            .parseToJsonElement(variables)
                            .jsonObject
                            .getValue("product")
                            .jsonPrimitive
                            .content
                    respond(
                        """{"data":{"search_by_raw_query":{"search_timeline":{"timeline":{"instructions":[]}}}}}""",
                        HttpStatusCode.OK,
                        headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                }
            HttpClient(engine) { install(ContentNegotiation) { nullableFallbackJson(XQT_JSON) } }.use { client ->
                val tweetApi =
                    ktorfit {
                        baseUrl("https://example.com/")
                        httpClient(client)
                        converterFactories(ResponseConverterFactory())
                    }.createTweetApi()

                SearchStatusPagingSource(tweetApi, accountKey, "swift", product = "Top").load(20, PagingRequest.Refresh)
                SearchStatusPagingSource(tweetApi, accountKey, "swift", product = "Latest").load(20, PagingRequest.Refresh)
                SearchStatusPagingSource(tweetApi, accountKey, "swift", product = "Media").load(20, PagingRequest.Refresh)
            }
            assertEquals(listOf("Top", "Latest", "Media"), requestedProducts)
        }

    @Test
    fun searchSuggestionsParsesUpToFiveUsersAndFiveTopicsFromTypeahead() =
        runTest {
            val usersJson =
                (1..6).joinToString(",") { i ->
                    """
                    {
                      "id": $i,
                      "id_str": "$i",
                      "name": "Mika $i",
                      "screen_name": "mika_$i",
                      "profile_image_url_https": "https://pbs.twimg.com/mika_$i.png",
                      "ext_is_blue_verified": true
                    }
                    """.trimIndent()
                }
            val topicsJson =
                (1..6).joinToString(",") { i ->
                    """{"topic":"mika topic $i"}"""
                }
            val engine =
                MockEngine { request ->
                    assertEquals("/1.1/search/typeahead.json", request.url.encodedPath)
                    assertEquals("mika", request.url.parameters["q"])
                    assertEquals("events,users,topics", request.url.parameters["result_type"])
                    respond(
                        """{"users":[$usersJson],"topics":[$topicsJson]}""",
                        HttpStatusCode.OK,
                        headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                }
            HttpClient(engine) { install(ContentNegotiation) { nullableFallbackJson(XQT_JSON) } }.use { client ->
                val api =
                    ktorfit {
                        baseUrl("https://example.com/")
                        httpClient(client)
                        converterFactories(ResponseConverterFactory())
                    }.createV11GetApi()
                val source =
                    XQTDataSource(
                        accountKey = accountKey,
                        sourceCredentialFlow = flowOf(XQTCredential(chocolate = "")),
                        typeaheadApi = api,
                    )

                val suggestions = assertNotNull(source.searchSuggestions("mika"))
                assertEquals(5, suggestions.users.size)
                assertEquals("mika_1", suggestions.users.first().handle.raw)
                assertEquals(
                    ClickEvent.Deeplink(
                        DeeplinkRoute.Profile.User(
                            accountType = AccountType.Specific(accountKey),
                            userKey = MicroBlogKey("1", accountKey.host),
                        ),
                    ),
                    suggestions.users.first().clickEvent,
                )
                assertEquals(
                    (1..5).map { i ->
                        UiHashtag(
                            hashtag = "mika topic $i",
                            description = null,
                            searchContent = "mika topic $i",
                        )
                    },
                    suggestions.hashtags,
                )
            }
        }

    @Test
    fun typeaheadSkipsNullOrMissingTopicAndUsesDefaultAvatarWhenMissing() =
        runTest {
            val engine =
                MockEngine {
                    respond(
                        """
                        {
                          "users": [
                            {"id": 42, "id_str": "42", "name": "No Avatar", "screen_name": "no_avatar"}
                          ],
                          "topics": [
                            {},
                            {"topic": null},
                            {"topic": "   "},
                            {"topic": "valid topic"}
                          ]
                        }
                        """.trimIndent(),
                        HttpStatusCode.OK,
                        headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                }
            HttpClient(engine) { install(ContentNegotiation) { nullableFallbackJson(XQT_JSON) } }.use { client ->
                val api =
                    ktorfit {
                        baseUrl("https://example.com/")
                        httpClient(client)
                        converterFactories(ResponseConverterFactory())
                    }.createV11GetApi()
                val source =
                    XQTDataSource(
                        accountKey = accountKey,
                        sourceCredentialFlow = flowOf(XQTCredential(chocolate = "")),
                        typeaheadApi = api,
                    )

                val suggestions = assertNotNull(source.searchSuggestions("no_avatar"))
                val user = suggestions.users.single()
                assertEquals("no_avatar", user.handle.raw)
                assertEquals(
                    "https://abs.twimg.com/sticky/default_profile_images/default_profile_normal.png",
                    user.avatar?.url,
                )
                assertEquals(
                    listOf(UiHashtag(hashtag = "valid topic", description = null, searchContent = "valid topic")),
                    suggestions.hashtags,
                )
            }
        }

    @Test
    fun typeaheadFailureOrEmptyReturnsEmptyNonNullSuggestions() =
        runTest {
            val failures =
                listOf<suspend () -> de.jensklingenberg.ktorfit.Response<SearchTypeaheadResponse>>(
                    { throw LoginExpiredException(accountKey, XQT_PLATFORM_ID) },
                    { throw IOException("network down") },
                )
            for (fail in failures) {
                val api =
                    object : V11GetApi by failingV11GetApi() {
                        override suspend fun getSearchTypeahead(
                            includeExtIsBlueVerified: Int,
                            includeExtVerifiedType: Int,
                            includeExtProfileImageShape: Int,
                            q: String,
                            src: String,
                            resultType: String,
                        ) = fail()
                    }
                val source =
                    XQTDataSource(
                        accountKey = accountKey,
                        sourceCredentialFlow = flowOf(XQTCredential(chocolate = "")),
                        typeaheadApi = api,
                    )
                val result = source.searchSuggestions("mika")
                assertEquals(SearchSuggestions(), assertNotNull(result))
            }

            // HTTP 403 and empty 200 payload also return non-null empty SearchSuggestions()
            for ((status, payload) in listOf(
                HttpStatusCode.Forbidden to """{"errors":[{"code":215,"message":"Bad Authentication data."}]}""",
                HttpStatusCode.InternalServerError to """{"error":"server error"}""",
                HttpStatusCode.OK to """{"users":[],"topics":[]}""",
            )) {
                val engine =
                    MockEngine {
                        respond(
                            payload,
                            status,
                            headersOf(HttpHeaders.ContentType, "application/json"),
                        )
                    }
                HttpClient(engine) { install(ContentNegotiation) { nullableFallbackJson(XQT_JSON) } }.use { client ->
                    val api =
                        ktorfit {
                            baseUrl("https://example.com/")
                            httpClient(client)
                            converterFactories(ResponseConverterFactory())
                        }.createV11GetApi()
                    val source =
                        XQTDataSource(
                            accountKey = accountKey,
                            sourceCredentialFlow = flowOf(XQTCredential(chocolate = "")),
                            typeaheadApi = api,
                        )
                    assertEquals(SearchSuggestions(), assertNotNull(source.searchSuggestions("mika")))
                }
            }

            // CancellationException must be rethrown
            val cancellingApi =
                object : V11GetApi by failingV11GetApi() {
                    override suspend fun getSearchTypeahead(
                        includeExtIsBlueVerified: Int,
                        includeExtVerifiedType: Int,
                        includeExtProfileImageShape: Int,
                        q: String,
                        src: String,
                        resultType: String,
                    ): de.jensklingenberg.ktorfit.Response<SearchTypeaheadResponse> = throw CancellationException("cancelled")
                }
            val cancellingSource =
                XQTDataSource(
                    accountKey = accountKey,
                    sourceCredentialFlow = flowOf(XQTCredential(chocolate = "")),
                    typeaheadApi = cancellingApi,
                )
            assertFailsWith<CancellationException> {
                cancellingSource.searchSuggestions("mika")
            }
        }

    private fun failingV11GetApi(): V11GetApi =
        ktorfit {
            baseUrl("https://example.com/")
            httpClient(HttpClient(MockEngine { error("unexpected request") }))
            converterFactories(ResponseConverterFactory())
        }.createV11GetApi()
}
