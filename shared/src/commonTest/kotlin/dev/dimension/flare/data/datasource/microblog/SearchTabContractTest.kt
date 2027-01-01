package dev.dimension.flare.data.datasource.microblog

import dev.dimension.flare.data.datasource.microblog.paging.RemoteLoader
import dev.dimension.flare.data.datasource.microblog.paging.notSupported
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.model.UiHashtag
import dev.dimension.flare.ui.model.UiProfile
import dev.dimension.flare.ui.model.UiStrings
import dev.dimension.flare.ui.model.UiTimelineV2
import dev.dimension.flare.ui.model.asText
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SearchTabContractTest {
    @Test
    fun defaultSearchTabsFollowSearchOperations() {
        val postsAndUsers = FakeSearchDataSource(setOf(SearchOperation.Posts, SearchOperation.Profiles))
        assertEquals(
            listOf("posts" to SearchTabKind.Timeline, "users" to SearchTabKind.Users),
            postsAndUsers.searchTabs("kotlin").map { it.id to it.kind },
        )
        assertEquals(
            listOf(UiStrings.Posts.asText(), UiStrings.Users.asText()),
            postsAndUsers.searchTabs("kotlin").map { it.title },
        )

        val profilesOnly = FakeSearchDataSource(setOf(SearchOperation.Profiles))
        assertEquals(
            listOf("users" to SearchTabKind.Users),
            profilesOnly.searchTabs("kotlin").map { it.id to it.kind },
        )

        val discoverOnly = FakeSearchDataSource(setOf(SearchOperation.DiscoverHashtags))
        assertTrue(discoverOnly.searchTabs("kotlin").isEmpty())
        assertFalse(discoverOnly.capabilities.search!!.canSearch)
    }

    @Test
    fun capabilityCanSearchReflectsCustomDeclaredTabs() {
        val customHashtagsOnly =
            FakeSearchDataSource(
                ops = setOf(SearchOperation.DiscoverHashtags),
                customTabs = persistentListOf(SearchTab.hashtags(id = "tags", title = UiStrings.Hashtags.asText()) { notSupported() }),
            )
        assertTrue(customHashtagsOnly.capabilities.search!!.canSearch)
        assertEquals(listOf("tags"), customHashtagsOnly.capabilities.search!!.searchTabs("q").map { it.id })
        assertTrue(customHashtagsOnly.capabilities.search!!.supportsRemoteSuggestions)

        val tabsWithoutOps =
            FakeSearchDataSource(
                ops = emptySet(),
                customTabs = persistentListOf(SearchTab.hashtags(id = "tags", title = UiStrings.Hashtags.asText()) { notSupported() }),
            )
        assertNotNull(tabsWithoutOps.capabilities.search)
        assertTrue(tabsWithoutOps.capabilities.search!!.canSearch)

        assertFalse(UnavailableMicroblogDataSource.searchTabs("q").isNotEmpty())
        assertFalse(UnavailableMicroblogDataSource.supportsRemoteSearchSuggestions)
        assertNull(UnavailableMicroblogDataSource.capabilities.search)
    }

    @Test
    fun defaultSuggestionsAreSupportedAndReturnNull() =
        runTest {
            val dataSource = FakeSearchDataSource(setOf(SearchOperation.Posts))
            assertTrue(dataSource.supportsRemoteSearchSuggestions)
            assertNull(dataSource.searchSuggestions("kotlin"))
            assertNull(dataSource.capabilities.search!!.searchSuggestions("kotlin"))
            assertEquals(SearchSuggestions(), SearchSuggestions(persistentListOf(), persistentListOf()))
        }

    @Test
    fun factoryBuildersBindMatchingLoaderOnly() {
        val filter =
            SearchTabFilter(
                options =
                    persistentListOf(
                        SearchTabFilterOption(id = "top", title = UiStrings.Top.asText()),
                        SearchTabFilterOption(id = "latest", title = UiStrings.Latest.asText()),
                    ),
                defaultOptionId = "top",
            )

        val timeline = SearchTab.timeline(id = "posts", title = UiStrings.Posts.asText(), filter = filter) { notSupported() }
        assertEquals(SearchTabKind.Timeline, timeline.kind)
        assertEquals(filter, timeline.filter)
        assertNotNull(timeline.timelineLoader)
        assertNull(timeline.userLoader)
        assertNull(timeline.hashtagLoader)

        val gallery = SearchTab.gallery(id = "media", title = UiStrings.Media.asText()) { notSupported() }
        assertEquals(SearchTabKind.Gallery, gallery.kind)
        assertNull(gallery.filter)
        assertNotNull(gallery.timelineLoader)
        assertNull(gallery.userLoader)
        assertNull(gallery.hashtagLoader)

        val users = SearchTab.users(id = "users", title = UiStrings.Users.asText()) { notSupported() }
        assertEquals(SearchTabKind.Users, users.kind)
        assertNull(users.timelineLoader)
        assertNotNull(users.userLoader)
        assertNull(users.hashtagLoader)

        val hashtags = SearchTab.hashtags(id = "hashtags", title = UiStrings.Hashtags.asText()) { notSupported() }
        assertEquals(SearchTabKind.Hashtags, hashtags.kind)
        assertNull(hashtags.timelineLoader)
        assertNull(hashtags.userLoader)
        assertNotNull(hashtags.hashtagLoader)
    }

    @Test
    fun defaultSearchTabLoadersForwardQueryToSearchStatusAndSearchUser() {
        val dataSource = FakeSearchDataSource(setOf(SearchOperation.Posts, SearchOperation.Profiles))
        val tabs = dataSource.searchTabs("compose")

        tabs.first { it.id == "posts" }.timelineLoader?.invoke(null)
        tabs.first { it.id == "users" }.userLoader?.invoke(null)

        assertEquals(listOf("compose"), dataSource.statusQueries)
        assertEquals(listOf("compose"), dataSource.userQueries)
    }
}

private class FakeSearchDataSource(
    private val ops: Set<SearchOperation>,
    private val customTabs: ImmutableList<SearchTab>? = null,
) : MicroblogDataSource {
    val statusQueries = mutableListOf<String>()
    val userQueries = mutableListOf<String>()

    override val searchOperations: Set<SearchOperation>
        get() = ops

    override fun searchTabs(query: String): ImmutableList<SearchTab> = customTabs ?: super.searchTabs(query)

    override fun homeTimeline(): RemoteLoader<UiTimelineV2> = notSupported()

    override fun userTimeline(
        userKey: MicroBlogKey,
        mediaOnly: Boolean,
    ): RemoteLoader<UiTimelineV2> = notSupported()

    override fun context(statusKey: MicroBlogKey): RemoteLoader<UiTimelineV2> = notSupported()

    override fun searchStatus(query: String): RemoteLoader<UiTimelineV2> {
        statusQueries += query
        return notSupported()
    }

    override fun searchUser(query: String): RemoteLoader<UiProfile> {
        userQueries += query
        return notSupported()
    }

    override fun discoverUsers(): RemoteLoader<UiProfile> = notSupported()

    override fun discoverStatuses(): RemoteLoader<UiTimelineV2> = notSupported()

    override fun discoverHashtags(): RemoteLoader<UiHashtag> = notSupported()

    override fun following(userKey: MicroBlogKey): RemoteLoader<UiProfile> = notSupported()

    override fun fans(userKey: MicroBlogKey): RemoteLoader<UiProfile> = notSupported()

    override suspend fun profileTabs(userKey: MicroBlogKey): ImmutableList<ProfileTab> = persistentListOf()
}
