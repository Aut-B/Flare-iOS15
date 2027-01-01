package dev.dimension.flare.ui.model.mapper

import com.fleeksoft.ksoup.nodes.Element
import com.fleeksoft.ksoup.nodes.Node
import dev.dimension.flare.data.datasource.microblog.ActionMenu
import dev.dimension.flare.data.datasource.microblog.PostActionFamily
import dev.dimension.flare.data.model.ProxyRef
import dev.dimension.flare.data.network.vvo.model.Attitude
import dev.dimension.flare.data.network.vvo.model.Comment
import dev.dimension.flare.data.network.vvo.model.CommentPicInfo
import dev.dimension.flare.data.network.vvo.model.Status
import dev.dimension.flare.data.network.vvo.model.User
import dev.dimension.flare.data.platform.VVO_PLATFORM_ID
import dev.dimension.flare.model.AccountType
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.model.ReferenceType
import dev.dimension.flare.model.vvoHost
import dev.dimension.flare.model.vvoHostLong
import dev.dimension.flare.model.vvoHostShort
import dev.dimension.flare.ui.model.ClickEvent
import dev.dimension.flare.ui.model.UiHandle
import dev.dimension.flare.ui.model.UiIcon
import dev.dimension.flare.ui.model.UiMedia
import dev.dimension.flare.ui.model.UiNumber
import dev.dimension.flare.ui.model.UiProfile
import dev.dimension.flare.ui.model.UiStrings
import dev.dimension.flare.ui.model.UiTimelineV2
import dev.dimension.flare.ui.model.UiTimelineV2.Message
import dev.dimension.flare.ui.model.UiTimelineV2.Post
import dev.dimension.flare.ui.model.UiTimelineV2.TimelinePostItem
import dev.dimension.flare.ui.model.UiTimelineV2.UserList
import dev.dimension.flare.ui.model.UiTranslatableText
import dev.dimension.flare.ui.model.asText
import dev.dimension.flare.ui.model.asType
import dev.dimension.flare.ui.model.bindMediaProxy
import dev.dimension.flare.ui.model.contentPostOrNull
import dev.dimension.flare.ui.model.toUiImage
import dev.dimension.flare.ui.model.withProxy
import dev.dimension.flare.ui.render.UiRichText
import dev.dimension.flare.ui.render.parseHtml
import dev.dimension.flare.ui.render.toUi
import dev.dimension.flare.ui.render.toUiPlainText
import dev.dimension.flare.ui.route.DeeplinkRoute
import dev.dimension.flare.ui.route.toUri
import io.ktor.http.decodeURLPart
import io.ktor.http.encodeURLParameter
import io.ktor.http.encodeURLPathPart
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toImmutableMap
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.longOrNull
import kotlin.time.Clock
import kotlin.time.Instant

internal const val VVO_COMMENT_REPLIES_PAGE_ID: String = "comment_replies"
internal const val VVO_COMMENT_ID_PARAM: String = "commentId"
internal const val VVO_ROOT_STATUS_ID_PARAM: String = "rootStatusId"

internal fun Status.render(accountKey: MicroBlogKey): UiTimelineV2 = renderStatusV2(accountKey)

internal fun Comment.render(
    accountKey: MicroBlogKey,
    rootStatusId: String? = null,
    parentCommentKey: MicroBlogKey? = null,
    cachedClickEvent: ClickEvent? = null,
    // 评论列表属于哪条微博。评论 JSON 里不一定带 status，靠这个才能保证
    // 「转发评论」发出去的是原微博的 id，而不是评论自己的 mid。
    parentStatusKey: MicroBlogKey? = null,
): UiTimelineV2 = renderStatusV2(accountKey, rootStatusId, parentCommentKey, cachedClickEvent, parentStatusKey)

internal fun Comment.extractStatusMid(rootStatusId: String? = null): String? =
    rootStatusId ?: status?.mid ?: analysis_extra
        ?.split('|')
        ?.mapNotNull {
            val pair = it.split(':')
            if (pair.size == 2) pair[0] to pair[1] else null
        }?.toMap()
        ?.get("mid")

