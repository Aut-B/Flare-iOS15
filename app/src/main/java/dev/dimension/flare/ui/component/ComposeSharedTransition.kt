package dev.dimension.flare.ui.component

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Dp

internal const val COMPOSE_FAB_SHARED_KEY = "compose_fab_container_transform"

// Official Material 3 emphasized easing curves.
// Two-segment M3 Emphasized S-curve (md.sys.motion.easing.emphasized) for on-screen transforms:
// Path: M 0,0 C 0.05,0, 0.133333,0.06, 0.166666,0.4 C 0.208333,0.82, 0.25,1, 1,1
internal val M3EmphasizedEasing: Easing =
    Easing { fraction ->
        when {
            fraction <= 0f -> {
                0f
            }

            fraction >= 1f -> {
                1f
            }

            fraction < 0.166666f -> {
                evaluateCubicBezierSegmentY(
                    targetX = fraction,
                    x0 = 0f,
                    y0 = 0f,
                    x1 = 0.05f,
                    y1 = 0f,
                    x2 = 0.133333f,
                    y2 = 0.06f,
                    x3 = 0.166666f,
                    y3 = 0.4f,
                )
            }

            else -> {
                evaluateCubicBezierSegmentY(
                    targetX = fraction,
                    x0 = 0.166666f,
                    y0 = 0.4f,
                    x1 = 0.208333f,
                    y1 = 0.82f,
                    x2 = 0.25f,
                    y2 = 1f,
                    x3 = 1f,
                    y3 = 1f,
                )
            }
        }
    }

internal val M3EmphasizedDecelerateEasing = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1.0f)
internal val M3EmphasizedAccelerateEasing = CubicBezierEasing(0.3f, 0.0f, 0.8f, 0.15f)

private fun evaluateCubicBezierSegmentY(
    targetX: Float,
    x0: Float,
    y0: Float,
    x1: Float,
    y1: Float,
    x2: Float,
    y2: Float,
    x3: Float,
    y3: Float,
): Float {
    var low = 0f
    var high = 1f
    repeat(16) {
        val mid = (low + high) * 0.5f
        val x = cubicBezier(mid, x0, x1, x2, x3)
        if (x < targetX) {
            low = mid
        } else {
            high = mid
        }
    }
    return cubicBezier((low + high) * 0.5f, y0, y1, y2, y3)
}

private fun cubicBezier(
    t: Float,
    p0: Float,
    p1: Float,
    p2: Float,
    p3: Float,
): Float {
    val u = 1f - t
    val uu = u * u
    val tt = t * t
    return (uu * u * p0) + (3f * uu * t * p1) + (3f * u * tt * p2) + (tt * t * p3)
}

@Immutable
internal data class FabAnchorBounds(
    val boundsInWindow: Rect,
    val cornerRadius: Dp,
)

// On Phone close, the full-screen dialog slides downward off screen (M3 GM3_Dialogs_Guidelines_26);
// the Bottom FAB reveals cleanly in place once the sliding sheet clears the bottom-right corner.
internal fun composeFabVisibilityEnter(): EnterTransition =
    fadeIn(
        animationSpec =
            tween(
                durationMillis = 140,
                delayMillis = 90,
                easing = LinearOutSlowInEasing,
            ),
    ) +
        scaleIn(
            animationSpec =
                tween(
                    durationMillis = 170,
                    delayMillis = 90,
                    easing = M3EmphasizedDecelerateEasing,
                ),
            initialScale = 0.85f,
        )

// On Phone open, the overlay container immediately takes over at the FAB's exact bounds with a
// dissolving pen icon, so the underlying FAB hides quickly to avoid duplicate shadow/ghosting.
internal fun composeFabVisibilityExit(): ExitTransition =
    fadeOut(
        animationSpec =
            tween(
                durationMillis = 40,
                easing = LinearEasing,
            ),
    )

