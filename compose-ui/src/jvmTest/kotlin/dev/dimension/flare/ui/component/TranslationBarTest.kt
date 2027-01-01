package dev.dimension.flare.ui.component

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.dimension.flare.ui.model.ClickEvent
import dev.dimension.flare.ui.model.TranslationBarState
import io.github.composefluent.FluentTheme
import org.junit.Rule
import org.junit.Test
import kotlin.test.assertEquals

class TranslationBarTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun idleRendersShowTranslationAndInvokesOnClickOnTap() {
        var clicks = 0
        compose.setContent {
            FluentTheme {
                TranslationBar(
                    state = TranslationBarState(status = TranslationBarState.Status.Idle),
                    onClick = { clicks++ },
                )
            }
        }

        compose
            .onNodeWithText("Show translation")
            .assertIsDisplayed()
            .assertHasClickAction()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .performClick()

        compose.runOnIdle { assertEquals(1, clicks) }
    }

    @Test
    fun translatingRendersProgressCopyAndDoesNotInvokeOnClickOnTap() {
        var clicks = 0
        compose.setContent {
            FluentTheme {
                TranslationBar(
                    state = TranslationBarState(status = TranslationBarState.Status.Translating),
                    onClick = { clicks++ },
                )
            }
        }

        compose
            .onNodeWithText("Translating…")
            .assertIsDisplayed()
            .assertIsNotEnabled()
            .assertHasNoClickAction()
            .performClick()

        compose.runOnIdle { assertEquals(0, clicks) }
    }

    @Test
    fun translatedWithDisplayNameRendersLanguageAndInvokesOnClickOnTap() {
        var clicks = 0
        compose.setContent {
            FluentTheme {
                TranslationBar(
                    state =
                        TranslationBarState(
                            status = TranslationBarState.Status.Translated,
                            sourceLanguageCode = "ja",
                            sourceLanguageDisplayName = "Japanese",
                        ),
                    onClick = { clicks++ },
                )
            }
        }

        compose
            .onNodeWithText("Translated from Japanese · Show original")
            .assertIsDisplayed()
            .assertHasClickAction()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .performClick()

        compose.runOnIdle { assertEquals(1, clicks) }
    }

    @Test
    fun translatedWithoutDisplayNameRendersFallbackAndInvokesOnClickOnTap() {
        var clicks = 0
        compose.setContent {
            FluentTheme {
                TranslationBar(
                    state =
                        TranslationBarState(
                            status = TranslationBarState.Status.Translated,
                            sourceLanguageDisplayName = null,
                        ),
                    onClick = { clicks++ },
                )
            }
        }

        compose
            .onNodeWithText("Translated · Show original")
            .assertIsDisplayed()
            .assertHasClickAction()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .performClick()

        compose.runOnIdle { assertEquals(1, clicks) }
    }

    @Test
    fun translatedWithBlankDisplayNameRendersFallbackAndInvokesOnClickOnTap() {
        var clicks = 0
        compose.setContent {
            FluentTheme {
                TranslationBar(
                    state =
                        TranslationBarState(
                            status = TranslationBarState.Status.Translated,
                            sourceLanguageDisplayName = "   ",
                        ),
                    onClick = { clicks++ },
                )
            }
        }

        compose
            .onNodeWithText("Translated · Show original")
            .assertIsDisplayed()
            .assertHasClickAction()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .performClick()

        compose.runOnIdle { assertEquals(1, clicks) }
    }

    @Test
    fun failedRendersRetryCopyAndInvokesOnClickOnTap() {
        var clicks = 0
        compose.setContent {
            FluentTheme {
                TranslationBar(
                    state = TranslationBarState(status = TranslationBarState.Status.Failed),
                    onClick = { clicks++ },
                )
            }
        }

        compose
            .onNodeWithText("Translation failed, tap to retry")
            .assertIsDisplayed()
            .assertHasClickAction()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .performClick()

        compose.runOnIdle { assertEquals(1, clicks) }
    }

    @Test
    fun clickEventOverloadDispatchesDeeplinkThroughLocalUriHandler() {
        val opened = mutableListOf<String>()
        val uriHandler =
            object : UriHandler {
                override fun openUri(uri: String) {
                    opened += uri
                }
            }
        compose.setContent {
            FluentTheme {
                CompositionLocalProvider(LocalUriHandler provides uriHandler) {
                    TranslationBar(
                        state =
                            TranslationBarState(
                                status = TranslationBarState.Status.Idle,
                                clickEvent = ClickEvent.Deeplink("flare://translate"),
                            ),
                    )
                }
            }
        }

        compose.onNodeWithText("Show translation").performClick()

        compose.runOnIdle { assertEquals(listOf("flare://translate"), opened) }
    }
}
