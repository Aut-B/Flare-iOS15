package dev.dimension.flare.ui.model.mapper

import dev.dimension.flare.common.JSON
import dev.dimension.flare.common.TestFormatter
import dev.dimension.flare.data.datasource.microblog.ActionMenu
import dev.dimension.flare.data.datasource.microblog.PostActionFamily
import dev.dimension.flare.data.datasource.microblog.PostActionLayoutConfig
import dev.dimension.flare.data.datasource.microblog.PostActionLayoutHelpers
import dev.dimension.flare.data.datasource.microblog.PostActionPlacement
import dev.dimension.flare.data.datasource.microblog.applyPostActionLayout
import dev.dimension.flare.data.model.ProxyRef
import dev.dimension.flare.data.network.vvo.model.Comment
import dev.dimension.flare.data.network.vvo.model.Large
import dev.dimension.flare.data.network.vvo.model.Status
import dev.dimension.flare.data.network.vvo.model.StatusPic
import dev.dimension.flare.data.network.vvo.model.User
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.model.vvoHostLong
import dev.dimension.flare.model.vvoHostShort
import dev.dimension.flare.ui.humanizer.PlatformFormatter
import dev.dimension.flare.ui.model.ClickEvent
import dev.dimension.flare.ui.model.UiMedia
import dev.dimension.flare.ui.model.UiTimelineV2
import dev.dimension.flare.ui.model.contentPostOrNull
import dev.dimension.flare.ui.model.withProxy
import dev.dimension.flare.ui.render.RenderContent
import dev.dimension.flare.ui.render.RenderRun
import dev.dimension.flare.ui.render.UiRichText
import dev.dimension.flare.ui.route.DeeplinkRoute
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import org.koin.core.annotation.Module
import org.koin.core.annotation.Single
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.plugin.module.dsl.modules
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class VVORenderTest {
    private val accountKey = MicroBlogKey(id = "me", host = "weibo.cn")

    @BeforeTest
    fun setup() {
        startKoin {
            modules(VvoRenderTestModule::class)
        }
    }

    @AfterTest
    fun tearDown() {
        stopKoin()
    }

    @Test
    fun statusIpLocationComesFromRegionWhileKeepingTheExistingSubtitle() {
        val user = createUser(1L, "author")
        val status = createStatus("status-region", user, "content")
        val expectedUser = user.render(accountKey)
        val cases =
            listOf(
                Triple("发布于 北京", "微博网页版", "北京"),
                Triple(null, "微博网页版", null),
                Triple(null, null, null),
                Triple("", "微博网页版", null),
            )

        cases.forEach { (region, source, expected) ->
            val post = assertIs<UiTimelineV2.Post>(status.copy(regionName = region, source = source).render(accountKey))
            assertEquals(region ?: source ?: expectedUser.handle.canonical, post.authorSubtitle)
            assertEquals(expected, post.ipLocation)
            assertEquals(expectedUser, post.user)
        }
    }

    @Test
    fun commentIpLocationComesFromSourceAndDropsClientNamesWhileKeepingTheExistingSubtitle() {
        val user = createUser(1L, "commenter")
        val expectedUser = user.render(accountKey)
        val cases =
            listOf(
                Triple(
                    """{"id":"comment","region_name":"发布于 北京","source":"来自广东"}""",
                    "广东",
                    "发布于 北京",
                ),
                Triple("""{"id":"comment","region_name":null,"source":"来自广东"}""", "广东", "来自广东"),
                Triple("""{"id":"comment","source":"来自广东"}""", "广东", "来自广东"),
                Triple("""{"id":"comment"}""", null, expectedUser.handle.canonical),
                Triple("""{"id":"comment","region_name":"","source":"来自广东"}""", "广东", ""),
                Triple("""{"id":"comment","source":"来自iPhone客户端"}""", null, "来自iPhone客户端"),
            )

        cases.forEach { (json, expectedIp, expectedSubtitle) ->
            val comment = JSON.decodeFromString<Comment>(json).copy(user = user)
            val post = assertIs<UiTimelineV2.Post>(comment.render(accountKey))
            assertEquals(expectedSubtitle, post.authorSubtitle)
            assertEquals(expectedIp, post.ipLocation)
            assertEquals(expectedUser, post.user)
        }
    }

    @Test
    fun quotesAndChildCommentsKeepTheirOwnSubtitleAndIpLocation() {
        val user = createUser(1L, "author")
        val quoted = createStatus("quoted", user, "quoted").copy(regionName = "发布于 上海")
        val status = createStatus("root", user, "root", retweetedStatus = quoted).copy(regionName = "发布于 北京")
        val rendered = assertIs<UiTimelineV2.TimelinePostItem>(status.render(accountKey))

        assertEquals("发布于 北京", rendered.post.authorSubtitle)
        assertEquals("北京", rendered.post.ipLocation)
        assertEquals(
            "发布于 上海",
            rendered.presentation.quotes
                .single()
                .authorSubtitle,
        )
        assertEquals("上海", rendered.presentation.quotes.single().ipLocation)

        val comment =
            JSON.decodeFromString<Comment>(
                """{"id":"root","region_name":"发布于 北京","comments":[{"id":"child","region_name":"发布于 上海","source":"来自广东"}]}""",
            )
        val renderedComment = assertIs<UiTimelineV2.TimelinePostItem>(comment.render(accountKey))
        assertEquals("发布于 北京", renderedComment.contentPostOrNull()?.authorSubtitle)
        assertNull(renderedComment.contentPostOrNull()?.ipLocation)
        assertTrue(renderedComment.presentation.quotes.isEmpty())
        assertEquals(
            "发布于 上海",
            assertNotNull(renderedComment.presentation.replyPreview)
                .items
                .single()
                .authorSubtitle,
        )
        assertEquals(
            "广东",
            assertNotNull(renderedComment.presentation.replyPreview)
                .items
                .single()
                .ipLocation,
        )
    }

    @Test
    fun mediaIsRecognized() {
        val imagePic =
            StatusPic(
                pid = "pic-image",
                url = "https://wx1.sinaimg.cn/thumbnail.jpg",
                large =
                    Large(
                        url = "https://wx1.sinaimg.cn/large.jpg",
                        geo =
                            buildJsonObject {
                                put("width", JsonPrimitive(1200))
                                put("height", JsonPrimitive(800))
                            },
                    ),
            )
        val videoPic =
            StatusPic(
                pid = "pic-video",
                type = "video",
                videoSrc = "https://video.weibo.com/stream.mp4",
                url = "https://wx1.sinaimg.cn/video-thumb.jpg",
                large =
                    Large(
                        url = "https://wx1.sinaimg.cn/video-large.jpg",
                        geo =
                            buildJsonObject {
                                put("width", JsonPrimitive(1920))
                                put("height", JsonPrimitive(1080))
                            },
                    ),
            )
        val status =
            createStatus(
                id = "status-media",
                user = createUser(1L, "media-user"),
                text = "media post",
                pics = JSON.encodeToJsonElement(ListSerializer(StatusPic.serializer()), listOf(imagePic, videoPic)),
            )

        val rendered = assertIs<UiTimelineV2.Post>(status.render(accountKey))
        assertEquals(2, rendered.images.size)

        val image = assertIs<UiMedia.Image>(rendered.images[0])
        assertEquals("https://wx1.sinaimg.cn/large.jpg", image.url)
        assertEquals("https://wx1.sinaimg.cn/thumbnail.jpg", image.previewUrl)
        assertEquals(1200f, image.width)
        assertEquals(800f, image.height)

        val video = assertIs<UiMedia.Video>(rendered.images[1])
        assertEquals(UiMedia.Video.Kind.Video, video.kind)
        assertEquals("https://video.weibo.com/stream.mp4", video.url)
        assertEquals("https://wx1.sinaimg.cn/video-thumb.jpg", video.thumbnailUrl)
        assertEquals(1920f, video.width)
        assertEquals(1080f, video.height)
    }

    @Test
    fun livePhotosKeepPlaybackUrlsInMixedMediaAndReposts() {
        val playbackUrl =
            "https://video.example.test/media/play?livephoto=https%3A%2F%2Fmedia.example.test%2Fmotion.mov"
        val signedUrl = "https://media.example.test/clip.mov?Expires=123&ssig=test%2Bsignature&KID=video"
        val status =
            JSON.decodeFromString<Status>(
                """
                {
                    "id": "status-live-photos",
                    "pics": [
                        {"url": "https://media.example.test/first.jpg"},
                        {
                            "type": "livephoto",
                            "url": "https://media.example.test/live-preview.jpg",
                            "large": {
                                "url": "https://media.example.test/mw2000/live-original.jpg",
                                "geo": {"width": 600, "height": 800}
                            },
                            "videoSrc": "$playbackUrl"
                        },
                        {"url": "https://media.example.test/last.jpg"},
                        {
                            "type": "livephoto",
                            "url": "https://media.example.test/direct-preview.jpg",
                            "videoSrc": "$signedUrl"
                        }
                    ],
                    "live_photo": ["$playbackUrl", "$signedUrl"]
                }
                """.trimIndent(),
            )

        val post = assertIs<UiTimelineV2.Post>(status.render(accountKey))
        assertEquals(4, post.images.size)
        assertEquals("https://media.example.test/first.jpg", assertIs<UiMedia.Image>(post.images[0]).url)
        val livePhoto = assertIs<UiMedia.Video>(post.images[1])
        assertEquals(UiMedia.Video.Kind.LivePhoto, livePhoto.kind)
        assertEquals(playbackUrl, livePhoto.url)
        assertEquals("https://media.example.test/live-preview.jpg", livePhoto.thumbnailUrl)
        assertEquals(
            JsonPrimitive("https://media.example.test/large/live-original.jpg"),
            JSON.encodeToJsonElement(UiMedia.serializer(), livePhoto).jsonObject["livePhotoCoverUrl"],
        )
        assertEquals(600f, livePhoto.width)
        assertEquals(800f, livePhoto.height)
        assertEquals(ProxyRef.Account(accountKey), livePhoto.proxy)
        assertEquals(ProxyRef.Account(accountKey), livePhoto.livePhotoCover?.proxy)
        assertEquals("https://media.example.test/last.jpg", assertIs<UiMedia.Image>(post.images[2]).url)
        assertEquals(signedUrl, assertIs<UiMedia.Video>(post.images[3]).url)
        assertEquals(UiMedia.Video.Kind.LivePhoto, assertIs<UiMedia.Video>(post.images[3]).kind)

        val repost =
            createStatus("repost", createUser(1L, "reposter"), "repost", retweetedStatus = status)
                .render(accountKey)
        val quote = assertIs<UiTimelineV2.TimelinePostItem>(repost).presentation.quotes.single()
        assertEquals(post.images, quote.images)
    }

    @Test
    fun livePhotosWithoutVideoUrlsRemainImages() {
        val pics =
            listOf(null, "", "  ").mapIndexed { index, videoUrl ->
                StatusPic(
                    url = "https://media.example.test/still-$index.jpg",
                    type = "livephoto",
                    videoSrc = videoUrl,
                )
            }
        val status =
            Status(
                id = "status-without-live-videos",
                pics = JSON.encodeToJsonElement(ListSerializer(StatusPic.serializer()), pics),
            )

        val post = assertIs<UiTimelineV2.Post>(status.render(accountKey))
        assertEquals(3, post.images.size)
        post.images.forEachIndexed { index, media ->
            assertEquals("https://media.example.test/still-$index.jpg", assertIs<UiMedia.Image>(media).url)
        }
    }

    @Test
    fun quoteIsRecognized() {
        val quoted =
            createStatus(
                id = "status-quoted",
                user = createUser(2L, "quoted-user"),
                text = "quoted content",
            )
        val status =
            createStatus(
                id = "status-main",
                user = createUser(3L, "main-user"),
                text = "main content",
                retweetedStatus = quoted,
            )

        val rendered = assertIs<UiTimelineV2.TimelinePostItem>(status.render(accountKey))
        assertEquals(1, rendered.presentation.quotes.size)
        assertEquals(
            "quoted content",
            rendered.presentation.quotes
                .first()
                .content.original.innerText,
        )
    }

    @Test
    fun imageLinksDoNotPersistProcessSignatures() {
        val text =
            renderVVOText(
                """<a href="https://$vvoHostShort/sinaurl?u=https://wx1.sinaimg.cn/large/photo.jpg">查看图片</a>""",
                accountKey,
            )
        val restored = JSON.decodeFromString<UiRichText>(JSON.encodeToString(text)).withProxy(ProxyRef.Account(accountKey))
        val block = assertIs<RenderContent.Text>(restored.renderRuns.single())
        val run = assertIs<RenderRun.Text>(block.runs.single())
        assertNull(run.style.link, "Process-signed links must not be persisted in rich text")
        val route = assertIs<DeeplinkRoute.Media.Image>(DeeplinkRoute.parse(requireNotNull(run.style.resolvedLink)))
        assertEquals("https://wx1.sinaimg.cn/large/photo.jpg", route.uri)
        assertEquals(ProxyRef.Account(accountKey), route.proxy)
    }

    @Test
    fun quoteFollowsRepostLayoutAfterClearingMoreMenu() {
        val status =
            createStatus(
                id = "status-actions",
                user = createUser(1L, "actions-user"),
                text = "post with quote action",
            )
        val post = assertIs<UiTimelineV2.Post>(status.render(accountKey))
        val quote = post.actions.filterIsInstance<ActionMenu.Item>().single { it.actionFamily == PostActionFamily.Quote }
        var config = PostActionLayoutHelpers.withEnabled(PostActionLayoutConfig.Default, true)
        for (family in config.overflow.toList()) {
            config = PostActionLayoutHelpers.moveTo(config, family, PostActionPlacement.Hidden)
        }
        assertTrue(config.overflow.isEmpty())

        val actions = post.actions.applyPostActionLayout(config)

        assertEquals(
            listOf(
                PostActionFamily.Comment,
                PostActionFamily.Quote,
                PostActionFamily.Like,
            ),
            actions.map { assertIs<ActionMenu.Item>(it).actionFamily },
        )
        assertTrue(actions.all { it in post.actions })
        assertEquals(quote, actions[1])

        val hiddenConfig = PostActionLayoutHelpers.moveTo(config, PostActionFamily.Repost, PostActionPlacement.Hidden)
        assertEquals(
            actions.filterNot { it == quote },
            post.actions.applyPostActionLayout(hiddenConfig),
        )
    }

    @Test
    fun commentExposesQuoteActionThatPrefillsCommentText() {
        val user = createUser(1L, "commenter")
        val comment =
            JSON.decodeFromString<Comment>(
                """{"id":"comment-1","text":"都是生意","status":{"id":"status-1","text":"original post"}}""",
            ).copy(user = user)

        val post = assertNotNull(comment.render(accountKey).contentPostOrNull())
        val quote = post.actions.filterIsInstance<ActionMenu.Item>().single { it.actionFamily == PostActionFamily.Quote }
        val event = assertIs<ClickEvent.Deeplink>(quote.clickEvent)
        val route = assertIs<DeeplinkRoute.Compose.Quote>(DeeplinkRoute.parse(event.url))

        assertEquals("status-1", route.statusKey.id)
        assertEquals("//@commenter：都是生意", route.text)
    }

    /**
     * 评论 JSON 不带 status 时，转发必须用「列表所属的那条微博」的 id。
     * 绝不能退回 analysis_extra 里的 mid —— 那是评论自己的 mid，拿去转发
     * 会被服务端判成非法请求，表现就是「转发频繁 / 转发失败」。
     */
    @Test
    fun commentQuoteUsesParentStatusKeyInsteadOfCommentMid() {
        val user = createUser(1L, "commenter")
        val comment =
            JSON.decodeFromString<Comment>(
                """{"id":"comment-3","mid":"5000000000000001","analysis_extra":"mid:5000000000000001","text":"都是生意"}""",
            ).copy(user = user)

        val parent = MicroBlogKey(id = "post-9", host = accountKey.host)
        val post = assertNotNull(comment.render(accountKey, parentStatusKey = parent).contentPostOrNull())
        val quote = post.actions.filterIsInstance<ActionMenu.Item>().single { it.actionFamily == PostActionFamily.Quote }
        val event = assertIs<ClickEvent.Deeplink>(quote.clickEvent)
        val route = assertIs<DeeplinkRoute.Compose.Quote>(DeeplinkRoute.parse(event.url))

        assertEquals("post-9", route.statusKey.id)
        assertTrue(route.statusKey.id != "5000000000000001")
    }

    @Test
    fun commentQuotePrefillStaysWithinWeiboRepostLimit() {
        val user = createUser(1L, "commenter")
        val longText = "很长的评论".repeat(60)
        val comment =
            JSON.decodeFromString<Comment>(
                """{"id":"comment-4","text":"$longText","status":{"id":"status-2","text":"original post"}}""",
            ).copy(user = user)

        val post = assertNotNull(comment.render(accountKey).contentPostOrNull())
        val quote = post.actions.filterIsInstance<ActionMenu.Item>().single { it.actionFamily == PostActionFamily.Quote }
        val event = assertIs<ClickEvent.Deeplink>(quote.clickEvent)
        val route = assertIs<DeeplinkRoute.Compose.Quote>(DeeplinkRoute.parse(event.url))

        assertTrue(route.text.orEmpty().length <= 140)
    }

    @Test
    fun commentWithoutKnownParentStatusHasNoQuoteAction() {
        val comment = JSON.decodeFromString<Comment>("""{"id":"comment-2","text":"no parent"}""")

        val post = assertNotNull(comment.render(accountKey).contentPostOrNull())

        assertTrue(post.actions.none { it is ActionMenu.Item && it.actionFamily == PostActionFamily.Quote })
    }

    @Test
    fun userRenderPopulatesCanonicalProfileUrl() {
        val withId = createUser(123456L, "vvo_user").render(accountKey)
        val withoutId = User(id = null, screenName = "anonymous").render(accountKey)

        assertEquals("https://$vvoHostLong/u/123456", withId.url)
        assertNull(withoutId.url)
    }

    @Test
    fun statusAndCommentClicksUseGenericDetailAndTimelinePageRoutes() {
        val user = createUser(1L, "author")
        val status =
            JSON
                .decodeFromString<Status>("""{"id":"51001","bid":"51001","title":{"text":"热搜"},"text":"正文"}""")
                .copy(user = user)
        val renderedStatus = assertIs<UiTimelineV2.TimelinePostItem>(status.render(accountKey))
        val expectedDetail =
            DeeplinkRoute.Status.Detail(
                statusKey = MicroBlogKey("51001", accountKey.host),
                accountType =
                    dev.dimension.flare.model.AccountType
                        .Specific(accountKey),
            )
        assertEquals(
            expectedDetail,
            DeeplinkRoute.parse(assertIs<dev.dimension.flare.ui.model.ClickEvent.Deeplink>(renderedStatus.post.clickEvent).url),
        )
        assertEquals(
            expectedDetail,
            DeeplinkRoute.parse(
                assertIs<dev.dimension.flare.ui.model.ClickEvent.Deeplink>(
                    requireNotNull(renderedStatus.presentation.message).clickEvent,
                ).url,
            ),
        )

        for (href in listOf("98765", "/status/98765")) {
            val text = renderVVOText("""<a href="$href">查看微博</a>""", accountKey)
            val block = assertIs<RenderContent.Text>(text.renderRuns.single())
            val run = assertIs<RenderRun.Text>(block.runs.single())
            val linkRoute = assertIs<DeeplinkRoute.Status.Detail>(DeeplinkRoute.parse(requireNotNull(run.style.link)))
            assertEquals(MicroBlogKey("98765", accountKey.host), linkRoute.statusKey)
        }

        val notificationComment =
            JSON.decodeFromString<Comment>(
                """{"id":"701","status":{"id":"51001","mid":"51001","bid":"51001","text":"原博"}}""",
            )
        val notificationItem = assertIs<UiTimelineV2.TimelinePostItem>(notificationComment.render(accountKey))
        val notificationPost = notificationItem.post
        assertEquals(
            "51001",
            notificationItem.presentation.quotes
                .single()
                .statusKey.id,
        )
        assertNull(notificationItem.presentation.replyPreview)
        assertEquals(
            expectedDetail,
            DeeplinkRoute.parse(assertIs<dev.dimension.flare.ui.model.ClickEvent.Deeplink>(notificationPost.clickEvent).url),
        )

        val floorComment =
            JSON.decodeFromString<Comment>(
                """{"id":"801","total_number":4,"comments":[{"id":"802","text":"子回复","status":{"id":"51001","mid":"51001"}}]}""",
            )
        val renderedFloor = assertIs<UiTimelineV2.TimelinePostItem>(floorComment.render(accountKey, rootStatusId = "51001"))
        val expectedPage =
            DeeplinkRoute.Timeline.Page(
                accountType =
                    dev.dimension.flare.model.AccountType
                        .Specific(accountKey),
                pluginId = "VVo",
                platformId = "VVo",
                packageHash = "",
                pageId = "comment_replies",
                title =
                    dev.dimension.flare.ui.model.UiStrings.Comments
                        .let {
                            dev.dimension.flare.ui.model.UiText
                                .Localized(it)
                        },
                parameters = mapOf("commentId" to "801", "rootStatusId" to "51001"),
                detailStatusKey = MicroBlogKey("801", accountKey.host),
            )
        assertEquals(
            expectedPage,
            DeeplinkRoute.parse(assertIs<dev.dimension.flare.ui.model.ClickEvent.Deeplink>(renderedFloor.post.clickEvent).url),
        )
        val preview = assertNotNull(renderedFloor.presentation.replyPreview)
        val reply = preview.items.single()
        assertEquals(4L, preview.totalCount)
        assertEquals(Instant.DISTANT_PAST, reply.createdAt.value)
        assertTrue(renderedFloor.post.references.isEmpty())
        assertEquals(renderedFloor.post.clickEvent, preview.target)
        assertEquals(
            expectedPage,
            DeeplinkRoute.parse(
                assertIs<dev.dimension.flare.ui.model.ClickEvent.Deeplink>(
                    reply.clickEvent,
                ).url,
            ),
        )
    }

    @Test
    fun webCommentExtractsImagesFromUrlStructAndDirectPicInfos() {
        val urlStructComment =
            JSON.decodeFromString<Comment>(
                """
                {
                  "id": "910",
                  "text": "带图评论",
                  "text_raw": "带图评论 http://t.cn/A6pic1",
                  "pic_num": 1,
                  "url_struct": [
                    {
                      "short_url": "http://t.cn/A6pic1",
                      "url_title": "查看图片",
                      "url_type": 39,
                      "pic_ids": ["pid1"],
                      "pic_infos": {
                        "pid1": {
                          "thumbnail": {"url": "//wx4.sinaimg.cn/thumbnail/pid1.jpg"},
                          "bmiddle": {"url": "http://wx4.sinaimg.cn/bmiddle/pid1.jpg"},
                          "large": {"url": "https://wx4.sinaimg.cn/large/pid1.jpg"},
                          "woriginal": {"url": "https://wx4.sinaimg.cn/woriginal/pid1.jpg"}
                        }
                      }
                    }
                  ]
                }
                """.trimIndent(),
            )
        val renderedUrlStruct = assertIs<UiTimelineV2.Post>(urlStructComment.render(accountKey, rootStatusId = "51001"))
        val image = assertIs<UiMedia.Image>(renderedUrlStruct.images.single())
        assertEquals("https://wx4.sinaimg.cn/large/pid1.jpg", image.url)
        assertEquals("https://wx4.sinaimg.cn/bmiddle/pid1.jpg", image.previewUrl)
        assertEquals(ProxyRef.Account(accountKey), image.proxy)

        val directPicInfosComment =
            JSON.decodeFromString<Comment>(
                """
                {
                  "id": "911",
                  "text": "多图评论",
                  "pic_num": 2,
                  "pic_ids": ["second", "first"],
                  "pic_infos": {
                    "first": {
                      "bmiddle": {"url": "https://wx1.sinaimg.cn/bmiddle/first.jpg", "width": 440, "height": 330},
                      "large": {"url": "https://wx1.sinaimg.cn/large/first.jpg", "width": 1200, "height": 900}
                    },
                    "second": {
                      "original": {"url": "https://wx2.sinaimg.cn/original/second.jpg", "width": 800, "height": 600}
                    }
                  }
                }
                """.trimIndent(),
            )
        val renderedDirect = assertIs<UiTimelineV2.Post>(directPicInfosComment.render(accountKey, rootStatusId = "51001"))
        assertEquals(2, renderedDirect.images.size)
        val firstOrdered = assertIs<UiMedia.Image>(renderedDirect.images[0])
        assertEquals("https://wx2.sinaimg.cn/original/second.jpg", firstOrdered.url)
        assertEquals(800f, firstOrdered.width)
        assertEquals(600f, firstOrdered.height)
        val secondOrdered = assertIs<UiMedia.Image>(renderedDirect.images[1])
        assertEquals("https://wx1.sinaimg.cn/large/first.jpg", secondOrdered.url)
        assertEquals("https://wx1.sinaimg.cn/bmiddle/first.jpg", secondOrdered.previewUrl)
        assertEquals(1200f, secondOrdered.width)
        assertEquals(900f, secondOrdered.height)

        val emptyArraysComment =
            JSON.decodeFromString<Comment>("""{"id":"912","text":"纯文本","pic_infos":[],"url_struct":[]}""")
        assertTrue(assertIs<UiTimelineV2.Post>(emptyArraysComment.render(accountKey)).images.isEmpty())
    }

    @Test
    fun webReplyDoesNotInheritParentCommentImageFromUrlStruct() {
        val parentPicEntry =
            """
            {
              "short_url": "http://t.cn/parentPic",
              "url_title": "查看图片",
              "url_type": 39,
              "pic_ids": ["parentPid"],
              "pic_infos": {
                "parentPid": {
                  "bmiddle": {"url": "https://wx1.sinaimg.cn/bmiddle/parentPid.jpg"},
                  "large": {"url": "https://wx1.sinaimg.cn/large/parentPid.jpg"}
                }
              }
            }
            """.trimIndent()
        val ownPicEntry =
            """
            {
              "short_url": "http://t.cn/ownPic",
              "url_title": "查看图片",
              "url_type": 39,
              "pic_ids": ["ownPid"],
              "pic_infos": {
                "ownPid": {
                  "bmiddle": {"url": "https://wx2.sinaimg.cn/bmiddle/ownPid.jpg"},
                  "large": {"url": "https://wx2.sinaimg.cn/large/ownPid.jpg"}
                }
              }
            }
            """.trimIndent()

        val textOnlyReply =
            JSON.decodeFromString<Comment>(
                """
                {
                  "id": "920",
                  "text": "回复@楼上: 哈哈",
                  "text_raw": "回复@楼上: 哈哈",
                  "pic_num": 0,
                  "url_struct": [$parentPicEntry]
                }
                """.trimIndent(),
            )
        assertTrue(assertIs<UiTimelineV2.Post>(textOnlyReply.render(accountKey, rootStatusId = "51001")).images.isEmpty())

        val replyWithOwnPic =
            JSON.decodeFromString<Comment>(
                """
                {
                  "id": "921",
                  "text": "回复@楼上: 看我的图",
                  "text_raw": "回复@楼上: 看我的图 http://t.cn/ownPic",
                  "pic_num": 1,
                  "url_struct": [$parentPicEntry, $ownPicEntry]
                }
                """.trimIndent(),
            )
        val renderedReply = assertIs<UiTimelineV2.Post>(replyWithOwnPic.render(accountKey, rootStatusId = "51001"))
        val ownImage = assertIs<UiMedia.Image>(renderedReply.images.single())
        assertEquals("https://wx2.sinaimg.cn/large/ownPid.jpg", ownImage.url)
        assertEquals("https://wx2.sinaimg.cn/bmiddle/ownPid.jpg", ownImage.previewUrl)
    }

    private fun createStatus(
        id: String,
        user: User,
        text: String,
        pics: kotlinx.serialization.json.JsonElement? = null,
        retweetedStatus: Status? = null,
    ): Status =
        Status(
            id = id,
            bid = id,
            user = user,
            text = text,
            createdAt = Instant.parse("2024-01-01T00:00:00Z"),
            pics = pics,
            retweetedStatus = retweetedStatus,
        )

    private fun createUser(
        id: Long,
        name: String,
    ): User =
        User(
            id = id,
            screenName = name,
            profileImageURL = "https://weibo.cn/$name.jpg",
            avatarHD = "https://weibo.cn/$name-hd.jpg",
            followersCountStr = "0",
        )
}

@Module
internal class VvoRenderTestModule {
    @Single
    fun platformFormatter(): PlatformFormatter = TestFormatter()
}
