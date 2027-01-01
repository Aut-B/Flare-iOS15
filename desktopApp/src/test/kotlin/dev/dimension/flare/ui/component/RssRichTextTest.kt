package dev.dimension.flare.ui.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import com.fleeksoft.ksoup.Ksoup
import dev.dimension.flare.data.model.appearance.TimelineAppearance
import dev.dimension.flare.ui.theme.FlareTheme
import org.junit.Rule
import org.junit.Test

class RssRichTextTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun brTagRendersLineBreak() {
        renderHtml("<p>Line 1<br>Line 2</p>")

        composeRule.onNodeWithText("Line 1\nLine 2").assertIsDisplayed()
    }

    @Test
    fun doubleBrTagRendersBlankLine() {
        renderHtml("<p>First<br><br>Second</p>")

        composeRule.onNodeWithText("First\n\nSecond").assertIsDisplayed()
    }

    @Test
    fun nestedDivFlushesPrecedingTextIntoSeparateBlock() {
        renderHtml("<div>Intro<div>Nested line</div></div>")

        composeRule.onNodeWithText("Intro").assertIsDisplayed()
        composeRule.onNodeWithText("Nested line").assertIsDisplayed()
    }

    @Test
    fun orderedListRendersItemsSeparately() {
        renderHtml("<ol><li>First item</li><li>Second item</li></ol>")

        composeRule.onNodeWithText("First item").assertIsDisplayed()
        composeRule.onNodeWithText("Second item").assertIsDisplayed()
    }

    @Test
    fun preLineStylePreservesNewlines() {
        renderHtml("<div style='white-space: pre-line'>Alpha\nBeta\n\nGamma</div>")

        composeRule.onNodeWithText("Alpha\nBeta\n\nGamma").assertIsDisplayed()
    }

    @Test
    fun preBlockAndTableRowsPreserveLineBreaks() {
        renderHtml(
            """
            <pre><code>val a = 1
            val b = 2</code></pre>
            <table>
              <tr><td>Row 1</td><td>Value 1</td></tr>
              <tr><td>Row 2</td><td>Value 2</td></tr>
            </table>
            """.trimIndent(),
        )

        composeRule.onNodeWithText("val a = 1\nval b = 2").assertIsDisplayed()
        composeRule.onNodeWithText("Row 1 Value 1").assertIsDisplayed()
        composeRule.onNodeWithText("Row 2 Value 2").assertIsDisplayed()
    }

    private fun renderHtml(html: String) {
        composeRule.setContent {
            TestHost {
                RssRichText(element = Ksoup.parse(html).body())
            }
        }
    }

    @Composable
    private fun TestHost(content: @Composable () -> Unit) {
        CompositionLocalProvider(
            LocalTimelineAppearance provides TimelineAppearance(),
            LocalUriHandler provides
                object : UriHandler {
                    override fun openUri(uri: String) = Unit
                },
        ) {
            FlareTheme(isDarkTheme = false) {
                Box(Modifier.size(600.dp)) {
                    content()
                }
            }
        }
    }
}
