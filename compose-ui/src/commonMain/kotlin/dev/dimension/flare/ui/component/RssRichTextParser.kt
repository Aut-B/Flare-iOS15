package dev.dimension.flare.ui.component

import androidx.compose.runtime.Immutable
import com.fleeksoft.ksoup.nodes.Element
import com.fleeksoft.ksoup.nodes.Node
import com.fleeksoft.ksoup.nodes.TextNode
import dev.dimension.flare.ui.render.resolvedHref
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList

private val WHITE_SPACE_STYLE_REGEX = Regex("""(?:^|;)\s*white-space\s*:\s*([a-z-]+)""", RegexOption.IGNORE_CASE)

private val BLOCK_CONTAINER_TAGS =
    setOf(
        "p",
        "div",
        "section",
        "article",
        "main",
        "aside",
        "footer",
        "nav",
        "figure",
        "address",
        "details",
        "summary",
        "dl",
        "dt",
        "dd",
        "table",
        "thead",
        "tbody",
        "tfoot",
        "tr",
        "caption",
        "li",
    )

private val IGNORED_TAGS = setOf("header", "script", "style", "template", "head")

@Immutable
internal sealed interface RssRichTextBlock {
    @Immutable
    data class Paragraph(
        val runs: ImmutableList<RssInlineRun>,
    ) : RssRichTextBlock

    @Immutable
    data class Heading(
        val level: Int,
        val blocks: ImmutableList<RssRichTextBlock>,
    ) : RssRichTextBlock

    @Immutable
    data class BlockQuote(
        val blocks: ImmutableList<RssRichTextBlock>,
    ) : RssRichTextBlock

    @Immutable
    data class CodeBlock(
        val code: String,
    ) : RssRichTextBlock

    @Immutable
    data class Image(
        val src: String,
        val alt: String?,
    ) : RssRichTextBlock

    @Immutable
    data class ListBlock(
        val ordered: Boolean,
        val items: ImmutableList<ImmutableList<RssRichTextBlock>>,
    ) : RssRichTextBlock

    @Immutable
    data object HorizontalRule : RssRichTextBlock

    @Immutable
    data object BlankLine : RssRichTextBlock
}

@Immutable
internal data class RssInlineRun(
    val text: String,
    val style: RssInlineStyle = RssInlineStyle(),
)

@Immutable
internal data class RssInlineStyle(
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val strikethrough: Boolean = false,
    val code: Boolean = false,
    val subscript: Boolean = false,
    val superscript: Boolean = false,
    val link: String? = null,
)

internal fun parseRssRichTextBlocks(element: Element): ImmutableList<RssRichTextBlock> {
    val parser = RssBlockParser()
    parser.parseElement(
        element = element,
        style = RssInlineStyle(),
        whitespaceMode = element.resolveWhitespaceMode(WhitespaceMode.Normal),
    )
    return parser.build()
}

private enum class WhitespaceMode {
    Normal,
    PreLine,
    Pre,
}

private class RssBlockParser {
    private val blocks = mutableListOf<RssRichTextBlock>()
    private val currentRuns = mutableListOf<RssInlineRun>()

    fun build(): ImmutableList<RssRichTextBlock> {
        flushParagraph()
        while (blocks.isNotEmpty() && blocks.last() is RssRichTextBlock.BlankLine) {
            blocks.removeAt(blocks.lastIndex)
        }
        return blocks.toImmutableList()
    }

    fun parseNodes(
        nodes: List<Node>,
        style: RssInlineStyle,
        whitespaceMode: WhitespaceMode,
    ) {
        nodes.forEach { node ->
            when (node) {
                is Element -> parseElement(node, style, whitespaceMode)
                is TextNode -> appendTextNode(node.getWholeText(), style, whitespaceMode)
            }
        }
    }

