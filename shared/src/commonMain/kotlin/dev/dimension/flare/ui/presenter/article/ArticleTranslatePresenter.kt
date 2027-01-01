package dev.dimension.flare.ui.presenter.article

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import dev.dimension.flare.common.Locale
import dev.dimension.flare.data.database.cache.model.TranslationPayload
import dev.dimension.flare.data.datastore.AppDataStore
import dev.dimension.flare.data.datastore.model.AppSettings
import dev.dimension.flare.data.translation.ArticleTranslationService
import dev.dimension.flare.data.translation.PreTranslationContentRules
import dev.dimension.flare.data.translation.TranslatedArticleResult
import dev.dimension.flare.data.translation.TranslationBarPolicy
import dev.dimension.flare.data.translation.withOriginal
import dev.dimension.flare.di.koinInject
import dev.dimension.flare.ui.model.TranslationBarState
import dev.dimension.flare.ui.model.TranslationDisplayState
import dev.dimension.flare.ui.model.UiArticle
import dev.dimension.flare.ui.model.UiArticleBlock
import dev.dimension.flare.ui.model.UiState
import dev.dimension.flare.ui.presenter.PresenterBase
import dev.dimension.flare.ui.render.RenderContent
import dev.dimension.flare.ui.render.plainText
import dev.dimension.flare.ui.render.toUiPlainText
import dev.dimension.flare.ui.render.uiRichTextOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

public class ArticleTranslatePresenter(
    private val source: UiArticle,
    private val targetLanguage: String = Locale.language,
) : PresenterBase<ArticleTranslatePresenter.State>() {
    private val translationService: ArticleTranslationService by koinInject()
    private val appDataStore: AppDataStore by koinInject()
    private var config: Flow<AppSettings.TranslateConfig>? = null
    private var translate: suspend (
        UiArticle,
        String,
    ) -> TranslatedArticleResult = { article, language -> translationService.translateWithMetadata(article, language) }

    internal constructor(
        source: UiArticle,
        targetLanguage: String,
        config: Flow<AppSettings.TranslateConfig>,
        translate: suspend (UiArticle, String) -> TranslatedArticleResult,
    ) : this(source, targetLanguage) {
        this.config = config
        this.translate = translate
    }

    @Immutable
    public interface State {
        public val article: UiArticle
        public val showTranslation: Boolean
        public val isTranslating: Boolean
        public val error: Throwable?
        public val translationBar: TranslationBarState?

        public fun toggleTranslation()

        public fun retry()

        public fun onTranslationBarClick()
    }

    @Composable
    override fun body(): State {
        val settings by remember { config ?: appDataStore.appSettingsStore.data.map { it.translateConfig } }
            .collectAsState(AppSettings.TranslateConfig())
        var translationOverride by remember { mutableStateOf<Boolean?>(null) }
        var refreshKey by remember { mutableIntStateOf(0) }
        val sampleText = remember(source) { source.translationSampleText() }
        val hasTranslatableContent = remember(source, sampleText) { sampleText.isNotBlank() && source.hasTranslatableContent() }
        val autoTranslate =
            settings.preTranslate &&
                hasTranslatableContent &&
                !TranslationBarPolicy.shouldSkipAutoTranslation(
                    sourceLanguages = source.sourceLanguages,
                    sampleText = sampleText,
                    targetLanguage = targetLanguage,
                    excludedLanguages = settings.autoTranslateExcludedLanguages,
                )
        val showTranslation by rememberUpdatedState(translationOverride ?: autoTranslate)
        val result by key(source, targetLanguage, settings.provider, refreshKey) {
            produceState<UiState<TranslatedArticleResult>?>(null) {
                snapshotFlow { showTranslation }.first { it }
                value =
                    try {
                        val translated = translate(source, targetLanguage)
                        currentCoroutineContext().ensureActive()
                        UiState.Success(translated)
                    } catch (error: Throwable) {
                        if (error is CancellationException) throw error
                        currentCoroutineContext().ensureActive()
                        UiState.Error(error)
                    }
            }
        }
        val error = (result as? UiState.Error)?.throwable
        val translatedResult = (result as? UiState.Success)?.data.takeIf { showTranslation }
        val translated = translatedResult?.article
        val displayArticle =
            remember(source, translated, settings.showOriginalWithTranslation) {
                translated?.let {
                    if (settings.showOriginalWithTranslation) it.withOriginal(source) else it
                } ?: source
            }
        val displayState =
            when {
                !showTranslation -> TranslationDisplayState.Hidden
                error != null -> TranslationDisplayState.Failed
                result == null -> TranslationDisplayState.Translating
                else -> TranslationDisplayState.Translated
            }
        val translationBar =
            remember(source, sampleText, hasTranslatableContent, displayState, translatedResult?.detectedSourceLanguage, targetLanguage) {
                TranslationBarPolicy.resolve(
                    sourceLanguages = source.sourceLanguages,
                    sampleText = sampleText,
                    hasTranslatableContent = hasTranslatableContent,
                    displayState = displayState,
                    detectedSourceLanguage = translatedResult?.detectedSourceLanguage,
                    targetLanguage = targetLanguage,
                    canTriggerTranslation = true,
                )
            }
        return object : State {
            override val article = displayArticle
            override val showTranslation = showTranslation
            override val isTranslating = showTranslation && result == null
            override val error = error.takeIf { showTranslation }
            override val translationBar = translationBar

            override fun toggleTranslation() {
                translationOverride = !showTranslation
                if (!showTranslation && error != null) refreshKey++
            }

            override fun retry() {
                translationOverride = true
                refreshKey++
            }

            override fun onTranslationBarClick() {
                when (translationBar?.status) {
                    TranslationBarState.Status.Idle,
                    TranslationBarState.Status.Translated,
                    -> toggleTranslation()

                    TranslationBarState.Status.Failed -> retry()

                    TranslationBarState.Status.Translating,
                    null,
                    -> Unit
                }
            }
        }
    }
}

private fun UiArticle.translationSampleText(): String =
    buildList {
        if (title.isNotBlank()) add(title)
        content.blocks.forEach { block ->
            when (block) {
                is UiArticleBlock.Text -> {
                    val text = block.content.plainText()
                    if (text.isNotBlank()) add(text)
                }

                is UiArticleBlock.Embed -> {
                    block.title?.takeIf { it.isNotBlank() }?.let(::add)
                    block.description?.takeIf { it.isNotBlank() }?.let(::add)
                }

                else -> {}
            }
        }
    }.joinToString(separator = "\n")

private fun UiArticle.hasTranslatableContent(): Boolean {
    val fields =
        buildList {
            if (title.isNotBlank()) add(title.toUiPlainText().renderRuns.single() as RenderContent.Text)
            content.blocks.forEach { block ->
                when (block) {
                    is UiArticleBlock.Text -> {
                        add(block.content)
                    }

                    is UiArticleBlock.Embed -> {
                        block.title?.takeIf { it.isNotBlank() }?.let { add(it.toUiPlainText().renderRuns.single() as RenderContent.Text) }
                        block.description
                            ?.takeIf { it.isNotBlank() }
                            ?.let { add(it.toUiPlainText().renderRuns.single() as RenderContent.Text) }
                    }

                    else -> {}
                }
            }
        }
    return fields.isNotEmpty() && !PreTranslationContentRules.isNonTranslatableOnly(TranslationPayload(content = uiRichTextOf(fields)))
}
