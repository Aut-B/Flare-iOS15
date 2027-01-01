package dev.dimension.flare.ui.presenter.article

import app.cash.molecule.RecompositionMode
import app.cash.molecule.moleculeFlow
import dev.dimension.flare.RobolectricTest
import dev.dimension.flare.common.Locale
import dev.dimension.flare.data.datastore.model.AppSettings
import dev.dimension.flare.data.translation.TranslatedArticleResult
import dev.dimension.flare.ui.model.TranslationBarState
import dev.dimension.flare.ui.model.UiArticle
import dev.dimension.flare.ui.model.UiArticleBlock
import dev.dimension.flare.ui.model.uiArticleContentOf
import dev.dimension.flare.ui.render.RenderContent
import dev.dimension.flare.ui.render.RenderRun
import dev.dimension.flare.ui.render.plainText
import kotlinx.collections.immutable.persistentListOf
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
class ArticleTranslatePresenterTest : RobolectricTest() {
    private val source = article("Original")
    private val translated = article("译文")

    @Test
    fun automaticTranslationCanSwitchToOriginalAndReuseTheResult() =
        runTest {
            var requests = 0
            val observed =
                observe { _, _ ->
                    requests++
                    translated
                }
            assertEquals(translated, observed.state.article)
            observed.state.toggleTranslation()
            runCurrent()
            assertEquals(source, observed.state.article)
            assertFalse(observed.state.showTranslation)
            observed.state.toggleTranslation()
            runCurrent()
            assertEquals(translated, observed.state.article)
            assertEquals(1, requests)
        }

    @Test
    fun lateTranslationKeepsTheOriginalChoice() =
        runTest {
            val observed =
                observe { _, _ ->
                    delay(1_000)
                    translated
                }
            assertTrue(observed.state.isTranslating)
            observed.state.toggleTranslation()
            runCurrent()
            advanceTimeBy(1_001)
            runCurrent()
            assertEquals(source, observed.state.article)
            assertFalse(observed.state.isTranslating)
            observed.state.toggleTranslation()
            runCurrent()
            assertEquals(translated, observed.state.article)
        }

    @Test
    fun liveSettingsAndBilingualModeDoNotRepeatTranslation() =
        runTest {
            val config = MutableStateFlow(AppSettings.TranslateConfig())
            var requests = 0
            val observed =
                observe(config) { _, _ ->
                    requests++
                    translated
                }
            assertEquals(0, requests)
            config.value = config.value.copy(preTranslate = true)
            runCurrent()
            assertEquals(translated, observed.state.article)
            config.value = config.value.copy(showOriginalWithTranslation = true)
            runCurrent()
            assertEquals("Original\n\n译文", observed.state.article.title)
            assertEquals(
                "Original body\n\n译文 body",
                (
                    observed.state.article.content.blocks
                        .single() as UiArticleBlock.Text
                ).content.plainText(),
            )
            config.value = config.value.copy(preTranslate = false)
            runCurrent()
            assertEquals(source, observed.state.article)
            assertEquals(1, requests)
        }

    @Test
    fun matchingAndExcludedLanguagesStillAllowManualTranslation() =
        runTest {
            for (language in listOf("en-US", "zh-CN")) {
                var requests = 0
                val config =
                    MutableStateFlow(AppSettings.TranslateConfig(preTranslate = true, autoTranslateExcludedLanguages = listOf("en")))
                val observed =
                    observe(config, source.copy(sourceLanguages = persistentListOf(language))) { _, _ ->
                        requests++
                        translated
                    }
                assertEquals(0, requests)
                assertFalse(observed.state.showTranslation)
                observed.state.toggleTranslation()
                runCurrent()
                assertEquals(translated, observed.state.article)
                assertEquals(1, requests)
            }
        }

    @Test
    fun failureKeepsOriginalAndCanBeRetried() =
        runTest {
            var requests = 0
            val observed =
                observe { _, _ ->
                    if (++requests == 1) error("Unavailable") else translated
                }
            assertEquals("Unavailable", observed.state.error?.message)
            assertEquals(source, observed.state.article)
            observed.state.retry()
            runCurrent()
            assertEquals(null, observed.state.error)
            assertEquals(translated, observed.state.article)
            assertEquals(2, requests)
        }

    @Test
    fun oldProviderResponseCannotReplaceCurrentTranslation() =
        runTest {
            val config = MutableStateFlow(AppSettings.TranslateConfig(preTranslate = true))
            var requests = 0
            val observed =
                observe(config) { _, _ ->
                    if (++requests == 1) {
                        withContext(NonCancellable) { delay(2_000) }
                        article("Stale")
                    } else {
                        translated
                    }
                }
            config.value = config.value.copy(provider = AppSettings.TranslateConfig.Provider.AI)
            runCurrent()
            advanceTimeBy(2_001)
            runCurrent()
            assertEquals(translated, observed.state.article)
            assertEquals(2, requests)
        }

    @Test
    fun completedPreviousProviderNeverLeaksIntoTheNextProviderState() =
        runTest {
            val config = MutableStateFlow(AppSettings.TranslateConfig(preTranslate = true))
            var requests = 0
            val observed =
                observe(config) { _, _ ->
                    if (++requests == 1) {
                        translated
                    } else {
                        delay(1_000)
                        article("New provider")
                    }
                }
            assertEquals(translated, observed.state.article)
            val beforeChange = observed.emissions.size
            config.value = config.value.copy(provider = AppSettings.TranslateConfig.Provider.AI)
            runCurrent()
            assertTrue(observed.state.isTranslating)
            assertTrue(observed.emissions.drop(beforeChange).none { it.article == translated })
        }

