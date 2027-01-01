package dev.dimension.flare.data.datasource.pixiv

import dev.dimension.flare.data.datasource.microblog.ActionMenu
import dev.dimension.flare.data.model.PostMediaLayout
import dev.dimension.flare.data.network.pixiv.model.PixivComment
import dev.dimension.flare.data.network.pixiv.model.PixivIllust
import dev.dimension.flare.data.network.pixiv.model.PixivImageUrls
import dev.dimension.flare.data.network.pixiv.model.PixivMetaPage
import dev.dimension.flare.data.network.pixiv.model.PixivMetaSinglePage
import dev.dimension.flare.data.network.pixiv.model.PixivUser
import dev.dimension.flare.data.network.pixiv.model.PixivUserDetailResponse
import dev.dimension.flare.data.platform.PixivCredential
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.model.ClickEvent
import dev.dimension.flare.ui.model.TranslationBarState
import dev.dimension.flare.ui.model.TranslationDisplayState
import dev.dimension.flare.ui.model.UiIcon
import dev.dimension.flare.ui.model.UiMedia
import dev.dimension.flare.ui.model.UiTranslatableText
import dev.dimension.flare.ui.render.toUiPlainText
import kotlinx.collections.immutable.persistentListOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue

class PixivMapperTest {
    @Test
    fun ugoiraKeepsAccountPosterAndOriginalFrames() {
        val account = MicroBlogKey("viewer", "pixiv.net")
        val media =
            pixivIllust(
                imageUrls = PixivImageUrls(medium = "poster.jpg"),
                metaSinglePage = PixivMetaSinglePage(originalImageUrl = "https://i.pximg.net/img-original/123_ugoira0.png"),
            ).copy(type = "ugoira").toUiMedia(account).single()
        val animation = assertIs<UiMedia.Ugoira>(media)
        assertEquals(account, animation.accountKey)
        assertEquals("poster.jpg", animation.previewUrl)
        assertEquals("https://i.pximg.net/img-original/123_ugoira0.png", animation.originalFrameUrl)
        assertEquals("https://www.pixiv.net/artworks/146347478", animation.url)
    }

    @Test
    fun mappedIllustAndCommentSetCarouselPreferredMediaLayout() {
        val account = MicroBlogKey("viewer", "pixiv.net")
        val illust = pixivIllust(imageUrls = PixivImageUrls(medium = "poster.jpg"))
        val comment =
            PixivComment(
                id = 99L,
                comment = "Nice artwork",
                date = "2026-06-22T22:10:00+00:00",
                user = PixivUser(id = 42L, name = "Viewer", account = "viewer"),
            )

        assertEquals(PostMediaLayout.Carousel, illust.toUiTimeline(account).preferredMediaLayout)
        assertEquals(
            PostMediaLayout.Carousel,
            comment.toUiTimeline(accountKey = account, illustKey = pixivIllustKey(illust.id)).preferredMediaLayout,
        )
    }

    @Test
    fun viewCountUsesEyeIcon() {
        val post =
            pixivIllust(
                imageUrls = PixivImageUrls(medium = "https://example.com/medium.jpg"),
                totalView = 123,
            ).toUiTimeline(accountKey = MicroBlogKey("21714218", "pixiv.net"))

        val viewCountAction = assertIs<ActionMenu.Item>(post.actions.first())
        assertEquals(UiIcon.Eye, viewCountAction.icon)
        assertEquals(123L, viewCountAction.count?.value)
    }

    @Test
    fun singlePageIllustUsesMetaSinglePageOriginalImageUrl() {
        val post =
            pixivIllust(
                imageUrls =
                    PixivImageUrls(
                        squareMedium = "https://example.com/square.jpg",
                        medium = "https://example.com/medium.jpg",
                        large = "https://example.com/large.jpg",
                    ),
                metaSinglePage =
                    PixivMetaSinglePage(
                        originalImageUrl = "https://example.com/original.png",
                    ),
            ).toUiMedia(MicroBlogKey("viewer", "pixiv.net"))

        val image = assertIs<UiMedia.Image>(post.single())
        assertEquals("https://example.com/original.png", image.url)
        assertEquals("https://example.com/medium.jpg", image.previewUrl)
    }

    @Test
    fun multiPageIllustUsesPageImageUrls() {
        val post =
            pixivIllust(
                imageUrls =
                    PixivImageUrls(
                        medium = "https://example.com/cover-medium.jpg",
                        large = "https://example.com/cover-large.jpg",
                    ),
                metaSinglePage =
                    PixivMetaSinglePage(
                        originalImageUrl = "https://example.com/cover-original.png",
                    ),
                metaPages =
                    listOf(
                        PixivMetaPage(
                            imageUrls =
                                PixivImageUrls(
                                    medium = "https://example.com/page-0-medium.jpg",
                                    large = "https://example.com/page-0-large.jpg",
                                    original = "https://example.com/page-0-original.png",
                                ),
                        ),
                    ),
            ).toUiMedia(MicroBlogKey("viewer", "pixiv.net"))

        val image = assertIs<UiMedia.Image>(post.single())
        assertEquals("https://example.com/page-0-original.png", image.url)
        assertEquals("https://example.com/page-0-medium.jpg", image.previewUrl)
    }

