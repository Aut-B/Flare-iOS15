package dev.dimension.flare.data.datasource.vvo

import dev.dimension.flare.data.datasource.microblog.SearchTabKind
import dev.dimension.flare.data.datasource.microblog.paging.CacheableRemoteLoader
import dev.dimension.flare.data.datasource.microblog.paging.PagingRequest
import dev.dimension.flare.data.platform.VVoCredential
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.model.UiStrings
import dev.dimension.flare.ui.model.asText
import dev.dimension.flare.ui.model.mapper.VvoRenderTestModule
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.plugin.module.dsl.modules
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals

class VVOSearchTabsTest {
    private val accountKey = MicroBlogKey("reader", "m.weibo.cn")

    @BeforeTest
    fun setup() {
        startKoin { modules(VvoRenderTestModule::class) }
    }

    @AfterTest
    fun tearDown() {
        stopKoin()
    }

    @Test
    fun searchTabsUseDistinctTypesAndPagingKeysAndDisableRemoteSuggestions() =
        runTest {
            val containerIds = mutableListOf<String?>()
            val source =
                VVODataSource(
                    accountKey = accountKey,
                    credentialFlow = flowOf(VVoCredential("MLOGIN=1; SUB=test")),
                    httpClientFactory = { config ->
                        HttpClient(
                            MockEngine { request ->
                                val body =
                                    when (request.url.encodedPath) {
                                        "/api/config" -> {
                                            """{"ok":1,"data":{"login":true}}"""
                                        }

                                        "/api/container/getIndex" -> {
                                            containerIds += request.url.parameters["containerid"]
                                            """{"ok":1,"data":{"cards":[]}}"""
                                        }

                                        else -> {
                                            error("Unexpected path ${request.url.encodedPath}")
                                        }
                                    }
                                respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
                            },
                            config,
                        )
                    },
                )

            assertFalse(source.supportsRemoteSearchSuggestions)
            assertEquals(listOf("all", "realtime", "users"), source.searchTabs("").map { it.id })

            val tabs = source.searchTabs("weibo")
            assertEquals(listOf("all", "realtime", "users"), tabs.map { it.id })
            assertEquals(
                listOf(SearchTabKind.Timeline, SearchTabKind.Timeline, SearchTabKind.Users),
                tabs.map { it.kind },
            )
            assertEquals(
                listOf(UiStrings.Top, UiStrings.Realtime, UiStrings.Users).map { it.asText() },
                tabs.map { it.title },
            )

            val allLoader = assertIs<CacheableRemoteLoader<*>>(tabs[0].timelineLoader!!.invoke(null))
            val realtimeLoader = assertIs<CacheableRemoteLoader<*>>(tabs[1].timelineLoader!!.invoke(null))
            assertNotEquals(allLoader.pagingKey, realtimeLoader.pagingKey)

            allLoader.load(20, PagingRequest.Refresh)
            realtimeLoader.load(20, PagingRequest.Refresh)
            tabs[2].userLoader!!.invoke(null).load(20, PagingRequest.Refresh)

            assertEquals(
                listOf<String?>(
                    "100103type=1&q=weibo&t=",
                    "100103type=61&q=weibo&t=",
                    "100103type=3&q=weibo&t=",
                ),
                containerIds,
            )
        }
}
