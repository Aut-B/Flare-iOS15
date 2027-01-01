package dev.dimension.flare.feature.plugin.adapter

import androidx.paging.Pager
import androidx.paging.PagingConfig
import dev.dimension.flare.common.Cacheable
import dev.dimension.flare.data.datasource.microblog.DirectMessageDataSource
import dev.dimension.flare.data.datasource.microblog.MicroblogDataSource
import dev.dimension.flare.data.datasource.microblog.NotificationCapability
import dev.dimension.flare.data.datasource.microblog.NotificationFilter
import dev.dimension.flare.data.datasource.microblog.NotificationTimelineDataSource
import dev.dimension.flare.data.datasource.microblog.datasource.ArticleDataSource
import dev.dimension.flare.data.datasource.microblog.datasource.GalleryDataSource
import dev.dimension.flare.data.datasource.microblog.datasource.GalleryDetail
import dev.dimension.flare.data.datasource.microblog.datasource.ListDataSource
import dev.dimension.flare.data.datasource.microblog.datasource.MangaDataSource
import dev.dimension.flare.data.datasource.microblog.datasource.MangaPageImageResolveReason
import dev.dimension.flare.data.datasource.microblog.datasource.MangaPagesChunk
import dev.dimension.flare.data.datasource.microblog.datasource.NotificationDataSource
import dev.dimension.flare.data.datasource.microblog.datasource.PinnableTimelineTabDataSource
import dev.dimension.flare.data.datasource.microblog.datasource.PinnableTimelineTabSection
import dev.dimension.flare.data.datasource.microblog.datasource.RelationDataSource
import dev.dimension.flare.data.datasource.microblog.handler.DirectMessageHandler
import dev.dimension.flare.data.datasource.microblog.handler.ListHandler
import dev.dimension.flare.data.datasource.microblog.handler.ListMemberHandler
import dev.dimension.flare.data.datasource.microblog.handler.NotificationHandler
import dev.dimension.flare.data.datasource.microblog.handler.RelationHandler
import dev.dimension.flare.data.datasource.microblog.list.ListMetaData
import dev.dimension.flare.data.datasource.microblog.list.ListMetaDataType
import dev.dimension.flare.data.datasource.microblog.loader.DirectMessageDelta
import dev.dimension.flare.data.datasource.microblog.loader.DirectMessageLoader
import dev.dimension.flare.data.datasource.microblog.loader.ListLoader
import dev.dimension.flare.data.datasource.microblog.loader.ListMemberLoader
import dev.dimension.flare.data.datasource.microblog.loader.NotificationLoader
import dev.dimension.flare.data.datasource.microblog.loader.RelationActionType
import dev.dimension.flare.data.datasource.microblog.loader.RelationLoader
import dev.dimension.flare.data.datasource.microblog.paging.PagingRequest
import dev.dimension.flare.data.datasource.microblog.paging.PagingResult
import dev.dimension.flare.data.datasource.microblog.paging.RemoteLoader
import dev.dimension.flare.data.datasource.microblog.paging.notSupported
import dev.dimension.flare.data.datasource.microblog.paging.toPagingSource
import dev.dimension.flare.data.model.tab.TimelineCandidate
import dev.dimension.flare.data.model.tab.TimelineSpec
import dev.dimension.flare.feature.plugin.abi.PluginAbiV1
import dev.dimension.flare.feature.plugin.lifecycle.RunningPluginV1
import dev.dimension.flare.feature.plugin.manifest.NotificationFilterKindV1
import dev.dimension.flare.feature.plugin.manifest.RelationActionKindV1
import dev.dimension.flare.feature.plugin.manifest.socialPlatform
import dev.dimension.flare.feature.plugin.manifest.toUiText
import dev.dimension.flare.feature.plugin.wire.ArticleV1
import dev.dimension.flare.feature.plugin.wire.BooleanResultV1
import dev.dimension.flare.feature.plugin.wire.CountResultV1
import dev.dimension.flare.feature.plugin.wire.DirectMessageDeleteRequestV1
import dev.dimension.flare.feature.plugin.wire.DirectMessagePageRequestV1
import dev.dimension.flare.feature.plugin.wire.DirectMessageRoomV1
import dev.dimension.flare.feature.plugin.wire.DirectMessageSendRequestV1
import dev.dimension.flare.feature.plugin.wire.DirectMessageV1
import dev.dimension.flare.feature.plugin.wire.EmptyRequestV1
import dev.dimension.flare.feature.plugin.wire.EntityKeyV1
import dev.dimension.flare.feature.plugin.wire.EntityPageRequestV1
import dev.dimension.flare.feature.plugin.wire.EntityRequestV1
import dev.dimension.flare.feature.plugin.wire.GalleryV1
import dev.dimension.flare.feature.plugin.wire.ListMemberRequestV1
import dev.dimension.flare.feature.plugin.wire.ListMutationRequestV1
import dev.dimension.flare.feature.plugin.wire.MangaChapterGroupV1
import dev.dimension.flare.feature.plugin.wire.MangaPageImageReasonV1
import dev.dimension.flare.feature.plugin.wire.MangaPageImageRequestV1
import dev.dimension.flare.feature.plugin.wire.MangaPagesRequestV1
import dev.dimension.flare.feature.plugin.wire.MangaPagesV1
import dev.dimension.flare.feature.plugin.wire.MangaV1
import dev.dimension.flare.feature.plugin.wire.MediaV1
import dev.dimension.flare.feature.plugin.wire.MutationRequestV1
import dev.dimension.flare.feature.plugin.wire.MutationResultV1
import dev.dimension.flare.feature.plugin.wire.NotificationPageRequestV1
import dev.dimension.flare.feature.plugin.wire.PageDirectionV1
import dev.dimension.flare.feature.plugin.wire.PageRequestV1
import dev.dimension.flare.feature.plugin.wire.PageV1
import dev.dimension.flare.feature.plugin.wire.ProfileV1
import dev.dimension.flare.feature.plugin.wire.RelationV1
import dev.dimension.flare.feature.plugin.wire.SemanticActionV1
import dev.dimension.flare.feature.plugin.wire.SocialListV1
import dev.dimension.flare.feature.plugin.wire.TimelineDisplayV1
import dev.dimension.flare.feature.plugin.wire.TimelineItemV1
import dev.dimension.flare.feature.plugin.wire.TimelineSectionV1
import dev.dimension.flare.feature.plugin.wire.UgoiraMetadataV1
import dev.dimension.flare.feature.plugin.wire.requireDeleteResult
import dev.dimension.flare.feature.plugin.wire.requireRelationMutationResult
import dev.dimension.flare.feature.plugin.wire.requireValid
import dev.dimension.flare.feature.plugin.wire.requireValidMangaPageMedia
import dev.dimension.flare.media.UgoiraFrame
import dev.dimension.flare.media.UgoiraMetadata
import dev.dimension.flare.model.AccountType
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.model.UiArticle
import dev.dimension.flare.ui.model.UiDMItem
import dev.dimension.flare.ui.model.UiDMRoom
import dev.dimension.flare.ui.model.UiList
import dev.dimension.flare.ui.model.UiMangaDetail
import dev.dimension.flare.ui.model.UiMangaPage
import dev.dimension.flare.ui.model.UiMedia
import dev.dimension.flare.ui.model.UiProfile
import dev.dimension.flare.ui.model.UiRelation
import dev.dimension.flare.ui.model.UiState
import dev.dimension.flare.ui.model.UiTimelineV2
import dev.dimension.flare.ui.model.asType
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal class PluginExtraCapabilitiesV1(
    private val plugin: RunningPluginV1,
    private val base: MicroblogDataSource,
    private val invoker: PluginAccountInvokerV1,
    private val mapper: PluginWireMapperV1,
    private val accountKey: MicroBlogKey?,
    private val capabilities: PluginSessionCapabilitiesV1,
    private val coroutineScope: CoroutineScope?,
    private val dynamicTimelineSpec: TimelineSpec<PluginTimelineDataV1>?,
) {
    private val galleryChanges = MutableSharedFlow<MicroBlogKey>()
    private val mangaChanges = MutableSharedFlow<MicroBlogKey>()

    suspend fun refreshGallery(key: MicroBlogKey) {
        galleryChanges.emit(key)
    }

    suspend fun refreshManga(key: MicroBlogKey) {
        mangaChanges.emit(key)
    }

    val relation: RelationDataSource? by lazy {
        accountKey
            ?.takeIf { capabilities.canExpose(PluginAbiV1.Capabilities.RELATION) }
            ?.let { RelationAdapter(it) }
    }

    val notification: NotificationCapability? by lazy {
        val account = accountKey ?: return@lazy null
        val page = capabilities.hasOperation(PluginAbiV1.Capabilities.NOTIFICATION, "page")
        val badge = capabilities.hasOperation(PluginAbiV1.Capabilities.NOTIFICATION, "badge")
        if (!page && !badge) return@lazy null
        val adapter = NotificationAdapter(account)
        NotificationCapability(
            timeline = adapter.takeIf { page },
            events = adapter.takeIf { badge },
        )
    }

    internal val listAdapter: ListAdapter? by lazy {
        val account = accountKey ?: return@lazy null
        if (!capabilities.canExpose(PluginAbiV1.Capabilities.LIST)) return@lazy null
        ListAdapter(account)
    }

    val list: ListDataSource? get() = listAdapter

    internal val directMessageAdapter: DirectMessageAdapter? by lazy {
        val account = accountKey ?: return@lazy null
        val scope = coroutineScope ?: return@lazy null
        if (!capabilities.canExpose(PluginAbiV1.Capabilities.DIRECT_MESSAGE)) return@lazy null
        DirectMessageAdapter(account, scope)
    }

    val directMessage: DirectMessageDataSource? get() = directMessageAdapter

    val article: ArticleDataSource? by lazy {
        if (!capabilities.canExpose(PluginAbiV1.Capabilities.ARTICLE)) return@lazy null
        ArticleAdapter()
    }

    val gallery: GalleryDataSource? by lazy {
        if (!capabilities.canExpose(PluginAbiV1.Capabilities.GALLERY)) return@lazy null
        GalleryAdapter()
    }

    val manga: MangaDataSource? by lazy {
        if (plugin.installed.manifest.apiVersion < 2 || !capabilities.canExpose(PluginAbiV1.Capabilities.MANGA)) return@lazy null
        MangaAdapter()
    }

    internal val dynamicTabCatalog: DynamicTabCatalog? by lazy {
        val account = accountKey ?: return@lazy null
        val spec = dynamicTimelineSpec ?: return@lazy null
        if (!capabilities.hasOperation(PluginAbiV1.Capabilities.TAB_CATALOG, "page")) return@lazy null
        DynamicTabCatalog(account, spec)
    }

    val pinnableTabs: PinnableTimelineTabDataSource? get() = dynamicTabCatalog

    internal suspend fun applyRelation(value: RelationV1) {
        val adapter = relation as? RelationAdapter ?: return
        adapter.apply(value)
    }

    private inner class RelationAdapter(
        account: MicroBlogKey,
    ) : RelationDataSource {
        private val tokens = MutableStateFlow<Map<MicroBlogKey, Map<SemanticActionV1, String>>>(emptyMap())
        private val loader =
            object : RelationLoader {
                override val supportedTypes: Set<RelationActionType> =
                    plugin.installed.manifest.socialPlatform.capabilities
                        .getValue(PluginAbiV1.Capabilities.RELATION)
                        .relationActions
                        .mapTo(linkedSetOf(), RelationActionKindV1::toHost)

                override suspend fun relation(userKey: MicroBlogKey): UiRelation =
                    invoker
                        .invoke(
                            capabilityId = PluginAbiV1.Capabilities.RELATION,
                            operation = "state",
                            request = EntityRequestV1(userKey.toWire()),
                            requestSerializer = EntityRequestV1.serializer(),
                            responseSerializer = RelationV1.serializer(),
                            validate = RelationV1::requireValid,
                        ).also { relation -> tokens.update { it + (userKey to relation.actionTokens) } }
                        .let(mapper::relation)

                override suspend fun follow(userKey: MicroBlogKey) = mutate(userKey, SemanticActionV1.Follow)

                override suspend fun unfollow(userKey: MicroBlogKey) = mutate(userKey, SemanticActionV1.Unfollow)

                override suspend fun block(userKey: MicroBlogKey) = mutate(userKey, SemanticActionV1.Block)

                override suspend fun unblock(userKey: MicroBlogKey) = mutate(userKey, SemanticActionV1.Unblock)

                override suspend fun mute(userKey: MicroBlogKey) = mutate(userKey, SemanticActionV1.Mute)

                override suspend fun unmute(userKey: MicroBlogKey) = mutate(userKey, SemanticActionV1.Unmute)

                private suspend fun mutate(
                    userKey: MicroBlogKey,
                    action: SemanticActionV1,
                ) {
                    val result =
                        invoker.invoke(
                            capabilityId = PluginAbiV1.Capabilities.RELATION,
                            operation = "mutate",
                            request = MutationRequestV1(userKey.toWire(), action, tokens.value[userKey]?.get(action)),
                            requestSerializer = MutationRequestV1.serializer(),
                            responseSerializer = MutationResultV1.serializer(),
                            validate = { it.requireRelationMutationResult(userKey.toWire()) },
                        )
                    if (result is MutationResultV1.UpdatedRelation) {
                        tokens.update { it + (userKey to result.relation.actionTokens) }
                        relationHandler.setRelation(userKey, mapper.relation(result.relation))
                    }
                }
            }

        suspend fun apply(value: RelationV1) {
            tokens.update { it + (value.profileKey.toKey() to value.actionTokens) }
            relationHandler.setRelation(value.profileKey.toKey(), mapper.relation(value))
        }

        override val relationHandler: RelationHandler = RelationHandler(AccountType.Specific(account), loader)
        override val supportedRelationTypes: Set<RelationActionType> = loader.supportedTypes
    }

    private inner class NotificationAdapter(
        override val accountKey: MicroBlogKey,
    ) : NotificationTimelineDataSource,
        NotificationDataSource,
        MicroblogDataSource by base {
        override val supportedNotificationFilter: List<NotificationFilter> =
            plugin.installed.manifest.socialPlatform.capabilities
                .getValue(PluginAbiV1.Capabilities.NOTIFICATION)
                .notificationFilters
                .map(NotificationFilterKindV1::toHost)

        override fun notification(type: NotificationFilter): RemoteLoader<UiTimelineV2> =
            invoker.timelineLoader(
                capability = PluginAbiV1.Capabilities.NOTIFICATION,
                operation = "page",
                identity = listOf(type.toWire().orEmpty()),
                directions = capabilities.directions(PluginAbiV1.Capabilities.NOTIFICATION, "page"),
                load = { pageSize, request ->
                    invoker.invoke(
                        capabilityId = PluginAbiV1.Capabilities.NOTIFICATION,
                        operation = "page",
                        request = NotificationPageRequestV1(type.toWire(), request.toWire(pageSize)),
                        requestSerializer = NotificationPageRequestV1.serializer(),
                        responseSerializer = PageV1.serializer(TimelineItemV1.serializer()),
                        validate = { page -> page.requireValid { it.requireValid() } },
                    )
                },
                map = mapper::timelineItem,
            )

        override val notificationHandler: NotificationHandler =
            NotificationHandler(
                accountKey = accountKey,
                loader =
                    object : NotificationLoader {
                        override suspend fun notificationBadgeCount(): Int =
                            invoker
                                .invoke(
                                    capabilityId = PluginAbiV1.Capabilities.NOTIFICATION,
                                    operation = "badge",
                                    request = EmptyRequestV1,
                                    requestSerializer = EmptyRequestV1.serializer(),
                                    responseSerializer = CountResultV1.serializer(),
                                    validate = CountResultV1::requireValid,
                                ).value
                    },
            )
    }

    internal inner class ListAdapter(
        private val account: MicroBlogKey,
    ) : ListDataSource {
        private val cached = MutableStateFlow<Map<String, ListAccess>>(emptyMap())
        private val listLoader =
            object : ListLoader<UiList.List> {
                override suspend fun load(
                    pageSize: Int,
                    request: PagingRequest,
                ): PagingResult<UiList.List> =
                    invokePage<SocialListV1, UiList.List>(
                        capability = PluginAbiV1.Capabilities.LIST,
                        operation = "page",
                        page = request.toWire(pageSize),
                        serializer = SocialListV1.serializer(),
                        validate = SocialListV1::requireValid,
                        map = mapper::socialList,
                        onItem = ::rememberList,
                    )

                override suspend fun info(listId: String): UiList.List = this@ListAdapter.info(listId)

                override suspend fun create(metaData: ListMetaData): UiList.List = this@ListAdapter.create(metaData)

                override suspend fun update(
                    listId: String,
                    metaData: ListMetaData,
                ): UiList.List = this@ListAdapter.update(listId, metaData)

                override suspend fun delete(listId: String) {
                    this@ListAdapter.delete(listId)
                }

                override val supportedMetaData = persistentListOf(ListMetaDataType.TITLE)
            }

        internal suspend fun info(listId: String): UiList.List = mapper.socialList(loadInfo(listId))

        private suspend fun loadInfo(listId: String): SocialListV1 =
            invoker
                .invoke(
                    capabilityId = PluginAbiV1.Capabilities.LIST,
                    operation = "detail",
                    request = EntityRequestV1(EntityKeyV1(listId, account.host), cached.value[listId]?.entityToken),
                    requestSerializer = EntityRequestV1.serializer(),
                    responseSerializer = SocialListV1.serializer(),
                    validate = { value ->
                        value.requireValid()
                        require(value.id == listId) { "Plugin list detail identity mismatch" }
                    },
                ).also(::rememberList)

        private fun rememberList(value: SocialListV1) {
            cached.update { it + (value.id to value.toListAccess()) }
        }

        private suspend fun writableListToken(listId: String): String? {
            val access = cached.value[listId] ?: loadInfo(listId).toListAccess()
            require(!access.readOnly) { "Plugin list is read-only" }
            return access.entityToken
        }

        private suspend fun create(metaData: ListMetaData): UiList.List =
            invoker
                .invoke(
                    capabilityId = PluginAbiV1.Capabilities.LIST,
                    operation = "create",
                    request = ListMutationRequestV1(title = metaData.title),
                    requestSerializer = ListMutationRequestV1.serializer(),
                    responseSerializer = SocialListV1.serializer(),
                    validate = SocialListV1::requireValid,
                ).also(::rememberList)
                .let(mapper::socialList)

        internal suspend fun update(
            listId: String,
            metaData: ListMetaData,
        ): UiList.List =
            invoker
                .invoke(
                    capabilityId = PluginAbiV1.Capabilities.LIST,
                    operation = "update",
                    request = ListMutationRequestV1(id = listId, title = metaData.title, entityToken = writableListToken(listId)),
                    requestSerializer = ListMutationRequestV1.serializer(),
                    responseSerializer = SocialListV1.serializer(),
                    validate = { value ->
                        value.requireValid()
                        require(value.id == listId) { "Plugin list update identity mismatch" }
                    },
                ).also(::rememberList)
                .let(mapper::socialList)

        private suspend fun delete(listId: String) {
            invoker.invoke(
                capabilityId = PluginAbiV1.Capabilities.LIST,
                operation = "delete",
                request = ListMutationRequestV1(id = listId, entityToken = writableListToken(listId)),
                requestSerializer = ListMutationRequestV1.serializer(),
                responseSerializer = MutationResultV1.serializer(),
                validate = MutationResultV1::requireDeleteResult,
            )
            cached.update { it - listId }
        }

        internal val memberLoader: ListMemberLoader =
            object : ListMemberLoader {
                override suspend fun loadMembers(
                    pageSize: Int,
                    request: PagingRequest,
                    listId: String,
                ): PagingResult<UiProfile> =
                    entityProfilePage(
                        operation = "members",
                        key = MicroBlogKey(listId, account.host),
                        pageSize = pageSize,
                        request = request,
                        entityToken = cached.value[listId]?.entityToken,
                    )

                override suspend fun addMember(
                    listId: String,
                    userKey: MicroBlogKey,
                ): UiProfile =
                    invoker
                        .invoke(
                            capabilityId = PluginAbiV1.Capabilities.LIST,
                            operation = "addMember",
                            request = ListMemberRequestV1(listId, userKey.toWire(), writableListToken(listId)),
                            requestSerializer = ListMemberRequestV1.serializer(),
                            responseSerializer = ProfileV1.serializer(),
                            validate = ProfileV1::requireValid,
                        ).let(mapper::profile)

                override suspend fun removeMember(
                    listId: String,
                    userKey: MicroBlogKey,
                ) {
                    invoker.invoke(
                        capabilityId = PluginAbiV1.Capabilities.LIST,
                        operation = "removeMember",
                        request = ListMemberRequestV1(listId, userKey.toWire(), writableListToken(listId)),
                        requestSerializer = ListMemberRequestV1.serializer(),
                        responseSerializer = MutationResultV1.serializer(),
                        validate = MutationResultV1::requireDeleteResult,
                    )
                }

                override suspend fun loadUserLists(
                    pageSize: Int,
                    request: PagingRequest,
                    userKey: MicroBlogKey,
                ): PagingResult<UiList> =
                    invokePage<SocialListV1, UiList>(
                        capability = PluginAbiV1.Capabilities.LIST,
                        operation = "memberships",
                        page = request.toWire(pageSize),
                        serializer = SocialListV1.serializer(),
                        validate = SocialListV1::requireValid,
                        map = { value -> mapper.socialList(value.copy(readOnly = value.readOnly ?: cached.value[value.id]?.readOnly)) },
                        entity = userKey,
                        onItem = { value ->
                            cached.update { current ->
                                val token = value.entityToken ?: current[value.id]?.entityToken
                                val readOnly = value.readOnly ?: current[value.id]?.readOnly ?: false
                                current + (value.id to ListAccess(token, readOnly))
                            }
                        },
                    )
            }

        override fun listTimeline(listId: String): RemoteLoader<UiTimelineV2> =
            entityTimelineLoader(
                PluginAbiV1.Capabilities.LIST,
                "timeline",
                MicroBlogKey(listId, account.host),
            ) {
                cached.value[listId]?.entityToken
            }

        override val listHandler: ListHandler<UiList.List> = ListHandler("plugin_lists_$account", account, listLoader)
        override val listMemberHandler: ListMemberHandler = ListMemberHandler("plugin_lists_$account", account, memberLoader)
    }

    internal inner class DirectMessageAdapter(
        override val accountKey: MicroBlogKey,
        scope: CoroutineScope,
    ) : DirectMessageDataSource,
        MicroblogDataSource by base {
        private val roomTokens = MutableStateFlow<Map<MicroBlogKey, String?>>(emptyMap())
        private val messageTokens = MutableStateFlow<Map<MicroBlogKey, String?>>(emptyMap())
        private val newerCursors = MutableStateFlow<Map<MicroBlogKey, String?>>(emptyMap())
        internal val loader =
            object : DirectMessageLoader {
                override val platformId: String = plugin.installed.manifest.socialPlatform.id

                override suspend fun loadRooms(
                    pageSize: Int,
                    request: PagingRequest,
                ): PagingResult<UiDMRoom> =
                    invokePage<DirectMessageRoomV1, UiDMRoom>(
                        capability = PluginAbiV1.Capabilities.DIRECT_MESSAGE,
                        operation = "rooms",
                        page = request.toWire(pageSize),
                        serializer = DirectMessageRoomV1.serializer(),
                        validate = DirectMessageRoomV1::requireValid,
                        map = mapper::directMessageRoom,
                        onItem = { value -> roomTokens.update { it + (value.key.toKey() to value.entityToken) } },
                    )

                override suspend fun loadMessages(
                    roomKey: MicroBlogKey,
                    pageSize: Int,
                    request: PagingRequest,
                ): PagingResult<UiDMItem> {
                    val pageRequest = request.toWire(pageSize)
                    if (!pageRequest.direction.isSupportedBy(
                            capabilities.directions(PluginAbiV1.Capabilities.DIRECT_MESSAGE, "messages"),
                        )
                    ) {
                        return PagingResult(endOfPaginationReached = true)
                    }
                    val page =
                        invoker
                            .invoke(
                                capabilityId = PluginAbiV1.Capabilities.DIRECT_MESSAGE,
                                operation = "messages",
                                request =
                                    DirectMessagePageRequestV1(
                                        roomKey.toWire(),
                                        pageRequest,
                                        roomTokens.value[roomKey],
                                    ),
                                requestSerializer = DirectMessagePageRequestV1.serializer(),
                                responseSerializer = PageV1.serializer(DirectMessageV1.serializer()),
                                validate = { value -> value.requireValid(DirectMessageV1::requireValid) },
                            )
                    val result = page.toPagingResult { mapper.directMessage(it).copy(remoteCursor = page.newerCursor) }
                    val tokens = page.items.associate { it.key.toKey() to it.entityToken }
                    messageTokens.update { it + tokens }
                    if (request !is PagingRequest.Append) {
                        newerCursors.update { it + (roomKey to page.newerCursor) }
                    }
                    return result
                }

                override suspend fun fetchRoomInfo(roomKey: MicroBlogKey): UiDMRoom = this@DirectMessageAdapter.roomInfo(roomKey)

                override suspend fun sendMessage(
                    roomKey: MicroBlogKey,
                    message: String,
                ): UiDMItem = this@DirectMessageAdapter.sendMessage(roomKey, message)

                override suspend fun deleteMessage(
                    roomKey: MicroBlogKey,
                    messageKey: MicroBlogKey,
                ) {
                    this@DirectMessageAdapter.deleteMessage(roomKey, messageKey)
                }

                override suspend fun fetchNewMessages(
                    roomKey: MicroBlogKey,
                    cursor: String?,
                ): DirectMessageDelta {
                    val cursors = newerCursors.value
                    val newerCursor = if (roomKey in cursors) cursors[roomKey] else cursor
                    return loadMessages(
                        roomKey,
                        100,
                        newerCursor?.let(PagingRequest::Prepend) ?: PagingRequest.Refresh,
                    ).data.let(::DirectMessageDelta)
                }

                override suspend fun leaveRoom(roomKey: MicroBlogKey) {
                    this@DirectMessageAdapter.leaveRoom(roomKey)
                }

                override fun createRoom(userKey: MicroBlogKey): Flow<UiState<UiDMRoom>> = this@DirectMessageAdapter.createRoom(userKey)

                override suspend fun canSend(userKey: MicroBlogKey): Boolean =
                    invoker
                        .invoke(
                            capabilityId = PluginAbiV1.Capabilities.DIRECT_MESSAGE,
                            operation = "canSend",
                            request = EntityRequestV1(userKey.toWire()),
                            requestSerializer = EntityRequestV1.serializer(),
                            responseSerializer = BooleanResultV1.serializer(),
                        ).value

                override suspend fun loadBadgeCount(): Int =
                    invoker
                        .invoke(
                            capabilityId = PluginAbiV1.Capabilities.DIRECT_MESSAGE,
                            operation = "badge",
                            request = EmptyRequestV1,
                            requestSerializer = EmptyRequestV1.serializer(),
                            responseSerializer = CountResultV1.serializer(),
                            validate = CountResultV1::requireValid,
                        ).value
            }

        internal suspend fun roomInfo(roomKey: MicroBlogKey): UiDMRoom =
            invoker
                .invoke(
                    capabilityId = PluginAbiV1.Capabilities.DIRECT_MESSAGE,
                    operation = "room",
                    request = EntityRequestV1(roomKey.toWire(), roomTokens.value[roomKey]),
                    requestSerializer = EntityRequestV1.serializer(),
                    responseSerializer = DirectMessageRoomV1.serializer(),
                    validate = DirectMessageRoomV1::requireValid,
                ).also { value -> roomTokens.update { it + (value.key.toKey() to value.entityToken) } }
                .let(mapper::directMessageRoom)

        private suspend fun sendMessage(
            roomKey: MicroBlogKey,
            message: String,
        ): UiDMItem =
            invoker
                .invoke(
                    capabilityId = PluginAbiV1.Capabilities.DIRECT_MESSAGE,
                    operation = "send",
                    request = DirectMessageSendRequestV1(roomKey.toWire(), message, roomTokens.value[roomKey]),
                    requestSerializer = DirectMessageSendRequestV1.serializer(),
                    responseSerializer = DirectMessageV1.serializer(),
                    validate = DirectMessageV1::requireValid,
                ).also { value -> messageTokens.update { it + (value.key.toKey() to value.entityToken) } }
                .let { mapper.directMessage(it).copy(remoteCursor = newerCursors.value[roomKey]) }

        private suspend fun deleteMessage(
            roomKey: MicroBlogKey,
            messageKey: MicroBlogKey,
        ) {
            invoker.invoke(
                capabilityId = PluginAbiV1.Capabilities.DIRECT_MESSAGE,
                operation = "delete",
                request =
                    DirectMessageDeleteRequestV1(
                        roomKey.toWire(),
                        messageKey.toWire(),
                        roomTokens.value[roomKey],
                        messageTokens.value[messageKey],
                    ),
                requestSerializer = DirectMessageDeleteRequestV1.serializer(),
                responseSerializer = MutationResultV1.serializer(),
                validate = MutationResultV1::requireDeleteResult,
            )
            messageTokens.update { it - messageKey }
        }

        private suspend fun leaveRoom(roomKey: MicroBlogKey) {
            invoker.invoke(
                capabilityId = PluginAbiV1.Capabilities.DIRECT_MESSAGE,
                operation = "leave",
                request = EntityRequestV1(roomKey.toWire(), roomTokens.value[roomKey]),
                requestSerializer = EntityRequestV1.serializer(),
                responseSerializer = MutationResultV1.serializer(),
                validate = MutationResultV1::requireDeleteResult,
            )
            roomTokens.update { it - roomKey }
            newerCursors.update { it - roomKey }
        }

        private fun createRoom(userKey: MicroBlogKey): Flow<UiState<UiDMRoom>> =
            flow {
                emit(UiState.Loading())
                try {
                    val room =
                        invoker
                            .invoke(
                                capabilityId = PluginAbiV1.Capabilities.DIRECT_MESSAGE,
                                operation = "create",
                                request = EntityRequestV1(userKey.toWire()),
                                requestSerializer = EntityRequestV1.serializer(),
                                responseSerializer = DirectMessageRoomV1.serializer(),
                                validate = DirectMessageRoomV1::requireValid,
                            ).also { value -> roomTokens.update { it + (value.key.toKey() to value.entityToken) } }
                            .let(mapper::directMessageRoom)
                    emit(UiState.Success(room))
                } catch (error: Throwable) {
                    if (error is CancellationException) throw error
                    emit(UiState.Error(error))
                }
            }

        override val directMessageHandler: DirectMessageHandler = DirectMessageHandler(accountKey, loader, scope)
    }

    private inner class ArticleAdapter : ArticleDataSource {
        override suspend fun article(articleKey: MicroBlogKey): UiArticle =
            invoker
                .invoke(
                    capabilityId = PluginAbiV1.Capabilities.ARTICLE,
                    operation = "detail",
                    request = EntityRequestV1(articleKey.toWire()),
                    requestSerializer = EntityRequestV1.serializer(),
                    responseSerializer = ArticleV1.serializer(),
                    validate = ArticleV1::requireValid,
                ).let(mapper::article)

        override fun articleComments(articleKey: MicroBlogKey): RemoteLoader<UiTimelineV2> =
            entityTimelineLoader(PluginAbiV1.Capabilities.ARTICLE, "comments", articleKey)
    }

    private inner class GalleryAdapter : GalleryDataSource {
        override suspend fun ugoiraMetadata(statusKey: MicroBlogKey): UgoiraMetadata {
            capabilities.requireOperation(PluginAbiV1.Capabilities.GALLERY, "ugoiraMetadata")
            require(plugin.installed.manifest.permissions.mediaNetwork) { "Plugin has no media network permission" }
            val value =
                invoker.invoke(
                    capabilityId = PluginAbiV1.Capabilities.GALLERY,
                    operation = "ugoiraMetadata",
                    request = EntityRequestV1(statusKey.toWire()),
                    requestSerializer = EntityRequestV1.serializer(),
                    responseSerializer = UgoiraMetadataV1.serializer(),
                    validate = UgoiraMetadataV1::requireValid,
                )
            return UgoiraMetadata(value.zipUrl, value.frames.map { UgoiraFrame(it.file, it.delayMillis) })
        }

        override fun galleryDetail(statusKey: MicroBlogKey): Cacheable<GalleryDetail> {
            val cache = MutableStateFlow<GalleryDetail?>(null)
            lateinit var detail: Cacheable<GalleryDetail>
            detail =
                Cacheable(
                    fetchSource = {
                        cache.value =
                            invoker
                                .invoke(
                                    capabilityId = PluginAbiV1.Capabilities.GALLERY,
                                    operation = "detail",
                                    request = EntityRequestV1(statusKey.toWire()),
                                    requestSerializer = EntityRequestV1.serializer(),
                                    responseSerializer = GalleryV1.serializer(),
                                    validate = GalleryV1::requireValid,
                                ).let(mapper::gallery)
                    },
                    cacheSource = {
                        channelFlow {
                            launch(start = CoroutineStart.UNDISPATCHED) {
                                galleryChanges.collect { key -> if (key == statusKey) detail.refresh() }
                            }
                            cache.filterNotNull().collect { send(it) }
                        }
                    },
                )
            return detail
        }

        override fun galleryComments(statusKey: MicroBlogKey): RemoteLoader<UiTimelineV2> =
            entityTimelineLoader(PluginAbiV1.Capabilities.GALLERY, "comments", statusKey)

        override fun galleryRecommendations(statusKey: MicroBlogKey): RemoteLoader<UiTimelineV2> =
            entityTimelineLoader(PluginAbiV1.Capabilities.GALLERY, "recommendations", statusKey)
    }

    private inner class MangaAdapter : MangaDataSource {
        private val mangaTokens = BoundedLruMap<MicroBlogKey, String>(MAX_MANGA_ENTITY_TOKENS)
        private val chapterTokens = BoundedLruMap<MangaChapterKey, String>(MAX_MANGA_CHAPTER_TOKENS)

        override val supportsComments: Boolean
            get() = capabilities.hasOperation(PluginAbiV1.Capabilities.MANGA, "comments")

        override val supportsRecommendations: Boolean
            get() = capabilities.hasOperation(PluginAbiV1.Capabilities.MANGA, "recommendations")

        override fun mangaDetail(mangaKey: MicroBlogKey): Cacheable<UiMangaDetail> {
            val mediaNetwork = plugin.installed.manifest.permissions.mediaNetwork
            val cache = MutableStateFlow<UiMangaDetail?>(null)
            lateinit var detail: Cacheable<UiMangaDetail>
            detail =
                Cacheable(
                    fetchSource = {
                        cache.value =
                            invoker
                                .invoke(
                                    capabilityId = PluginAbiV1.Capabilities.MANGA,
                                    operation = "detail",
                                    request = EntityRequestV1(mangaKey.toWire(), mangaTokens.get(mangaKey)).also { it.key.requireValid() },
                                    requestSerializer = EntityRequestV1.serializer(),
                                    responseSerializer = MangaV1.serializer(),
                                    validate = { it.requireValid(mediaNetwork = mediaNetwork) },
                                ).also { rememberTokens(mangaKey, it) }
                                .let(mapper::manga)
                    },
                    cacheSource = {
                        channelFlow {
                            launch(start = CoroutineStart.UNDISPATCHED) {
                                mangaChanges.collect { key ->
                                    if (key == mangaKey || key == cache.value?.mangaKey) detail.refresh()
                                }
                            }
                            cache.filterNotNull().collect { send(it) }
                        }
                    },
                )
            return detail
        }

        override suspend fun chapterPages(
            mangaKey: MicroBlogKey,
            chapterId: String,
        ): ImmutableList<UiMangaPage> =
            invokePages(
                mangaKey = mangaKey,
                chapterId = chapterId,
                offset = null,
                limit = null,
                cursor = null,
            ).second.let(mapper::mangaPages)

        override suspend fun chapterPagesChunk(
            mangaKey: MicroBlogKey,
            chapterId: String,
            offset: Int,
            limit: Int?,
            cursor: String?,
        ): MangaPagesChunk {
            val requestOffset = offset.takeUnless { cursor != null && it == 0 }
            val (request, response) =
                invokePages(
                    mangaKey = mangaKey,
                    chapterId = chapterId,
                    offset = requestOffset,
                    limit = limit,
                    cursor = cursor,
                )
            return mapper.mangaPagesChunk(response, request)
        }

        private suspend fun invokePages(
            mangaKey: MicroBlogKey,
            chapterId: String,
            offset: Int?,
            limit: Int?,
            cursor: String?,
        ): Pair<MangaPagesRequestV1, MangaPagesV1> {
            val mediaNetwork = plugin.installed.manifest.permissions.mediaNetwork
            require(mediaNetwork) { "Plugin has no media network permission" }
            val pageImageSupported = capabilities.hasOperation(PluginAbiV1.Capabilities.MANGA, "pageImage")
            val request =
                MangaPagesRequestV1(
                    key = mangaKey.toWire(),
                    chapterId = chapterId,
                    entityToken = mangaTokens.get(mangaKey),
                    chapterToken = chapterTokens.get(MangaChapterKey(mangaKey, chapterId)),
                    offset = offset,
                    limit = limit,
                    cursor = cursor,
                ).also(MangaPagesRequestV1::requireValid)
            val response =
                invoker.invoke(
                    capabilityId = PluginAbiV1.Capabilities.MANGA,
                    operation = "pages",
                    request = request,
                    requestSerializer = MangaPagesRequestV1.serializer(),
                    responseSerializer = MangaPagesV1.serializer(),
                    validate = { it.requireValid(mediaNetwork = mediaNetwork, pageImageSupported = pageImageSupported, request = request) },
                )
            return request to response
        }

        override suspend fun resolvePageMedia(
            mangaKey: MicroBlogKey,
            chapterId: String,
            pageId: String,
            pageToken: String,
        ): UiMedia =
            resolvePageMedia(
                mangaKey = mangaKey,
                chapterId = chapterId,
                pageId = pageId,
                pageToken = pageToken,
                attempt = 0,
                reason = MangaPageImageResolveReason.Initial,
                failedUrl = null,
            )

        override suspend fun resolvePageMedia(
            mangaKey: MicroBlogKey,
            chapterId: String,
            pageId: String,
            pageToken: String,
            attempt: Int,
            reason: MangaPageImageResolveReason,
            failedUrl: String?,
        ): UiMedia {
            capabilities.requireOperation(PluginAbiV1.Capabilities.MANGA, "pageImage")
            val mediaNetwork = plugin.installed.manifest.permissions.mediaNetwork
            require(mediaNetwork) { "Plugin has no media network permission" }
            val request =
                MangaPageImageRequestV1(
                    key = mangaKey.toWire(),
                    chapterId = chapterId,
                    pageId = pageId,
                    pageToken = pageToken,
                    entityToken = mangaTokens.get(mangaKey),
                    chapterToken = chapterTokens.get(MangaChapterKey(mangaKey, chapterId)),
                    attempt = attempt,
                    reason = reason.toWire(),
                    failedUrl = failedUrl,
                ).also(MangaPageImageRequestV1::requireValid)
            return invoker
                .invoke(
                    capabilityId = PluginAbiV1.Capabilities.MANGA,
                    operation = "pageImage",
                    request = request,
                    requestSerializer = MangaPageImageRequestV1.serializer(),
                    responseSerializer = MediaV1.serializer(),
                    workerLane = MANGA_PAGE_IMAGE_WORKER_LANE,
                    maxWorkers = MANGA_PAGE_IMAGE_MAX_WORKERS,
                    validate = { it.requireValidMangaPageMedia(mediaNetwork) },
                ).let(mapper::mangaPageMedia)
        }

        override fun mangaComments(mangaKey: MicroBlogKey): RemoteLoader<UiTimelineV2> {
            if (!supportsComments) return notSupported()
            return entityTimelineLoader(PluginAbiV1.Capabilities.MANGA, "comments", mangaKey) {
                mangaTokens.get(mangaKey)
            }
        }

        override fun mangaRecommendations(mangaKey: MicroBlogKey): RemoteLoader<UiTimelineV2> {
            if (!supportsRecommendations) return notSupported()
            return entityTimelineLoader(PluginAbiV1.Capabilities.MANGA, "recommendations", mangaKey) {
                mangaTokens.get(mangaKey)
            }
        }

        private fun rememberTokens(
            requestedKey: MicroBlogKey,
            value: MangaV1,
        ) {
            val keys = linkedSetOf(requestedKey, value.key.toKey())
            mangaTokens.putAllAndEvict(keys.associateWith { value.entityToken })
            val allChapters = value.chapters ?: value.chapterGroups?.flatMap(MangaChapterGroupV1::chapters).orEmpty()
            if (allChapters.isNotEmpty()) {
                val updates = LinkedHashMap<MangaChapterKey, String?>(allChapters.size * keys.size)
                for (key in keys) {
                    for (chapter in allChapters) {
                        updates[MangaChapterKey(key, chapter.id)] = chapter.entityToken
                    }
                }
                chapterTokens.putAllAndEvict(updates)
            }
        }
    }

    internal inner class DynamicTabCatalog(
        account: MicroBlogKey,
        spec: TimelineSpec<PluginTimelineDataV1>,
    ) : PinnableTimelineTabDataSource {
        internal val loader =
            object : RemoteLoader<TimelineCandidate<*>> {
                override suspend fun load(
                    pageSize: Int,
                    request: PagingRequest,
                ): PagingResult<TimelineCandidate<*>> {
                    val pageRequest = request.toWire(pageSize)
                    if (!pageRequest.direction.isSupportedBy(capabilities.directions(PluginAbiV1.Capabilities.TAB_CATALOG, "page"))) {
                        return PagingResult(endOfPaginationReached = true)
                    }
                    val page =
                        invoker
                            .invoke(
                                capabilityId = PluginAbiV1.Capabilities.TAB_CATALOG,
                                operation = "page",
                                request = pageRequest,
                                requestSerializer = PageRequestV1.serializer(),
                                responseSerializer = PageV1.serializer(TimelineSectionV1.serializer()),
                                validate = { value -> value.requireValid(TimelineSectionV1::requireValid) },
                            )
                    val candidates =
                        page.items.flatMap { section ->
                            section.timelines.items.map { timeline ->
                                val data = PluginTimelineDataV1(account, timeline.id, timeline.parameters)
                                val title = timeline.title.toUiText(plugin.installed.pluginId)
                                val icon = mapper.tabIcon(timeline.icon, timeline.iconUrl)
                                when (timeline.display) {
                                    TimelineDisplayV1.List -> spec.candidate(data, title, icon)
                                    TimelineDisplayV1.Grid -> spec.galleryCandidate(data, title, icon)
                                }
                            }
                        }
                    return PagingResult(
                        data = candidates,
                        nextKey = page.olderCursor.takeUnless { page.endReached },
                        previousKey = page.newerCursor,
                    )
                }
            }

        override val pinnableTimelineTabs: List<PinnableTimelineTabSection> =
            listOf(
                PinnableTimelineTabSection(
                    title =
                        plugin.installed.manifest.socialPlatform.name
                            .toUiText(plugin.installed.pluginId),
                    data =
                        Pager(
                            config = PagingConfig(pageSize = 20),
                            pagingSourceFactory = loader::toPagingSource,
                        ).flow,
                ),
            )
    }

    private fun entityTimelineLoader(
        capability: String,
        operation: String,
        key: MicroBlogKey,
        entityToken: () -> String? = { null },
    ): RemoteLoader<UiTimelineV2> =
        invoker.timelineLoader(
            capability = capability,
            operation = operation,
            identity = listOf(key.id, key.host),
            directions = capabilities.directions(capability, operation),
            load = { pageSize, request ->
                invoker.invoke(
                    capabilityId = capability,
                    operation = operation,
                    request = EntityPageRequestV1(key.toWire(), request.toWire(pageSize), entityToken()),
                    requestSerializer = EntityPageRequestV1.serializer(),
                    responseSerializer = PageV1.serializer(TimelineItemV1.serializer()),
                    validate = { page -> page.requireValid { it.requireValid() } },
                )
            },
            map = mapper::timelineItem,
            collapseReplies = capability == PluginAbiV1.Capabilities.LIST,
        )

    private suspend fun entityProfilePage(
        operation: String,
        key: MicroBlogKey,
        pageSize: Int,
        request: PagingRequest,
        entityToken: String? = null,
    ): PagingResult<UiProfile> {
        val pageRequest = request.toWire(pageSize)
        if (!pageRequest.direction.isSupportedBy(capabilities.directions(PluginAbiV1.Capabilities.LIST, operation))) {
            return PagingResult(endOfPaginationReached = true)
        }
        val page =
            invoker
                .invoke(
                    capabilityId = PluginAbiV1.Capabilities.LIST,
                    operation = operation,
                    request = EntityPageRequestV1(key.toWire(), pageRequest, entityToken),
                    requestSerializer = EntityPageRequestV1.serializer(),
                    responseSerializer = PageV1.serializer(ProfileV1.serializer()),
                    validate = { value -> value.requireValid(ProfileV1::requireValid) },
                )
        return page.toPagingResult(mapper::profile)
    }

    private suspend fun <Wire : Any, Ui : Any> invokePage(
        capability: String,
        operation: String,
        page: PageRequestV1,
        serializer: kotlinx.serialization.KSerializer<Wire>,
        validate: (Wire) -> Unit,
        map: (Wire) -> Ui,
        entity: MicroBlogKey? = null,
        onItem: (Wire) -> Unit = {},
    ): PagingResult<Ui> {
        if (!page.direction.isSupportedBy(capabilities.directions(capability, operation))) {
            return PagingResult(endOfPaginationReached = true)
        }
        val response =
            if (entity == null) {
                invoker.invoke(
                    capabilityId = capability,
                    operation = operation,
                    request = page,
                    requestSerializer = PageRequestV1.serializer(),
                    responseSerializer = PageV1.serializer(serializer),
                    validate = { value -> value.requireValid(validate) },
                )
            } else {
                invoker.invoke(
                    capabilityId = capability,
                    operation = operation,
                    request = EntityPageRequestV1(entity.toWire(), page),
                    requestSerializer = EntityPageRequestV1.serializer(),
                    responseSerializer = PageV1.serializer(serializer),
                    validate = { value -> value.requireValid(validate) },
                )
            }
        response.items.forEach(onItem)
        return response.toPagingResult(map)
    }
}

