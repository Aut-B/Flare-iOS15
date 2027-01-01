package dev.dimension.flare.data.datasource.mastodon

import androidx.paging.ExperimentalPagingApi
import androidx.paging.map
import dev.dimension.flare.data.datasource.microblog.AuthenticatedMicroblogDataSource
import dev.dimension.flare.data.datasource.microblog.CachedProfileTab
import dev.dimension.flare.data.datasource.microblog.ComposeConfig
import dev.dimension.flare.data.datasource.microblog.ComposeData
import dev.dimension.flare.data.datasource.microblog.ComposeDataSource
import dev.dimension.flare.data.datasource.microblog.ComposeType
import dev.dimension.flare.data.datasource.microblog.DatabaseUpdater
import dev.dimension.flare.data.datasource.microblog.NotificationFilter
import dev.dimension.flare.data.datasource.microblog.NotificationTimelineDataSource
import dev.dimension.flare.data.datasource.microblog.PostDetailTabs
import dev.dimension.flare.data.datasource.microblog.PostEvent
import dev.dimension.flare.data.datasource.microblog.ProfileTab
import dev.dimension.flare.data.datasource.microblog.SearchSuggestions
import dev.dimension.flare.data.datasource.microblog.SearchTab
import dev.dimension.flare.data.datasource.microblog.account.AccountSettingsCapability
import dev.dimension.flare.data.datasource.microblog.account.AccountSettingsDataSource
import dev.dimension.flare.data.datasource.microblog.datasource.DynamicProfileTabsDataSource
import dev.dimension.flare.data.datasource.microblog.datasource.ListDataSource
import dev.dimension.flare.data.datasource.microblog.datasource.NotificationDataSource
import dev.dimension.flare.data.datasource.microblog.datasource.PinnableTimelineTabDataSource
import dev.dimension.flare.data.datasource.microblog.datasource.PinnableTimelineTabSection
import dev.dimension.flare.data.datasource.microblog.datasource.PostDataSource
import dev.dimension.flare.data.datasource.microblog.datasource.RelationDataSource
import dev.dimension.flare.data.datasource.microblog.datasource.TimelinePageDataSource
import dev.dimension.flare.data.datasource.microblog.datasource.TimelineTabConfigurationDataSource
import dev.dimension.flare.data.datasource.microblog.datasource.UserDataSource
import dev.dimension.flare.data.datasource.microblog.handler.EmojiHandler
import dev.dimension.flare.data.datasource.microblog.handler.ListHandler
import dev.dimension.flare.data.datasource.microblog.handler.ListMemberHandler
import dev.dimension.flare.data.datasource.microblog.handler.NotificationHandler
import dev.dimension.flare.data.datasource.microblog.handler.PostEventHandler
import dev.dimension.flare.data.datasource.microblog.handler.PostHandler
import dev.dimension.flare.data.datasource.microblog.handler.RelationHandler
import dev.dimension.flare.data.datasource.microblog.handler.UserHandler
import dev.dimension.flare.data.datasource.microblog.loader.ListLoader
import dev.dimension.flare.data.datasource.microblog.loader.ListMemberLoader
import dev.dimension.flare.data.datasource.microblog.paging.RemoteLoader
import dev.dimension.flare.data.datasource.microblog.paging.notSupported
import dev.dimension.flare.data.datasource.pleroma.PleromaDataSource
import dev.dimension.flare.data.model.IconType
import dev.dimension.flare.data.model.ProxyRef
import dev.dimension.flare.data.model.tab.ShortcutSpec
import dev.dimension.flare.data.model.tab.TimelineSpec
import dev.dimension.flare.data.network.mastodon.DefaultMastodonMaxStatusCharactersProvider
import dev.dimension.flare.data.network.mastodon.MastodonMaxStatusCharactersProvider
import dev.dimension.flare.data.network.mastodon.MastodonService
import dev.dimension.flare.data.network.mastodon.api.LookupResources
import dev.dimension.flare.data.network.mastodon.api.SearchResources
import dev.dimension.flare.data.network.mastodon.api.TimelineResources
import dev.dimension.flare.data.network.mastodon.api.model.PostPoll
import dev.dimension.flare.data.network.mastodon.api.model.PostReport
import dev.dimension.flare.data.network.mastodon.api.model.PostStatus
import dev.dimension.flare.data.network.mastodon.api.model.PostVote
import dev.dimension.flare.data.network.mastodon.api.model.Visibility
import dev.dimension.flare.data.network.mastodon.mastodonTextLimitsFlow
import dev.dimension.flare.data.platform.CommonTimelineSpecs
import dev.dimension.flare.data.platform.MASTODON_PLATFORM_ID
import dev.dimension.flare.data.platform.MastodonCredential
import dev.dimension.flare.data.platform.MastodonPlatformSpec
import dev.dimension.flare.data.platform.toTimelineCandidate
import dev.dimension.flare.data.repository.tryRun
import dev.dimension.flare.di.koinInject
import dev.dimension.flare.model.AccountType
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.shared.image.ImageCompressor
import dev.dimension.flare.ui.model.UiHashtag
import dev.dimension.flare.ui.model.UiIcon
import dev.dimension.flare.ui.model.UiList
import dev.dimension.flare.ui.model.UiProfile
import dev.dimension.flare.ui.model.UiStrings
import dev.dimension.flare.ui.model.UiText
import dev.dimension.flare.ui.model.UiTimelineV2
import dev.dimension.flare.ui.model.asText
import dev.dimension.flare.ui.presenter.compose.ComposeStatus
import dev.dimension.flare.ui.route.DeeplinkRoute
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toPersistentList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlin.time.Duration.Companion.milliseconds
import kotlin.uuid.Uuid

