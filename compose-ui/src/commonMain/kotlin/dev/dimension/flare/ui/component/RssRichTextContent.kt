package dev.dimension.flare.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fleeksoft.ksoup.nodes.Element
import com.halilibo.richtext.ui.BlockQuote
import com.halilibo.richtext.ui.CodeBlock
import com.halilibo.richtext.ui.CodeBlockStyle
import com.halilibo.richtext.ui.FormattedList
import com.halilibo.richtext.ui.Heading
import com.halilibo.richtext.ui.HorizontalRule
import com.halilibo.richtext.ui.ListType
import com.halilibo.richtext.ui.RichTextScope
import com.halilibo.richtext.ui.RichTextStyle
import com.halilibo.richtext.ui.string.RichTextString
import com.halilibo.richtext.ui.string.RichTextStringStyle
import com.halilibo.richtext.ui.string.Text
import dev.dimension.flare.data.model.ProxyRef
import dev.dimension.flare.ui.model.toUiImage
import dev.dimension.flare.ui.route.DeeplinkRoute
import dev.dimension.flare.ui.route.toUri
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableMap

private val rssLightLinkColor = Color(0xff0066cc)
private val rssDarkLinkColor = Color(0xff99c3ff)
private val rssParagraphSpacing = 12.sp
private val rssBlankLineHeight = 12.dp

public fun createRssRichTextStyle(
    textStyle: TextStyle,
    isLightTheme: Boolean,
): RichTextStyle =
    RichTextStyle(
        paragraphSpacing = rssParagraphSpacing,
        stringStyle =
            RichTextStringStyle(
                linkStyle =
                    TextLinkStyles(
                        textStyle
                            .copy(
                                color = if (isLightTheme) rssLightLinkColor else rssDarkLinkColor,
                                textDecoration = TextDecoration.None,
                            ).toSpanStyle(),
                    ),
            ),
        codeBlockStyle =
            CodeBlockStyle(
                modifier =
                    Modifier
                        .background(Color.LightGray.copy(alpha = .5f))
                        .fillMaxWidth(),
            ),
    )

@Composable
public fun RichTextScope.RssRichTextBlocks(
    element: Element,
    overflow: TextOverflow = TextOverflow.Ellipsis,
    softWrap: Boolean = true,
    maxLines: Int = Int.MAX_VALUE,
    imageHeader: ImmutableMap<String, String>? = null,
) {
    val uriHandler = LocalUriHandler.current
    val blocks = remember(element) { parseRssRichTextBlocks(element) }
    val config =
        remember(overflow, softWrap, maxLines, imageHeader, uriHandler) {
            RssRenderConfig(
                overflow = overflow,
                softWrap = softWrap,
                maxLines = maxLines,
                imageHeader = imageHeader,
                onMediaClick = { src ->
                    uriHandler.openUri(
                        DeeplinkRoute.Media.Image(src, previewUrl = null, customHeaders = imageHeader, proxy = ProxyRef.Global).toUri(),
                    )
                },
            )
        }
    RenderBlocks(blocks = blocks, config = config)
}

@Immutable
private data class RssRenderConfig(
    val overflow: TextOverflow,
    val softWrap: Boolean,
    val maxLines: Int,
    val imageHeader: ImmutableMap<String, String>?,
    val onMediaClick: (String) -> Unit,
)

@Composable
private fun RichTextScope.RenderBlocks(
    blocks: ImmutableList<RssRichTextBlock>,
    config: RssRenderConfig,
) {
    blocks.forEach { block ->
        when (block) {
            is RssRichTextBlock.Paragraph -> {
                val richTextString = remember(block) { block.runs.toRichTextString() }
                Text(
                    text = richTextString,
                    modifier = Modifier.fillMaxWidth(),
                    overflow = config.overflow,
                    softWrap = config.softWrap,
                    maxLines = config.maxLines,
                )
            }

            is RssRichTextBlock.Heading -> {
                Heading(block.level) {
                    RenderBlocks(blocks = block.blocks, config = config)
                }
            }

            is RssRichTextBlock.BlockQuote -> {
                BlockQuote {
                    RenderBlocks(blocks = block.blocks, config = config)
                }
            }

            is RssRichTextBlock.CodeBlock -> {
                CodeBlock(block.code)
            }

            is RssRichTextBlock.Image -> {
                SubcomposeNetworkImage(
                    block.src.toUiImage(customHeaders = config.imageHeader, proxy = ProxyRef.Global),
                    contentDescription = block.alt,
                    modifier =
                        Modifier
                            .clickable {
                                config.onMediaClick(block.src)
                            }.fillMaxSize(),
                )
            }

            is RssRichTextBlock.ListBlock -> {
                FormattedList(
                    listType = if (block.ordered) ListType.Ordered else ListType.Unordered,
                    items = block.items,
                ) { itemBlocks ->
                    RenderBlocks(blocks = itemBlocks, config = config)
                }
            }

            RssRichTextBlock.HorizontalRule -> {
                HorizontalRule()
            }

            RssRichTextBlock.BlankLine -> {
                Spacer(modifier = Modifier.height(rssBlankLineHeight))
            }
        }
    }
}

private fun ImmutableList<RssInlineRun>.toRichTextString(): RichTextString =
    RichTextString
        .Builder()
        .apply {
            forEach { run ->
                val formatCount = pushFormats(run.style)
                append(run.text)
                repeat(formatCount) {
                    pop()
                }
            }
        }.toRichTextString()

private fun RichTextString.Builder.pushFormats(style: RssInlineStyle): Int {
    var count = 0
    style.link?.let {
        pushFormat(RichTextString.Format.Link(destination = it))
        count++
    }
    if (style.bold) {
        pushFormat(RichTextString.Format.Bold)
        count++
    }
    if (style.italic) {
        pushFormat(RichTextString.Format.Italic)
        count++
    }
    if (style.underline) {
        pushFormat(RichTextString.Format.Underline)
        count++
    }
    if (style.strikethrough) {
        pushFormat(RichTextString.Format.Strikethrough)
        count++
    }
    if (style.code) {
        pushFormat(RichTextString.Format.Code)
        count++
    }
    if (style.subscript) {
        pushFormat(RichTextString.Format.Subscript)
        count++
    }
    if (style.superscript) {
        pushFormat(RichTextString.Format.Superscript)
        count++
    }
    return count
}
