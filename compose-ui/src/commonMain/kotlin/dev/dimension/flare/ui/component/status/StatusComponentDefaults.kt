package dev.dimension.flare.ui.component.status

import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.dimension.flare.common.SystemUtils
import dev.dimension.flare.data.datasource.microblog.ActionMenu
import dev.dimension.flare.data.datasource.microblog.applyPostActionLayout
import dev.dimension.flare.data.model.PostActionStyle
import dev.dimension.flare.data.model.appearance.TimelineAppearance
import dev.dimension.flare.ui.model.UiTimelineV2
import dev.dimension.flare.ui.theme.PlatformContentColor
import dev.dimension.flare.ui.theme.PlatformTheme
import dev.dimension.flare.ui.theme.isLightTheme

public val LocalStatusBackgroundColor: ProvidableCompositionLocal<Color?> = staticCompositionLocalOf { null }
public val LocalUseSemanticNotificationIcons: ProvidableCompositionLocal<Boolean> = staticCompositionLocalOf { false }
internal val LocalStatusQuoteAttachmentShape: ProvidableCompositionLocal<Shape?> = staticCompositionLocalOf { null }

public fun UiTimelineV2.Post.hasVisiblePostActions(
    appearance: TimelineAppearance,
    isDetail: Boolean = false,
    forceHideActions: Boolean = false,
): Boolean {
    if ((appearance.postActionStyle == PostActionStyle.Hidden && !isDetail) || forceHideActions) {
        return false
    }
    return actions
        .applyPostActionLayout(appearance.postActionLayout)
        .any { it != ActionMenu.Divider }
}

public object StatusComponentDefaults {
    public val horizontalPadding: Dp = 10.dp
    internal val cardHorizontalPadding: Dp = 8.dp
    internal val multiColumnCardHorizontalPadding: Dp = 2.dp
    public val avatarSize: Dp = 48.dp
    public val quotePadding: Dp = 12.dp
    private val quoteAttachmentRadius = 8.dp
    internal val quoteShape =
        RoundedCornerShape(
            object : CornerSize {
                override fun toPx(
                    shapeSize: Size,
                    density: Density,
                ): Float = with(density) { quotePadding.roundToPx() + quoteAttachmentRadius.toPx() }
            },
        )
    internal val quoteAttachmentShape = RoundedCornerShape(quoteAttachmentRadius)
    public val topPadding: Dp = 12.dp
    internal val attachmentSpacing: Dp = 10.dp
    internal val actionsSpacing: Dp = 8.dp
    internal val actionIconSize: Dp = 16.dp
    internal val postActionIconSize: Dp = if (SystemUtils.isAndroid) 15.dp else 14.dp
    internal val postActionTextSizeReduction = if (SystemUtils.isAndroid) 3 else 4
    internal val actionIconSlotWidth: Dp = 20.dp
    internal val actionLabelSpacing: Dp = 2.dp
    internal val actionButtonPadding: Dp = 4.dp
    public val topEndIconCapHeightRatio: Float = 0.72f

    public fun postBottomPadding(showsActions: Boolean): Dp = if (showsActions) actionsSpacing else topPadding

    internal val contentColor: Color
        @Composable
        get() =
            if (usesDarkPostColors) {
                Color(0xFFD9D9D9)
            } else {
                PlatformContentColor.current
            }

    internal val secondaryColor: Color
        @Composable
        get() =
            if (usesDarkPostColors && LocalStatusBackgroundColor.current == Color.Black) {
                Color(0xFF71767B)
            } else {
                PlatformTheme.colorScheme.caption
            }

    private val usesDarkPostColors: Boolean
        @Composable
        get() {
            val background = LocalStatusBackgroundColor.current ?: return false
            return !isLightTheme() && background.alpha == 1f &&
                background.red <= 0.5f && background.green <= 0.5f && background.blue <= 0.5f &&
                background != PlatformTheme.colorScheme.primaryContainer
        }
}