private fun vvoCommentRepliesRoute(
    accountKey: MicroBlogKey,
    commentKey: MicroBlogKey,
    rootStatusId: String?,
): DeeplinkRoute.Timeline.Page =
    DeeplinkRoute.Timeline.Page(
        accountType = AccountType.Specific(accountKey),
        pluginId = VVO_PLATFORM_ID,
        platformId = VVO_PLATFORM_ID,
        packageHash = "",
        pageId = VVO_COMMENT_REPLIES_PAGE_ID,
        title = UiStrings.Comments.asText(),
        parameters =
            buildMap {
                put(VVO_COMMENT_ID_PARAM, commentKey.id)
                if (!rootStatusId.isNullOrBlank()) {
                    put(VVO_ROOT_STATUS_ID_PARAM, rootStatusId)
                }
            },
        detailStatusKey = commentKey,
    )

internal fun UiTimelineV2.withVvoExtendedText(originalContent: UiRichText): UiTimelineV2 =
    when (this) {
        is Post -> {
            copy(content = content.copy(original = originalContent))
        }

        is TimelinePostItem -> {
            val repost = presentation.repost
            if (repost != null) {
                copy(presentation = presentation.copy(repost = repost.copy(content = repost.content.copy(original = originalContent))))
            } else {
                copy(post = post.copy(content = post.content.copy(original = originalContent)))
            }
        }

        else -> {
            this
        }
    }

internal fun Attitude.render(accountKey: MicroBlogKey): UiTimelineV2 {
    val content = status?.renderStatusV2(accountKey)?.contentPostOrNull()
    val user = user?.render(accountKey)
    return UserList(
        message =
            Message(
                user = user,
                statusKey = MicroBlogKey(id.toString(), accountKey.host),
                icon = UiIcon.Like,
                type = UiTimelineV2.Message.Type.Localized(UiTimelineV2.Message.Type.Localized.MessageId.Like),
                createdAt = createdAt?.toUi() ?: Clock.System.now().toUi(),
                clickEvent =
                    if (user != null) {
                        ClickEvent.Deeplink(
                            DeeplinkRoute.Profile
                                .User(
                                    accountType = AccountType.Specific(accountKey),
                                    userKey = user.key,
                                ),
                        )
                    } else {
                        ClickEvent.Noop
                    },
                accountType = AccountType.Specific(accountKey),
            ).bindMediaProxy(),
        users = listOfNotNull(user).toImmutableList(),
        post = content,
        createdAt = createdAt?.toUi() ?: Clock.System.now().toUi(),
        statusKey = MicroBlogKey(id.toString(), accountKey.host),
        accountType = AccountType.Specific(accountKey),
    ).bindMediaProxy()
}

