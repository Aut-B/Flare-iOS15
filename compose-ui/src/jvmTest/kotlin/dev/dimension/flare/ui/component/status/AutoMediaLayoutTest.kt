package dev.dimension.flare.ui.component.status

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.dimension.flare.data.model.PostMediaLayout
import dev.dimension.flare.data.model.TimelineMediaLayout
import dev.dimension.flare.data.model.VideoAutoplay
import dev.dimension.flare.data.model.appearance.TimelineAppearance
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.component.LocalNetworkImageAllowHardware
import dev.dimension.flare.ui.component.LocalTimelineAppearance
import dev.dimension.flare.ui.humanizer.PlatformFormatter
import dev.dimension.flare.ui.model.UiHandle
import dev.dimension.flare.ui.model.UiMedia
import dev.dimension.flare.ui.model.UiState
import dev.dimension.flare.ui.model.UiTimelineV2
import dev.dimension.flare.ui.model.UiTranslatableText
import dev.dimension.flare.ui.model.createSampleStatus
import dev.dimension.flare.ui.model.createSampleUser
import dev.dimension.flare.ui.model.toUiImage
import dev.dimension.flare.ui.presenter.status.StatusSharePresenter
import dev.dimension.flare.ui.render.toUiPlainText
import io.github.composefluent.FluentTheme
import kotlinx.collections.immutable.persistentListOf
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.File
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class AutoMediaLayoutTest {
    @get:Rule
    val compose = createComposeRule()

    @Before
    fun setUp() {
        startKoin {
            modules(
                module {
                    single<PlatformFormatter> {
                        object : PlatformFormatter {
                            override fun formatNumber(number: Long) = number.toString()

                            override fun formatRelativeInstant(instant: Instant) = "5m"

                            override fun formatFullInstant(instant: Instant) = "5m"

                            override fun formatAbsoluteInstant(instant: Instant) = "5m"
                        }
                    }
                },
            )
        }
    }

    @After
    fun tearDown() {
        stopKoin()
    }

    @Test
    fun autoLayoutUsesCarouselAndClearsSideAvatarWhenPostPrefersCarousel() {
        val post =
            samplePost(
                id = "auto-carousel",
                preferredMediaLayout = PostMediaLayout.Carousel,
                firstDescription = "Carousel image 1",
                secondDescription = "Carousel image 2",
            )
        compose.setContent {
            FluentTheme {
                CompositionLocalProvider(
                    LocalTimelineAppearance provides
                        TimelineAppearance(
                            fullWidthPost = false,
                            mediaLayout = TimelineMediaLayout.Auto,
                            showPlatformLogo = false,
                            videoAutoplay = VideoAutoplay.NEVER,
                        ),
                    LocalNetworkImageAllowHardware provides false,
                    LocalDensity provides Density(1f, fontScale = 0.75f),
                ) {
                    Box(Modifier.width(360.dp).testTag("post-container")) {
                        CommonStatusComponent(
                            item = post,
                            isClickable = false,
                            allowMediaCarousel = true,
                        )
                    }
                }
            }
        }

        val container = compose.onNodeWithTag("post-container").fetchSemanticsNode().boundsInRoot
        val avatarLabel = "Open profile for ${checkNotNull(post.user).handle.display}"
        val avatar = compose.onNodeWithContentDescription(avatarLabel, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val firstMedia = compose.onNodeWithContentDescription("Carousel image 1", useUnmergedTree = true).fetchSemanticsNode()
        val firstBounds = firstMedia.boundsInRoot
        val carouselBounds = findHorizontalScrollAncestor(firstMedia)?.boundsInRoot

        assertNotNull(carouselBounds, "Expected Carousel post under Auto to render inside a horizontal scroll container")
        assertEquals(container.left, carouselBounds.left, 0.5f, "Carousel should span to leading container edge")
        assertEquals(container.right, carouselBounds.right, 0.5f, "Carousel should span to trailing container edge")
        assertTrue(
            firstBounds.top >= avatar.bottom,
            "Carousel media starts at ${firstBounds.top}, expected at or below avatar bottom at ${avatar.bottom}",
        )
        val contentWidth = container.right - firstBounds.left
        assertEquals(
            contentWidth * 0.8f,
            firstBounds.width,
            2f,
            "First landscape carousel image should use 0.8x content width instead of grid width",
        )
    }

    @Test
    fun autoLayoutUsesGridWhenPostPrefersGridAndExplicitOverridesWin() {
        var mediaLayout by mutableStateOf(TimelineMediaLayout.Auto)
        var preferredLayout by mutableStateOf(PostMediaLayout.Grid)

        compose.setContent {
            FluentTheme {
                CompositionLocalProvider(
                    LocalTimelineAppearance provides
                        TimelineAppearance(
                            fullWidthPost = false,
                            mediaLayout = mediaLayout,
                            showPlatformLogo = false,
                            videoAutoplay = VideoAutoplay.NEVER,
                        ),
                    LocalNetworkImageAllowHardware provides false,
                    LocalDensity provides Density(1f, fontScale = 0.75f),
                ) {
                    Box(Modifier.width(360.dp).testTag("override-container")) {
                        CommonStatusComponent(
                            item =
                                samplePost(
                                    id = "override-post",
                                    preferredMediaLayout = preferredLayout,
                                    firstDescription = "Override image 1",
                                    secondDescription = "Override image 2",
                                ),
                            isClickable = false,
                            allowMediaCarousel = true,
                        )
                    }
                }
            }
        }

        val container = compose.onNodeWithTag("override-container").fetchSemanticsNode().boundsInRoot

        // 1. Auto + Grid -> Grid
        assertRendersAsGrid("Override image 1", "Override image 2", container.right, "Auto + Grid")

        // 2. Grid + Carousel -> Grid
        compose.runOnIdle {
            mediaLayout = TimelineMediaLayout.Grid
            preferredLayout = PostMediaLayout.Carousel
        }
        assertRendersAsGrid("Override image 1", "Override image 2", container.right, "Grid + Carousel")

        // 3. Carousel + Grid -> Carousel
        compose.runOnIdle {
            mediaLayout = TimelineMediaLayout.Carousel
            preferredLayout = PostMediaLayout.Grid
        }
        assertRendersAsCarousel(
            firstDescription = "Override image 1",
            expectedEdgeLeft = container.left,
            expectedEdgeRight = container.right,
            trailingPadding = 0f,
            context = "Carousel + Grid",
        )
    }

    @Test
    fun mixedOuterGridAndQuotedCarouselResolveIndependently() {
        val outerPost =
            samplePost(
                id = "outer-grid",
                preferredMediaLayout = PostMediaLayout.Grid,
                firstDescription = "Outer image 1",
                secondDescription = "Outer image 2",
            )
        val quotedPost =
            samplePost(
                id = "quoted-carousel",
                preferredMediaLayout = PostMediaLayout.Carousel,
                body = "Quoted carousel post",
                replyToHandle = null,
                firstDescription = "Quoted image 1",
                secondDescription = "Quoted image 2",
            )

        compose.setContent {
            FluentTheme {
                CompositionLocalProvider(
                    LocalTimelineAppearance provides
                        TimelineAppearance(
                            fullWidthPost = false,
                            mediaLayout = TimelineMediaLayout.Auto,
                            showPlatformLogo = false,
                            videoAutoplay = VideoAutoplay.NEVER,
                        ),
                    LocalNetworkImageAllowHardware provides false,
                    LocalDensity provides Density(1f, fontScale = 0.75f),
                ) {
                    Box(Modifier.width(360.dp).testTag("mixed-container")) {
                        CommonStatusComponent(
                            item = outerPost,
                            quotes = persistentListOf(quotedPost),
                            isClickable = false,
                            allowMediaCarousel = true,
                        )
                    }
                }
            }
        }

        val container = compose.onNodeWithTag("mixed-container").fetchSemanticsNode().boundsInRoot
        val avatarLabel = "Open profile for ${checkNotNull(outerPost.user).handle.display}"
        val avatar = compose.onNodeWithContentDescription(avatarLabel, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val outerFirst = compose.onNodeWithContentDescription("Outer image 1", useUnmergedTree = true).fetchSemanticsNode()
        val outerBounds = outerFirst.boundsInRoot
        assertNull(
            findHorizontalScrollAncestor(outerFirst),
            "Outer Grid-preferred post under Auto should not render a carousel",
        )
        assertTrue(
            outerBounds.top < avatar.bottom,
            "Outer Grid post should not apply side-avatar carousel offset (top=${outerBounds.top}, avatarBottom=${avatar.bottom})",
        )
        assertRendersAsGrid("Outer image 1", "Outer image 2", container.right, "Outer Grid under Auto")

        val quoteText = compose.onNodeWithText("Quoted carousel post", useUnmergedTree = true).fetchSemanticsNode()
        val quoteFrame =
            generateSequence(quoteText.layoutInfo.coordinates.parentLayoutCoordinates) { it.parentLayoutCoordinates }
                .map { it.boundsInRoot() }
                .first { it.width >= (container.right - outerBounds.left) - 1f }
        assertRendersAsCarousel(
            firstDescription = "Quoted image 1",
            expectedEdgeLeft = quoteFrame.left,
            expectedEdgeRight = quoteFrame.right,
            trailingPadding = StatusComponentDefaults.quotePadding.value,
            context = "Quoted Carousel under Auto",
        )
    }

    @Test
    fun statusShareContentForcesGridEvenUnderAutoAndCarouselPreference() {
        var mediaLayout by mutableStateOf(TimelineMediaLayout.Auto)
        val carouselPost =
            samplePost(
                id = "share-carousel",
                preferredMediaLayout = PostMediaLayout.Carousel,
                firstDescription = "Share image 1",
                secondDescription = "Share image 2",
            )

        compose.setContent {
            FluentTheme {
                CompositionLocalProvider(
                    LocalTimelineAppearance provides
                        TimelineAppearance(
                            fullWidthPost = false,
                            mediaLayout = mediaLayout,
                            showPlatformLogo = false,
                            videoAutoplay = VideoAutoplay.NEVER,
                        ),
                    LocalNetworkImageAllowHardware provides false,
                    LocalDensity provides Density(1f, fontScale = 0.75f),
                ) {
                    Box(Modifier.width(360.dp).testTag("share-container")) {
                        StatusShareContent(
                            status = carouselPost,
                            statusKey = carouselPost.statusKey,
                            replies = emptyList(),
                        )
                    }
                }
            }
        }

        val container = compose.onNodeWithTag("share-container").fetchSemanticsNode().boundsInRoot
        val expectedGridRight = container.right - StatusComponentDefaults.horizontalPadding.value

        compose.runOnIdle { mediaLayout = TimelineMediaLayout.Auto }
        assertRendersAsGrid("Share image 1", "Share image 2", expectedGridRight, "StatusShareContent under Auto")

        compose.runOnIdle { mediaLayout = TimelineMediaLayout.Carousel }
        assertRendersAsGrid("Share image 1", "Share image 2", expectedGridRight, "StatusShareContent under Carousel")
    }

    @Test
    fun statusShareReplyListForcesGridEvenUnderAutoAndCarouselPreference() {
        var mediaLayout by mutableStateOf(TimelineMediaLayout.Auto)
        val carouselReply =
            samplePost(
                id = "share-reply-carousel",
                preferredMediaLayout = PostMediaLayout.Carousel,
                firstDescription = "Reply image 1",
                secondDescription = "Reply image 2",
            )
        val state =
            object : StatusSharePresenter.State {
                override val status = UiState.Success<UiTimelineV2>(carouselReply)
                override val replies = persistentListOf<UiTimelineV2>(carouselReply)
                override val selectedReplies = persistentListOf<UiTimelineV2>()
                override val expandableReplies = persistentListOf<MicroBlogKey>()
                override val selecting = true
                override val selectedCount = 0
                override val loading = false
                override val error: Throwable? = null
                override val hasMore = false

                override fun isSelected(key: MicroBlogKey) = false

                override fun toggleReply(key: MicroBlogKey) {}

                override fun selectReplies() {}

                override fun clearSelection() {}

                override fun cancelSelection() {}

                override fun confirmSelection() {}

                override fun loadMore() {}

                override fun loadReplyChildren(key: MicroBlogKey) {}
            }

        compose.setContent {
            FluentTheme {
                CompositionLocalProvider(
                    LocalTimelineAppearance provides
                        TimelineAppearance(
                            fullWidthPost = false,
                            mediaLayout = mediaLayout,
                            showPlatformLogo = false,
                            videoAutoplay = VideoAutoplay.NEVER,
                        ),
                    LocalNetworkImageAllowHardware provides false,
                    LocalDensity provides Density(1f, fontScale = 0.75f),
                ) {
                    Box(Modifier.width(360.dp).testTag("share-reply-container")) {
                        StatusShareReplyList(state)
                    }
                }
            }
        }

        val container = compose.onNodeWithTag("share-reply-container").fetchSemanticsNode().boundsInRoot
        val expectedGridRight = container.right - StatusComponentDefaults.horizontalPadding.value

        assertRendersAsGrid("Reply image 1", "Reply image 2", expectedGridRight, "StatusShareReplyList under Auto")

        compose.runOnIdle { mediaLayout = TimelineMediaLayout.Carousel }
        assertRendersAsGrid("Reply image 1", "Reply image 2", expectedGridRight, "StatusShareReplyList under Carousel")
    }

    private fun assertRendersAsGrid(
        firstDescription: String,
        secondDescription: String,
        expectedRight: Float,
        context: String,
    ) {
        val first = compose.onNodeWithContentDescription(firstDescription, useUnmergedTree = true).fetchSemanticsNode()
        val second = compose.onNodeWithContentDescription(secondDescription, useUnmergedTree = true).fetchSemanticsNode()
        assertNull(findHorizontalScrollAncestor(first), "$context: expected Grid (no horizontal scroll container)")
        val totalWidth = expectedRight - first.boundsInRoot.left
        val expectedFirstWidth = (totalWidth - 4f) / 2f
        assertEquals(expectedFirstWidth, first.boundsInRoot.width, 2f, "$context: first image should use half-width grid cell")
        assertTrue(
            abs(second.boundsInRoot.right - expectedRight) <= 2f,
            "$context: second image right (${second.boundsInRoot.right}) should match content right ($expectedRight)",
        )
    }

    private fun assertRendersAsCarousel(
        firstDescription: String,
        expectedEdgeLeft: Float,
        expectedEdgeRight: Float,
        trailingPadding: Float,
        context: String,
    ) {
        val first = compose.onNodeWithContentDescription(firstDescription, useUnmergedTree = true).fetchSemanticsNode()
        val carouselBounds = findHorizontalScrollAncestor(first)?.boundsInRoot
        assertNotNull(carouselBounds, "$context: expected Carousel horizontal scroll container")
        assertEquals(expectedEdgeLeft, carouselBounds.left, 1f, "$context: carousel left should match edge")
        assertEquals(expectedEdgeRight, carouselBounds.right, 1f, "$context: carousel right should match edge")
        val contentWidth = expectedEdgeRight - first.boundsInRoot.left - trailingPadding
        assertTrue(
            first.boundsInRoot.width > contentWidth * 0.7f,
            "$context: expected carousel item width (${first.boundsInRoot.width}) > 0.7 * contentWidth ($contentWidth)",
        )
    }

    private fun findHorizontalScrollAncestor(node: SemanticsNode): SemanticsNode? =
        generateSequence(node.parent) { it.parent }
            .firstOrNull { it.config.contains(SemanticsProperties.HorizontalScrollAxisRange) }

    private fun samplePost(
        id: String,
        preferredMediaLayout: PostMediaLayout,
        body: String = "",
        replyToHandle: String? = "@context",
        firstDescription: String,
        secondDescription: String,
    ): UiTimelineV2.Post {
        val avatar =
            avatarFile
                .toPath()
                .toUri()
                .toString()
                .toUiImage()
        val imageUrl = landscapeFile.toPath().toUri().toString()
        val firstImage = UiMedia.Image(imageUrl, imageUrl, firstDescription, height = 180f, width = 320f, sensitive = false)
        val secondImage = UiMedia.Image(imageUrl, imageUrl, secondDescription, height = 180f, width = 320f, sensitive = false)
        val user =
            createSampleUser().copy(
                key = MicroBlogKey(id, "example.social"),
                handle = UiHandle(raw = id, host = "example.social"),
                nameInternal = "Reader".toUiPlainText(),
                avatar = avatar,
            )
        return createSampleStatus(user).copy(
            statusKey = MicroBlogKey(id, "example.social"),
            content = UiTranslatableText(body.toUiPlainText()),
            replyToHandle = replyToHandle,
            actions = persistentListOf(),
            images = persistentListOf(firstImage, secondImage),
            preferredMediaLayout = preferredMediaLayout,
        )
    }

    private val avatarFile: File by lazy { createSolidPng("auto-media-avatar-", 48, 48, Color(91, 128, 165)) }
    private val landscapeFile: File by lazy { createSolidPng("auto-media-landscape-", 320, 180, Color(42, 91, 105)) }

    private fun createSolidPng(
        prefix: String,
        width: Int,
        height: Int,
        color: Color,
    ): File =
        Files.createTempFile(prefix, ".png").toFile().apply {
            deleteOnExit()
            val image = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
            image.createGraphics().apply {
                this.color = color
                fillRect(0, 0, width, height)
                dispose()
            }
            ImageIO.write(image, "png", this)
        }
}
