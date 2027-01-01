package dev.dimension.flare.feature.plugin.adapter

import dev.dimension.flare.data.datasource.microblog.ActionMenu
import dev.dimension.flare.data.datasource.microblog.ComposeType
import dev.dimension.flare.data.datasource.microblog.PostActionFamily
import dev.dimension.flare.data.datasource.microblog.PostEvent
import dev.dimension.flare.data.datasource.microblog.SemanticPostAction
import dev.dimension.flare.data.datasource.microblog.datasource.GalleryDetail
import dev.dimension.flare.data.datasource.microblog.datasource.GalleryOrientation
import dev.dimension.flare.data.datasource.microblog.datasource.MangaPagesChunk
import dev.dimension.flare.data.datasource.microblog.semanticPostActionMenu
import dev.dimension.flare.data.model.IconType
import dev.dimension.flare.data.model.PostMediaLayout
import dev.dimension.flare.data.model.ProxyRef
import dev.dimension.flare.feature.plugin.abi.PluginAbiV1
import dev.dimension.flare.feature.plugin.manifest.toUiText
import dev.dimension.flare.feature.plugin.wire.ActionDescriptorV1
import dev.dimension.flare.feature.plugin.wire.ArticleBlockV1
import dev.dimension.flare.feature.plugin.wire.ArticleV1
import dev.dimension.flare.feature.plugin.wire.DirectMessageBodyV1
import dev.dimension.flare.feature.plugin.wire.DirectMessageRoomV1
import dev.dimension.flare.feature.plugin.wire.DirectMessageV1
import dev.dimension.flare.feature.plugin.wire.GalleryOrientationV1
import dev.dimension.flare.feature.plugin.wire.GalleryV1
import dev.dimension.flare.feature.plugin.wire.HashtagV1
import dev.dimension.flare.feature.plugin.wire.HostIconV1
import dev.dimension.flare.feature.plugin.wire.MangaChapterV1
import dev.dimension.flare.feature.plugin.wire.MangaPageV1
import dev.dimension.flare.feature.plugin.wire.MangaPagesRequestV1
import dev.dimension.flare.feature.plugin.wire.MangaPagesV1
import dev.dimension.flare.feature.plugin.wire.MangaReadingDirectionV1
import dev.dimension.flare.feature.plugin.wire.MangaStatusV1
import dev.dimension.flare.feature.plugin.wire.MangaTagV1
import dev.dimension.flare.feature.plugin.wire.MangaV1
import dev.dimension.flare.feature.plugin.wire.MediaClickPolicyV1
import dev.dimension.flare.feature.plugin.wire.MediaTypeV1
import dev.dimension.flare.feature.plugin.wire.MediaV1
import dev.dimension.flare.feature.plugin.wire.MessageV1
import dev.dimension.flare.feature.plugin.wire.NavigationTargetV1
import dev.dimension.flare.feature.plugin.wire.PostDetailTypeV1
import dev.dimension.flare.feature.plugin.wire.PostReferenceTypeV1
import dev.dimension.flare.feature.plugin.wire.PostV1
import dev.dimension.flare.feature.plugin.wire.ProfileV1
import dev.dimension.flare.feature.plugin.wire.RelationV1
import dev.dimension.flare.feature.plugin.wire.RichTextFormatV1
import dev.dimension.flare.feature.plugin.wire.RichTextV1
import dev.dimension.flare.feature.plugin.wire.SemanticActionV1
import dev.dimension.flare.feature.plugin.wire.SocialListV1
import dev.dimension.flare.feature.plugin.wire.TimelineDisplayV1
import dev.dimension.flare.feature.plugin.wire.TimelineItemV1
import dev.dimension.flare.feature.plugin.wire.TimelineUserV1
import dev.dimension.flare.feature.plugin.wire.requireValid
import dev.dimension.flare.feature.plugin.wire.requireValidMangaPageMedia
import dev.dimension.flare.feature.plugin.wire.toHost
import dev.dimension.flare.feature.plugin.wire.validatedHtml
import dev.dimension.flare.model.AccountType
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.model.ReferenceType
import dev.dimension.flare.ui.model.ClickEvent
import dev.dimension.flare.ui.model.MangaReadingDirection
import dev.dimension.flare.ui.model.UiArticle
import dev.dimension.flare.ui.model.UiArticleAuthor
import dev.dimension.flare.ui.model.UiArticleBlock
import dev.dimension.flare.ui.model.UiArticleContentGateReason
import dev.dimension.flare.ui.model.UiCard
import dev.dimension.flare.ui.model.UiDMItem
import dev.dimension.flare.ui.model.UiDMRoom
import dev.dimension.flare.ui.model.UiHandle
import dev.dimension.flare.ui.model.UiHashtag
import dev.dimension.flare.ui.model.UiIcon
import dev.dimension.flare.ui.model.UiList
import dev.dimension.flare.ui.model.UiMangaChapter
import dev.dimension.flare.ui.model.UiMangaChapterGroup
import dev.dimension.flare.ui.model.UiMangaDetail
import dev.dimension.flare.ui.model.UiMangaPage
import dev.dimension.flare.ui.model.UiMangaStatus
import dev.dimension.flare.ui.model.UiMangaTag
import dev.dimension.flare.ui.model.UiMangaTagGroup
import dev.dimension.flare.ui.model.UiMedia
import dev.dimension.flare.ui.model.UiNumber
import dev.dimension.flare.ui.model.UiPoll
import dev.dimension.flare.ui.model.UiProfile
import dev.dimension.flare.ui.model.UiRelation
import dev.dimension.flare.ui.model.UiTimelineV2
import dev.dimension.flare.ui.model.UiTranslatableText
import dev.dimension.flare.ui.model.asType
import dev.dimension.flare.ui.model.uiArticleContentOf
import dev.dimension.flare.ui.model.withProxy
import dev.dimension.flare.ui.render.RenderContent
import dev.dimension.flare.ui.render.RenderRun
import dev.dimension.flare.ui.render.UiRichText
import dev.dimension.flare.ui.render.toUi
import dev.dimension.flare.ui.render.toUiPlainText
import dev.dimension.flare.ui.render.uiRichTextOf
import dev.dimension.flare.ui.route.DeeplinkRoute
import dev.dimension.flare.ui.route.TimelinePageDisplay
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toPersistentList
import kotlinx.collections.immutable.toPersistentMap
import kotlin.time.Instant

