package dev.dimension.flare.ui.presenter.gallery

import androidx.room3.Room
import app.cash.molecule.RecompositionMode
import app.cash.molecule.moleculeFlow
import dev.dimension.flare.RobolectricTest
import dev.dimension.flare.common.Cacheable
import dev.dimension.flare.common.Locale
import dev.dimension.flare.common.OnDeviceAI
import dev.dimension.flare.createTestFileSystem
import dev.dimension.flare.createTestRootPath
import dev.dimension.flare.data.database.cache.CacheDatabase
import dev.dimension.flare.data.database.cache.model.TranslationDisplayMode
import dev.dimension.flare.data.database.createDatabaseDriver
import dev.dimension.flare.data.datasource.microblog.DataSourceCapabilityProvider
import dev.dimension.flare.data.datasource.microblog.DataSourceCapabilitySet
import dev.dimension.flare.data.datasource.microblog.MicroblogDataSource
import dev.dimension.flare.data.datasource.microblog.ProfileTab
import dev.dimension.flare.data.datasource.microblog.datasource.GalleryDataSource
import dev.dimension.flare.data.datasource.microblog.datasource.GalleryDetail
import dev.dimension.flare.data.datasource.microblog.datasource.GalleryOrientation
import dev.dimension.flare.data.datasource.microblog.paging.PagingRequest
import dev.dimension.flare.data.datasource.microblog.paging.PagingResult
import dev.dimension.flare.data.datasource.microblog.paging.RemoteLoader
import dev.dimension.flare.data.datastore.AppDataStore
import dev.dimension.flare.data.datastore.model.AppSettings
import dev.dimension.flare.data.io.OkioFileStorage
import dev.dimension.flare.data.network.ai.AiCompletionService
import dev.dimension.flare.data.network.ai.OpenAIService
import dev.dimension.flare.data.repository.AccountMicroblogDataSource
import dev.dimension.flare.data.repository.AccountService
import dev.dimension.flare.data.translation.NoopPreTranslationService
import dev.dimension.flare.data.translation.PluginTranslationProvider
import dev.dimension.flare.data.translation.PluginTranslationService
import dev.dimension.flare.data.translation.PreTranslationService
import dev.dimension.flare.deleteTestRootPath
import dev.dimension.flare.di.startKoin
import dev.dimension.flare.di.testSingle
import dev.dimension.flare.media.UgoiraMetadata
import dev.dimension.flare.memoryDatabaseBuilder
import dev.dimension.flare.model.AccountType
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.model.ClickEvent
import dev.dimension.flare.ui.model.DeeplinkEvent
import dev.dimension.flare.ui.model.TranslationBarState
import dev.dimension.flare.ui.model.TranslationDisplayState
import dev.dimension.flare.ui.model.UiAccount
import dev.dimension.flare.ui.model.UiHashtag
import dev.dimension.flare.ui.model.UiMedia
import dev.dimension.flare.ui.model.UiProfile
import dev.dimension.flare.ui.model.UiState
import dev.dimension.flare.ui.model.UiTimelineV2
import dev.dimension.flare.ui.render.RenderContent
import dev.dimension.flare.ui.render.RenderRun
import dev.dimension.flare.ui.render.TranslationDocument
import dev.dimension.flare.ui.render.TranslationTokenKind
import dev.dimension.flare.ui.render.parseHtml
import dev.dimension.flare.ui.render.toUi
import dev.dimension.flare.ui.render.toUiPlainText
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.KSerializer
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class GalleryTranslationTest : RobolectricTest() {
    @Test
    fun displaysCachedTitleAndCaptionWithoutReplacingMediaOrBookmark() {
        val source = detail()
        val displayed = source.withTranslation(false)
        assertEquals("翻译标题", displayed.title)
        assertSame(source.translation?.content, displayed.content)
        assertSame(source.images, displayed.images)
        assertSame(source.images.first(), displayed.images.first())
        assertSame(source.bookmarkAction, displayed.bookmarkAction)
        assertSame(source.matrix, displayed.matrix)
        assertIs<DeeplinkEvent.TranslationEvent.ShowOriginalStatus>(displayed.translationEvent())
    }

    @Test
    fun originalModeKeepsCachedTranslationAndCanDisplayItAgain() {
        val source = detail()
        val original = source.copy(translation = source.translation!!.copy(state = TranslationDisplayState.Hidden))
        assertSame(original, original.withTranslation(false))
        assertEquals("原文标题", original.title)
        assertEquals("翻译标题", original.translation?.title)
        assertIs<DeeplinkEvent.TranslationEvent.TranslateStatus>(original.translationEvent())
        assertEquals("翻译标题", original.copy(translation = source.translation).withTranslation(false).title)
    }

    @Test
    fun bilingualModePreservesOriginalRichTextAndTagTargets() {
        val source = detail()
        val displayed = source.withTranslation(true)
        assertEquals("原文标题\n翻译标题", displayed.title)
        assertEquals(source.content!!.renderRuns + source.translation!!.content!!.renderRuns, displayed.content!!.renderRuns)
        val tag =
            displayed.content
                .renderRuns
                .filterIsInstance<RenderContent.Text>()
                .flatMap { it.runs }
                .filterIsInstance<RenderRun.Text>()
                .first { it.text == "#風景" }
        assertEquals("https://example.com/search?q=original", tag.style.link)
        assertEquals("原文标题", source.title)
    }

    @Test
    fun cachedTranslationKeepsCompleteOriginalTagLabelsAndSearchTargets() {
        for (tag in listOf("Hatsune Miku", "C++ / C#")) {
            val target = "https://example.com/search?q=original"
            val original = parseHtml("<p>Original caption</p><a href=\"$target\">#$tag</a>").toUi()
            val cached = parseHtml("<p>翻译说明</p><a href=\"$target\">#Hatsune 翻译后的标签</a>").toUi()
            val source = detail().let { it.copy(content = original, translation = it.translation!!.copy(content = cached)) }
            val displayed = source.withTranslation(false)
            val runs =
                displayed.content!!
                    .renderRuns
                    .filterIsInstance<RenderContent.Text>()
                    .flatMap { it.runs }
            val linkedTag = runs.filterIsInstance<RenderRun.Text>().single { it.style.link == target }
            assertEquals("#$tag", linkedTag.text)
            assertEquals(target, linkedTag.style.link)
            assertEquals(
                "翻译说明",
                (displayed.content.renderRuns.first() as RenderContent.Text)
                    .runs
                    .filterIsInstance<RenderRun.Text>()
                    .single()
                    .text,
            )
            assertSame(cached, source.translation?.content)
        }
    }

    @Test
    fun missingTranslatedFieldsFallBackToOriginal() {
        val source = detail().let { it.copy(translation = it.translation!!.copy(title = null, content = null)) }
        val displayed = source.withTranslation(false)
        assertEquals(source.title, displayed.title)
        assertSame(source.content, displayed.content)
    }

    @Test
    fun loadingAndFailureKeepOriginalAndExposeCorrectAction() {
        val source = detail()
        val loading = source.copy(translation = source.translation!!.copy(state = TranslationDisplayState.Translating))
        val failed = source.copy(translation = source.translation.copy(state = TranslationDisplayState.Failed))
        assertSame(loading, loading.withTranslation(false))
        assertIs<DeeplinkEvent.TranslationEvent.ShowOriginalStatus>(loading.translationEvent())
        assertSame(failed, failed.withTranslation(false))
        assertIs<DeeplinkEvent.TranslationEvent.RetryStatus>(failed.translationEvent())
    }

    @Test
    fun bookmarkRefreshKeepsTranslationAndMedia() {
        val source = detail()
        val refreshed = source.copy(isBookmarked = true)
        assertEquals("翻译标题", refreshed.withTranslation(false).title)
        assertSame(source.images, refreshed.withTranslation(false).images)
        assertEquals(true, refreshed.withTranslation(false).isBookmarked)
    }

    @Test
    fun pluginGalleryWithoutTranslationRemainsUnchangedAndDecodes() {
        val source = detail().copy(translation = null)
        val json = Json.encodeToString(source)
        val decoded = Json.decodeFromString<GalleryDetail>(json)
        assertEquals(null, decoded.translation)
        assertSame(source, source.withTranslation(true))
        assertEquals(ClickEvent.Noop, source.translationAction)
    }

    @Test
    fun translationMetadataSurvivesSerialization() {
        val source =
            detail().let {
                it.copy(
                    sourceLanguages = persistentListOf("ja"),
                    translation = it.translation!!.copy(detectedSourceLanguage = "ja"),
                )
            }
        assertEquals(source, Json.decodeFromString<GalleryDetail>(Json.encodeToString(source)))
    }

    @Test
    fun guestAccountStillProducesTranslationAction() {
        val guest = AccountType.GuestPlugin("pixiv", "pixiv.net")
        val source = detail().copy(accountType = guest)
        assertIs<DeeplinkEvent.TranslationEvent.ShowOriginalStatus>(source.translationEvent())
    }

    @Test
    fun pixivGalleryDetailPresenterExposesTranslationBarAndDispatchesToPreTranslationService() =
        runTest {
            val detailFlow =
                MutableStateFlow(
                    detail().copy(
                        title = "日本語のタイトル",
                        content = "日本語の説明文".toUiPlainText(),
                        translation =
                            GalleryDetail.Translation(
                                title = null,
                                content = null,
                                state = TranslationDisplayState.Hidden,
                            ),
                    ),
                )
            val calls = mutableListOf<String>()
            val fakePreTranslationService =
                object : PreTranslationService by NoopPreTranslationService {
                    override fun retryStatus(
                        accountType: AccountType,
                        statusKey: MicroBlogKey,
                    ) {
                        calls += "retry:$accountType:$statusKey"
                    }

                    override fun setStatusDisplayMode(
                        accountType: AccountType,
                        statusKey: MicroBlogKey,
                        mode: TranslationDisplayMode,
                    ) {
                        calls += "mode:$accountType:$statusKey:$mode"
                    }
                }
            withGalleryKoin(detailFlow, fakePreTranslationService) { presenterScope ->
                val presenter =
                    GalleryDetailPresenter(
                        accountType = detailFlow.value.accountType,
                        statusKey = detailFlow.value.statusKey,
                        targetLanguage = "en",
                    )
                var latest: GalleryDetailPresenter.State? = null
                presenterScope.launch {
                    moleculeFlow(RecompositionMode.Immediate) { presenter.body() }.collect { latest = it }
                }
                runCurrent()

                // Idle -> click triggers Translated mode + retryStatus
                assertEquals(
                    TranslationBarState(
                        status = TranslationBarState.Status.Idle,
                        sourceLanguageCode = "ja",
                        clickEvent = ClickEvent.Noop,
                    ),
                    latest?.translationBar,
                )
                latest?.onTranslationBarClick()
                assertEquals(
                    listOf(
                        "mode:${detailFlow.value.accountType}:${detailFlow.value.statusKey}:${TranslationDisplayMode.Translated}",
                        "retry:${detailFlow.value.accountType}:${detailFlow.value.statusKey}",
                    ),
                    calls,
                )
                calls.clear()

                // Translating -> click is a no-op
                detailFlow.value =
                    detailFlow.value.copy(
                        translation = detailFlow.value.translation!!.copy(state = TranslationDisplayState.Translating),
                    )
                runCurrent()
                assertEquals(TranslationBarState.Status.Translating, latest?.translationBar?.status)
                latest?.onTranslationBarClick()
                assertEquals(emptyList(), calls)

                // Translated -> carries detectedSourceLanguage display name; click sets Original mode
                detailFlow.value =
                    detailFlow.value.copy(
                        translation =
                            GalleryDetail.Translation(
                                title = "Japanese title",
                                content = "Japanese caption".toUiPlainText(),
                                state = TranslationDisplayState.Translated,
                                detectedSourceLanguage = "ja",
                            ),
                    )
                runCurrent()
                assertEquals(TranslationBarState.Status.Translated, latest?.translationBar?.status)
                assertEquals("ja", latest?.translationBar?.sourceLanguageCode)
                assertEquals(Locale.displayLanguageName("ja"), latest?.translationBar?.sourceLanguageDisplayName)
                latest?.onTranslationBarClick()
                assertEquals(
                    listOf("mode:${detailFlow.value.accountType}:${detailFlow.value.statusKey}:${TranslationDisplayMode.Original}"),
                    calls,
                )
                calls.clear()

                // Failed -> click triggers Translated mode + retryStatus
                detailFlow.value =
                    detailFlow.value.copy(
                        translation = detailFlow.value.translation!!.copy(state = TranslationDisplayState.Failed),
                    )
                runCurrent()
                assertEquals(TranslationBarState.Status.Failed, latest?.translationBar?.status)
                latest?.onTranslationBarClick()
                assertEquals(
                    listOf(
                        "mode:${detailFlow.value.accountType}:${detailFlow.value.statusKey}:${TranslationDisplayMode.Translated}",
                        "retry:${detailFlow.value.accountType}:${detailFlow.value.statusKey}",
                    ),
                    calls,
                )
            }
        }

    @Test
    fun pixivGalleryDetailPresenterHidesTranslationBarWhenSuppressed() =
        runTest {
            val detailFlow =
                MutableStateFlow(
                    detail().copy(
                        title = "WIP",
                        content = null,
                        sourceLanguages = persistentListOf(),
                        translation =
                            GalleryDetail.Translation(
                                title = null,
                                content = null,
                                state = TranslationDisplayState.Hidden,
                                suppressedAsUnchangedOrSameLanguage = true,
                                canTriggerTranslation = false,
                            ),
                    ),
                )
            withGalleryKoin(detailFlow, NoopPreTranslationService) { presenterScope ->
                val presenter =
                    GalleryDetailPresenter(
                        accountType = detailFlow.value.accountType,
                        statusKey = detailFlow.value.statusKey,
                        targetLanguage = "zh-Hans",
                    )
                var latest: GalleryDetailPresenter.State? = null
                presenterScope.launch {
                    moleculeFlow(RecompositionMode.Immediate) { presenter.body() }.collect { latest = it }
                }
                runCurrent()
                assertEquals(null, latest?.translationBar)

                detailFlow.value =
                    detailFlow.value.copy(
                        translation =
                            detailFlow.value.translation!!.copy(
                                suppressedAsUnchangedOrSameLanguage = false,
                                canTriggerTranslation = true,
                            ),
                    )
                runCurrent()
                assertEquals(TranslationBarState.Status.Idle, latest?.translationBar?.status)
            }
        }

    @Test
    fun pluginGalleryDetailPresenterTranslatesOnDemandSupportsBilingualAndRetry() =
        runTest {
            val basePluginDetail =
                detail().copy(
                    title = "日本語のタイトル",
                    content = "日本語の説明文".toUiPlainText(),
                    translation = null,
                    sourceLanguages = persistentListOf(),
                )
            val detailFlow = MutableStateFlow(basePluginDetail)
            val config = MutableStateFlow(AppSettings.TranslateConfig(preTranslate = false))
            var requests = 0
            withGalleryKoin(detailFlow, NoopPreTranslationService) { presenterScope ->
                val presenter =
                    GalleryDetailPresenter(
                        accountType = basePluginDetail.accountType,
                        statusKey = basePluginDetail.statusKey,
                        targetLanguage = "zh-Hans",
                        config = config,
                        translate = { item, _ ->
                            delay(1_000)
                            if (++requests == 1) {
                                error("Unavailable")
                            } else {
                                TranslatedGalleryResult(
                                    detail =
                                        item.copy(
                                            translation =
                                                GalleryDetail.Translation(
                                                    title = "译文标题",
                                                    content = "译文说明".toUiPlainText(),
                                                    state = TranslationDisplayState.Translated,
                                                    detectedSourceLanguage = "ja",
                                                ),
                                        ),
                                    detectedSourceLanguage = "ja",
                                )
                            }
                        },
                    )
                var latest: GalleryDetailPresenter.State? = null
                presenterScope.launch {
                    moleculeFlow(RecompositionMode.Immediate) { presenter.body() }.collect { latest = it }
                }
                runCurrent()

                // Idle
                assertEquals(
                    TranslationBarState(
                        status = TranslationBarState.Status.Idle,
                        sourceLanguageCode = "ja",
                    ),
                    latest?.translationBar,
                )

                // Start translating -> Translating (clicking again is a no-op)
                latest?.onTranslationBarClick()
                runCurrent()
                assertEquals(TranslationBarState.Status.Translating, latest?.translationBar?.status)
                latest?.onTranslationBarClick()
                runCurrent()
                assertEquals(TranslationBarState.Status.Translating, latest?.translationBar?.status)

                // First request fails -> Failed, original text preserved
                advanceTimeBy(1_001)
                runCurrent()
                assertEquals(TranslationBarState.Status.Failed, latest?.translationBar?.status)
                assertEquals("日本語のタイトル", (latest?.detail as? UiState.Success)?.data?.title)

                // Click on Failed -> retries and succeeds
                latest?.onTranslationBarClick()
                runCurrent()
                assertEquals(TranslationBarState.Status.Translating, latest?.translationBar?.status)
                advanceTimeBy(1_001)
                runCurrent()
                assertEquals(TranslationBarState.Status.Translated, latest?.translationBar?.status)
                assertEquals("ja", latest?.translationBar?.sourceLanguageCode)
                assertEquals(Locale.displayLanguageName("ja"), latest?.translationBar?.sourceLanguageDisplayName)
                assertEquals("译文标题", (latest?.detail as? UiState.Success)?.data?.title)
                assertEquals("译文说明", (latest?.detail as? UiState.Success)?.data?.content?.innerText)
                assertEquals(2, requests)

                // Enable bilingual mode -> no extra request
                config.value = config.value.copy(showOriginalWithTranslation = true)
                runCurrent()
                assertEquals("日本語のタイトル\n译文标题", (latest?.detail as? UiState.Success)?.data?.title)
                assertEquals("日本語の説明文\n\n译文说明", (latest?.detail as? UiState.Success)?.data?.content?.innerText)
                assertEquals(2, requests)

                // Bookmark refresh keeps cached translation without extra request
                detailFlow.value = basePluginDetail.copy(isBookmarked = true)
                runCurrent()
                assertEquals(true, (latest?.detail as? UiState.Success)?.data?.isBookmarked)
                assertEquals("日本語のタイトル\n译文标题", (latest?.detail as? UiState.Success)?.data?.title)
                assertEquals(2, requests)

                // Click on Translated -> returns to original and Idle bar
                latest?.onTranslationBarClick()
                runCurrent()
                assertEquals(TranslationBarState.Status.Idle, latest?.translationBar?.status)
                assertEquals("日本語のタイトル", (latest?.detail as? UiState.Success)?.data?.title)
                assertEquals("日本語の説明文", (latest?.detail as? UiState.Success)?.data?.content?.innerText)
            }
        }

    @Test
    fun pluginGalleryDetailPresenterSkipsAutoTranslateForMatchingAndExcludedLanguages() =
        runTest {
            val excludedDetail =
                detail().copy(
                    title = "Original Title",
                    content = "Original caption".toUiPlainText(),
                    translation = null,
                    sourceLanguages = persistentListOf("en"),
                )
            val detailFlow = MutableStateFlow(excludedDetail)
            val config =
                MutableStateFlow(
                    AppSettings.TranslateConfig(
                        preTranslate = true,
                        autoTranslateExcludedLanguages = listOf("en"),
                    ),
                )
            var requests = 0
            withGalleryKoin(detailFlow, NoopPreTranslationService) { presenterScope ->
                val presenter =
                    GalleryDetailPresenter(
                        accountType = excludedDetail.accountType,
                        statusKey = excludedDetail.statusKey,
                        targetLanguage = "zh-Hans",
                        config = config,
                        translate = { item, _ ->
                            requests++
                            TranslatedGalleryResult(item, "en")
                        },
                    )
                var latest: GalleryDetailPresenter.State? = null
                presenterScope.launch {
                    moleculeFlow(RecompositionMode.Immediate) { presenter.body() }.collect { latest = it }
                }
                runCurrent()
                assertEquals(0, requests)
                assertEquals(TranslationBarState.Status.Idle, latest?.translationBar?.status)

                // Switching to a matching-language Chinese gallery skips auto-translate and hides bar
                detailFlow.value =
                    excludedDetail.copy(
                        statusKey = MicroBlogKey("work-zh", "pixiv.net"),
                        title = "中文作品标题",
                        content = "这是一段简体中文作品简介".toUiPlainText(),
                        sourceLanguages = persistentListOf(),
                    )
                runCurrent()
                assertEquals(0, requests)
                assertNull(latest?.translationBar)
            }
        }

    @Test
    fun pluginGalleryDetailPresenterResetsTranslationOverrideWhenStatusKeyChanges() =
        runTest {
            val firstWork =
                detail().copy(
                    statusKey = MicroBlogKey("work-1", "pixiv.net"),
                    title = "日本語のタイトル",
                    content = "日本語の説明文".toUiPlainText(),
                    translation = null,
                    sourceLanguages = persistentListOf(),
                )
            val secondWork =
                firstWork.copy(
                    statusKey = MicroBlogKey("work-2", "pixiv.net"),
                    title = "二番目の作品です",
                    content = "二番目の説明文です".toUiPlainText(),
                )
            val detailFlow = MutableStateFlow(firstWork)
            val config = MutableStateFlow(AppSettings.TranslateConfig(preTranslate = false))
            var requests = 0
            withGalleryKoin(detailFlow, NoopPreTranslationService) { presenterScope ->
                val presenter =
                    GalleryDetailPresenter(
                        accountType = firstWork.accountType,
                        statusKey = firstWork.statusKey,
                        targetLanguage = "zh-Hans",
                        config = config,
                        translate = { item, _ ->
                            requests++
                            TranslatedGalleryResult(
                                detail =
                                    item.copy(
                                        translation =
                                            GalleryDetail.Translation(
                                                title = "译文:${item.statusKey.id}",
                                                content = "说明:${item.statusKey.id}".toUiPlainText(),
                                                state = TranslationDisplayState.Translated,
                                                detectedSourceLanguage = "ja",
                                            ),
                                    ),
                                detectedSourceLanguage = "ja",
                            )
                        },
                    )
                var latest: GalleryDetailPresenter.State? = null
                presenterScope.launch {
                    moleculeFlow(RecompositionMode.Immediate) { presenter.body() }.collect { latest = it }
                }
                runCurrent()
                assertEquals(TranslationBarState.Status.Idle, latest?.translationBar?.status)
                assertEquals(0, requests)

                // Manually translate work-1 -> translationOverride becomes true.
                latest?.onTranslationBarClick()
                runCurrent()
                assertEquals(TranslationBarState.Status.Translated, latest?.translationBar?.status)
                assertEquals("译文:work-1", (latest?.detail as? UiState.Success)?.data?.title)
                assertEquals(1, requests)

                // Switch to work-2 while preTranslate = false -> translationOverride MUST reset to null (Idle).
                detailFlow.value = secondWork
                runCurrent()
                assertEquals(TranslationBarState.Status.Idle, latest?.translationBar?.status)
                assertEquals("二番目の作品です", (latest?.detail as? UiState.Success)?.data?.title)
                assertEquals(1, requests)

                // Enable preTranslate and hide work-2 manually -> switching back to work-1 MUST auto-translate.
                config.value = config.value.copy(preTranslate = true)
                runCurrent()
                assertEquals(TranslationBarState.Status.Translated, latest?.translationBar?.status)
                assertEquals(2, requests)
                latest?.onTranslationBarClick()
                runCurrent()
                assertEquals(TranslationBarState.Status.Idle, latest?.translationBar?.status)

                detailFlow.value = firstWork
                runCurrent()
                assertEquals(TranslationBarState.Status.Translated, latest?.translationBar?.status)
                assertEquals("译文:work-1", (latest?.detail as? UiState.Success)?.data?.title)
                assertEquals(3, requests)
            }
        }

    @Test
    fun translateGalleryDetailDecodesDetectedSourceLanguageFromJson() =
        runTest {
            val root = createTestRootPath()
            val store = AppDataStore(OkioFileStorage(createTestFileSystem(), root))
            store.appSettingsStore.updateData {
                it.copy(
                    translateConfig =
                        AppSettings.TranslateConfig(
                            provider = AppSettings.TranslateConfig.Provider.Plugin("test-plugin"),
                        ),
                )
            }
            val jsonCodec =
                Json {
                    encodeDefaults = true
                    ignoreUnknownKeys = true
                    explicitNulls = false
                }
            val pluginService =
                object : PluginTranslationService {
                    override val providers: StateFlow<List<PluginTranslationProvider>> = MutableStateFlow(emptyList())

                    override suspend fun translate(
                        pluginId: String,
                        sourceTemplate: String?,
                        sourceJson: String,
                        targetLanguage: String,
                        prompt: String,
                        batch: Boolean,
                    ): String {
                        val doc = jsonCodec.decodeFromString(TranslationDocument.serializer(), sourceJson)
                        val translated =
                            doc.copy(
                                targetLanguage = targetLanguage,
                                detectedSourceLanguage = "ja",
                                blocks =
                                    doc.blocks.map { block ->
                                        block.copy(
                                            tokens =
                                                block.tokens.map { token ->
                                                    if (token.kind == TranslationTokenKind.Translatable) {
                                                        token.copy(text = "译文:${token.text}")
                                                    } else {
                                                        token
                                                    }
                                                },
                                        )
                                    },
                            )
                        return jsonCodec.encodeToString(TranslationDocument.serializer(), translated)
                    }

                    override suspend fun <T> withCurrent(
                        pluginId: String,
                        expectedKey: String,
                        block: suspend () -> T,
                    ): T = block()
                }
            val unavailableAI =
                object : OnDeviceAI {
                    override suspend fun isAvailable(): Boolean = false

                    override suspend fun translate(
                        source: String,
                        targetLanguage: String,
                        prompt: String,
                    ): String? = null

                    override suspend fun tldr(
                        source: String,
                        targetLanguage: String,
                        prompt: String,
                    ): String? = null
                }
            startKoin {
                modules(
                    module {
                        testSingle<PluginTranslationService> { pluginService }
                    },
                )
            }
            try {
                val source =
                    detail().copy(
                        title = "日本語のタイトル",
                        content = "日本語の説明文".toUiPlainText(),
                        translation = null,
                    )
                val result =
                    translateGalleryDetail(
                        detail = source,
                        targetLanguage = "zh-Hans",
                        appDataStore = store,
                        aiCompletionService = AiCompletionService(OpenAIService(), unavailableAI),
                    )
                assertEquals("ja", result.detectedSourceLanguage)
                assertEquals("ja", result.detail.translation?.detectedSourceLanguage)
                assertEquals("译文:日本語のタイトル", result.detail.translation?.title)
                assertEquals("译文:日本語の説明文", result.detail.translation?.content?.innerText)
            } finally {
                stopKoin()
                deleteTestRootPath(root)
            }
        }

    private suspend fun TestScope.withGalleryKoin(
        detailFlow: Flow<GalleryDetail>,
        preTranslationService: PreTranslationService,
        block: suspend TestScope.(CoroutineScope) -> Unit,
    ) {
        val root = createTestRootPath()
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val presenterJob = SupervisorJob()
        val presenterScope = CoroutineScope(dispatcher + presenterJob)
        val appDataStore = AppDataStore(OkioFileStorage(createTestFileSystem(), root))
        val cacheDatabase =
            Room
                .memoryDatabaseBuilder<CacheDatabase>()
                .setDriver(createDatabaseDriver())
                .setQueryCoroutineContext(Dispatchers.Unconfined)
                .build()
        val galleryDataSource =
            object : GalleryDataSource {
                override fun galleryDetail(statusKey: MicroBlogKey): Cacheable<GalleryDetail> =
                    Cacheable(fetchSource = {}, cacheSource = { detailFlow })

                override fun galleryComments(statusKey: MicroBlogKey): RemoteLoader<UiTimelineV2> = emptyLoader()

                override fun galleryRecommendations(statusKey: MicroBlogKey): RemoteLoader<UiTimelineV2> = emptyLoader()

                override suspend fun ugoiraMetadata(statusKey: MicroBlogKey): UgoiraMetadata = error("Unused")
            }
        val accountService = FakeGalleryAccountService(galleryDataSource)
        startKoin {
            modules(
                module {
                    testSingle<AccountService> { accountService }
                    testSingle { appDataStore }
                    testSingle { cacheDatabase }
                    testSingle<PreTranslationService> { preTranslationService }
                },
            )
        }
        try {
            block(presenterScope)
        } finally {
            presenterJob.cancelAndJoin()
            stopKoin()
            cacheDatabase.close()
            deleteTestRootPath(root)
            Dispatchers.resetMain()
        }
    }

    private fun emptyLoader(): RemoteLoader<UiTimelineV2> =
        object : RemoteLoader<UiTimelineV2> {
            override suspend fun load(
                pageSize: Int,
                request: PagingRequest,
            ): PagingResult<UiTimelineV2> = PagingResult(endOfPaginationReached = true)
        }

    private class FakeGalleryAccountService(
        private val galleryDataSource: GalleryDataSource,
    ) : AccountService {
        override suspend fun deleteAccounts(
            platformId: String,
            ownsCredential: (String) -> Boolean,
            beforeDelete: suspend () -> Unit,
        ) = Unit

        override fun accountServiceFlow(accountType: AccountType): Flow<MicroblogDataSource> =
            flowOf(
                object : MicroblogDataSource, DataSourceCapabilityProvider {
                    override val authenticatedAccountKey: MicroBlogKey = MicroBlogKey("viewer", "pixiv.net")
                    override val capabilitySet: DataSourceCapabilitySet = DataSourceCapabilitySet(gallery = galleryDataSource)

                    override fun homeTimeline(): RemoteLoader<UiTimelineV2> = error("Unused")

                    override fun userTimeline(
                        userKey: MicroBlogKey,
                        mediaOnly: Boolean,
                    ): RemoteLoader<UiTimelineV2> = error("Unused")

                    override fun context(statusKey: MicroBlogKey): RemoteLoader<UiTimelineV2> = error("Unused")

                    override fun searchStatus(query: String): RemoteLoader<UiTimelineV2> = error("Unused")

                    override fun searchUser(query: String): RemoteLoader<UiProfile> = error("Unused")

                    override fun discoverUsers(): RemoteLoader<UiProfile> = error("Unused")

                    override fun discoverStatuses(): RemoteLoader<UiTimelineV2> = error("Unused")

                    override fun discoverHashtags(): RemoteLoader<UiHashtag> = error("Unused")

                    override fun following(userKey: MicroBlogKey): RemoteLoader<UiProfile> = error("Unused")

                    override fun fans(userKey: MicroBlogKey): RemoteLoader<UiProfile> = error("Unused")

                    override suspend fun profileTabs(userKey: MicroBlogKey): ImmutableList<ProfileTab> = persistentListOf()
                },
            )

        override fun allAccountServicesFlow(): Flow<List<AccountMicroblogDataSource>> = flowOf(emptyList())

        override suspend fun <T : Any> addAccount(
            account: UiAccount,
            credential: T,
            serializer: KSerializer<T>,
            beforeCommit: () -> Unit,
        ) = Unit

        override fun <T : Any> credentialFlow(
            accountKey: MicroBlogKey,
            serializer: KSerializer<T>,
        ): Flow<T> = error("Unused")

        override fun <T : Any> updateCredential(
            accountKey: MicroBlogKey,
            credential: T,
            serializer: KSerializer<T>,
        ): Job = Job()
    }

    private fun GalleryDetail.translationEvent(): DeeplinkEvent.TranslationEvent? =
        DeeplinkEvent.parse(assertIs<ClickEvent.Deeplink>(translationAction).url)?.translationEvent

    private fun detail() =
        GalleryDetail(
            orientation = GalleryOrientation.Vertical,
            statusKey = MicroBlogKey("work", "pixiv.net"),
            accountType = AccountType.Specific(MicroBlogKey("viewer", "pixiv.net")),
            url = "https://www.pixiv.net/artworks/work",
            images = persistentListOf(UiMedia.Image("https://example.com/image.png")),
            title = "原文标题",
            author = null,
            createdAt = Instant.fromEpochMilliseconds(1).toUi(),
            content = parseHtml("<p>原文说明</p><a href=\"https://example.com/search?q=original\">#風景</a>").toUi(),
            isBookmarked = false,
            bookmarkAction = ClickEvent.Deeplink("https://example.com/bookmark"),
            matrix = persistentListOf(),
            translation =
                GalleryDetail.Translation(
                    title = "翻译标题",
                    content = "翻译说明".toUiPlainText(),
                    state = TranslationDisplayState.Translated,
                ),
        )
}
