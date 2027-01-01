package dev.dimension.flare.ui.component

import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Size
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.scene.OverlayScene
import androidx.navigation3.scene.SceneStrategyScope
import androidx.navigationevent.NavigationEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FullScreenDialogSceneStrategyTest {
    private fun entry(
        key: String,
        metadata: Map<String, Any> = emptyMap(),
    ): NavEntry<String> =
        NavEntry(
            key = key,
            contentKey = "content:$key",
            metadata = metadata,
        ) {}

    @Test
    fun returnsNullWhenOnlySingleEntryOnStack() {
        val strategy = FullScreenDialogSceneStrategy<String>()
        val entries =
            listOf(
                entry("compose", metadata = FullScreenDialogSceneStrategy.fullScreenDialog()),
            )

        val scene = with(strategy) { SceneStrategyScope<String>().calculateScene(entries) }

        assertNull(scene)
    }

    @Test
    fun returnsNullWhenLastEntryLacksFullScreenDialogMetadata() {
        val strategy = FullScreenDialogSceneStrategy<String>()
        val entries = listOf(entry("home"), entry("detail"))

        val scene = with(strategy) { SceneStrategyScope<String>().calculateScene(entries) }

        assertNull(scene)
    }

    @Test
    fun returnsOverlaySceneWhenAnnotatedWithUnderlyingEntry() {
        val strategy = FullScreenDialogSceneStrategy<String>()
        val home = entry("home")
        val compose = entry("compose", metadata = FullScreenDialogSceneStrategy.fullScreenDialog())

        val scene = with(strategy) { SceneStrategyScope<String>().calculateScene(listOf(home, compose)) }

        assertNotNull(scene)
        assertTrue(scene is OverlayScene<String>)
        val overlay = scene as OverlayScene<String>
        assertEquals(compose.contentKey, overlay.key)
        assertEquals(listOf(compose), overlay.entries)
        assertEquals(listOf(home), overlay.previousEntries)
        assertEquals(listOf(home), overlay.overlaidEntries)
    }

    @Test
    fun sceneEqualityUsesContentKeysRatherThanNavEntryIdentity() {
        val strategy = FullScreenDialogSceneStrategy<String>()
        val firstEntries =
            listOf(
                entry("home"),
                entry("compose", metadata = FullScreenDialogSceneStrategy.fullScreenDialog()),
            )
        val recreatedEntries =
            listOf(
                entry("home"),
                entry("compose", metadata = FullScreenDialogSceneStrategy.fullScreenDialog()),
            )

        val firstScene = with(strategy) { SceneStrategyScope<String>().calculateScene(firstEntries) }
        val secondScene = with(strategy) { SceneStrategyScope<String>().calculateScene(recreatedEntries) }

        assertEquals(firstScene, secondScene)
        assertEquals(firstScene.hashCode(), secondScene.hashCode())
    }

    @Test
    fun defaultPropertiesLeaveSharedBoundsKeyNullAndFabMetadataSetsSharedKey() {
        val defaultMetadata = FullScreenDialogSceneStrategy.fullScreenDialog()
        val defaultProperties =
            defaultMetadata[FullScreenDialogSceneStrategy.FULL_SCREEN_DIALOG_KEY] as FullScreenDialogProperties
        assertNull(defaultProperties.sharedBoundsKey)

        val fabMetadata = composeFabContainerTransformMetadata()
        val fabProperties =
            fabMetadata[FullScreenDialogSceneStrategy.FULL_SCREEN_DIALOG_KEY] as FullScreenDialogProperties
        assertEquals(COMPOSE_FAB_SHARED_KEY, fabProperties.sharedBoundsKey)
    }

    @Test
    fun scenesDifferWhenPropertiesOverlaidEntriesOrContentKeyChange() {
        val strategy = FullScreenDialogSceneStrategy<String>()
        val base =
            with(strategy) {
                SceneStrategyScope<String>().calculateScene(
                    listOf(
                        entry("home"),
                        entry("compose", metadata = FullScreenDialogSceneStrategy.fullScreenDialog()),
                    ),
                )
            }
        val differentProps =
            with(strategy) {
                SceneStrategyScope<String>().calculateScene(
                    listOf(
                        entry("home"),
                        entry(
                            "compose",
                            metadata =
                                FullScreenDialogSceneStrategy.fullScreenDialog(
                                    sharedBoundsKey = COMPOSE_FAB_SHARED_KEY,
                                ),
                        ),
                    ),
                )
            }
        val differentUnderlying =
            with(strategy) {
                SceneStrategyScope<String>().calculateScene(
                    listOf(
                        entry("notifications"),
                        entry("compose", metadata = FullScreenDialogSceneStrategy.fullScreenDialog()),
                    ),
                )
            }
        val differentKey =
            with(strategy) {
                SceneStrategyScope<String>().calculateScene(
                    listOf(
                        entry("home"),
                        entry("compose_reply", metadata = FullScreenDialogSceneStrategy.fullScreenDialog()),
                    ),
                )
            }

        assertNotEquals(base, differentProps)
        assertNotEquals(base, differentUnderlying)
        assertNotEquals(base, differentKey)
    }

    @Test
    fun emphasizedEasingMatchesMaterial3TwoSegmentCurve() {
        assertEquals(0f, M3EmphasizedEasing.transform(0f), 1e-4f)
        assertEquals(1f, M3EmphasizedEasing.transform(1f), 1e-4f)
        // Inflection point of M3 emphasized path: (0.166666, 0.4)
        assertEquals(0.4f, M3EmphasizedEasing.transform(0.166666f), 0.01f)
        // Gentle acceleration out of resting FAB (unlike EmphasizedDecelerate which jumps > 0.7 by 0.10)
        assertTrue(M3EmphasizedEasing.transform(0.05f) < 0.03f)
        assertTrue(M3EmphasizedEasing.transform(0.10f) < 0.15f)
        // Rapid mid-sweep followed by long deceleration
        assertTrue(M3EmphasizedEasing.transform(0.25f) > 0.70f)
        assertTrue(M3EmphasizedEasing.transform(0.50f) > 0.90f)
        // Strictly monotonic across [0, 1]
        var prev = -1f
        for (i in 0..100) {
            val y = M3EmphasizedEasing.transform(i / 100f)
            assertTrue("Expected monotonic curve at $i: $y >= $prev", y >= prev)
            prev = y
        }
    }

    @Test
    fun overlayHostInputFocusReadyFollowsReadyFlagAndBlocksOnDismiss() {
        val host = FullScreenDialogOverlayHost()
        assertFalse(host.isInputFocusReady)

        val overlayContent: @Composable () -> Unit = {}
        val visibleState = MutableTransitionState(false)
        val dismissRequested = mutableStateOf(false)
        val inputFocusReady = mutableStateOf(false)
        host.show(
            content = overlayContent,
            sharedBoundsKey = COMPOSE_FAB_SHARED_KEY,
            visibleState = visibleState,
            dismissRequested = dismissRequested,
            inputFocusReady = inputFocusReady,
        )

        assertFalse(host.isInputFocusReady)

        // Focus unlocks mid-transition as soon as the scene marks inputFocusReady = true,
        // without waiting for visibleState.isIdle.
        visibleState.targetState = true
        inputFocusReady.value = true
        assertFalse(visibleState.isIdle)
        assertTrue(host.isInputFocusReady)

        // Dismissing immediately revokes focus readiness.
        dismissRequested.value = true
        assertTrue(host.isDismissing)
        assertFalse(host.isInputFocusReady)

        // Clearing the overlay on teardown must keep inputFocusReady = false so a cancelling
        // frame-0 compose cannot flash focus before disposal.
        host.clearIfMatches(overlayContent)
        assertFalse(host.isInputFocusReady)
    }

    @Test
    fun fabExpandCornersInterpolateFromFabToDisplayCorners() {
        val screenCorners =
            DisplayCornerRadii(
                topLeft = 96f,
                topRight = 96f,
                bottomRight = 120f,
                bottomLeft = 120f,
            )

        val start =
            computeFabExpandCornerRadii(
                fabCornerPx = 56f,
                midFlightCornerPx = 48f,
                screenCorners = screenCorners,
                progress = 0f,
            )
        assertEquals(DisplayCornerRadii(56f, 56f, 56f, 56f), start)

        val mid =
            computeFabExpandCornerRadii(
                fabCornerPx = 56f,
                midFlightCornerPx = 48f,
                screenCorners = screenCorners,
                progress = 0.5f,
            )
        assertEquals(76f, mid.topLeft, 1e-3f)
        assertEquals(76f, mid.topRight, 1e-3f)
        assertEquals(88f, mid.bottomRight, 1e-3f)
        assertEquals(88f, mid.bottomLeft, 1e-3f)

        val end =
            computeFabExpandCornerRadii(
                fabCornerPx = 56f,
                midFlightCornerPx = 48f,
                screenCorners = screenCorners,
                progress = 1f,
            )
        assertEquals(screenCorners, end)
    }

    @Test
    fun fabExpandCornersUseFlatFallbackCurveWhenDisplayHasSquareCorners() {
        val mid =
            computeFabExpandCornerRadii(
                fabCornerPx = 56f,
                midFlightCornerPx = 48f,
                screenCorners = DisplayCornerRadii.Zero,
                progress = 0.55f,
            )
        assertEquals(48f, mid.topLeft, 1e-3f)
        assertEquals(48f, mid.bottomRight, 1e-3f)

        val end =
            computeFabExpandCornerRadii(
                fabCornerPx = 56f,
                midFlightCornerPx = 48f,
                screenCorners = DisplayCornerRadii.Zero,
                progress = 1f,
            )
        assertEquals(DisplayCornerRadii.Zero, end)
    }

    @Test
    fun dismissCornersPreserveDisplayCornersAndFallbackOnFlatDisplay() {
        val screenCorners =
            DisplayCornerRadii(
                topLeft = 96f,
                topRight = 96f,
                bottomRight = 112f,
                bottomLeft = 112f,
            )

        // Rounded displays start immediately at physical bezel corners (zero snap at detach = 0).
        val roundedStart =
            computeDismissCornerRadii(
                fallbackTopCornerPx = 40f,
                screenCorners = screenCorners,
                detachProgress = 0f,
            )
        assertEquals(screenCorners, roundedStart)

        // Flat displays smoothly lift top corners from 0 -> fallbackTopCornerPx.
        val flatStart =
            computeDismissCornerRadii(
                fallbackTopCornerPx = 40f,
                screenCorners = DisplayCornerRadii.Zero,
                detachProgress = 0f,
            )
        assertEquals(DisplayCornerRadii.Zero, flatStart)

        val flatDetached =
            computeDismissCornerRadii(
                fallbackTopCornerPx = 40f,
                screenCorners = DisplayCornerRadii.Zero,
                detachProgress = 1f,
            )
        assertEquals(DisplayCornerRadii(topLeft = 40f, topRight = 40f, bottomRight = 0f, bottomLeft = 0f), flatDetached)
    }

    @Test
    fun compactPredictiveBackTransformMatches90PercentScaleAnd8DpMarginSpec() {
        val size = Size(width = 400f, height = 800f)
        val margin = 8f

        val idle =
            computeCompactPredictiveBackTransform(
                containerSize = size,
                easedProgress = 0f,
                swipeEdge = NavigationEvent.EDGE_LEFT,
                deltaY = 0f,
                marginPx = margin,
            )
        assertEquals(1f, idle.scale, 1e-4f)
        assertEquals(0f, idle.translationX, 1e-4f)
        assertEquals(0f, idle.translationY, 1e-4f)

        // At full progress: scale = 0.90 (width = 360, 20px base inset each side).
        // Left swipe shifts right by 20 - 8 = +12px, keeping exact 8px right margin.
        val leftFull =
            computeCompactPredictiveBackTransform(
                containerSize = size,
                easedProgress = 1f,
                swipeEdge = NavigationEvent.EDGE_LEFT,
                deltaY = 400f,
                marginPx = margin,
            )
        assertEquals(0.90f, leftFull.scale, 1e-4f)
        assertEquals(12f, leftFull.translationX, 1e-3f)
        // Height = 800 * 0.90 = 720 (40px inset each side); maxShiftY = 40 - 8 = 32px.
        assertEquals(32f, leftFull.translationY, 1e-3f)

        val rightFull =
            computeCompactPredictiveBackTransform(
                containerSize = size,
                easedProgress = 1f,
                swipeEdge = NavigationEvent.EDGE_RIGHT,
                deltaY = -400f,
                marginPx = margin,
            )
        assertEquals(0.90f, rightFull.scale, 1e-4f)
        assertEquals(-12f, rightFull.translationX, 1e-3f)
        assertEquals(-32f, rightFull.translationY, 1e-3f)

        // Slight M3 Expressive cancel-spring overshoot keeps progress & translations safely bounded.
        val overshoot =
            computeCompactPredictiveBackTransform(
                containerSize = size,
                easedProgress = -0.02f,
                swipeEdge = NavigationEvent.EDGE_LEFT,
                deltaY = 200f,
                marginPx = margin,
            )
        assertTrue(overshoot.scale >= 1f && overshoot.scale <= 1.01f)
        assertEquals(0f, overshoot.progress, 1e-4f)
        assertEquals(0f, overshoot.translationX, 1e-4f)
        assertEquals(0f, overshoot.translationY, 1e-4f)
    }

    @Test
    fun expandedPredictiveBackTransformScalesTo92PercentAndNudgesAwayFromSwipeEdge() {
        val left =
            computeExpandedPredictiveBackTransform(
                easedProgress = 1f,
                swipeEdge = NavigationEvent.EDGE_LEFT,
                deltaY = 300f,
                maxShiftXPx = 12f,
                maxShiftYPx = 12f,
                downwardHintPx = 8f,
                containerHeight = 600f,
            )
        assertEquals(0.92f, left.scale, 1e-4f)
        assertEquals(12f, left.translationX, 1e-3f)
        assertEquals(20f, left.translationY, 1e-3f)

        val right =
            computeExpandedPredictiveBackTransform(
                easedProgress = 1f,
                swipeEdge = NavigationEvent.EDGE_RIGHT,
                deltaY = 0f,
                maxShiftXPx = 12f,
                maxShiftYPx = 12f,
                downwardHintPx = 8f,
                containerHeight = 600f,
            )
        assertEquals(0.92f, right.scale, 1e-4f)
        assertEquals(-12f, right.translationX, 1e-3f)
        assertEquals(8f, right.translationY, 1e-3f)
    }

    @Test
    fun predictiveBackCornersPreserveDisplayCornersAndMorphOnFlatDisplay() {
        val rounded = DisplayCornerRadii(80f, 80f, 96f, 96f)
        assertEquals(
            rounded,
            computePredictiveBackCornerRadii(fallbackCornerPx = 48f, screenCorners = rounded, progress = 0.1f),
        )

        val flatPartial =
            computePredictiveBackCornerRadii(
                fallbackCornerPx = 48f,
                screenCorners = DisplayCornerRadii.Zero,
                progress = 0.125f,
            )
        assertEquals(DisplayCornerRadii(24f, 24f, 24f, 24f), flatPartial)

        val flatDetached =
            computePredictiveBackCornerRadii(
                fallbackCornerPx = 48f,
                screenCorners = DisplayCornerRadii.Zero,
                progress = 0.5f,
            )
        assertEquals(DisplayCornerRadii(48f, 48f, 48f, 48f), flatDetached)
    }
}
