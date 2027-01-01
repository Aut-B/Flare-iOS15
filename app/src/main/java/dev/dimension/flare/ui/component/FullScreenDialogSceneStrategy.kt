package dev.dimension.flare.ui.component

import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.scene.OverlayScene
import androidx.navigation3.scene.Scene
import androidx.navigation3.scene.SceneStrategy
import androidx.navigation3.scene.SceneStrategyScope
import androidx.navigationevent.NavigationEvent
import androidx.navigationevent.NavigationEventHandler
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import compose.icons.FontAwesomeIcons
import compose.icons.fontawesomeicons.Solid
import compose.icons.fontawesomeicons.solid.Pen
import dev.dimension.flare.ui.component.platform.LocalWindowSizeClass
import dev.dimension.flare.ui.component.platform.WindowSizeClass
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.sign
import androidx.compose.ui.graphics.lerp as lerpColor

// Official Android Predictive Back & Material 3 detaching full-screen surface specs:
// - Progress easing: CubicBezierEasing(0.1f, 0.1f, 0f, 1f)
// - Full-screen surface scale: 1.0 -> 0.90 with >= 8dp screen edge margin
// - Modal dialog scale: 1.0 -> 0.92
internal val FullScreenDialogPredictiveBackEasing = CubicBezierEasing(0.1f, 0.1f, 0f, 1f)
internal const val FULL_SCREEN_DIALOG_BACK_COMPACT_MIN_SCALE = 0.90f
internal const val FULL_SCREEN_DIALOG_BACK_EXPANDED_MIN_SCALE = 0.92f
internal val FullScreenDialogBackEdgeMargin = 8.dp
internal val FullScreenDialogBackFlatCornerRadius = 24.dp

@Immutable
internal data class PredictiveBackTransform(
    val scale: Float,
    val translationX: Float,
    val translationY: Float,
    val progress: Float,
)

private fun predictiveBackHorizontalDirection(swipeEdge: Int): Float =
    when (swipeEdge) {
        NavigationEvent.EDGE_LEFT -> 1f
        NavigationEvent.EDGE_RIGHT -> -1f
        else -> 0f
    }

private fun predictiveBackVerticalEase(
    deltaY: Float,
    containerHeight: Float,
): Float {
    val yRatio = (abs(deltaY) * 2f / containerHeight.coerceAtLeast(1f)).coerceIn(0f, 1f)
    return (1f - (1f - yRatio) * (1f - yRatio)) * sign(deltaY)
}

internal fun computeCompactPredictiveBackTransform(
    containerSize: Size,
    easedProgress: Float,
    swipeEdge: Int,
    deltaY: Float,
    marginPx: Float,
): PredictiveBackTransform {
    val clampedP = easedProgress.coerceIn(0f, 1f)
    // Allow subtle M3 Expressive cancel-spring overshoot on scale while keeping margins strictly bounded.
    val scale = lerp(1f, FULL_SCREEN_DIALOG_BACK_COMPACT_MIN_SCALE, easedProgress.coerceIn(-0.04f, 1f))
    val maxShiftX =
        ((containerSize.width * (1f - FULL_SCREEN_DIALOG_BACK_COMPACT_MIN_SCALE)) * 0.5f - marginPx)
            .coerceAtLeast(0f)
    val translationX = maxShiftX * clampedP * predictiveBackHorizontalDirection(swipeEdge)
    val maxShiftY =
        ((containerSize.height * (1f - scale).coerceAtLeast(0f)) * 0.5f - marginPx)
            .coerceAtLeast(0f)
    val translationY = maxShiftY * predictiveBackVerticalEase(deltaY, containerSize.height)
    return PredictiveBackTransform(
        scale = scale,
        translationX = translationX,
        translationY = translationY,
        progress = clampedP,
    )
}

internal fun computeExpandedPredictiveBackTransform(
    easedProgress: Float,
    swipeEdge: Int,
    deltaY: Float,
    maxShiftXPx: Float,
    maxShiftYPx: Float,
    downwardHintPx: Float,
    containerHeight: Float,
): PredictiveBackTransform {
    val clampedP = easedProgress.coerceIn(0f, 1f)
    val scale = lerp(1f, FULL_SCREEN_DIALOG_BACK_EXPANDED_MIN_SCALE, easedProgress.coerceIn(-0.04f, 1f))
    val translationX = maxShiftXPx * clampedP * predictiveBackHorizontalDirection(swipeEdge)
    val translationY =
        (downwardHintPx * clampedP) +
            (maxShiftYPx * clampedP * predictiveBackVerticalEase(deltaY, containerHeight))
    return PredictiveBackTransform(
        scale = scale,
        translationX = translationX,
        translationY = translationY,
        progress = clampedP,
    )
}

internal fun computePredictiveBackCornerRadii(
    fallbackCornerPx: Float,
    screenCorners: DisplayCornerRadii,
    progress: Float,
): DisplayCornerRadii {
    val p = progress.coerceIn(0f, 1f)
    val fallback = lerp(0f, fallbackCornerPx, (p / 0.25f).coerceIn(0f, 1f))
    return DisplayCornerRadii(
        topLeft = if (screenCorners.topLeft > 0f) screenCorners.topLeft else fallback,
        topRight = if (screenCorners.topRight > 0f) screenCorners.topRight else fallback,
        bottomRight = if (screenCorners.bottomRight > 0f) screenCorners.bottomRight else fallback,
        bottomLeft = if (screenCorners.bottomLeft > 0f) screenCorners.bottomLeft else fallback,
    )
}

