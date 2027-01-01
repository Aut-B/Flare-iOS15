package dev.dimension.flare.data.datasource.fanbox

import dev.dimension.flare.common.JSON
import dev.dimension.flare.data.network.fanbox.FanboxCommentItem
import dev.dimension.flare.data.network.fanbox.FanboxCoverEntity
import dev.dimension.flare.data.network.fanbox.FanboxCreatorDetailBody
import dev.dimension.flare.data.network.fanbox.FanboxPostDetailBody
import dev.dimension.flare.data.network.fanbox.FanboxPostDetailResponse
import dev.dimension.flare.data.network.fanbox.FanboxPostEntity
import dev.dimension.flare.data.network.fanbox.FanboxUserEntity
import dev.dimension.flare.data.platform.FanboxCredential
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.model.ClickEvent
import dev.dimension.flare.ui.model.UiArticleAuthor
import dev.dimension.flare.ui.model.UiArticleBlock
import dev.dimension.flare.ui.render.RenderRun
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FanboxMapperTest {
    @Test
    fun articleTextParsesHttpLinks() {
        val article =
            FanboxPostDetailBody(
                body =
                    FanboxPostDetailBody.BodyContent(
                        blocks =
                            listOf(
                                FanboxPostDetailBody.Block(
                                    type = "p",
                                    text = "See http://example.com and https://example.org/path.",
                                ),
                            ),
                    ),
                creatorId = "creator",
                id = "post",
                publishedDatetime = "2024-01-02T03:04:05+00:00",
                title = "Title",
            ).toUiArticle(accountKey = MicroBlogKey(id = "1", host = "fanbox.cc"))

        val block = assertIs<UiArticleBlock.Text>(article.content.blocks.single())
        val runs = block.content.runs.map { assertIs<RenderRun.Text>(it) }

        assertEquals("See ", runs[0].text)
        assertEquals("http://example.com", runs[1].text)
        assertEquals("http://example.com", runs[1].style.link)
        assertEquals(" and ", runs[2].text)
        assertEquals("https://example.org/path", runs[3].text)
        assertEquals("https://example.org/path", runs[3].style.link)
        assertEquals(".", runs[4].text)
    }

    @Test
    fun articlePreservesTextMetadataAndEmbeds() {
        val article = decodeArticle(MODERN_ARTICLE_RESPONSE)
        val blocks = article.content.blocks

        val textBlock = assertIs<UiArticleBlock.Text>(blocks[0])
        val runs = textBlock.content.runs.map { assertIs<RenderRun.Text>(it) }
        val linkedRun = runs.single { it.text == "this" }
        val clampedRun = runs.single { it.text == "link" }
        assertTrue(linkedRun.style.bold)
        assertEquals("https://example.com/linked", linkedRun.style.link)
        assertTrue(clampedRun.style.italic)

        val urlEmbed = assertIs<UiArticleBlock.Embed>(blocks[1])
        assertEquals("https://example.com/article", urlEmbed.url)

        val providerEmbed = assertIs<UiArticleBlock.Embed>(blocks[2])
        assertEquals("YouTube", providerEmbed.title)
        assertEquals("https://www.youtube.com/watch?v=abc123", providerEmbed.url)

        val soundcloudEmbed = assertIs<UiArticleBlock.Embed>(blocks[3])
        assertEquals("SoundCloud", soundcloudEmbed.title)
        assertEquals("https://soundcloud.com/artist/track", soundcloudEmbed.url)

        val fanboxEmbed = assertIs<UiArticleBlock.Embed>(blocks[4])
        assertEquals("pixivFANBOX", fanboxEmbed.title)
        assertEquals("https://www.pixiv.net/fanbox/creator/42/post/99", fanboxEmbed.url)

        val unknownProviderEmbed = assertIs<UiArticleBlock.Embed>(blocks[5])
        assertEquals("new service", unknownProviderEmbed.title)
        assertEquals("https://www.fanbox.cc/@creator/posts/post", unknownProviderEmbed.url)
    }

    @Test
    fun legacyVideoPostMapsProviderEmbed() {
        val article = decodeArticle(LEGACY_VIDEO_RESPONSE)
        val block = assertIs<UiArticleBlock.Embed>(article.content.blocks.single())

        assertEquals("Vimeo", block.title)
        assertEquals("https://vimeo.com/12345", block.url)
    }

    @Test
    fun legacyEntryPostUsesHtmlRenderer() {
        val article = decodeArticle(LEGACY_ENTRY_RESPONSE)
        val block = assertIs<UiArticleBlock.Text>(article.content.blocks.single())
        val runs = block.content.runs.map { assertIs<RenderRun.Text>(it) }

        assertEquals("Hello world.", runs.joinToString(separator = "") { it.text })
        assertTrue(runs.single { it.text == "world" }.style.bold)
    }

    @Test
    fun profileMappersPopulateCanonicalFanboxUrlOnlyWithNonBlankCreatorId() {
        val accountKey = MicroBlogKey(id = "1", host = "fanbox.cc")
        val creatorDetail = FanboxCreatorDetailBody(creatorId = "artist")
        val blankCreatorDetail = FanboxCreatorDetailBody(creatorId = "   ")
        val supporterCredential = FanboxCredential(sessionId = "s", userId = "99", creatorId = null)
        val creatorCredential = FanboxCredential(sessionId = "s", userId = "99", creatorId = "artist")
        val articleAuthor =
            assertIs<UiArticleAuthor.Profile>(
                FanboxPostDetailBody(
                    creatorId = "artist",
                    id = "post",
                    publishedDatetime = "2024-01-02T03:04:05+00:00",
                    user = FanboxUserEntity(name = "Artist", userId = "99"),
                ).toUiArticle(accountKey = accountKey).author,
            ).profile
        val commentPost =
            FanboxCommentItem(
                createdDatetime = "2024-01-02T03:04:05+00:00",
                id = "comment",
                user = FanboxUserEntity(name = "Commenter", userId = "99"),
            ).toUiTimeline(
                accountKey = accountKey,
                postKey = fanboxPostKey("post"),
            )
        val commentAuthor = commentPost.user

        assertEquals("https://www.fanbox.cc/@artist", creatorDetail.toUiProfile().url)
        assertNull(blankCreatorDetail.toUiProfile().url)
        assertNull(supporterCredential.toUiProfile().url)
        assertEquals("https://www.fanbox.cc/@artist", creatorCredential.toUiProfile().url)
        assertEquals("https://www.fanbox.cc/@artist", articleAuthor.url)
        assertIs<ClickEvent.Deeplink>(articleAuthor.clickEvent)
        assertNull(commentAuthor?.url)
        assertEquals(ClickEvent.Noop, commentAuthor?.clickEvent)
        assertEquals(ClickEvent.Noop, commentPost.clickEvent)
    }

    @Test
    fun mediaHeadersScopeCookieToFanboxDomainsAndOmitOnExternalHosts() {
        val mediaAuth =
            FanboxCredential(
                sessionId = "secret-sess",
                userId = "1",
                userAgent = "TestUA",
            ).toFanboxMediaAuth()

        val fanboxHeaders = assertNotNull(mediaAuth.headersFor("https://downloads.fanbox.cc/files/post/1.png"))
        assertEquals("FANBOXSESSID=secret-sess", fanboxHeaders["Cookie"])
        assertEquals("https://www.fanbox.cc", fanboxHeaders["Origin"])
        assertEquals("https://www.fanbox.cc/", fanboxHeaders["Referer"])
        assertEquals("TestUA", fanboxHeaders["User-Agent"])

        val pximgHeaders = assertNotNull(mediaAuth.headersFor("https://pixiv.pximg.net/c/1200x630/img.jpg"))
        assertFalse(pximgHeaders.containsKey("Cookie"))
        assertEquals("https://www.fanbox.cc/", pximgHeaders["Referer"])

        assertNull(mediaAuth.headersFor("https://external.example/pic.png"))
        assertNull(mediaAuth.headersFor("https://i.ytimg.com/vi/abc/hqdefault.jpg"))
    }

    @Test
    fun videoCoversAndVideoPostsResolveYoutubeThumbnails() {
        val accountKey = MicroBlogKey(id = "1", host = "fanbox.cc")
        val feed =
            FanboxPostEntity(
                id = "12785825",
                creatorId = "shokora",
                title = "Video cover",
                publishedDatetime = "2026-01-01T00:00:00+00:00",
                cover =
                    FanboxCoverEntity(
                        type = "video",
                        url = null,
                        video =
                            FanboxCoverEntity.Video(
                                serviceProvider = "youtube",
                                videoId = "IsHQbmIhd-Q",
                            ),
                    ),
            ).toUiTimeline(accountKey = accountKey)
        assertEquals("https://i.ytimg.com/vi/IsHQbmIhd-Q/hqdefault.jpg", feed.media?.url)

        val videoArticle =
            FanboxPostDetailBody(
                id = "12785825",
                creatorId = "shokora",
                type = "video",
                coverImageUrl = null,
                imageForShare = "https://pixiv.pximg.net/creator-banner.jpg",
                publishedDatetime = "2026-01-01T00:00:00+00:00",
                body =
                    FanboxPostDetailBody.BodyContent(
                        text = "Description",
                        video =
                            FanboxPostDetailBody.ProviderEmbed(
                                serviceProvider = "youtube",
                                videoId = "IsHQbmIhd-Q",
                            ),
                    ),
            ).toUiArticle(accountKey = accountKey)
        assertEquals("https://i.ytimg.com/vi/IsHQbmIhd-Q/hqdefault.jpg", videoArticle.cover?.url)
    }

    private fun decodeArticle(response: String) =
        JSON
            .decodeFromString(FanboxPostDetailResponse.serializer(), response)
            .body
            .toUiArticle(accountKey = MicroBlogKey(id = "1", host = "fanbox.cc"))

    private companion object {
        val MODERN_ARTICLE_RESPONSE =
            """
            {
              "body": {
                "post": {
                  "id": "post",
                  "creatorId": "creator",
                  "publishedDatetime": "2024-01-02T03:04:05+00:00",
                  "type": "article",
                  "body": {
                    "blocks": [
                      {
                        "type": "p",
                        "text": "Read this link",
                        "styles": [
                          { "type": "bold", "offset": 5, "length": 4 },
                          { "type": "italic", "offset": 10, "length": 100 },
                          { "type": "underline", "offset": 100, "length": 1 }
                        ],
                        "links": [
                          { "offset": 5, "length": 4, "url": "https://example.com/linked" }
                        ]
                      },
                      {
                        "type": "url_embed",
                        "urlEmbedId": "url-1",
                        "styles": null,
                        "links": null
                      },
                      { "type": "embed", "embedId": "embed-1" },
                      { "type": "embed", "embedId": "embed-soundcloud" },
                      { "type": "embed", "embedId": "embed-fanbox" },
                      { "type": "embed", "embedId": "embed-2" }
                    ],
                    "urlEmbedMap": {
                      "url-1": {
                        "id": "url-1",
                        "type": "html.card",
                        "url": "https://example.com/article"
                      }
                    },
                    "embedMap": {
                      "embed-1": {
                        "serviceProvider": "youtube",
                        "videoId": "abc123"
                      },
                      "embed-soundcloud": {
                        "serviceProvider": "soundcloud",
                        "contentId": "artist/track"
                      },
                      "embed-fanbox": {
                        "serviceProvider": "fanbox",
                        "contentId": "creator/42/post/99"
                      },
                      "embed-2": {
                        "serviceProvider": "new_service",
                        "contentId": "opaque-id"
                      }
                    }
                  }
                }
              }
            }
            """.trimIndent()

        val LEGACY_VIDEO_RESPONSE =
            """
            {
              "body": {
                "post": {
                  "id": "video-post",
                  "creatorId": "creator",
                  "publishedDatetime": "2024-01-02T03:04:05+00:00",
                  "type": "video",
                  "body": {
                    "video": {
                      "serviceProvider": "vimeo",
                      "videoId": "12345"
                    }
                  }
                }
              }
            }
            """.trimIndent()

        val LEGACY_ENTRY_RESPONSE =
            """
            {
              "body": {
                "post": {
                  "id": "entry-post",
                  "creatorId": "creator",
                  "publishedDatetime": "2024-01-02T03:04:05+00:00",
                  "type": "entry",
                  "body": {
                    "html": "<p>Hello <strong>world</strong>.</p>"
                  }
                }
              }
            }
            """.trimIndent()
    }
}
