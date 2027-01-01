package dev.dimension.flare.ui.screen.settings

import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import dev.dimension.flare.R
import dev.dimension.flare.data.model.appearance.PostLineSpacing
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
class PostLineSpacingItemTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun delayedStoredTierDoesNotOverrideARapidSelection() {
        val changes = mutableListOf<PostLineSpacing>()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        var stored by mutableStateOf(PostLineSpacing.Standard)
        compose.setContent {
            MaterialExpressiveTheme {
                PostLineSpacingItem(stored) { changes.add(it) }
            }
        }

        compose.onNodeWithContentDescription(context.getString(R.string.settings_post_line_spacing_increase)).performClick()
        val decrease = compose.onNodeWithContentDescription(context.getString(R.string.settings_post_line_spacing_decrease))
        decrease.performClick()

        compose.runOnIdle { stored = PostLineSpacing.SlightlyWide }

        compose.onNodeWithText(context.getString(R.string.settings_post_line_spacing_default)).assertIsDisplayed()
        decrease.performClick()

        compose.runOnIdle {
            assertEquals(listOf(PostLineSpacing.SlightlyWide, PostLineSpacing.Standard, PostLineSpacing.Compact), changes)
        }
    }
}
