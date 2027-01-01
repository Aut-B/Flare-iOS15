package dev.dimension.flare.data.datasource.guest.mastodon

import dev.dimension.flare.data.datasource.mastodon.FeaturedTagsLoader
import dev.dimension.flare.data.datasource.mastodon.MASTODON_TAG_PARAM
import dev.dimension.flare.data.datasource.mastodon.MASTODON_USER_ID_PARAM
import dev.dimension.flare.data.datasource.mastodon.MASTODON_USER_TAG_PAGE_ID
import dev.dimension.flare.data.datasource.mastodon.MastodonFansPagingSource
import dev.dimension.flare.data.datasource.mastodon.MastodonFollowingPagingSource
import dev.dimension.flare.data.datasource.mastodon.SearchHashtagPagingSource
import dev.dimension.flare.data.datasource.mastodon.SearchUserPagingSource
import dev.dimension.flare.data.datasource.mastodon.TrendHashtagPagingSource
import dev.dimension.flare.data.datasource.mastodon.isUnsupportedFeaturedTagsError
import dev.dimension.flare.data.datasource.mastodon.loadMastodonSearchSuggestions
import dev.dimension.flare.data.datasource.mastodon.mastodonPostDetailTabs
import dev.dimension.flare.data.datasource.microblog.CachedProfileTab
import dev.dimension.flare.data.datasource.microblog.DatabaseUpdater
import dev.dimension.flare.data.datasource.microblog.MicroblogDataSource
import dev.dimension.flare.data.datasource.microblog.PostDetailTabs
import dev.dimension.flare.data.datasource.microblog.PostEvent
import dev.dimension.flare.data.datasource.microblog.ProfileTab
import dev.dimension.flare.data.datasource.microblog.SearchOperation
import dev.dimension.flare.data.datasource.microblog.SearchSuggestions
import dev.dimension.flare.data.datasource.microblog.SearchTab
import dev.dimension.flare.data.datasource.microblog.datasource.DynamicProfileTabsDataSource
import dev.dimension.flare.data.datasource.microblog.datasource.PostDataSource
import dev.dimension.flare.data.datasource.microblog.datasource.RelationDataSource
import dev.dimension.flare.data.datasource.microblog.datasource.TimelinePageDataSource
import dev.dimension.flare.data.datasource.microblog.datasource.UserDataSource
import dev.dimension.flare.data.datasource.microblog.handler.PostEventHandler
import dev.dimension.flare.data.datasource.microblog.handler.PostHandler
import dev.dimension.flare.data.datasource.microblog.handler.RelationHandler
import dev.dimension.flare.data.datasource.microblog.handler.UserHandler
import dev.dimension.flare.data.datasource.microblog.loader.RelationActionType
import dev.dimension.flare.data.datasource.microblog.paging.RemoteLoader
import dev.dimension.flare.data.datasource.microblog.paging.notSupported
import dev.dimension.flare.data.model.ProxyRef
import dev.dimension.flare.data.network.mastodon.GuestMastodonService
import dev.dimension.flare.data.network.mastodon.api.LookupResources
import dev.dimension.flare.data.network.mastodon.api.SearchResources
import dev.dimension.flare.data.network.mastodon.api.TimelineResources
import dev.dimension.flare.data.platform.MASTODON_PLATFORM_ID
import dev.dimension.flare.model.AccountType
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.model.UiHashtag
import dev.dimension.flare.ui.model.UiProfile
import dev.dimension.flare.ui.model.UiStrings
import dev.dimension.flare.ui.model.UiTimelineV2
import dev.dimension.flare.ui.model.asText
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toPersistentList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

