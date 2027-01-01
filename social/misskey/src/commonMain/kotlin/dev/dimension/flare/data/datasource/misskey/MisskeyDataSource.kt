package dev.dimension.flare.data.datasource.misskey

import androidx.paging.ExperimentalPagingApi
import androidx.paging.LoadState
import androidx.paging.Pager
import androidx.paging.PagingData
import androidx.paging.cachedIn
import androidx.paging.map
import de.cketti.codepoints.codePointCount
import dev.dimension.flare.data.datasource.microblog.AuthenticatedMicroblogDataSource
import dev.dimension.flare.data.datasource.microblog.CachedProfileTab
import dev.dimension.flare.data.datasource.microblog.ComposeConfig
import dev.dimension.flare.data.datasource.microblog.ComposeData
import dev.dimension.flare.data.datasource.microblog.ComposeDataSource
import dev.dimension.flare.data.datasource.microblog.ComposeType
import dev.dimension.flare.data.datasource.microblog.DatabaseUpdater
import dev.dimension.flare.data.datasource.microblog.NotificationFilter
import dev.dimension.flare.data.datasource.microblog.NotificationTimelineDataSource
import dev.dimension.flare.data.datasource.microblog.PostDetailFilter
import dev.dimension.flare.data.datasource.microblog.PostDetailFilterOption
import dev.dimension.flare.data.datasource.microblog.PostDetailTab
import dev.dimension.flare.data.datasource.microblog.PostDetailTabs
import dev.dimension.flare.data.datasource.microblog.PostEvent
import dev.dimension.flare.data.datasource.microblog.ProfileTab
import dev.dimension.flare.data.datasource.microblog.ReactionDataSource
import dev.dimension.flare.data.datasource.microblog.SearchTab
import dev.dimension.flare.data.datasource.microblog.account.AccountSettingsCapability
import dev.dimension.flare.data.datasource.microblog.account.AccountSettingsDataSource
import dev.dimension.flare.data.datasource.microblog.datasource.DynamicProfileTabsDataSource
import dev.dimension.flare.data.datasource.microblog.datasource.ListDataSource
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
import dev.dimension.flare.data.datasource.microblog.handler.PostEventHandler
import dev.dimension.flare.data.datasource.microblog.handler.PostHandler
import dev.dimension.flare.data.datasource.microblog.handler.RelationHandler
import dev.dimension.flare.data.datasource.microblog.handler.UserHandler
import dev.dimension.flare.data.datasource.microblog.loader.ListLoader
import dev.dimension.flare.data.datasource.microblog.loader.ListMemberLoader
import dev.dimension.flare.data.datasource.microblog.paging.PagingRequest
import dev.dimension.flare.data.datasource.microblog.paging.PagingResult
import dev.dimension.flare.data.datasource.microblog.paging.RemoteLoader
import dev.dimension.flare.data.datasource.microblog.paging.notSupported
import dev.dimension.flare.data.datasource.microblog.paging.toPagingSource
import dev.dimension.flare.data.datasource.microblog.pagingConfig
import dev.dimension.flare.data.model.IconType
import dev.dimension.flare.data.model.ProxyRef
import dev.dimension.flare.data.model.tab.ShortcutSpec
import dev.dimension.flare.data.model.tab.TimelineSpec
import dev.dimension.flare.data.network.misskey.MisskeyService
import dev.dimension.flare.data.network.misskey.api.AccountApi
import dev.dimension.flare.data.network.misskey.api.UsersApi
import dev.dimension.flare.data.network.misskey.api.model.AdminAccountsDeleteRequest
import dev.dimension.flare.data.network.misskey.api.model.ChannelsFeaturedRequest
import dev.dimension.flare.data.network.misskey.api.model.ChannelsFollowRequest
import dev.dimension.flare.data.network.misskey.api.model.IPinRequest
import dev.dimension.flare.data.network.misskey.api.model.MetaRequest
import dev.dimension.flare.data.network.misskey.api.model.MisskeyException
import dev.dimension.flare.data.network.misskey.api.model.NotesCreateRequest
import dev.dimension.flare.data.network.misskey.api.model.NotesCreateRequestPoll
import dev.dimension.flare.data.network.misskey.api.model.NotesPollsVoteRequest
import dev.dimension.flare.data.network.misskey.api.model.NotesReactionsCreateRequest
import dev.dimension.flare.data.network.misskey.api.model.NotesSearchRequest
import dev.dimension.flare.data.network.misskey.api.model.UsersClipsRequest
import dev.dimension.flare.data.network.misskey.api.model.UsersShowRequest
import dev.dimension.flare.data.platform.CommonTimelineSpecs
import dev.dimension.flare.data.platform.MISSKEY_PLATFORM_ID
import dev.dimension.flare.data.platform.MisskeyCredential
import dev.dimension.flare.data.platform.MisskeyPlatformSpec
import dev.dimension.flare.data.platform.toTimelineCandidate
import dev.dimension.flare.data.repository.tryRun
import dev.dimension.flare.di.koinInject
import dev.dimension.flare.model.AccountType
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.shared.image.ImageCompressor
import dev.dimension.flare.ui.model.ClickEvent
import dev.dimension.flare.ui.model.UiHashtag
import dev.dimension.flare.ui.model.UiIcon
import dev.dimension.flare.ui.model.UiList
import dev.dimension.flare.ui.model.UiNumber
import dev.dimension.flare.ui.model.UiProfile
import dev.dimension.flare.ui.model.UiStrings
import dev.dimension.flare.ui.model.UiText
import dev.dimension.flare.ui.model.UiTimelineV2
import dev.dimension.flare.ui.model.asText
import dev.dimension.flare.ui.model.mapper.render
import dev.dimension.flare.ui.presenter.compose.ComposeStatus
import dev.dimension.flare.ui.route.DeeplinkRoute
import io.ktor.client.plugins.ResponseException
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toPersistentList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