    fun parseElement(
        element: Element,
        style: RssInlineStyle,
        whitespaceMode: WhitespaceMode,
    ) {
        val name = element.tagName().lowercase()
        val effectiveWhitespace = element.resolveWhitespaceMode(whitespaceMode)
        when (name) {
            in IGNORED_TAGS -> {}

            "br" -> {
                appendLineBreak(style)
            }

            "hr" -> {
                flushParagraph()
                blocks.add(RssRichTextBlock.HorizontalRule)
            }

            "pre" -> {
                flushParagraph()
                val code = extractPreformattedText(element)
                if (code.isNotBlank()) {
                    blocks.add(RssRichTextBlock.CodeBlock(code))
                }
            }

            "blockquote" -> {
                flushParagraph()
                val nested = parseChildBlocks(element, style, effectiveWhitespace)
                if (nested.isNotEmpty()) {
                    blocks.add(RssRichTextBlock.BlockQuote(nested))
                }
            }

            "h1", "h2", "h3", "h4", "h5", "h6" -> {
                flushParagraph()
                val level = name[1].digitToInt()
                val nested = parseChildBlocks(element, style, effectiveWhitespace)
                if (nested.isNotEmpty()) {
                    blocks.add(RssRichTextBlock.Heading(level, nested))
                }
            }

            "ul", "ol" -> {
                flushParagraph()
                val items = parseListItems(element, style, effectiveWhitespace)
                if (items.isNotEmpty()) {
                    blocks.add(
                        RssRichTextBlock.ListBlock(
                            ordered = name == "ol",
                            items = items,
                        ),
                    )
                }
            }

            "img" -> {
                val src = element.absUrl("src").ifBlank { element.attr("src") }.trim()
                val alt = element.attribute("alt")?.value
                if (src.isNotEmpty()) {
                    flushParagraph()
                    blocks.add(RssRichTextBlock.Image(src = src, alt = alt))
                } else if (!alt.isNullOrEmpty()) {
                    appendTextNode(alt, style, effectiveWhitespace)
                }
            }

            "figcaption" -> {
                flushParagraph()
                parseNodes(element.childNodes(), style.copy(subscript = true), effectiveWhitespace)
                flushParagraph()
            }

            in BLOCK_CONTAINER_TAGS -> {
                flushParagraph()
                parseNodes(element.childNodes(), style, effectiveWhitespace)
                flushParagraph()
            }

            "td" -> {
                appendCellSeparatorIfNeeded(style)
                parseNodes(element.childNodes(), style, effectiveWhitespace)
            }

            "th" -> {
                appendCellSeparatorIfNeeded(style)
                parseNodes(element.childNodes(), style.copy(bold = true), effectiveWhitespace)
            }

            "strong", "b" -> {
                parseNodes(element.childNodes(), style.copy(bold = true), effectiveWhitespace)
            }

            "em", "i" -> {
                parseNodes(element.childNodes(), style.copy(italic = true), effectiveWhitespace)
            }

            "u", "ins" -> {
                parseNodes(element.childNodes(), style.copy(underline = true), effectiveWhitespace)
            }

            "del", "s", "strike" -> {
                parseNodes(element.childNodes(), style.copy(strikethrough = true), effectiveWhitespace)
            }

            "code", "kbd", "samp", "tt" -> {
                parseNodes(element.childNodes(), style.copy(code = true), effectiveWhitespace)
            }

            "small", "sub" -> {
                parseNodes(element.childNodes(), style.copy(subscript = true), effectiveWhitespace)
            }

            "sup" -> {
                parseNodes(element.childNodes(), style.copy(superscript = true), effectiveWhitespace)
            }

            "a" -> {
                val href = element.resolvedHref()
                val nextStyle = if (href != null) style.copy(link = href) else style
                parseNodes(element.childNodes(), nextStyle, effectiveWhitespace)
            }

            else -> {
                parseNodes(element.childNodes(), style, effectiveWhitespace)
            }
        }
    }

    private fun parseChildBlocks(
        element: Element,
        style: RssInlineStyle,
        whitespaceMode: WhitespaceMode,
    ): ImmutableList<RssRichTextBlock> {
        val nested = RssBlockParser()
        nested.parseNodes(element.childNodes(), style, whitespaceMode)
        return nested.build()
    }