private fun Status.renderStatusV2(accountKey: MicroBlogKey): UiTimelineV2 {
    val media =
        picsList.orEmpty().mapNotNull {
            val url = it.large?.url ?: it.url
            val isLivePhoto = it.type == "livephoto"
            if (url.isNullOrEmpty()) {
                null
            } else if ((it.type == "video" || isLivePhoto) && !it.videoSrc.isNullOrBlank()) {
                UiMedia.Video(
                    url = it.videoSrc,
                    thumbnailUrl = it.url ?: url,
                    width = it.large?.geoValue?.widthValue ?: it.geoValue?.widthValue ?: 0f,
                    height = it.large?.geoValue?.heightValue ?: it.geoValue?.heightValue ?: 0f,
                    description = null,
                    // 微博视频 CDN 防盗链：转发必须带 Referer + 移动 UA，否则 403（图片 CDN 不卡 Referer，故只有视频挂）
                    customHeaders = kotlinx.collections.immutable.persistentMapOf(
                        "Referer" to "https://m.weibo.cn/",
                        "User-Agent" to dev.dimension.flare.data.network.vvo.api.VVO_MOBILE_UA,
                    ),
                    kind = if (isLivePhoto) UiMedia.Video.Kind.LivePhoto else UiMedia.Video.Kind.Video,
                    livePhotoCoverUrl = if (isLivePhoto) it.large?.url?.replace("/mw2000/", "/large/") else null,
                )
            } else {
                UiMedia.Image(
                    url = url.replace("mw2000", "large"),
                    width = it.large?.geoValue?.widthValue ?: it.geoValue?.widthValue ?: 0f,
                    height = it.large?.geoValue?.heightValue ?: it.geoValue?.heightValue ?: 0f,
                    previewUrl = (it.url ?: url).replace("orj360", "mw600"),
                    description = null,
                    sensitive = false,
                )
            }
        }
    val pageInfoVideo =
        listOfNotNull(
            pageInfo
                ?.takeIf {
                    it.type == "video"
                }?.let {
                    val description = it.title ?: it.content2 ?: it.content1
                    val height = it.pagePic?.height?.toFloatOrNull() ?: 0f
                    val width = it.pagePic?.width?.toFloatOrNull() ?: 0f
                    val previewUrl = it.pagePic?.url
                    // 6S 等老机型优先吃标清 mp4，避免 720p/HD 高码率先把老机型拖死；
                    // mp4 全缺时才退回 stream（流式分片在老机型上更容易卡住或只播开头）。
                    val videoUrl =
                        it.urls?.mp4LdMp4
                            ?: it.urls?.mp4720PMp4
                            ?: it.urls?.mp4HDMp4
                            ?: it.mediaInfo?.streamURL
                            ?: it.mediaInfo?.streamURLHD
                    if (videoUrl != null && previewUrl != null) {
                        UiMedia.Video(
                            url = videoUrl,
                            thumbnailUrl = previewUrl,
                            width = width,
                            height = height,
                            description = description,
                            // 微博视频 CDN 防盗链：forward 必须带 Referer + 移动 UA，否则 403
                            customHeaders = kotlinx.collections.immutable.persistentMapOf(
                                "Referer" to "https://m.weibo.cn/",
                                "User-Agent" to dev.dimension.flare.data.network.vvo.api.VVO_MOBILE_UA,
                            ),
                        )
                    } else {
                        null
                    }
                },
        )
    val pageInfoImage =
        listOfNotNull(
            pageInfo
                ?.takeIf {
                    it.type == "bigPic"
                }?.let {
                    val url = it.pagePic?.url
                    if (url != null) {
                        UiMedia.Image(
                            url = url,
                            width = it.pagePic.width?.toFloatOrNull() ?: 0f,
                            height = it.pagePic.height?.toFloatOrNull() ?: 0f,
                            previewUrl = url,
                            description = null,
                            sensitive = false,
                        )
                    } else {
                        null
                    }
                },
        )
    val actualMedia =
        media.takeIf {
            it.isNotEmpty()
        } ?: pageInfoVideo.takeIf {
            it.isNotEmpty()
        } ?: pageInfoImage

    val user = this.user?.render(accountKey)
    val isFromMe = user?.key == accountKey
    val displayUser = user
    val statusKey = MicroBlogKey(id = id, host = accountKey.host)
    val canReblog = visible?.type == null || visible.type == 0L
    val url =
        buildString {
            append("https://$vvoHostLong/")
            append(this@renderStatusV2.user?.id)
            append('/')
            append(bid)
        }
    val message =
        title?.text?.let {
            Message(
                user = displayUser,
                statusKey = statusKey,
                icon = UiIcon.Info,
                type = UiTimelineV2.Message.Type.Raw(it),
                createdAt = createdAt?.toUi() ?: Clock.System.now().toUi(),
                clickEvent =
                    ClickEvent.Deeplink(
                        DeeplinkRoute.Status.Detail(
                            statusKey = statusKey,
                            accountType = AccountType.Specific(accountKey),
                        ),
                    ),
                accountType = AccountType.Specific(accountKey),
            ).bindMediaProxy()
        }

    val quote = retweetedStatus?.renderStatusV2(accountKey)?.contentPostOrNull()
    val post =
        Post(
            platformId = VVO_PLATFORM_ID,
            images = actualMedia.toImmutableList(),
            sensitive = false,
            contentWarning = null,
            user = displayUser,
            authorSubtitleInternal = regionName ?: source,
            references =
                listOfNotNull(
                    quote?.let {
                        UiTimelineV2.Post.Reference(
                            statusKey = it.statusKey,
                            type = ReferenceType.Quote,
                        )
                    },
                ).toImmutableList(),
            content =
                UiTranslatableText(
                    original = renderVVOText(text.orEmpty(), accountKey, sourceLanguages = persistentListOf("zh-CN")),
                ),
            sourceLanguages = persistentListOf("zh-CN"),
            actions =
                listOfNotNull(
                    if (canReblog) {
                        ActionMenu.Item(
                            icon = UiIcon.Quote,
                            text = ActionMenu.Item.Text.Localized(ActionMenu.Item.Text.Localized.Type.Quote),
                            count = UiNumber(repostsCount?.content?.toLongOrNull() ?: 0),
                            clickEvent =
                                ClickEvent.Deeplink(
                                    DeeplinkRoute.Compose.Quote(
                                        accountKey = accountKey,
                                        statusKey = statusKey,
                                    ),
                                ),
                            actionFamily = PostActionFamily.Quote,
                        )
                    } else {
                        null
                    },
                    ActionMenu.Item(
                        icon = UiIcon.Comment,
                        text = ActionMenu.Item.Text.Localized(ActionMenu.Item.Text.Localized.Type.Comment),
                        count = UiNumber(commentsCount ?: 0),
                        clickEvent =
                            ClickEvent.Deeplink(
                                DeeplinkRoute.Compose.Reply(
                                    accountKey = accountKey,
                                    statusKey = statusKey,
                                ),
                            ),
                        actionFamily = PostActionFamily.Comment,
                    ),
                    ActionMenu.vvoLike(
                        statusKey = statusKey,
                        liked = liked == true,
                        count = attitudesCount ?: 0,
                        accountKey = accountKey,
                    ),
                    ActionMenu.Group(
                        displayItem =
                            ActionMenu.Item(
                                icon = UiIcon.More,
                                text = ActionMenu.Item.Text.Localized(ActionMenu.Item.Text.Localized.Type.More),
                            ),
                        actions =
                            listOfNotNull(
                                ActionMenu.vvoFavorite(
                                    statusKey = statusKey,
                                    favorited = favorited == true,
                                    accountKey = accountKey,
                                ),
                                ActionMenu.Item(
                                    icon = UiIcon.Share,
                                    text = ActionMenu.Item.Text.Localized(ActionMenu.Item.Text.Localized.Type.Share),
                                    clickEvent =
                                        ClickEvent.Deeplink(
                                            DeeplinkRoute.Status.ShareSheet(
                                                statusKey = statusKey,
                                                accountType = AccountType.Specific(accountKey),
                                                shareUrl = url,
                                            ),
                                        ),
                                    actionFamily = PostActionFamily.Share,
                                ),
                                if (isFromMe) {
                                    ActionMenu.Item(
                                        icon = UiIcon.Delete,
                                        text = ActionMenu.Item.Text.Localized(ActionMenu.Item.Text.Localized.Type.Delete),
                                        color = ActionMenu.Item.Color.Red,
                                        clickEvent =
                                            ClickEvent.Deeplink(
                                                DeeplinkRoute.Status.DeleteConfirm(
                                                    accountType = AccountType.Specific(accountKey),
                                                    statusKey = statusKey,
                                                ),
                                            ),
                                        actionFamily = PostActionFamily.Delete,
                                    )
                                } else {
                                    ActionMenu.Item(
                                        icon = UiIcon.Report,
                                        text = ActionMenu.Item.Text.Localized(ActionMenu.Item.Text.Localized.Type.Report),
                                        color = ActionMenu.Item.Color.Red,
                                        clickEvent = ClickEvent.Noop,
                                        actionFamily = PostActionFamily.Report,
                                    )
                                },
                            ).toImmutableList(),
                    ),
                ).toImmutableList(),
            poll = null,
            statusKey = statusKey,
            card = null,
            createdAt = createdAt?.toUi() ?: Clock.System.now().toUi(),
            clickEvent =
                ClickEvent.Deeplink(
                    DeeplinkRoute.Status.Detail(
                        statusKey = statusKey,
                        accountType = AccountType.Specific(accountKey),
                    ),
                ),
            accountType = AccountType.Specific(accountKey),
            visibility =
                when (visible?.type) {
                    1L -> UiTimelineV2.Post.Visibility.SelfOnly
                    6L -> UiTimelineV2.Post.Visibility.Friends
                    10L -> UiTimelineV2.Post.Visibility.Followers
                    else -> null
                },
            ipLocation = regionName?.let(::formatVvoIpLocation),
        ).bindMediaProxy()
    return if (message != null || quote != null) {
        TimelinePostItem(
            post = post,
            presentation =
                UiTimelineV2.PostPresentation(
                    message = message,
                    quotes = listOfNotNull(quote).toImmutableList(),
                ),
        ).bindMediaProxy()
    } else {
        post
    }
}

