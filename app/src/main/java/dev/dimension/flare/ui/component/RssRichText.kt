package dev.dimension.flare.ui.component

import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import com.fleeksoft.ksoup.nodes.Element
import com.halilibo.richtext.ui.material3.RichText
import kotlinx.collections.immutable.ImmutableMap

@Composable
fun RssRichText(
    element: Element,
    modifier: Modifier = Modifier,
    layoutDirection: LayoutDirection = LocalLayoutDirection.current,
    overflow: TextOverflow = TextOverflow.Ellipsis,
    softWrap: Boolean = true,
    maxLines: Int = Int.MAX_VALUE,
    textStyle: TextStyle = LocalTextStyle.current,
    imageHeader: ImmutableMap<String, String>? = null,
) {
    val isLightTheme = MaterialTheme.colorScheme.background.luminance() > 0.5
    val style =
        remember(textStyle, isLightTheme) {
            createRssRichTextStyle(
                textStyle = textStyle,
                isLightTheme = isLightTheme,
            )
        }
    ProvideTextStyle(value = textStyle) {
        CompositionLocalProvider(
            LocalLayoutDirection provides layoutDirection,
        ) {
            RichText(
                modifier = modifier,
                style = style,
            ) {
                RssRichTextBlocks(
                    element = element,
                    overflow = overflow,
                    softWrap = softWrap,
                    maxLines = maxLines,
                    imageHeader = imageHeader,
                )
            }
        }
    }
}