    private fun parseListItems(
        listElement: Element,
        style: RssInlineStyle,
        whitespaceMode: WhitespaceMode,
    ): ImmutableList<ImmutableList<RssRichTextBlock>> {
        val items = mutableListOf<ImmutableList<RssRichTextBlock>>()
        listElement.children().forEach { child ->
            val childTag = child.tagName().lowercase()
            val childWhitespace = child.resolveWhitespaceMode(whitespaceMode)
            val parsed =
                if (childTag == "li") {
                    parseChildBlocks(child, style, childWhitespace)
                } else {
                    val nested = RssBlockParser()
                    nested.parseElement(child, style, childWhitespace)
                    nested.build()
                }
            if (parsed.isNotEmpty()) {
                items.add(parsed)
            }
        }
        return items.toImmutableList()
    }

    private fun appendTextNode(
        rawText: String,
        style: RssInlineStyle,
        whitespaceMode: WhitespaceMode,
    ) {
        if (rawText.isEmpty()) return
        when (whitespaceMode) {
            WhitespaceMode.Normal -> {
                val normalized = collapseWhitespace(rawText, Char::isHtmlWhitespace)
                val trimmed =
                    if (isAtLineStartOrAfterSpace()) {
                        normalized.trimStart(' ')
                    } else {
                        normalized
                    }
                appendRaw(trimmed, style)
            }

            WhitespaceMode.PreLine -> {
                val lines = rawText.normalizeLineEndings().split('\n')
                lines.forEachIndexed { index, line ->
                    if (index > 0) {
                        appendPreLineBreak(style)
                    }
                    val collapsed = collapseWhitespace(line, Char::isHorizontalHtmlWhitespace)
                    val trimmed =
                        if (isAtLineStartOrAfterSpace()) {
                            collapsed.trimStart(' ')
                        } else {
                            collapsed
                        }
                    appendRaw(trimmed, style)
                }
            }

            WhitespaceMode.Pre -> {
                appendRaw(rawText.normalizeLineEndings(), style)
            }
        }
    }

    private fun appendLineBreak(style: RssInlineStyle) {
        if (currentRuns.isEmpty()) {
            val lastBlock = blocks.lastOrNull()
            if (lastBlock != null && lastBlock !is RssRichTextBlock.Image) {
                blocks.add(RssRichTextBlock.BlankLine)
            }
            return
        }
        trimTrailingHorizontalSpaces()
        if (currentRuns.isEmpty()) return
        appendRaw("\n", style)
    }

    private fun appendPreLineBreak(style: RssInlineStyle) {
        if (currentRuns.isEmpty()) return
        trimTrailingHorizontalSpaces()
        if (currentRuns.isEmpty()) return
        appendRaw("\n", style)
    }

    private fun appendCellSeparatorIfNeeded(style: RssInlineStyle) {
        if (currentRuns.isNotEmpty() && !isAtLineStartOrAfterSpace()) {
            appendRaw(" ", style)
        }
    }

    private fun appendRaw(
        text: String,
        style: RssInlineStyle,
    ) {
        if (text.isEmpty()) return
        val last = currentRuns.lastOrNull()
        if (last != null && last.style == style) {
            currentRuns[currentRuns.lastIndex] = last.copy(text = last.text + text)
        } else {
            currentRuns.add(RssInlineRun(text = text, style = style))
        }
    }

    private fun isAtLineStartOrAfterSpace(): Boolean {
        val lastChar = currentRuns.lastOrNull()?.text?.lastOrNull() ?: return true
        return lastChar == ' ' || lastChar == '\n'
    }

    private fun trimTrailingHorizontalSpaces() {
        while (currentRuns.isNotEmpty()) {
            val last = currentRuns.last()
            val trimmed = last.text.trimEnd(' ')
            if (trimmed.isEmpty()) {
                currentRuns.removeAt(currentRuns.lastIndex)
            } else {
                if (trimmed.length != last.text.length) {
                    currentRuns[currentRuns.lastIndex] = last.copy(text = trimmed)
                }
                break
            }
        }
    }