private fun Comment.renderStatusV2(
    accountKey: MicroBlogKey,
    rootStatusId: String? = null,
    parentCommentKey: MicroBlogKey? = null,
    cachedClickEvent: ClickEvent? = null,
    parentStatusKey: MicroBlogKey? = null,
): UiTimelineV2 {
    val statusKey = MicroBlogKey(id = id, host = accountKey.host)
    val statusMid = extractStatusMid(rootStatusId)
    val publishedAt = createdAt ?: if (parentCommentKey == null) Clock.System.now() else Instant.DISTANT_PAST
    val user = this.user?.render(accountKey)
    val isFromMe = user?.key == accountKey
    val url =
        if (rootStatusId != null) {
            "https://$vvoHostLong/detail/${rootStatusId.encodeURLPathPart()}?cid=${id.encodeURLParameter()}"
        } else {
            "https://$vvoHostLong/${this.user?.id}/$bid"
        }
    val media = renderMedia()

    val childComments = commentList
    val quotes =
        if (childComments == null) {
            listOfNotNull(status?.renderStatusV2(accountKey)?.contentPostOrNull()).toImmutableList()
        } else {
            persistentListOf()
        }
    val replyPreview =
        if (parentCommentKey == null) {
            val replies =
                childComments
                    .orEmpty()
                    .mapNotNull { it.renderStatusV2(accountKey, statusMid, parentCommentKey = statusKey).contentPostOrNull() }
                    .distinctBy { it.statusKey }
                    .toImmutableList()
            val totalCount = totalNumber?.takeIf { it > 0 && it >= replies.size }
            if (replies.isNotEmpty() || totalCount != null) {
                UiTimelineV2.ReplyPreview(
                    items = replies,
                    target = ClickEvent.Deeplink(vvoCommentRepliesRoute(accountKey, statusKey, statusMid)),
                    totalCount = totalCount,
                )
            } else {
                null
            }
        } else {
            null
        }

    // 评论正文只渲染一次：内容展示和「转发评论」的预填文案共用。
    val commentRichText =
        renderVVOText(
            text.orEmpty(),
            accountKey,
            sourceLanguages = persistentListOf("zh-CN"),
        )
    // 转发评论：微博的「转发」是把原微博转出来，同时把这条评论以
    // 「//@作者：评论内容」的形式带进文案。
    //
    // 原微博 id 只认两个来源：评论自带的 status，或列表所属的那条微博。
    // 不能用 analysis_extra 里的 mid —— 那是评论自己的 mid，拿去转发会
    // 被服务端判成非法请求，表现就是「转发频繁 / 转发失败」。
    val quoteCommentStatusKey =
        status?.let { MicroBlogKey(id = it.id, host = accountKey.host) } ?: parentStatusKey
    // 微博转发理由有 140 字上限，预填文案超了会被服务端直接拒绝，
    // 所以在这里就截断，宁可少带几个字，也不要发出去就失败。
    val quoteCommentText =
        quoteCommentStatusKey?.let {
            val full =
                buildString {
                    append("//@")
                    append(user?.name?.innerText.orEmpty())
                    append("：")
                    append(commentRichText.innerText)
                }
            if (full.length > 3) {
                if (full.length > 140) full.take(139) + "…" else full
            } else {
                null
            }
        }

    val post =
        Post(
            platformId = VVO_PLATFORM_ID,
            images = media.toImmutableList(),
            sensitive = false,
            contentWarning = null,
            user = user,
            authorSubtitleInternal = regionName ?: source,
            references =
                buildList {
                    parentCommentKey?.let { add(UiTimelineV2.Post.Reference(it, ReferenceType.Reply)) }
                    quotes.forEach { add(UiTimelineV2.Post.Reference(it.statusKey, ReferenceType.Quote)) }
                }.toImmutableList(),
            content =
                UiTranslatableText(
                    original = commentRichText,
                ),
            sourceLanguages = persistentListOf("zh-CN"),
            actions =
                listOfNotNull(
                    if (quoteCommentStatusKey != null) {
                        ActionMenu.Item(
                            icon = UiIcon.Quote,
                            text = ActionMenu.Item.Text.Localized(ActionMenu.Item.Text.Localized.Type.Quote),
                            clickEvent =
                                ClickEvent.Deeplink(
                                    DeeplinkRoute.Compose.Quote(
                                        accountKey = accountKey,
                                        statusKey = quoteCommentStatusKey,
                                        text = quoteCommentText,
                                    ),
                                ),
                            actionFamily = PostActionFamily.Quote,
                        )
                    } else {
                        null
                    },
                    statusMid?.let {
                        ActionMenu.Item(
                            icon = UiIcon.Comment,
                            text = ActionMenu.Item.Text.Localized(ActionMenu.Item.Text.Localized.Type.Comment),
                            count = UiNumber(totalNumber ?: 0),
                            clickEvent =
                                ClickEvent.Deeplink(
                                    DeeplinkRoute.Compose.VVOReplyComment(
                                        accountKey = accountKey,
                                        replyTo = statusKey,
                                        rootId = statusMid,
                                    ),
                                ),
                            actionFamily = PostActionFamily.Comment,
                        )
                    },
                    ActionMenu.vvoLikeComment(
                        statusKey = statusKey,
                        liked = liked?.booleanOrNull ?: (liked?.longOrNull == 1L),
                        count = likeCount ?: 0,
                        accountKey = accountKey,
                    ),
                    ActionMenu.Group(
                        displayItem =
                            ActionMenu.Item(
                                icon = UiIcon.More,
                                text = ActionMenu.Item.Text.Localized(ActionMenu.Item.Text.Localized.Type.More),
                            ),
                        actions =
                            listOfNotNull(
                                ActionMenu.Item(
                                    icon = UiIcon.Share,
                                    text = ActionMenu.Item.Text.Localized(ActionMenu.Item.Text.Localized.Type.Share),
                                    clickEvent =
                                        ClickEvent.Deeplink(
                                            DeeplinkRoute.Status.ShareSheet(
                                                statusKey = statusKey,
                                                accountType = AccountType.Specific(accountKey),
                                                shareUrl = url,
                                            ),
                                        ),
                                    actionFamily = PostActionFamily.Share,
                                ),
                                if (isFromMe) {
                                    ActionMenu.Item(
                                        icon = UiIcon.Delete,
                                        text = ActionMenu.Item.Text.Localized(ActionMenu.Item.Text.Localized.Type.Delete),
                                        color = ActionMenu.Item.Color.Red,
                                        clickEvent =
                                            ClickEvent.Deeplink(
                                                DeeplinkRoute.Status.DeleteConfirm(
                                                    accountType = AccountType.Specific(accountKey),
                                                    statusKey = statusKey,
                                                ),
                                            ),
                                        actionFamily = PostActionFamily.Delete,
                                    )
                                } else {
                                    null
                                },
                            ).toImmutableList(),
                    ),
                ).toImmutableList(),
            poll = null,
            statusKey = statusKey,
            card = null,
            createdAt = publishedAt.toUi(),
            clickEvent =
                cachedClickEvent ?: ClickEvent.Deeplink(
                    if (parentCommentKey == null && status != null) {
                        DeeplinkRoute.Status.Detail(
                            statusKey = MicroBlogKey(status.id, accountKey.host),
                            accountType = AccountType.Specific(accountKey),
                        )
                    } else {
                        vvoCommentRepliesRoute(
                            accountKey = accountKey,
                            commentKey = parentCommentKey ?: statusKey,
                            rootStatusId = statusMid,
                        )
                    },
                ),
            accountType = AccountType.Specific(accountKey),
            ipLocation = source?.let(::formatVvoCommentIpLocation),
        ).bindMediaProxy()
    return if (quotes.isNotEmpty() || replyPreview != null) {
        TimelinePostItem(
            post = post,
            presentation =
                UiTimelineV2.PostPresentation(
                    quotes = quotes,
                    replyPreview = replyPreview,
                ),
        ).bindMediaProxy()
    } else {
        post
    }
}