internal class PluginWireMapperV1(
    private val pluginId: String,
    private val platformId: String,
    private val accountKey: MicroBlogKey?,
    private val originHost: String,
    private val capabilities: PluginSessionCapabilitiesV1,
    private val mediaNetwork: Boolean = false,
    private val platformIcon: IconType = UiIcon.World.asType(),
    private val supportedComposeTypes: Set<ComposeType> = emptySet(),
    private val packageHash: String = "",
    private val defaultMediaLayout: PostMediaLayout = PostMediaLayout.Grid,
    private val defaultShowGalleryContent: Boolean = false,
) {
    private val accountType: AccountType = accountKey?.let(AccountType::Specific) ?: AccountType.GuestPlugin(platformId, originHost)
    private val mediaProxy = ProxyRef.forAccountType(accountType)

    fun tabIcon(
        icon: HostIconV1,
        iconUrl: String?,
    ): IconType {
        val fallback = icon.toUiIcon()
        val resolvedUrl = iconUrl?.trim()?.takeIf(String::isNotBlank) ?: return fallback.asType()
        requireMediaUrl(resolvedUrl)
        return IconType.Url(url = resolvedUrl, fallback = fallback, proxy = mediaProxy, pluginId = pluginId)
    }

    fun cachedProfile(value: ProfileV1): UiProfile =
        profile(
            if (mediaNetwork) {
                value
            } else {
                value.copy(
                    avatarUrl = null,
                    bannerUrl = null,
                    displayNameRichText = value.displayNameRichText?.withoutMedia(),
                    description = value.description?.withoutMedia(),
                    fields = value.fields.map { it.copy(value = it.value.withoutMedia()) },
                )
            },
        )

    private fun RichTextV1.withoutMedia(): RichTextV1 =
        when (format) {
            RichTextFormatV1.Plain -> this
            RichTextFormatV1.Html -> RichTextV1(value = validatedHtml("https://$originHost/").text())
        }

    fun profile(value: ProfileV1): UiProfile {
        value.requireValid()
        val key =
            MicroBlogKey(
                id = value.key.id,
                host = if (value.key.host.equals(originHost, ignoreCase = true)) originHost else value.key.host,
            )
        val handleHost =
            value.handle
                .trim()
                .removePrefix("@")
                .substringAfterLast('@', missingDelimiterValue = value.key.host)
                .takeIf(String::isNotBlank)
                ?: value.key.host
        return UiProfile(
            pluginId = pluginId,
            key = key,
            handle = UiHandle(value.handle, handleHost),
            avatar = value.avatarUrl.toUiImage(),
            nameInternal =
                value.displayNameRichText?.toUiDisplayName(value.sourceLanguages)?.takeUnless { it.raw.isBlank() }
                    ?: value.displayName.toUiPlainText(value.sourceLanguages),
            platformId = platformId,
            platformIcon = platformIcon,
            url = value.url?.trim()?.takeIf { it.isNotEmpty() },
            clickEvent =
                if (capabilities.canExpose(PluginAbiV1.Capabilities.PROFILE)) {
                    ClickEvent.Deeplink(DeeplinkRoute.Profile.User(accountType, key))
                } else {
                    value.url?.takeIf(String::isNotBlank)?.let { target(NavigationTargetV1.Link(it)) } ?: ClickEvent.Noop
                },
            banner = value.bannerUrl.toUiImage(),
            description = value.description?.toUi(value.sourceLanguages),
            sourceLanguages = value.sourceLanguages.toImmutableList(),
            matrices =
                UiProfile.Matrices(
                    fansCount = value.followersCount ?: 0,
                    followsCount = value.followingCount ?: 0,
                    statusesCount = value.postsCount ?: 0,
                ),
            mark =
                buildList {
                    if (value.verified == true) add(UiProfile.Mark.Verified)
                    if (value.cat == true) add(UiProfile.Mark.Cat)
                    if (value.locked) add(UiProfile.Mark.Locked)
                    if (value.bot) add(UiProfile.Mark.Bot)
                }.toPersistentList(),
            clearedMarks =
                buildList {
                    if (value.verified == false) add(UiProfile.Mark.Verified)
                    if (value.cat == false) add(UiProfile.Mark.Cat)
                }.toPersistentList(),
            bottomContent =
                value.fields
                    .takeIf { it.isNotEmpty() }
                    ?.associate { it.name to it.value.toUi() }
                    ?.toPersistentMap()
                    ?.let(UiProfile.BottomContent::Fields),
        )
    }

    fun post(value: PostV1): UiTimelineV2.TimelinePostItem {
        value.requireValid()
        return UiTimelineV2.TimelinePostItem(post = value.toUiPost())
    }

    fun timelineItem(value: TimelineItemV1): UiTimelineV2? {
        value.requireValid()
        return when (value) {
            TimelineItemV1.Unknown -> {
                null
            }

            is TimelineItemV1.Post -> {
                timelinePost(value)
            }

            is TimelineItemV1.Feed -> {
                value.feed.let { feed ->
                    requireMediaUrl(feed.source.iconUrl)
                    val description = feed.description?.toUi()
                    UiTimelineV2.Feed(
                        title = feed.title,
                        description = description?.innerText,
                        descriptionHtml =
                            feed.description
                                ?.takeIf { it.format == RichTextFormatV1.Html }
                                ?.validatedHtml("https://$originHost/")
                                ?.html(),
                        url = feed.url,
                        sourceLanguages = feed.sourceLanguages.toImmutableList(),
                        createdAt = Instant.parse(feed.createdAt).toUi(),
                        source = UiTimelineV2.Feed.Source(feed.source.name, feed.source.iconUrl, mediaProxy),
                        media = feed.media?.toUi(false) as? UiMedia.Image,
                        clickEvent = target(feed.target ?: NavigationTargetV1.Link(feed.url)),
                        accountType = accountType,
                        pluginId = pluginId,
                        preferredShowGalleryContent = feed.showGalleryContent ?: defaultShowGalleryContent,
                    )
                }
            }

            is TimelineItemV1.User -> {
                user(value.user)
            }

            is TimelineItemV1.UserList -> {
                value.userList.let {
                    UiTimelineV2.UserList(
                        message = it.message?.let(::message),
                        users = it.users.map(::profile).toImmutableList(),
                        createdAt = Instant.parse(it.createdAt).toUi(),
                        statusKey = rowKey("userList", it.key),
                        post = it.post?.toUiPost(),
                        accountType = accountType,
                    )
                }
            }

            is TimelineItemV1.Message -> {
                message(value.message)
            }
        }
    }

    private fun timelinePost(value: TimelineItemV1.Post): UiTimelineV2.TimelinePostItem =
        UiTimelineV2.TimelinePostItem(
            post = value.post.toUiPost(),
            presentation =
                value.presentation.let {
                    UiTimelineV2.PostPresentation(
                        message = it.message?.let(::message),
                        inlineParents =
                            it.inlineParents
                                .flatMap { parent ->
                                    val mapped = timelinePost(parent)
                                    mapped.presentation.inlineParents +
                                        mapped.copy(
                                            presentation =
                                                mapped.presentation.copy(
                                                    inlineParents = persistentListOf(),
                                                    replyPreview = null,
                                                ),
                                        )
                                }.distinctBy { parent -> parent.statusKey }
                                .toImmutableList(),
                        quotes = it.quotes.map { post -> post.toUiPost() }.toImmutableList(),
                        repost = it.repost?.toUiPost(),
                        notificationKey = it.notificationKey?.let { key -> rowKey("notification", key) },
                        replyPreview =
                            it.replyPreview?.let { preview ->
                                val items = preview.items.map { reply -> reply.toUiPost() }.distinctBy { reply -> reply.statusKey }
                                val target = preview.target?.let(::target) as? ClickEvent.Deeplink
                                UiTimelineV2
                                    .ReplyPreview(items.toImmutableList(), target, preview.totalCount)
                                    .takeIf { items.isNotEmpty() || target != null }
                            },
                    )
                },
        )

    private fun rowKey(
        kind: String,
        key: dev.dimension.flare.feature.plugin.wire.EntityKeyV1,
    ): MicroBlogKey = MicroBlogKey("plugin:$pluginId:$kind:${key.id}", key.host)

    private fun message(value: MessageV1): UiTimelineV2.Message =
        UiTimelineV2.Message(
            user = value.actor?.let(::profile),
            statusKey = rowKey("message", value.key),
            icon = value.icon.toUiIcon(),
            type =
                when {
                    value.text != null -> {
                        UiTimelineV2.Message.Type.Raw(value.text)
                    }

                    value.kind != null -> {
                        UiTimelineV2.Message.Type.Localized(
                            UiTimelineV2.Message.Type.Localized.MessageId
                                .valueOf(value.kind.name),
                            value.args.toImmutableList(),
                        )
                    }

                    else -> {
                        UiTimelineV2.Message.Type.Unknown(requireNotNull(value.unknownType))
                    }
                },
            createdAt = Instant.parse(value.createdAt).toUi(),
            clickEvent = value.target?.let(::target) ?: value.actor?.let(::profile)?.clickEvent ?: ClickEvent.Noop,
            accountType = accountType,
        )

    fun user(value: TimelineUserV1): UiTimelineV2.User {
        val row = rowKey("user", value.key)
        return UiTimelineV2.User(
            message = value.message?.let(::message),
            value = profile(value.profile),
            createdAt = Instant.parse(value.createdAt).toUi(),
            statusKey = row,
            button = userButtons(value.buttons, row, value.profile.key.toMicroBlogKey()),
            accountType = accountType,
        )
    }

    fun userButtons(
        actions: List<ActionDescriptorV1>,
        row: MicroBlogKey,
        profile: MicroBlogKey,
    ) = actions
        .map { action ->
            val enabled = action.enabled && accountKey != null && capabilities.hasOperation(PluginAbiV1.Capabilities.RELATION, "mutate")
            ActionMenu.Item(
                icon = action.action.toUiIcon(),
                text = ActionMenu.Item.Text.Raw(requireNotNull(action.label)),
                enabled = enabled,
                count = action.count?.let(::UiNumber),
                color =
                    ActionMenu.Item.Color.PrimaryColor
                        .takeIf { action.active == true },
                clickEvent =
                    if (enabled) {
                        ClickEvent.event(
                            accountKey,
                            PostEvent.PluginAction(
                                postKey = row,
                                entityKey = profile,
                                action = action.action.name,
                                actionToken = action.actionToken,
                                profileAction = true,
                            ),
                        )
                    } else {
                        ClickEvent.Noop
                    },
            )
        }.toImmutableList()

    private fun target(value: NavigationTargetV1): ClickEvent {
        val route =
            when (value) {
                NavigationTargetV1.Unknown -> {
                    null
                }

                is NavigationTargetV1.TimelinePage -> {
                    DeeplinkRoute.Timeline
                        .Page(
                            accountType = accountType,
                            pluginId = pluginId,
                            platformId = platformId,
                            packageHash = packageHash,
                            pageId = value.pageId,
                            title = value.title.toUiText(pluginId),
                            parameters = value.parameters,
                            display =
                                when (value.display) {
                                    TimelineDisplayV1.List -> TimelinePageDisplay.List
                                    TimelineDisplayV1.Grid -> TimelinePageDisplay.Grid
                                },
                        ).takeIf { capabilities.canExpose(PluginAbiV1.Capabilities.TIMELINE_PAGE) }
                }

                is NavigationTargetV1.Link -> {
                    DeeplinkRoute.OpenLinkDirectly(value.url)
                }

                is NavigationTargetV1.Post -> {
                    DeeplinkRoute.Status
                        .Detail(value.key.toMicroBlogKey(), accountType)
                        .takeIf { capabilities.canExpose(PluginAbiV1.Capabilities.POST) }
                }

                is NavigationTargetV1.Profile -> {
                    DeeplinkRoute.Profile
                        .User(accountType, value.key.toMicroBlogKey())
                        .takeIf { capabilities.canExpose(PluginAbiV1.Capabilities.PROFILE) }
                }

                is NavigationTargetV1.Article -> {
                    DeeplinkRoute
                        .Article(accountType, value.key.toMicroBlogKey())
                        .takeIf { capabilities.canExpose(PluginAbiV1.Capabilities.ARTICLE) }
                }

                is NavigationTargetV1.Gallery -> {
                    DeeplinkRoute.Gallery
                        .Detail(value.key.toMicroBlogKey(), accountType)
                        .takeIf { capabilities.canExpose(PluginAbiV1.Capabilities.GALLERY) }
                }

                is NavigationTargetV1.Manga -> {
                    DeeplinkRoute.Manga
                        .Detail(value.key.toMicroBlogKey(), accountType)
                        .takeIf { capabilities.canExpose(PluginAbiV1.Capabilities.MANGA) }
                }

                is NavigationTargetV1.MangaChapter -> {
                    DeeplinkRoute.Manga
                        .Reader(value.key.toMicroBlogKey(), value.chapterId, null, accountType)
                        .takeIf { capabilities.canExpose(PluginAbiV1.Capabilities.MANGA) }
                }
            }
        return route?.let { ClickEvent.Deeplink(it) } ?: ClickEvent.Noop
    }

    fun hashtag(value: HashtagV1): UiHashtag {
        require(value.name.isNotBlank() && value.name.length <= 1_024) { "Invalid plugin hashtag" }
        value.url.requireHttpsUrl()
        return UiHashtag(
            hashtag = value.name,
            description = value.url,
            searchContent = value.name,
        )
    }

    fun relation(value: RelationV1): UiRelation =
        UiRelation(
            following = value.following,
            isFans = value.followedBy,
            blocking = value.blocking,
            blockedBy = value.blockedBy,
            muted = value.muting,
            hasPendingFollowRequestFromYou = value.hasPendingFollowRequestFromYou,
            hasPendingFollowRequestToYou = value.hasPendingFollowRequestToYou,
        )

    fun socialList(value: SocialListV1): UiList.List {
        value.requireValid()
        requireMediaUrl(value.avatarUrl)
        return UiList.List(
            id = value.id,
            title = value.title,
            description = value.description,
            avatar = value.avatarUrl?.takeIf(String::isNotBlank),
            creator = value.creator?.let(::profile),
            readonly = value.readOnly == true,
            proxy = mediaProxy,
            pluginId = pluginId,
        )
    }

    fun directMessageRoom(value: DirectMessageRoomV1): UiDMRoom {
        require(value.unreadCount >= 0 && value.participants.size <= 256) { "Invalid plugin direct-message room" }
        return UiDMRoom(
            pluginId = pluginId,
            key = value.key.toMicroBlogKey(),
            users = value.participants.map(::profile).toImmutableList(),
            lastMessage = value.lastMessage?.let(::directMessage),
            unreadCount = value.unreadCount.toLong(),
        )
    }

    fun directMessage(value: DirectMessageV1): UiDMItem =
        UiDMItem(
            pluginId = pluginId,
            key = value.key.toMicroBlogKey(),
            user = profile(value.sender),
            content =
                when (val body = value.body) {
                    is DirectMessageBodyV1.Media -> body.media.toUi(false)?.let(UiDMItem.Message::Media)
                    is DirectMessageBodyV1.Post -> UiDMItem.Message.Status(body.post.toUiPost())
                    DirectMessageBodyV1.Deleted -> UiDMItem.Message.Deleted
                    null -> null
                } ?: UiDMItem.Message.Text(value.content.toUi()),
            timestamp = Instant.parse(value.createdAt).toUi(),
            isFromMe = value.fromCurrentAccount,
            sendState = null,
            showSender = true,
        )

    fun article(value: ArticleV1): UiArticle {
        val content =
            if (value.blocks.isEmpty()) {
                val richText = value.content.toUi()
                uiArticleContentOf(richText.toArticleBlocks(value.key.id), richText.raw)
            } else {
                uiArticleContentOf(value.blocks.flatMapIndexed { index, block -> block.toUiBlocks("${value.key.id}:$index") })
            }
        return UiArticle(
            pluginId = pluginId,
            key = value.key.id,
            title = value.title,
            content = content,
            cover = value.coverUrl.toUiImage(),
            publishDate = value.createdAt?.let(Instant::parse)?.toUi(),
            author =
                value.author?.let(::profile)?.let { UiArticleAuthor.Profile(it) }
                    ?: value.attribution?.let {
                        requireMediaUrl(it.iconUrl)
                        UiArticleAuthor.Rss(it.siteName, it.byline, it.iconUrl, mediaProxy)
                    },
            sourceUrl = value.url,
        )
    }

    private fun UiRichText.toArticleBlocks(key: String): List<UiArticleBlock> =
        renderRuns.mapIndexed { index, content ->
            val blockKey = "$key:$index"
            when (content) {
                is RenderContent.Text -> UiArticleBlock.Text(key = blockKey, content = content)
                is RenderContent.BlockImage -> UiArticleBlock.Image(key = blockKey, media = content.media)
            }
        }

    private fun ArticleBlockV1.toUiBlocks(key: String): List<UiArticleBlock> =
        when (this) {
            is ArticleBlockV1.Text -> {
                content.toUi().toArticleBlocks(key)
            }

            is ArticleBlockV1.Image -> {
                listOf(UiArticleBlock.Image(key, media.toUi(false) as UiMedia.Image))
            }

            is ArticleBlockV1.Video -> {
                listOf(UiArticleBlock.Video(key, media.toUi(false) as UiMedia.Video))
            }

            is ArticleBlockV1.File -> {
                requireMediaUrl(url)
                listOf(
                    UiArticleBlock.File(
                        key = key,
                        name = name,
                        url = url,
                        sizeBytes = sizeBytes,
                        extension = extension,
                        customHeaders = customHeaders.takeIf { it.isNotEmpty() }?.toPersistentMap(),
                        proxy = mediaProxy,
                    ),
                )
            }

            is ArticleBlockV1.Embed -> {
                requireMediaUrl(imageUrl)
                listOf(
                    UiArticleBlock.Embed(
                        key = key,
                        url = url,
                        title = title,
                        description = description,
                        imageUrl = imageUrl,
                        proxy = mediaProxy,
                    ),
                )
            }

            is ArticleBlockV1.ContentGate -> {
                listOf(
                    UiArticleBlock.ContentGate(
                        key,
                        UiArticleContentGateReason.SubscriptionRequired(platformId, feeRequired),
                        actionUrl,
                    ),
                )
            }
        }

    fun gallery(value: GalleryV1): GalleryDetail {
        value.url.requireHttpsUrl()
        val images = value.images.mapNotNull { it.toUi(value.actions.any { action -> action.active == true }) }
        val bookmark =
            value.actions.firstOrNull {
                it.action == SemanticActionV1.Bookmark || it.action == SemanticActionV1.Unbookmark
            }
        val key = value.key.toMicroBlogKey()
        return GalleryDetail(
            orientation =
                when (value.orientation) {
                    GalleryOrientationV1.Horizontal -> GalleryOrientation.Horizontal
                    GalleryOrientationV1.Vertical -> GalleryOrientation.Vertical
                },
            statusKey = key,
            accountType = accountType,
            url = value.url,
            images = images.toImmutableList(),
            title = value.title,
            author = value.author?.let(::profile),
            createdAt = Instant.parse(value.createdAt).toUi(),
            content = value.content?.toUi(),
            isBookmarked = bookmark?.active == true || bookmark?.action == SemanticActionV1.Unbookmark,
            bookmarkAction =
                accountKey
                    ?.takeIf { capabilities.hasOperation(PluginAbiV1.Capabilities.POST, "mutate") }
                    ?.let { account ->
                        bookmark?.takeIf { it.enabled }?.toSemanticPostAction()?.let { action ->
                            semanticPostActionMenu(key, action, bookmark.actionToken, bookmark.count ?: 0, account).clickEvent
                        }
                    } ?: ClickEvent.Noop,
            matrix =
                value.actions
                    .mapNotNull { action ->
                        val icon = action.action.toUiIcon() ?: return@mapNotNull null
                        GalleryDetail.Matrix(icon, action.count ?: 0)
                    }.toImmutableList(),
        )
    }

    fun manga(value: MangaV1): UiMangaDetail {
        value.requireValid(mediaNetwork)
        val key = value.key.toMicroBlogKey()
        val bookmark =
            value.actions.firstOrNull {
                it.action == SemanticActionV1.Bookmark || it.action == SemanticActionV1.Unbookmark
            }
        val tagGroups =
            when {
                value.tagGroups != null -> {
                    value.tagGroups
                        .map { group ->
                            UiMangaTagGroup(
                                id = group.id,
                                title = group.title.toUiText(pluginId),
                                tags = group.tags.map(::mangaTag).toImmutableList(),
                            )
                        }.toImmutableList()
                }

                !value.tags.isNullOrEmpty() -> {
                    persistentListOf(
                        UiMangaTagGroup(
                            id = "default",
                            title = null,
                            tags = value.tags.map(::mangaTag).toImmutableList(),
                        ),
                    )
                }

                else -> {
                    persistentListOf()
                }
            }
        val chapterGroups =
            when {
                value.chapterGroups != null -> {
                    value.chapterGroups
                        .map { group ->
                            UiMangaChapterGroup(
                                id = group.id,
                                title = group.title.toUiText(pluginId),
                                chapters = group.chapters.map(::mangaChapter).toImmutableList(),
                            )
                        }.toImmutableList()
                }

                !value.chapters.isNullOrEmpty() -> {
                    persistentListOf(
                        UiMangaChapterGroup(
                            id = "default",
                            title = null,
                            chapters = value.chapters.map(::mangaChapter).toImmutableList(),
                        ),
                    )
                }

                else -> {
                    persistentListOf()
                }
            }
        return UiMangaDetail(
            pluginId = pluginId,
            platformId = platformId,
            mangaKey = key,
            accountType = accountType,
            title = value.title,
            altTitles = value.altTitles.toImmutableList(),
            cover = value.cover?.let { it.toUi(false) as UiMedia.Image },
            author = value.author?.let(::profile),
            authors = value.authors.toImmutableList(),
            artists = value.artists.toImmutableList(),
            status =
                when (value.status) {
                    MangaStatusV1.Ongoing -> UiMangaStatus.Ongoing
                    MangaStatusV1.Completed -> UiMangaStatus.Completed
                    MangaStatusV1.Hiatus -> UiMangaStatus.Hiatus
                    MangaStatusV1.Cancelled -> UiMangaStatus.Cancelled
                    MangaStatusV1.Unknown, null -> null
                },
            content = value.content?.toUi(value.sourceLanguages),
            url = value.url?.takeIf(String::isNotBlank),
            updatedAt = value.updatedAt?.let(Instant::parse)?.toUi(),
            readingDirection =
                when (value.readingDirection) {
                    MangaReadingDirectionV1.Rtl -> MangaReadingDirection.Rtl
                    MangaReadingDirectionV1.Ltr -> MangaReadingDirection.Ltr
                    MangaReadingDirectionV1.Webtoon -> MangaReadingDirection.Webtoon
                    MangaReadingDirectionV1.Unknown, null -> null
                },
            tagGroups = tagGroups,
            chapterGroups = chapterGroups,
            isBookmarked = bookmark?.active == true || bookmark?.action == SemanticActionV1.Unbookmark,
            bookmarkAction =
                accountKey
                    ?.takeIf { capabilities.hasOperation(PluginAbiV1.Capabilities.POST, "mutate") }
                    ?.let { account ->
                        bookmark?.takeIf { it.enabled }?.toSemanticPostAction()?.let { action ->
                            semanticPostActionMenu(key, action, bookmark.actionToken, bookmark.count ?: 0, account).clickEvent
                        }
                    } ?: ClickEvent.Noop,
            actions =
                value.actions
                    .mapNotNull { descriptor ->
                        val semantic = descriptor.toSemanticPostAction() ?: return@mapNotNull null
                        val enabled =
                            descriptor.enabled &&
                                accountKey != null &&
                                capabilities.hasOperation(PluginAbiV1.Capabilities.POST, "mutate")
                        val item = semanticPostActionMenu(key, semantic, descriptor.actionToken, descriptor.count ?: 0, accountKey)
                        item.copy(
                            color = if (descriptor.active == true) ActionMenu.Item.Color.PrimaryColor else item.color,
                            enabled = enabled,
                            clickEvent = if (enabled) item.clickEvent else ClickEvent.Noop,
                        )
                    }.toImmutableList(),
            sourceLanguages = value.sourceLanguages.toImmutableList(),
        )
    }

    private fun mangaTag(value: MangaTagV1): UiMangaTag =
        UiMangaTag(
            name = value.name,
            clickEvent = value.target?.let(::target) ?: ClickEvent.Noop,
        )

    private fun mangaChapter(value: MangaChapterV1): UiMangaChapter =
        UiMangaChapter(
            id = value.id,
            title = value.title,
            subtitle = value.subtitle?.takeIf(String::isNotBlank),
            uploadedAt = value.uploadedAt?.let(Instant::parse)?.toUi(),
            locked = value.locked,
            url = value.url?.takeIf(String::isNotBlank),
        )

    fun mangaPages(value: MangaPagesV1): ImmutableList<UiMangaPage> {
        val pageImageSupported = capabilities.hasOperation(PluginAbiV1.Capabilities.MANGA, "pageImage")
        value.requireValid(mediaNetwork = mediaNetwork, pageImageSupported = pageImageSupported)
        return mapMangaPageItems(value.pages)
    }

    fun mangaPagesChunk(
        value: MangaPagesV1,
        request: MangaPagesRequestV1? = null,
    ): MangaPagesChunk {
        val pageImageSupported = capabilities.hasOperation(PluginAbiV1.Capabilities.MANGA, "pageImage")
        if (request != null) {
            value.requireValid(mediaNetwork = mediaNetwork, pageImageSupported = pageImageSupported, request = request)
        } else {
            value.requireValid(mediaNetwork = mediaNetwork, pageImageSupported = pageImageSupported)
        }
        val mappedOffset =
            when {
                request?.cursor != null -> value.offset
                request != null -> value.offset ?: 0
                value.offset != null -> value.offset
                value.totalCount != null || (value.nextCursor == null && value.endReached) -> 0
                else -> null
            }
        return MangaPagesChunk(
            pages = mapMangaPageItems(value.pages),
            offset = mappedOffset,
            totalCount = value.totalCount,
            nextCursor = value.nextCursor,
            endReached = value.endReached,
        )
    }

    private fun mapMangaPageItems(pages: List<MangaPageV1>): ImmutableList<UiMangaPage> =
        pages
            .map { page ->
                val media = page.media
                if (media != null) {
                    UiMangaPage.Ready(
                        id = page.id,
                        media = mangaPageMedia(media),
                    )
                } else {
                    requireMediaUrl(page.previewUrl)
                    UiMangaPage.Deferred(
                        id = page.id,
                        pageToken = requireNotNull(page.pageToken),
                        previewUrl = page.previewUrl?.takeIf(String::isNotBlank),
                        width = page.width?.toFloat() ?: 0f,
                        height = page.height?.toFloat() ?: 0f,
                        customHeaders = page.customHeaders.takeIf { it.isNotEmpty() }?.toPersistentMap(),
                        proxy = mediaProxy,
                    )
                }
            }.toImmutableList()

    fun mangaPageMedia(value: MediaV1): UiMedia {
        value.requireValidMangaPageMedia(mediaNetwork)
        return when (value.type) {
            MediaTypeV1.Image,
            MediaTypeV1.Gif,
            -> requireNotNull(value.toUi(false))

            else -> throw IllegalArgumentException("Manga page media must be image or gif")
        }
    }

    private fun PostV1.toUiPost(): UiTimelineV2.Post {
        val key = key.toMicroBlogKey()
        val detailRoute =
            when (detailType) {
                PostDetailTypeV1.Unknown -> {
                    null
                }

                PostDetailTypeV1.Post -> {
                    DeeplinkRoute.Status
                        .Detail(
                            key,
                            accountType,
                        ).takeIf { capabilities.canExpose(PluginAbiV1.Capabilities.POST) }
                }

                PostDetailTypeV1.Article -> {
                    DeeplinkRoute
                        .Article(
                            accountType,
                            key,
                        ).takeIf { capabilities.canExpose(PluginAbiV1.Capabilities.ARTICLE) }
                }

                PostDetailTypeV1.Gallery -> {
                    DeeplinkRoute.Gallery.Detail(key, accountType).takeIf {
                        capabilities.canExpose(PluginAbiV1.Capabilities.GALLERY)
                    }
                }

                PostDetailTypeV1.Manga -> {
                    DeeplinkRoute.Manga.Detail(key, accountType).takeIf {
                        capabilities.canExpose(PluginAbiV1.Capabilities.MANGA)
                    }
                }

                PostDetailTypeV1.Link -> {
                    DeeplinkRoute.OpenLinkDirectly(requireNotNull(url))
                }
            }
        val openStatusMedia =
            when (mediaClickPolicy) {
                null -> {
                    detailType == PostDetailTypeV1.Post
                }

                MediaClickPolicyV1.OpenMedia -> {
                    detailType != PostDetailTypeV1.Unknown &&
                        capabilities.canExpose(PluginAbiV1.Capabilities.POST)
                }

                MediaClickPolicyV1.OpenTarget -> {
                    false
                }
            }
        val resolvedUrl = url ?: "https://${key.host}/"
        val directActions = mutableListOf<ActionMenu>()
        val overflow = mutableListOf<ActionMenu>()
        actions.forEach { descriptor ->
            val semantic = descriptor.toSemanticPostAction()
            if (semantic != null) {
                val enabled = descriptor.enabled && accountKey != null && capabilities.hasOperation(PluginAbiV1.Capabilities.POST, "mutate")
                val count =
                    descriptor.count ?: when (semantic) {
                        SemanticPostAction.Favourite, SemanticPostAction.Unfavourite -> favouritesCount
                        SemanticPostAction.Repost, SemanticPostAction.Unrepost -> repostsCount
                        SemanticPostAction.Bookmark, SemanticPostAction.Unbookmark -> null
                    } ?: 0
                val item = semanticPostActionMenu(key, semantic, descriptor.actionToken, count, accountKey)
                directActions += item.copy(enabled = enabled, clickEvent = if (enabled) item.clickEvent else ClickEvent.Noop)
            } else if (descriptor.action == SemanticActionV1.Reply) {
                val canComposeReply =
                    capabilities.composeCapability != null &&
                        accountKey != null &&
                        ComposeType.Reply in supportedComposeTypes
                val count = descriptor.count ?: repliesCount
                if (canComposeReply || (!descriptor.enabled && count != null)) {
                    val enabled = descriptor.enabled && canComposeReply
                    directActions +=
                        ActionMenu.Item(
                            icon = UiIcon.Reply,
                            text = ActionMenu.Item.Text.Localized(ActionMenu.Item.Text.Localized.Type.Reply),
                            enabled = enabled,
                            count = count?.let(::UiNumber),
                            clickEvent =
                                if (enabled) {
                                    ClickEvent.Deeplink(DeeplinkRoute.Compose.Reply(requireNotNull(accountKey), key))
                                } else {
                                    ClickEvent.Noop
                                },
                            actionFamily = PostActionFamily.Reply,
                        )
                }
            } else if (descriptor.action == SemanticActionV1.Quote &&
                capabilities.composeCapability != null &&
                accountKey != null &&
                ComposeType.Quote in supportedComposeTypes
            ) {
                directActions +=
                    ActionMenu.Item(
                        icon = UiIcon.Retweet,
                        text = ActionMenu.Item.Text.Localized(ActionMenu.Item.Text.Localized.Type.Quote),
                        enabled = descriptor.enabled,
                        count = descriptor.count?.let(::UiNumber),
                        clickEvent =
                            if (descriptor.enabled) {
                                ClickEvent.Deeplink(DeeplinkRoute.Compose.Quote(accountKey, key))
                            } else {
                                ClickEvent.Noop
                            },
                        actionFamily = PostActionFamily.Quote,
                    )
            } else if (descriptor.action == SemanticActionV1.Delete && accountKey != null &&
                capabilities.hasOperation(PluginAbiV1.Capabilities.POST, "delete")
            ) {
                overflow +=
                    ActionMenu.Item(
                        icon = UiIcon.Delete,
                        text = ActionMenu.Item.Text.Localized(ActionMenu.Item.Text.Localized.Type.Delete),
                        color = ActionMenu.Item.Color.Red,
                        enabled = descriptor.enabled,
                        clickEvent =
                            if (descriptor.enabled) {
                                ClickEvent.Deeplink(
                                    DeeplinkRoute.Status.DeleteConfirm(key, accountType),
                                )
                            } else {
                                ClickEvent.Noop
                            },
                        actionFamily = PostActionFamily.Delete,
                    )
            }
        }
        if (url != null) {
            overflow +=
                ActionMenu.Item(
                    icon = UiIcon.Share,
                    text = ActionMenu.Item.Text.Localized(ActionMenu.Item.Text.Localized.Type.Share),
                    clickEvent = ClickEvent.Deeplink(DeeplinkRoute.Status.ShareSheet(key, accountType, resolvedUrl)),
                    actionFamily = PostActionFamily.Share,
                )
        }
        if (overflow.isNotEmpty()) {
            directActions +=
                ActionMenu.Group(
                    displayItem =
                        ActionMenu.Item(
                            icon = UiIcon.More,
                            text = ActionMenu.Item.Text.Localized(ActionMenu.Item.Text.Localized.Type.More),
                        ),
                    actions = overflow.toPersistentList(),
                )
        }
        return UiTimelineV2.Post(
            pluginId = pluginId,
            platformId = platformId,
            images = media.mapNotNull { it.toUi(sensitive) }.toPersistentList(),
            sensitive = sensitive,
            contentWarning = spoilerText?.takeIf(String::isNotBlank)?.let { UiTranslatableText(it.toUiPlainText()) },
            user = author?.let(::profile),
            platformIcon = platformIcon,
            content = UiTranslatableText(content.toUi()),
            actions = directActions.toPersistentList(),
            poll =
                poll?.let { poll ->
                    val total = poll.options.sumOf { it.votesCount.toDouble() }
                    UiPoll(
                        id = poll.id,
                        options =
                            poll.options
                                .map {
                                    UiPoll.Option(it.title, it.votesCount, if (total == 0.0) 0f else (it.votesCount / total).toFloat())
                                }.toImmutableList(),
                        multiple = poll.multiple,
                        ownVotes = poll.ownVotes.toImmutableList(),
                        voteEvent = accountKey?.let { PostEvent.PluginVote(key, it, persistentListOf(), poll.actionToken) },
                        expiresAt = poll.expiresAt?.let(Instant::parse),
                        enabled = poll.enabled && accountKey != null && capabilities.hasOperation(PluginAbiV1.Capabilities.POST, "mutate"),
                    )
                },
            statusKey = key,
            card = card?.let { UiCard(it.title, it.description, it.media?.toUi(sensitive), it.url) },
            sourceLanguages = sourceLanguages.toImmutableList(),
            sourceChannel = sourceChannel?.let { UiTimelineV2.Post.SourceChannel(it.id, it.name) },
            replyToHandle = replyToHandle,
            emojiReactions =
                emojiReactions
                    .map { reaction ->
                        requireMediaUrl(reaction.url)
                        UiTimelineV2.Post.EmojiReaction(
                            name = reaction.name,
                            url = reaction.url.orEmpty(),
                            count = UiNumber(reaction.count),
                            isUnicode = reaction.isUnicode,
                            me = reaction.me,
                            proxy = mediaProxy,
                            clickEvent =
                                if (reaction.enabled && capabilities.hasOperation(PluginAbiV1.Capabilities.POST, "mutate")) {
                                    ClickEvent.event(
                                        accountKey,
                                        PostEvent.PluginAction(
                                            key,
                                            key,
                                            (if (reaction.me) SemanticActionV1.Unreact else SemanticActionV1.React).name,
                                            reaction.actionToken,
                                            mapOf("reaction" to reaction.name),
                                        ),
                                    )
                                } else {
                                    ClickEvent.Noop
                                },
                        )
                    }.toImmutableList(),
            createdAt = Instant.parse(createdAt).toUi(),
            visibility = (extendedVisibility ?: visibility)?.toHost(),
            references =
                (
                    references.map {
                        UiTimelineV2.Post.Reference(
                            it.key.toMicroBlogKey(),
                            when (it.type) {
                                PostReferenceTypeV1.Reply -> ReferenceType.Reply
                                PostReferenceTypeV1.Quote -> ReferenceType.Quote
                                PostReferenceTypeV1.Repost -> ReferenceType.Retweet
                            },
                        )
                    } + listOfNotNull(replyTo?.let { UiTimelineV2.Post.Reference(it.toMicroBlogKey(), ReferenceType.Reply) })
                ).distinct()
                    .toImmutableList(),
            clickEvent = target?.let(::target) ?: detailRoute?.let { ClickEvent.Deeplink(it) } ?: ClickEvent.Noop,
            mediaClickPolicy =
                if (openStatusMedia) {
                    UiTimelineV2.Post.MediaClickPolicy.OpenStatusMedia
                } else {
                    UiTimelineV2.Post.MediaClickPolicy.OpenPostClickEvent
                },
            accountType = accountType,
            authorSubtitleInternal = authorSubtitle,
            preferredMediaLayout = preferredMediaLayout?.toHost() ?: defaultMediaLayout,
            preferredShowGalleryContent = showGalleryContent ?: defaultShowGalleryContent,
        )
    }

    private fun RichTextV1.toUiDisplayName(sourceLanguages: List<String>): UiRichText {
        val runs =
            toUi(sourceLanguages)
                .renderRuns
                .filterIsInstance<RenderContent.Text>()
                .flatMap { block ->
                    block.runs.map { run ->
                        when (run) {
                            is RenderRun.Text -> run.copy(style = run.style.copy(link = null, imageLink = null))
                            is RenderRun.Image -> run
                        }
                    }
                }.toImmutableList()
        return uiRichTextOf(listOf(RenderContent.Text(runs)), sourceLanguages = sourceLanguages)
    }

    private fun RichTextV1.toUi(sourceLanguages: List<String> = emptyList()) =
        when (format) {
            RichTextFormatV1.Plain -> {
                value.toUiPlainText(sourceLanguages)
            }

            RichTextFormatV1.Html -> {
                val html = validatedHtml("https://$originHost/")
                require(mediaNetwork || (html.getElementsByTag("img").isEmpty() && html.getElementsByTag("emoji").isEmpty())) {
                    "Plugin has no media network permission"
                }
                html.toUi(sourceLanguages).withProxy(mediaProxy)
            }
        }

    private fun requireMediaUrl(value: String?) {
        value.requireHttpsUrl()
        require(value.isNullOrBlank() || mediaNetwork) { "Plugin has no media network permission" }
    }

    private fun MediaV1.toUi(sensitive: Boolean): UiMedia? {
        if (type == MediaTypeV1.Unknown) return null
        requireMediaUrl(url)
        requireMediaUrl(previewUrl)
        requireMediaUrl(downloadUrl)
        requireMediaUrl(originalFrameUrl)
        val headers = customHeaders.takeIf { it.isNotEmpty() }?.toPersistentMap()
        return when (type) {
            MediaTypeV1.Unknown -> {
                null
            }

            MediaTypeV1.Image -> {
                UiMedia.Image(
                    url,
                    previewUrl ?: url,
                    description,
                    height?.toFloat() ?: 0f,
                    width?.toFloat() ?: 0f,
                    sensitive,
                    customHeaders = headers,
                )
            }

            MediaTypeV1.Video -> {
                UiMedia.Video(
                    url,
                    previewUrl ?: url,
                    description,
                    height?.toFloat() ?: 0f,
                    width?.toFloat() ?: 0f,
                    downloadUrl = downloadUrl,
                    customHeaders = headers,
                )
            }

            MediaTypeV1.Gif -> {
                UiMedia.Gif(
                    url,
                    previewUrl ?: url,
                    description,
                    height?.toFloat() ?: 0f,
                    width?.toFloat() ?: 0f,
                    customHeaders = headers,
                )
            }

            MediaTypeV1.Ugoira -> {
                capabilities.requireOperation(PluginAbiV1.Capabilities.GALLERY, "ugoiraMetadata")
                UiMedia.Ugoira(
                    requireNotNull(ugoiraKey).toMicroBlogKey(),
                    requireNotNull(accountKey) { "Ugoira requires an account" },
                    requireNotNull(previewUrl),
                    originalFrameUrl,
                    description,
                    height?.toFloat() ?: 0f,
                    width?.toFloat() ?: 0f,
                    sensitive,
                    sourceUrl = url,
                    customHeaders = headers,
                )
            }

            MediaTypeV1.Audio -> {
                UiMedia.Audio(url, description, previewUrl, customHeaders = headers)
            }
        }?.withProxy(mediaProxy)
    }

    private fun String?.toUiImage(): UiMedia.Image? {
        requireMediaUrl(this)
        return this?.takeIf(String::isNotBlank)?.let { UiMedia.Image(it, it, null, 0f, 0f, false, proxy = mediaProxy) }
    }
}

