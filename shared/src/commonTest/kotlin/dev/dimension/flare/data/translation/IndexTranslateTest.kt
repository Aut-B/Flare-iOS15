package dev.dimension.flare.data.translation

import dev.dimension.flare.common.OnDeviceAI
import dev.dimension.flare.common.decodeJson
import dev.dimension.flare.common.encodeJson
import dev.dimension.flare.data.datastore.model.AiRequestHeader
import dev.dimension.flare.data.datastore.model.AppSettings
import dev.dimension.flare.data.network.ai.AiCompletionService
import dev.dimension.flare.data.network.ai.OpenAIService
import dev.dimension.flare.ui.render.TranslationBlock
import dev.dimension.flare.ui.render.TranslationDocument
import dev.dimension.flare.ui.render.TranslationToken
import dev.dimension.flare.ui.render.TranslationTokenKind
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.content.TextContent
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class IndexTranslateTest {
    @Test
    fun translatesRichTextWithoutUsingTheSharedAiConfiguration() =
        runTest {
            val settings = indexTranslateSettings()
            val sourceDocument =
                TranslationDocument(
                    blocks =
                        listOf(
                            TranslationBlock(
                                id = 0,
                                tokens =
                                    listOf(
                                        TranslationToken(0, TranslationTokenKind.Translatable, "Visit "),
                                        TranslationToken(1, TranslationTokenKind.Locked, "https://example.org"),
                                        TranslationToken(2, TranslationTokenKind.Translatable, " today!"),
                                    ),
                            ),
                        ),
                )
            val template = AiPlaceholderTranslationSupport.buildPromptTemplate(sourceDocument)
            val translatedTemplate = "<<<B0>>>\n{{T0}}请访问 {{L1}}{{T2}}，就在今天！\n<<<E0>>>"

            val translatedJson =
                TranslationProvider.translateDocumentJson(
                    settings = settings,
                    aiCompletionService = completionService(template, translatedTemplate),
                    sourceTemplate = template,
                    sourceJson = sourceDocument.encodeJson(),
                    targetLanguage = "zh-CN",
                    prompt = TranslationPromptFormatter.buildTranslatePrompt(settings, "zh-CN", template),
                )

            val result = assertNotNull(translatedJson).decodeJson<TranslationDocument>()
            assertEquals("zh-CN", result.targetLanguage)
            val tokens = result.blocks.single().tokens
            assertEquals(listOf("请访问 ", "https://example.org", "，就在今天！"), tokens.map { it.text })
        }

    @Test
    fun preTranslatesMultiplePostsTogether() =
        runTest {
            val settings = indexTranslateSettings()
            val sourceDocument =
                PreTranslationBatchDocument(
                    targetLanguage = "zh-CN",
                    items =
                        listOf(
                            batchItem("status:1", "It is raining in Tokyo."),
                            batchItem("status:2", "A letter from Kyoto"),
                        ),
                )
            val template = AiPlaceholderTranslationSupport.buildPromptTemplate(sourceDocument)
            val translatedTemplate =
                """
                <<<I status:1 C>>>
                <<<F content>>>
                <<<B0>>>
                {{T0}}东京正在下雨。
                <<<E0>>>
                <<<I status:2 C>>>
                <<<F content>>>
                <<<B0>>>
                {{T0}}一封来自京都的信
                <<<E0>>>
                """.trimIndent()

            val translatedJson =
                TranslationProvider.translateBatchDocumentJson(
                    settings = settings,
                    aiCompletionService = completionService(template, translatedTemplate),
                    sourceJson = sourceDocument.encodeJson(),
                    sourceDocument = sourceDocument,
                    targetLanguage = "zh-CN",
                    prompt = TranslationPromptFormatter.buildTranslatePrompt(settings, "zh-CN", template),
                )

            val result = assertNotNull(translatedJson).decodeJson<PreTranslationBatchDocument>()
            assertEquals("zh-CN", result.targetLanguage)
            val translatedPosts =
                result.items.associate { item ->
                    val content = assertNotNull(item.payload?.content)
                    val tokens = content.blocks.single().tokens
                    item.entityKey to tokens.single().text
                }
            assertEquals(mapOf("status:1" to "东京正在下雨。", "status:2" to "一封来自京都的信"), translatedPosts)
        }

    private fun batchItem(
        key: String,
        text: String,
    ): PreTranslationBatchItem {
        val block = TranslationBlock(0, listOf(TranslationToken(0, TranslationTokenKind.Translatable, text)))
        return PreTranslationBatchItem(
            entityKey = key,
            payload = PreTranslationBatchPayload(content = TranslationDocument(blocks = listOf(block))),
        )
    }

    private fun indexTranslateSettings(): AppSettings =
        """{"version":"1","translateConfig":{"provider":{"type":"IndexTranslate"}}}"""
            .decodeJson<AppSettings>()
            .copy(
                aiConfig =
                    AppSettings.AiConfig(
                        type =
                            AppSettings.AiConfig.Type.OpenAI(
                                serverUrl = "https://ai.example.org/v1",
                                apiKey = "private-key",
                                model = "shared-model",
                                customHeaders = listOf(AiRequestHeader("X-Private", "private-value")),
                            ),
                        translatePrompt = "Shared custom prompt: {source_text}",
                    ),
            )

    private fun TestScope.completionService(
        sourceTemplate: String,
        translatedTemplate: String,
    ): AiCompletionService =
        AiCompletionService(
            OpenAIService { configure ->
                HttpClient(MockEngine) {
                    configure(this)
                    engine {
                        dispatcher = StandardTestDispatcher(testScheduler)
                        addHandler { request ->
                            assertEquals(HttpMethod.Post, request.method)
                            assertEquals("https://index-translate.bilibili.com/v1/chat/completions", request.url.toString())
                            assertNull(request.headers[HttpHeaders.Authorization])
                            assertNull(request.headers["X-Private"])
                            val body = (request.body as TextContent).text.decodeJson<JsonObject>()
                            assertEquals("Index-Translate-35B-A3B", body.getValue("model").jsonPrimitive.content)
                            assertEquals(0, body.getValue("temperature").jsonPrimitive.int)
                            val chatTemplate = body.getValue("chat_template_kwargs").jsonObject
                            assertFalse(chatTemplate.getValue("enable_thinking").jsonPrimitive.boolean)
                            val messages = body.getValue("messages").jsonArray
                            val message = messages.single().jsonObject
                            assertEquals("user", message.getValue("role").jsonPrimitive.content)
                            val prompt = message.getValue("content").jsonPrimitive.content
                            assertContains(prompt, "The target language is zh-CN.")
                            assertContains(prompt, sourceTemplate)
                            assertFalse(prompt.contains("Shared custom prompt"))
                            respond("""{"choices":[{"message":{"content":${translatedTemplate.encodeJson()}}}]}""")
                        }
                    }
                }
            },
            onDeviceAI =
                object : OnDeviceAI {
                    override suspend fun isAvailable(): Boolean = false

                    override suspend fun translate(
                        source: String,
                        targetLanguage: String,
                        prompt: String,
                    ): String = error("Index-Translate must use the hosted API")

                    override suspend fun tldr(
                        source: String,
                        targetLanguage: String,
                        prompt: String,
                    ): String = error("This test only translates text")
                },
        )
}
