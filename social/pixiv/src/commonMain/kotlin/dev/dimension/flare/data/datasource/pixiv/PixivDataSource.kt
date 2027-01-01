package dev.dimension.flare.data.datasource.pixiv

import dev.dimension.flare.common.Cacheable
import dev.dimension.flare.data.datasource.microblog.AuthenticatedMicroblogDataSource
import dev.dimension.flare.data.datasource.microblog.CachedProfileTab
import dev.dimension.flare.data.datasource.microblog.DatabaseUpdater
import dev.dimension.flare.data.datasource.microblog.PostEvent
import dev.dimension.flare.data.datasource.microblog.ProfileTab
import dev.dimension.flare.data.datasource.microblog.SearchSuggestions
import dev.dimension.flare.data.datasource.microblog.SearchTab
import dev.dimension.flare.data.datasource.microblog.SearchTabFilter
import dev.dimension.flare.data.datasource.microblog.SearchTabFilterOption
import dev.dimension.flare.data.datasource.microblog.datasource.DynamicProfileTabsDataSource
import dev.dimension.flare.data.datasource.microblog.datasource.GalleryDataSource
import dev.dimension.flare.data.datasource.microblog.datasource.GalleryDetail
import dev.dimension.flare.data.datasource.microblog.datasource.PinnableTimelineTabDataSource
import dev.dimension.flare.data.datasource.microblog.datasource.PinnableTimelineTabSection
import dev.dimension.flare.data.datasource.microblog.datasource.PostDataSource
import dev.dimension.flare.data.datasource.microblog.datasource.RelationDataSource
import dev.dimension.flare.data.datasource.microblog.datasource.TimelineTabConfigurationDataSource
import dev.dimension.flare.data.datasource.microblog.datasource.UserDataSource
import dev.dimension.flare.data.datasource.microblog.handler.PostEventHandler
import dev.dimension.flare.data.datasource.microblog.handler.PostHandler
import dev.dimension.flare.data.datasource.microblog.handler.RelationHandler
import dev.dimension.flare.data.datasource.microblog.handler.UserHandler
import dev.dimension.flare.data.datasource.microblog.loader.RelationActionType
import dev.dimension.flare.data.datasource.microblog.paging.RemoteLoader
import dev.dimension.flare.data.datasource.microblog.paging.ShareRepliesLoader
import dev.dimension.flare.data.datasource.microblog.paging.notSupported
import dev.dimension.flare.data.model.IconType
import dev.dimension.flare.data.model.ProxyRef
import dev.dimension.flare.data.model.tab.ShortcutSpec
import dev.dimension.flare.data.model.tab.TimelineCandidate
import dev.dimension.flare.data.model.tab.TimelineSpec
import dev.dimension.flare.data.network.pixiv.PixivRankingMode
import dev.dimension.flare.data.network.pixiv.PixivRestrict
import dev.dimension.flare.data.network.pixiv.PixivService
import dev.dimension.flare.data.network.pixiv.PixivWorkType
import dev.dimension.flare.data.network.pixiv.model.PixivUserDetailResponse
import dev.dimension.flare.data.platform.CommonTimelineSpecs
import dev.dimension.flare.data.platform.PixivCredential
import dev.dimension.flare.data.platform.PixivPlatformSpec
import dev.dimension.flare.media.UgoiraFrame
import dev.dimension.flare.media.UgoiraMetadata
import dev.dimension.flare.model.AccountType
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.model.UiHashtag
import dev.dimension.flare.ui.model.UiIcon
import dev.dimension.flare.ui.model.UiProfile
import dev.dimension.flare.ui.model.UiStrings
import dev.dimension.flare.ui.model.UiText
import dev.dimension.flare.ui.model.UiTimelineV2
import dev.dimension.flare.ui.model.asText
import dev.dimension.flare.ui.model.contentPostOrNull
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow

private const val MAX_SEARCH_SUGGESTIONS = 5