private fun resolvePredictiveBackShape(
    size: Size,
    hasAllRoundedScreenCorners: Boolean,
    screenCornerShape: Shape,
    screenCorners: DisplayCornerRadii,
    fallbackCornerPx: Float,
    progress: Float,
): Shape =
    if (hasAllRoundedScreenCorners) {
        screenCornerShape
    } else {
        InsetRoundedRectShape(
            left = 0f,
            top = 0f,
            right = size.width,
            bottom = size.height,
            cornerRadii =
                computePredictiveBackCornerRadii(
                    fallbackCornerPx = fallbackCornerPx,
                    screenCorners = screenCorners,
                    progress = progress,
                ),
        )
    }

@Immutable
private data class CommittedBackSnapshot(
    val easedProgress: Float,
    val deltaY: Float,
    val swipeEdge: Int,
)

private class FullScreenDialogBackState {
    private var isDragging by mutableStateOf(false)
    private var isRebounding by mutableStateOf(false)
    private var previewSuppressedForGesture = false
    private var swipeEdge by mutableIntStateOf(NavigationEvent.EDGE_NONE)
    private var initialTouchY by mutableFloatStateOf(0f)
    private var deltaY by mutableFloatStateOf(0f)
    private var progressState by mutableFloatStateOf(0f)
    private var animationJob: Job? = null
    private var animationToken = 0

    // Snapshot captured synchronously at onBackCompleted so the dismiss animation continues
    // seamlessly from the live previewed scale/position without snapping back to full size.
    var committed: CommittedBackSnapshot? by mutableStateOf(null)
        private set

    val currentProgress: Float
        get() = committed?.easedProgress ?: progressState

    val currentSwipeEdge: Int
        get() = committed?.swipeEdge ?: swipeEdge

    val currentDeltaY: Float
        get() = committed?.deltaY ?: deltaY

    val isPreviewActive: Boolean
        get() = committed != null || isDragging || isRebounding || progressState > 0.001f

    fun onStart(
        event: NavigationEvent,
        allowPreview: Boolean,
    ) {
        cancelRunningAnimation()
        committed = null
        if (!allowPreview) {
            previewSuppressedForGesture = true
            isDragging = false
            progressState = 0f
            return
        }
        previewSuppressedForGesture = false
        isDragging = true
        swipeEdge = event.swipeEdge
        initialTouchY = event.touchY
        deltaY = 0f
        progressState = FullScreenDialogPredictiveBackEasing.transform(event.progress.coerceIn(0f, 1f))
    }

    fun onProgress(
        event: NavigationEvent,
        allowPreview: Boolean,
    ) {
        if (previewSuppressedForGesture) return
        if (!isDragging) {
            onStart(event, allowPreview)
            return
        }
        deltaY = event.touchY - initialTouchY
        progressState = FullScreenDialogPredictiveBackEasing.transform(event.progress.coerceIn(0f, 1f))
    }

    fun onCancel(
        scope: CoroutineScope,
        springSpec: AnimationSpec<Float>,
    ) {
        previewSuppressedForGesture = false
        if (!isDragging || committed != null) return
        val start = progressState
        isDragging = false
        launchRebound(scope = scope, springSpec = springSpec, start = start)
    }

    fun onCommit(
        scope: CoroutineScope,
        springSpec: AnimationSpec<Float>,
        isDismissing: () -> Boolean,
        onBack: () -> Unit,
    ) {
        val wasSuppressed = previewSuppressedForGesture
        previewSuppressedForGesture = false
        cancelRunningAnimation()
        val effectiveProgress =
            if (!wasSuppressed && (isDragging || progressState > 0.001f)) {
                progressState.coerceIn(0f, 1f)
            } else {
                0f
            }
        isDragging = false
        val snapshot =
            if (effectiveProgress > 0.001f) {
                CommittedBackSnapshot(
                    easedProgress = effectiveProgress,
                    deltaY = deltaY,
                    swipeEdge = swipeEdge,
                )
            } else {
                null
            }
        committed = snapshot
        progressState = snapshot?.easedProgress ?: 0f
        onBack()
        if (snapshot != null) {
            // Safety net: if onBack() did not remove the scene, spring back to full size
            // instead of leaving the surface frozen scaled down.
            launchRebound(
                scope = scope,
                springSpec = springSpec,
                start = snapshot.easedProgress,
                beforeAnimate = {
                    repeat(3) { withFrameNanos { } }
                    if (isDismissing()) {
                        false
                    } else {
                        committed = null
                        true
                    }
                },
            )
        }
    }

    fun reset() {
        cancelRunningAnimation()
        previewSuppressedForGesture = false
        isDragging = false
        committed = null
        progressState = 0f
        deltaY = 0f
        swipeEdge = NavigationEvent.EDGE_NONE
    }

    private fun cancelRunningAnimation() {
        animationToken++
        animationJob?.cancel()
        animationJob = null
        isRebounding = false
    }

    private fun launchRebound(
        scope: CoroutineScope,
        springSpec: AnimationSpec<Float>,
        start: Float,
        beforeAnimate: (suspend () -> Boolean)? = null,
    ) {
        cancelRunningAnimation()
        if (start <= 0.001f) {
            progressState = 0f
            return
        }
        val token = ++animationToken
        if (beforeAnimate == null) {
            isRebounding = true
        }
        animationJob =
            scope.launch {
                try {
                    if (beforeAnimate != null && !beforeAnimate()) return@launch
                    if (animationToken != token) return@launch
                    isRebounding = true
                    animate(
                        initialValue = start,
                        targetValue = 0f,
                        animationSpec = springSpec,
                    ) { value, _ ->
                        if (animationToken == token) {
                            progressState = value
                        }
                    }
                    if (animationToken == token) {
                        progressState = 0f
                    }
                } finally {
                    if (animationToken == token) {
                        isRebounding = false
                        animationJob = null
                    }
                }
            }
    }
}

