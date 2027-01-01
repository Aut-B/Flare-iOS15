package dev.dimension.flare.ui.component.status

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.dimension.flare.data.model.GalleryContentDisplay
import dev.dimension.flare.data.model.TimelineDisplayMode
import dev.dimension.flare.data.model.appearance.TimelineAppearance
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.component.AvatarScaleRole
import dev.dimension.flare.ui.component.LocalNetworkImageAllowHardware
import dev.dimension.flare.ui.component.LocalTimelineAppearance
import dev.dimension.flare.ui.component.scaledSize
import dev.dimension.flare.ui.model.ClickEvent
import dev.dimension.flare.ui.model.TranslationDisplayState
import dev.dimension.flare.ui.model.UiMedia
import dev.dimension.flare.ui.model.UiTimelineV2
import dev.dimension.flare.ui.model.UiTranslatableText
import dev.dimension.flare.ui.model.createSampleStatus
import dev.dimension.flare.ui.model.createSampleUser
import dev.dimension.flare.ui.render.toUiPlainText
import dev.dimension.flare.ui.route.DeeplinkRoute
import dev.dimension.flare.ui.theme.PlatformTheme
import io.github.composefluent.FluentTheme
import kotlinx.collections.immutable.persistentListOf
import org.junit.Rule
import org.junit.Test
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.File
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import androidx.compose.ui.graphics.Color as ComposeColor

class GalleryContentDisplayTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun autoModeShowsPostTextOnlyWhenPreferredAndOverridesWin() {
        val opened = mutableListOf<String>()
        val uriHandler = recordingUriHandler(opened)
        val caption = "Gallery post caption"
        val mediaDescription = "Gallery artwork"
        val postUrl = "flare://post/gallery-1"
        val basePost =
            sampleMediaPost(
                id = "gallery-1",
                caption = caption,
                mediaDescription = mediaDescription,
                clickUrl = postUrl,
                preferredShowGalleryContent = false,
            )

        var post by mutableStateOf(basePost)
        var display by mutableStateOf(GalleryContentDisplay.Auto)

        compose.setContent {
            FluentTheme {
                CompositionLocalProvider(
                    LocalTimelineAppearance provides TimelineAppearance(galleryContentDisplay = display),
                    LocalNetworkImageAllowHardware provides false,
                    LocalUriHandler provides uriHandler,
                    LocalDensity provides Density(1f),
                ) {
                    Box(Modifier.width(240.dp)) {
                        GalleryTimelineItem(item = post)
                    }
                }
            }
        }

