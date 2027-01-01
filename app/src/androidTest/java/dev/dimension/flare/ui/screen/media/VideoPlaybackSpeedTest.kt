package dev.dimension.flare.ui.screen.media

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.os.SystemClock
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ComposeUiFlags
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.platform.app.InstrumentationRegistry
import dev.dimension.flare.R
import dev.dimension.flare.data.datastore.model.VideoPlaybackSpeed
import dev.dimension.flare.data.model.ProxyRef
import dev.dimension.flare.data.model.appearance.GlobalAppearance
import dev.dimension.flare.data.model.appearance.TimelineAppearance
import dev.dimension.flare.data.repository.SettingsRepository
import dev.dimension.flare.di.koinGet
import dev.dimension.flare.ui.component.LocalGlobalAppearance
import dev.dimension.flare.ui.component.LocalTimelineAppearance
import dev.dimension.flare.ui.component.SurfaceBindingManager
import dev.dimension.flare.ui.component.VideoPlayer
import dev.dimension.flare.ui.model.UiMedia
import dev.dimension.flare.ui.model.UiState
import dev.dimension.flare.ui.theme.FlareTheme
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import kotlin.math.abs

@OptIn(ExperimentalComposeUiApi::class)
class VideoPlaybackSpeedTest {
    init {
        ComposeUiFlags.isMediaQueryIntegrationEnabled = true
    }

    @get:Rule val compose = createComposeRule()

    @Test
    fun viewerRemembersSpeedAndLongPressRestoresThePausedSelection() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val repository = koinGet<SettingsRepository>()
        val manager = koinGet<SurfaceBindingManager>()
        val previousSpeed = runBlocking { repository.appSettings.first().videoPlaybackSpeed }
        val file = File(context.cacheDir, "video-playback-speed.mp4")
        instrumentation.context.assets
            .open(file.name)
            .use { source -> file.outputStream().use { source.copyTo(it) } }
        val preview = File(context.cacheDir, "video-playback-speed.png")
        MediaMetadataRetriever().use { retriever ->
            retriever.setDataSource(file.absolutePath)
            retriever.frameAtTime!!.let { frame ->
                preview.outputStream().use { frame.compress(Bitmap.CompressFormat.PNG, 100, it) }
                frame.recycle()
            }
        }
        var media by mutableStateOf(
            UiMedia.Video(
                file.toURI().toString(),
                preview.toURI().toString(),
                "Fixture video",
                180f,
                320f,
                proxy = ProxyRef.Unbound,
            ),
        )
        var visible by mutableStateOf(true)
        var mounted by mutableStateOf(true)

        fun awaitSpeed(rate: Float) {
            compose.waitUntil(10_000) {
                var matches = false
                instrumentation.runOnMainSync { matches = manager.playerFor(media)?.playbackParameters?.speed == rate }
                matches
            }
        }

        fun awaitAudio(enabled: Boolean) {
            compose.waitUntil(10_000) {
                var selected = false
                instrumentation.runOnMainSync {
                    selected =
                        manager.player.currentTracks.groups
                            .any { it.type == C.TRACK_TYPE_AUDIO && it.isSelected }
                }
                selected == enabled
            }
        }

        fun awaitControl(description: String) {
            compose.waitUntil(10_000) {
                compose.onAllNodesWithContentDescription(description).fetchSemanticsNodes().isNotEmpty()
            }
        }

