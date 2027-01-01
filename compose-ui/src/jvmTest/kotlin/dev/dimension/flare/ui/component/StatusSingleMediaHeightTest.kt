package dev.dimension.flare.ui.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import dev.dimension.flare.data.model.TimelineDisplayMode
import dev.dimension.flare.data.model.VideoAutoplay
import dev.dimension.flare.data.model.appearance.TimelineAppearance
import dev.dimension.flare.ui.component.status.LocalEffectiveTimelineDisplayMode
import dev.dimension.flare.ui.component.status.StatusMediaComponent
import dev.dimension.flare.ui.model.UiMedia
import dev.dimension.flare.ui.model.createSampleStatus
import dev.dimension.flare.ui.model.createSampleUser
import dev.dimension.flare.ui.strings.ComposeUiString
import dev.dimension.flare.ui.strings.composeString
import io.github.composefluent.FluentTheme
import io.github.composefluent.darkColors
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import org.junit.Rule
import org.junit.Test
import java.awt.image.BufferedImage
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class StatusSingleMediaHeightTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun mediaOverflowUsesTheQuoteBorderColorAndKeepsTheGalleryBorder() {
        val file = Files.createTempFile("grid-media", ".png").toFile().apply { deleteOnExit() }
        ImageIO.write(BufferedImage(20, 20, BufferedImage.TYPE_INT_RGB), "png", file)
        val uri = file.toPath().toUri().toString()
        val images = List(10) { UiMedia.Image(uri, uri, "Grid item $it", 20f, 20f, false) }.toImmutableList()
        val post = createSampleStatus(createSampleUser()).copy(images = images)
        var mediaBorderColor = Color.Unspecified
        var displayMode by mutableStateOf(TimelineDisplayMode.Plain)
        compose.setContent {
            FluentTheme(colors = darkColors()) {
                mediaBorderColor = FlareDividerDefaults.color
                CompositionLocalProvider(
                    LocalTimelineAppearance provides TimelineAppearance(limitMediaGridToNine = true),
                    LocalEffectiveTimelineDisplayMode provides displayMode,
                    LocalNetworkImageAllowHardware provides false,
                    LocalDensity provides Density(1f),
                ) {
                    Box(Modifier.width(248.dp)) {
                        StatusMediaComponent(
                            post = post,
                            data = images,
                            onMediaClick = {},
                            sensitive = false,
                            shape = RoundedCornerShape(16.dp),
                        )
                    }
                }
            }
        }
        compose.onNodeWithText("+1", useUnmergedTree = true).assertIsDisplayed()
        val tile = compose.onNodeWithContentDescription("Grid item 8", useUnmergedTree = true)
        compose.waitUntil(timeoutMillis = 5_000) {
            val pixels = tile.captureToImage().toPixelMap()
            pixels[pixels.width / 2, pixels.height / 4].toArgb() == Color.Black.toArgb()
        }
        val pixels = tile.captureToImage().toPixelMap()
        assertEquals(mediaBorderColor.compositeOver(Color.Black).toArgb(), pixels[pixels.width / 2, 0].toArgb(), "Overflow tile border")
        assertEquals(Color.Black.toArgb(), pixels[pixels.width / 2, 1].toArgb(), "First pixel inside the overflow tile border")
        compose.runOnIdle { displayMode = TimelineDisplayMode.Gallery }
        val galleryPixels = tile.captureToImage().toPixelMap()
        assertEquals(Color(0xFFB3B3B3).toArgb(), galleryPixels[galleryPixels.width / 2, 0].toArgb(), "Gallery fallback border")
    }

    @Test
    fun narrowSensitiveVideoCanBeRevealedHiddenAndRevealedAgain() {
        var mediaWidth by mutableStateOf(80f)
        var mediaOpens = 0
        var showLabel = ""
        var hideLabel = ""
        val samplePost = createSampleStatus(createSampleUser())
        compose.setContent {
            val window =
                object : WindowInfo by LocalWindowInfo.current {
                    override val containerSize = IntSize(412, 400)
                }
            val media = UiMedia.Video("", "", null, height = 1_000f, width = mediaWidth)
            val post = samplePost.copy(images = persistentListOf(media), sensitive = true)
            FluentTheme {
                showLabel = composeString(ComposeUiString.show_sensitive_media)
                hideLabel = composeString(ComposeUiString.hide_sensitive_media)
                CompositionLocalProvider(
                    LocalTimelineAppearance provides
                        TimelineAppearance(
                            limitSingleMediaHeight = true,
                            showSensitiveContent = false,
                            videoAutoplay = VideoAutoplay.NEVER,
                        ),
                    LocalWindowInfo provides window,
                    LocalDensity provides Density(1f),
                ) {
                    Box(Modifier.requiredSize(412.dp, 400.dp)) {
                        Row {
                            Spacer(Modifier.width(52.dp))
                            key(mediaWidth) {
                                StatusMediaComponent(
                                    post = post,
                                    data = post.images,
                                    onMediaClick = { mediaOpens++ },
                                    sensitive = true,
                                    shape = RoundedCornerShape(16.dp),
                                    modifier = Modifier.testTag("media"),
                                )
                            }
                        }
                    }
                }
            }
        }
        for ((width, expectedWidth) in listOf(80f to 16.dp, 200f to 40.dp, 900f to 180.dp)) {
            compose.runOnIdle { mediaWidth = width }
            val bounds =
                compose
                    .onNodeWithTag("media")
                    .assertWidthIsEqualTo(expectedWidth)
                    .assertHeightIsEqualTo(200.dp)
                    .fetchSemanticsNode()
                    .boundsInRoot
            compose.onNodeWithContentDescription(showLabel).assertIsDisplayed().performTouchInput { click() }
            val hide = compose.onNodeWithContentDescription(hideLabel, useUnmergedTree = true).assertIsDisplayed()
            val hideBounds = hide.fetchSemanticsNode().boundsInRoot
            assertTrue(hideBounds.width > 0 && hideBounds.height > 0)
            assertTrue(
                hideBounds.left >= bounds.left && hideBounds.top >= bounds.top &&
                    hideBounds.right <= bounds.right && hideBounds.bottom <= bounds.bottom,
            )
            hide.performTouchInput { click() }
            compose.onNodeWithContentDescription(showLabel).assertIsDisplayed().performTouchInput { click() }
            compose.onNodeWithContentDescription(hideLabel, useUnmergedTree = true).assertIsDisplayed()
            compose.runOnIdle { assertEquals(0, mediaOpens) }
        }
    }

    @Test
    fun narrowCappedVideoKeepsAltTextVisibleAndClickable() {
        var mediaWidth by mutableStateOf(200f)
        var opens = 0
        var altDescription = ""
        val description = "A tall video with an accessible description"
        val samplePost = createSampleStatus(createSampleUser())
        compose.setContent {
            val window =
                object : WindowInfo by LocalWindowInfo.current {
                    override val containerSize = IntSize(412, 400)
                }
            val media = UiMedia.Video("", "", description, height = 1_000f, width = mediaWidth)
            val post = samplePost.copy(images = persistentListOf(media))
            FluentTheme {
                altDescription = composeString(ComposeUiString.media_view_alt_text)
                CompositionLocalProvider(
                    LocalTimelineAppearance provides TimelineAppearance(limitSingleMediaHeight = true, videoAutoplay = VideoAutoplay.NEVER),
                    LocalWindowInfo provides window,
                    LocalDensity provides Density(1f),
                ) {
                    Box(Modifier.requiredSize(412.dp, 400.dp)) {
                        Row {
                            Spacer(Modifier.width(52.dp))
                            key(mediaWidth) {
                                StatusMediaComponent(
                                    post = post,
                                    data = post.images,
                                    onMediaClick = { opens++ },
                                    sensitive = false,
                                    shape = RoundedCornerShape(16.dp),
                                    modifier = Modifier.testTag("media"),
                                )
                            }
                        }
                    }
                }
            }
        }
        for ((width, expectedWidth) in listOf(200f to 40.dp, 80f to 16.dp, 900f to 180.dp)) {
            compose.runOnIdle { mediaWidth = width }
            compose.onNodeWithText(description).assertDoesNotExist()
            val mediaBounds =
                compose
                    .onNodeWithTag("media")
                    .assertWidthIsEqualTo(expectedWidth)
                    .assertHeightIsEqualTo(200.dp)
                    .fetchSemanticsNode()
                    .boundsInRoot
            val alt =
                compose
                    .onNodeWithContentDescription(altDescription, useUnmergedTree = true)
                    .assertIsDisplayed()
                    .assertHasClickAction()
            val altBounds = alt.fetchSemanticsNode().boundsInRoot
            assertTrue(altBounds.width > 0 && altBounds.height > 0)
            assertTrue(
                altBounds.left >= mediaBounds.left && altBounds.top >= mediaBounds.top &&
                    altBounds.right <= mediaBounds.right && altBounds.bottom <= mediaBounds.bottom,
            )
            val textLayouts = mutableListOf<TextLayoutResult>()
            alt.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(textLayouts) }
            assertTrue(textLayouts.isNotEmpty() && textLayouts.none { it.hasVisualOverflow })
            if (expectedWidth == 180.dp) {
                assertEquals(24f, mediaBounds.right - altBounds.right, 0.5f)
                assertEquals(18f, mediaBounds.bottom - altBounds.bottom, 0.5f)
            }
            alt.performTouchInput { click() }
            compose.onNodeWithText(description).assertIsDisplayed()
            compose.runOnIdle { assertEquals(0, opens, "ALT opens the description, not the media viewer") }
        }
    }

    @Test
    fun narrowCappedVideoKeepsThePlayIndicatorAndMediaClick() {
        var mediaWidth by mutableStateOf(200f)
        var opens = 0
        var playDescription = ""
        val samplePost = createSampleStatus(createSampleUser())
        compose.setContent {
            val window =
                object : WindowInfo by LocalWindowInfo.current {
                    override val containerSize = IntSize(412, 400)
                }
            val media = UiMedia.Video("", "", null, height = 1_000f, width = mediaWidth)
            val post = samplePost.copy(images = persistentListOf(media))
            FluentTheme {
                playDescription = composeString(ComposeUiString.media_play_video)
                CompositionLocalProvider(
                    LocalTimelineAppearance provides TimelineAppearance(limitSingleMediaHeight = true, videoAutoplay = VideoAutoplay.NEVER),
                    LocalWindowInfo provides window,
                    LocalDensity provides Density(1f),
                ) {
                    Box(Modifier.requiredSize(412.dp, 400.dp)) {
                        Row {
                            Spacer(Modifier.width(52.dp))
                            StatusMediaComponent(
                                post = post,
                                data = post.images,
                                onMediaClick = { opens++ },
                                sensitive = false,
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier.testTag("media"),
                            )
                        }
                    }
                }
            }
        }
        for ((width, expectedWidth) in listOf(200f to 40.dp, 80f to 16.dp, 900f to 180.dp)) {
            compose.runOnIdle { mediaWidth = width }
            val mediaBounds =
                compose
                    .onNodeWithTag("media")
                    .assertWidthIsEqualTo(expectedWidth)
                    .assertHeightIsEqualTo(200.dp)
                    .fetchSemanticsNode()
                    .boundsInRoot
            val play =
                compose
                    .onNodeWithContentDescription(playDescription, useUnmergedTree = true)
                    .assertIsDisplayed()
                    .assertWidthIsEqualTo(16.dp)
                    .assertHeightIsEqualTo(16.dp)
            val playBounds = play.fetchSemanticsNode().boundsInRoot
            assertTrue(
                playBounds.left >= mediaBounds.left && playBounds.top >= mediaBounds.top &&
                    playBounds.right <= mediaBounds.right && playBounds.bottom <= mediaBounds.bottom,
            )
            play.performTouchInput { click() }
        }
        compose.runOnIdle { assertEquals(3, opens) }
    }

    @Test
    fun limitCanBeEnabledAndRestoresTheOriginalWidthWhenDisabled() {
        val file = Files.createTempFile("single-media", ".png").toFile().apply { deleteOnExit() }
        ImageIO.write(BufferedImage(360, 640, BufferedImage.TYPE_INT_RGB), "png", file)
        val uri = file.toPath().toUri().toString()
        val media = UiMedia.Image(uri, uri, null, height = 640f, width = 360f, sensitive = false)
        var appearance by mutableStateOf(TimelineAppearance.Default.copy(limitSingleMediaHeight = false))
        var post by mutableStateOf(createSampleStatus(createSampleUser()).copy(images = persistentListOf(media)))
        compose.setContent {
            val window =
                object : WindowInfo by LocalWindowInfo.current {
                    override val containerSize = IntSize(412, 800)
                }
            FluentTheme {
                CompositionLocalProvider(
                    LocalTimelineAppearance provides appearance,
                    LocalWindowInfo provides window,
                    LocalDensity provides Density(1f),
                ) {
                    Box(Modifier.requiredSize(412.dp, 900.dp)) {
                        Row {
                            Spacer(Modifier.width(52.dp))
                            StatusMediaComponent(
                                post = post,
                                data = persistentListOf(media),
                                onMediaClick = {},
                                sensitive = false,
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier.testTag("media"),
                            )
                        }
                    }
                }
            }
        }
        compose.onNodeWithTag("media").assertWidthIsEqualTo(360.dp).assertHeightIsEqualTo(640.dp)
        compose.runOnIdle { appearance = appearance.copy(limitSingleMediaHeight = true) }
        compose.onNodeWithTag("media").assertWidthIsEqualTo(225.dp).assertHeightIsEqualTo(400.dp)
        compose.runOnIdle { appearance = appearance.copy(expandMediaSize = false) }
        compose.waitUntil(timeoutMillis = 5_000) {
            compose
                .onNodeWithTag("media")
                .fetchSemanticsNode()
                .boundsInRoot.height > 0
        }
        compose.onNodeWithTag("media").assertWidthIsEqualTo(360.dp).assertHeightIsEqualTo(202.dp)
        compose.runOnIdle { appearance = appearance.copy(expandMediaSize = true) }
        compose.onNodeWithTag("media").assertWidthIsEqualTo(225.dp).assertHeightIsEqualTo(400.dp)
        compose.runOnIdle { appearance = appearance.copy(limitSingleMediaHeight = false) }
        compose.onNodeWithTag("media").assertWidthIsEqualTo(360.dp).assertHeightIsEqualTo(640.dp)
        compose.runOnIdle {
            appearance = appearance.copy(limitSingleMediaHeight = true)
            post = post.copy(images = persistentListOf(media, media))
        }
        compose.onNodeWithTag("media").assertWidthIsEqualTo(360.dp).assertHeightIsEqualTo(640.dp)
    }
}