internal class FullScreenDialogOverlayHost {
    internal data class ActiveOverlay(
        val content: @Composable () -> Unit,
        val sharedBoundsKey: String?,
        val visibleState: MutableTransitionState<Boolean>,
        val dismissRequested: State<Boolean>,
        val inputFocusReady: State<Boolean>,
    )

    private data class FabAnchorEntry(
        val bounds: FabAnchorBounds,
        val token: Any,
    )

    private var activeOverlay: ActiveOverlay? by mutableStateOf(null)
    private val fabAnchors = mutableStateMapOf<String, FabAnchorEntry>()

    val overlayContent: (@Composable () -> Unit)?
        get() = activeOverlay?.content

    fun registerFabAnchor(
        key: String,
        boundsInWindow: Rect,
        cornerRadius: Dp,
        token: Any,
    ) {
        if (!boundsInWindow.isEmpty) {
            fabAnchors[key] =
                FabAnchorEntry(
                    bounds = FabAnchorBounds(boundsInWindow = boundsInWindow, cornerRadius = cornerRadius),
                    token = token,
                )
        }
    }

    fun clearFabAnchor(
        key: String,
        token: Any,
    ) {
        if (fabAnchors[key]?.token === token) {
            fabAnchors.remove(key)
        }
    }

    fun fabAnchor(key: String): FabAnchorBounds? = fabAnchors[key]?.bounds

    fun show(
        content: @Composable () -> Unit,
        sharedBoundsKey: String?,
        visibleState: MutableTransitionState<Boolean>,
        dismissRequested: State<Boolean>,
        inputFocusReady: State<Boolean>,
    ) {
        activeOverlay =
            ActiveOverlay(
                content = content,
                sharedBoundsKey = sharedBoundsKey,
                visibleState = visibleState,
                dismissRequested = dismissRequested,
                inputFocusReady = inputFocusReady,
            )
    }

    fun clearIfMatches(content: @Composable () -> Unit) {
        if (activeOverlay?.content === content) {
            activeOverlay = null
        }
    }

    fun isSharedBoundsActive(key: String): Boolean = activeOverlay?.sharedBoundsKey == key

    fun isSharedBoundsTargetVisible(key: String): Boolean = activeOverlay?.sharedBoundsKey == key && !isDismissing

    val isInputFocusReady: Boolean
        get() {
            val overlay = activeOverlay ?: return false
            if (isDismissing) return false
            return overlay.inputFocusReady.value
        }

    val isDismissing: Boolean
        get() {
            val overlay = activeOverlay ?: return false
            return overlay.dismissRequested.value || (overlay.visibleState.currentState && !overlay.visibleState.targetState)
        }
}

internal val LocalFullScreenDialogOverlayHost: ProvidableCompositionLocal<FullScreenDialogOverlayHost?> =
    compositionLocalOf { null }

@Composable
internal fun composeFabAnchorModifier(
    cornerRadius: Dp,
    key: String = COMPOSE_FAB_SHARED_KEY,
): Modifier {
    val overlayHost = LocalFullScreenDialogOverlayHost.current ?: return Modifier
    val registrationToken = remember { Any() }
    DisposableEffect(overlayHost, key, registrationToken) {
        onDispose {
            overlayHost.clearFabAnchor(key = key, token = registrationToken)
        }
    }
    return Modifier.onGloballyPositioned { coordinates ->
        if (coordinates.isAttached) {
            overlayHost.registerFabAnchor(
                key = key,
                boundsInWindow = coordinates.boundsInWindow(),
                cornerRadius = cornerRadius,
                token = registrationToken,
            )
        }
    }
}

internal fun composeFabContainerTransformMetadata(): Map<String, Any> =
    FullScreenDialogSceneStrategy.fullScreenDialog(sharedBoundsKey = COMPOSE_FAB_SHARED_KEY)

internal fun composeModalDialogMetadata(): Map<String, Any> = FullScreenDialogSceneStrategy.fullScreenDialog()