private fun dev.dimension.flare.feature.plugin.wire.EntityKeyV1.toMicroBlogKey(): MicroBlogKey = MicroBlogKey(id, host)

private fun dev.dimension.flare.feature.plugin.wire.ActionDescriptorV1.toSemanticPostAction(): SemanticPostAction? =
    when (action) {
        SemanticActionV1.Favourite -> SemanticPostAction.Favourite
        SemanticActionV1.Unfavourite -> SemanticPostAction.Unfavourite
        SemanticActionV1.Repost -> SemanticPostAction.Repost
        SemanticActionV1.Unrepost -> SemanticPostAction.Unrepost
        SemanticActionV1.Bookmark -> SemanticPostAction.Bookmark
        SemanticActionV1.Unbookmark -> SemanticPostAction.Unbookmark
        else -> null
    }

private fun SemanticActionV1.toUiIcon(): UiIcon? =
    when (this) {
        SemanticActionV1.Favourite,
        SemanticActionV1.Unfavourite,
        -> UiIcon.Heart

        SemanticActionV1.Repost,
        SemanticActionV1.Unrepost,
        SemanticActionV1.Quote,
        -> UiIcon.Retweet

        SemanticActionV1.Bookmark,
        SemanticActionV1.Unbookmark,
        -> UiIcon.Bookmark

        SemanticActionV1.Delete -> UiIcon.Delete

        SemanticActionV1.Reply -> UiIcon.Reply

        SemanticActionV1.Follow,
        SemanticActionV1.Unfollow,
        -> UiIcon.Follow

        SemanticActionV1.Block,
        SemanticActionV1.Unblock,
        -> UiIcon.Block

        SemanticActionV1.Vote, SemanticActionV1.React, SemanticActionV1.Unreact -> UiIcon.Heart

        SemanticActionV1.AcceptFollowRequest, SemanticActionV1.RejectFollowRequest -> UiIcon.Follow

        SemanticActionV1.Mute,
        SemanticActionV1.Unmute,
        -> UiIcon.Mute
    }

private fun String?.requireHttpsUrl() {
    if (isNullOrBlank()) return
    require(length <= 8_192) { "Plugin output URL is too long" }
    val value = Url(this)
    require(value.protocol == URLProtocol.HTTPS && value.user == null && value.password == null) {
        "Plugin output URL must use HTTPS without credentials"
    }
}
