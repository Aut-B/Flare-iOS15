package dev.dimension.flare.data.datasource.vvo

import androidx.paging.ExperimentalPagingApi
import androidx.paging.Pager
import dev.dimension.flare.common.CacheData
import dev.dimension.flare.common.FileItem
import dev.dimension.flare.common.MemCacheable
import dev.dimension.flare.common.decodeJson
import dev.dimension.flare.data.datasource.microblog.AccountHttpCapability
import dev.dimension.flare.data.datasource.microblog.AccountHttpRequest
import dev.dimension.flare.data.datasource.microblog.AuthenticatedMicroblogDataSource
import dev.dimension.flare.data.datasource.microblog.CachedProfileTab
import dev.dimension.flare.data.datasource.microblog.ComposeConfig
import dev.dimension.flare.data.datasource.microblog.ComposeData
import dev.dimension.flare.data.datasource.microblog.ComposeDataSource
import dev.dimension.flare.data.datasource.microblog.ComposeType
import dev.dimension.flare.data.datasource.microblog.DatabaseUpdater
import dev.dimension.flare.data.datasource.microblog.DirectMessageDataSource
import dev.dimension.flare.data.datasource.microblog.MicroblogCacheLookup
import dev.dimension.flare.data.datasource.microblog.NotificationFilter
import dev.dimension.flare.data.datasource.microblog.NotificationTimelineDataSource
import dev.dimension.flare.data.datasource.microblog.PostDetailFilter
import dev.dimension.flare.data.datasource.microblog.PostDetailFilterOption
import dev.dimension.flare.data.datasource.microblog.PostDetailTab
import dev.dimension.flare.data.datasource.microblog.PostDetailTabs
import dev.dimension.flare.data.datasource.microblog.PostEvent
import dev.dimension.flare.data.datasource.microblog.ProfileTab
import dev.dimension.flare.data.datasource.microblog.SearchOperation
import dev.dimension.flare.data.datasource.microblog.SearchTab
import dev.dimension.flare.data.datasource.microblog.datasource.DynamicProfileTabsDataSource
import dev.dimension.flare.data.datasource.microblog.datasource.NotificationDataSource
import dev.dimension.flare.data.datasource.microblog.datasource.PinnableTimelineTabDataSource
import dev.dimension.flare.data.datasource.microblog.datasource.PinnableTimelineTabSection
import dev.dimension.flare.data.datasource.microblog.datasource.PostDataSource
import dev.dimension.flare.data.datasource.microblog.datasource.RelationDataSource
import dev.dimension.flare.data.datasource.microblog.datasource.TimelinePageDataSource
import dev.dimension.flare.data.datasource.microblog.datasource.TimelineTabConfigurationDataSource
import dev.dimension.flare.data.datasource.microblog.datasource.UserDataSource
import dev.dimension.flare.data.datasource.microblog.handler.DirectMessageHandler
import dev.dimension.flare.data.datasource.microblog.handler.EmojiHandler
import dev.dimension.flare.data.datasource.microblog.handler.NotificationHandler
import dev.dimension.flare.data.datasource.microblog.handler.PostEventHandler
import dev.dimension.flare.data.datasource.microblog.handler.PostHandler
import dev.dimension.flare.data.datasource.microblog.handler.RelationHandler
import dev.dimension.flare.data.datasource.microblog.handler.UserHandler
import dev.dimension.flare.data.datasource.microblog.paging.PagingRequest
import dev.dimension.flare.data.datasource.microblog.paging.PagingResult
import dev.dimension.flare.data.datasource.microblog.paging.RemoteLoader
import dev.dimension.flare.data.datasource.microblog.paging.ShareRepliesLoader
import dev.dimension.flare.data.datasource.microblog.paging.notSupported
import dev.dimension.flare.data.datasource.microblog.pagingConfig
import dev.dimension.flare.data.model.IconType
import dev.dimension.flare.data.model.ProxyRef
import dev.dimension.flare.data.model.tab.ShortcutSpec
import dev.dimension.flare.data.model.tab.TimelineSpec
import dev.dimension.flare.data.network.ktorClient
import dev.dimension.flare.data.network.vvo.VVO_MIN_XSRF_LENGTH
import dev.dimension.flare.data.network.vvo.VVOService
import dev.dimension.flare.data.network.vvo.VVOWriteRequestSnapshot
import dev.dimension.flare.data.network.vvo.model.StatusDetailItem
import dev.dimension.flare.data.network.vvo.model.VVOResponse
import dev.dimension.flare.data.platform.CommonTimelineSpecs
import dev.dimension.flare.data.platform.VVO_PLATFORM_ID
import dev.dimension.flare.data.platform.VVoCredential
import dev.dimension.flare.data.platform.VvoPlatformSpec
import dev.dimension.flare.data.repository.LoginExpiredException
import dev.dimension.flare.di.koinInject
import dev.dimension.flare.model.AccountType
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.shared.image.ImageCompressor
import dev.dimension.flare.ui.model.UiHashtag
import dev.dimension.flare.ui.model.UiIcon
import dev.dimension.flare.ui.model.UiProfile
import dev.dimension.flare.ui.model.UiState
import dev.dimension.flare.ui.model.UiStrings
import dev.dimension.flare.ui.model.UiText
import dev.dimension.flare.ui.model.UiTimelineV2
import dev.dimension.flare.ui.model.asText
import dev.dimension.flare.ui.model.contentPostOrNull
import dev.dimension.flare.ui.model.map
import dev.dimension.flare.ui.model.mapper.VVO_COMMENT_ID_PARAM
import dev.dimension.flare.ui.model.mapper.VVO_COMMENT_REPLIES_PAGE_ID
import dev.dimension.flare.ui.model.mapper.VVO_ROOT_STATUS_ID_PARAM
import dev.dimension.flare.ui.model.mapper.render
import dev.dimension.flare.ui.model.mapper.renderVVOText
import dev.dimension.flare.ui.model.mapper.withVvoExtendedText
import dev.dimension.flare.ui.model.toUi
import dev.dimension.flare.ui.presenter.compose.ComposeStatus
import dev.dimension.flare.ui.route.DeeplinkRoute
import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toPersistentList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