private fun Comment.renderMedia(): List<UiMedia.Image> {
    val result = mutableListOf<UiMedia.Image>()
    val seenUrls = mutableSetOf<String>()

    fun addImage(image: UiMedia.Image?) {
        if (image != null && seenUrls.add(image.url)) {
            result += image
        }
    }

    pic?.let {
        val imageUrl = (it.large?.url ?: it.url)?.normalizeWeiboImageUrl()
        val previewUrl = (it.url ?: imageUrl)?.normalizeWeiboImageUrl()
        if (!imageUrl.isNullOrEmpty() && !previewUrl.isNullOrEmpty()) {
            addImage(
                UiMedia.Image(
                    url = imageUrl,
                    width = it.large?.geoValue?.widthValue ?: it.geoValue?.widthValue ?: 0f,
                    height = it.large?.geoValue?.heightValue ?: it.geoValue?.heightValue ?: 0f,
                    previewUrl = previewUrl.replace("orj360", "mw600"),
                    description = null,
                    sensitive = false,
                ),
            )
        }
    }

    // weibo.com/ajax/statuses/buildComments returns comment pictures in url_struct[].pic_infos
    // (or pic_infos) instead of m.weibo.cn's `pic`. Replies to a picture comment inherit the
    // parent's url_struct entry with pic_num == 0 and without its short_url in text_raw.
    if (picNum != 0L) {
        picInfoList.forEach { addImage(it.toUiImage()) }

        val entriesWithPics = urlStructList.filter { it.picInfoList.isNotEmpty() }
        if (entriesWithPics.isNotEmpty()) {
            val raw = textRaw
            val selectedEntries =
                if (!raw.isNullOrBlank()) {
                    val linked =
                        entriesWithPics.filter { entry ->
                            val shortUrl = entry.shortUrl
                            !shortUrl.isNullOrBlank() && raw.contains(shortUrl)
                        }
                    when {
                        linked.isNotEmpty() -> linked
                        (picNum ?: 0L) > 0L || entriesWithPics.all { it.shortUrl.isNullOrBlank() } -> entriesWithPics
                        else -> emptyList()
                    }
                } else {
                    entriesWithPics
                }
            selectedEntries.forEach { entry ->
                entry.picInfoList.forEach { addImage(it.toUiImage()) }
            }
        }
    }

    return result
}