    private fun stripSingleTrailingNewline() {
        val last = currentRuns.lastOrNull() ?: return
        if (!last.text.endsWith('\n')) return
        val updated = last.text.dropLast(1)
        if (updated.isEmpty()) {
            currentRuns.removeAt(currentRuns.lastIndex)
        } else {
            currentRuns[currentRuns.lastIndex] = last.copy(text = updated)
        }
    }

    private fun flushParagraph() {
        if (currentRuns.isEmpty()) return
        trimTrailingHorizontalSpaces()
        stripSingleTrailingNewline()
        trimTrailingHorizontalSpaces()
        val hasVisibleText = currentRuns.any { it.text.isNotBlank() }
        val isNonBreakingSpacer = !hasVisibleText && currentRuns.any { run -> run.text.any { !it.isHtmlWhitespace() } }
        when {
            hasVisibleText -> {
                blocks.add(RssRichTextBlock.Paragraph(currentRuns.toImmutableList()))
            }

            isNonBreakingSpacer && blocks.isNotEmpty() -> {
                blocks.add(RssRichTextBlock.BlankLine)
            }
        }
        currentRuns.clear()
    }
}

private fun Element.resolveWhitespaceMode(inherited: WhitespaceMode): WhitespaceMode {
    val styleAttr = attr("style")
    if (styleAttr.isBlank()) return inherited
    val value =
        WHITE_SPACE_STYLE_REGEX
            .findAll(styleAttr)
            .lastOrNull()
            ?.groupValues
            ?.getOrNull(1)
            ?.lowercase()
            ?: return inherited
    return when (value) {
        "pre", "pre-wrap", "break-spaces" -> WhitespaceMode.Pre
        "pre-line" -> WhitespaceMode.PreLine
        "normal", "nowrap" -> WhitespaceMode.Normal
        else -> inherited
    }
}

private fun extractPreformattedText(element: Element): String {
    val sb = StringBuilder()

    fun walk(node: Node) {
        when (node) {
            is TextNode -> {
                sb.append(node.getWholeText().normalizeLineEndings())
            }

            is Element -> {
                val tag = node.tagName().lowercase()
                when (tag) {
                    in IGNORED_TAGS -> {}

                    "br" -> {
                        sb.append('\n')
                    }

                    in BLOCK_CONTAINER_TAGS -> {
                        if (sb.isNotEmpty() && sb.last() != '\n') {
                            sb.append('\n')
                        }
                        node.childNodes().forEach(::walk)
                        if (sb.isNotEmpty() && sb.last() != '\n') {
                            sb.append('\n')
                        }
                    }

                    else -> {
                        node.childNodes().forEach(::walk)
                    }
                }
            }
        }
    }

    element.childNodes().forEach(::walk)
    var result = sb.toString()
    if (result.startsWith('\n')) {
        result = result.drop(1)
    }
    if (result.endsWith('\n')) {
        result = result.dropLast(1)
    }
    return result
}

private fun String.normalizeLineEndings(): String = replace("\r\n", "\n").replace('\r', '\n')

private inline fun collapseWhitespace(
    text: String,
    isWhitespace: (Char) -> Boolean,
): String {
    val sb = StringBuilder(text.length)
    var inWhitespace = false
    for (ch in text) {
        if (isWhitespace(ch)) {
            if (!inWhitespace) {
                sb.append(' ')
                inWhitespace = true
            }
        } else {
            sb.append(ch)
            inWhitespace = false
        }
    }
    return sb.toString()
}

private fun Char.isHtmlWhitespace(): Boolean = this == ' ' || this == '\t' || this == '\n' || this == '\r' || this == '\u000C'

private fun Char.isHorizontalHtmlWhitespace(): Boolean = this == ' ' || this == '\t' || this == '\u000C'