private const val VVO_PROFILE_CONTAINER_ID_PARAM = "containerId"

private val MEDIA_COMPRESSION =
    ComposeConfig.Media.Compression(
        maxSizeBytes = 5L * 1024 * 1024,
        maxWidth = 4096,
        maxHeight = 4096,
    )

internal fun ComposeType.vvoVisibility(): ComposeConfig.Visibility? =
    if (this == ComposeType.New || this == ComposeType.Quote) {
        ComposeConfig.Visibility(
            allVisibilities =
                persistentListOf(
                    UiTimelineV2.Post.Visibility.Public,
                    UiTimelineV2.Post.Visibility.Friends,
                    UiTimelineV2.Post.Visibility.SelfOnly,
                ),
        )
    } else {
        null
    }

internal fun UiTimelineV2.Post.Visibility.toVvoVisible(): String? =
    when (this) {
        UiTimelineV2.Post.Visibility.Public -> null
        UiTimelineV2.Post.Visibility.Friends -> "6"
        UiTimelineV2.Post.Visibility.SelfOnly -> "1"
        else -> error("Unsupported Weibo visibility: $this")
    }

// Ktorfit 的 @Field 只跳过 null，不跳过空串；无附件时必须是 null，否则会真实发出 picId=。
internal fun List<String>.toVvoPicId(): String? = takeIf { it.isNotEmpty() }?.joinToString(",")

