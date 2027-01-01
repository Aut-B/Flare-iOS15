package dev.dimension.flare.ui.screen.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerControlHelperTest {
    @Test
    fun pendingVideoSeekHoldsUntilPlayerReachesTargetOrLoopsOrTimesOut() {
        val midSeek =
            PendingVideoSeek(
                targetPositionMs = 10_000L,
                previousPositionMs = 2_000L,
                startedAtMs = 1_000L,
                isPlaying = true,
            )

        // Still at stale pre-seek position before timeout -> keep holding pending seek target.
        assertFalse(
            hasPendingVideoSeekSettled(
                playerPositionMs = 2_000L,
                pendingSeek = midSeek,
                durationMs = 15_000L,
                nowMs = 1_032L,
            ),
        )

        // Player reached within tolerance of target -> settled.
        assertTrue(
            hasPendingVideoSeekSettled(
                playerPositionMs = 9_850L,
                pendingSeek = midSeek,
                durationMs = 15_000L,
                nowMs = 1_048L,
            ),
        )

        // Seeking to the end while playing from past 500 ms and ExoPlayer already wrapped to ~0 -> settled.
        val playingEndSeek =
            PendingVideoSeek(
                targetPositionMs = 15_000L,
                previousPositionMs = 5_000L,
                startedAtMs = 2_000L,
                isPlaying = true,
            )
        assertTrue(
            hasPendingVideoSeekSettled(
                playerPositionMs = 80L,
                pendingSeek = playingEndSeek,
                durationMs = 15_000L,
                nowMs = 2_032L,
            ),
        )

        // Seeking from 0:00 to the end while paused must NOT falsely treat stale 0:00 as looped.
        val pausedFromZeroEndSeek =
            PendingVideoSeek(
                targetPositionMs = 15_000L,
                previousPositionMs = 0L,
                startedAtMs = 3_000L,
                isPlaying = false,
            )
        assertFalse(
            hasPendingVideoSeekSettled(
                playerPositionMs = 0L,
                pendingSeek = pausedFromZeroEndSeek,
                durationMs = 15_000L,
                nowMs = 3_032L,
            ),
        )

        // Seeking from <= 500 ms while playing also must NOT falsely treat stale 200 ms as already looped.
        val playingFromNearStartEndSeek =
            PendingVideoSeek(
                targetPositionMs = 15_000L,
                previousPositionMs = 200L,
                startedAtMs = 4_000L,
                isPlaying = true,
            )
        assertFalse(
            hasPendingVideoSeekSettled(
                playerPositionMs = 200L,
                pendingSeek = playingFromNearStartEndSeek,
                durationMs = 15_000L,
                nowMs = 4_032L,
            ),
        )

        // Timeout fallback prevents sticking indefinitely if ExoPlayer snaps to an earlier keyframe.
        assertTrue(
            hasPendingVideoSeekSettled(
                playerPositionMs = 2_000L,
                pendingSeek = midSeek,
                durationMs = 15_000L,
                nowMs = 1_350L,
            ),
        )
    }

    @Test
    fun portraitPhoneWidthsAlwaysUseTwoRowWithFullWidthSlider() {
        val minSingleRowWidth = PLAYER_CONTROL_MIN_SINGLE_ROW_WIDTH.value.toInt()
        val minSingleRowSliderWidth = PLAYER_CONTROL_MIN_SINGLE_ROW_SLIDER_WIDTH.value.toInt()

        for (width in listOf(320, 360, 392, 412, 448)) {
            assertFalse(
                "Expected portrait width ${width}dp to use two-row layout",
                shouldUseSingleRowPlayerControl(
                    availableWidthDp = width.toFloat(),
                    reservedNonSliderWidthDp = 48f + 80f + 72f + 24f,
                ),
            )
            val normal =
                resolvePlayerControlLayout(
                    maxWidthPx = width,
                    playWidthPx = 48,
                    timeWidthPx = 80,
                    reservedSpeedWidthPx = 72,
                    singleRowSpacingPx = 8,
                    minSingleRowWidthPx = minSingleRowWidth,
                    minSingleRowSliderWidthPx = minSingleRowSliderWidth,
                )
            assertFalse("Expected portrait width ${width}dp to stay two-row", normal.useSingleRow)
            assertEquals(width, normal.sliderWidthPx)

            val hugeFontHourLong =
                resolvePlayerControlLayout(
                    maxWidthPx = width,
                    playWidthPx = 48,
                    timeWidthPx = 200,
                    reservedSpeedWidthPx = 90,
                    singleRowSpacingPx = 8,
                    minSingleRowWidthPx = minSingleRowWidth,
                    minSingleRowSliderWidthPx = minSingleRowSliderWidth,
                )
            assertFalse("Expected huge-font portrait width ${width}dp to stay two-row", hugeFontHourLong.useSingleRow)
            assertEquals(width, hugeFontHourLong.sliderWidthPx)
        }
    }

    @Test
    fun borderlineWideWidthSwitchesBasedOnRemainingSliderWidth() {
        val minSingleRowWidth = PLAYER_CONTROL_MIN_SINGLE_ROW_WIDTH.value.toInt()
        val minSingleRowSliderWidth = PLAYER_CONTROL_MIN_SINGLE_ROW_SLIDER_WIDTH.value.toInt()

        val normal =
            resolvePlayerControlLayout(
                maxWidthPx = 460,
                playWidthPx = 48,
                timeWidthPx = 80,
                reservedSpeedWidthPx = 72,
                singleRowSpacingPx = 8,
                minSingleRowWidthPx = minSingleRowWidth,
                minSingleRowSliderWidthPx = minSingleRowSliderWidth,
            )
        assertTrue(normal.useSingleRow)
        assertEquals(236, normal.sliderWidthPx)
        assertTrue(
            shouldUseSingleRowPlayerControl(
                availableWidthDp = 460f,
                reservedNonSliderWidthDp = 48f + 80f + 72f + 24f,
            ),
        )

        val largeFontHourLong =
            resolvePlayerControlLayout(
                maxWidthPx = 460,
                playWidthPx = 48,
                timeWidthPx = 150,
                reservedSpeedWidthPx = 90,
                singleRowSpacingPx = 8,
                minSingleRowWidthPx = minSingleRowWidth,
                minSingleRowSliderWidthPx = minSingleRowSliderWidth,
            )
        assertFalse(largeFontHourLong.useSingleRow)
        assertEquals(460, largeFontHourLong.sliderWidthPx)
        assertFalse(
            shouldUseSingleRowPlayerControl(
                availableWidthDp = 460f,
                reservedNonSliderWidthDp = 48f + 150f + 90f + 24f,
            ),
        )
    }

    @Test
    fun landscapeWidthUsesSingleRowWithRoomySlider() {
        val layout =
            resolvePlayerControlLayout(
                maxWidthPx = 580,
                playWidthPx = 48,
                timeWidthPx = 80,
                reservedSpeedWidthPx = 72,
                singleRowSpacingPx = 8,
                minSingleRowWidthPx = PLAYER_CONTROL_MIN_SINGLE_ROW_WIDTH.value.toInt(),
                minSingleRowSliderWidthPx = PLAYER_CONTROL_MIN_SINGLE_ROW_SLIDER_WIDTH.value.toInt(),
            )
        assertTrue(layout.useSingleRow)
        assertTrue(layout.sliderWidthPx >= 180)
        assertEquals(356, layout.sliderWidthPx)
    }

    @Test
    fun gifAndLivePhotoReserveSpeedSlotAtBorderlineWidthToPreventModeFlip() {
        val minSingleRowWidth = PLAYER_CONTROL_MIN_SINGLE_ROW_WIDTH.value.toInt()
        val minSingleRowSliderWidth = PLAYER_CONTROL_MIN_SINGLE_ROW_SLIDER_WIDTH.value.toInt()
        val reservedWorstCaseSpeed = 64

        // Time width chosen so that without reserving speed slot (470 - 48 - 180 - 24 = 218 >= 180) it would be 1-row,
        // while with reserved speed slot (470 - 48 - 180 - 64 - 24 = 154 < 180) it stays 2-row both before and during 2x.
        val beforeLongPress =
            resolvePlayerControlLayout(
                maxWidthPx = 470,
                playWidthPx = 48,
                timeWidthPx = 180,
                reservedSpeedWidthPx = maxOf(0, reservedWorstCaseSpeed),
                singleRowSpacingPx = 8,
                minSingleRowWidthPx = minSingleRowWidth,
                minSingleRowSliderWidthPx = minSingleRowSliderWidth,
            )
        val duringLongPress =
            resolvePlayerControlLayout(
                maxWidthPx = 470,
                playWidthPx = 48,
                timeWidthPx = 180,
                reservedSpeedWidthPx = maxOf(64, reservedWorstCaseSpeed),
                singleRowSpacingPx = 8,
                minSingleRowWidthPx = minSingleRowWidth,
                minSingleRowSliderWidthPx = minSingleRowSliderWidth,
            )

        assertFalse(beforeLongPress.useSingleRow)
        assertEquals(beforeLongPress.useSingleRow, duringLongPress.useSingleRow)
        assertEquals(470, beforeLongPress.sliderWidthPx)
        assertEquals(470, duringLongPress.sliderWidthPx)
    }
}
