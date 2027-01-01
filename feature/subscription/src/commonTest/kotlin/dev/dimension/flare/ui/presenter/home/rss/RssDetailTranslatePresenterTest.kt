package dev.dimension.flare.ui.presenter.home.rss

import app.cash.molecule.RecompositionMode
import app.cash.molecule.moleculeFlow
import dev.dimension.flare.common.Locale
import dev.dimension.flare.data.datastore.model.AppSettings
import dev.dimension.flare.data.translation.HtmlArticleTranslationService
import dev.dimension.flare.ui.model.TranslationBarState
import dev.dimension.flare.ui.model.UiState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class RssDetailTranslatePresenterTest {
    @Test
    fun automaticTranslationCanReturnToOriginalAndReuseItsResult() =
        runTest {
            var requests = 0
            val presenter =
                RssDetailTranslatePresenter(
                    htmlContent = "<p>Original article</p>",
                    title = "Original title",
                    targetLanguage = "zh-Hans",
                    sourceLanguage = "en",
                    config = MutableStateFlow(AppSettings.TranslateConfig(preTranslate = true)),
                    translate = { _, _, _ ->
                        requests++
                        HtmlArticleTranslationService.TranslatedHtmlResult(
                            html = UiState.Success("<p>文章译文</p>"),
                            title = UiState.Success("标题译文"),
                            detectedSourceLanguage = "en",
                        )
                    },
                )
            lateinit var state: RssDetailTranslatePresenter.State
            val emissions = mutableListOf<RssDetailTranslatePresenter.State>()
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                moleculeFlow(RecompositionMode.Immediate) { presenter.body() }.collect { state = it }
            }
            runCurrent()
            assertTrue(state.showTranslation)
            assertEquals("<p>文章译文</p>", state.translatedHtml)

            state.toggleTranslation()
            runCurrent()
            assertFalse(state.showTranslation)
            assertEquals(null, state.translatedHtml)
            assertEquals(null, state.translatedTitle)

            state.toggleTranslation()
            runCurrent()
            assertEquals("<p>文章译文</p>", state.translatedHtml)
            assertEquals(1, requests)
        }

    @Test
    fun lateTranslationDoesNotOverrideOriginalChoice() =
        runTest {
            val observed =
                observe { _, _, _ ->
                    delay(1_000)
                    translated()
                }
            assertTrue(observed.state.isTranslating)
            observed.state.toggleTranslation()
            runCurrent()
            advanceTimeBy(1_001)
            runCurrent()
            assertFalse(observed.state.showTranslation)
            assertEquals("<p>Original article</p>", observed.state.displayHtml)
            observed.state.toggleTranslation()
            runCurrent()
            assertEquals("<p>文章译文</p>", observed.state.displayHtml)
        }

    @Test
    fun settingsChangesApplyWithoutRequestingAgain() =
        runTest {
            val config = MutableStateFlow(AppSettings.TranslateConfig())
            var requests = 0
            val observed =
                observe(config) { _, _, _ ->
                    requests++
                    translated()
                }
            assertFalse(observed.state.showTranslation)
            assertEquals(0, requests)
            config.value = config.value.copy(preTranslate = true)
            runCurrent()
            assertEquals("<p>文章译文</p>", observed.state.displayHtml)
            config.value = config.value.copy(showOriginalWithTranslation = true)
            runCurrent()
            assertEquals("<p>Original article</p><hr/><p>文章译文</p>", observed.state.displayHtml)
            config.value = config.value.copy(preTranslate = false)
            runCurrent()
            assertEquals("<p>Original article</p>", observed.state.displayHtml)
            assertEquals(1, requests)
        }

    @Test
    fun excludedOrMatchingLanguageCanStillBeTranslatedManually() =
        runTest {
            for (language in listOf("en-US", "zh-CN")) {
                var requests = 0
                val config =
                    MutableStateFlow(AppSettings.TranslateConfig(preTranslate = true, autoTranslateExcludedLanguages = listOf("en")))
                val observed =
                    observe(config, language) { _, _, _ ->
                        requests++
                        translated()
                    }
                assertFalse(observed.state.showTranslation)
                assertEquals(0, requests)
                observed.state.toggleTranslation()
                runCurrent()
                assertTrue(observed.state.showTranslation)
                assertEquals(1, requests)
            }
        }

    @Test
    fun failedTranslationCanBeRetried() =
        runTest {
            var requests = 0
            val observed =
                observe { _, _, _ ->
                    if (++requests == 1) {
                        UiState.Error<String>(IllegalStateException("Unavailable")) to
                            UiState.Error<String>(IllegalStateException("Unavailable"))
                    } else {
                        translated()
                    }
                }
            assertEquals("Unavailable", observed.state.error?.message)
            assertEquals("<p>Original article</p>", observed.state.displayHtml)
            observed.state.retry()
            runCurrent()
            assertEquals(null, observed.state.error)
            assertEquals("<p>文章译文</p>", observed.state.displayHtml)
            assertEquals(2, requests)
        }

    @Test
    fun responseFromPreviousProviderCannotReplaceCurrentTranslation() =
        runTest {
            val config = MutableStateFlow(AppSettings.TranslateConfig(preTranslate = true))
            var requests = 0
            val observed =
                observe(config) { _, _, _ ->
                    if (++requests == 1) {
                        withContext(NonCancellable) { delay(2_000) }
                        UiState.Success("stale") to UiState.Success("stale")
                    } else {
                        translated()
                    }
                }
            config.value = config.value.copy(provider = AppSettings.TranslateConfig.Provider.AI)
            runCurrent()
            advanceTimeBy(2_001)
            runCurrent()
            assertEquals("<p>文章译文</p>", observed.state.displayHtml)
            assertEquals(2, requests)
        }

    @Test
    fun completedPreviousProviderNeverLeaksIntoTheNextProviderState() =
        runTest {
            val config = MutableStateFlow(AppSettings.TranslateConfig(preTranslate = true))
            var requests = 0
            val observed =
                observe(config) { _, _, _ ->
                    if (++requests == 1) {
                        translated()
                    } else {
                        delay(1_000)
                        UiState.Success("<p>新供应商</p>") to UiState.Success("新标题")
                    }
                }
            assertEquals("<p>文章译文</p>", observed.state.translatedHtml)
            val beforeChange = observed.emissions.size
            config.value = config.value.copy(provider = AppSettings.TranslateConfig.Provider.AI)
            runCurrent()
            assertTrue(observed.state.isTranslating)
            assertTrue(observed.emissions.drop(beforeChange).none { it.translatedHtml == "<p>文章译文</p>" })
        }

    @Test
    fun failedTranslationCanRetryByTogglingBackFromOriginal() =
        runTest {
            var requests = 0
            val observed =
                observe { _, _, _ ->
                    if (++requests == 1) {
                        UiState.Error<String>(IllegalStateException("Unavailable")) to
                            UiState.Error<String>(IllegalStateException("Unavailable"))
                    } else {
                        translated()
                    }
                }
            observed.state.toggleTranslation()
            runCurrent()
            assertFalse(observed.state.showTranslation)
            assertEquals(null, observed.state.error)
            observed.state.toggleTranslation()
            runCurrent()
            assertEquals("<p>文章译文</p>", observed.state.translatedHtml)
            assertEquals(2, requests)
        }

    @Test
    fun translationBarTransitionsAcrossIdleTranslatingTranslatedAndIdle() =
        runTest {
            val config = MutableStateFlow(AppSettings.TranslateConfig(preTranslate = false))
            val observed =
                observeWithMetadata(
                    config = config,
                    htmlContent = "<p>これは日本語の記事本文です</p>",
                    title = "日本語のタイトル",
                    sourceLanguage = null,
                ) { _, _, _ ->
                    delay(1_000)
                    HtmlArticleTranslationService.TranslatedHtmlResult(
                        html = UiState.Success("<p>文章译文</p>"),
                        title = UiState.Success("标题译文"),
                        detectedSourceLanguage = "ja",
                    )
                }
            assertEquals(
                TranslationBarState(
                    status = TranslationBarState.Status.Idle,
                    sourceLanguageCode = "ja",
                ),
                observed.state.translationBar,
            )

            observed.state.toggleTranslation()
            runCurrent()
            assertEquals(TranslationBarState.Status.Translating, observed.state.translationBar?.status)

            advanceTimeBy(1_001)
            runCurrent()
            assertEquals(
                TranslationBarState(
                    status = TranslationBarState.Status.Translated,
                    sourceLanguageCode = "ja",
                    sourceLanguageDisplayName = Locale.displayLanguageName("ja"),
                ),
                observed.state.translationBar,
            )

            observed.state.toggleTranslation()
            runCurrent()
            assertEquals(
                TranslationBarState(
                    status = TranslationBarState.Status.Idle,
                    sourceLanguageCode = "ja",
                ),
                observed.state.translationBar,
            )
        }

    @Test
    fun translationBarPropagatesDetectedSourceLanguageAndShowsFailedOnError() =
        runTest {
            var requests = 0
            val observed =
                observeWithMetadata(sourceLanguage = null) { _, _, _ ->
                    if (++requests == 1) {
                        HtmlArticleTranslationService.TranslatedHtmlResult(
                            html = UiState.Error(IllegalStateException("Unavailable")),
                            title = UiState.Error(IllegalStateException("Unavailable")),
                        )
                    } else {
                        HtmlArticleTranslationService.TranslatedHtmlResult(
                            html = UiState.Success("<p>文章译文</p>"),
                            title = UiState.Success("标题译文"),
                            detectedSourceLanguage = "fr",
                        )
                    }
                }
            assertEquals(TranslationBarState.Status.Failed, observed.state.translationBar?.status)

            observed.state.retry()
            runCurrent()
            assertEquals(
                TranslationBarState(
                    status = TranslationBarState.Status.Translated,
                    sourceLanguageCode = "fr",
                    sourceLanguageDisplayName = Locale.displayLanguageName("fr"),
                ),
                observed.state.translationBar,
            )
        }

    @Test
    fun excludedLanguageKeepsIdleTranslationBarWithoutAutoTranslating() =
        runTest {
            var requests = 0
            val config =
                MutableStateFlow(
                    AppSettings.TranslateConfig(
                        preTranslate = true,
                        autoTranslateExcludedLanguages = listOf("en"),
                    ),
                )
            val observed =
                observeWithMetadata(config = config, sourceLanguage = "en") { _, _, _ ->
                    requests++
                    HtmlArticleTranslationService.TranslatedHtmlResult(
                        html = UiState.Success("<p>文章译文</p>"),
                        title = UiState.Success("标题译文"),
                        detectedSourceLanguage = "en",
                    )
                }
            assertEquals(0, requests)
            assertFalse(observed.state.showTranslation)
            assertEquals(
                TranslationBarState(
                    status = TranslationBarState.Status.Idle,
                    sourceLanguageCode = "en",
                ),
                observed.state.translationBar,
            )
        }

    @Test
    fun emptySourceLanguageAutoSkipsWhenHtmlMatchesTarget() =
        runTest {
            var requests = 0
            val observed =
                observeWithMetadata(
                    htmlContent = "<p>这是一段简体中文正文内容</p>",
                    title = "中文标题",
                    sourceLanguage = null,
                ) { _, _, _ ->
                    requests++
                    HtmlArticleTranslationService.TranslatedHtmlResult(
                        html = UiState.Success("<p>文章译文</p>"),
                        title = UiState.Success("标题译文"),
                        detectedSourceLanguage = "zh-hans",
                    )
                }
            assertEquals(0, requests)
            assertFalse(observed.state.showTranslation)
            assertEquals(null, observed.state.translationBar)
        }

    @Test
    fun nonTranslatableOnlyHtmlSkipsAutoTranslationAndHidesBar() =
        runTest {
            for (html in listOf(
                "<p>https://example.com @alice #art 😂🔥</p>",
                "<pre><code>val x = 1</code></pre>",
            )) {
                var requests = 0
                val observed =
                    observeWithMetadata(
                        htmlContent = html,
                        title = "",
                        sourceLanguage = null,
                    ) { _, _, _ ->
                        requests++
                        HtmlArticleTranslationService.TranslatedHtmlResult(
                            html = UiState.Success("<p>文章译文</p>"),
                            title = UiState.Success("标题译文"),
                        )
                    }
                assertEquals(0, requests, html)
                assertFalse(observed.state.showTranslation, html)
                assertEquals(null, observed.state.translationBar, html)
            }
        }

    @Test
    fun onTranslationBarClickDispatchesByStatus() =
        runTest {
            val config = MutableStateFlow(AppSettings.TranslateConfig(preTranslate = false))
            var requests = 0
            val observed =
                observeWithMetadata(config = config) { _, _, _ ->
                    delay(1_000)
                    if (++requests == 1) {
                        HtmlArticleTranslationService.TranslatedHtmlResult(
                            html = UiState.Error(IllegalStateException("Unavailable")),
                            title = UiState.Error(IllegalStateException("Unavailable")),
                        )
                    } else {
                        HtmlArticleTranslationService.TranslatedHtmlResult(
                            html = UiState.Success("<p>文章译文</p>"),
                            title = UiState.Success("标题译文"),
                            detectedSourceLanguage = "en",
                        )
                    }
                }
            assertEquals(TranslationBarState.Status.Idle, observed.state.translationBar?.status)

            observed.state.onTranslationBarClick()
            runCurrent()
            assertEquals(TranslationBarState.Status.Translating, observed.state.translationBar?.status)

            observed.state.onTranslationBarClick()
            runCurrent()
            assertEquals(TranslationBarState.Status.Translating, observed.state.translationBar?.status)

            advanceTimeBy(1_001)
            runCurrent()
            assertEquals(TranslationBarState.Status.Failed, observed.state.translationBar?.status)

            observed.state.onTranslationBarClick()
            runCurrent()
            assertEquals(TranslationBarState.Status.Translating, observed.state.translationBar?.status)

            advanceTimeBy(1_001)
            runCurrent()
            assertEquals(TranslationBarState.Status.Translated, observed.state.translationBar?.status)
            assertEquals(2, requests)

            observed.state.onTranslationBarClick()
            runCurrent()
            assertEquals(TranslationBarState.Status.Idle, observed.state.translationBar?.status)
            assertEquals("<p>Original article</p>", observed.state.displayHtml)
        }

    private fun translated(): Pair<UiState<String>, UiState<String>> = UiState.Success("<p>文章译文</p>") to UiState.Success("标题译文")

    private fun TestScope.observe(
        config: MutableStateFlow<AppSettings.TranslateConfig> = MutableStateFlow(AppSettings.TranslateConfig(preTranslate = true)),
        sourceLanguage: String = "en",
        translate: suspend (String, String, String) -> Pair<UiState<String>, UiState<String>>,
    ): Observed =
        observeWithMetadata(config = config, sourceLanguage = sourceLanguage) { html, title, language ->
            val pair = translate(html, title, language)
            HtmlArticleTranslationService.TranslatedHtmlResult(
                html = pair.first,
                title = pair.second,
                detectedSourceLanguage = null,
            )
        }

    private fun TestScope.observeWithMetadata(
        config: MutableStateFlow<AppSettings.TranslateConfig> = MutableStateFlow(AppSettings.TranslateConfig(preTranslate = true)),
        htmlContent: String = "<p>Original article</p>",
        title: String = "Original title",
        sourceLanguage: String? = "en",
        translate: suspend (String, String, String) -> HtmlArticleTranslationService.TranslatedHtmlResult,
    ): Observed {
        val presenter =
            RssDetailTranslatePresenter(htmlContent, title, "zh-Hans", sourceLanguage, config, translate)
        val observed = Observed()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            moleculeFlow(RecompositionMode.Immediate) { presenter.body() }.collect {
                observed.state = it
                observed.emissions.add(it)
            }
        }
        runCurrent()
        return observed
    }

    private class Observed {
        lateinit var state: RssDetailTranslatePresenter.State
        val emissions = mutableListOf<RssDetailTranslatePresenter.State>()
    }
}