        // preferredShowGalleryContent = false under Auto -> text hidden
        compose.onNodeWithText(caption, useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithContentDescription(mediaDescription, useUnmergedTree = true).assertIsDisplayed()

        // Override to Show -> text visible; clicking text triggers post.onClicked, clicking media triggers post.openMedia
        compose.runOnIdle { display = GalleryContentDisplay.Show }
        compose.onNodeWithText(caption, useUnmergedTree = true).assertIsDisplayed()

        compose.onNodeWithText(caption, useUnmergedTree = true).performClick()
        compose.runOnIdle {
            assertEquals(listOf(postUrl), opened)
            opened.clear()
        }

        compose.onNodeWithContentDescription(mediaDescription, useUnmergedTree = true).performClick()
        compose.runOnIdle {
            assertEquals(1, opened.size)
            val route = DeeplinkRoute.parse(opened.single())
            assertIs<DeeplinkRoute.Media.StatusMedia>(route)
            assertEquals(basePost.statusKey, route.statusKey)
            opened.clear()
        }

        // preferredShowGalleryContent = true under Auto -> text visible
        compose.runOnIdle {
            post = basePost.copy(preferredShowGalleryContent = true)
            display = GalleryContentDisplay.Auto
        }
        compose.onNodeWithText(caption, useUnmergedTree = true).assertIsDisplayed()

        // Override to Hide -> text hidden
        compose.runOnIdle { display = GalleryContentDisplay.Hide }
        compose.onNodeWithText(caption, useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithContentDescription(mediaDescription, useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun textOnlyPostAndShowMediaFalseKeepTextEvenUnderHide() {
        val caption = "Keep visible under hide"
        val mediaDescription = "Hidden media artwork"
        val baseMediaPost =
            sampleMediaPost(
                id = "gallery-2",
                caption = caption,
                mediaDescription = mediaDescription,
                clickUrl = "flare://post/gallery-2",
            )
        var post by mutableStateOf(baseMediaPost.copy(images = persistentListOf()))
        var showMedia by mutableStateOf(true)

        compose.setContent {
            FluentTheme {
                CompositionLocalProvider(
                    LocalTimelineAppearance provides
                        TimelineAppearance(
                            galleryContentDisplay = GalleryContentDisplay.Hide,
                            showMedia = showMedia,
                        ),
                    LocalNetworkImageAllowHardware provides false,
                    LocalDensity provides Density(1f),
                ) {
                    Box(Modifier.width(240.dp)) {
                        GalleryTimelineItem(item = post)
                    }
                }
            }
        }

        // Text-only post under Hide -> text kept
        compose.onNodeWithText(caption, useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithContentDescription(mediaDescription, useUnmergedTree = true).assertDoesNotExist()

        // Media post with showMedia = false under Hide -> text kept, media hidden
        compose.runOnIdle {
            post = baseMediaPost
            showMedia = false
        }
        compose.onNodeWithText(caption, useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithContentDescription(mediaDescription, useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun contentWarningGuardsHiddenBodyAndProvidesTitleFallbackWhenBodyEmpty() {
        val cwWarning = "CW Warning"
        val secretBody = "Secret Body"
        val pixivTitle = "Pixiv Title"
        val mediaPostWithBody =
            sampleMediaPost(
                id = "gallery-cw-1",
                caption = secretBody,
                mediaDescription = "CW artwork",
                clickUrl = "flare://post/gallery-cw-1",
            ).copy(contentWarning = UiTranslatableText(cwWarning.toUiPlainText()))
        val mediaPostEmptyBody =
            sampleMediaPost(
                id = "gallery-cw-2",
                caption = "",
                mediaDescription = "Pixiv artwork",
                clickUrl = "flare://post/gallery-cw-2",
            ).copy(contentWarning = UiTranslatableText(pixivTitle.toUiPlainText()))

        var post by mutableStateOf(mediaPostWithBody)
        var expandContentWarning by mutableStateOf(false)

        compose.setContent {
            FluentTheme {
                CompositionLocalProvider(
                    LocalTimelineAppearance provides
                        TimelineAppearance(
                            galleryContentDisplay = GalleryContentDisplay.Show,
                            expandContentWarning = expandContentWarning,
                        ),
                    LocalNetworkImageAllowHardware provides false,
                    LocalDensity provides Density(1f),
                ) {
                    Box(Modifier.width(240.dp)) {
                        GalleryTimelineItem(item = post)
                    }
                }
            }
        }

        // expandContentWarning = false -> CW rendered, body hidden
        compose.onNodeWithText(cwWarning, useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText(secretBody, useUnmergedTree = true).assertDoesNotExist()

        // expandContentWarning = true -> body rendered
        compose.runOnIdle { expandContentWarning = true }
        compose.onNodeWithText(secretBody, useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText(cwWarning, useUnmergedTree = true).assertDoesNotExist()

        // Empty body + CW with expandContentWarning = true -> CW used as title fallback
        compose.runOnIdle { post = mediaPostEmptyBody }
        compose.onNodeWithText(pixivTitle, useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun bilingualTranslatedMediaPostRendersOriginalAndTranslation() {
        val original = "元のテキスト"
        val translated = "Translated caption"
        val post =
            sampleMediaPost(
                id = "gallery-bilingual",
                caption = original,
                mediaDescription = "Bilingual artwork",
                clickUrl = "flare://post/gallery-bilingual",
            ).copy(
                content =
                    UiTranslatableText(
                        original = original.toUiPlainText(),
                        translation = translated.toUiPlainText(),
                    ),
                translationDisplayState = TranslationDisplayState.Translated,
            )

        compose.setContent {
            FluentTheme {
                CompositionLocalProvider(
                    LocalTimelineAppearance provides
                        TimelineAppearance(
                            galleryContentDisplay = GalleryContentDisplay.Show,
                            aiConfig = TimelineAppearance.AiConfig(showOriginalWithTranslation = true),
                        ),
                    LocalNetworkImageAllowHardware provides false,
                    LocalDensity provides Density(1f),
                ) {
                    Box(Modifier.width(240.dp)) {
                        GalleryTimelineItem(item = post)
                    }
                }
            }
        }

        compose.onNodeWithText(original, useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText(translated, useUnmergedTree = true).assertIsDisplayed()
        val originalBounds = compose.onNodeWithText(original, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val translatedBounds = compose.onNodeWithText(translated, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertTrue(originalBounds.bottom <= translatedBounds.top + 0.5f, "Original text should appear above translated text")
    }

    @Test
    fun feedTileWithCoverShowsTitleOrDescriptionFallbackAndCoverlessAlwaysShowsText() {
        val coverTitle = "Video Feed Title"
        val coverDesc = "Feed Desc"
        val fallbackDesc = "Fallback Desc"
        val translatedTitle = "Translated Feed Title"
        val coverImage = sampleImage("Feed cover")
        val baseFeed =
            sampleFeed(
                id = "feed-1",
                title = coverTitle,
                description = coverDesc,
                media = coverImage,
                preferredShowGalleryContent = true,
            )

        var feed by mutableStateOf(baseFeed)
        var display by mutableStateOf(GalleryContentDisplay.Auto)
        var showOriginalWithTranslation by mutableStateOf(false)

        compose.setContent {
            FluentTheme {
                CompositionLocalProvider(
                    LocalTimelineAppearance provides
                        TimelineAppearance(
                            galleryContentDisplay = display,
                            aiConfig = TimelineAppearance.AiConfig(showOriginalWithTranslation = showOriginalWithTranslation),
                        ),
                    LocalNetworkImageAllowHardware provides false,
                    LocalDensity provides Density(1f),
                ) {
                    Box(Modifier.width(240.dp)) {
                        GalleryTimelineItem(item = feed)
                    }
                }
            }
        }

        // Cover-image Feed (preferredShowGalleryContent = true, Auto) -> title shown, description omitted
        compose.onNodeWithText(coverTitle, useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText(coverDesc, useUnmergedTree = true).assertDoesNotExist()

        // Same cover-image Feed under Hide -> neither title nor description exists
        compose.runOnIdle { display = GalleryContentDisplay.Hide }
        compose.onNodeWithText(coverTitle, useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithText(coverDesc, useUnmergedTree = true).assertDoesNotExist()

        // Cover-image Feed with blank title and non-blank description under Show -> description fallback shown
        compose.runOnIdle {
            feed = baseFeed.copy(title = "   ", description = fallbackDesc)
            display = GalleryContentDisplay.Show
        }
        compose.onNodeWithText(fallbackDesc, useUnmergedTree = true).assertIsDisplayed()

        // Coverless Feed under Hide -> both title and description remain rendered
        compose.runOnIdle {
            feed = baseFeed.copy(media = null)
            display = GalleryContentDisplay.Hide
        }
        compose.onNodeWithText(coverTitle, useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText(coverDesc, useUnmergedTree = true).assertIsDisplayed()

        // Translated Feed uses visibleTitleParts (bilingual original above translation)
        compose.runOnIdle {
            feed =
                baseFeed.copy(
                    media = coverImage,
                    translatedTitle = translatedTitle,
                    translationDisplayState = TranslationDisplayState.Translated,
                )
            display = GalleryContentDisplay.Show
            showOriginalWithTranslation = true
        }
        compose.onNodeWithText(coverTitle, useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText(translatedTitle, useUnmergedTree = true).assertIsDisplayed()
        val origTitleBounds = compose.onNodeWithText(coverTitle, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val transTitleBounds = compose.onNodeWithText(translatedTitle, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertTrue(origTitleBounds.bottom <= transTitleBounds.top + 0.5f, "Original title should appear above translated title")
        compose.onNodeWithText(coverDesc, useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun galleryTypographyMatchesNormalBodyAndTitleWithMinusTwoSecondaryAuthorAndInlineAvatar() {
        val postBodyText = "Normal Mode Body"
        val feedTitleText = "Normal Mode Feed Title"
        val authorName = "Gallery Author"
        val feedSourceName = "Gallery Source"
        val post =
            sampleMediaPost(
                id = "gallery-typo-post",
                caption = postBodyText,
                mediaDescription = "Post artwork",
                clickUrl = "flare://post/gallery-typo-post",
                preferredShowGalleryContent = true,
            ).let { base ->
                base.copy(user = base.user?.copy(nameInternal = authorName.toUiPlainText()))
            }
        val feed =
            sampleFeed(
                id = "gallery-typo-feed",
                title = feedTitleText,
                description = "Feed desc",
                media = sampleImage("Feed artwork"),
                preferredShowGalleryContent = true,
            ).copy(source = UiTimelineV2.Feed.Source(name = feedSourceName, icon = null))

        lateinit var postBodyStyle: TextStyle
        lateinit var feedTitleStyle: TextStyle
        var expectedSecondaryColor = ComposeColor.Unspecified
        var item: UiTimelineV2 by mutableStateOf(post)

        compose.setContent {
            FluentTheme {
                postBodyStyle = PlatformTheme.typography.postBody
                feedTitleStyle = PlatformTheme.typography.title
                expectedSecondaryColor = StatusComponentDefaults.secondaryColor
                CompositionLocalProvider(
                    LocalTimelineAppearance provides TimelineAppearance(galleryContentDisplay = GalleryContentDisplay.Show),
                    LocalNetworkImageAllowHardware provides false,
                    LocalDensity provides Density(1f),
                ) {
                    Box(Modifier.width(240.dp)) {
                        GalleryTimelineItem(item = item)
                    }
                }
            }
        }

        val postBodyLayouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(postBodyText, useUnmergedTree = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) {
            it(postBodyLayouts)
        }
        val renderedBodyStyle = postBodyLayouts.single().layoutInput.style
        assertEquals(postBodyStyle.fontSize, renderedBodyStyle.fontSize)

        val authorLayouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(authorName, useUnmergedTree = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) {
            it(authorLayouts)
        }
        val authorStyle = authorLayouts.single().layoutInput.style
        assertEquals(postBodyStyle.fontSize.value - 2f, authorStyle.fontSize.value, 0.01f)
        assertEquals(FontWeight.Normal, authorStyle.fontWeight ?: FontWeight.Normal)
        assertEquals(expectedSecondaryColor, authorStyle.color)

        // Null user hides the author row completely
        compose.runOnIdle { item = post.copy(user = null) }
        compose.onNodeWithText(authorName, useUnmergedTree = true).assertDoesNotExist()

        // Feed title matches normal FeedComponent title style; source name uses body - 2 secondary Regular
        compose.runOnIdle { item = feed }
        val feedTitleLayouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(feedTitleText, useUnmergedTree = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) {
            it(feedTitleLayouts)
        }
        val renderedTitleStyle = feedTitleLayouts.single().layoutInput.style
        assertEquals(feedTitleStyle.fontSize, renderedTitleStyle.fontSize)
        assertEquals(feedTitleStyle.fontWeight, renderedTitleStyle.fontWeight)

        val sourceLayouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(feedSourceName, useUnmergedTree = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) {
            it(sourceLayouts)
        }
        val sourceStyle = sourceLayouts.single().layoutInput.style
        assertEquals(postBodyStyle.fontSize.value - 2f, sourceStyle.fontSize.value, 0.01f)
        assertEquals(FontWeight.Normal, sourceStyle.fontWeight ?: FontWeight.Normal)
        assertEquals(expectedSecondaryColor, sourceStyle.color)
        assertEquals(20.dp, AvatarScaleRole.Inline.scaledSize(1f))
    }

    @Test
    fun galleryPlaceholderUsesStaggeredRatiosAdaptsToContentDisplayAndRendersInGalleryLoading() {
        var display by mutableStateOf(GalleryContentDisplay.Auto)
        var showMedia by mutableStateOf(true)

        compose.setContent {
            FluentTheme {
                CompositionLocalProvider(
                    LocalTimelineAppearance provides
                        TimelineAppearance(
                            timelineDisplayMode = TimelineDisplayMode.Gallery,
                            galleryContentDisplay = display,
                            showMedia = showMedia,
                        ),
                    LocalNetworkImageAllowHardware provides false,
                    LocalDensity provides Density(1f),
                ) {
                    Column {
                        Box(Modifier.width(200.dp).testTag("ph-0")) {
                            GalleryTimelineItem(item = null, placeholderVariant = 0)
                        }
                        Box(Modifier.width(200.dp).testTag("ph-1")) {
                            GalleryTimelineItem(item = null, placeholderVariant = 1)
                        }
                        LazyStatusVerticalStaggeredGrid(
                            modifier = Modifier.width(400.dp).height(300.dp),
                            allowGalleryMode = true,
                        ) {
                            statusLoadingPlaceholders()
                        }
                    }
                }
            }
        }

        val h0Auto = compose.onNodeWithTag("ph-0", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.height
        val h1Auto = compose.onNodeWithTag("ph-1", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.height
        assertTrue(h0Auto > h1Auto + 20f, "Variant 0 (0.78) should be taller than variant 1 (1.15)")
        assertEquals(0, compose.onAllNodesWithText("Lorem ipsum", substring = true, useUnmergedTree = true).fetchSemanticsNodes().size)

        compose.runOnIdle { display = GalleryContentDisplay.Show }
        val h0Show = compose.onNodeWithTag("ph-0", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.height
        assertTrue(h0Show > h0Auto + 10f, "Showing gallery content should add caption skeleton lines")

        compose.runOnIdle { showMedia = false }
        val h0TextOnly = compose.onNodeWithTag("ph-0", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.height
        assertTrue(h0TextOnly < h0Auto - 50f, "Hiding media should omit the media skeleton block")
    }

    private fun sampleMediaPost(
        id: String,
        caption: String,
        mediaDescription: String,
        clickUrl: String,
        preferredShowGalleryContent: Boolean = false,
    ): UiTimelineV2.Post {
        val user =
            createSampleUser().copy(
                key = MicroBlogKey(id, "example.social"),
                nameInternal = "Artist".toUiPlainText(),
                avatar = null,
            )
        return createSampleStatus(user).copy(
            itemKey = id,
            statusKey = MicroBlogKey(id, "example.social"),
            content = UiTranslatableText(caption.toUiPlainText()),
            images = persistentListOf(sampleImage(mediaDescription)),
            actions = persistentListOf(),
            clickEvent = ClickEvent.Deeplink(clickUrl),
            mediaClickPolicy = UiTimelineV2.Post.MediaClickPolicy.OpenStatusMedia,
            preferredShowGalleryContent = preferredShowGalleryContent,
        )
    }

    private fun sampleFeed(
        id: String,
        title: String?,
        description: String?,
        media: UiMedia.Image?,
        preferredShowGalleryContent: Boolean,
    ): UiTimelineV2.Feed {
        val samplePost = createSampleStatus(createSampleUser())
        return UiTimelineV2.Feed(
            title = title,
            description = description,
            url = "https://example.org/$id",
            createdAt = samplePost.createdAt,
            source = UiTimelineV2.Feed.Source(name = "Example Feed", icon = null),
            media = media,
            clickEvent = ClickEvent.Deeplink("flare://feed/$id"),
            accountType = samplePost.accountType,
            itemKey = id,
            preferredShowGalleryContent = preferredShowGalleryContent,
        )
    }

    private fun sampleImage(description: String): UiMedia.Image {
        val imageUrl = imageFile.toPath().toUri().toString()
        return UiMedia.Image(
            previewUrl = imageUrl,
            url = imageUrl,
            description = description,
            height = 180f,
            width = 320f,
            sensitive = false,
        )
    }

    private fun recordingUriHandler(opened: MutableList<String>): UriHandler =
        object : UriHandler {
            override fun openUri(uri: String) {
                opened += uri
            }
        }

    private val imageFile: File by lazy {
        Files.createTempFile("gallery-content-display-", ".png").toFile().apply {
            deleteOnExit()
            val image = BufferedImage(320, 180, BufferedImage.TYPE_INT_RGB)
            image.createGraphics().apply {
                color = Color(42, 91, 105)
                fillRect(0, 0, 320, 180)
                dispose()
            }
            ImageIO.write(image, "png", this)
        }
    }
}