@kotlinx.serialization.Serializable
internal data class PluginTimelineDataV1(
    override val accountKey: MicroBlogKey,
    val timelineId: String,
    val parameters: Map<String, String> = emptyMap(),
) : TimelineSpec.AccountData

private fun MicroBlogKey.toWire(): EntityKeyV1 = EntityKeyV1(id, host)

private fun EntityKeyV1.toKey(): MicroBlogKey = MicroBlogKey(id, host)

private data class ListAccess(
    val entityToken: String?,
    val readOnly: Boolean,
)

private fun SocialListV1.toListAccess(): ListAccess = ListAccess(entityToken, readOnly == true)

private fun NotificationFilter.toWire(): String? =
    when (this) {
        NotificationFilter.All -> null
        NotificationFilter.Mention -> "mention"
        NotificationFilter.Comment -> "comment"
        NotificationFilter.Like -> "like"
    }

private fun NotificationFilterKindV1.toHost(): NotificationFilter =
    when (this) {
        NotificationFilterKindV1.All -> NotificationFilter.All
        NotificationFilterKindV1.Mention -> NotificationFilter.Mention
        NotificationFilterKindV1.Comment -> NotificationFilter.Comment
        NotificationFilterKindV1.Like -> NotificationFilter.Like
    }

private fun RelationActionKindV1.toHost(): RelationActionType =
    when (this) {
        RelationActionKindV1.Follow -> RelationActionType.Follow
        RelationActionKindV1.Block -> RelationActionType.Block
        RelationActionKindV1.Mute -> RelationActionType.Mute
    }

