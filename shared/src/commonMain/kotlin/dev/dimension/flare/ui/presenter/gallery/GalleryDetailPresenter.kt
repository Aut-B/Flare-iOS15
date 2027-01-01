package dev.dimension.flare.ui.presenter.gallery

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.paging.PagingData
import androidx.paging.cachedIn
import dev.dimension.flare.common.Locale
import dev.dimension.flare.common.PagingState
import dev.dimension.flare.common.collectAsPagingItems
import dev.dimension.flare.common.emptyFlow
import dev.dimension.flare.common.toPagingState
import dev.dimension.flare.data.database.cache.model.TranslationDisplayMode
import dev.dimension.flare.data.datasource.microblog.capabilities
import dev.dimension.flare.data.datasource.microblog.datasource.GalleryDetail
import dev.dimension.flare.data.datastore.AppDataStore
import dev.dimension.flare.data.datastore.model.AppSettings
import dev.dimension.flare.data.network.ai.AiCompletionService
import dev.dimension.flare.data.repository.AccountService
import dev.dimension.flare.data.translation.PreTranslationService
import dev.dimension.flare.data.translation.TranslationBarPolicy
import dev.dimension.flare.di.koinInject
import dev.dimension.flare.model.AccountType
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.model.TranslationBarState
import dev.dimension.flare.ui.model.TranslationDisplayState
import dev.dimension.flare.ui.model.UiState
import dev.dimension.flare.ui.model.UiTimelineV2
import dev.dimension.flare.ui.model.flatMapLatestUiState
import dev.dimension.flare.ui.model.flattenUiState
import dev.dimension.flare.ui.model.map
import dev.dimension.flare.ui.model.toUi
import dev.dimension.flare.ui.presenter.PresenterBase
import dev.dimension.flare.ui.presenter.home.detailPagingFlow
import dev.dimension.flare.ui.presenter.status.LogStatusHistoryPresenter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map