private fun CommentPicInfo.toUiImage(): UiMedia.Image? {
    val fullVariant =
        listOfNotNull(large, original, largest, mw2000, woriginal, bmiddle, thumbnail)
            .firstOrNull { it.url?.normalizeWeiboImageUrl() != null }
            ?: return null
    val imageUrl = fullVariant.url?.normalizeWeiboImageUrl() ?: return null
    val previewVariant =
        listOfNotNull(bmiddle, large, thumbnail, original, mw2000, largest, woriginal)
            .firstOrNull { it.url?.normalizeWeiboImageUrl() != null }
    val previewUrl = (previewVariant?.url?.normalizeWeiboImageUrl() ?: imageUrl).replace("orj360", "mw600")
    val sizedVariant =
        listOfNotNull(fullVariant, largest, original, large, mw2000, woriginal, bmiddle, thumbnail)
            .firstOrNull { it.widthValue > 0f && it.heightValue > 0f }
    return UiMedia.Image(
        url = imageUrl,
        width = sizedVariant?.widthValue ?: 0f,
        height = sizedVariant?.heightValue ?: 0f,
        previewUrl = previewUrl,
        description = null,
        sensitive = false,
    )
}

private fun String.normalizeWeiboImageUrl(): String? {
    val trimmed = trim()
    return when {
        trimmed.startsWith("//") -> "https:$trimmed"
        trimmed.startsWith("http://") -> "https://${trimmed.removePrefix("http://")}"
        trimmed.startsWith("https://") -> trimmed
        else -> null
    }
}