private val UNSUPPORTED_PROFILE_TAB_HTTP_STATUSES = setOf(400, 403, 404, 405, 501)

private val MEDIA_COMPRESSION =
    ComposeConfig.Media.Compression(
        // 6S/15PM 高像素照片按原尺寸几乎不压会很大，易被 Misskey 实例的上传大小上限拒（413）；对齐 Mastodon 收紧到 16MB / 2880px。
        maxSizeBytes = 16L * 1024 * 1024,
        maxWidth = 2880,
        maxHeight = 2880,
    )

@OptIn(ExperimentalPagingApi::class)
internal class MisskeyDataSource(
    override val accountKey: MicroBlogKey,
    serviceProvider: Lazy<MisskeyService>,
    private val suppliedUsersApi: UsersApi? = null,
    private val suppliedAccountApi: AccountApi? = null,
) : AuthenticatedMicroblogDataSource,
    NotificationTimelineDataSource,
    ComposeDataSource,
    UserDataSource,
    DynamicProfileTabsDataSource,
    PostDataSource,
    ListDataSource,
    PinnableTimelineTabDataSource,
    TimelinePageDataSource,
    TimelineTabConfigurationDataSource,
    ReactionDataSource,
    RelationDataSource,
    AccountSettingsDataSource,
    PostEventHandler.Handler,
    dev.dimension.flare.data.datasource.microblog.ReblogByUrlCapable {
    override val pluginId: String = MISSKEY_PLATFORM_ID
    override val packageHash: String = ""
    override val revision: StateFlow<Long> = MutableStateFlow(0L)

    constructor(
        accountKey: MicroBlogKey,
        host: String,
        credentialFlow: Flow<MisskeyCredential>,
    ) : this(
        accountKey,
        lazy {
            MisskeyService(
                baseUrl = "https://$host/api/",
                accountKey = accountKey,
                accessTokenFlow = credentialFlow.map { it.accessToken },
            )
        },
    )

    private val imageCompressor: ImageCompressor by koinInject()
    private val service by serviceProvider
    private val profileUsersApi: UsersApi
        get() = suppliedUsersApi ?: service
    private val profileAccountApi: AccountApi
        get() = suppliedAccountApi ?: service

    override suspend fun reblogByUrl(
        url: String,
        reblogged: Boolean,
    ) {
        if (reblogged) {
            // Misskey 没有“反 renote”接口，取消需删掉你自己那条 renote（要扫自己 notes 定位），本批先明确不支持。
            throw IllegalStateException("Misskey 暂不支持在此取消转发（需定位你自己那条 renote）")
        }
        val note =
            url
                .substringAfter("/notes/", missingDelimiterValue = "")
                .substringBefore('/')
                .substringBefore('?')
                .substringBefore('#')
                .takeIf { it.isNotBlank() }
                ?.let { service.notesShow(IPinRequest(noteId = it)) }
                ?: service
                    .notesSearch(NotesSearchRequest(query = url, limit = 10))
                    .firstOrNull { it.uri == url || it.url == url }
                ?: throw IllegalStateException("无法从链接解析 Misskey 帖子：$url")
        service.notesCreate(NotesCreateRequest(renoteId = note.id))
    }

    private val textLimitMutex = Mutex()
    private var resolvedTextLimit: Int? = null

    private suspend fun resolveTextLimit(): Int =
        textLimitMutex.withLock {
            resolvedTextLimit ?: try {
                withTimeoutOrNull(5_000) { service.meta(MetaRequest()).maxNoteTextLength }
                    ?.takeIf { it in 1..Int.MAX_VALUE.toLong() }
                    ?.toInt()
                    ?.also { resolvedTextLimit = it }
                    ?: resolvedTextLimit ?: 3000
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                resolvedTextLimit ?: 3000
            }
        }

    private val textLimitFlow =
        flow {
            emit(resolvedTextLimit ?: 3000)
            emit(resolveTextLimit())
        }

    private val loader by lazy {
        MisskeyLoader(
            accountKey = accountKey,
            service = service,
        )
    }

    private val emojiHandler by lazy {
        EmojiHandler(
            host = accountKey.host,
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
        MisskeyAccountSettingsCapability(
            profileEditorFactory = {
                MisskeyAccountProfileEditor(
                    accountKey = accountKey,
                    accountApi = service,
                    uploadDriveFile = { media -> service.upload(media) },
                    imageCompressor = imageCompressor,
                    onProfileUpdated = {
                        val state =
                            userHandler
                                .userById(accountKey.id)
                                .refreshState
                                .first { it !is LoadState.Loading }
                        if (state is LoadState.Error && state.error is CancellationException) {
                            throw state.error
                        }
                    },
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
        require(event is PostEvent.Misskey)
        when (event) {
            is PostEvent.Misskey.React -> {
                val reacted = !event.hasReacted
                val nextActionCount = (event.count + if (reacted) 1 else -1).coerceAtLeast(0)
                updater.updateCache(event.postKey) { current ->
                    if (current !is UiTimelineV2.Post) {
                        return@updateCache current
                    }
                    val updatedReactions =
                        current.emojiReactions
                            .toMutableList()
                            .let { reactions ->
                                val index = reactions.indexOfFirst { it.name == event.reaction }
                                if (reacted) {
                                    if (index >= 0) {
                                        val original = reactions[index]
                                        reactions[index] =
                                            original.copy(
                                                count = UiNumber(original.count.value + 1),
                                                me = true,
                                                clickEvent =
                                                    ClickEvent.event(
                                                        accountKey,
                                                        PostEvent.Misskey.React(
                                                            postKey = event.postKey,
                                                            hasReacted = true,
                                                            reaction = event.reaction,
                                                            count = nextActionCount,
                                                            accountKey = accountKey,
                                                        ),
                                                    ),
                                            )
                                    } else {
                                        reactions.add(
                                            UiTimelineV2.Post.EmojiReaction(
                                                name = event.reaction,
                                                url = "",
                                                count = UiNumber(1),
                                                clickEvent =
                                                    ClickEvent.event(
                                                        accountKey,
                                                        PostEvent.Misskey.React(
                                                            postKey = event.postKey,
                                                            hasReacted = true,
                                                            reaction = event.reaction,
                                                            count = nextActionCount,
                                                            accountKey = accountKey,
                                                        ),
                                                    ),
                                                isUnicode =
                                                    !event.reaction.startsWith(':') &&
                                                        !event.reaction.endsWith(
                                                            ':',
                                                        ),
                                                me = true,
                                            ),
                                        )
                                    }
                                } else if (index >= 0) {
                                    val original = reactions[index]
                                    val newCount = (original.count.value - 1).coerceAtLeast(0)
                                    if (newCount == 0L) {
                                        reactions.removeAt(index)
                                    } else {
                                        reactions[index] =
                                            original.copy(
                                                count = UiNumber(newCount),
                                                me = false,
                                                clickEvent =
                                                    ClickEvent.event(
                                                        accountKey,
                                                        PostEvent.Misskey.React(
                                                            postKey = event.postKey,
                                                            hasReacted = false,
                                                            reaction = event.reaction,
                                                            count = nextActionCount,
                                                            accountKey = accountKey,
                                                        ),
                                                    ),
                                            )
                                    }
                                }
                                reactions
                            }.sortedByDescending { it.count.value }
                            .toImmutableList()
                    current.copy(
                        emojiReactions = updatedReactions,
                    )
                }
                if (event.hasReacted) {
                    service.notesReactionsDelete(IPinRequest(noteId = event.postKey.id))
                } else {
                    service.notesReactionsCreate(
                        NotesReactionsCreateRequest(
                            noteId = event.postKey.id,
                            reaction = event.reaction,
                        ),
                    )
                }
            }

            is PostEvent.Misskey.Renote -> {
                service.notesCreate(
                    NotesCreateRequest(
                        renoteId = event.postKey.id,
                    ),
                )
            }

            is PostEvent.Misskey.Vote -> {
                val choices = event.options.distinct()
                if (choices.isEmpty()) {
                    return
                }
                val succeededChoices = mutableListOf<Int>()
                var voteError: Exception? = null
                for (choice in choices) {
                    try {
                        service.notesPollsVote(
                            notesPollsVoteRequest =
                                NotesPollsVoteRequest(
                                    noteId = event.postKey.id,
                                    choice = choice,
                                ),
                        )
                        succeededChoices += choice
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        voteError = error
                        break
                    }
                }
                if (succeededChoices.isEmpty()) {
                    throw checkNotNull(voteError)
                }
                val failedChoices = choices.filterNot { it in succeededChoices }
                val refreshedPoll =
                    try {
                        service
                            .notesShow(IPinRequest(noteId = event.postKey.id))
                            .render(accountKey)
                            .let { rendered ->
                                (rendered as? UiTimelineV2.TimelinePostItem)?.post ?: rendered as? UiTimelineV2.Post
                            }?.poll
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        null
                    }
                if (refreshedPoll != null) {
                    updater.updateCache(event.postKey) { current ->
                        if (current is UiTimelineV2.Post) {
                            current.copy(poll = refreshedPoll.withOwnVotesMerged(succeededChoices))
                        } else {
                            current
                        }
                    }
                } else if (failedChoices.isNotEmpty()) {
                    updater.updateCache(event.postKey) { current ->
                        val currentPoll = (current as? UiTimelineV2.Post)?.poll
                        if (currentPoll != null) {
                            current.copy(poll = currentPoll.withoutVotesApplied(failedChoices))
                        } else {
                            current
                        }
                    }
                }
            }

            is PostEvent.Misskey.Favourite -> {
                val request = IPinRequest(noteId = event.postKey.id)
                val favourited = service.notesState(request).isFavorited
                val shouldFavourite = !event.favourited
                if (favourited != shouldFavourite) {
                    if (shouldFavourite) {
                        service.notesFavoritesCreate(request)
                    } else {
                        service.notesFavoritesDelete(request)
                    }
                }
            }

            is PostEvent.Misskey.AcceptFollowRequest -> {
                service.followingRequestsAccept(
                    adminAccountsDeleteRequest = AdminAccountsDeleteRequest(userId = event.userKey.id),
                )
                updater.deleteFromCache(event.notificationStatusKey)
                relationHandler.approveFollowRequest(event.userKey)
            }

            is PostEvent.Misskey.RejectFollowRequest -> {
                service.followingRequestsReject(
                    adminAccountsDeleteRequest = AdminAccountsDeleteRequest(userId = event.userKey.id),
                )
                updater.deleteFromCache(event.notificationStatusKey)
                relationHandler.rejectFollowRequest(event.userKey)
            }
        }
    }

    override fun homeTimeline() =
        HomeTimelineRemoteMediator(
            accountKey,
            service,
        )

    fun localTimelineLoader() =
        LocalTimelineRemoteMediator(
            accountKey,
            service,
        )

    fun hybridTimelineLoader() =
        HybridTimelineRemoteMediator(
            accountKey,
            service,
        )

    fun publicTimelineLoader() =
        PublicTimelineRemoteMediator(
            accountKey,
            service,
        )

    fun featuredChannels(scope: CoroutineScope): Flow<PagingData<UiList.Channel>> =
        Pager(
            config = pagingConfig,
        ) {
            object : RemoteLoader<UiList.Channel> {
                override suspend fun load(
                    pageSize: Int,
                    request: PagingRequest,
                ): PagingResult<UiList.Channel> =
                    when (request) {
                        is PagingRequest.Prepend,
                        is PagingRequest.Append,
                        -> {
                            PagingResult<UiList.Channel>(
                                endOfPaginationReached = true,
                            )
                        }

                        PagingRequest.Refresh -> {
                            PagingResult(
                                endOfPaginationReached = true,
                                data =
                                    service
                                        .channelsFeatured(
                                            request =
                                                ChannelsFeaturedRequest(
                                                    limit = pageSize,
                                                ),
                                        ).map {
                                            it.render(accountKey)
                                        },
                            )
                        }
                    }
            }.toPagingSource()
        }.flow
            .cachedIn(scope)
            .let { channels ->
                combine(
                    channels,
                    channelHandler.cacheData,
                ) { featured, followed ->
                    featured.map { item ->
                        item.copy(
                            isFollowing = followed.any { it.id == item.id },
                        )
                    }
                }
            }.cachedIn(scope)

    override fun notification(type: NotificationFilter): RemoteLoader<UiTimelineV2> =
        when (type) {
            NotificationFilter.All -> {
                NotificationRemoteMediator(
                    accountKey,
                    service,
                )
            }

            NotificationFilter.Mention -> {
                MentionTimelineRemoteMediator(
                    accountKey,
                    service,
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
        accountKey,
        profileUsersApi,
        userKey,
        onlyMedia = mediaOnly,
    )

    override fun context(statusKey: MicroBlogKey) =
        StatusDetailRemoteMediator(
            statusKey,
            accountKey,
            service,
            statusOnly = false,
        )

    override suspend fun postDetailTabs(statusKey: MicroBlogKey): PostDetailTabs {
        val note =
            try {
                service.notesShow(IPinRequest(noteId = statusKey.id))
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                null
            }
        val replies =
            StatusDetailRemoteMediator(
                statusKey = statusKey,
                accountKey = accountKey,
                service = service,
                statusOnly = false,
                repliesOnly = true,
                initialNote = note,
            )
        val all = "all"
        val emojiFilters =
            note
                ?.reactions
                .orEmpty()
                .entries
                .filter { (type, count) -> type != all && count > 0 }
                .sortedByDescending { it.value }
                .map { (type, _) -> PostDetailFilterOption(type, UiText.Raw(type)) }
        return PostDetailTabs(
            tabs =
                listOf(
                    PostDetailTab(
                        id = "replies",
                        title = UiStrings.Replies.asText(),
                        includesPostContext = true,
                        loader = { replies },
                    ),
                    PostDetailTab(
                        id = "quotes",
                        title = UiStrings.Quotes.asText(),
                        loader = { RenotesLoader(statusKey, accountKey, service, quotes = true) },
                    ),
                    PostDetailTab(
                        id = "reposts",
                        title = UiStrings.Reposts.asText(),
                        loader = { RenotesLoader(statusKey, accountKey, service, quotes = false) },
                    ),
                    PostDetailTab(
                        id = "reactions",
                        title = UiStrings.Reactions.asText(),
                        filter =
                            emojiFilters.takeIf { it.isNotEmpty() }?.let {
                                PostDetailFilter(
                                    options = listOf(PostDetailFilterOption(all, UiStrings.AllReactions.asText())) + it,
                                    defaultOptionId = all,
                                )
                            },
                        loader = { type -> ReactionsLoader(statusKey, accountKey, service, type?.takeUnless { it == all }) },
                    ),
                ),
            replyTabId = "replies",
        )
    }

    override suspend fun publish(
        data: ComposeData,
        progress: () -> Unit,
    ) {
        val renoteId =
            data.referenceStatus
                ?.composeStatus
                ?.let {
                    it as? ComposeStatus.Quote
                }?.statusKey
                ?.id
        val inReplyToID =
            data.referenceStatus
                ?.composeStatus
                ?.let {
                    it as? ComposeStatus.Reply
                }?.statusKey
                ?.id
        val maxUploadBytes = 16L * 1024 * 1024
        val mediaIds =
            data.medias
                .mapIndexed { index, (item, altText) ->
                    val upload = item.uploadMedia().compressImage(imageCompressor, MEDIA_COMPRESSION)
                    // 客户端预校验：压缩后仍超上限就直接给明确原因，别把超大图丢给实例被 413 拒后只报"发送失败"。
                    if (upload.size > maxUploadBytes) {
                        throw IllegalStateException(
                            "图片过大（${upload.size / (1024 * 1024)}MB，超过上限 ${maxUploadBytes / (1024 * 1024)}MB），已尝试压缩仍超限，请换小图",
                        )
                    }
                    upload.validate("Misskey", maxBytes = maxUploadBytes)
                    try {
                        service
                            .upload(
                                upload,
                                sensitive = data.sensitive,
                                comment = altText,
                            ).also {
                                progress()
                            }
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        // 把上传这步的关键信息带进异常，供 .compose 诊断/提示定位：endpoint + 文件 + 格式 + 字节 + 原始原因(含 HTTP 状态码)。
                        throw IllegalStateException(
                            "Misskey 图片上传失败 endpoint=/api/drive/files/create 文件=${upload.name} 格式=${upload.mimeType} 字节=${upload.size} 原因=${e.message}",
                            e,
                        )
                    }
                }.map {
                    checkNotNull(it?.id) {
                        "Misskey 图片上传未返回 fileId（endpoint=/api/drive/files/create）"
                    }
                }
        service.notesCreate(
            NotesCreateRequest(
                text = data.content.takeIf { it.isNotEmpty() && it.isNotBlank() },
                visibility =
                    when (requireNotNull(data.visibility)) {
                        UiTimelineV2.Post.Visibility.Public -> "public"
                        UiTimelineV2.Post.Visibility.Home -> "home"
                        UiTimelineV2.Post.Visibility.Followers -> "followers"
                        UiTimelineV2.Post.Visibility.Specified -> "specified"
                        UiTimelineV2.Post.Visibility.Channel -> "public"
                        UiTimelineV2.Post.Visibility.Friends, UiTimelineV2.Post.Visibility.SelfOnly -> error("Unsupported visibility")
                    },
                renoteId = renoteId,
                replyId = inReplyToID,
                fileIds = mediaIds.takeIf { it.isNotEmpty() },
                cw = data.spoilerText.takeIf { it?.isNotEmpty() == true && it.isNotBlank() },
                poll =
                    data.poll?.let { poll ->
                        NotesCreateRequestPoll(
                            choices = poll.options.toSet(),
                            expiredAfter = poll.expiredAfter.toInt(),
                            multiple = poll.multiple,
                        )
                    },
                localOnly = data.localOnly,
            ),
        )
//        progress(ComposeProgress(maxProgress, maxProgress))
    }

    suspend fun report(
        userKey: MicroBlogKey,
        statusKey: MicroBlogKey?,
        comment: String,
    ) {
        tryRun {
            val status =
                statusKey
                    ?.let {
                        service
                            .notesShow(
                                IPinRequest(
                                    noteId = it.id,
                                ),
                            )
                    }

            val actualComment =
                buildString {
                    if (status != null) {
                        if (status.uri != null) {
                            appendLine("Note: ${status.uri}")
                        }
                        append("Local Note: https://${userKey.host}/note/${status.id}")
                        append("-----")
                    }
                    append(comment)
                }

            service.usersReportAbuse(
                dev.dimension.flare.data.network.misskey.api.model.UsersReportAbuseRequest(
                    userId = userKey.id,
                    comment = actualComment,
                ),
            )
        }
    }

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
        )

    override fun searchStatus(query: String) =
        SearchStatusRemoteMediator(
            service,
            accountKey,
            query,
        )

    override fun searchUser(query: String): RemoteLoader<UiProfile> =
        SearchUserPagingSource(
            service,
            accountKey,
            query,
        )

    override fun discoverUsers(): RemoteLoader<UiProfile> =
        TrendsUserPagingSource(
            service,
            accountKey,
        )

    override fun discoverStatuses() =
        DiscoverStatusRemoteMediator(
            service,
            accountKey,
        )

    override fun discoverHashtags(): RemoteLoader<UiHashtag> =
        TrendHashtagPagingSource(
            service,
        )

    override fun composeConfig(type: ComposeType): ComposeConfig =
        ComposeConfig(
            text =
                ComposeConfig.Text.withValidation(
                    maxLength = textLimitFlow,
                    check = { content, spoilerText -> textLimitFlow.map { checkText(content, spoilerText, it) } },
                ),
            media =
                ComposeConfig.Media(
                    maxCount = 18,
                    canSensitive = true,
                    altTextMaxLength = 512,
                    allowMediaOnly = true,
                    compression = MEDIA_COMPRESSION,
                ),
            poll = ComposeConfig.Poll(9),
            emoji =
                ComposeConfig.Emoji(
                    emojiHandler.emoji,
                    "misskey@${accountKey.host}",
                    accountKey = accountKey,
                ),
            contentWarning = ComposeConfig.ContentWarning,
            visibility = ComposeConfig.Visibility(),
        )

    internal fun checkText(
        content: String,
        spoilerText: String?,
        maxLength: Int,
    ): ComposeConfig.Text.Check {
        val remaining = maxLength - content.codePointCount()
        return ComposeConfig.Text.Check(
            remainingLength = remaining,
            isValid = remaining >= 0 && spoilerText.orEmpty().codePointCount() <= 100,
        )
    }

    fun favouriteState(statusKey: MicroBlogKey): Flow<Boolean> =
        flow {
            tryRun {
                service.notesState(
                    IPinRequest(
                        noteId = statusKey.id,
                    ),
                )
            }.fold(
                onSuccess = {
                    emit(it.isFavorited == true)
                },
                onFailure = {
                    emit(false)
                },
            )
        }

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

    override suspend fun profileTabs(userKey: MicroBlogKey): ImmutableList<ProfileTab> =
        coroutineScope {
            val includeReactionsDeferred =
                async {
                    if (userKey == accountKey) {
                        true
                    } else {
                        profileUsersApi
                            .usersShow(
                                UsersShowRequest(userId = userKey.id),
                            ).publicReactions
                    }
                }
            val includeGalleryDeferred =
                async {
                    probeOptionalProfileTab {
                        profileUsersApi
                            .usersGalleryPosts(
                                UsersClipsRequest(
                                    userId = userKey.id,
                                    limit = 1,
                                ),
                            ).isNotEmpty()
                    }
                }
            val includeClipsDeferred =
                async {
                    probeOptionalProfileTab {
                        profileUsersApi
                            .usersClips(
                                UsersClipsRequest(
                                    userId = userKey.id,
                                    limit = 1,
                                ),
                            ).isNotEmpty()
                    }
                }
            val includePagesDeferred =
                async {
                    probeOptionalProfileTab {
                        profileUsersApi
                            .usersPages(
                                UsersClipsRequest(
                                    userId = userKey.id,
                                    limit = 1,
                                ),
                            ).isNotEmpty()
                    }
                }
            buildProfileTabs(
                userKey = userKey,
                includeReactions = includeReactionsDeferred.await(),
                includeGallery = includeGalleryDeferred.await(),
                includeClips = includeClipsDeferred.await(),
                includePages = includePagesDeferred.await(),
            )
        }

    override fun profileTabLoader(
        userKey: MicroBlogKey,
        tab: CachedProfileTab,
    ): RemoteLoader<UiTimelineV2>? =
        buildProfileTabs(
            userKey = userKey,
            includeReactions = true,
            includeGallery = true,
            includeClips = true,
            includePages = true,
        ).firstOrNull { it.toCached() == tab }?.loader

    override fun isValidCachedProfileTabs(
        userKey: MicroBlogKey,
        cached: List<CachedProfileTab>,
    ): Boolean {
        val cachedIds = cached.mapTo(mutableSetOf()) { it.id }
        return buildProfileTabs(
            userKey = userKey,
            includeReactions = userKey == accountKey,
            includeGallery = false,
            includeClips = false,
            includePages = false,
        ).all { it.id in cachedIds }
    }

    override fun timelinePage(
        pageId: String,
        parameters: Map<String, String>,
    ): RemoteLoader<UiTimelineV2> {
        require(pageId == MISSKEY_CLIP_PAGE_ID) { "Unknown Misskey timeline page: $pageId" }
        val clipId =
            parameters[MISSKEY_CLIP_ID_PARAM]?.takeIf { it.isNotBlank() }
                ?: throw IllegalArgumentException("Missing $MISSKEY_CLIP_ID_PARAM parameter")
        return ClipNotesTimelineRemoteMediator(
            accountKey = accountKey,
            accountApi = profileAccountApi,
            clipId = clipId,
        )
    }

    private suspend inline fun probeOptionalProfileTab(block: () -> Boolean): Boolean =
        try {
            block()
        } catch (error: CancellationException) {
            throw error
        } catch (error: MisskeyException) {
            if (error.error?.kind.equals("server", ignoreCase = true)) {
                throw error
            }
            false
        } catch (error: ResponseException) {
            if (error.response.status.value in UNSUPPORTED_PROFILE_TAB_HTTP_STATUSES) {
                false
            } else {
                throw error
            }
        }

    private fun buildProfileTabs(
        userKey: MicroBlogKey,
        includeReactions: Boolean,
        includeGallery: Boolean,
        includeClips: Boolean,
        includePages: Boolean,
    ): ImmutableList<ProfileTab> =
        listOfNotNull(
            ProfileTab(
                name = UiStrings.Posts,
                loader =
                    UserTimelineRemoteMediator(
                        accountKey = accountKey,
                        service = profileUsersApi,
                        userKey = userKey,
                        withPinned = true,
                    ),
            ),
            ProfileTab(
                name = UiStrings.PostsWithReplies,
                loader =
                    UserTimelineRemoteMediator(
                        service = profileUsersApi,
                        accountKey = accountKey,
                        userKey = userKey,
                        withReplies = true,
                    ),
            ),
            ProfileTab(
                name = UiStrings.Media,
                displayType = ProfileTab.DisplayType.Gallery,
                loader = userTimeline(userKey, mediaOnly = true),
            ),
            if (includeGallery) {
                ProfileTab(
                    name = UiStrings.Gallery,
                    displayType = ProfileTab.DisplayType.Gallery,
                    loader =
                        UserGalleryTimelineRemoteMediator(
                            accountKey = accountKey,
                            usersApi = profileUsersApi,
                            userKey = userKey,
                        ),
                )
            } else {
                null
            },
            if (includeClips) {
                ProfileTab(
                    name = UiStrings.Clips,
                    loader =
                        UserClipsTimelineRemoteMediator(
                            accountKey = accountKey,
                            usersApi = profileUsersApi,
                            userKey = userKey,
                        ),
                )
            } else {
                null
            },
            if (includePages) {
                ProfileTab(
                    name = UiStrings.Pages,
                    loader =
                        UserPagesTimelineRemoteMediator(
                            accountKey = accountKey,
                            usersApi = profileUsersApi,
                            userKey = userKey,
                        ),
                )
            } else {
                null
            },
            if (includeReactions) {
                ProfileTab(
                    name = UiStrings.Reactions,
                    loader =
                        UserReactionsTimelineRemoteMediator(
                            accountKey = accountKey,
                            usersApi = profileUsersApi,
                            userKey = userKey,
                        ),
                )
            } else {
                null
            },
            if (userKey == accountKey) {
                ProfileTab(
                    name = UiStrings.Favourite,
                    loader = favouriteTimelineLoader(),
                )
            } else {
                null
            },
        ).toPersistentList()

    fun favouriteTimelineLoader() =
        FavouriteTimelineRemoteMediator(
            service = profileAccountApi,
            accountKey = accountKey,
        )

    private val listKey: String
        get() = "allLists_$accountKey"

    override fun listTimeline(listId: String) =
        ListTimelineRemoteMediator(
            listId,
            service,
            accountKey,
        )

    val listLoader: ListLoader<UiList.List> by lazy {
        MisskeyListLoader(
            service = service,
            accountKey = accountKey,
        )
    }

    val listMemberLoader: ListMemberLoader by lazy {
        MisskeyListMemberLoader(
            service = service,
            accountKey = accountKey,
        )
    }

    override val listHandler: ListHandler<UiList.List> by lazy {
        ListHandler(
            pagingKey = listKey,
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
            PinnableTimelineTabSection(
                title = UiStrings.Antenna,
                data =
                    antennasList().map { paging ->
                        paging.map { it.toTimelineCandidate(accountKey) }
                    },
            ),
            PinnableTimelineTabSection(
                title = UiStrings.Channel,
                data =
                    channelHandler.data.map { paging ->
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
                    title = UiText.Raw("Misskey"),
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
            MisskeyPlatformSpec.favouriteTimelineSpec.candidate(TimelineSpec.AccountBasedData(accountKey)),
            MisskeyPlatformSpec.hybridTimelineSpec.candidate(TimelineSpec.AccountBasedData(accountKey)),
            MisskeyPlatformSpec.localTimelineSpec.candidate(TimelineSpec.AccountBasedData(accountKey)),
            MisskeyPlatformSpec.globalTimelineSpec.candidate(TimelineSpec.AccountBasedData(accountKey)),
        )
    }

    override val shortcuts by lazy {
        persistentListOf(
            ShortcutSpec(
                title = UiStrings.Favourite,
                icon = UiIcon.Favourite,
                target =
                    ShortcutSpec.Target.Timeline(
                        MisskeyPlatformSpec.favouriteTimelineSpec.candidate(TimelineSpec.AccountBasedData(accountKey)),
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
            ShortcutSpec(
                title = UiStrings.Social,
                icon = UiIcon.Featured,
                target =
                    ShortcutSpec.Target.Timeline(
                        MisskeyPlatformSpec.hybridTimelineSpec.candidate(TimelineSpec.AccountBasedData(accountKey)),
                    ),
            ),
            ShortcutSpec(
                title = UiStrings.MastodonLocal,
                icon = UiIcon.Local,
                target =
                    ShortcutSpec.Target.Timeline(
                        MisskeyPlatformSpec.localTimelineSpec.candidate(TimelineSpec.AccountBasedData(accountKey)),
                    ),
            ),
            ShortcutSpec(
                title = UiStrings.MastodonPublic,
                icon = UiIcon.World,
                target =
                    ShortcutSpec.Target.Timeline(
                        MisskeyPlatformSpec.globalTimelineSpec.candidate(TimelineSpec.AccountBasedData(accountKey)),
                    ),
            ),
            ShortcutSpec(
                title = UiStrings.Antenna,
                icon = UiIcon.Rss,
                target =
                    ShortcutSpec.Target.Route(
                        DeeplinkRoute.Misskey.AllAntennas(accountKey),
                    ),
            ),
            ShortcutSpec(
                title = UiStrings.Channel,
                icon = UiIcon.Channel,
                target =
                    ShortcutSpec.Target.Route(
                        DeeplinkRoute.Misskey.AllChannels(accountKey),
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

    val channelHandler: ListHandler<UiList.Channel> by lazy {
        ListHandler(
            pagingKey = "followedChannels_$accountKey",
            accountKey = accountKey,
            loader =
                MisskeyChannelLoader(
                    service = service,
                    accountKey = accountKey,
                    source = MisskeyChannelLoader.Source.Followed,
                ),
        )
    }

    val myFavoriteChannelHandler: ListHandler<UiList.Channel> by lazy {
        ListHandler(
            pagingKey = "myFavoriteChannels_$accountKey",
            accountKey = accountKey,
            loader =
                MisskeyChannelLoader(
                    service = service,
                    accountKey = accountKey,
                    source = MisskeyChannelLoader.Source.MyFavorites,
                ),
        )
    }

    val ownedChannelHandler: ListHandler<UiList.Channel> by lazy {
        ListHandler(
            pagingKey = "ownedChannels_$accountKey",
            accountKey = accountKey,
            loader =
                MisskeyChannelLoader(
                    service = service,
                    accountKey = accountKey,
                    source = MisskeyChannelLoader.Source.Owned,
                ),
        )
    }

    suspend fun followChannel(data: UiList) {
        tryRun {
            service.channelsFollow(
                ChannelsFollowRequest(channelId = data.id),
            )
            channelHandler.insertToDatabase(data)
        }
    }

    suspend fun unfollowChannel(data: UiList) {
        tryRun {
            service.channelsUnfollow(
                ChannelsFollowRequest(channelId = data.id),
            )
            channelHandler.delete(data.id)
        }
    }

    suspend fun favoriteChannel(data: UiList) {
        tryRun {
            service.channelsFavorite(
                ChannelsFollowRequest(channelId = data.id),
            )
            myFavoriteChannelHandler.insertToDatabase(data)
        }
    }

    suspend fun unfavoriteChannel(data: UiList) {
        tryRun {
            service.channelsUnfavorite(
                ChannelsFollowRequest(channelId = data.id),
            )
            myFavoriteChannelHandler.delete(data.id)
        }
    }

    fun antennasList(): Flow<PagingData<UiList.Antenna>> =
        Pager(
            config = pagingConfig,
        ) {
            AntennasListPagingSource(
                service = service,
            ).toPagingSource()
        }.flow

    fun antennasTimelineLoader(id: String) =
        AntennasTimelineRemoteMediator(
            service = service,
            accountKey = accountKey,
            id = id,
        )

    fun channelTimelineLoader(id: String) =
        ChannelTimelineRemoteMediator(
            service = service,
            accountKey = accountKey,
            id = id,
        )
}