private val MEDIA_COMPRESSION =
    ComposeConfig.Media.Compression(
        maxSizeBytes = 16L * 1024 * 1024,
        maxWidth = 2880,
        maxHeight = 2880,
    )

@OptIn(ExperimentalPagingApi::class)
internal open class MastodonDataSource(
    override val accountKey: MicroBlogKey,
    val instance: String,
    private val credentialFlow: Flow<MastodonCredential>,
    private val maxStatusCharactersProvider: MastodonMaxStatusCharactersProvider =
        DefaultMastodonMaxStatusCharactersProvider,
    searchResources: SearchResources? = null,
    timelineResources: TimelineResources? = null,
    lookupResources: LookupResources? = null,
) : AuthenticatedMicroblogDataSource,
    NotificationTimelineDataSource,
    ComposeDataSource,
    DynamicProfileTabsDataSource,
    NotificationDataSource,
    UserDataSource,
    PostDataSource,
    ListDataSource,
    PinnableTimelineTabDataSource,
    TimelinePageDataSource,
    TimelineTabConfigurationDataSource,
    RelationDataSource,
    AccountSettingsDataSource,
    PostEventHandler.Handler,
    dev.dimension.flare.data.datasource.microblog.ReblogByUrlCapable {
    override val pluginId: String = MASTODON_PLATFORM_ID
    override val packageHash: String = ""
    override val revision: StateFlow<Long> = MutableStateFlow(0L)

    private val imageCompressor: ImageCompressor by koinInject()
    protected val service by lazy {
        MastodonService(
            proxy = ProxyRef.forAccount(accountKey),
            baseUrl = "https://$instance/",
            accessTokenFlow = credentialFlow.map { it.accessToken },
        )
    }
    private val searchResources: SearchResources by lazy { searchResources ?: service }
    protected val profileTimelineResources: TimelineResources by lazy { timelineResources ?: service }
    protected val profileLookupResources: LookupResources by lazy { lookupResources ?: service }
    private val quoteSupport by lazy { MastodonQuoteSupport(service) }

    private val textLimitsFlow by lazy {
        mastodonTextLimitsFlow(
            host = instance,
            resources = service,
            provider = maxStatusCharactersProvider,
        )
    }

    val loader by lazy {
        MastodonLoader(
            accountKey = accountKey,
            service = service,
        )
    }

    val emojiHandler by lazy {
        EmojiHandler(
            host = accountKey.host,
            loader = loader,
        )
    }

    override val notificationHandler by lazy {
        NotificationHandler(
            accountKey = accountKey,
            loader = loader,
        )
    }

    override val userHandler by lazy {
        UserHandler(
            proxy = ProxyRef.forAccount(accountKey),
            host = accountKey.host,
            loader = loader,
        )
    }

    override val accountSettingsCapability: AccountSettingsCapability by lazy {
        MastodonAccountSettingsCapability(
            profileEditorFactory = {
                MastodonAccountProfileEditor(
                    accountKey = accountKey,
                    resources = service,
                    imageCompressor = imageCompressor,
                    onProfileUpdated = { userHandler.updateUser(it) },
                )
            },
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
            accountType = AccountType.Specific(accountKey),
            dataSource = loader,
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
        require(event is PostEvent.Mastodon)
        when (event) {
            is PostEvent.Mastodon.AcceptFollowRequest -> {
                acceptFollowRequest(event, updater)
            }

            is PostEvent.Mastodon.Bookmark -> {
                bookmark(event, updater)
            }

            is PostEvent.Mastodon.Like -> {
                like(event, updater)
            }

            is PostEvent.Mastodon.Reblog -> {
                reblog(event, updater)
            }

            is PostEvent.Mastodon.RejectFollowRequest -> {
                rejectFollowRequest(event, updater)
            }

            is PostEvent.Mastodon.Vote -> {
                vote(event, updater)
            }
        }
    }

    override fun homeTimeline() =
        HomeTimelineRemoteMediator(
            service,
            accountKey,
        )

    fun bookmarkTimelineLoader() =
        BookmarkTimelineRemoteMediator(
            service,
            accountKey,
        )

    fun favouriteTimelineLoader() =
        FavouriteTimelineRemoteMediator(
            service,
            accountKey,
        )

    override fun listTimeline(listId: String) =
        ListTimelineRemoteMediator(
            listId,
            service,
            accountKey,
        )

    fun publicTimelineLoader(local: Boolean) =
        PublicTimelineRemoteMediator(
            service,
            accountKey,
            local = local,
        )

    override fun notification(type: NotificationFilter): RemoteLoader<UiTimelineV2> =
        when (type) {
            NotificationFilter.All -> {
                NotificationRemoteMediator(
                    service,
                    accountKey,
                    onClearMarker = {
                        notificationHandler.clear()
                    },
                )
            }

            NotificationFilter.Mention -> {
                MentionRemoteMediator(
                    service,
                    accountKey,
                )
            }

            else -> {
                notSupported()
            }
        }

    override val supportedNotificationFilter: List<NotificationFilter>
        get() =
            listOf(
                NotificationFilter.All,
                NotificationFilter.Mention,
            )

    override fun userTimeline(
        userKey: MicroBlogKey,
        mediaOnly: Boolean,
    ) = UserTimelineRemoteMediator(
        service,
        accountKey,
        userKey,
        onlyMedia = mediaOnly,
    )

    override fun context(statusKey: MicroBlogKey) =
        StatusDetailRemoteMediator(
            statusKey,
            service,
            accountKey,
            statusOnly = false,
        )

    override suspend fun postDetailTabs(statusKey: MicroBlogKey): PostDetailTabs? =
        mastodonPostDetailTabs(
            service = service,
            host = accountKey.host,
            statusKey = statusKey,
            accountKey = accountKey,
            includeQuotes = quoteSupport.isAvailable(),
            repliesLoader = { context(statusKey) },
        )

    override suspend fun publish(
        data: ComposeData,
        progress: () -> Unit,
    ) {
        val inReplyToID =
            data.referenceStatus
                ?.composeStatus
                ?.let {
                    it as? ComposeStatus.Reply
                }?.statusKey
                ?.id
        val quoteID =
            data.referenceStatus
                ?.composeStatus
                ?.let {
                    it as? ComposeStatus.Quote
                }?.statusKey
                ?.id
        val mediaLimits = if (data.medias.isNotEmpty()) service.mediaLimits() else null
        val mediaIds =
            data.medias
                .mapIndexed { index, (file, altText) ->
                    val upload = file.uploadMedia().compressImage(imageCompressor, MEDIA_COMPRESSION)
                    upload.validate(
                        "Mastodon",
                        acceptedTypes = mediaLimits?.supportedMIMETypes,
                        maxBytes = if (upload.isVideo) mediaLimits?.videoSizeLimit else mediaLimits?.imageSizeLimit,
                    )
                    service
                        .upload(
                            upload,
                            description = altText,
                        ).also {
                            progress()
                        }
                }.map {
                    checkNotNull(it.id) { "Mastodon media upload did not return an ID" }
                }
        service.post(
            Uuid.random().toString(),
            PostStatus(
                status = data.content,
                visibility =
                    when (requireNotNull(data.visibility)) {
                        UiTimelineV2.Post.Visibility.Public -> Visibility.Public
                        UiTimelineV2.Post.Visibility.Home -> Visibility.Unlisted
                        UiTimelineV2.Post.Visibility.Followers -> Visibility.Private
                        UiTimelineV2.Post.Visibility.Specified -> Visibility.Direct
                        UiTimelineV2.Post.Visibility.Channel -> Visibility.Public
                        UiTimelineV2.Post.Visibility.Friends, UiTimelineV2.Post.Visibility.SelfOnly -> error("Unsupported visibility")
                    },
                inReplyToID = inReplyToID,
                mediaIDS = mediaIds.takeIf { it.isNotEmpty() },
                sensitive = data.sensitive.takeIf { mediaIds.isNotEmpty() },
                spoilerText = data.spoilerText.takeIf { it?.isNotEmpty() == true && it.isNotBlank() },
                poll =
                    data.poll?.let { poll ->
                        PostPoll(
                            options = poll.options,
                            expiresIn = poll.expiredAfter.milliseconds.inWholeSeconds,
                            multiple = poll.multiple,
                        )
                    },
                quoteID =
                    if (this is PleromaDataSource) {
                        quoteID
                    } else {
                        null
                    },
                quotedStatusID =
                    if (this !is PleromaDataSource) {
                        quoteID
                    } else {
                        null
                    },
                language = data.language.firstOrNull(),
            ),
        )
//        progress(ComposeProgress(maxProgress, maxProgress))
    }

    suspend fun like(
        event: PostEvent.Mastodon.Like,
        updater: DatabaseUpdater,
    ) {
        val statusKey = event.postKey
        val liked = event.liked
        if (liked) {
            service.unfavourite(statusKey.id)
        } else {
            service.favourite(statusKey.id)
        }
    }

    suspend fun reblog(
        event: PostEvent.Mastodon.Reblog,
        updater: DatabaseUpdater,
    ) {
        val statusKey = event.postKey
        val reblogged = event.reblogged
        if (reblogged) {
            service.unreblog(statusKey.id)
        } else {
            service.reblog(statusKey.id)
        }
    }

    /**
     * 跨账号「按链接转发」：先用**目标账号的实例**对帖子 URL 做 `search(resolve=true)` 拿到本实例的本地 id，
     * 再用**目标账号自己的 token** 调 reblog/unreblog。用于「转发可选账号」——不同服务器上同一帖 id 不同，必须在目标实例解析后才能真发。
     */
    override suspend fun reblogByUrl(
        url: String,
        reblogged: Boolean,
    ) {
        val resolved =
            service
                .searchV2(query = url, type = "statuses", resolve = true, limit = 5)
                .statuses
                ?.firstOrNull { it.id != null }
                ?: throw IllegalStateException("这个账号的服务器看不到这条帖子，无法转发")
        val id = requireNotNull(resolved.id)
        if (!reblogged) {
            val visibility = resolved.visibility
            if (visibility != null && visibility != Visibility.Public && visibility != Visibility.Unlisted) {
                throw IllegalStateException("作者限制了转发（仅关注者/私信帖不可转发）")
            }
        }
        if (reblogged) service.unreblog(id) else service.reblog(id)
    }

    suspend fun bookmark(
        event: PostEvent.Mastodon.Bookmark,
        updater: DatabaseUpdater,
    ) {
        val statusKey = event.postKey
        val bookmarked = event.bookmarked
        if (bookmarked) {
            service.unbookmark(statusKey.id)
        } else {
            service.bookmark(statusKey.id)
        }
    }

    suspend fun report(
        userKey: MicroBlogKey,
        statusKey: MicroBlogKey?,
    ) {
        tryRun {
            service.report(
                PostReport(
                    accountId = userKey.id,
                    statusIds = statusKey?.let { listOf(it.id) },
                ),
            )
        }
    }

    override fun discoverUsers(): RemoteLoader<UiProfile> =
        TrendsUserLoader(
            service = service,
            accountKey = accountKey,
            host = accountKey.host,
        )

    override fun discoverStatuses() =
        DiscoverStatusRemoteMediator(
            service,
            accountKey,
        )

    override fun discoverHashtags(): RemoteLoader<UiHashtag> =
        TrendHashtagPagingSource(
            service = service,
        )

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
            host = accountKey.host,
            accountKey = accountKey,
        )

    override fun searchStatus(query: String) =
        SearchStatusPagingSource(
            service,
            accountKey,
            query,
        )

    override fun searchUser(query: String): RemoteLoader<UiProfile> =
        SearchUserPagingSource(
            service = service,
            accountKey = accountKey,
            query = query,
            host = accountKey.host,
        )

    protected open fun countComposeText(
        content: String,
        spoilerText: String?,
        urlCharacters: Int,
    ): Long = mastodonTextLength(content, spoilerText, urlCharacters)

    override fun composeConfig(type: ComposeType): ComposeConfig =
        ComposeConfig(
            text =
                ComposeConfig.Text.withValidation(
                    maxLength = textLimitsFlow.map { it.maxCharacters },
                    check = { content, spoilerText ->
                        textLimitsFlow.map { limits ->
                            ComposeConfig.Text.Check(
                                (limits.maxCharacters - countComposeText(content, spoilerText, limits.urlCharacters))
                                    .coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong())
                                    .toInt(),
                            )
                        }
                    },
                ),
            media =
                if (type == ComposeType.Quote) {
                    null
                } else {
                    ComposeConfig.Media(
                        maxCount = 4,
                        canSensitive = true,
                        altTextMaxLength = 1500,
                        allowMediaOnly = true,
                        compression = MEDIA_COMPRESSION,
                    )
                },
            poll =
                if (type == ComposeType.Quote) {
                    null
                } else {
                    ComposeConfig.Poll(4)
                },
            emoji =
                ComposeConfig.Emoji(
                    emojiHandler.emoji,
                    mergeTag = "mastodon@${accountKey.host}",
                    accountKey = accountKey,
                ),
            contentWarning = ComposeConfig.ContentWarning,
            visibility = ComposeConfig.Visibility(),
            language = ComposeConfig.Language(1),
        )

    val listLoader: ListLoader<UiList.List> by lazy {
        MastodonListLoader(
            service = service,
            accountKey = accountKey,
        )
    }

    val listMemberLoader: ListMemberLoader by lazy {
        MastodonListMemberLoader(
            service = service,
            accountKey = accountKey,
        )
    }

    override val listHandler: ListHandler<UiList.List> by lazy {
        ListHandler(
            pagingKey = "lists_$accountKey",
            accountKey = accountKey,
            loader = listLoader,
        )
    }

    override val pinnableTimelineTabs: List<PinnableTimelineTabSection> by lazy {
        listOf(
            PinnableTimelineTabSection(
                title = UiStrings.List,
                data =
                    listHandler.data.map { paging ->
                        paging.map { it.toTimelineCandidate(accountKey) }
                    },
            ),
        )
    }

    override val defaultTabs by lazy {
        persistentListOf(
            CommonTimelineSpecs.home
                .candidate(
                    data = TimelineSpec.AccountBasedData(accountKey),
                    icon = IconType.FavIcon(accountKey.host),
                    title = UiText.Raw("Mastodon"),
                ),
        )
    }

    override val builtInTimelineTabs by lazy {
        persistentListOf(
            CommonTimelineSpecs.home.candidate(
                data = TimelineSpec.AccountBasedData(accountKey),
                icon = IconType.FavIcon(accountKey.host),
            ),
            CommonTimelineSpecs.discover.candidate(
                data = TimelineSpec.AccountBasedData(accountKey),
                icon = IconType.FavIcon(accountKey.host),
            ),
            MastodonPlatformSpec.localTimelineSpec.candidate(TimelineSpec.AccountBasedData(accountKey)),
            MastodonPlatformSpec.publicTimelineSpec.candidate(TimelineSpec.AccountBasedData(accountKey)),
            MastodonPlatformSpec.bookmarkTimelineSpec.candidate(TimelineSpec.AccountBasedData(accountKey)),
            MastodonPlatformSpec.favouriteTimelineSpec.candidate(TimelineSpec.AccountBasedData(accountKey)),
        )
    }

    override val shortcuts by lazy {
        persistentListOf(
            ShortcutSpec(
                title = UiStrings.MastodonLocal,
                icon = UiIcon.Local,
                target =
                    ShortcutSpec.Target.Timeline(
                        MastodonPlatformSpec.localTimelineSpec.candidate(TimelineSpec.AccountBasedData(accountKey)),
                    ),
            ),
            ShortcutSpec(
                title = UiStrings.MastodonPublic,
                icon = UiIcon.World,
                target =
                    ShortcutSpec.Target.Timeline(
                        MastodonPlatformSpec.publicTimelineSpec.candidate(TimelineSpec.AccountBasedData(accountKey)),
                    ),
            ),
            ShortcutSpec(
                title = UiStrings.Bookmark,
                icon = UiIcon.Bookmark,
                target =
                    ShortcutSpec.Target.Timeline(
                        MastodonPlatformSpec.bookmarkTimelineSpec.candidate(TimelineSpec.AccountBasedData(accountKey)),
                    ),
            ),
            ShortcutSpec(
                title = UiStrings.Favourite,
                icon = UiIcon.Favourite,
                target =
                    ShortcutSpec.Target.Timeline(
                        MastodonPlatformSpec.favouriteTimelineSpec.candidate(TimelineSpec.AccountBasedData(accountKey)),
                    ),
            ),
            ShortcutSpec(
                title = UiStrings.List,
                icon = UiIcon.List,
                target =
                    ShortcutSpec.Target.Route(
                        DeeplinkRoute.AllLists(accountKey),
                    ),
            ),
        )
    }

    override val listMemberHandler: ListMemberHandler by lazy {
        ListMemberHandler(
            pagingKey = "list_members_$accountKey",
            accountKey = accountKey,
            loader = listMemberLoader,
        )
    }

    suspend fun vote(
        event: PostEvent.Mastodon.Vote,
        updater: DatabaseUpdater,
    ) {
        val options = event.options
        service.vote(id = event.id, data = PostVote(choices = options.map { it.toString() }))
    }

    override fun fans(userKey: MicroBlogKey): RemoteLoader<UiProfile> =
        MastodonFansPagingSource(
            service = service,
            host = accountKey.host,
            userKey = userKey,
            accountKey = accountKey,
        )

    override fun following(userKey: MicroBlogKey): RemoteLoader<UiProfile> =
        MastodonFollowingPagingSource(
            service = service,
            host = accountKey.host,
            userKey = userKey,
            accountKey = accountKey,
        )

    override suspend fun profileTabs(userKey: MicroBlogKey): ImmutableList<ProfileTab> =
        buildMastodonProfileTabs(
            userKey = userKey,
            includeFeaturedTags = hasFeaturedTags(userKey),
        )

    override fun profileTabLoader(
        userKey: MicroBlogKey,
        tab: CachedProfileTab,
    ): RemoteLoader<UiTimelineV2>? =
        buildMastodonProfileTabs(
            userKey = userKey,
            includeFeaturedTags = true,
        ).firstOrNull { it.toCached() == tab }?.loader

    override fun isValidCachedProfileTabs(
        userKey: MicroBlogKey,
        cached: List<CachedProfileTab>,
    ): Boolean {
        val cachedIds = cached.mapTo(mutableSetOf()) { it.id }
        return buildMastodonProfileTabs(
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
        val userHost = parameters[MASTODON_USER_HOST_PARAM]?.takeIf { it.isNotBlank() } ?: accountKey.host
        return UserTimelineRemoteMediator(
            service = profileTimelineResources,
            accountKey = accountKey,
            userKey = MicroBlogKey(id = userId, host = userHost),
            withReplies = true,
            tagged = tag,
        )
    }

    protected suspend fun hasFeaturedTags(userKey: MicroBlogKey): Boolean =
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

    protected fun buildMastodonProfileTabs(
        userKey: MicroBlogKey,
        includeFeaturedTags: Boolean = false,
        extraTabBeforeSelfTabs: ProfileTab? = null,
    ): ImmutableList<ProfileTab> =
        listOfNotNull(
            ProfileTab(
                name = UiStrings.Posts,
                loader =
                    UserTimelineRemoteMediator(
                        service = profileTimelineResources,
                        accountKey = accountKey,
                        userKey = userKey,
                        withPinned = true,
                    ),
            ),
            ProfileTab(
                name = UiStrings.PostsWithReplies,
                loader =
                    UserTimelineRemoteMediator(
                        service = profileTimelineResources,
                        accountKey = accountKey,
                        userKey = userKey,
                        withReplies = true,
                    ),
            ),
            ProfileTab(
                name = UiStrings.Original,
                loader =
                    UserTimelineRemoteMediator(
                        service = profileTimelineResources,
                        accountKey = accountKey,
                        userKey = userKey,
                        withPinned = true,
                        excludeReblogs = true,
                    ),
            ),
            ProfileTab(
                name = UiStrings.Media,
                displayType = ProfileTab.DisplayType.Gallery,
                loader =
                    UserTimelineRemoteMediator(
                        service = profileTimelineResources,
                        accountKey = accountKey,
                        userKey = userKey,
                        onlyMedia = true,
                    ),
            ),
            if (includeFeaturedTags) {
                ProfileTab(
                    name = UiStrings.Hashtags,
                    loader =
                        FeaturedTagsLoader(
                            lookupResources = profileLookupResources,
                            accountType = AccountType.Specific(accountKey),
                            host = instance,
                            userKey = userKey,
                        ),
                )
            } else {
                null
            },
            extraTabBeforeSelfTabs,
            if (userKey == accountKey) {
                ProfileTab(
                    name = UiStrings.Favourite,
                    loader =
                        FavouriteTimelineRemoteMediator(
                            service = profileTimelineResources,
                            accountKey = accountKey,
                        ),
                )
            } else {
                null
            },
            if (userKey == accountKey) {
                ProfileTab(
                    name = UiStrings.Bookmark,
                    loader =
                        BookmarkTimelineRemoteMediator(
                            service = profileTimelineResources,
                            accountKey = accountKey,
                        ),
                )
            } else {
                null
            },
        ).toPersistentList()

    suspend fun acceptFollowRequest(
        event: PostEvent.Mastodon.AcceptFollowRequest,
        updater: DatabaseUpdater,
    ) {
        service.authorizeFollowRequest(
            id = event.userKey.id,
        )
        updater.deleteFromCache(event.postKey)
        relationHandler.approveFollowRequest(event.userKey)
    }

    suspend fun rejectFollowRequest(
        event: PostEvent.Mastodon.RejectFollowRequest,
        updater: DatabaseUpdater,
    ) {
        service.rejectFollowRequest(
            id = event.userKey.id,
        )
        updater.deleteFromCache(event.postKey)
        relationHandler.rejectFollowRequest(event.userKey)
    }
}