internal class PixivDataSource(
    override val accountKey: MicroBlogKey,
    private val credentialFlow: Flow<PixivCredential>,
    private val updateCredential: suspend (PixivCredential) -> Unit,
    service: PixivService?,
    private val userDetailProvider: (suspend (Long) -> PixivUserDetailResponse)? = null,
) : AuthenticatedMicroblogDataSource,
    PinnableTimelineTabDataSource,
    TimelineTabConfigurationDataSource,
    UserDataSource,
    DynamicProfileTabsDataSource,
    GalleryDataSource,
    PostDataSource,
    RelationDataSource,
    PostEventHandler.Handler {
    constructor(
        accountKey: MicroBlogKey,
        credentialFlow: Flow<PixivCredential>,
        updateCredential: suspend (PixivCredential) -> Unit,
    ) : this(
        accountKey = accountKey,
        credentialFlow = credentialFlow,
        updateCredential = updateCredential,
        service = null,
    )
    private val service =
        service ?: PixivService(
            accountKey = accountKey,
            credentialFlow = credentialFlow,
            onCredentialRefreshed = updateCredential,
        )
    private val loader by lazy {
        PixivLoader(
            accountKey = accountKey,
            service = this.service,
            credentialFlow = credentialFlow,
        )
    }

    override val userHandler by lazy {
        UserHandler(
            proxy = ProxyRef.forAccount(accountKey),
            host = accountKey.host,
            loader = loader,
        )
    }

    override val postHandler by lazy {
        PostHandler(
            accountType = AccountType.Specific(accountKey),
            loader = loader,
        )
    }

    override val postEventHandler by lazy {
        PostEventHandler(
            accountType = AccountType.Specific(accountKey),
            handler = this,
        )
    }

    override val relationHandler by lazy {
        RelationHandler(
            accountType = AccountType.Specific(accountKey),
            dataSource = loader,
        )
    }

    override val supportedRelationTypes: Set<RelationActionType> = loader.supportedTypes

    override val pinnableTimelineTabs: List<PinnableTimelineTabSection> = emptyList()

    override val defaultTabs: ImmutableList<TimelineCandidate<*>> by lazy {
        persistentListOf(
            CommonTimelineSpecs.home.galleryCandidate(
                data = TimelineSpec.AccountBasedData(accountKey),
                icon = IconType.FavIcon("https://pixiv.net/"),
                title = UiText.Raw("pixiv"),
            ),
        )
    }

    override val builtInTimelineTabs: ImmutableList<TimelineCandidate<*>> by lazy {
        persistentListOf(
            CommonTimelineSpecs.home.galleryCandidate(
                data = TimelineSpec.AccountBasedData(accountKey),
                icon = IconType.Material(UiIcon.Pixiv),
            ),
            CommonTimelineSpecs.discover.galleryCandidate(
                data = TimelineSpec.AccountBasedData(accountKey),
                icon = IconType.Material(UiIcon.Pixiv),
            ),
            PixivPlatformSpec.followingTimelineSpec.galleryCandidate(
                data = TimelineSpec.AccountBasedData(accountKey),
            ),
            PixivPlatformSpec.privateFollowingTimelineSpec.galleryCandidate(
                data = TimelineSpec.AccountBasedData(accountKey),
            ),
            PixivPlatformSpec.bookmarkTimelineSpec.galleryCandidate(
                data = TimelineSpec.AccountBasedData(accountKey),
            ),
            PixivPlatformSpec.privateBookmarkTimelineSpec.galleryCandidate(
                data = TimelineSpec.AccountBasedData(accountKey),
            ),
            PixivPlatformSpec.rankingWeekTimelineSpec.galleryCandidate(
                data = TimelineSpec.AccountBasedData(accountKey),
            ),
            PixivPlatformSpec.rankingMonthTimelineSpec.galleryCandidate(
                data = TimelineSpec.AccountBasedData(accountKey),
            ),
            PixivPlatformSpec.rankingDayMaleTimelineSpec.galleryCandidate(
                data = TimelineSpec.AccountBasedData(accountKey),
            ),
            PixivPlatformSpec.rankingDayFemaleTimelineSpec.galleryCandidate(
                data = TimelineSpec.AccountBasedData(accountKey),
            ),
            PixivPlatformSpec.rankingWeekOriginalTimelineSpec.galleryCandidate(
                data = TimelineSpec.AccountBasedData(accountKey),
            ),
            PixivPlatformSpec.rankingWeekRookieTimelineSpec.galleryCandidate(
                data = TimelineSpec.AccountBasedData(accountKey),
            ),
            PixivPlatformSpec.rankingDayMangaTimelineSpec.galleryCandidate(
                data = TimelineSpec.AccountBasedData(accountKey),
            ),
        )
    }

    override val addableTimelineTabs: ImmutableList<TimelineCandidate<*>> by lazy {
        val data = TimelineSpec.AccountBasedData(accountKey)
        buildList {
            addAll(builtInTimelineTabs)
            add(PixivPlatformSpec.rankingDayAiTimelineSpec.galleryCandidate(data))
            add(PixivPlatformSpec.rankingDayR18TimelineSpec.galleryCandidate(data))
            add(PixivPlatformSpec.rankingWeekR18TimelineSpec.galleryCandidate(data))
            add(PixivPlatformSpec.rankingDayR18AiTimelineSpec.galleryCandidate(data))
        }.toImmutableList()
    }

    override val shortcuts: ImmutableList<ShortcutSpec> by lazy {
        persistentListOf(
            ShortcutSpec(
                title = UiStrings.Home,
                icon = UiIcon.Home,
                target =
                    ShortcutSpec.Target.Timeline(
                        CommonTimelineSpecs.home.galleryCandidate(
                            data = TimelineSpec.AccountBasedData(accountKey),
                            icon = IconType.Material(UiIcon.Pixiv),
                        ),
                    ),
            ),
            ShortcutSpec(
                title = UiStrings.Discover,
                icon = UiIcon.Search,
                target =
                    ShortcutSpec.Target.Timeline(
                        CommonTimelineSpecs.discover.galleryCandidate(
                            data = TimelineSpec.AccountBasedData(accountKey),
                            icon = IconType.Material(UiIcon.Pixiv),
                        ),
                    ),
            ),
            ShortcutSpec(
                title = UiStrings.Following,
                icon = UiIcon.Follow,
                target =
                    ShortcutSpec.Target.Timeline(
                        PixivPlatformSpec.followingTimelineSpec.galleryCandidate(
                            data = TimelineSpec.AccountBasedData(accountKey),
                        ),
                    ),
            ),
            ShortcutSpec(
                title = UiStrings.PixivPrivateFollowing,
                icon = UiIcon.Follow,
                target =
                    ShortcutSpec.Target.Timeline(
                        PixivPlatformSpec.privateFollowingTimelineSpec.galleryCandidate(
                            data = TimelineSpec.AccountBasedData(accountKey),
                        ),
                    ),
            ),
            ShortcutSpec(
                title = UiStrings.Favourite,
                icon = UiIcon.Heart,
                target =
                    ShortcutSpec.Target.Timeline(
                        PixivPlatformSpec.bookmarkTimelineSpec.galleryCandidate(
                            data = TimelineSpec.AccountBasedData(accountKey),
                        ),
                    ),
            ),
            ShortcutSpec(
                title = UiStrings.PixivPrivateFavourites,
                icon = UiIcon.Heart,
                target =
                    ShortcutSpec.Target.Timeline(
                        PixivPlatformSpec.privateBookmarkTimelineSpec.galleryCandidate(
                            data = TimelineSpec.AccountBasedData(accountKey),
                        ),
                    ),
            ),
            ShortcutSpec(
                title = UiStrings.PixivRankingWeek,
                icon = UiIcon.Featured,
                target =
                    ShortcutSpec.Target.Timeline(
                        PixivPlatformSpec.rankingWeekTimelineSpec.galleryCandidate(
                            data = TimelineSpec.AccountBasedData(accountKey),
                        ),
                    ),
            ),
            ShortcutSpec(
                title = UiStrings.PixivRankingMonth,
                icon = UiIcon.Featured,
                target =
                    ShortcutSpec.Target.Timeline(
                        PixivPlatformSpec.rankingMonthTimelineSpec.galleryCandidate(
                            data = TimelineSpec.AccountBasedData(accountKey),
                        ),
                    ),
            ),
            ShortcutSpec(
                title = UiStrings.PixivRankingDayMale,
                icon = UiIcon.Featured,
                target =
                    ShortcutSpec.Target.Timeline(
                        PixivPlatformSpec.rankingDayMaleTimelineSpec.galleryCandidate(
                            data = TimelineSpec.AccountBasedData(accountKey),
                        ),
                    ),
            ),
            ShortcutSpec(
                title = UiStrings.PixivRankingDayFemale,
                icon = UiIcon.Featured,
                target =
                    ShortcutSpec.Target.Timeline(
                        PixivPlatformSpec.rankingDayFemaleTimelineSpec.galleryCandidate(
                            data = TimelineSpec.AccountBasedData(accountKey),
                        ),
                    ),
            ),
            ShortcutSpec(
                title = UiStrings.PixivRankingWeekOriginal,
                icon = UiIcon.Featured,
                target =
                    ShortcutSpec.Target.Timeline(
                        PixivPlatformSpec.rankingWeekOriginalTimelineSpec.galleryCandidate(
                            data = TimelineSpec.AccountBasedData(accountKey),
                        ),
                    ),
            ),
            ShortcutSpec(
                title = UiStrings.PixivRankingWeekRookie,
                icon = UiIcon.Featured,
                target =
                    ShortcutSpec.Target.Timeline(
                        PixivPlatformSpec.rankingWeekRookieTimelineSpec.galleryCandidate(
                            data = TimelineSpec.AccountBasedData(accountKey),
                        ),
                    ),
            ),
            ShortcutSpec(
                title = UiStrings.PixivRankingDayManga,
                icon = UiIcon.Featured,
                target =
                    ShortcutSpec.Target.Timeline(
                        PixivPlatformSpec.rankingDayMangaTimelineSpec.galleryCandidate(
                            data = TimelineSpec.AccountBasedData(accountKey),
                        ),
                    ),
            ),
        )
    }

    override fun homeTimeline(): RemoteLoader<UiTimelineV2> =
        PixivHomeTimelineLoader(
            service = service,
            accountKey = accountKey,
        )

    override fun userTimeline(
        userKey: MicroBlogKey,
        mediaOnly: Boolean,
    ): RemoteLoader<UiTimelineV2> =
        PixivUserTimelineLoader(
            service = service,
            accountKey = accountKey,
            userKey = userKey,
            type = PixivWorkType.Illust,
        )

    override fun shareReplies(statusKey: MicroBlogKey): RemoteLoader<UiTimelineV2> =
        ShareRepliesLoader(galleryComments(statusKey), statusKey, comments = true)

    override fun context(statusKey: MicroBlogKey): RemoteLoader<UiTimelineV2> =
        PixivStatusDetailLoader(
            service = service,
            accountKey = accountKey,
            statusKey = statusKey,
        )

    override suspend fun ugoiraMetadata(statusKey: MicroBlogKey): UgoiraMetadata {
        val metadata = service.ugoiraMetadata(statusKey.id.toLong()).ugoiraMetadata
        return UgoiraMetadata(
            zipUrl = requireNotNull(metadata.zipUrls.medium),
            frames = metadata.frames.map { UgoiraFrame(it.file, it.delay) },
        )
    }

    @Suppress("UNCHECKED_CAST")
    override fun galleryDetail(statusKey: MicroBlogKey): Cacheable<GalleryDetail> =
        postHandler.post(statusKey).map {
            val post = it.contentPostOrNull() ?: error("Gallery detail should be a post")
            post.toGalleryDetail(accountKey)
        } as Cacheable<GalleryDetail>

    override fun galleryComments(statusKey: MicroBlogKey): RemoteLoader<UiTimelineV2> =
        PixivGalleryCommentsLoader(
            service = service,
            accountKey = accountKey,
            statusKey = statusKey,
        )

    override fun galleryRecommendations(statusKey: MicroBlogKey): RemoteLoader<UiTimelineV2> =
        PixivGalleryRecommendationsLoader(
            service = service,
            accountKey = accountKey,
            statusKey = statusKey,
        )

    override fun searchTabs(query: String): ImmutableList<SearchTab> =
        persistentListOf(
            SearchTab.gallery(
                id = "illusts",
                title = UiStrings.Illustrations.asText(),
                filter =
                    SearchTabFilter(
                        options =
                            persistentListOf(
                                SearchTabFilterOption(id = PIXIV_SEARCH_SORT_DATE_DESC, title = UiStrings.Latest.asText()),
                                SearchTabFilterOption(id = PIXIV_SEARCH_SORT_POPULAR, title = UiStrings.Popular.asText()),
                                SearchTabFilterOption(id = PIXIV_SEARCH_SORT_DATE_ASC, title = UiStrings.Oldest.asText()),
                            ),
                        defaultOptionId = PIXIV_SEARCH_SORT_DATE_DESC,
                    ),
            ) { optionId ->
                val sortOptionId =
                    when (optionId) {
                        PIXIV_SEARCH_SORT_POPULAR -> PIXIV_SEARCH_SORT_POPULAR
                        PIXIV_SEARCH_SORT_DATE_ASC -> PIXIV_SEARCH_SORT_DATE_ASC
                        else -> PIXIV_SEARCH_SORT_DATE_DESC
                    }
                PixivSearchTimelineLoader(
                    service = service,
                    accountKey = accountKey,
                    query = query,
                    sortOptionId = sortOptionId,
                    credentialFlow = credentialFlow,
                )
            },
            SearchTab.users(
                id = "users",
                title = UiStrings.Users.asText(),
            ) { searchUser(query) },
        )

    override suspend fun searchSuggestions(query: String): SearchSuggestions {
        if (query.isBlank()) return SearchSuggestions()
        return coroutineScope {
            val tagsDeferred =
                async {
                    try {
                        service
                            .searchAutoComplete(query)
                            .tags
                            .asSequence()
                            .filter { it.name.isNotBlank() }
                            .take(MAX_SEARCH_SUGGESTIONS)
                            .map { it.toUiHashtag() }
                            .toImmutableList()
                    } catch (cause: CancellationException) {
                        throw cause
                    } catch (_: Exception) {
                        persistentListOf()
                    }
                }
            val usersDeferred =
                async {
                    try {
                        service
                            .searchUsers(query)
                            .userPreviews
                            .asSequence()
                            .take(MAX_SEARCH_SUGGESTIONS)
                            .map { it.user.toUiProfile(accountKey) }
                            .toImmutableList()
                    } catch (cause: CancellationException) {
                        throw cause
                    } catch (_: Exception) {
                        persistentListOf()
                    }
                }
            SearchSuggestions(
                users = usersDeferred.await(),
                hashtags = tagsDeferred.await(),
            )
        }
    }

    override fun searchStatus(query: String): RemoteLoader<UiTimelineV2> =
        PixivSearchTimelineLoader(
            service = service,
            accountKey = accountKey,
            query = query,
            sortOptionId = PIXIV_SEARCH_SORT_DATE_DESC,
            credentialFlow = credentialFlow,
        )

    override fun searchUser(query: String): RemoteLoader<UiProfile> =
        PixivSearchUserLoader(
            service = service,
            accountKey = accountKey,
            query = query,
        )

    override fun discoverUsers(): RemoteLoader<UiProfile> =
        PixivDiscoverUserLoader(
            service = service,
            accountKey = accountKey,
        )

    override fun discoverStatuses(): RemoteLoader<UiTimelineV2> =
        PixivDiscoverTimelineLoader(
            service = service,
            accountKey = accountKey,
        )

    override fun discoverHashtags(): RemoteLoader<UiHashtag> =
        PixivTrendHashtagLoader(
            service = service,
        )

    fun bookmarkTimelineLoader(restrict: PixivRestrict = PixivRestrict.Public): RemoteLoader<UiTimelineV2> =
        PixivBookmarkTimelineLoader(
            service = service,
            credentialFlow = credentialFlow,
            accountKey = accountKey,
            restrict = restrict,
        )

    fun followingTimelineLoader(restrict: PixivRestrict = PixivRestrict.Public): RemoteLoader<UiTimelineV2> =
        PixivFollowingTimelineLoader(
            service = service,
            accountKey = accountKey,
            restrict = restrict,
        )

    fun rankingTimelineLoader(mode: PixivRankingMode): RemoteLoader<UiTimelineV2> =
        PixivRankingTimelineLoader(
            service = service,
            accountKey = accountKey,
            mode = mode,
        )

    override fun following(userKey: MicroBlogKey): RemoteLoader<UiProfile> = notSupported()

    override fun fans(userKey: MicroBlogKey): RemoteLoader<UiProfile> = notSupported()

    override suspend fun profileTabs(userKey: MicroBlogKey): ImmutableList<ProfileTab> {
        val userId = userKey.id.toLongOrNull()
        if (userId == null) {
            return buildProfileTabs(
                userKey = userKey,
                includeIllusts = true,
                includeManga = true,
                includeNovels = false,
                includePublicFavourites = true,
            )
        }
        val detail = userDetailProvider?.invoke(userId) ?: service.userDetail(userId)
        val profile = detail.profile
        if (profile == null) {
            return buildProfileTabs(
                userKey = userKey,
                includeIllusts = true,
                includeManga = true,
                includeNovels = false,
                includePublicFavourites = true,
            )
        }
        val hasIllusts = profile.totalIllusts > 0L
        val hasManga = profile.totalManga > 0L
        val hasNovels = profile.totalNovels > 0L
        val hasPublicFavourites = profile.totalIllustBookmarksPublic > 0L
        val needsFallback =
            !hasIllusts && !hasManga && !hasNovels && !hasPublicFavourites && userKey != accountKey
        return buildProfileTabs(
            userKey = userKey,
            includeIllusts = hasIllusts || needsFallback,
            includeManga = hasManga,
            includeNovels = hasNovels,
            includePublicFavourites = hasPublicFavourites,
        )
    }

    override fun profileTabLoader(
        userKey: MicroBlogKey,
        tab: CachedProfileTab,
    ): RemoteLoader<UiTimelineV2>? =
        buildProfileTabs(
            userKey = userKey,
            includeIllusts = true,
            includeManga = true,
            includeNovels = true,
            includePublicFavourites = true,
        ).firstOrNull { it.toCached() == tab }?.loader

    override fun isValidCachedProfileTabs(
        userKey: MicroBlogKey,
        cached: List<CachedProfileTab>,
    ): Boolean {
        if (cached.isEmpty()) {
            return false
        }
        val cachedIds = cached.mapTo(mutableSetOf()) { it.id }
        return buildProfileTabs(
            userKey = userKey,
            includeIllusts = false,
            includeManga = false,
            includeNovels = false,
            includePublicFavourites = false,
        ).all { it.id in cachedIds }
    }

    private fun buildProfileTabs(
        userKey: MicroBlogKey,
        includeIllusts: Boolean,
        includeManga: Boolean,
        includeNovels: Boolean,
        includePublicFavourites: Boolean,
    ): ImmutableList<ProfileTab> =
        listOfNotNull(
            if (includeIllusts) {
                ProfileTab(
                    name = UiStrings.Illustrations,
                    displayType = ProfileTab.DisplayType.Gallery,
                    showAllImagesInGallery = false,
                    loader =
                        PixivUserTimelineLoader(
                            service = service,
                            accountKey = accountKey,
                            userKey = userKey,
                            type = PixivWorkType.Illust,
                        ),
                )
            } else {
                null
            },
            if (includeManga) {
                ProfileTab(
                    name = UiStrings.Manga,
                    displayType = ProfileTab.DisplayType.Gallery,
                    showAllImagesInGallery = false,
                    loader =
                        PixivUserTimelineLoader(
                            service = service,
                            accountKey = accountKey,
                            userKey = userKey,
                            type = PixivWorkType.Manga,
                        ),
                )
            } else {
                null
            },
            if (includeNovels) {
                ProfileTab(
                    name = UiStrings.Novels,
                    displayType = ProfileTab.DisplayType.Timeline,
                    loader =
                        PixivUserNovelTimelineLoader(
                            service = service,
                            accountKey = accountKey,
                            userKey = userKey,
                        ),
                )
            } else {
                null
            },
            if (includePublicFavourites) {
                ProfileTab(
                    name = UiStrings.Favourite,
                    displayType = ProfileTab.DisplayType.Gallery,
                    showAllImagesInGallery = false,
                    loader =
                        PixivUserBookmarkTimelineLoader(
                            service = service,
                            accountKey = accountKey,
                            userKey = userKey,
                        ),
                )
            } else {
                null
            },
            if (userKey == accountKey) {
                ProfileTab(
                    name = UiStrings.PixivPrivateFavourites,
                    displayType = ProfileTab.DisplayType.Gallery,
                    showAllImagesInGallery = false,
                    loader = bookmarkTimelineLoader(PixivRestrict.Private),
                )
            } else {
                null
            },
        ).toImmutableList()

    override suspend fun handle(
        event: PostEvent,
        updater: DatabaseUpdater,
    ) {
        require(event is PostEvent.Pixiv)
        when (event) {
            is PostEvent.Pixiv.Bookmark -> bookmark(event)
        }
    }

    private suspend fun bookmark(event: PostEvent.Pixiv.Bookmark) {
        val illustId = event.postKey.id.toLongOrNull() ?: throw IllegalArgumentException("Invalid Pixiv illust id: ${event.postKey.id}")
        if (event.bookmarked) {
            service.deleteBookmark(
                illustId = illustId,
            )
        } else {
            service.addBookmark(
                illustId = illustId,
            )
        }
    }
}
