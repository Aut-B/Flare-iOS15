package dev.dimension.flare.ui.component

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import com.fleeksoft.ksoup.nodes.Element
import com.halilibo.richtext.ui.BasicRichText
import com.halilibo.richtext.ui.RichTextThemeProvider
import io.github.composefluent.FluentTheme
import kotlinx.collections.immutable.ImmutableMap

@Composable
fun RssRichText(
    element: Element,
    modifier: Modifier = Modifier,
    layoutDirection: LayoutDirection = LocalLayoutDirection.current,
    overflow: TextOverflow = TextOverflow.Ellipsis,
    softWrap: Boolean = true,
    maxLines: Int = Int.MAX_VALUE,
    textStyle: TextStyle = FluentTheme.typography.body,
    imageHeader: ImmutableMap<String, String>? = null,
) {
    val isDarkTheme = FluentTheme.colors.darkMode
    val style =
        remember(textStyle, isDarkTheme) {
            createRssRichTextStyle(
                textStyle = textStyle,
                isLightTheme = !isDarkTheme,
            )
        }
    CompositionLocalProvider(
        LocalLayoutDirection provides layoutDirection,
    ) {
        RichTextFluentTheme {
            BasicRichText(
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

@Composable
private fun RichTextFluentTheme(child: @Composable () -> Unit) {
    val isApplied = LocalFluentThemingApplied.current

    if (!isApplied) {
        RichTextThemeProvider(
            textStyleProvider = { FluentTheme.typography.body },
            contentColorProvider = { FluentTheme.colors.text.text.primary },
            textStyleBackProvider = { _, content -> content() },
            contentColorBackProvider = { _, content -> content() },
        ) {
            CompositionLocalProvider(LocalFluentThemingApplied provides true) {
                child()
            }
        }
    } else {
        child()
    }
}

private val LocalFluentThemingApplied = compositionLocalOf { false }
