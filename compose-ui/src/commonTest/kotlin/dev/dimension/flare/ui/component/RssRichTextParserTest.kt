package dev.dimension.flare.ui.component

import com.fleeksoft.ksoup.Ksoup
import kotlinx.collections.immutable.persistentListOf
import kotlin.test.Test
import kotlin.test.assertEquals

class RssRichTextParserTest {
    @Test
    fun brTagCreatesLineBreakInsideParagraph() {
        val blocks = parse("<p>Line 1<br>Line 2<br/>Line 3</p>")

        assertEquals(
            listOf(
                paragraph("Line 1\nLine 2\nLine 3"),
            ),
            blocks,
        )
    }

    @Test
    fun consecutiveBrTagsPreserveBlankLine() {
        val blocks = parse("<p>First<br><br>Second</p>")

        assertEquals(
            listOf(
                paragraph("First\n\nSecond"),
            ),
            blocks,
        )
    }

    @Test
    fun whitespaceAroundBrIsNormalizedCleanly() {
        val blocks = parse("<p>Line 1   <br>\n   Line 2<br></p><p>Next</p>")

        assertEquals(
            listOf(
                paragraph("Line 1\nLine 2"),
                paragraph("Next"),
            ),
            blocks,
        )
    }

    @Test
    fun trailingDoubleBrInsideParagraphKeepsIntentionalBlankLine() {
        val blocks = parse("<p>Line 1<br><br></p><p>Line 2</p>")

        assertEquals(
            listOf(
                paragraph("Line 1\n"),
                paragraph("Line 2"),
            ),
            blocks,
        )
    }

    @Test
    fun emptyLineSpacerBlocksAndInterBlockBrArePreserved() {
        val blocks =
            parse(
                """
                <p><br></p>
                <p>First</p>
                <p><br></p>
                <p>Second</p>
                <p>&nbsp;</p>
                <p>Third</p>
                <br>
                <p>Fourth</p>
                <p><br></p>
                """.trimIndent(),
            )

        assertEquals(
            listOf(
                paragraph("First"),
                RssRichTextBlock.BlankLine,
                paragraph("Second"),
                RssRichTextBlock.BlankLine,
                paragraph("Third"),
                RssRichTextBlock.BlankLine,
                paragraph("Fourth"),
            ),
            blocks,
        )
    }

    @Test
    fun brInsideInlineFormattingPreservesStyleAcrossLines() {
        val blocks = parse("<p><strong>Bold 1<br>Bold 2</strong> and <a href='https://example.com'>Link 1<br>Link 2</a></p>")

        assertEquals(
            listOf(
                RssRichTextBlock.Paragraph(
                    runs =
                        persistentListOf(
                            RssInlineRun("Bold 1\nBold 2", RssInlineStyle(bold = true)),
                            RssInlineRun(" and "),
                            RssInlineRun("Link 1\nLink 2", RssInlineStyle(link = "https://example.com")),
                        ),
                ),
            ),
            blocks,
        )
    }

    @Test
    fun paragraphAndDivFlushPrecedingTextAndDoNotLeakInterBlockWhitespace() {
        val blocks =
            parse(
                """
                Intro text
                <p>Paragraph 1</p>
                <p>Paragraph 2</p>
                <div>Outer<div>Inner</div>After inner</div>
                """.trimIndent(),
            )

        assertEquals(
            listOf(
                paragraph("Intro text"),
                paragraph("Paragraph 1"),
                paragraph("Paragraph 2"),
                paragraph("Outer"),
                paragraph("Inner"),
                paragraph("After inner"),
            ),
            blocks,
        )
    }

    @Test
    fun inlineSpacingBetweenAdjacentInlineTagsIsPreserved() {
        val blocks = parse("<p><strong>Hello</strong> <em>world</em> and <b>bold</b> <i>italic</i></p>")

        assertEquals(
            listOf(
                RssRichTextBlock.Paragraph(
                    runs =
                        persistentListOf(
                            RssInlineRun("Hello", RssInlineStyle(bold = true)),
                            RssInlineRun(" "),
                            RssInlineRun("world", RssInlineStyle(italic = true)),
                            RssInlineRun(" and "),
                            RssInlineRun("bold", RssInlineStyle(bold = true)),
                            RssInlineRun(" "),
                            RssInlineRun("italic", RssInlineStyle(italic = true)),
                        ),
                ),
            ),
            blocks,
        )
    }

    @Test
    fun orderedAndUnorderedListsSplitItemsIntoBlocks() {
        val blocks =
            parse(
                """
                <ol>
                  <li>First</li>
                  <li>Second<br>continued</li>
                </ol>
                <ul>
                  <li>Bullet A</li>
                  <li><img src="https://example.com/a.jpg" alt="Pic"></li>
                </ul>
                """.trimIndent(),
            )

        assertEquals(
            listOf(
                RssRichTextBlock.ListBlock(
                    ordered = true,
                    items =
                        persistentListOf(
                            persistentListOf(paragraph("First")),
                            persistentListOf(paragraph("Second\ncontinued")),
                        ),
                ),
                RssRichTextBlock.ListBlock(
                    ordered = false,
                    items =
                        persistentListOf(
                            persistentListOf(paragraph("Bullet A")),
                            persistentListOf(RssRichTextBlock.Image("https://example.com/a.jpg", "Pic")),
                        ),
                ),
            ),
            blocks,
        )
    }

