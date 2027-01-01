package dev.dimension.flare.data.datasource.mastodon

import dev.dimension.flare.data.datasource.guest.mastodon.GuestMastodonDataSource
import dev.dimension.flare.data.datasource.microblog.SearchSuggestions
import dev.dimension.flare.data.datasource.microblog.SearchTabKind
import dev.dimension.flare.data.datasource.microblog.paging.PagingRequest
import dev.dimension.flare.data.network.mastodon.api.SearchResources
import dev.dimension.flare.data.network.mastodon.api.model.Account
import dev.dimension.flare.data.network.mastodon.api.model.Hashtag
import dev.dimension.flare.data.network.mastodon.api.model.SearchResult
import dev.dimension.flare.data.platform.MastodonCredential
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.model.UiHashtag
import dev.dimension.flare.ui.model.UiStrings
import dev.dimension.flare.ui.model.asText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class MastodonSearchTabsTest {
    private val host = "example.social"
    private val accountKey = MicroBlogKey("me", host)

    @Test
    fun authenticatedAndGuestDataSourcesExposePostsUsersAndHashtagsTabs() =
        runTest {
            val calls = mutableListOf<SearchCall>()
            val fakeSearch =
                FakeSearchResources { call ->
                    calls += call
                    SearchResult(
                        hashtags = listOf(Hashtag(name = "fediverse"), Hashtag(name = "")),
                    )
                }
            val authSource =
                MastodonDataSource(
                    accountKey = accountKey,
                    instance = host,
                    credentialFlow = flowOf(MastodonCredential(instance = host, accessToken = "token")),
                    searchResources = fakeSearch,
                )
            val guestSource =
                GuestMastodonDataSource(
                    host = host,
                    locale = "en",
                    searchResources = fakeSearch,
                )

            for (source in listOf(authSource, guestSource)) {
                assertEquals(listOf("posts", "users", "hashtags"), source.searchTabs("").map { it.id })
                val tabs = source.searchTabs("fedi")
                assertEquals(listOf("posts", "users", "hashtags"), tabs.map { it.id })
                assertEquals(
                    listOf(SearchTabKind.Timeline, SearchTabKind.Users, SearchTabKind.Hashtags),
                    tabs.map { it.kind },
                )
                assertEquals(
                    listOf(UiStrings.Posts, UiStrings.Users, UiStrings.Hashtags).map { it.asText() },
                    tabs.map { it.title },
                )

                val page = tabs[2].hashtagLoader!!.invoke(null).load(20, PagingRequest.Refresh)
                assertEquals(
                    listOf(UiHashtag(hashtag = "fediverse", description = null, searchContent = "#fediverse")),
                    page.data,
                )
                assertNull(page.nextKey)
            }

            assertEquals(
                listOf(
                    SearchCall(query = "fedi", type = "hashtags", limit = 20, offset = 0),
                    SearchCall(query = "fedi", type = "hashtags", limit = 20, offset = 0),
                ),
                calls,
            )
        }

    @Test
    fun searchSuggestionsCallsSearchV2OnceWithoutTypeAndReturnsUsersAndHashtags() =
        runTest {
            val calls = mutableListOf<SearchCall>()
            var failure: Throwable? = null
            val fakeSearch =
                FakeSearchResources { call ->
                    calls += call
                    failure?.let { throw it }
                    SearchResult(
                        accounts = (1..6).map { i -> Account(id = "$i", username = "user$i", acct = "user$i") },
                        hashtags = (1..6).map { i -> Hashtag(name = "tag$i") },
                    )
                }
            val authSource =
                MastodonDataSource(
                    accountKey = accountKey,
                    instance = host,
                    credentialFlow = flowOf(MastodonCredential(instance = host, accessToken = "token")),
                    searchResources = fakeSearch,
                )
            val guestSource =
                GuestMastodonDataSource(
                    host = host,
                    locale = "en",
                    searchResources = fakeSearch,
                )

            for (source in listOf(authSource, guestSource)) {
                calls.clear()
                failure = null
                val suggestions = assertNotNull(source.searchSuggestions("fedi"))
                assertEquals(listOf(SearchCall(query = "fedi", type = null, limit = 5, offset = null)), calls)
                assertEquals(5, suggestions.users.size)
                assertEquals("user1", suggestions.users.first().handle.raw)
                assertEquals(5, suggestions.hashtags.size)
                assertEquals(
                    UiHashtag(hashtag = "tag1", description = null, searchContent = "#tag1"),
                    suggestions.hashtags.first(),
                )

                failure = IllegalStateException("server error")
                assertEquals(SearchSuggestions(), assertNotNull(source.searchSuggestions("fedi")))

                failure = CancellationException("cancelled")
                assertFailsWith<CancellationException> {
                    source.searchSuggestions("fedi")
                }
            }
        }

    private data class SearchCall(
        val query: String,
        val type: String?,
        val limit: Int?,
        val offset: Int?,
    )

    private class FakeSearchResources(
        private val handler: suspend (SearchCall) -> SearchResult,
    ) : SearchResources {
        override suspend fun searchV2(
            query: String,
            account_id: String?,
            max_id: String?,
            min_id: String?,
            type: String?,
            exclude_unreviewed: Boolean?,
            resolve: Boolean?,
            limit: Int?,
            offset: Int?,
            following: Boolean?,
        ): SearchResult = handler(SearchCall(query = query, type = type, limit = limit, offset = offset))
    }
}
