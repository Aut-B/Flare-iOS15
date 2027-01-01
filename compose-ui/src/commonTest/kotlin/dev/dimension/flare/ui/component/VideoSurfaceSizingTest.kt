package dev.dimension.flare.ui.component

import androidx.compose.ui.geometry.Size
import dev.dimension.flare.ui.model.UiMedia
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VideoSurfaceSizingTest {
    @Test
    fun coldStartWaitsForBarrierThenAcceptsDecodedVideoSize() {
        val tracker = VideoSizeSessionTracker()
        val sessionId = tracker.beginSession()
        assertTrue(tracker.isAwaitingBarrier)
        assertNull(tracker.resolvedSize)

        // Pre-barrier events are ignored
        assertNull(tracker.onVideoSizeChanged(Size(720f, 1280f)))
        assertNull(tracker.resolvedSize)

        // Barrier arrives with no decoded size yet -> unlocks session
        assertNull(tracker.onSessionBarrierReached(sessionId, currentPlayerVideoSize = null))
        assertFalse(tracker.isAwaitingBarrier)
        assertNull(tracker.resolvedSize)

        // New video's first decoded size is accepted
        val resolved = tracker.onVideoSizeChanged(Size(1280f, 720f))
        assertEquals(Size(1280f, 720f), resolved)
        assertEquals(Size(1280f, 720f), tracker.resolvedSize)
    }

    @Test
    fun barrierAdoptsPlayerSizeIfNewSourceAlreadyDecoded() {
        val tracker = VideoSizeSessionTracker()
        val sessionId = tracker.beginSession()

        val resolved = tracker.onSessionBarrierReached(sessionId, currentPlayerVideoSize = Size(1280f, 720f))
        assertFalse(tracker.isAwaitingBarrier)
        assertEquals(Size(1280f, 720f), resolved)
        assertEquals(Size(1280f, 720f), tracker.resolvedSize)
    }

    @Test
    fun sourceSwitchIgnoresStaleVideoSizeAndResetUntilBarrierArrives() {
        val tracker = VideoSizeSessionTracker()
        val sessionA = tracker.beginSession()
        tracker.onSessionBarrierReached(sessionA, null)
        tracker.onVideoSizeChanged(Size(720f, 1280f))

        // Switch from portrait A (720x1280) to landscape B (1280x720)
        val sessionB = tracker.beginSession()
        assertTrue(tracker.isAwaitingBarrier)
        assertNull(tracker.resolvedSize)

        // Late A size and outgoing VideoSize.UNKNOWN (null) before B's barrier are both ignored
        assertNull(tracker.onVideoSizeChanged(Size(720f, 1280f)))
        assertNull(tracker.onVideoSizeChanged(null))
        assertTrue(tracker.isAwaitingBarrier)
        assertNull(tracker.resolvedSize)

        // B's barrier arrives -> unlocks and accepts B's decoded size
        assertNull(tracker.onSessionBarrierReached(sessionB, null))
        assertFalse(tracker.isAwaitingBarrier)
        val resolved = tracker.onVideoSizeChanged(Size(1280f, 720f))
        assertEquals(Size(1280f, 720f), resolved)
        assertEquals(Size(1280f, 720f), tracker.resolvedSize)
    }

    @Test
    fun rapidSourceReplacementIgnoresIntermediateBarrierAndVideoSize() {
        val tracker = VideoSizeSessionTracker()
        val sessionA = tracker.beginSession()
        tracker.onSessionBarrierReached(sessionA, null)
        tracker.onVideoSizeChanged(Size(720f, 1280f))

        // Rapid replace A -> B -> C before B's barrier arrives
        val sessionB = tracker.beginSession()
        val sessionC = tracker.beginSession()
        assertTrue(tracker.isAwaitingBarrier)
        assertFalse(tracker.isCurrentSession(sessionB))
        assertTrue(tracker.isCurrentSession(sessionC))

        // B's stale barrier and B's intermediate decoded size (1080x1080) arrive after C began -> ignored
        assertNull(tracker.onSessionBarrierReached(sessionB, Size(1080f, 1080f)))
        assertTrue(tracker.isAwaitingBarrier)
        assertNull(tracker.onVideoSizeChanged(Size(1080f, 1080f)))
        assertNull(tracker.resolvedSize)

        // Only C's barrier unlocks C
        assertNull(tracker.onSessionBarrierReached(sessionC, null))
        assertFalse(tracker.isAwaitingBarrier)
        assertEquals(Size(1920f, 1080f), tracker.onVideoSizeChanged(Size(1920f, 1080f)))
    }

    @Test
    fun sameSourceHandoffAdoptsOrPreservesResolvedSize() {
        val tracker = VideoSizeSessionTracker()
        // When resolvedSize is already confirmed, same-source attach preserves it
        val sessionId = tracker.beginSession()
        tracker.onSessionBarrierReached(sessionId, null)
        tracker.onVideoSizeChanged(Size(1280f, 720f))
        assertEquals(Size(1280f, 720f), tracker.onSameSourceAttached(Size(640f, 360f)))
        assertEquals(Size(1280f, 720f), tracker.resolvedSize)

        // When resolvedSize is null and not awaiting barrier, same-source attach adopts current player size
        val unlockedTracker = VideoSizeSessionTracker()
        val unlockedSession = unlockedTracker.beginSession()
        unlockedTracker.onSessionBarrierReached(unlockedSession, null)
        assertEquals(Size(1280f, 720f), unlockedTracker.onSameSourceAttached(Size(1280f, 720f)))
        assertEquals(Size(1280f, 720f), unlockedTracker.resolvedSize)

        // While awaiting barrier, same-source attach must NOT adopt stale size
        val awaitingTracker = VideoSizeSessionTracker()
        awaitingTracker.beginSession()
        assertNull(awaitingTracker.onSameSourceAttached(Size(720f, 1280f)))
        assertNull(awaitingTracker.resolvedSize)
    }

    @Test
    fun invalidatePreventsStaleBarrierAndEventsFromApplying() {
        val tracker = VideoSizeSessionTracker()
        val sessionId = tracker.beginSession()
        assertTrue(tracker.isAwaitingBarrier)

        tracker.invalidate()
        assertFalse(tracker.isCurrentSession(sessionId))
        assertTrue(tracker.isAwaitingBarrier)
        assertNull(tracker.resolvedSize)

        assertNull(tracker.onSessionBarrierReached(sessionId, Size(1280f, 720f)))
        assertNull(tracker.onVideoSizeChanged(Size(1280f, 720f)))
        assertNull(tracker.resolvedSize)
    }

    @Test
    fun sizeAspectRatioOrNullHandlesValidAndInvalidSizes() {
        assertEquals(16f / 9f, Size(1920f, 1080f).aspectRatioOrNull())
        assertEquals(9f / 16f, Size(720f, 1280f).aspectRatioOrNull())

        assertNull(Size(0f, 1080f).aspectRatioOrNull())
        assertNull(Size(1920f, 0f).aspectRatioOrNull())
        assertNull(Size(-1920f, 1080f).aspectRatioOrNull())
        assertNull(Size(Float.NaN, 1080f).aspectRatioOrNull())
        assertNull(Size(1920f, Float.POSITIVE_INFINITY).aspectRatioOrNull())
    }

    @Test
    fun fallbackVideoSizeDpPrefersExplicitAspectRatioThenMediaDimensions() {
        val portraitVideo =
            UiMedia.Video(
                url = "https://video.twimg.com/v.mp4",
                thumbnailUrl = "https://pbs.twimg.com/v.jpg",
                description = null,
                height = 1280f,
                width = 720f,
            )

        val explicitSize = fallbackVideoSizeDp(portraitVideo, explicitAspectRatio = 16f / 9f)
        assertEquals(Size((16f / 9f) * 1000f, 1000f), explicitSize)

        val inferredSize = fallbackVideoSizeDp(portraitVideo, explicitAspectRatio = null)
        assertEquals(Size((720f / 1280f) * 1000f, 1000f), inferredSize)

        // Invalid explicit ratio falls back to media dimensions
        val invalidExplicitSize = fallbackVideoSizeDp(portraitVideo, explicitAspectRatio = Float.NaN)
        assertEquals(Size((720f / 1280f) * 1000f, 1000f), invalidExplicitSize)
    }

    @Test
    fun fallbackVideoSizeDpReturnsNullForInvalidDimensionsAndAudio() {
        fun video(
            width: Float,
            height: Float,
        ) = UiMedia.Video(
            url = "https://video.twimg.com/v.mp4",
            thumbnailUrl = "https://pbs.twimg.com/v.jpg",
            description = null,
            height = height,
            width = width,
        )

        assertNull(fallbackVideoSizeDp(video(0f, 0f), null))
        assertNull(fallbackVideoSizeDp(video(-100f, 100f), null))
        assertNull(fallbackVideoSizeDp(video(Float.NaN, 100f), null))
        assertNull(fallbackVideoSizeDp(video(100f, Float.POSITIVE_INFINITY), null))

        val audio =
            UiMedia.Audio(
                url = "https://example.com/audio.mp3",
                description = null,
                previewUrl = null,
            )
        assertNull(fallbackVideoSizeDp(audio, null))
    }

    @Test
    fun videoSizeToDpHandlesSquareAnamorphicAndInvalidSizes() {
        assertNull(videoSizeToDp(0, 720, 1f))
        assertNull(videoSizeToDp(1280, 0, 1f))
        assertNull(videoSizeToDp(-1, 720, 1f))

        assertEquals(Size(1280f, 720f), videoSizeToDp(1280, 720, 1f))
        assertEquals(Size(720f * 0.5f, 1280f), videoSizeToDp(720, 1280, 0.5f))
        assertEquals(Size(1280f, 720f / 2f), videoSizeToDp(1280, 720, 2f))

        // Non-finite or non-positive SAR falls back to 1f
        assertEquals(Size(1280f, 720f), videoSizeToDp(1280, 720, 0f))
        assertEquals(Size(1280f, 720f), videoSizeToDp(1280, 720, Float.NaN))
    }

    @Test
    fun shouldRecreateSurfaceForAspectRatioDetectsRealMismatchesAndIgnoresNoise() {
        assertFalse(shouldRecreateSurfaceForAspectRatio(16f / 9f, null))
        assertFalse(shouldRecreateSurfaceForAspectRatio(16f / 9f, 0f))
        assertFalse(shouldRecreateSurfaceForAspectRatio(16f / 9f, Float.NaN))

        // Unknown initial surface ratio + valid decoded ratio -> recreate
        assertTrue(shouldRecreateSurfaceForAspectRatio(null, 16f / 9f))
        assertTrue(shouldRecreateSurfaceForAspectRatio(0f, 9f / 16f))

        // Same ratio or <= 2% rounding difference (e.g. HLS bitrate switch 1280x720 -> 640x360 or minor crop) -> do not recreate
        assertFalse(shouldRecreateSurfaceForAspectRatio(1280f / 720f, 640f / 360f))
        assertFalse(shouldRecreateSurfaceForAspectRatio(1.7777f, 1.79f))

        // Real aspect-ratio mismatches -> recreate cleanly
        assertTrue(shouldRecreateSurfaceForAspectRatio(9f / 16f, 16f / 9f))
        assertTrue(shouldRecreateSurfaceForAspectRatio(1f, 16f / 9f))
        assertTrue(shouldRecreateSurfaceForAspectRatio(4f / 3f, 16f / 9f))
    }
}
