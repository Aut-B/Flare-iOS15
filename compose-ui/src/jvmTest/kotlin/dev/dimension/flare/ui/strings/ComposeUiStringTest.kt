package dev.dimension.flare.ui.strings

import androidx.compose.ui.test.junit4.v2.createComposeRule
import kotlinx.coroutines.test.runTest
import org.jetbrains.compose.resources.getString
import org.junit.Rule
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ComposeUiStringTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun allKeysResolveViaComposeResources() =
        runTest {
            assertEquals(605, ComposeUiString.entries.size)
            ComposeUiString.entries.forEach { key ->
                val resolved = getString(key.toComposeResource())
                assertTrue(resolved.isNotBlank(), "Expected non-blank value for $key")
            }
        }

    @Test
    fun plainAndFormattedStringsRenderThroughComposeString() {
        var plain = ""
        var replyTo = ""
        var replyCount = ""
        var pageIndicator = ""
        composeRule.setContent {
            plain = composeString(ComposeUiString.more)
            replyTo = composeString(ComposeUiString.reply_to, "@alice")
            replyCount = composeString(ComposeUiString.reply_preview_view_all_count, 12)
            pageIndicator = composeString(ComposeUiString.plugin_widget_page_indicator, 2, 5)
        }
        composeRule.waitForIdle()
        assertEquals("More", plain)
        assertEquals("Reply to @alice", replyTo)
        assertEquals("View all replies (12)", replyCount)
        assertEquals("Page 2 of 5", pageIndicator)
    }
}