    @Test
    fun blockContainersTableRowsAndHorizontalRuleBreakLines() {
        val blocks =
            parse(
                """
                <section>Section 1</section>
                <section>Section 2</section>
                <hr>
                <dl><dt>Term</dt><dd>Definition</dd></dl>
                <table>
                  <tr><th>Name</th><th>Score</th></tr>
                  <tr><td>Alice</td><td>42</td></tr>
                </table>
                """.trimIndent(),
            )

        assertEquals(
            listOf(
                paragraph("Section 1"),
                paragraph("Section 2"),
                RssRichTextBlock.HorizontalRule,
                paragraph("Term"),
                paragraph("Definition"),
                RssRichTextBlock.Paragraph(
                    runs =
                        persistentListOf(
                            RssInlineRun("Name", RssInlineStyle(bold = true)),
                            RssInlineRun(" "),
                            RssInlineRun("Score", RssInlineStyle(bold = true)),
                        ),
                ),
                paragraph("Alice 42"),
            ),
            blocks,
        )
    }

    @Test
    fun preBlockPreservesNewlinesIndentationAndBrTags() {
        val blocks =
            parse(
                """
                <pre><code>
                fun main() {
                    println("hi")
                }
                </code></pre>
                <pre>line 1<br>line 2</pre>
                """.trimIndent(),
            )

        assertEquals(
            listOf(
                RssRichTextBlock.CodeBlock("fun main() {\n    println(\"hi\")\n}"),
                RssRichTextBlock.CodeBlock("line 1\nline 2"),
            ),
            blocks,
        )
    }

    @Test
    fun hardWrappedPlainTextFollowsHtmlWhitespaceCollapsing() {
        val blocks = parse("This is a sentence\nwrapped across lines in XML.")

        assertEquals(
            listOf(
                paragraph("This is a sentence wrapped across lines in XML."),
            ),
            blocks,
        )
    }

    @Test
    fun inlineCssWhiteSpaceRespectsPropertyBoundariesAndCascadeOrder() {
        val blocks =
            parse(
                """
                <div style="white-space: pre-line">Line 1
                Line 2

                Line 3</div>
                <p style="white-space: pre-wrap">  indented
                second</p>
                <div style="--white-space: pre">Custom prop
                ignored</div>
                <div style="white-space: pre; white-space: normal">Last wins
                collapses</div>
                """.trimIndent(),
            )

        assertEquals(
            listOf(
                paragraph("Line 1\nLine 2\n\nLine 3"),
                paragraph("  indented\nsecond"),
                paragraph("Custom prop ignored"),
                paragraph("Last wins collapses"),
            ),
            blocks,
        )
    }

    @Test
    fun blockInsideAnchorPreservesLinkWithoutCorruptingBlocks() {
        val blocks = parse("<a href='/post'><p>First</p><p>Second</p></a>", baseUri = "https://example.com/feed")

        assertEquals(
            listOf(
                RssRichTextBlock.Paragraph(
                    persistentListOf(
                        RssInlineRun("First", RssInlineStyle(link = "https://example.com/post")),
                    ),
                ),
                RssRichTextBlock.Paragraph(
                    persistentListOf(
                        RssInlineRun("Second", RssInlineStyle(link = "https://example.com/post")),
                    ),
                ),
            ),
            blocks,
        )
    }

    @Test
    fun brImmediatelyAfterImageDoesNotProduceLeadingNewline() {
        val blocks = parse("Before<br><img src='https://example.com/a.jpg' alt='Photo'><br>After")

        assertEquals(
            listOf(
                paragraph("Before"),
                RssRichTextBlock.Image("https://example.com/a.jpg", "Photo"),
                paragraph("After"),
            ),
            blocks,
        )
    }

    @Test
    fun figcaptionFlushesBeforeAndAppliesSubscriptStyle() {
        val blocks = parse("<figure><img src='https://example.com/a.jpg' alt='Photo'><figcaption>Caption</figcaption></figure>")

        assertEquals(
            listOf(
                RssRichTextBlock.Image("https://example.com/a.jpg", "Photo"),
                RssRichTextBlock.Paragraph(
                    persistentListOf(
                        RssInlineRun("Caption", RssInlineStyle(subscript = true)),
                    ),
                ),
            ),
            blocks,
        )
    }

    private fun parse(
        html: String,
        baseUri: String = "",
    ): List<RssRichTextBlock> = parseRssRichTextBlocks(Ksoup.parse(html, baseUri).body())

    private fun paragraph(text: String): RssRichTextBlock.Paragraph =
        RssRichTextBlock.Paragraph(
            persistentListOf(
                RssInlineRun(text),
            ),
        )
}