@Composable
private fun FullScreenDialogPredictiveBackHandler(
    backState: FullScreenDialogBackState,
    isBackEnabled: Boolean,
    isPreviewAllowed: () -> Boolean,
    isDismissing: () -> Boolean,
    onBack: () -> Unit,
) {
    val dispatcher = LocalNavigationEventDispatcherOwner.current?.navigationEventDispatcher ?: return
    val scope = rememberCoroutineScope()
    val cancelSpringSpec = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    val currentBackState by rememberUpdatedState(backState)
    val currentIsPreviewAllowed by rememberUpdatedState(isPreviewAllowed)
    val currentIsDismissing by rememberUpdatedState(isDismissing)
    val currentOnBack by rememberUpdatedState(onBack)
    val currentCancelSpringSpec by rememberUpdatedState(cancelSpringSpec)

    val handler =
        remember(dispatcher) {
            object : NavigationEventHandler<NavigationEventInfo>(
                initialInfo = NavigationEventInfo.None,
                isBackEnabled = isBackEnabled,
            ) {
                override fun onBackStarted(event: NavigationEvent) {
                    currentBackState.onStart(
                        event = event,
                        allowPreview = currentIsPreviewAllowed(),
                    )
                }

                override fun onBackProgressed(event: NavigationEvent) {
                    currentBackState.onProgress(
                        event = event,
                        allowPreview = currentIsPreviewAllowed(),
                    )
                }

                override fun onBackCancelled() {
                    currentBackState.onCancel(
                        scope = scope,
                        springSpec = currentCancelSpringSpec,
                    )
                }

                override fun onBackCompleted() {
                    currentBackState.onCommit(
                        scope = scope,
                        springSpec = currentCancelSpringSpec,
                        isDismissing = currentIsDismissing,
                        onBack = currentOnBack,
                    )
                }
            }
        }

    SideEffect {
        handler.isBackEnabled = isBackEnabled
    }

    DisposableEffect(dispatcher, handler) {
        dispatcher.addHandler(handler)
        onDispose {
            handler.remove()
        }
    }
}

internal data class FullScreenDialogProperties(
    val sharedBoundsKey: String? = null,
)

private data class InsetRoundedRectShape(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val cornerRadii: DisplayCornerRadii,
) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline {
        val clampedRight = right.coerceAtLeast(left)
        val clampedBottom = bottom.coerceAtLeast(top)
        val maxRadius = (minOf(clampedRight - left, clampedBottom - top) * 0.5f).coerceAtLeast(0f)

        fun safeCorner(radius: Float): CornerRadius {
            val clamped = radius.coerceIn(0f, maxRadius)
            return CornerRadius(clamped, clamped)
        }

        return Outline.Rounded(
            RoundRect(
                left = left,
                top = top,
                right = clampedRight,
                bottom = clampedBottom,
                topLeftCornerRadius = safeCorner(cornerRadii.topLeft),
                topRightCornerRadius = safeCorner(cornerRadii.topRight),
                bottomRightCornerRadius = safeCorner(cornerRadii.bottomRight),
                bottomLeftCornerRadius = safeCorner(cornerRadii.bottomLeft),
            ),
        )
    }
}

internal fun computeFabExpandCornerRadii(
    fabCornerPx: Float,
    midFlightCornerPx: Float,
    screenCorners: DisplayCornerRadii,
    progress: Float,
): DisplayCornerRadii {
    val p = progress.coerceIn(0f, 1f)

    fun resolveCorner(targetPx: Float): Float =
        if (targetPx > 0f) {
            lerp(fabCornerPx, targetPx, p)
        } else {
            val midCorner = minOf(fabCornerPx, midFlightCornerPx)
            if (p <= 0.55f) {
                lerp(fabCornerPx, midCorner, p / 0.55f)
            } else {
                lerp(midCorner, 0f, ((p - 0.55f) / 0.45f).coerceIn(0f, 1f))
            }
        }

    return DisplayCornerRadii(
        topLeft = resolveCorner(screenCorners.topLeft),
        topRight = resolveCorner(screenCorners.topRight),
        bottomRight = resolveCorner(screenCorners.bottomRight),
        bottomLeft = resolveCorner(screenCorners.bottomLeft),
    )
}

internal fun computeDismissCornerRadii(
    fallbackTopCornerPx: Float,
    screenCorners: DisplayCornerRadii,
    detachProgress: Float,
): DisplayCornerRadii {
    val detachT = detachProgress.coerceIn(0f, 1f)
    val fallbackTop = lerp(0f, fallbackTopCornerPx, detachT)
    return DisplayCornerRadii(
        topLeft = if (screenCorners.topLeft > 0f) screenCorners.topLeft else fallbackTop,
        topRight = if (screenCorners.topRight > 0f) screenCorners.topRight else fallbackTop,
        bottomRight = screenCorners.bottomRight,
        bottomLeft = screenCorners.bottomLeft,
    )
}

private fun computeFabRevealRect(
    anchor: FabAnchorBounds,
    overlayOrigin: Offset,
    containerSize: Size,
    progress: Float,
): Rect {
    val fabLeft = (anchor.boundsInWindow.left - overlayOrigin.x).coerceIn(0f, containerSize.width)
    val fabTop = (anchor.boundsInWindow.top - overlayOrigin.y).coerceIn(0f, containerSize.height)
    val fabRight = (anchor.boundsInWindow.right - overlayOrigin.x).coerceIn(fabLeft, containerSize.width)
    val fabBottom = (anchor.boundsInWindow.bottom - overlayOrigin.y).coerceIn(fabTop, containerSize.height)
    val p = progress.coerceIn(0f, 1f)
    return Rect(
        left = lerp(fabLeft, 0f, p),
        top = lerp(fabTop, 0f, p),
        right = lerp(fabRight, containerSize.width, p),
        bottom = lerp(fabBottom, containerSize.height, p),
    )
}

