package dev.dimension.flare.ui.screen.settings

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.dimension.flare.ui.theme.FlareTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class AiConfigTextSettingTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun displaysErrorAndInvokesRetryCallback() {
        var retries = 0
        compose.setContent {
            FlareTheme(isDarkTheme = false) {
                AiConfigTextSetting(
                    title = "Model",
                    value = "",
                    errorMessage = "Failed to load models: CLEARTEXT communication to 127.0.0.1 not permitted",
                    onRetry = { retries++ },
                    onConfirm = {},
                )
            }
        }

        compose
            .onNodeWithText("Failed to load models: CLEARTEXT communication to 127.0.0.1 not permitted")
            .assertExists()
        compose.onNodeWithText("Retry").performClick()
        compose.runOnIdle { assertEquals(1, retries) }
    }
}