internal class GuestMastodonDataSource(
    private val host: String,
    private val locale: String,
    searchResources: SearchResources? = null,
    timelineResources: TimelineResources? = null,
    lookupResources: LookupResources? = null,
) : MicroblogDataSource,
    DynamicProfileTabsDataSource,
    TimelinePageDataSource,
    UserDataSource,
    RelationDataSource,
    PostDataSource,
    PostEventHandler.Handler {
    override val pluginId: String = MASTODON_PLATFORM_ID
    override val packageHash: String = ""
    override val revision: StateFlow<Long> = MutableStateFlow(0L)

    private val service by lazy {
        GuestMastodonService("https://$host/", locale)
    }
    private val searchResources: SearchResources by lazy { searchResources ?: service }
    private val profileTimelineResources: TimelineResources by lazy { timelineResources ?: service }
    private val profileLookupResources: LookupResources by lazy { lookupResources ?: service }

    private val loader by lazy {
        GuestMastodonLoader(
            host = host,
            service = service,
        )
    }

    override val userHandler by lazy {
        UserHandler(
            proxy = ProxyRef.Global,
            host = host,
            loader = loader,
        )
    }

    override val relationHandler by lazy {
        RelationHandler(
            dataSource = loader,
            accountType = AccountType.GuestHost(host),
        )
    }

    override val postHandler by lazy {
        PostHandler(
            accountType = AccountType.GuestHost(host),
            loader = loader,
        )
    }

    override val postEventHandler by lazy {
        PostEventHandler(
            accountType = AccountType.GuestHost(host),
            handler = this,
        )
    }

    override val supportedRelationTypes: Set<RelationActionType>
        get() = loader.supportedTypes

    override suspend fun handle(
        event: PostEvent,
        updater: DatabaseUpdater,
    ): Unit = throw UnsupportedOperationException("Guest Mastodon data source does not support post events")

    override fun homeTimeline(): RemoteLoader<UiTimelineV2> = GuestTimelinePagingSource(service = service, host = host)

    override fun userTimeline(
        userKey: MicroBlogKey,
        mediaOnly: Boolean,
    ): RemoteLoader<UiTimelineV2> =
        GuestUserTimelinePagingSource(
            service = service,
            host = host,
            userId = userKey.id,
            onlyMedia = mediaOnly,
        )

    override fun context(statusKey: MicroBlogKey): RemoteLoader<UiTimelineV2> =
        GuestStatusDetailPagingSource(
            service = service,
            host = host,
            statusKey = statusKey,
            statusOnly = false,
        )

    override suspend fun postDetailTabs(statusKey: MicroBlogKey): PostDetailTabs =
        mastodonPostDetailTabs(
            service = service,
            host = host,
            statusKey = statusKey,
            accountKey = null,
            repliesLoader = { context(statusKey) },
        )

    override val searchOperations: Set<SearchOperation> = SearchOperation.entries.toSet() - SearchOperation.DiscoverProfiles

    override fun searchTabs(query: String): ImmutableList<SearchTab> =
        persistentListOf(
            SearchTab.timeline(
                id = "posts",
                title = UiStrings.Posts.asText(),
            ) { searchStatus(query) },
            SearchTab.users(
                id = "users",
                title = UiStrings.Users.asText(),
            ) { searchUser(query) },
            SearchTab.hashtags(
                id = "hashtags",
                title = UiStrings.Hashtags.asText(),
            ) {
                SearchHashtagPagingSource(
                    service = searchResources,
                    query = query,
                )
            },
        )

    override suspend fun searchSuggestions(query: String): SearchSuggestions =
        loadMastodonSearchSuggestions(
            service = searchResources,
            query = query,
            host = host,
            accountKey = null,
        )

    override fun searchStatus(query: String): RemoteLoader<UiTimelineV2> =
        GuestSearchStatusPagingSource(
            service = service,
            host = host,
            query = query,
        )

    override fun searchUser(query: String): RemoteLoader<UiProfile> =
        SearchUserPagingSource(
            service = service,
            host = host,
            accountKey = null,
            query = query,
        )

    override fun discoverUsers(): RemoteLoader<UiProfile> = notSupported()

    override fun discoverStatuses(): RemoteLoader<UiTimelineV2> =
        GuestDiscoverStatusPagingSource(
            service = service,
            host = host,
        )

    override fun discoverHashtags(): RemoteLoader<UiHashtag> = TrendHashtagPagingSource(service)

    override fun following(userKey: MicroBlogKey): RemoteLoader<UiProfile> =
        MastodonFollowingPagingSource(
            service = service,
            accountKey = null,
            host = host,
            userKey = userKey,
        )

    override fun fans(userKey: MicroBlogKey): RemoteLoader<UiProfile> =
        MastodonFansPagingSource(
            service = service,
            accountKey = null,
            host = host,
            userKey = userKey,
        )

    override suspend fun profileTabs(userKey: MicroBlogKey): ImmutableList<ProfileTab> {
        val includeFeaturedTags =
            try {
                profileLookupResources.featuredTags(userKey.id).isNotEmpty()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (error.isUnsupportedFeaturedTagsError()) {
                    false
                } else {
                    throw error
                }
            }
        return buildProfileTabs(
            userKey = userKey,
            includeFeaturedTags = includeFeaturedTags,
        )
    }

    override fun profileTabLoader(
        userKey: MicroBlogKey,
        tab: CachedProfileTab,
    ): RemoteLoader<UiTimelineV2>? =
        buildProfileTabs(
            userKey = userKey,
            includeFeaturedTags = true,
        ).firstOrNull { it.toCached() == tab }?.loader

    override fun isValidCachedProfileTabs(
        userKey: MicroBlogKey,
        cached: List<CachedProfileTab>,
    ): Boolean {
        val cachedIds = cached.mapTo(mutableSetOf()) { it.id }
        return buildProfileTabs(
            userKey = userKey,
            includeFeaturedTags = false,
        ).all { it.id in cachedIds }
    }

    override fun timelinePage(
        pageId: String,
        parameters: Map<String, String>,
    ): RemoteLoader<UiTimelineV2> {
        require(pageId == MASTODON_USER_TAG_PAGE_ID) { "Unknown Mastodon timeline page: $pageId" }
        val userId =
            parameters[MASTODON_USER_ID_PARAM]?.takeIf { it.isNotBlank() }
                ?: throw IllegalArgumentException("Missing $MASTODON_USER_ID_PARAM parameter")
        val tag =
            parameters[MASTODON_TAG_PARAM]?.takeIf { it.isNotBlank() }
                ?: throw IllegalArgumentException("Missing $MASTODON_TAG_PARAM parameter")
        return GuestUserTimelinePagingSource(
            service = profileTimelineResources,
            host = host,
            userId = userId,
            withReply = true,
            tagged = tag,
        )
    }

    private fun buildProfileTabs(
        userKey: MicroBlogKey,
        includeFeaturedTags: Boolean,
    ): ImmutableList<ProfileTab> =
        listOfNotNull(
            ProfileTab(
                name = UiStrings.Posts,
                loader =
                    GuestUserTimelinePagingSource(
                        service = profileTimelineResources,
                        host = host,
                        userId = userKey.id,
                        withPinned = true,
                    ),
            ),
            ProfileTab(
                name = UiStrings.PostsWithReplies,
                loader =
                    GuestUserTimelinePagingSource(
                        service = profileTimelineResources,
                        host = host,
                        userId = userKey.id,
                        withReply = true,
                    ),
            ),
            ProfileTab(
                name = UiStrings.Original,
                loader =
                    GuestUserTimelinePagingSource(
                        service = profileTimelineResources,
                        host = host,
                        userId = userKey.id,
                        withPinned = true,
                        excludeReblogs = true,
                    ),
            ),
            ProfileTab(
                name = UiStrings.Media,
                displayType = ProfileTab.DisplayType.Gallery,
                loader =
                    GuestUserTimelinePagingSource(
                        service = profileTimelineResources,
                        host = host,
                        userId = userKey.id,
                        onlyMedia = true,
                    ),
            ),
            if (includeFeaturedTags) {
                ProfileTab(
                    name = UiStrings.Hashtags,
                    loader =
                        FeaturedTagsLoader(
                            lookupResources = profileLookupResources,
                            accountType = AccountType.GuestHost(host),
                            host = host,
                            userKey = userKey,
                        ),
                )
            } else {
                null
            },
        ).toPersistentList()
}
