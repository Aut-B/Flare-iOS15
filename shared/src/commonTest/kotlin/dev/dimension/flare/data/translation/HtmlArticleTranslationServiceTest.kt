package dev.dimension.flare.data.translation

import dev.dimension.flare.common.OnDeviceAI
import dev.dimension.flare.createTestFileSystem
import dev.dimension.flare.createTestRootPath
import dev.dimension.flare.data.datastore.AppDataStore
import dev.dimension.flare.data.datastore.model.AppSettings
import dev.dimension.flare.data.io.OkioFileStorage
import dev.dimension.flare.data.network.ai.AiCompletionService
import dev.dimension.flare.data.network.ai.OpenAIService
import dev.dimension.flare.deleteTestRootPath
import dev.dimension.flare.di.startKoin
import dev.dimension.flare.di.testSingle
import dev.dimension.flare.ui.model.UiState
import dev.dimension.flare.ui.render.TranslationDocument
import dev.dimension.flare.ui.render.TranslationTokenKind
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okio.Path
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class HtmlArticleTranslationServiceTest {
    private lateinit var root: Path

    @BeforeTest
    fun setup() {
        root = createTestRootPath()
    }

    @AfterTest
    fun cleanup() {
        deleteTestRootPath(root)
    }

    @Test
    fun emptyProviderResponseIsAnErrorInsteadOfUntranslatedSuccess() =
        runTest {
            val store = AppDataStore(OkioFileStorage(createTestFileSystem(), root))
            store.appSettingsStore.updateData {
                it.copy(
                    aiConfig = it.aiConfig.copy(type = AppSettings.AiConfig.Type.OnDevice),
                    translateConfig = AppSettings.TranslateConfig(provider = AppSettings.TranslateConfig.Provider.AI),
                )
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
            val service = HtmlArticleTranslationService(store, AiCompletionService(OpenAIService(), unavailableAI))
            val (html, title) = service.translate("<p>Original article</p>", "Original title", "zh-Hans")
            assertIs<UiState.Error<String>>(html)
            assertIs<UiState.Error<String>>(title)
        }

    @Test
    fun translateWithMetadataPrefersHtmlDetectedLanguageAndFallsBackToSanitizedTitle() =
        runTest {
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
            var htmlDetected: String? = "ja"
            var titleDetected: String? = "FR"
            var callIndex = 0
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
                        // HtmlArticleTranslationService translates title first, then HTML body.
                        val detected = if (callIndex++ == 0) titleDetected else htmlDetected
                        val translated =
                            doc.copy(
                                targetLanguage = targetLanguage,
                                detectedSourceLanguage = detected,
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
                val service = HtmlArticleTranslationService(store, AiCompletionService(OpenAIService(), unavailableAI))

                // HTML detected language takes precedence over title.
                callIndex = 0
                htmlDetected = "ja"
                titleDetected = "FR"
                val htmlWins = service.translateWithMetadata("<p>Body</p>", "Title", "zh-Hans")
                assertEquals("ja", htmlWins.detectedSourceLanguage)
                assertIs<UiState.Success<String>>(htmlWins.html)
                assertIs<UiState.Success<String>>(htmlWins.title)

                // Invalid HTML language tag ("und") is sanitized away and falls back to sanitized title tag ("fr").
                callIndex = 0
                htmlDetected = "und"
                titleDetected = "FR"
                val fallbackToTitle = service.translateWithMetadata("<p>Body</p>", "Title", "zh-Hans")
                assertEquals("fr", fallbackToTitle.detectedSourceLanguage)
            } finally {
                stopKoin()
            }
        }
}