    @Test
    fun failedTranslationCanRetryByTogglingBackFromOriginal() =
        runTest {
            var requests = 0
            val observed =
                observe { _, _ ->
                    if (++requests == 1) error("Unavailable") else translated
                }
            observed.state.toggleTranslation()
            runCurrent()
            assertFalse(observed.state.showTranslation)
            assertEquals(null, observed.state.error)
            observed.state.toggleTranslation()
            runCurrent()
            assertEquals(translated, observed.state.article)
            assertEquals(2, requests)
        }

    @Test
    fun translationBarTransitionsAcrossIdleTranslatingTranslatedAndIdle() =
        runTest {
            val config = MutableStateFlow(AppSettings.TranslateConfig(preTranslate = false))
            val japaneseSource =
                UiArticle(
                    key = "ja-article",
                    title = "日本語のタイトル",
                    content =
                        uiArticleContentOf(
                            listOf(
                                UiArticleBlock.Text(
                                    "body",
                                    RenderContent.Text(persistentListOf(RenderRun.Text("これは日本語の本文です"))),
                                ),
                            ),
                        ),
                )
            val observed =
                observeWithMetadata(config = config, article = japaneseSource) { _, _ ->
                    delay(1_000)
                    TranslatedArticleResult(article = translated, detectedSourceLanguage = "ja")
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
    fun translationBarShowsFailedAndPropagatesDetectedSourceLanguage() =
        runTest {
            var requests = 0
            val observed =
                observeWithMetadata { _, _ ->
                    if (++requests == 1) {
                        error("Unavailable")
                    } else {
                        TranslatedArticleResult(article = translated, detectedSourceLanguage = "fr")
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
    fun excludedLanguageStaysIdleWithoutAutoTranslating() =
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
                observeWithMetadata(
                    config = config,
                    article = source.copy(sourceLanguages = persistentListOf("en")),
                ) { _, _ ->
                    requests++
                    TranslatedArticleResult(article = translated, detectedSourceLanguage = "en")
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
    fun emptySourceLanguagesAutoSkipsWhenDetectedLanguageMatchesTarget() =
        runTest {
            var requests = 0
            val chineseArticle =
                UiArticle(
                    key = "zh-article",
                    title = "中文文章标题",
                    content =
                        uiArticleContentOf(
                            listOf(
                                UiArticleBlock.Text(
                                    "body",
                                    RenderContent.Text(persistentListOf(RenderRun.Text("这是一段简体中文正文内容"))),
                                ),
                            ),
                        ),
                )
            val observed =
                observeWithMetadata(article = chineseArticle) { _, _ ->
                    requests++
                    TranslatedArticleResult(article = translated, detectedSourceLanguage = "zh-hans")
                }
            assertEquals(0, requests)
            assertFalse(observed.state.showTranslation)
            assertEquals(null, observed.state.translationBar)
        }

    @Test
    fun onTranslationBarClickDispatchesByStatus() =
        runTest {
            val config = MutableStateFlow(AppSettings.TranslateConfig(preTranslate = false))
            var requests = 0
            val observed =
                observeWithMetadata(config = config) { _, _ ->
                    delay(1_000)
                    if (++requests == 1) {
                        error("Unavailable")
                    } else {
                        TranslatedArticleResult(article = translated, detectedSourceLanguage = "en")
                    }
                }
            assertEquals(TranslationBarState.Status.Idle, observed.state.translationBar?.status)

            // Idle -> starts translation
            observed.state.onTranslationBarClick()
            runCurrent()
            assertEquals(TranslationBarState.Status.Translating, observed.state.translationBar?.status)

            // Translating -> no-op (keeps translating)
            observed.state.onTranslationBarClick()
            runCurrent()
            assertEquals(TranslationBarState.Status.Translating, observed.state.translationBar?.status)

            // Failure -> Failed
            advanceTimeBy(1_001)
            runCurrent()
            assertEquals(TranslationBarState.Status.Failed, observed.state.translationBar?.status)

            // Failed -> retries
            observed.state.onTranslationBarClick()
            runCurrent()
            assertEquals(TranslationBarState.Status.Translating, observed.state.translationBar?.status)

            advanceTimeBy(1_001)
            runCurrent()
            assertEquals(TranslationBarState.Status.Translated, observed.state.translationBar?.status)
            assertEquals(2, requests)

            // Translated -> switches back to original (Idle)
            observed.state.onTranslationBarClick()
            runCurrent()
            assertEquals(TranslationBarState.Status.Idle, observed.state.translationBar?.status)
            assertEquals(source, observed.state.article)
        }

    private fun TestScope.observe(
        config: MutableStateFlow<AppSettings.TranslateConfig> = MutableStateFlow(AppSettings.TranslateConfig(preTranslate = true)),
        article: UiArticle = source,
        translate: suspend (UiArticle, String) -> UiArticle,
    ): Observed =
        observeWithMetadata(config = config, article = article) { item, language ->
            TranslatedArticleResult(article = translate(item, language), detectedSourceLanguage = null)
        }

    private fun TestScope.observeWithMetadata(
        config: MutableStateFlow<AppSettings.TranslateConfig> = MutableStateFlow(AppSettings.TranslateConfig(preTranslate = true)),
        article: UiArticle = source,
        translate: suspend (UiArticle, String) -> TranslatedArticleResult,
    ): Observed {
        val presenter = ArticleTranslatePresenter(article, "zh-Hans", config, translate)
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
        lateinit var state: ArticleTranslatePresenter.State
        val emissions = mutableListOf<ArticleTranslatePresenter.State>()
    }

    private fun article(title: String): UiArticle =
        UiArticle(
            key = "article",
            title = title,
            content =
                uiArticleContentOf(
                    listOf(UiArticleBlock.Text("body", RenderContent.Text(persistentListOf(RenderRun.Text("$title body"))))),
                ),
        )
}