@OptIn(ExperimentalPagingApi::class)
internal class VVODataSource(
    override val accountKey: MicroBlogKey,
    credentialFlow: Flow<VVoCredential>,
    private val replaceCredential: suspend (VVoCredential, VVoCredential) -> Boolean = { _, _ -> false },
    private val httpClientFactory: ((HttpClientConfig<*>.() -> Unit) -> HttpClient)? = null,
) : AuthenticatedMicroblogDataSource,
    NotificationTimelineDataSource,
    ComposeDataSource,
    DynamicProfileTabsDataSource,
    NotificationDataSource,
    UserDataSource,
    RelationDataSource,
    TimelineTabConfigurationDataSource,
    PinnableTimelineTabDataSource,
    TimelinePageDataSource,
    PostDataSource,
    DirectMessageDataSource,
    AccountHttpCapability,
    PostEventHandler.Handler,
    AutoCloseable {
    override val pluginId: String = VVO_PLATFORM_ID
    override val packageHash: String = ""
    private val timelinePageRevision = MutableStateFlow(0L)
    override val revision: StateFlow<Long> = timelinePageRevision

    override val accountOrigin = "https://m.weibo.cn"
    override val origins: Set<String> = setOf("https://m.weibo.cn", "https://weibo.com")

    override suspend fun authenticate(request: AccountHttpRequest): Map<String, String> = service.extensionAuthHeaders(request.url)

    override suspend fun authenticateMedia(url: String): Map<String, String> = service.directMessageImageHeaders(url)

    private val imageCompressor: ImageCompressor by koinInject()
    private val cacheLookup: MicroblogCacheLookup by koinInject()
    private val service by lazy {
        val proxy = ProxyRef.forAccount(accountKey)
        val silentCookieRenewer =
            org.koin.mp.KoinPlatformTools
                .defaultContext()
                .getOrNull()
                ?.getOrNull<dev.dimension.flare.data.repository.SilentWebCookieRenewer>()
        VVOService(
            proxy = proxy,
            accountKey = accountKey,
            silentCookieRenewer = silentCookieRenewer,
            credentialFlow = credentialFlow,
            httpClientFactory = httpClientFactory ?: { ktorClient(proxy, config = it) },
            refreshCookieWhenStale = true,
            replaceCredential = replaceCredential,
        )
    }

    private val loader by lazy {
        VVOLoader(
            accountKey = accountKey,
            service = service,
        )
    }

    private val appScope: CoroutineScope by koinInject()
    private val messageScope =
        lazy {
            CoroutineScope(appScope.coroutineContext + SupervisorJob(appScope.coroutineContext[Job]))
        }

    override val directMessageHandler by lazy {
        DirectMessageHandler(accountKey, VVODirectMessageLoader(service, accountKey), messageScope.value)
    }

    override val supportsLeavingDirectMessage: Boolean = false
    override val supportsSendingDirectMessageImage: Boolean = true

    override fun close() {
        if (messageScope.isInitialized()) messageScope.value.cancel()
    }

    private val notificationBadgeStore: VVONotificationBadgeStore by lazy {
        VVONotificationBadgeStore(loader) { total ->
            notificationHandler.update(total)
        }
    }

    override val pinnableTimelineTabs: List<PinnableTimelineTabSection> by lazy {
        listOf(
            PinnableTimelineTabSection(
                title = UiStrings.List,
                data = Pager(config = pagingConfig) { VVOGroupPagingSource(service, accountKey) }.flow,
            ),
        )
    }

    fun groupTimeline(groupId: String): RemoteLoader<UiTimelineV2> =
        VVOFeedTimelineRemoteMediator(service, accountKey, VVOFeed.Group(groupId))

    fun friendsCircleTimeline(): RemoteLoader<UiTimelineV2> = VVOFeedTimelineRemoteMediator(service, accountKey, VVOFeed.Circle)

    fun privateFollowingTimeline(): RemoteLoader<UiTimelineV2> = VVOFeedTimelineRemoteMediator(service, accountKey, VVOFeed.Private)

    override val defaultTabs by lazy {
        persistentListOf(
            CommonTimelineSpecs.home
                .candidate(
                    data = TimelineSpec.AccountBasedData(accountKey),
                    icon = IconType.Material(UiIcon.Weibo),
                    title = UiText.Raw("Weibo"),
                ),
        )
    }

    override val builtInTimelineTabs by lazy {
        persistentListOf(
            CommonTimelineSpecs.home.candidate(
                data = TimelineSpec.AccountBasedData(accountKey),
                icon = IconType.Material(UiIcon.Weibo),
            ),
            CommonTimelineSpecs.discover.candidate(
                data = TimelineSpec.AccountBasedData(accountKey),
                icon = IconType.Material(UiIcon.Weibo),
            ),
            VvoPlatformSpec.favoriteTimelineSpec.candidate(TimelineSpec.AccountBasedData(accountKey)),
            VvoPlatformSpec.likedTimelineSpec.candidate(TimelineSpec.AccountBasedData(accountKey)),
            VvoPlatformSpec.friendsCircleTimelineSpec.candidate(TimelineSpec.AccountBasedData(accountKey)),
            VvoPlatformSpec.privateFollowingTimelineSpec.candidate(TimelineSpec.AccountBasedData(accountKey)),
        )
    }

    override val shortcuts by lazy {
        persistentListOf(
            ShortcutSpec(
                title = UiStrings.DirectMessage,
                icon = UiIcon.Messages,
                target =
                    ShortcutSpec.Target.Route(
                        DeeplinkRoute.AllDirectMessages(accountKey),
                    ),
            ),
            ShortcutSpec(
                title = UiStrings.Featured,
                icon = UiIcon.Featured,
                target =
                    ShortcutSpec.Target.Timeline(
                        CommonTimelineSpecs.discover.candidate(TimelineSpec.AccountBasedData(accountKey)),
                    ),
            ),
            ShortcutSpec(
                title = UiStrings.Bookmark,
                icon = UiIcon.Bookmark,
                target =
                    ShortcutSpec.Target.Timeline(
                        VvoPlatformSpec.favoriteTimelineSpec.candidate(TimelineSpec.AccountBasedData(accountKey)),
                    ),
            ),
            ShortcutSpec(
                title = UiStrings.Liked,
                icon = UiIcon.Heart,
                target =
                    ShortcutSpec.Target.Timeline(
                        VvoPlatformSpec.likedTimelineSpec.candidate(TimelineSpec.AccountBasedData(accountKey)),
                    ),
            ),
            ShortcutSpec(
                title = UiStrings.WeiboFriendsCircle,
                icon = UiIcon.Follow,
                target =
                    ShortcutSpec.Target.Timeline(
                        VvoPlatformSpec.friendsCircleTimelineSpec.candidate(TimelineSpec.AccountBasedData(accountKey)),
                    ),
            ),
            ShortcutSpec(
                title = UiStrings.WeiboPrivateFollowing,
                icon = UiIcon.Eye,
                target =
                    ShortcutSpec.Target.Timeline(
                        VvoPlatformSpec.privateFollowingTimelineSpec.candidate(TimelineSpec.AccountBasedData(accountKey)),
                    ),
            ),
        )
    }

    private val emojiHandler by lazy {
        EmojiHandler(
            host = accountKey.host,
            loader = loader,
        )
    }

    override val notificationHandler: NotificationHandler by lazy {
        NotificationHandler(
            accountKey = accountKey,
            loader = loader,
            fetchBadgeCount = {
                notificationBadgeStore.refreshAndGetTotal()
            },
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

    override val relationHandler by lazy {
        RelationHandler(
            dataSource = loader,
            accountType = AccountType.Specific(accountKey),
        )
    }

    override val supportedRelationTypes: Set<dev.dimension.flare.data.datasource.microblog.loader.RelationActionType>
        get() = loader.supportedTypes

    override val postEventHandler by lazy {
        PostEventHandler(
            accountType = AccountType.Specific(accountKey),
            handler = this,
        )
    }

    override suspend fun handle(
        event: PostEvent,
        updater: DatabaseUpdater,
    ) {
        require(event is PostEvent.VVO)
        when (event) {
            is PostEvent.VVO.Favorite -> favorite(event)
            is PostEvent.VVO.Like -> like(event)
            is PostEvent.VVO.LikeComment -> likeComment(event)
        }
    }

    override fun homeTimeline() =
        HomeTimelineRemoteMediator(
            service = service,
            accountKey = accountKey,
        )

    override fun notification(type: NotificationFilter): RemoteLoader<UiTimelineV2> =
        when (type) {
            NotificationFilter.All -> {
                MentionRemoteMediator(
                    service = service,
                    accountKey = accountKey,
                    onClearMarker = {
                        notificationBadgeStore.clearAll()
                    },
                )
            }

            NotificationFilter.Mention -> {
                MentionRemoteMediator(
                    service = service,
                    accountKey = accountKey,
                    onClearMarker = {
                        notificationBadgeStore.clear(NotificationFilter.Mention)
                    },
                )
            }

            NotificationFilter.Comment -> {
                CommentPagingSource(
                    service = service,
                    accountKey = accountKey,
                    onClearMarker = {
                        notificationBadgeStore.clear(NotificationFilter.Comment)
                    },
                )
            }

            NotificationFilter.Like -> {
                LikePagingSource(
                    service = service,
                    accountKey = accountKey,
                    onClearMarker = {
                        notificationBadgeStore.clear(NotificationFilter.Like)
                    },
                )
            }
        }

    override val supportedNotificationFilter: List<NotificationFilter>
        get() =
            listOf(
                NotificationFilter.Mention,
                NotificationFilter.Comment,
                NotificationFilter.Like,
            )

    override fun userTimeline(
        userKey: MicroBlogKey,
        mediaOnly: Boolean,
    ) = UserTimelineRemoteMediator(
        userKey = userKey,
        service = service,
        accountKey = accountKey,
        mediaOnly = mediaOnly,
    )

    override suspend fun postDetailTabs(statusKey: MicroBlogKey): PostDetailTabs {
        val comments =
            PostDetailTab(
                id = "comments",
                title = UiStrings.Comments.asText(),
                filter =
                    PostDetailFilter(
                        options =
                            listOf(
                                PostDetailFilterOption(StatusCommentSort.Hot.id, UiStrings.ByPopularity.asText()),
                                PostDetailFilterOption(StatusCommentSort.Time.id, UiStrings.ByTime.asText()),
                            ),
                        defaultOptionId = StatusCommentSort.Hot.id,
                    ),
                loader = { filterId ->
                    StatusCommentRemoteMediator(
                        service = service,
                        accountKey = accountKey,
                        statusKey = statusKey,
                        sort = if (filterId == StatusCommentSort.Time.id) StatusCommentSort.Time else StatusCommentSort.Hot,
                    )
                },
            )
        return PostDetailTabs(
            tabs =
                listOf(
                    comments,
                    PostDetailTab(id = "reposts", title = UiStrings.Reposts.asText(), loader = { statusRepost(statusKey) }),
                    PostDetailTab(
                        id = "liked-by",
                        title = UiStrings.LikedBy.asText(),
                        loader = { StatusLikedByLoader(service, accountKey, statusKey) },
                    ),
                ),
            replyTabId = comments.id,
        )
    }

    override fun postDetailPost(statusKey: MicroBlogKey): Flow<UiState<UiTimelineV2>> =
        postHandler.post(statusKey).toUi().combine(statusExtendedText(statusKey)) { status, extendedText ->
            status.map { item ->
                if (extendedText is UiState.Success && extendedText.data.isNotBlank()) {
                    item.withVvoExtendedText(renderVVOText(extendedText.data, accountKey))
                } else {
                    item
                }
            }
        }

    override fun shareReplies(statusKey: MicroBlogKey): RemoteLoader<UiTimelineV2> =
        ShareRepliesLoader(statusComment(statusKey), statusKey, comments = true)

    override fun shareReplyChildren(reply: UiTimelineV2): RemoteLoader<UiTimelineV2>? =
        reply
            .contentPostOrNull()
            ?.takeIf { post ->
                post.actions.filterIsInstance<dev.dimension.flare.data.datasource.microblog.ActionMenu.Item>().any {
                    it.actionFamily == dev.dimension.flare.data.datasource.microblog.PostActionFamily.Comment && (it.count?.value ?: 0) > 0
                }
            }?.let { ShareRepliesLoader(commentChild(it.statusKey), it.statusKey, comments = true) }

    override fun context(statusKey: MicroBlogKey): RemoteLoader<UiTimelineV2> =
        object : RemoteLoader<UiTimelineV2> {
            override suspend fun load(
                pageSize: Int,
                request: PagingRequest,
            ): PagingResult<UiTimelineV2> {
                when (request) {
                    is PagingRequest.Prepend,
                    is PagingRequest.Append,
                    -> {
                        return PagingResult(
                            endOfPaginationReached = true,
                        )
                    }

                    PagingRequest.Refresh -> {}
                }

                val status = loadStatusDetail(statusKey)
                val comments =
                    service
                        .getHotComments(
                            id = statusKey.id,
                            mid = statusKey.id,
                            maxId = null,
                        ).data
                        ?.data
                        .orEmpty()
                        // 评论 JSON 可能不带 status；补上所属微博 key，保住评论的「转发评论」按钮。
                        .map { it.render(accountKey, parentStatusKey = statusKey) }

                return PagingResult(
                    endOfPaginationReached = true,
                    data = listOf(status) + comments,
                )
            }
        }

    override val searchOperations: Set<SearchOperation> = SearchOperation.entries.toSet() - SearchOperation.DiscoverProfiles

    override val supportsRemoteSearchSuggestions: Boolean = false

    override fun searchTabs(query: String): ImmutableList<SearchTab> =
        persistentListOf(
            SearchTab.timeline(
                id = "all",
                title = UiStrings.Top.asText(),
            ) {
                SearchStatusRemoteMediator(
                    service = service,
                    accountKey = accountKey,
                    query = query,
                    searchType = "1",
                )
            },
            SearchTab.timeline(
                id = "realtime",
                title = UiStrings.Realtime.asText(),
            ) {
                SearchStatusRemoteMediator(
                    service = service,
                    accountKey = accountKey,
                    query = query,
                    searchType = "61",
                )
            },
            SearchTab.users(
                id = "users",
                title = UiStrings.Users.asText(),
            ) { searchUser(query) },
        )

    override fun searchStatus(query: String) =
        SearchStatusRemoteMediator(
            service = service,
            accountKey = accountKey,
            query = query,
        )

    override fun searchUser(query: String): RemoteLoader<UiProfile> =
        SearchUserPagingSource(
            service = service,
            accountKey = accountKey,
            query = query,
        )

    override fun discoverUsers(): RemoteLoader<UiProfile> = notSupported()

    override fun discoverStatuses() =
        DiscoverStatusRemoteMediator(
            service = service,
            accountKey = accountKey,
        )

    override fun discoverHashtags(): RemoteLoader<UiHashtag> =
        TrendHashtagPagingSource(
            accountKey = accountKey,
            service = service,
        )

    override fun following(userKey: MicroBlogKey): RemoteLoader<UiProfile> =
        FollowingPagingSource(
            service = service,
            userKey = userKey,
            accountKey = accountKey,
        )

    override fun fans(userKey: MicroBlogKey): RemoteLoader<UiProfile> =
        FansPagingSource(
            service = service,
            userKey = userKey,
            accountKey = accountKey,
        )

    override suspend fun profileTabs(userKey: MicroBlogKey): ImmutableList<ProfileTab> {
        val config = service.config()
        if (config.data?.login != true) {
            throw LoginExpiredException(
                accountKey = accountKey,
                platformId = VVO_PLATFORM_ID,
            )
        }
        val tabsInfo =
            service
                .getContainerIndex(type = "uid", value = userKey.id)
                .data
                ?.tabsInfo
        return buildProfileTabs(
            userKey = userKey,
            containers = parseVvoProfileContainers(tabsInfo),
        )
    }

    override fun profileTabLoader(
        userKey: MicroBlogKey,
        tab: CachedProfileTab,
    ): RemoteLoader<UiTimelineV2>? {
        val containerId = tab.parameters[VVO_PROFILE_CONTAINER_ID_PARAM]?.trim()?.takeIf { it.isNotEmpty() }
        val candidates =
            buildProfileTabs(
                userKey = userKey,
                containers =
                    VvoProfileContainers(
                        originalContainerId = containerId,
                        mediaContainerId = containerId,
                        videosContainerId = containerId,
                        articlesContainerId = containerId,
                    ),
            )
        return candidates.firstOrNull { it.toCached() == tab }?.loader
    }

    override fun isValidCachedProfileTabs(
        userKey: MicroBlogKey,
        cached: List<CachedProfileTab>,
    ): Boolean {
        val cachedIds = cached.mapTo(mutableSetOf()) { it.id }
        return buildProfileTabs(
            userKey = userKey,
            containers = VvoProfileContainers(),
        ).all { it.id in cachedIds }
    }

    private fun buildProfileTabs(
        userKey: MicroBlogKey,
        containers: VvoProfileContainers,
    ): ImmutableList<ProfileTab> =
        listOfNotNull(
            ProfileTab(
                name = UiStrings.Posts,
                loader =
                    UserTimelineRemoteMediator(
                        userKey = userKey,
                        service = service,
                        accountKey = accountKey,
                        mediaOnly = false,
                        initialContainerId = containers.postsContainerId,
                    ),
            ),
            containers.originalContainerId?.let { containerId ->
                ProfileTab(
                    name = UiStrings.Original,
                    loader =
                        UserTimelineRemoteMediator(
                            userKey = userKey,
                            service = service,
                            accountKey = accountKey,
                            mediaOnly = false,
                            initialContainerId = containerId,
                            customPagingKey = VvoProfileContainerKind.Original.pagingKey(accountKey, userKey, containerId),
                        ),
                    parameters = mapOf(VVO_PROFILE_CONTAINER_ID_PARAM to containerId),
                )
            },
            containers.mediaContainerId?.let { containerId ->
                ProfileTab(
                    name = UiStrings.Media,
                    displayType = ProfileTab.DisplayType.Gallery,
                    loader =
                        UserTimelineRemoteMediator(
                            userKey = userKey,
                            service = service,
                            accountKey = accountKey,
                            mediaOnly = true,
                            initialContainerId = containerId,
                            customPagingKey = VvoProfileContainerKind.Media.pagingKey(accountKey, userKey, containerId),
                        ),
                    parameters = mapOf(VVO_PROFILE_CONTAINER_ID_PARAM to containerId),
                )
            },
            containers.videosContainerId?.let { containerId ->
                ProfileTab(
                    name = UiStrings.Videos,
                    loader =
                        UserTimelineRemoteMediator(
                            userKey = userKey,
                            service = service,
                            accountKey = accountKey,
                            mediaOnly = false,
                            initialContainerId = containerId,
                            customPagingKey = VvoProfileContainerKind.Videos.pagingKey(accountKey, userKey, containerId),
                        ),
                    parameters = mapOf(VVO_PROFILE_CONTAINER_ID_PARAM to containerId),
                )
            },
            containers.articlesContainerId?.let { containerId ->
                ProfileTab(
                    name = UiStrings.Articles,
                    loader =
                        UserTimelineRemoteMediator(
                            userKey = userKey,
                            service = service,
                            accountKey = accountKey,
                            mediaOnly = false,
                            initialContainerId = containerId,
                            customPagingKey = VvoProfileContainerKind.Articles.pagingKey(accountKey, userKey, containerId),
                        ),
                    parameters = mapOf(VVO_PROFILE_CONTAINER_ID_PARAM to containerId),
                )
            },
            if (userKey == accountKey) {
                ProfileTab(
                    name = UiStrings.Liked,
                    loader = likeRemoteMediator(),
                )
            } else {
                null
            },
            if (userKey == accountKey) {
                ProfileTab(
                    name = UiStrings.Bookmark,
                    loader = favouriteTimeline(),
                )
            } else {
                null
            },
        ).toPersistentList()

    override suspend fun publish(
        data: ComposeData,
        progress: () -> Unit,
    ) {
        // 评论（Reply）没有可见范围概念，composeConfig 不会给可见度，这里必须容忍 null，
        // 否则每次发评论都会在 requireNotNull 上直接崩掉。
        val visible = data.visibility?.toVvoVisible()
        val st = ensureLogin()
        // 每次写操作重新记「尝试链」（网页版 warm-up/被拒原因），不被兜底请求覆盖。
        VVOWriteRequestSnapshot.setAttempt("")

        val mediaIds =
            data.medias.mapIndexed { index, (it, _) ->
                uploadMedia(it, st).also {
                    progress()
                }
            }
        val mediaId = mediaIds.toVvoPicId()
        val referenceStatus = data.referenceStatus
        val composeStatus = referenceStatus?.composeStatus
        // 微博很多失败是 HTTP 200 + `{"ok":0,"msg":"转发频繁/操作频繁/非法请求"}`。
        // 以前完全不看返回体，服务端拒绝也被当成成功，用户看到「已转发」其实没发出去。
        // 这里统一检查 ok/http_code/msg，把真实原因抛出去。
        // 本次写操作的请求摘要（无敏感值），失败时进诊断 weibo.txt，
        // 供与官方报文逐字段对照：endpoint / method / header 有无 / body 字段。
        var requestDetail = buildString {
            // 用真实 endpoint 路径，不用函数名——之前把 repost 写成 repostStatus，
            // 诊断里显示成 api/statuses/repostStatus，误导成「路由错了」。
            val kind = when (composeStatus) {
                is ComposeStatus.VVOComment -> "comments/reply"
                is ComposeStatus.Reply -> "comments/create"
                is ComposeStatus.Quote -> "weibo.com/ajax/statuses/normal_repost[网页版,cookie XSRF]"
                else -> "statuses/update"
            }
            if (composeStatus is ComposeStatus.Quote) {
                append("POST $kind")
            } else {
                append("POST m.weibo.cn/api/$kind")
            }
            // 请求头不在这里写死：真实头要等请求发出后由 VVOWriteRequestSnapshot
            // 抓取（见下方 requireOk 处拼接）。之前写死「UA=无」把诊断带偏了。
            if (composeStatus is ComposeStatus.Quote) {
                append(" · body[id/comment/is_comment/comment_ori/is_repost/visible]")
                append(" 无st/_s/from")
            } else {
                append(" · body[id/content/st/mid")
                if (mediaId != null) append("/picId")
                if (visible != null) append("/visible")
                append("]")
            }
        }
        val response: VVOResponse<*> =
            if (composeStatus is ComposeStatus.VVOComment) {
                service.replyComment(
                    cid = composeStatus.statusKey.id,
                    reply = composeStatus.statusKey.id,
                    id = composeStatus.rootId,
                    mid = composeStatus.rootId,
                    content = data.content,
                    st = st,
                    picId = mediaId,
                ).also {
                    timelinePageRevision.update { it + 1 }
                }
            } else if (composeStatus is ComposeStatus.Reply) {
                service.commentStatus(
                    id = composeStatus.statusKey.id,
                    content = data.content,
                    st = st,
                    picId = mediaId,
                )
            } else if (composeStatus is ComposeStatus.Quote) {
                // 网页版转发（weibo.com/ajax/statuses/normal_repost）：body 不含 st/_s/from。
                // XSRF 用 weibo.com 的 XSRF-TOKEN，**且 X-Xsrf-Token 与 Cookie 必须同源**
                // （token 从哪份 cookie 里取，Cookie 头就发哪份）。
                // 2026-12-17 真机诊断（build244）：首条成功，259s 后两条都回
                // `errno=20016 update weibo too fast!`，而 on-wire 快照是 m.weibo.cn 兜底那条
                // → 网页版先失败了（失败原因被兜底覆盖，诊断里看不到）。最大嫌疑：
                // warm-up 轮换了 XSRF-TOKEN，但凭据流还没推新 cookie，header 新 token + 旧 cookie
                // 被 weibo.com 拒 → 走兜底 → 被 m 站限频。这里把 cookie 显式传给网页版请求，
                // 并把每次尝试的结果记进「尝试链」带进诊断。
                val repostId = composeStatus.statusKey.id
                val idShape = if (repostId.all { it.isDigit() }) "数字" else "非数字(bid?)"
                val trace = StringBuilder()
                var webResponse: VVOResponse<*>? = null
                var webFailure: String? = null

                // ① 凭据里已有够长的 XSRF-TOKEN：cookie/header 同源直接发，不先 warm-up 轮换
                val existingToken = service.webXsrfToken()
                if (!existingToken.isNullOrBlank() && existingToken.length >= VVO_MIN_XSRF_LENGTH) {
                    trace.append("已有token(len=${existingToken.length})")
                    val (okResponse, failure) =
                        service.repostStatusWebAttempt(
                            url = "https://weibo.com/ajax/statuses/normal_repost",
                            id = repostId,
                            comment = data.content,
                            visible = visible,
                            xsrfToken = existingToken,
                            cookieHeader = service.currentCookieHeader(),
                        )
                    if (okResponse != null) {
                        webResponse = okResponse
                        trace.append(" → 成功")
                    } else {
                        webFailure = "网页版${failure ?: "被拒"}"
                        trace.append(" → ").append(failure ?: "被拒")
                    }
                } else {
                    trace.append("已有token=")
                        .append(if (existingToken.isNullOrBlank()) "无" else "短值(len=${existingToken.length})跳过")
                }

                // ② warm-up GET weibo.com 拿/刷新 XSRF-TOKEN，用 warm-up 合并后的那份
                // cookie 发（同源，防错配）。
                if (webResponse == null) {
                    val warm = service.warmupWebXsrf()
                    trace.append(" · warmup[").append(warm.note).append("]")
                    if (warm.token != null) {
                        val (okResponse, failure) =
                            service.repostStatusWebAttempt(
                                url = "https://weibo.com/ajax/statuses/normal_repost",
                                id = repostId,
                                comment = data.content,
                                visible = visible,
                                xsrfToken = warm.token,
                                cookieHeader = warm.cookieHeader,
                            )
                        if (okResponse != null) {
                            webResponse = okResponse
                            trace.append(" → 成功")
                        } else {
                            webFailure = "网页版(warmup)${failure ?: "被拒"}"
                            trace.append(" → ").append(failure ?: "被拒")
                        }
                    } else {
                        webFailure = "网页版没有 XSRF-TOKEN"
                        trace.append(" → 无token")
                    }
                }
                VVOWriteRequestSnapshot.setAttempt(trace.toString())

                if (webResponse == null) {
                    // 兜底：m.weibo.cn 转发（st 鉴权）。网页版因会话/token 不匹配失败时，
                    // 用移动端通路把内容发出去；两条都失败才把两份原因一起抛给用户。
                    VVOWriteRequestSnapshot.update(
                        "fallback=m.weibo.cn/st · id形态=$idShape · id长度=${repostId.length} · 网页版原因=${webFailure?.take(120) ?: "unknown"}",
                    )
                    // 最终失败的是兜底那条，请求摘要要如实写成 m.weibo.cn（以前写成网页版，误导诊断）。
                    requestDetail =
                        "POST m.weibo.cn/api/statuses/repost[兜底] · body[id/content/st/mid" +
                            (if (mediaId != null) "/picId" else "") +
                            (if (visible != null) "/visible" else "") +
                            "]"
                    webResponse =
                        try {
                            service.repostStatus(
                                id = repostId,
                                content = data.content,
                                st = st,
                                picId = mediaId,
                                visible = visible,
                            )
                        } catch (t: Throwable) {
                            throw Exception("$webFailure；m.weibo.cn 兜底也失败：${t.message} | 尝试: $trace")
                        }
                }
                requireNotNull(webResponse) { webFailure ?: "微博转发失败" }
            } else {
                service.updateStatus(
                    content = data.content,
                    st = st,
                    visible = visible,
                    picId = mediaId,
                )
            }
        // 到这里请求已经发出去，快照就是本次 on-wire 的真实请求头。
        val realHeaders = VVOWriteRequestSnapshot.read()
        val attemptTrace = VVOWriteRequestSnapshot.readAttempt()
        val detail =
            buildString {
                append(if (realHeaders.isEmpty()) requestDetail else "$requestDetail | $realHeaders")
                if (attemptTrace.isNotEmpty()) append(" | 网页版尝试: ").append(attemptTrace)
            }
        response.requireOk(detail)
    }

    override fun composeConfig(type: ComposeType): ComposeConfig =
        ComposeConfig(
            text = ComposeConfig.Text(2000),
            visibility = type.vvoVisibility(),
            media =
                ComposeConfig.Media(
                    if (type == ComposeType.New) 18 else 1,
                    false,
                    altTextMaxLength = -1,
                    allowMediaOnly = false,
                    compression = MEDIA_COMPRESSION,
                ),
            emoji =
                ComposeConfig.Emoji(
                    emoji = emojiHandler.emoji,
                    mergeTag = "vvo@${accountKey.host}",
                    accountKey = accountKey,
                ),
        )

    private suspend fun like(event: PostEvent.VVO.Like) {
        val st = ensureLogin()
        if (event.liked) {
            service.unlikeStatus(id = event.postKey.id, st = st)
        } else {
            service.likeStatus(id = event.postKey.id, st = st)
        }
    }

    private suspend fun likeComment(event: PostEvent.VVO.LikeComment) {
        val st = ensureLogin()
        if (event.liked) {
            service.likesDestroy(id = event.postKey.id, st = st)
        } else {
            service.likesUpdate(id = event.postKey.id, st = st)
        }
    }

    private suspend fun favorite(event: PostEvent.VVO.Favorite) {
        val st = ensureLogin()
        if (event.favorited) {
            service.unfavoriteStatus(id = event.postKey.id, st = st)
        } else {
            service.favoriteStatus(id = event.postKey.id, st = st)
        }
    }

    fun favouriteTimeline() =
        FavouriteRemoteMediator(
            service = service,
            accountKey = accountKey,
        )

    fun likeRemoteMediator() =
        LikeRemoteMediator(
            service = service,
            accountKey = accountKey,
        )

    fun statusComment(statusKey: MicroBlogKey): RemoteLoader<UiTimelineV2> =
        StatusCommentRemoteMediator(
            service = service,
            accountKey = accountKey,
            statusKey = statusKey,
            sort = null,
        )

    fun statusRepost(statusKey: MicroBlogKey): RemoteLoader<UiTimelineV2> =
        StatusRepostRemoteMediator(
            service = service,
            accountKey = accountKey,
            statusKey = statusKey,
        )

    override fun timelinePage(
        pageId: String,
        parameters: Map<String, String>,
    ): RemoteLoader<UiTimelineV2> {
        require(pageId == VVO_COMMENT_REPLIES_PAGE_ID) { "Unknown Weibo timeline page: $pageId" }
        val commentId =
            parameters[VVO_COMMENT_ID_PARAM]?.takeIf { it.isNotBlank() }
                ?: throw IllegalArgumentException("Missing commentId parameter")
        val commentKey = MicroBlogKey(id = commentId, host = accountKey.host)
        return CommentChildRemoteMediator(
            service = service,
            accountKey = accountKey,
            commentKey = commentKey,
            rootStatusId = parameters[VVO_ROOT_STATUS_ID_PARAM],
            cachedRootComment = {
                try {
                    cacheLookup.findPost(AccountType.Specific(accountKey), commentKey)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
            },
        )
    }

    fun commentChild(commentKey: MicroBlogKey): RemoteLoader<UiTimelineV2> =
        CommentChildRemoteMediator(
            service = service,
            accountKey = accountKey,
            commentKey = commentKey,
        )

    fun comment(statusKey: MicroBlogKey): CacheData<UiTimelineV2> =
        MemCacheable("vvo_comment_${accountKey}_$statusKey") {
            val response = service.getHotFlowChild(statusKey.id)
            val root = response.rootComments?.firstOrNull()
            if (root == null) {
                // 不抛原始 status not found：给人话，诊断细节只放 diagnostics。
                throw StatusUnavailableException(
                    userMessage = "这条评论暂时无法加载：原帖可能已删除、网页端不可见或被风控，请重试",
                    diagnostics = "comment endpoint=getHotFlowChild cid=${statusKey.id} rootCommentsNull=${response.rootComments == null} rootCommentsSize=${response.rootComments?.size ?: -1}",
                )
            }
            root.render(accountKey)
        }

    /**
     * 截图面板用的一页热门评论。
     *
     * 上游把 `context()` 里的取评论逻辑改成了直接调 `getHotComments`，
     * 但这里还留着一个同名旧方法 `screenshotComments` 的调用点（截图面板），
     * 上游那边已经没有这个函数了，于是整个 vvo 模块编译不过。
     * 复用 `context()` 里同一条取数路径补回来。
     */
    internal suspend fun screenshotComments(statusKey: MicroBlogKey): List<UiTimelineV2> =
        service
            .getHotComments(
                id = statusKey.id,
                mid = statusKey.id,
                maxId = null,
            ).data
            ?.data
            .orEmpty()
            // 评论 JSON 可能不带 status；补上所属微博 key，保住评论的「转发评论」按钮。
            .map { it.render(accountKey, parentStatusKey = statusKey) }

    private fun statusExtendedText(statusKey: MicroBlogKey): Flow<UiState<String>> =
        MemCacheable(
            "status_extended_text_${accountKey}_$statusKey",
        ) {
            val st = ensureLogin()
            val response = service.getStatusExtend(statusKey.id, st)
            response.data?.longTextContent.orEmpty()
        }.toUi()

    private suspend fun uploadMedia(
        fileItem: FileItem,
        st: String,
    ): String {
        val media = fileItem.uploadMedia()
        require(!media.isVideo) { "Weibo video uploads are not supported" }
        media.validate("Weibo")
        val response =
            service.uploadPic(
                st = st,
                media = media.compressImage(imageCompressor, MEDIA_COMPRESSION),
            )
        return response.picID ?: throw Exception("upload failed")
    }

    private suspend fun ensureLogin(): String {
        val config = service.config()
        if (config.data?.login != true) {
            throw LoginExpiredException(
                accountKey = accountKey,
                platformId = VVO_PLATFORM_ID,
            )
        }
        return requireNotNull(config.data.st) { "st is null" }
    }

    private suspend fun loadStatusDetail(statusKey: MicroBlogKey): UiTimelineV2 {
        val regex =
            "\\\$render_data\\s*=\\s*(\\[\\{.*?\\}\\])\\[0\\]\\s*\\|\\|\\s*\\{\\};".toRegex()
        val response =
            service
                .getStatusDetail(statusKey.id)
                .split("\n")
                .joinToString("")
        val rawJson = regex.find(response)?.groupValues?.get(1)
        val parsed = runCatching { rawJson?.decodeJson<List<StatusDetailItem>>() }.getOrNull()
        val status = parsed?.firstOrNull()?.status
        if (status == null) {
            // 不抛原始 status not found：给人话；解析细节（是否命中 render_data / 返回体摘要）只进 diagnostics。
            throw StatusUnavailableException(
                userMessage = "这条帖子暂时无法加载：原帖可能已删除、网页端不可见或被风控，请重试",
                diagnostics = "status-detail-parse endpoint=getStatusDetail id=${statusKey.id} hitRenderData=${rawJson != null} parsedItems=${parsed?.size ?: -1} bodyLen=${response.length} bodyHead=${response.replace("\n", " ").take(200)}",
            )
        }
        return status.render(accountKey)
    }
}

/**
 * 微博写接口的成功判定。
 *
 * 微博不会用 HTTP 状态码表达业务失败：转发/评论被风控挡下时仍是 200，
 * 返回体是 `{"ok":0,"msg":"转发频繁"}`。以前调用方完全不检查返回体，
 * 失败被当成成功——用户看到「已转发」，实际一条都没发出去。
 * 这里把 `http_code != 200` 与 `ok == 0` 都当作失败，并把 `msg` 带给用户。
 */
internal fun VVOResponse<*>.requireOk(requestDetail: String = "") {
    // 真机诊断实锤：微博“操作频繁”是 HTTP 200 + {"ok":0,"msg":"操作频繁"}，
    // 不是 HTTP 层错误。失败时把 http_code / ok / 服务端原文 / 本次请求摘要
    // 全部带进异常 message —— SwiftInAppNotification.onError(.compose) 会把
    // message 写进 weibo.txt 诊断，用户导出即可逐字段对照官方报文。
    // st / cookie 一律不写，只记字段有无。
    val suffix = if (requestDetail.isEmpty()) "" else " | 请求: $requestDetail"
    val http = httpCode
    if (http != null && http != 200L) {
        val reason = msg?.takeIf { it.isNotBlank() }?.let { "：$it" } ?: ""
        throw Exception("微博接口返回 HTTP $http$reason$suffix")
    }
    if (ok != null && ok == 0L) {
        val reason = msg?.takeIf { it.isNotBlank() } ?: "请求被微博拒绝（ok=0）"
        throw Exception("微博接口失败：$reason | http_code=$http ok=$ok" +
            (rawJson?.let { " | 服务端原文=$it" } ?: "") + suffix)
    }
}
