package dev.dimension.flare.data.translation

import dev.dimension.flare.common.OnDeviceAI
import dev.dimension.flare.common.decodeJson
import dev.dimension.flare.common.encodeJson
import dev.dimension.flare.data.database.cache.model.TranslationPayload
import dev.dimension.flare.data.database.cache.model.sourceHash
import dev.dimension.flare.data.datastore.model.AiPromptDefaults
import dev.dimension.flare.data.datastore.model.AppSettings
import dev.dimension.flare.data.network.ai.AiCompletionService
import dev.dimension.flare.data.network.ai.OpenAIService
import dev.dimension.flare.data.network.nullableFallbackJson
import dev.dimension.flare.ui.render.TranslationBlock
import dev.dimension.flare.ui.render.TranslationDocument
import dev.dimension.flare.ui.render.TranslationToken
import dev.dimension.flare.ui.render.TranslationTokenKind
import dev.dimension.flare.ui.render.toUiPlainText
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandler
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

class TranslationProviderDetectedLanguageTest {
    private val jsonHeaders = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())

    @Test
    fun legacyTranslationPayloadJsonDecodesWithNullDetectedSourceLanguageAndPreservesSourceHash() {
        val sourcePayload = TranslationPayload(content = "Hello".toUiPlainText())
        val encoded = sourcePayload.encodeJson(TranslationPayload.serializer())
        assertFalse(encoded.contains("detectedSourceLanguage"))

        val legacyJson = """{"content":${sourcePayload.content!!.encodeJson()}}"""
        val decodedLegacy = legacyJson.decodeJson(TranslationPayload.serializer())
        assertNull(decodedLegacy.detectedSourceLanguage)
        assertEquals(sourcePayload.sourceHash("google"), decodedLegacy.sourceHash("google"))
        assertEquals(
            sourcePayload.sourceHash("google"),
            sourcePayload.copy(detectedSourceLanguage = null).sourceHash("google"),
        )
    }

    @Test
    fun googleWebCapturesDetectedSourceLanguageForDocumentAndBatch() =
        runTest {
            client {
                respond("""[[["你好","Hello"]],null,"en"]""", headers = jsonHeaders)
            }.use { httpClient ->
                val engine = GoogleWebTranslationEngine(httpClientFactory = { httpClient })
                val doc = sampleDocument("Hello")
                val translatedDoc =
                    engine
                        .translateDocumentJson(
                            sourceTemplate = "",
                            sourceJson = doc.encodeJson(TranslationDocument.serializer()),
                            targetLanguage = "zh-CN",
                            prompt = "",
                        ).decodeJson(TranslationDocument.serializer())

                assertEquals("en", translatedDoc.detectedSourceLanguage)

                val batch = sampleBatch("status:1", "Hello")
                val translatedBatch =
                    engine
                        .translateBatchDocumentJson(
                            sourceJson = batch.encodeJson(PreTranslationBatchDocument.serializer()),
                            sourceDocument = batch,
                            targetLanguage = "zh-CN",
                            prompt = "",
                        ).decodeJson(PreTranslationBatchDocument.serializer())

                assertEquals("en", translatedBatch.items.single().detectedSourceLanguage)
                assertEquals(
                    "en",
                    translatedBatch.items
                        .single()
                        .payload
                        ?.content
                        ?.detectedSourceLanguage,
                )
            }
        }

    @Test
    fun deepLCapturesAndSanitizesDetectedSourceLanguage() =
        runTest {
            client {
                respond("""{"translations":[{"detected_source_language":"JA","text":"你好"}]}""", headers = jsonHeaders)
            }.use { httpClient ->
                val engine =
                    DeepLTranslationEngine(
                        config = AppSettings.TranslateConfig.Provider.DeepL(apiKey = "test-key"),
                        httpClientFactory = { httpClient },
                    )
                val doc = sampleDocument("こんにちは")
                val translatedDoc =
                    engine
                        .translateDocumentJson(
                            sourceTemplate = "",
                            sourceJson = doc.encodeJson(TranslationDocument.serializer()),
                            targetLanguage = "zh-CN",
                            prompt = "",
                        ).decodeJson(TranslationDocument.serializer())

                assertEquals("ja", translatedDoc.detectedSourceLanguage)
            }
        }

    @Test
    fun googleCloudCapturesDetectedSourceLanguage() =
        runTest {
            client {
                respond(
                    """{"data":{"translations":[{"translatedText":"你好","detectedSourceLanguage":"fr"}]}}""",
                    headers = jsonHeaders,
                )
            }.use { httpClient ->
                val engine =
                    GoogleCloudTranslationEngine(
                        config = AppSettings.TranslateConfig.Provider.GoogleCloud(apiKey = "test-key"),
                        httpClientFactory = { httpClient },
                    )
                val doc = sampleDocument("Bonjour")
                val translatedDoc =
                    engine
                        .translateDocumentJson(
                            sourceTemplate = "",
                            sourceJson = doc.encodeJson(TranslationDocument.serializer()),
                            targetLanguage = "zh-CN",
                            prompt = "",
                        ).decodeJson(TranslationDocument.serializer())

                assertEquals("fr", translatedDoc.detectedSourceLanguage)
            }
        }

    @Test
    fun libreTranslateSupportsSingleObjectAndArrayDetectedLanguage() =
        runTest {
            val responses =
                listOf(
                    """{"translatedText":["Hallo"],"detectedLanguage":{"confidence":99,"language":"de"}}""",
                    """{"translatedText":["Hallo"],"detectedLanguage":[{"language":"de"}]}""",
                )
            responses.forEach { body ->
                client {
                    respond(body, headers = jsonHeaders)
                }.use { httpClient ->
                    val engine =
                        LibreTranslateEngine(
                            config = AppSettings.TranslateConfig.Provider.LibreTranslate("https://example.com/libre/", "test-key"),
                            httpClientFactory = { httpClient },
                        )
                    val translatedDoc =
                        engine
                            .translateDocumentJson(
                                sourceTemplate = "",
                                sourceJson = sampleDocument("Guten Tag").encodeJson(TranslationDocument.serializer()),
                                targetLanguage = "en",
                                prompt = "",
                            ).decodeJson(TranslationDocument.serializer())

                    assertEquals("de", translatedDoc.detectedSourceLanguage)
                }
            }
        }

    @Test
    fun invalidOrPlaceholderDetectedLanguageTagsAreSanitizedToNull() =
        runTest {
            client {
                respond("""[[["Hello","..."]],null,"und"]""", headers = jsonHeaders)
            }.use { httpClient ->
                val engine = GoogleWebTranslationEngine(httpClientFactory = { httpClient })
                val translatedDoc =
                    engine
                        .translateDocumentJson(
                            sourceTemplate = "",
                            sourceJson = sampleDocument("...").encodeJson(TranslationDocument.serializer()),
                            targetLanguage = "en",
                            prompt = "",
                        ).decodeJson(TranslationDocument.serializer())

                assertNull(translatedDoc.detectedSourceLanguage)
            }
        }

    @Test
    fun applyTranslationsWeightsDominantDetectedLanguageByNonBlankTokenLength() {
        val document =
            TranslationDocument(
                blocks =
                    listOf(
                        TranslationBlock(
                            id = 0,
                            tokens =
                                listOf(
                                    TranslationToken(0, TranslationTokenKind.Translatable, "Hi"),
                                    TranslationToken(1, TranslationTokenKind.Locked, " "),
                                    TranslationToken(2, TranslationTokenKind.Translatable, "おはようございます"),
                                ),
                        ),
                    ),
            )
        val translated =
            GoogleWebTranslationDocumentSupport.applyTranslations(
                document = document,
                targetLanguage = "en",
                translatedTexts =
                    mapOf(
                        "Hi" to "Hi",
                        "おはようございます" to "Good morning",
                    ),
                detectedLanguages =
                    mapOf(
                        "Hi" to "en",
                        "おはようございます" to "ja",
                    ),
            )

        assertEquals("ja", translated.detectedSourceLanguage)
    }

    @Test
    fun applyTranslationsBatchItemWeightsDominantLanguageAcrossPayloadFields() {
        val batch =
            PreTranslationBatchDocument(
                items =
                    listOf(
                        PreTranslationBatchItem(
                            entityKey = "status:1",
                            payload =
                                PreTranslationBatchPayload(
                                    contentWarning = sampleDocument("Hi"),
                                    content = sampleDocument("おはようございます"),
                                ),
                        ),
                    ),
            )
        val translated =
            GoogleWebTranslationDocumentSupport.applyTranslations(
                document = batch,
                targetLanguage = "en",
                translatedTexts =
                    mapOf(
                        "Hi" to "Hi",
                        "おはようございます" to "Good morning",
                    ),
                detectedLanguages =
                    mapOf(
                        "Hi" to "en",
                        "おはようございます" to "ja",
                    ),
            )

        assertEquals("ja", translated.items.single().detectedSourceLanguage)
        assertEquals(
            "en",
            translated.items
                .single()
                .payload
                ?.contentWarning
                ?.detectedSourceLanguage,
        )
        assertEquals(
            "ja",
            translated.items
                .single()
                .payload
                ?.content
                ?.detectedSourceLanguage,
        )
    }

    @Test
    fun aiProviderLeavesDetectedSourceLanguageNull() =
        runTest {
            val sourceDocument = sampleDocument("Bonjour")
            val promptTemplate = AiPlaceholderTranslationSupport.buildPromptTemplate(sourceDocument)
            val settings =
                AppSettings(
                    version = "",
                    aiConfig =
                        AppSettings.AiConfig(
                            type = AppSettings.AiConfig.Type.OnDevice,
                            translatePrompt = AiPromptDefaults.TRANSLATE_PROMPT,
                        ),
                    translateConfig =
                        AppSettings.TranslateConfig(
                            provider = AppSettings.TranslateConfig.Provider.AI,
                        ),
                )
            val fakeAi =
                object : OnDeviceAI {
                    override suspend fun isAvailable(): Boolean = true

                    override suspend fun translate(
                        source: String,
                        targetLanguage: String,
                        prompt: String,
                    ): String =
                        """
                        <<<B0>>>
                        {{T0}}Hello
                        <<<E0>>>
                        """.trimIndent()

                    override suspend fun tldr(
                        source: String,
                        targetLanguage: String,
                        prompt: String,
                    ): String? = null
                }

            val translatedJson =
                TranslationProvider.translateDocumentJson(
                    settings = settings,
                    aiCompletionService = AiCompletionService(OpenAIService(), fakeAi),
                    sourceTemplate = promptTemplate,
                    sourceJson = sourceDocument.encodeJson(TranslationDocument.serializer()),
                    targetLanguage = "en",
                    prompt = "",
                )
            val translated = translatedJson!!.decodeJson(TranslationDocument.serializer())
            assertNull(translated.detectedSourceLanguage)
        }

    private fun client(handler: MockRequestHandler): HttpClient =
        HttpClient(MockEngine) {
            engine { addHandler(handler) }
            install(ContentNegotiation) { nullableFallbackJson() }
        }

    private fun sampleDocument(text: String): TranslationDocument =
        TranslationDocument(
            blocks =
                listOf(
                    TranslationBlock(
                        id = 0,
                        tokens =
                            listOf(
                                TranslationToken(0, TranslationTokenKind.Translatable, text),
                            ),
                    ),
                ),
        )

    private fun sampleBatch(
        entityKey: String,
        text: String,
    ): PreTranslationBatchDocument =
        PreTranslationBatchDocument(
            items =
                listOf(
                    PreTranslationBatchItem(
                        entityKey = entityKey,
                        payload =
                            PreTranslationBatchPayload(
                                content = sampleDocument(text),
                            ),
                    ),
                ),
        )
}