    @Test
    fun galleryDetailPreservesBothTextsAndTheCachedDisplayChoice() {
        val account = MicroBlogKey("viewer", "pixiv.net")
        val post =
            pixivIllust(PixivImageUrls(medium = "poster.jpg")).toUiTimeline(account).copy(
                contentWarning = UiTranslatableText("Original title".toUiPlainText(), "Translated title".toUiPlainText()),
                content = UiTranslatableText("Original caption".toUiPlainText(), "Translated caption".toUiPlainText()),
                translationDisplayState = TranslationDisplayState.Translated,
                sourceLanguages = persistentListOf("ja"),
                detectedSourceLanguage = "ja",
            )
        val detail = post.toGalleryDetail(account)
        assertEquals("Original title", detail.title)
        assertEquals("Original caption", detail.content?.raw)
        assertEquals("Translated title", detail.translation?.title)
        assertEquals("Translated caption", detail.translation?.content?.raw)
        assertEquals(TranslationDisplayState.Translated, detail.translation?.state)
        assertEquals("ja", detail.translation?.detectedSourceLanguage)
        assertEquals(persistentListOf("ja"), detail.sourceLanguages)
        assertSame(post.images, detail.images)
        val original = post.copy(translationDisplayState = TranslationDisplayState.Hidden).toGalleryDetail(account)
        assertEquals(TranslationDisplayState.Hidden, original.translation?.state)
        assertEquals("Translated caption", original.translation?.content?.raw)
    }

    @Test
    fun untranslatedGalleryStillExposesManualTranslation() {
        val account = MicroBlogKey("viewer", "pixiv.net")
        val base = pixivIllust(PixivImageUrls(medium = "poster.jpg")).toUiTimeline(account)

        // Fresh/unapplied post with translationBar == null must NOT be misclassified as suppressed.
        val unapplied = base.toGalleryDetail(account)
        assertEquals(TranslationDisplayState.Hidden, unapplied.translation?.state)
        assertEquals(null, unapplied.translation?.content)
        assertEquals(base.contentWarning?.original?.raw, unapplied.title)
        assertFalse(unapplied.translation!!.suppressedAsUnchangedOrSameLanguage)
        assertTrue(unapplied.translation!!.canTriggerTranslation)

        val idle =
            base
                .copy(
                    translationBar =
                        TranslationBarState(
                            status = TranslationBarState.Status.Idle,
                            sourceLanguageCode = "en",
                            clickEvent = ClickEvent.Noop,
                        ),
                    translationSuppressed = false,
                    canTriggerTranslation = true,
                ).toGalleryDetail(account)
        assertEquals(TranslationDisplayState.Hidden, idle.translation?.state)
        assertFalse(idle.translation!!.suppressedAsUnchangedOrSameLanguage)
        assertTrue(idle.translation!!.canTriggerTranslation)

        val suppressed =
            base
                .copy(
                    translationBar = null,
                    translationSuppressed = true,
                    canTriggerTranslation = false,
                ).toGalleryDetail(account)
        assertEquals(TranslationDisplayState.Hidden, suppressed.translation?.state)
        assertTrue(suppressed.translation!!.suppressedAsUnchangedOrSameLanguage)
        assertFalse(suppressed.translation!!.canTriggerTranslation)
    }

    @Test
    fun profileMappersPopulateCanonicalPixivUrl() {
        val user = PixivUser(id = 42L, name = "Artist", account = "artist")
        val credential =
            PixivCredential(
                accessToken = "token",
                refreshToken = "refresh",
                expiresAtEpochSeconds = 1L,
                userId = 42L,
                userAccount = "artist",
            )
        val detail = PixivUserDetailResponse(user = user)

        assertEquals("https://www.pixiv.net/users/42", user.toUiProfile().url)
        assertEquals("https://www.pixiv.net/users/42", credential.toUiProfile().url)
        assertEquals("https://www.pixiv.net/users/42", detail.toUiProfile().url)
    }

    private fun pixivIllust(
        imageUrls: PixivImageUrls,
        metaSinglePage: PixivMetaSinglePage? = null,
        metaPages: List<PixivMetaPage> = emptyList(),
        totalView: Long = 0,
    ): PixivIllust =
        PixivIllust(
            id = 146347478,
            title = "As if in a dream",
            type = "illust",
            imageUrls = imageUrls,
            user =
                PixivUser(
                    id = 21714218,
                    name = "Hyde",
                    account = "hidetohyde",
                ),
            createDate = "2026-06-22T22:09:00+00:00",
            width = 4000,
            height = 3000,
            metaSinglePage = metaSinglePage,
            metaPages = metaPages,
            totalView = totalView,
        )
}