internal fun User.render(accountKey: MicroBlogKey): UiProfile {
    val userKey =
        MicroBlogKey(
            id = id.toString(),
            host = accountKey.host,
        )
    return UiProfile(
        key = userKey,
        avatar = avatarHD.toUiImage() ?: profileImageURL.toUiImage() ?: avatarLarge.toUiImage(),
        handle =
            UiHandle(
                raw = screenName.orEmpty(),
                host = accountKey.host,
            ),
        nameInternal = screenName.toString().toUiPlainText(persistentListOf("zh-CN")),
        description = description?.toUiPlainText(persistentListOf("zh-CN")),
        banner = coverImagePhone.toUiImage(),
        sourceLanguages = persistentListOf("zh-CN"),
        matrices =
            UiProfile.Matrices(
                followsCount = followCount ?: 0,
                platformFansCount = followersCountStr.orEmpty(),
                statusesCount = statusesCount ?: 0,
                fansCount = 0,
            ),
        mark =
            listOfNotNull(
                if (verified == true) {
                    UiProfile.Mark.Verified
                } else {
                    null
                },
            ).toImmutableList(),
        bottomContent =
            verifiedReason
                ?.takeIf {
                    it.isNotEmpty() && verified == true
                }?.let {
                    UiProfile.BottomContent.Iconify(
                        items =
                            mapOf(
                                UiProfile.BottomContent.Iconify.Icon.Verify to
                                    it.toUiPlainText(persistentListOf("zh-CN")),
                            ).toImmutableMap(),
                    )
                },
        platformId = VVO_PLATFORM_ID,
        platformIcon = UiIcon.Weibo.asType(),
        url = id?.let { "https://$vvoHostLong/u/$it" },
        clickEvent =
            ClickEvent.Deeplink(
                DeeplinkRoute.Profile.User(
                    accountType = AccountType.Specific(accountKey),
                    userKey = userKey,
                ),
            ),
    ).withProxy(ProxyRef.forAccount(accountKey))
}

