package dev.dimension.flare.ui.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import compose.icons.FontAwesomeIcons
import compose.icons.fontawesomeicons.Brands
import compose.icons.fontawesomeicons.Solid
import compose.icons.fontawesomeicons.brands.Mastodon
import compose.icons.fontawesomeicons.brands.Pixiv
import compose.icons.fontawesomeicons.brands.Twitter
import compose.icons.fontawesomeicons.brands.Weibo
import compose.icons.fontawesomeicons.brands.XTwitter
import compose.icons.fontawesomeicons.solid.Heart
import compose.icons.fontawesomeicons.solid.Language
import compose.icons.fontawesomeicons.solid.SquareRss
import compose.icons.fontawesomeicons.solid.TriangleExclamation
import dev.dimension.flare.ui.component.platform.PlatformIcon
import dev.dimension.flare.ui.theme.PlatformContentColor

@Composable
public fun FAIcon(
    imageVector: ImageVector,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    tint: Color = PlatformContentColor.current,
) {
    PlatformIcon(
        imageVector = imageVector,
        contentDescription = contentDescription,
        modifier =
            modifier
                .size(20.dp),
        tint = tint,
    )
}

@Composable
public fun FAIcon(
    imageVector: ImageVector,
    contentDescription: String?,
    height: Dp,
    modifier: Modifier = Modifier,
    tint: Color = PlatformContentColor.current,
) {
    val metrics = imageVector.opticalMetrics()
    val targetWidth = height * metrics.aspectRatio
    if (metrics.heightRatio >= 0.999f) {
        PlatformIcon(
            imageVector = imageVector,
            contentDescription = contentDescription,
            modifier = modifier.size(width = targetWidth, height = height),
            tint = tint,
        )
    } else {
        val drawHeight = height / metrics.heightRatio
        val drawWidth = drawHeight * imageVector.viewportAspectRatio()
        val semanticsModifier =
            if (contentDescription != null) {
                Modifier.semantics {
                    this.contentDescription = contentDescription
                    this.role = Role.Image
                }
            } else {
                Modifier
            }
        Box(
            modifier =
                modifier
                    .size(width = targetWidth, height = height)
                    .then(semanticsModifier),
            contentAlignment = Alignment.Center,
        ) {
            PlatformIcon(
                imageVector = imageVector,
                contentDescription = null,
                modifier = Modifier.requiredSize(width = drawWidth, height = drawHeight),
                tint = tint,
            )
        }
    }
}

internal data class IconOpticalMetrics(
    val aspectRatio: Float,
    val heightRatio: Float,
)

internal fun ImageVector.opticalMetrics(): IconOpticalMetrics {
    val metrics =
        when (name) {
            "Language" ->
                if (this === FontAwesomeIcons.Solid.Language) {
                    IconOpticalMetrics(aspectRatio = 1.6667f, heightRatio = 0.7500f)
                } else {
                    null
                }
            "Heart" ->
                if (this === FontAwesomeIcons.Solid.Heart) {
                    IconOpticalMetrics(aspectRatio = 1.1694f, heightRatio = 0.8551f)
                } else {
                    null
                }
            "TriangleExclamation" ->
                if (this === FontAwesomeIcons.Solid.TriangleExclamation) {
                    IconOpticalMetrics(aspectRatio = 1.1310f, heightRatio = 0.8750f)
                } else {
                    null
                }
            "SquareRss" ->
                if (this === FontAwesomeIcons.Solid.SquareRss) {
                    IconOpticalMetrics(aspectRatio = 1.0000f, heightRatio = 0.8750f)
                } else {
                    null
                }
            "XTwitter" ->
                if (this === FontAwesomeIcons.Brands.XTwitter) {
                    IconOpticalMetrics(aspectRatio = 1.1062f, heightRatio = 0.8125f)
                } else {
                    null
                }
            "Twitter" ->
                if (this === FontAwesomeIcons.Brands.Twitter) {
                    IconOpticalMetrics(aspectRatio = 1.2312f, heightRatio = 0.8122f)
                } else {
                    null
                }
            "Mastodon" ->
                if (this === FontAwesomeIcons.Brands.Mastodon) {
                    IconOpticalMetrics(aspectRatio = 0.9663f, heightRatio = 0.8751f)
                } else {
                    null
                }
            "Pixiv" ->
                if (this === FontAwesomeIcons.Brands.Pixiv) {
                    IconOpticalMetrics(aspectRatio = 1.0000f, heightRatio = 0.8750f)
                } else {
                    null
                }
            "Weibo" ->
                if (this === FontAwesomeIcons.Brands.Weibo) {
                    IconOpticalMetrics(aspectRatio = 1.2347f, heightRatio = 0.8099f)
                } else {
                    null
                }
            "Misskey" -> IconOpticalMetrics(aspectRatio = 1.4269f, heightRatio = 0.7008f)
            else -> null
        }
    return metrics ?: IconOpticalMetrics(aspectRatio = viewportAspectRatio(), heightRatio = 1f)
}

private fun ImageVector.viewportAspectRatio(): Float = (viewportWidth / viewportHeight).takeIf { it.isFinite() && it > 0f } ?: 1f