private fun <Wire : Any, Ui : Any> PageV1<Wire>.toPagingResult(map: (Wire) -> Ui): PagingResult<Ui> =
    PagingResult(
        data = items.map(map),
        nextKey = olderCursor.takeUnless { endReached },
        previousKey = newerCursor,
    )

private const val MAX_MANGA_ENTITY_TOKENS = 128
private const val MAX_MANGA_CHAPTER_TOKENS = 8_192
private const val MANGA_PAGE_IMAGE_WORKER_LANE = "manga.pageImage"
private const val MANGA_PAGE_IMAGE_MAX_WORKERS = 3

private data class MangaChapterKey(
    val mangaKey: MicroBlogKey,
    val chapterId: String,
)

private fun MangaPageImageResolveReason.toWire(): MangaPageImageReasonV1 =
    when (this) {
        MangaPageImageResolveReason.Initial -> MangaPageImageReasonV1.Initial
        MangaPageImageResolveReason.ResolveRetry -> MangaPageImageReasonV1.ResolveRetry
        MangaPageImageResolveReason.ImageLoadFailed -> MangaPageImageReasonV1.ImageLoadFailed
    }

internal class BoundedLruMap<K : Any, V : Any>(
    private val maxEntries: Int,
) {
    private class Snapshot<K, V>(
        val map: Map<K, V>,
        val lastKey: K?,
    )

    private val state = MutableStateFlow(Snapshot<K, V>(emptyMap(), null))

    fun get(key: K): V? {
        val snapshot = state.value
        val existing = snapshot.map[key] ?: return null
        if (snapshot.lastKey == key) return existing
        var resolved: V? = null
        state.update { current ->
            val value = current.map[key]
            resolved = value
            if (value == null || current.lastKey == key) {
                current
            } else {
                val next =
                    LinkedHashMap<K, V>(current.map.size).apply {
                        for ((k, v) in current.map) {
                            if (k != key) put(k, v)
                        }
                        put(key, value)
                    }
                Snapshot(next, key)
            }
        }
        return resolved
    }

    fun putAllAndEvict(updates: Map<K, V?>) {
        if (updates.isEmpty()) return
        state.update { current ->
            val next = LinkedHashMap<K, V>(minOf(current.map.size + updates.size, maxEntries + 1))
            for ((k, v) in current.map) {
                if (k !in updates) next[k] = v
            }
            for ((k, v) in updates) {
                if (v != null) next[k] = v
            }
            while (next.size > maxEntries) {
                val eldest = next.keys.first()
                next.remove(eldest)
            }
            Snapshot(next, next.keys.lastOrNull())
        }
    }

    val size: Int
        get() = state.value.map.size
}