        fun screenshot(name: String) {
            val bitmap = instrumentation.uiAutomation.takeScreenshot()
            File(context.externalCacheDir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
        }
        try {
            runBlocking { repository.updateAppSettings { copy(videoPlaybackSpeed = 1f) } }
            compose.setContent {
                if (!mounted) return@setContent
                CompositionLocalProvider(
                    LocalGlobalAppearance provides GlobalAppearance(),
                    LocalTimelineAppearance provides TimelineAppearance(),
                ) {
                    FlareTheme(darkTheme = true, dynamicColor = false) {
                        if (visible) {
                            MediaViewerScreen(
                                medias = UiState.Success(persistentListOf<UiMedia>(media)),
                                initialIndex = 0,
                                preview = null,
                                previewProxy = ProxyRef.Unbound,
                                onDismiss = { visible = false },
                                toAltText = {},
                                uriHandler =
                                    object : UriHandler {
                                        override fun openUri(uri: String) = Unit
                                    },
                                fileName = { "fixture.mp4" },
                                fileNames = { emptyMap() },
                            )
                        } else {
                            Box {
                                VideoPlayer(media, "Timeline video", modifier = Modifier.fillMaxSize())
                                TextButton(onClick = { visible = true }) { Text("Open video") }
                            }
                        }
                    }
                }
            }
            awaitSpeed(1f)
            instrumentation.runOnMainSync { manager.player.pause() }
            awaitControl(context.getString(R.string.media_playback_speed))
            awaitAudio(true)
            compose.onNodeWithText(" / ", substring = true).assertIsDisplayed()
            val speedButton = compose.onNodeWithContentDescription(context.getString(R.string.media_playback_speed))
            for ((rate, label) in listOf(4f to "4×", 8f to "8×", 16f to "16×")) {
                speedButton.performClick()
                compose.onNodeWithText(label).performScrollTo().performClick()
                awaitSpeed(rate)
                awaitAudio(rate != 16f)
            }
            instrumentation.runOnMainSync { manager.player.play() }
            SystemClock.sleep(500)
            instrumentation.runOnMainSync {
                assertEquals(16f, manager.player.playbackParameters.speed)
                assertEquals(null, manager.player.playerError)
                manager.player.pause()
            }
            awaitControl(context.getString(R.string.media_play))
            compose.onNodeWithText("16×").assertIsDisplayed()
            screenshot("android-video-speed-control")
            speedButton.performClick()
            compose.onNodeWithText("0.75×").assertIsDisplayed()
            screenshot("android-video-speed-menu")
            compose
                .onAllNodesWithText("16×")
                .onLast()
                .performScrollTo()
                .performClick()

            compose.onNodeWithContentDescription(context.getString(R.string.navigate_back)).performClick()
            awaitSpeed(1f)
            awaitAudio(true)
            assertEquals(16f, runBlocking { repository.appSettings.first().videoPlaybackSpeed })
            compose.onNodeWithText("Open video").performClick()
            awaitSpeed(16f)
            instrumentation.runOnMainSync { manager.player.pause() }
            awaitControl(context.getString(R.string.media_play))
            compose.runOnIdle { assertEquals(false, manager.player.playWhenReady) }
            val playerControlBounds =
                compose
                    .onNodeWithTag(PLAYER_CONTROL_TEST_TAG)
                    .getUnclippedBoundsInRoot()
            val isTwoRow = (playerControlBounds.right - playerControlBounds.left) < PLAYER_CONTROL_MIN_SINGLE_ROW_WIDTH
            val sliderBoundsBeforeFast =
                compose
                    .onNodeWithContentDescription(context.getString(R.string.media_playback_position))
                    .getUnclippedBoundsInRoot()
            val speedButtonBoundsBeforeFast =
                compose
                    .onNodeWithContentDescription(context.getString(R.string.media_playback_speed))
                    .getUnclippedBoundsInRoot()
            compose.onAllNodesWithContentDescription("Fixture video").onFirst().performTouchInput { down(center) }
            awaitSpeed(2f)
            awaitAudio(true)
            val sliderBounds =
                compose
                    .onNodeWithContentDescription(context.getString(R.string.media_playback_position))
                    .getUnclippedBoundsInRoot()
            val fastBadgeBounds =
                compose
                    .onNodeWithText("2×")
                    .assertIsDisplayed()
                    .getUnclippedBoundsInRoot()
            compose.onNodeWithText("16×").assertDoesNotExist()
            if (isTwoRow) {
                assertTrue(
                    "Expected 2x indicator ($fastBadgeBounds) to sit below slider ($sliderBounds)",
                    fastBadgeBounds.top >= sliderBounds.bottom - 2.dp,
                )
                assertTrue(
                    "Expected full-width slider ($sliderBounds) in portrait two-row layout",
                    (sliderBounds.right - sliderBounds.left) >= 200.dp,
                )
                val speedCenterY = (speedButtonBoundsBeforeFast.top.value + speedButtonBoundsBeforeFast.bottom.value) / 2f
                val badgeCenterY = (fastBadgeBounds.top.value + fastBadgeBounds.bottom.value) / 2f
                assertTrue(
                    "Expected 2x indicator ($fastBadgeBounds) to align vertically with speed button ($speedButtonBoundsBeforeFast)",
                    abs(badgeCenterY - speedCenterY) <= 1f,
                )
            } else {
                assertTrue(
                    "Expected 2x indicator ($fastBadgeBounds) to sit to the right of slider ($sliderBounds)",
                    fastBadgeBounds.left >= sliderBounds.right,
                )
                val sliderCenterY = (sliderBounds.top.value + sliderBounds.bottom.value) / 2f
                val badgeCenterY = (fastBadgeBounds.top.value + fastBadgeBounds.bottom.value) / 2f
                assertTrue(
                    "Expected 2x indicator ($fastBadgeBounds) to align vertically with slider ($sliderBounds)",
                    abs(badgeCenterY - sliderCenterY) <= (sliderBounds.bottom.value - sliderBounds.top.value),
                )
            }
            assertTrue(
                "Expected slider left edge ($sliderBounds) to remain stable when entering 2x ($sliderBoundsBeforeFast)",
                abs(sliderBounds.left.value - sliderBoundsBeforeFast.left.value) <= 1f,
            )
            assertTrue(
                "Expected slider right edge ($sliderBounds) to remain stable when entering 2x ($sliderBoundsBeforeFast)",
                abs(sliderBounds.right.value - sliderBoundsBeforeFast.right.value) <= 1f,
            )
            val badgeWidth = fastBadgeBounds.right.value - fastBadgeBounds.left.value
            val speedButtonWidth = speedButtonBoundsBeforeFast.right.value - speedButtonBoundsBeforeFast.left.value
            assertTrue(
                "Expected 2x badge width ($badgeWidth) to match speed button width ($speedButtonWidth)",
                abs(badgeWidth - speedButtonWidth) <= 1f,
            )
            compose.onAllNodesWithContentDescription("Fixture video").onFirst().performTouchInput { up() }
            awaitSpeed(16f)
            awaitAudio(false)
            compose.onNodeWithText("16×").assertIsDisplayed()
            compose.onNodeWithText("2×").assertDoesNotExist()
            compose.runOnIdle { assertEquals(false, manager.player.playWhenReady) }
            assertEquals(16f, runBlocking { repository.appSettings.first().videoPlaybackSpeed })
            for (kind in listOf(UiMedia.Video.Kind.Gif, UiMedia.Video.Kind.LivePhoto)) {
                compose.runOnIdle { media = media.copy(kind = kind) }
                awaitSpeed(1f)
                instrumentation.runOnMainSync { manager.player.pause() }
                awaitControl(context.getString(R.string.media_play))
                speedButton.assertDoesNotExist()
                val animatedSliderBoundsBeforeFast =
                    compose
                        .onNodeWithContentDescription(context.getString(R.string.media_playback_position))
                        .getUnclippedBoundsInRoot()
                compose.onAllNodesWithContentDescription("Fixture video").onFirst().performTouchInput { down(center) }
                awaitSpeed(2f)
                val animatedSliderBounds =
                    compose
                        .onNodeWithContentDescription(context.getString(R.string.media_playback_position))
                        .getUnclippedBoundsInRoot()
                val animatedBadgeBounds =
                    compose
                        .onNodeWithText("2×")
                        .assertIsDisplayed()
                        .getUnclippedBoundsInRoot()
                if (isTwoRow) {
                    assertTrue(
                        "Expected $kind 2x badge ($animatedBadgeBounds) to sit below slider ($animatedSliderBounds)",
                        animatedBadgeBounds.top >= animatedSliderBounds.bottom - 2.dp,
                    )
                    assertTrue(
                        "Expected $kind full-width slider ($animatedSliderBounds) in portrait two-row layout",
                        (animatedSliderBounds.right - animatedSliderBounds.left) >= 200.dp,
                    )
                    assertTrue(
                        "Expected $kind slider left edge ($animatedSliderBounds) to stay stable ($animatedSliderBoundsBeforeFast)",
                        abs(animatedSliderBounds.left.value - animatedSliderBoundsBeforeFast.left.value) <= 1f,
                    )
                    assertTrue(
                        "Expected $kind slider right edge ($animatedSliderBounds) to stay stable ($animatedSliderBoundsBeforeFast)",
                        abs(animatedSliderBounds.right.value - animatedSliderBoundsBeforeFast.right.value) <= 1f,
                    )
                } else {
                    assertTrue(animatedBadgeBounds.left >= animatedSliderBounds.right)
                }
                compose.onAllNodesWithContentDescription("Fixture video").onFirst().performTouchInput { up() }
                awaitSpeed(1f)
                speedButton.assertDoesNotExist()
                awaitAudio(true)
                assertEquals(16f, runBlocking { repository.appSettings.first().videoPlaybackSpeed })
            }
        } finally {
            try {
                // Drain Media3 listener cleanup on the UI thread before Compose test teardown.
                compose.runOnUiThread { mounted = false }
                compose.waitForIdle()
            } finally {
                runBlocking { repository.updateAppSettings { copy(videoPlaybackSpeed = previousSpeed) } }
            }
        }
    }