private class FullScreenDialogScene<T : Any>(
    override val key: Any,
    override val previousEntries: List<NavEntry<T>>,
    override val overlaidEntries: List<NavEntry<T>>,
    private val entry: NavEntry<T>,
    private val properties: FullScreenDialogProperties,
    private val onBack: () -> Unit,
) : OverlayScene<T> {
    override val entries: List<NavEntry<T>> = listOf(entry)

    // Instance-unique token (reference equality) so rapid re-entry of a structurally equal scene
    // does not reuse effects or state from a dismissing scene in the same overlay slot.
    private val sceneIdentity = Any()

    // Start closed on frame 0 so cold composition of ComposeScreen finishes before the
    // M3 Emphasized enter clock begins (prevents skipping the FAB takeoff frames).
    private val visibleState = MutableTransitionState(false)
    private val dismissRequestedState = mutableStateOf(false)
    private val inputFocusReadyState = mutableStateOf(false)
    private var isOverlayAttached by mutableStateOf(false)
    private val backState = FullScreenDialogBackState()

    override val content: @Composable (() -> Unit) = {
        val overlayHost = LocalFullScreenDialogOverlayHost.current
        // Capture the triggering FAB's window bounds once before it hides on open.
        val capturedFabAnchor =
            remember(sceneIdentity, overlayHost, properties.sharedBoundsKey) {
                properties.sharedBoundsKey?.let { overlayHost?.fabAnchor(it) }
            }
        val overlayComposable: @Composable () -> Unit =
            remember(sceneIdentity, capturedFabAnchor) {
                {
                    DisposableEffect(sceneIdentity) {
                        isOverlayAttached = true
                        onDispose {
                            isOverlayAttached = false
                        }
                    }
                    LaunchedEffect(sceneIdentity) {
                        withFrameNanos { }
                        if (!dismissRequestedState.value) {
                            visibleState.targetState = true
                        }
                    }

                    val isCompact = LocalWindowSizeClass.current == WindowSizeClass.Compact
                    val isDark = MaterialTheme.colorScheme.isDarkComposeSurface()
                    val isDismissing = dismissRequestedState.value || (visibleState.currentState && !visibleState.targetState)
                    val hasCompactFabReveal = isCompact && capturedFabAnchor != null
                    val density = LocalDensity.current
                    var overlayOrigin by remember { mutableStateOf(Offset.Zero) }
                    val scrimTargetAlpha =
                        when {
                            isCompact && isDark -> 0.40f
                            isCompact -> 0.28f
                            isDark -> 0.56f
                            else -> 0.36f
                        }

                    val dialogTransition = rememberTransition(visibleState, label = "FullScreenDialogOverlay")
                    val scrimAlpha by dialogTransition.animateFloat(
                        transitionSpec = {
                            if (targetState) {
                                tween(durationMillis = 200, easing = LinearOutSlowInEasing)
                            } else {
                                tween(durationMillis = 180, easing = FastOutLinearInEasing)
                            }
                        },
                        label = "FullScreenDialogScrimAlpha",
                    ) { visible ->
                        if (visible) scrimTargetAlpha else 0f
                    }
                    // Compact:
                    // - Open from FAB (M3 Emphasized container transform + GM3_Dialogs_Guidelines_25):
                    //   450ms two-segment Emphasized S-curve (gentle takeoff -> fast sweep -> long settle).
                    // - Open without FAB: 320ms Emphasized Decelerate slide-up.
                    // - Close (M3 GM3_Dialogs_Guidelines_26): 240ms Emphasized Accelerate downward slide-out.
                    // Expanded / Medium (M3 GM3_Dialogs_Guidelines_37):
                    // - Open: 280ms Emphasized Decelerate vertical top-down unmask.
                    // - Close: 200ms Emphasized Accelerate vertical collapse.
                    val motionProgress by dialogTransition.animateFloat(
                        transitionSpec = {
                            when {
                                isCompact && targetState -> {
                                    tween(
                                        durationMillis = if (hasCompactFabReveal) 450 else 320,
                                        easing =
                                            if (hasCompactFabReveal) {
                                                M3EmphasizedEasing
                                            } else {
                                                M3EmphasizedDecelerateEasing
                                            },
                                    )
                                }

                                isCompact -> {
                                    tween(
                                        durationMillis = 240,
                                        easing = M3EmphasizedAccelerateEasing,
                                    )
                                }

                                targetState -> {
                                    tween(
                                        durationMillis = 280,
                                        easing = M3EmphasizedDecelerateEasing,
                                    )
                                }

                                else -> {
                                    tween(
                                        durationMillis = 200,
                                        easing = M3EmphasizedAccelerateEasing,
                                    )
                                }
                            }
                        },
                        label = "FullScreenDialogMotionProgress",
                    ) { visible ->
                        if (visible) 1f else 0f
                    }
                    // Clean fades (M3 Applying Transitions):
                    // 1) Outgoing FAB pen icon dissolves cleanly during takeoff (0..65ms).
                    // 2) Incoming Compose content fades in strictly after icon disappears (70..230ms).
                    // 3) Container background blends primaryContainer -> targetSurface across mid-sweep (65..250ms).
                    val fabIconFadeAlpha by dialogTransition.animateFloat(
                        transitionSpec = {
                            if (targetState) {
                                tween(
                                    durationMillis = 65,
                                    easing = FastOutLinearInEasing,
                                )
                            } else {
                                snap()
                            }
                        },
                        label = "FullScreenDialogFabIconAlpha",
                    ) { visible ->
                        if (visible) 0f else 1f
                    }
                    val fabRevealContentAlpha by dialogTransition.animateFloat(
                        transitionSpec = {
                            if (targetState) {
                                tween(
                                    durationMillis = 160,
                                    delayMillis = 70,
                                    easing = LinearOutSlowInEasing,
                                )
                            } else {
                                snap()
                            }
                        },
                        label = "FullScreenDialogFabContentAlpha",
                    ) { visible ->
                        if (visible) 1f else 0f
                    }
                    LaunchedEffect(sceneIdentity, hasCompactFabReveal, dismissRequestedState.value) {
                        if (dismissRequestedState.value || inputFocusReadyState.value) return@LaunchedEffect
                        if (hasCompactFabReveal) {
                            // Wait past the 0..70ms FAB takeoff & pen-icon dissolve so IME IPC
                            // doesn't drop takeoff frames, then let the keyboard rise in parallel
                            // with the rest of the 450ms M3 Emphasized container transform.
                            snapshotFlow {
                                dismissRequestedState.value ||
                                    (visibleState.targetState && (fabRevealContentAlpha > 0f || visibleState.isIdle))
                            }.first { it }
                        } else {
                            // Wait for frame 0 cold composition to settle and the enter transition
                            // clock to kick off, then open the keyboard in lockstep with the dialog.
                            snapshotFlow {
                                dismissRequestedState.value || visibleState.targetState
                            }.first { it }
                            if (!dismissRequestedState.value) {
                                withFrameNanos { }
                            }
                        }
                        if (!dismissRequestedState.value) {
                            inputFocusReadyState.value = true
                        }
                    }
                    val fabSurfaceBlend by dialogTransition.animateFloat(
                        transitionSpec = {
                            if (targetState) {
                                tween(
                                    durationMillis = 185,
                                    delayMillis = 65,
                                    easing = FastOutSlowInEasing,
                                )
                            } else {
                                snap()
                            }
                        },
                        label = "FullScreenDialogFabSurfaceBlend",
                    ) { visible ->
                        if (visible) 1f else 0f
                    }
                    val modalFadeAlpha by dialogTransition.animateFloat(
                        transitionSpec = {
                            if (targetState) {
                                tween(
                                    durationMillis = if (isCompact) 160 else 120,
                                    easing = LinearOutSlowInEasing,
                                )
                            } else {
                                tween(
                                    durationMillis = 140,
                                    easing = FastOutLinearInEasing,
                                )
                            }
                        },
                        label = "FullScreenDialogModalAlpha",
                    ) { visible ->
                        if (visible) 1f else 0f
                    }

                    val targetSurfaceColor = adaptiveComposeContainerColor(isDialog = !isCompact)
                    val fabContainerColor = MaterialTheme.colorScheme.primaryContainer
                    val fabIconColor = MaterialTheme.colorScheme.onPrimaryContainer
                    val scrimColor = MaterialTheme.colorScheme.scrim
                    val dialogOutlineColor =
                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (isDark) 0.38f else 0.25f)
                    FullScreenDialogPredictiveBackHandler(
                        backState = backState,
                        isBackEnabled = !isDismissing,
                        isPreviewAllowed = {
                            visibleState.currentState &&
                                visibleState.targetState &&
                                !dismissRequestedState.value
                        },
                        isDismissing = {
                            dismissRequestedState.value ||
                                (visibleState.currentState && !visibleState.targetState)
                        },
                        onBack = onBack,
                    )

                    Box(
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .onGloballyPositioned { coordinates ->
                                    if (coordinates.isAttached) {
                                        overlayOrigin = coordinates.positionInWindow()
                                    }
                                }.semantics(mergeDescendants = false) {
                                    isTraversalGroup = true
                                },
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier =
                                Modifier
                                    .matchParentSize()
                                    .drawBehind {
                                        val backFactor =
                                            when {
                                                isDismissing -> {
                                                    backState.committed?.easedProgress ?: 0f
                                                }

                                                visibleState.currentState && backState.isPreviewActive -> {
                                                    backState.currentProgress.coerceIn(0f, 1f)
                                                }

                                                else -> {
                                                    0f
                                                }
                                            }
                                        val scrimMultiplier =
                                            if (isCompact) {
                                                lerp(1f, 0.35f, backFactor)
                                            } else {
                                                lerp(1f, 0.45f, backFactor)
                                            }
                                        val effectiveAlpha = (scrimAlpha * scrimMultiplier).coerceIn(0f, 1f)
                                        if (effectiveAlpha > 0.001f) {
                                            drawRect(scrimColor.copy(alpha = effectiveAlpha))
                                        }
                                    }.clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null,
                                        onClick = {},
                                    ).clearAndSetSemantics {},
                        )

                        if (isCompact) {
                            val isFabExpanding = hasCompactFabReveal && !isDismissing && motionProgress < 0.999f
                            val screenCorners = LocalDisplayCornerRadii.current ?: rememberDisplayCornerRadii()
                            val screenCornerShape =
                                remember(screenCorners, density) {
                                    screenCorners.toShape(density)
                                }
                            val hasAllRoundedScreenCorners =
                                screenCorners.topLeft > 0f &&
                                    screenCorners.topRight > 0f &&
                                    screenCorners.bottomRight > 0f &&
                                    screenCorners.bottomLeft > 0f
                            val fabCornerPx =
                                with(density) { (capturedFabAnchor?.cornerRadius ?: 28.dp).toPx() }
                            val midFlightCornerPx = with(density) { 24.dp.toPx() }
                            val fabShadowElevationPx = with(density) { 8.dp.toPx() }
                            val dismissTopCornerPx = with(density) { 20.dp.toPx() }
                            val dismissShadowElevationPx = with(density) { 10.dp.toPx() }
                            val backMarginPx = with(density) { FullScreenDialogBackEdgeMargin.toPx() }
                            val backFlatCornerPx = with(density) { FullScreenDialogBackFlatCornerRadius.toPx() }
                            Box(
                                modifier =
                                    Modifier
                                        .fillMaxSize()
                                        .graphicsLayer {
                                            val p = motionProgress.coerceIn(0f, 1f)
                                            val isModalOpening = !hasCompactFabReveal && !isDismissing && p < 0.999f
                                            when {
                                                // Official M3 close (GM3_Dialogs_Guidelines_26): slide cleanly downward off screen
                                                // aligned to physical display corners (or seamlessly continuing from predictive back).
                                                isDismissing -> {
                                                    val dismissProgress = (1f - p).coerceIn(0f, 1f)
                                                    val committed = backState.committed
                                                    if (committed != null) {
                                                        val start =
                                                            computeCompactPredictiveBackTransform(
                                                                containerSize = size,
                                                                easedProgress = committed.easedProgress,
                                                                swipeEdge = committed.swipeEdge,
                                                                deltaY = committed.deltaY,
                                                                marginPx = backMarginPx,
                                                            )
                                                        val exitScale = lerp(start.scale, start.scale * 0.92f, dismissProgress)
                                                        scaleX = exitScale
                                                        scaleY = exitScale
                                                        translationX = start.translationX
                                                        translationY = start.translationY + dismissProgress * size.height
                                                        alpha = lerp(1f, 0.85f, dismissProgress)
                                                        shadowElevation = dismissShadowElevationPx
                                                        shape =
                                                            resolvePredictiveBackShape(
                                                                size = size,
                                                                hasAllRoundedScreenCorners = hasAllRoundedScreenCorners,
                                                                screenCornerShape = screenCornerShape,
                                                                screenCorners = screenCorners,
                                                                fallbackCornerPx = backFlatCornerPx,
                                                                progress = committed.easedProgress,
                                                            )
                                                        clip = true
                                                    } else {
                                                        val detachT = (dismissProgress / 0.20f).coerceIn(0f, 1f)
                                                        scaleX = 1f
                                                        scaleY = 1f
                                                        translationX = 0f
                                                        translationY = dismissProgress * size.height
                                                        alpha = 1f
                                                        shadowElevation = lerp(0f, dismissShadowElevationPx, detachT)
                                                        shape =
                                                            if (screenCorners.topLeft > 0f && screenCorners.topRight > 0f) {
                                                                screenCornerShape
                                                            } else {
                                                                InsetRoundedRectShape(
                                                                    left = 0f,
                                                                    top = 0f,
                                                                    right = size.width,
                                                                    bottom = size.height,
                                                                    cornerRadii =
                                                                        computeDismissCornerRadii(
                                                                            fallbackTopCornerPx = dismissTopCornerPx,
                                                                            screenCorners = screenCorners,
                                                                            detachProgress = detachT,
                                                                        ),
                                                                )
                                                            }
                                                        clip = true
                                                    }
                                                }

                                                isFabExpanding -> {
                                                    val revealRect =
                                                        computeFabRevealRect(
                                                            anchor = capturedFabAnchor,
                                                            overlayOrigin = overlayOrigin,
                                                            containerSize = size,
                                                            progress = p,
                                                        )
                                                    val corners =
                                                        computeFabExpandCornerRadii(
                                                            fabCornerPx = fabCornerPx,
                                                            midFlightCornerPx = midFlightCornerPx,
                                                            screenCorners = screenCorners,
                                                            progress = p,
                                                        )
                                                    val shadowFadeT = ((p - 0.70f) / 0.30f).coerceIn(0f, 1f)
                                                    scaleX = 1f
                                                    scaleY = 1f
                                                    translationX = 0f
                                                    translationY = 0f
                                                    alpha = 1f
                                                    shadowElevation = lerp(fabShadowElevationPx, 0f, shadowFadeT)
                                                    shape =
                                                        InsetRoundedRectShape(
                                                            left = revealRect.left,
                                                            top = revealRect.top,
                                                            right = revealRect.right,
                                                            bottom = revealRect.bottom,
                                                            cornerRadii = corners,
                                                        )
                                                    clip = true
                                                }

                                                // Non-FAB full-screen modal open (Reply / Quote / Draft): clean vertical slide-up + fade
                                                // aligned to physical display corners while in motion.
                                                isModalOpening -> {
                                                    scaleX = 1f
                                                    scaleY = 1f
                                                    translationX = 0f
                                                    translationY = (1f - p) * (size.height * 0.12f)
                                                    alpha = modalFadeAlpha
                                                    if (screenCorners.hasAnyRadius) {
                                                        shape = screenCornerShape
                                                        clip = true
                                                    } else {
                                                        shape = RectangleShape
                                                        clip = false
                                                    }
                                                    shadowElevation = 0f
                                                }

                                                // Official Android Predictive Back / M3 Expressive detaching full-screen preview.
                                                backState.isPreviewActive -> {
                                                    val preview =
                                                        computeCompactPredictiveBackTransform(
                                                            containerSize = size,
                                                            easedProgress = backState.currentProgress,
                                                            swipeEdge = backState.currentSwipeEdge,
                                                            deltaY = backState.currentDeltaY,
                                                            marginPx = backMarginPx,
                                                        )
                                                    scaleX = preview.scale
                                                    scaleY = preview.scale
                                                    translationX = preview.translationX
                                                    translationY = preview.translationY
                                                    alpha = 1f
                                                    shadowElevation =
                                                        lerp(
                                                            0f,
                                                            dismissShadowElevationPx,
                                                            (preview.progress / 0.20f).coerceIn(0f, 1f),
                                                        )
                                                    shape =
                                                        resolvePredictiveBackShape(
                                                            size = size,
                                                            hasAllRoundedScreenCorners = hasAllRoundedScreenCorners,
                                                            screenCornerShape = screenCornerShape,
                                                            screenCorners = screenCorners,
                                                            fallbackCornerPx = backFlatCornerPx,
                                                            progress = preview.progress,
                                                        )
                                                    clip = true
                                                }

                                                else -> {
                                                    scaleX = 1f
                                                    scaleY = 1f
                                                    translationX = 0f
                                                    translationY = 0f
                                                    alpha = 1f
                                                    shape = RectangleShape
                                                    clip = false
                                                    shadowElevation = 0f
                                                }
                                            }
                                        }.drawBehind {
                                            if (isFabExpanding) {
                                                drawRect(
                                                    color =
                                                        lerpColor(
                                                            fabContainerColor,
                                                            targetSurfaceColor,
                                                            fabSurfaceBlend.coerceIn(0f, 1f),
                                                        ),
                                                )
                                            }
                                        },
                            ) {
                                Box(
                                    modifier =
                                        Modifier
                                            .fillMaxSize()
                                            .graphicsLayer {
                                                if (isFabExpanding) {
                                                    val revealRect =
                                                        computeFabRevealRect(
                                                            anchor = capturedFabAnchor,
                                                            overlayOrigin = overlayOrigin,
                                                            containerSize = size,
                                                            progress = motionProgress,
                                                        )
                                                    val widthFraction =
                                                        if (size.width > 0f) {
                                                            (revealRect.width / size.width).coerceIn(0.84f, 1f)
                                                        } else {
                                                            1f
                                                        }
                                                    transformOrigin = TransformOrigin(0f, 0f)
                                                    scaleX = widthFraction
                                                    scaleY = widthFraction
                                                    translationX = revealRect.left
                                                    translationY = revealRect.top
                                                    alpha = fabRevealContentAlpha.coerceIn(0f, 1f)
                                                } else {
                                                    transformOrigin = TransformOrigin.Center
                                                    scaleX = 1f
                                                    scaleY = 1f
                                                    translationX = 0f
                                                    translationY = 0f
                                                    alpha = 1f
                                                }
                                            },
                                ) {
                                    entry.Content()
                                }
                                // Dissolve the FAB's pen icon inside the launching container bounds before content fades in.
                                if (isFabExpanding && fabIconFadeAlpha > 0.01f) {
                                    val anchor = capturedFabAnchor
                                    val fabWidthDp =
                                        with(density) {
                                            anchor.boundsInWindow.width
                                                .coerceAtLeast(1f)
                                                .toDp()
                                        }
                                    val fabHeightDp =
                                        with(density) {
                                            anchor.boundsInWindow.height
                                                .coerceAtLeast(1f)
                                                .toDp()
                                        }
                                    Box(
                                        modifier =
                                            Modifier
                                                .size(width = fabWidthDp, height = fabHeightDp)
                                                .graphicsLayer {
                                                    val p = motionProgress.coerceIn(0f, 1f)
                                                    val fabLeft = anchor.boundsInWindow.left - overlayOrigin.x
                                                    val fabTop = anchor.boundsInWindow.top - overlayOrigin.y
                                                    translationX = lerp(fabLeft, 0f, p * 0.25f)
                                                    translationY = lerp(fabTop, 0f, p * 0.25f)
                                                    alpha = fabIconFadeAlpha.coerceIn(0f, 1f)
                                                },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            imageVector = FontAwesomeIcons.Solid.Pen,
                                            contentDescription = null,
                                            tint = fabIconColor,
                                            modifier = Modifier.size(20.dp),
                                        )
                                    }
                                }
                            }
                        } else {
                            // Official M3 basic modal dialog enter/exit (GM3_Dialogs_Guidelines_37):
                            // 1:1 full-width vertical unmask from top with 28dp rounded corners and crisp fade,
                            // plus M3 Expressive predictive back scale/nudge preview and seamless exit.
                            val dialogCornerPx = with(density) { 28.dp.toPx() }
                            val dialogTravelPx = with(density) { 20.dp.toPx() }
                            val dialogBackShiftXPx = with(density) { 12.dp.toPx() }
                            val dialogBackShiftYPx = with(density) { 12.dp.toPx() }
                            val dialogBackDownwardHintPx = with(density) { 8.dp.toPx() }
                            val borderStrokePx = with(density) { 1.dp.toPx() }
                            Box(
                                modifier =
                                    Modifier
                                        .safeDrawingPadding()
                                        .imePadding()
                                        .padding(24.dp)
                                        .graphicsLayer {
                                            val p = motionProgress.coerceIn(0f, 1f)
                                            val committed = backState.committed
                                            when {
                                                isDismissing && committed != null -> {
                                                    val dismissProgress = (1f - p).coerceIn(0f, 1f)
                                                    val start =
                                                        computeExpandedPredictiveBackTransform(
                                                            easedProgress = committed.easedProgress,
                                                            swipeEdge = committed.swipeEdge,
                                                            deltaY = committed.deltaY,
                                                            maxShiftXPx = dialogBackShiftXPx,
                                                            maxShiftYPx = dialogBackShiftYPx,
                                                            downwardHintPx = dialogBackDownwardHintPx,
                                                            containerHeight = size.height,
                                                        )
                                                    val exitScale = lerp(start.scale, 0.86f, dismissProgress)
                                                    scaleX = exitScale
                                                    scaleY = exitScale
                                                    translationX = start.translationX
                                                    translationY = start.translationY + dismissProgress * dialogTravelPx
                                                    alpha = modalFadeAlpha.coerceIn(0f, 1f)
                                                }

                                                !isDismissing && p >= 0.999f && backState.isPreviewActive -> {
                                                    val preview =
                                                        computeExpandedPredictiveBackTransform(
                                                            easedProgress = backState.currentProgress,
                                                            swipeEdge = backState.currentSwipeEdge,
                                                            deltaY = backState.currentDeltaY,
                                                            maxShiftXPx = dialogBackShiftXPx,
                                                            maxShiftYPx = dialogBackShiftYPx,
                                                            downwardHintPx = dialogBackDownwardHintPx,
                                                            containerHeight = size.height,
                                                        )
                                                    scaleX = preview.scale
                                                    scaleY = preview.scale
                                                    translationX = preview.translationX
                                                    translationY = preview.translationY
                                                    alpha = 1f
                                                }

                                                else -> {
                                                    scaleX = 1f
                                                    scaleY = 1f
                                                    translationX = 0f
                                                    translationY = -dialogTravelPx * (1f - p)
                                                    alpha = modalFadeAlpha.coerceIn(0f, 1f)
                                                }
                                            }
                                        }.drawWithCache {
                                            val revealPath = Path()
                                            onDrawWithContent {
                                                val p = motionProgress.coerceIn(0f, 1f)
                                                if (p < 0.999f && !(isDismissing && backState.committed != null)) {
                                                    val revealHeight = (size.height * lerp(0.28f, 1f, p)).coerceAtLeast(dialogCornerPx * 2f)
                                                    val clampedHeight = revealHeight.coerceAtMost(size.height)
                                                    revealPath.reset()
                                                    revealPath.addRoundRect(
                                                        RoundRect(
                                                            left = 0f,
                                                            top = 0f,
                                                            right = size.width,
                                                            bottom = clampedHeight,
                                                            cornerRadius = CornerRadius(dialogCornerPx, dialogCornerPx),
                                                        ),
                                                    )
                                                    clipPath(revealPath) {
                                                        this@onDrawWithContent.drawContent()
                                                    }
                                                    drawPath(
                                                        path = revealPath,
                                                        color = dialogOutlineColor,
                                                        style = Stroke(width = borderStrokePx),
                                                    )
                                                } else {
                                                    drawContent()
                                                }
                                            }
                                        },
                            ) {
                                entry.Content()
                            }
                        }
                    }
                }
            }
        if (overlayHost != null) {
            DisposableEffect(overlayHost, overlayComposable) {
                overlayHost.show(
                    content = overlayComposable,
                    sharedBoundsKey = properties.sharedBoundsKey,
                    visibleState = visibleState,
                    dismissRequested = dismissRequestedState,
                    inputFocusReady = inputFocusReadyState,
                )
                onDispose {
                    overlayHost.clearIfMatches(overlayComposable)
                }
            }
        } else {
            overlayComposable()
        }
    }

    override suspend fun onRemove() {
        dismissRequestedState.value = true
        visibleState.targetState = false
        if (!isOverlayAttached) return
        try {
            snapshotFlow {
                !isOverlayAttached || (visibleState.isIdle && !visibleState.currentState)
            }.first { it }
        } catch (e: CancellationException) {
            // NavDisplay cancels onRemove() when the same overlay scene is rapidly re-added
            // before exit completes; restore the reused scene so it animates cleanly back open.
            if (isOverlayAttached) {
                dismissRequestedState.value = false
                backState.reset()
                visibleState.targetState = true
            }
            throw e
        }
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other == null || this::class != other::class) return false

        other as FullScreenDialogScene<*>

        return key == other.key &&
            previousEntries.map { it.contentKey } == other.previousEntries.map { it.contentKey } &&
            overlaidEntries.map { it.contentKey } == other.overlaidEntries.map { it.contentKey } &&
            entry.contentKey == other.entry.contentKey &&
            properties == other.properties
    }

    override fun hashCode(): Int {
        var result = key.hashCode()
        result = 31 * result + previousEntries.map { it.contentKey }.hashCode()
        result = 31 * result + overlaidEntries.map { it.contentKey }.hashCode()
        result = 31 * result + entry.contentKey.hashCode()
        result = 31 * result + properties.hashCode()
        return result
    }
}

