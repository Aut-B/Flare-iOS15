package dev.dimension.flare.data.datasource.bluesky

import app.bsky.feed.SearchPostsSort
import dev.dimension.flare.data.datasource.microblog.SearchTabKind
import dev.dimension.flare.data.datasource.microblog.paging.CacheableRemoteLoader
import dev.dimension.flare.data.datasource.microblog.paging.PagingRequest
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.model.UiStrings
import dev.dimension.flare.ui.model.asText
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runTest
import sh.christian.ozone.XrpcBlueskyApi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class BlueskySearchTabsTest {
    private val accountKey = MicroBlogKey("did:plc:me", "bsky.social")

    @Test
    fun searchTabsReturnTopLatestAndUsersWithDistinctSortValuesAndPagingKeys() =
        runTest {
            val source =
                BlueskyDataSource(
                    accountKey = accountKey,
                    credentialFlow = emptyFlow(),
                    updateCredential = {},
                )

            assertEquals(listOf("top", "latest", "users"), source.searchTabs("").map { it.id })

            val tabs = source.searchTabs("atproto")
            assertEquals(listOf("top", "latest", "users"), tabs.map { it.id })
            assertEquals(
                listOf(SearchTabKind.Timeline, SearchTabKind.Timeline, SearchTabKind.Users),
                tabs.map { it.kind },
            )
            assertEquals(
                listOf(UiStrings.Top, UiStrings.Latest, UiStrings.Users).map { it.asText() },
                tabs.map { it.title },
            )

            val topLoader = assertIs<CacheableRemoteLoader<*>>(tabs[0].timelineLoader!!.invoke(null))
            val latestLoader = assertIs<CacheableRemoteLoader<*>>(tabs[1].timelineLoader!!.invoke(null))
            assertNotEquals(topLoader.pagingKey, latestLoader.pagingKey)
            assertTrue(topLoader.pagingKey.contains("top"))
            assertTrue(latestLoader.pagingKey.contains("latest"))

            val capturedSorts = mutableListOf<String?>()
            val engine =
                MockEngine { request ->
                    capturedSorts += request.url.parameters["sort"]
                    respond(
                        """{"posts":[],"cursor":"c1"}""",
                        HttpStatusCode.OK,
                        headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                }
            HttpClient(engine).use { client ->
                val api = XrpcBlueskyApi(client)
                SearchStatusRemoteMediator(
                    getService = { api },
                    accountKey = accountKey,
                    query = "atproto",
                    sort = SearchPostsSort.Top,
                ).also {
                    it.load(20, PagingRequest.Refresh)
                    it.load(20, PagingRequest.Append("c1"))
                }
                SearchStatusRemoteMediator(
                    getService = { api },
                    accountKey = accountKey,
                    query = "atproto",
                    sort = SearchPostsSort.Latest,
                ).also {
                    it.load(20, PagingRequest.Refresh)
                    it.load(20, PagingRequest.Append("c1"))
                }
            }
            assertEquals(listOf<String?>("top", "top", "latest", "latest"), capturedSorts)
        }
}