/**
 * 微博的 IP 属地：帖子在 region_name（形如「发布于 北京」），评论在 source（形如「来自 北京」）。
 * 界面上只展示地名本身（如「北京」），前缀一律去掉。
 */
private fun formatVvoIpLocation(raw: String): String? = raw.toBareIpRegion()

private fun formatVvoCommentIpLocation(raw: String): String? {
    val region = raw.toBareIpRegion() ?: return null
    if (region.contains("客户端") || region.contains("微博") || region.contains("网页")) return null
    return region
}

private fun String.toBareIpRegion(): String? {
    var value = trim()
    if (value.isEmpty()) return null
    for (prefix in listOf("发布于", "来自", "IP属地：", "IP属地:", "IP 属地：", "IP 属地:")) {
        if (value.startsWith(prefix)) {
            value = value.removePrefix(prefix).trim()
            break
        }
    }
    return value.ifEmpty { null }
}

internal fun renderVVOText(
    text: String,
    accountKey: MicroBlogKey,
    sourceLanguages: List<String> = emptyList(),
): UiRichText {
    val element = parseHtml(text, baseUri = "https://$vvoHost/")
    val imageLinks = mutableMapOf<String, UiMedia.Image>()
    extractImagesFromLinks(element)
    element.childNodes().forEach {
        replaceMentionAndHashtag(element, it, accountKey, imageLinks)
    }
    return element.toUi(sourceLanguages, imageLinks)
}

private fun extractImagesFromLinks(element: Element) {
    element.select("a:has(img)").forEach { anchor ->
        anchor
            .children()
            .filter { it.tagName() == "img" || it.select("img").isNotEmpty() }
            .toList()
            .forEach { imgChild ->
                val html = imgChild.outerHtml()
                imgChild.remove()
                anchor.before(html)
            }
    }
}

private fun replaceMentionAndHashtag(
    element: Element,
    node: Node,
    accountKey: MicroBlogKey,
    imageLinks: MutableMap<String, UiMedia.Image>,
) {
    if (node is Element) {
        val href = node.attribute("href")?.value
        if (href != null) {
            if (href.all { it.isDigit() }) {
                val statusId = href
                node.attributes().put(
                    "href",
                    DeeplinkRoute.Status
                        .Detail(
                            statusKey = MicroBlogKey(statusId, accountKey.host),
                            accountType = AccountType.Specific(accountKey),
                        ).toUri(),
                )
            } else if (href.startsWith("/n/")) {
                val id = href.removePrefix("/n/")
                if (id.isNotEmpty()) {
                    node.attributes().put(
                        "href",
                        DeeplinkRoute.Profile
                            .UserNameWithHost(
                                accountType = AccountType.Specific(accountKey),
                                userName = id,
                                host = accountKey.host,
                            ).toUri(),
                    )
                }
            } else if (href.startsWith("https://$vvoHost/search")) {
                node.attributes().put(
                    "href",
                    DeeplinkRoute.Search(AccountType.Specific(accountKey), node.text()).toUri(),
                )
            } else if (href.startsWith("https://$vvoHostShort/sinaurl?u=")) {
                val url =
                    href.removePrefix("https://$vvoHostShort/sinaurl?u=").decodeURLPart()
                if (url.contains("sinaimg.cn/")) {
                    imageLinks[url] = requireNotNull(url.toUiImage(proxy = ProxyRef.forAccount(accountKey)))
                }
                node.attributes().put("href", url)
            } else if (href.startsWith("/status/")) {
                // open the post
                node.attributes().put(
                    "href",
                    DeeplinkRoute.Status
                        .Detail(
                            statusKey = MicroBlogKey(href.removePrefix("/status/"), accountKey.host),
                            accountType = AccountType.Specific(accountKey),
                        ).toUri(),
                )
            }
        }
        node.childNodes().forEach {
            replaceMentionAndHashtag(element, it, accountKey, imageLinks)
        }
    }
}
