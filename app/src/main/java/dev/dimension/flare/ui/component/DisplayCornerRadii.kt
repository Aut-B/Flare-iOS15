package dev.dimension.flare.ui.component

import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.shape.AbsoluteRoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Density
import androidx.core.app.MultiWindowModeChangedInfo
import androidx.core.util.Consumer
import androidx.core.view.RoundedCornerCompat
import androidx.core.view.ViewCompat

@Immutable
internal data class DisplayCornerRadii(
    val topLeft: Float = 0f,
    val topRight: Float = 0f,
    val bottomRight: Float = 0f,
    val bottomLeft: Float = 0f,
) {
    val hasAnyRadius: Boolean
        get() = topLeft > 0f || topRight > 0f || bottomRight > 0f || bottomLeft > 0f

    fun toShape(density: Density): Shape =
        with(density) {
            AbsoluteRoundedCornerShape(
                topLeft = topLeft.toDp(),
                topRight = topRight.toDp(),
                bottomRight = bottomRight.toDp(),
                bottomLeft = bottomLeft.toDp(),
            )
        }

    companion object {
        val Zero = DisplayCornerRadii()
    }
}

internal val LocalDisplayCornerRadii: ProvidableCompositionLocal<DisplayCornerRadii?> =
    compositionLocalOf { null }

@Composable
internal fun rememberIsInMultiWindowMode(): Boolean {
    val activity = LocalActivity.current as? ComponentActivity
    var isInMultiWindowMode by remember(activity) { mutableStateOf(activity?.isInMultiWindowMode == true) }

    DisposableEffect(activity) {
        val listener = Consumer<MultiWindowModeChangedInfo> { isInMultiWindowMode = it.isInMultiWindowMode }
        activity?.addOnMultiWindowModeChangedListener(listener)
        isInMultiWindowMode = activity?.isInMultiWindowMode == true
        onDispose {
            activity?.removeOnMultiWindowModeChangedListener(listener)
        }
    }

    return isInMultiWindowMode
}

@Composable
internal fun rememberDisplayCornerRadii(isInMultiWindowMode: Boolean = rememberIsInMultiWindowMode()): DisplayCornerRadii {
    val view = LocalView.current
    val configuration = LocalConfiguration.current
    var rootWindowInsets by
        remember(view) {
            mutableStateOf(ViewCompat.getRootWindowInsets(view))
        }

    LaunchedEffect(view, configuration, isInMultiWindowMode) {
        withFrameNanos { _ -> }
        rootWindowInsets = ViewCompat.getRootWindowInsets(view)
    }

    if (isInMultiWindowMode) return DisplayCornerRadii.Zero

    fun cornerRadius(position: Int): Float = (rootWindowInsets?.getRoundedCorner(position)?.radius ?: 0).toFloat()

    return DisplayCornerRadii(
        topLeft = cornerRadius(RoundedCornerCompat.POSITION_TOP_LEFT),
        topRight = cornerRadius(RoundedCornerCompat.POSITION_TOP_RIGHT),
        bottomRight = cornerRadius(RoundedCornerCompat.POSITION_BOTTOM_RIGHT),
        bottomLeft = cornerRadius(RoundedCornerCompat.POSITION_BOTTOM_LEFT),
    )
}