@OptIn(ExperimentalCoroutinesApi::class)
public class GalleryDetailPresenter(
    private val accountType: AccountType,
    private val statusKey: MicroBlogKey,
) : PresenterBase<GalleryDetailPresenter.State>() {
    private val accountService: AccountService by koinInject()
    private val appDataStore: AppDataStore by koinInject()
    private val preTranslationService: PreTranslationService by koinInject()
    private val aiCompletionService: AiCompletionService by koinInject()
    private var targetLanguage: String = Locale.language
    private var translateConfigFlow: Flow<AppSettings.TranslateConfig>? = null
    private var onDemandTranslate: (suspend (GalleryDetail, String) -> TranslatedGalleryResult)? = null

    internal constructor(
        accountType: AccountType,
        statusKey: MicroBlogKey,
        targetLanguage: String,
        config: Flow<AppSettings.TranslateConfig>? = null,
        translate: (suspend (GalleryDetail, String) -> TranslatedGalleryResult)? = null,
    ) : this(accountType, statusKey) {
        this.targetLanguage = targetLanguage
        this.translateConfigFlow = config
        this.onDemandTranslate = translate
    }

    private val bilingualFlow by lazy {
        appDataStore.appSettingsStore.data.map { it.translateConfig.showOriginalWithTranslation }
    }

    private val serviceFlow by lazy {
        accountService.accountServiceFlow(accountType)
    }

    private val detailCacheFlow by lazy {
        serviceFlow.flatMapLatestUiState { service ->
            val galleryDataSource =
                service.capabilities.gallery
                    ?: error("Current service does not support gallery data source")
            galleryDataSource.galleryDetail(statusKey).toUi()
        }
    }

    private val commentsFlow by lazy {
        serviceFlow.flatMapLatest { service ->
            runCatching {
                val galleryDataSource =
                    service.capabilities.gallery
                        ?: error("Current service does not support gallery data source")
                detailPagingFlow { galleryDataSource.galleryComments(statusKey) }
            }.getOrElse {
                PagingData.emptyFlow(isError = true)
            }
        }
    }

    private val recommendationsFlow by lazy {
        serviceFlow.flatMapLatest { service ->
            runCatching {
                val galleryDataSource =
                    service.capabilities.gallery
                        ?: error("Current service does not support gallery data source")
                detailPagingFlow { galleryDataSource.galleryRecommendations(statusKey) }
            }.getOrElse {
                PagingData.emptyFlow(isError = true)
            }
        }
    }

    @Immutable
    public interface State {
        public val detail: UiState<GalleryDetail>
        public val comments: PagingState<UiTimelineV2>
        public val recommendations: PagingState<UiTimelineV2>
        public val translationBar: TranslationBarState?

        public fun onTranslationBarClick()
    }

    @Composable
    override fun body(): State {
        val scope = rememberCoroutineScope()
        val detail by detailCacheFlow.flattenUiState()
        val showOriginal by bilingualFlow.collectAsState(false)
        val loadedDetail = (detail as? UiState.Success)?.data
        val onDemandState =
            if (loadedDetail != null && loadedDetail.translation == null) {
                key(loadedDetail.statusKey, targetLanguage) {
                    remember(loadedDetail.statusKey, targetLanguage) {
                        GalleryOnDemandTranslatePresenter(
                            targetLanguage = targetLanguage,
                            config = translateConfigFlow ?: appDataStore.appSettingsStore.data.map { it.translateConfig },
                            translate =
                                onDemandTranslate ?: { item, language ->
                                    translateGalleryDetail(
                                        detail = item,
                                        targetLanguage = language,
                                        appDataStore = appDataStore,
                                        aiCompletionService = aiCompletionService,
                                    )
                                },
                        )
                    }.present(loadedDetail)
                }
            } else {
                null
            }
        val displayedDetail =
            if (onDemandState != null) {
                UiState.Success(onDemandState.detail)
            } else {
                remember(detail, showOriginal) { detail.map { it.withTranslation(showOriginal) } }
            }
        val translationBar =
            when {
                onDemandState != null -> {
                    onDemandState.translationBar
                }

                loadedDetail?.translation != null -> {
                    remember(loadedDetail, targetLanguage) {
                        val translation = loadedDetail.translation
                        val sampleText = loadedDetail.translationSampleText()
                        val hasTranslatableContent = sampleText.isNotBlank() && loadedDetail.hasTranslatableContent()
                        TranslationBarPolicy.resolve(
                            sourceLanguages = loadedDetail.sourceLanguages,
                            sampleText = sampleText,
                            hasTranslatableContent = hasTranslatableContent,
                            displayState = translation.state,
                            detectedSourceLanguage = translation.detectedSourceLanguage,
                            targetLanguage = targetLanguage,
                            canTriggerTranslation = translation.canTriggerTranslation,
                            suppressedAsUnchangedOrSameLanguage = translation.suppressedAsUnchangedOrSameLanguage,
                        )
                    }
                }

                else -> {
                    null
                }
            }
        val comments =
            remember(commentsFlow, scope) {
                commentsFlow.cachedIn(scope)
            }.collectAsPagingItems()
                .toPagingState()
        val recommendations =
            remember(recommendationsFlow, scope) {
                recommendationsFlow.cachedIn(scope)
            }.collectAsPagingItems()
                .toPagingState()

        remember { LogStatusHistoryPresenter(accountType = accountType, statusKey = statusKey) }.body()

        return object : State {
            override val detail: UiState<GalleryDetail> = displayedDetail
            override val comments: PagingState<UiTimelineV2> = comments
            override val recommendations: PagingState<UiTimelineV2> = recommendations
            override val translationBar: TranslationBarState? = translationBar

            override fun onTranslationBarClick() {
                val bar = translationBar ?: return
                when {
                    onDemandState != null -> {
                        onDemandState.onTranslationBarClick()
                    }

                    loadedDetail?.translation != null -> {
                        when (bar.status) {
                            TranslationBarState.Status.Idle,
                            TranslationBarState.Status.Failed,
                            -> {
                                preTranslationService.setStatusDisplayMode(
                                    accountType = loadedDetail.accountType,
                                    statusKey = loadedDetail.statusKey,
                                    mode = TranslationDisplayMode.Translated,
                                )
                                preTranslationService.retryStatus(
                                    accountType = loadedDetail.accountType,
                                    statusKey = loadedDetail.statusKey,
                                )
                            }

                            TranslationBarState.Status.Translated -> {
                                preTranslationService.setStatusDisplayMode(
                                    accountType = loadedDetail.accountType,
                                    statusKey = loadedDetail.statusKey,
                                    mode = TranslationDisplayMode.Original,
                                )
                            }

                            TranslationBarState.Status.Translating -> Unit
                        }
                    }
                }
            }
        }
    }
}

internal class GalleryOnDemandTranslatePresenter(
    private val targetLanguage: String,
    private val config: Flow<AppSettings.TranslateConfig>,
    private val translate: suspend (GalleryDetail, String) -> TranslatedGalleryResult,
) {
    @Immutable
    interface State {
        val detail: GalleryDetail
        val showTranslation: Boolean
        val isTranslating: Boolean
        val error: Throwable?
        val translationBar: TranslationBarState?

        fun toggleTranslation()

        fun retry()

        fun onTranslationBarClick()
    }

    @Composable
    fun present(source: GalleryDetail): State {
        val settings by remember(config) { config }.collectAsState(AppSettings.TranslateConfig())
        var translationOverride by remember { mutableStateOf<Boolean?>(null) }
        var refreshKey by remember { mutableIntStateOf(0) }
        val sampleText = remember(source.title, source.content) { source.translationSampleText() }
        val hasTranslatableContent =
            remember(source.title, source.content, sampleText) {
                sampleText.isNotBlank() && source.hasTranslatableContent()
            }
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
        val result by key(source.statusKey, source.title, source.content, targetLanguage, settings.provider, refreshKey) {
            produceState<UiState<TranslatedGalleryResult>?>(null) {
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
        val displayDetail =
            remember(source, translatedResult, settings.showOriginalWithTranslation) {
                translatedResult?.let {
                    source.copy(translation = it.detail.translation).withTranslation(settings.showOriginalWithTranslation)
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
            remember(
                source.sourceLanguages,
                sampleText,
                hasTranslatableContent,
                displayState,
                translatedResult?.detectedSourceLanguage,
                targetLanguage,
            ) {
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
            override val detail = displayDetail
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