    @Test
    fun compactAndWidePlayerControlLayoutsSwitchCleanly() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val file = File(context.cacheDir, "video-playback-speed.mp4")
        instrumentation.context.assets
            .open(file.name)
            .use { source -> file.outputStream().use { source.copyTo(it) } }

        lateinit var player: ExoPlayer
        instrumentation.runOnMainSync {
            player =
                ExoPlayer.Builder(context).build().apply {
                    setMediaItem(MediaItem.fromUri(file.toURI().toString()))
                    prepare()
                    playWhenReady = false
                }
        }

        var containerWidth by mutableStateOf(320.dp)
        var fontScale by mutableStateOf(1.4f)
        var isFastPlayback by mutableStateOf(false)
        var mounted by mutableStateOf(true)

        try {
            compose.waitUntil(10_000) {
                var ready = false
                instrumentation.runOnMainSync {
                    ready = player.playbackState == Player.STATE_READY
                }
                ready
            }

            compose.setContent {
                if (!mounted) return@setContent
                val baseDensity = LocalDensity.current
                CompositionLocalProvider(
                    LocalGlobalAppearance provides GlobalAppearance(),
                    LocalTimelineAppearance provides TimelineAppearance(),
                    LocalDensity provides Density(baseDensity.density, fontScale = fontScale),
                ) {
                    FlareTheme(darkTheme = true, dynamicColor = false) {
                        Box(modifier = Modifier.requiredWidth(containerWidth)) {
                            PlayerControl(
                                player = player,
                                selectedSpeed = VideoPlaybackSpeed.NORMAL,
                                onSpeedSelected = {},
                                isFastPlayback = isFastPlayback,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }

            val sliderDescription = context.getString(R.string.media_playback_position)
            val speedDescription = context.getString(R.string.media_playback_speed)
            compose.waitUntil(10_000) {
                compose.onAllNodesWithContentDescription(speedDescription).fetchSemanticsNodes().isNotEmpty()
            }

            val compactBoundsBeforeFast = compose.onNodeWithTag(PLAYER_CONTROL_TEST_TAG).getUnclippedBoundsInRoot()
            val compactSliderBounds = compose.onNodeWithContentDescription(sliderDescription).getUnclippedBoundsInRoot()
            val compactSpeedBounds = compose.onNodeWithContentDescription(speedDescription).getUnclippedBoundsInRoot()

            assertTrue(
                "Expected compact slider width >= 260.dp, got $compactSliderBounds",
                (compactSliderBounds.right - compactSliderBounds.left) >= 260.dp,
            )
            assertTrue(
                "Expected compact speed button ($compactSpeedBounds) below slider ($compactSliderBounds)",
                compactSpeedBounds.top >= compactSliderBounds.bottom - 2.dp,
            )

            compose.runOnIdle { isFastPlayback = true }
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText(VideoPlaybackSpeed.DOUBLE.label).fetchSemanticsNodes().isNotEmpty()
            }
            compose.waitForIdle()
            val compactBoundsDuringFast = compose.onNodeWithTag(PLAYER_CONTROL_TEST_TAG).getUnclippedBoundsInRoot()
            val heightBefore = (compactBoundsBeforeFast.bottom - compactBoundsBeforeFast.top).value
            val heightDuring = (compactBoundsDuringFast.bottom - compactBoundsDuringFast.top).value
            assertTrue(
                "Expected compact PlayerControl height to stay stable on 2x (before=$heightBefore, during=$heightDuring)",
                abs(heightDuring - heightBefore) <= 1f,
            )

            compose.runOnIdle {
                isFastPlayback = false
                containerWidth = 560.dp
                fontScale = 1f
            }
            compose.waitUntil(10_000) {
                compose.onAllNodesWithContentDescription(speedDescription).fetchSemanticsNodes().isNotEmpty()
            }
            compose.waitForIdle()
            val wideSliderBounds = compose.onNodeWithContentDescription(sliderDescription).getUnclippedBoundsInRoot()
            val wideSpeedBounds = compose.onNodeWithContentDescription(speedDescription).getUnclippedBoundsInRoot()

            assertTrue(
                "Expected wide speed button ($wideSpeedBounds) to sit to the right of slider ($wideSliderBounds)",
                wideSpeedBounds.left >= wideSliderBounds.right,
            )
            assertTrue(
                "Expected wide slider width >= 180.dp, got $wideSliderBounds",
                (wideSliderBounds.right - wideSliderBounds.left) >= 180.dp,
            )
            val wideSliderCenterY = (wideSliderBounds.top.value + wideSliderBounds.bottom.value) / 2f
            val wideSpeedCenterY = (wideSpeedBounds.top.value + wideSpeedBounds.bottom.value) / 2f
            assertTrue(
                "Expected wide speed button ($wideSpeedBounds) on same row as slider ($wideSliderBounds)",
                abs(wideSpeedCenterY - wideSliderCenterY) <= (wideSliderBounds.bottom.value - wideSliderBounds.top.value),
            )
        } finally {
            try {
                compose.runOnUiThread { mounted = false }
                compose.waitForIdle()
            } finally {
                instrumentation.runOnMainSync { player.release() }
            }
        }
    }
}