@Composable
internal fun <T : Any> rememberFullScreenDialogSceneStrategy(): FullScreenDialogSceneStrategy<T> =
    remember {
        FullScreenDialogSceneStrategy()
    }

internal class FullScreenDialogSceneStrategy<T : Any> : SceneStrategy<T> {
    override fun SceneStrategyScope<T>.calculateScene(entries: List<NavEntry<T>>): Scene<T>? {
        if (entries.size <= 1) return null
        val lastEntry = entries.lastOrNull() ?: return null
        val properties = lastEntry.metadata[FULL_SCREEN_DIALOG_KEY] as? FullScreenDialogProperties ?: return null
        val underlyingEntries = entries.dropLast(1)
        return FullScreenDialogScene(
            key = lastEntry.contentKey,
            previousEntries = underlyingEntries,
            overlaidEntries = underlyingEntries,
            entry = lastEntry,
            properties = properties,
            onBack = onBack,
        )
    }

    companion object {
        internal const val FULL_SCREEN_DIALOG_KEY = "full_screen_dialog"

        fun fullScreenDialog(sharedBoundsKey: String? = null): Map<String, Any> =
            mapOf(
                FULL_SCREEN_DIALOG_KEY to FullScreenDialogProperties(sharedBoundsKey = sharedBoundsKey),
            )
    }
}
