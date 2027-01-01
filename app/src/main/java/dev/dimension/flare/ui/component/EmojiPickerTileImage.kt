package dev.dimension.flare.ui.component

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.request.crossfade
import coil3.size.Precision
import coil3.size.Scale
import dev.dimension.flare.data.network.ProxySnapshot
import dev.dimension.flare.ui.model.UiMedia

@Composable
internal fun EmojiPickerTileImage(
    media: UiMedia,
    contentDescription: String?,
    size: Dp,
    proxySnapshot: ProxySnapshot?,
    isProxyReady: Boolean,
    modifier: Modifier = Modifier,
) {
    val context = LocalPlatformContext.current
    val allowHardware = LocalNetworkImageAllowHardware.current
    val sizePx = with(LocalDensity.current) { size.roundToPx().coerceAtLeast(1) }
    val placeholderColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
    val placeholder = remember(placeholderColor) { ColorPainter(placeholderColor) }
    val request =
        remember(media, proxySnapshot, isProxyReady, sizePx, context, allowHardware) {
            ImageRequest
                .Builder(context)
                .apply {
                    if (!media.isRemote || isProxyReady) {
                        media(media, proxySnapshot)
                        memoryCacheKey("${proxySnapshot?.key.orEmpty()}|${media.cacheKey}|static_$sizePx")
                    }
                }.size(sizePx, sizePx)
                .scale(Scale.FIT)
                .precision(Precision.INEXACT)
                .staticFirstFrame(true)
                .crossfade(false)
                .allowHardware(allowHardware)
                .build()
        }

    AsyncImage(
        model = request,
        contentDescription = contentDescription,
        alignment = Alignment.Center,
        contentScale = ContentScale.Fit,
        placeholder = placeholder,
        fallback = placeholder,
        modifier = modifier.clip(RoundedCornerShape(6.dp)),
    )
}
