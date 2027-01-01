package dev.dimension.flare.data.translation

import dev.dimension.flare.common.decodeJson
import dev.dimension.flare.common.encodeJson
import dev.dimension.flare.data.datastore.model.AppSettings
import dev.dimension.flare.data.network.ai.AiCompletionService
import dev.dimension.flare.data.network.ktorClient
import dev.dimension.flare.ui.render.TranslationDocument
import dev.dimension.flare.ui.render.TranslationTokenKind
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.request.forms.FormDataContent
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.request.url
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.Parameters
import io.ktor.http.contentType
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive

internal object TranslationProvider {
    private val indexTranslateConfig =
        AppSettings.AiConfig(
            type =
                AppSettings.AiConfig.Type.OpenAI(
                    serverUrl = "https://index-translate.bilibili.com/v1",
                    apiKey = "",
                    model = "Index-Translate-35B-A3B",
                    extraBody = """{"temperature":0,"chat_template_kwargs":{"enable_thinking":false}}""",
                ),
        )

    suspend fun translateDocumentJson(
        settings: AppSettings,
        aiCompletionService: AiCompletionService,
        sourceTemplate: String,
        sourceJson: String,
        targetLanguage: String,
        prompt: String,
    ): String? =
        engine(
            settings = settings,
            aiCompletionService = aiCompletionService,
        ).translateDocumentJson(
            sourceTemplate = sourceTemplate,
            sourceJson = sourceJson,
            targetLanguage = targetLanguage,
            prompt = prompt,
        )

    suspend fun translateBatchDocumentJson(
        settings: AppSettings,
        aiCompletionService: AiCompletionService,
        sourceJson: String,
        sourceDocument: PreTranslationBatchDocument,
        targetLanguage: String,
        prompt: String,
    ): String? =
        engine(
            settings = settings,
            aiCompletionService = aiCompletionService,
        ).translateBatchDocumentJson(
            sourceJson = sourceJson,
            sourceDocument = sourceDocument,
            targetLanguage = targetLanguage,
            prompt = prompt,
        )

    private val defaultGoogleWebEngine: GoogleWebTranslationEngine by lazy {
        GoogleWebTranslationEngine()
    }

    private fun engine(
        settings: AppSettings,
        aiCompletionService: AiCompletionService,
    ): TranslationEngine =
        when (val provider = settings.translateConfig.provider) {
            is AppSettings.TranslateConfig.Provider.Plugin -> {
                PluginTranslationEngine(provider.pluginId)
            }

            AppSettings.TranslateConfig.Provider.AI -> {
                AiTranslationEngine(
                    config = settings.aiConfig,
                    aiCompletionService = aiCompletionService,
                )
            }

            AppSettings.TranslateConfig.Provider.IndexTranslate -> {
                AiTranslationEngine(
                    config = indexTranslateConfig,
                    aiCompletionService = aiCompletionService,
                )
            }

            AppSettings.TranslateConfig.Provider.GoogleWeb -> {
                defaultGoogleWebEngine
            }

            is AppSettings.TranslateConfig.Provider.DeepL -> {
                DeepLTranslationEngine(provider)
            }

            is AppSettings.TranslateConfig.Provider.GoogleCloud -> {
                GoogleCloudTranslationEngine(provider)
            }

            is AppSettings.TranslateConfig.Provider.LibreTranslate -> {
                LibreTranslateEngine(provider)
            }
        }
}

internal interface TranslationEngine {
    suspend fun translateDocumentJson(
        sourceTemplate: String,
        sourceJson: String,
        targetLanguage: String,
        prompt: String,
    ): String?

    suspend fun translateBatchDocumentJson(
        sourceJson: String,
        sourceDocument: PreTranslationBatchDocument,
        targetLanguage: String,
        prompt: String,
    ): String?
}

private class AiTranslationEngine(
    private val config: AppSettings.AiConfig,
    private val aiCompletionService: AiCompletionService,
) : TranslationEngine {
    override suspend fun translateDocumentJson(
        sourceTemplate: String,
        sourceJson: String,
        targetLanguage: String,
        prompt: String,
    ): String? {
        val sourceDocument = sourceJson.decodeJson(TranslationDocument.serializer())
        val translated =
            aiCompletionService.translate(
                config = config,
                source = sourceTemplate,
                targetLanguage = targetLanguage,
                prompt = prompt,
            ) ?: return null
        return AiPlaceholderTranslationSupport
            .reconstructDocument(
                sourceDocument = sourceDocument,
                translatedTemplate = TranslationResponseSanitizer.clean(translated),
                targetLanguage = targetLanguage,
            ).encodeJson(TranslationDocument.serializer())
    }

    override suspend fun translateBatchDocumentJson(
        sourceJson: String,
        sourceDocument: PreTranslationBatchDocument,
        targetLanguage: String,
        prompt: String,
    ): String? {
        val translated =
            aiCompletionService.translate(
                config = config,
                source = sourceJson,
                targetLanguage = targetLanguage,
                prompt = prompt,
            ) ?: return null
        return AiPlaceholderTranslationSupport
            .reconstructBatchDocument(
                sourceDocument = sourceDocument,
                translatedTemplate = TranslationResponseSanitizer.clean(translated),
                targetLanguage = targetLanguage,
            ).encodeJson(PreTranslationBatchDocument.serializer())
    }
}

internal class GoogleWebTranslationEngine(
    httpClientFactory: () -> HttpClient = { ktorClient() },
) : TranslationEngine {
    private val httpClient: HttpClient by lazy(httpClientFactory)

    override suspend fun translateDocumentJson(
        sourceTemplate: String,
        sourceJson: String,
        targetLanguage: String,
        prompt: String,
    ): String =
        translateDocumentWithSegments(
            sourceJson = sourceJson,
            targetLanguage = targetLanguage,
            translateTexts = { sourceTexts -> translateTexts(sourceTexts, targetLanguage) },
        )

    override suspend fun translateBatchDocumentJson(
        sourceJson: String,
        sourceDocument: PreTranslationBatchDocument,
        targetLanguage: String,
        prompt: String,
    ): String =
        translateBatchDocumentWithSegments(
            sourceDocument = sourceDocument,
            targetLanguage = targetLanguage,
            translateTexts = { sourceTexts -> translateTexts(sourceTexts, targetLanguage) },
        )

    private suspend fun translateTexts(
        sourceTexts: List<String>,
        targetLanguage: String,
    ): Map<String, TranslatedSegment> {
        if (sourceTexts.isEmpty()) {
            return emptyMap()
        }
        val semaphore = Semaphore(MAX_CONCURRENT_REQUESTS)
        return coroutineScope {
            sourceTexts
                .map { sourceText ->
                    async {
                        semaphore.withPermit {
                            sourceText to translateText(sourceText = sourceText, targetLanguage = targetLanguage)
                        }
                    }
                }.awaitAll()
                .toMap()
        }
    }

    private suspend fun translateText(
        sourceText: String,
        targetLanguage: String,
    ): TranslatedSegment {
        val requestText = GoogleWebTranslationWhitespaceSupport.trimBoundaryWhitespace(sourceText)
        if (requestText.isEmpty()) {
            return TranslatedSegment(text = sourceText, detectedSourceLanguage = null)
        }
        val response =
            httpClient
                .get {
                    url("https://translate.google.com/translate_a/single")
                    parameter("client", "gtx")
                    parameter("sl", "auto")
                    parameter("tl", targetLanguage)
                    parameter("dt", "t")
                    parameter("q", requestText)
                    parameter("ie", "UTF-8")
                    parameter("oe", "UTF-8")
                }.body<JsonArray>()
        val translatedText =
            buildString {
                response.firstOrNull()?.jsonArray?.forEach { item ->
                    item.jsonArray.firstOrNull()?.let { content ->
                        append(content.jsonPrimitive.content)
                    }
                }
            }
        val detectedSourceLanguage =
            LanguageDetector.sanitizeLanguageTag(
                (response.getOrNull(2) as? JsonPrimitive)?.contentOrNull,
            )
        return TranslatedSegment(
            text =
                GoogleWebTranslationWhitespaceSupport.preserveSourceBoundaryWhitespace(
                    sourceText = sourceText,
                    translatedText = translatedText,
                ),
            detectedSourceLanguage = detectedSourceLanguage,
        )
    }

    private companion object {
        private const val MAX_CONCURRENT_REQUESTS = 4
    }
}

internal class DeepLTranslationEngine(
    private val config: AppSettings.TranslateConfig.Provider.DeepL,
    httpClientFactory: () -> HttpClient = { ktorClient() },
) : TranslationEngine {
    private val httpClient: HttpClient by lazy(httpClientFactory)

    override suspend fun translateDocumentJson(
        sourceTemplate: String,
        sourceJson: String,
        targetLanguage: String,
        prompt: String,
    ): String =
        translateDocumentWithSegments(
            sourceJson = sourceJson,
            targetLanguage = targetLanguage,
            translateTexts = { sourceTexts -> translateTexts(sourceTexts, targetLanguage) },
        )

    override suspend fun translateBatchDocumentJson(
        sourceJson: String,
        sourceDocument: PreTranslationBatchDocument,
        targetLanguage: String,
        prompt: String,
    ): String =
        translateBatchDocumentWithSegments(
            sourceDocument = sourceDocument,
            targetLanguage = targetLanguage,
            translateTexts = { sourceTexts -> translateTexts(sourceTexts, targetLanguage) },
        )

    private suspend fun translateTexts(
        sourceTexts: List<String>,
        targetLanguage: String,
    ): Map<String, TranslatedSegment> =
        translateTextsInChunks(
            sourceTexts = sourceTexts,
            chunkSize = 50,
            translateChunk = { requestTexts ->
                require(config.apiKey.isNotBlank()) { "DeepL API key is not configured" }
                val response =
                    httpClient
                        .post {
                            url(
                                if (config.usePro) {
                                    "https://api.deepl.com/v2/translate"
                                } else {
                                    "https://api-free.deepl.com/v2/translate"
                                },
                            )
                            header(HttpHeaders.Authorization, "DeepL-Auth-Key ${config.apiKey}")
                            contentType(ContentType.Application.FormUrlEncoded)
                            setBody(
                                FormDataContent(
                                    Parameters.build {
                                        requestTexts.forEach { text ->
                                            append("text", text)
                                        }
                                        append("target_lang", targetLanguage.toDeepLTargetLanguage())
                                    },
                                ),
                            )
                        }.body<DeepLTranslateResponse>()
                response.translations.map { translation ->
                    TranslatedSegment(
                        text = translation.text.trim(),
                        detectedSourceLanguage = LanguageDetector.sanitizeLanguageTag(translation.detectedSourceLanguage),
                    )
                }
            },
        )
}

internal class GoogleCloudTranslationEngine(
    private val config: AppSettings.TranslateConfig.Provider.GoogleCloud,
    httpClientFactory: () -> HttpClient = { ktorClient() },
) : TranslationEngine {
    private val httpClient: HttpClient by lazy(httpClientFactory)

    override suspend fun translateDocumentJson(
        sourceTemplate: String,
        sourceJson: String,
        targetLanguage: String,
        prompt: String,
    ): String =
        translateDocumentWithSegments(
            sourceJson = sourceJson,
            targetLanguage = targetLanguage,
            translateTexts = { sourceTexts -> translateTexts(sourceTexts, targetLanguage) },
        )

    override suspend fun translateBatchDocumentJson(
        sourceJson: String,
        sourceDocument: PreTranslationBatchDocument,
        targetLanguage: String,
        prompt: String,
    ): String =
        translateBatchDocumentWithSegments(
            sourceDocument = sourceDocument,
            targetLanguage = targetLanguage,
            translateTexts = { sourceTexts -> translateTexts(sourceTexts, targetLanguage) },
        )

    private suspend fun translateTexts(
        sourceTexts: List<String>,
        targetLanguage: String,
    ): Map<String, TranslatedSegment> =
        translateTextsInChunks(
            sourceTexts = sourceTexts,
            chunkSize = 100,
            translateChunk = { requestTexts ->
                require(config.apiKey.isNotBlank()) { "Google Cloud Translation API key is not configured" }
                val response =
                    httpClient
                        .post {
                            url("https://translation.googleapis.com/language/translate/v2")
                            parameter("key", config.apiKey)
                            contentType(ContentType.Application.Json)
                            setBody(
                                GoogleCloudTranslateV2Request(
                                    q = requestTexts,
                                    target = targetLanguage.toGoogleCloudTargetLanguage(),
                                    format = "text",
                                ),
                            )
                        }.body<GoogleCloudTranslateV2Response>()
                require(response.data.translations.size == requestTexts.size) {
                    "Google Cloud Translation provider returned ${response.data.translations.size} results for ${requestTexts.size} inputs"
                }
                requestTexts.zip(response.data.translations).map { (sourceText, translation) ->
                    TranslatedSegment(
                        text =
                            GoogleWebTranslationWhitespaceSupport
                                .normalizeExpandedInternalNewlines(
                                    sourceText = sourceText,
                                    translatedText = translation.translatedText,
                                ).trim(),
                        detectedSourceLanguage = LanguageDetector.sanitizeLanguageTag(translation.detectedSourceLanguage),
                    )
                }
            },
        )
}

internal class LibreTranslateEngine(
    private val config: AppSettings.TranslateConfig.Provider.LibreTranslate,
    httpClientFactory: () -> HttpClient = { ktorClient() },
) : TranslationEngine {
    private val httpClient by lazy(httpClientFactory)

    override suspend fun translateDocumentJson(
        sourceTemplate: String,
        sourceJson: String,
        targetLanguage: String,
        prompt: String,
    ): String =
        translateDocumentWithSegments(
            sourceJson = sourceJson,
            targetLanguage = targetLanguage,
            translateTexts = { sourceTexts -> translateTexts(sourceTexts, targetLanguage) },
        )

    override suspend fun translateBatchDocumentJson(
        sourceJson: String,
        sourceDocument: PreTranslationBatchDocument,
        targetLanguage: String,
        prompt: String,
    ): String =
        translateBatchDocumentWithSegments(
            sourceDocument = sourceDocument,
            targetLanguage = targetLanguage,
            translateTexts = { sourceTexts -> translateTexts(sourceTexts, targetLanguage) },
        )

    private suspend fun translateTexts(
        sourceTexts: List<String>,
        targetLanguage: String,
    ): Map<String, TranslatedSegment> =
        translateTextsInChunks(
            sourceTexts = sourceTexts,
            chunkSize = 60,
            translateChunk = { requestTexts ->
                val baseUrl = config.baseUrl.trim().trimEnd('/')
                require(baseUrl.isNotBlank()) { "LibreTranslate base URL is not configured" }
                val response =
                    httpClient
                        .post {
                            url("$baseUrl/translate")
                            expectSuccess = true
                            contentType(ContentType.Application.Json)
                            setBody(
                                LibreTranslateRequest(
                                    q = requestTexts,
                                    source = "auto",
                                    target = targetLanguage.toLibreTranslateTargetLanguage(),
                                    format = "text",
                                    apiKey = config.apiKey.ifBlank { null },
                                ),
                            )
                        }.body<LibreTranslateResponse>()
                val detectedLanguages =
                    extractLibreTranslateDetectedLanguages(
                        detectedLanguage = response.detectedLanguage,
                        count = response.translatedText.size,
                    )
                response.translatedText.mapIndexed { index, text ->
                    TranslatedSegment(
                        text = text,
                        detectedSourceLanguage = detectedLanguages.getOrNull(index),
                    )
                }
            },
        )
}

private data class TranslatedSegment(
    val text: String,
    val detectedSourceLanguage: String?,
)

private suspend fun translateDocumentWithSegments(
    sourceJson: String,
    targetLanguage: String,
    translateTexts: suspend (List<String>) -> Map<String, TranslatedSegment>,
): String {
    val document = sourceJson.decodeJson(TranslationDocument.serializer())
    val segments =
        translateTexts(
            GoogleWebTranslationDocumentSupport.collectUniqueTranslatableTexts(document),
        )
    return GoogleWebTranslationDocumentSupport
        .applyTranslations(
            document = document,
            targetLanguage = targetLanguage,
            translatedTexts = segments.mapValues { it.value.text },
            detectedLanguages = segments.mapValues { it.value.detectedSourceLanguage },
        ).encodeJson(TranslationDocument.serializer())
}

private suspend fun translateBatchDocumentWithSegments(
    sourceDocument: PreTranslationBatchDocument,
    targetLanguage: String,
    translateTexts: suspend (List<String>) -> Map<String, TranslatedSegment>,
): String {
    val segments =
        translateTexts(
            GoogleWebTranslationDocumentSupport.collectUniqueTranslatableTexts(sourceDocument),
        )
    return GoogleWebTranslationDocumentSupport
        .applyTranslations(
            document = sourceDocument,
            targetLanguage = targetLanguage,
            translatedTexts = segments.mapValues { it.value.text },
            detectedLanguages = segments.mapValues { it.value.detectedSourceLanguage },
        ).encodeJson(PreTranslationBatchDocument.serializer())
}

private fun extractLibreTranslateDetectedLanguages(
    detectedLanguage: JsonElement?,
    count: Int,
): List<String?> {
    if (count <= 0) {
        return emptyList()
    }
    return when (detectedLanguage) {
        is JsonObject -> {
            val language = extractLibreTranslateLanguage(detectedLanguage)
            List(count) { language }
        }

        is JsonArray -> {
            if (detectedLanguage.size == 1) {
                val language = extractLibreTranslateLanguage(detectedLanguage[0])
                List(count) { language }
            } else {
                List(count) { index ->
                    extractLibreTranslateLanguage(detectedLanguage.getOrNull(index))
                }
            }
        }

        else -> {
            List(count) { null }
        }
    }
}

private fun extractLibreTranslateLanguage(element: JsonElement?): String? {
    val obj = element as? JsonObject ?: return null
    val raw = (obj["language"] as? JsonPrimitive)?.contentOrNull
    return LanguageDetector.sanitizeLanguageTag(raw)
}

private suspend fun translateTextsInChunks(
    sourceTexts: List<String>,
    chunkSize: Int,
    translateChunk: suspend (List<String>) -> List<TranslatedSegment>,
): Map<String, TranslatedSegment> {
    if (sourceTexts.isEmpty()) {
        return emptyMap()
    }

    val translated = LinkedHashMap<String, TranslatedSegment>(sourceTexts.size)
    sourceTexts.chunked(chunkSize).forEach { chunk ->
        val prepared =
            chunk.map { sourceText ->
                PreparedSourceText(
                    source = sourceText,
                    trimmed = GoogleWebTranslationWhitespaceSupport.trimBoundaryWhitespace(sourceText),
                )
            }
        val nonBlank = prepared.filter { it.trimmed.isNotEmpty() }
        val translatedChunk =
            if (nonBlank.isEmpty()) {
                emptyList()
            } else {
                translateChunk(nonBlank.map { it.trimmed })
            }
        require(translatedChunk.size == nonBlank.size) {
            "Translation provider returned ${translatedChunk.size} results for ${nonBlank.size} inputs"
        }

        var translatedIndex = 0
        prepared.forEach { item ->
            translated[item.source] =
                if (item.trimmed.isEmpty()) {
                    TranslatedSegment(
                        text = item.source,
                        detectedSourceLanguage = null,
                    )
                } else {
                    val segment = translatedChunk[translatedIndex++]
                    TranslatedSegment(
                        text =
                            GoogleWebTranslationWhitespaceSupport.preserveSourceBoundaryWhitespace(
                                sourceText = item.source,
                                translatedText = segment.text,
                            ),
                        detectedSourceLanguage = segment.detectedSourceLanguage,
                    )
                }
        }
    }
    return translated
}

private data class PreparedSourceText(
    val source: String,
    val trimmed: String,
)

internal fun String.toDeepLTargetLanguage(): String {
    val normalized =
        replace('_', '-')
            .trim()
            .uppercase()
    if (normalized.isBlank()) {
        return normalized
    }

    val parts = normalized.split('-').filter { it.isNotBlank() }
    val language = parts.firstOrNull() ?: return normalized
    val qualifiers = parts.drop(1).toSet()

    return when (language) {
        "EN" -> {
            if ("GB" in qualifiers) {
                "EN-GB"
            } else {
                "EN-US"
            }
        }

        "PT" -> {
            if ("BR" in qualifiers) {
                "PT-BR"
            } else {
                "PT-PT"
            }
        }

        "ZH" -> {
            when {
                qualifiers.any { it in setOf("HANT", "TW", "HK", "MO", "CHT") } -> "ZH-HANT"
                qualifiers.any { it in setOf("HANS", "CN", "SG", "CHS", "CH") } -> "ZH-HANS"
                else -> "ZH"
            }
        }

        else -> {
            language
        }
    }
}

private fun String.toGoogleCloudTargetLanguage(): String = replace('_', '-').trim()

private fun String.toLibreTranslateTargetLanguage(): String {
    val parts =
        trim()
            .substringBefore('@')
            .replace('_', '-')
            .lowercase()
            .split('-')
    val language = parts.first()
    val qualifiers = parts.drop(1).takeWhile { it.length > 1 }

    // The original model codes also work on servers without BCP 47 aliases.
    return when (language) {
        "zh" -> {
            when {
                "hant" in qualifiers -> "zt"
                "hans" in qualifiers -> "zh"
                qualifiers.any { it in setOf("tw", "hk", "mo") } -> "zt"
                else -> "zh"
            }
        }

        "pt" -> {
            if ("br" in qualifiers) "pb" else "pt"
        }

        else -> {
            language
        }
    }
}

@Serializable
private data class DeepLTranslateResponse(
    val translations: List<DeepLTranslation>,
)

@Serializable
private data class DeepLTranslation(
    val text: String,
    @SerialName("detected_source_language")
    val detectedSourceLanguage: String? = null,
)

@Serializable
private data class GoogleCloudTranslateV2Request(
    val q: List<String>,
    val target: String,
    val format: String,
)

@Serializable
private data class GoogleCloudTranslateV2Response(
    val data: GoogleCloudTranslateV2Data = GoogleCloudTranslateV2Data(),
)

@Serializable
private data class GoogleCloudTranslateV2Data(
    val translations: List<GoogleCloudTranslation> = emptyList(),
)

@Serializable
private data class GoogleCloudTranslation(
    @SerialName("translatedText")
    val translatedText: String,
    @SerialName("detectedSourceLanguage")
    val detectedSourceLanguage: String? = null,
)

@Serializable
private data class LibreTranslateRequest(
    val q: List<String>,
    val source: String,
    val target: String,
    val format: String,
    @SerialName("api_key")
    val apiKey: String? = null,
)

@Serializable
private data class LibreTranslateResponse(
    @SerialName("translatedText")
    val translatedText: List<String>,
    @SerialName("detectedLanguage")
    val detectedLanguage: JsonElement? = null,
)

internal object GoogleWebTranslationDocumentSupport {
    fun collectUniqueTranslatableTexts(document: TranslationDocument): List<String> =
        LinkedHashSet<String>()
            .apply {
                document.blocks.forEach { block ->
                    block.tokens.forEach { token ->
                        if (token.kind == TranslationTokenKind.Translatable && token.text.isNotBlank()) {
                            add(token.text)
                        }
                    }
                }
            }.toList()

    fun collectUniqueTranslatableTexts(document: PreTranslationBatchDocument): List<String> =
        LinkedHashSet<String>()
            .apply {
                document.items.forEach { item ->
                    collectTranslatableTexts(item.payload)
                }
            }.toList()

    fun applyTranslations(
        document: TranslationDocument,
        targetLanguage: String,
        translatedTexts: Map<String, String>,
        detectedLanguages: Map<String, String?> = emptyMap(),
    ): TranslationDocument =
        document.copy(
            targetLanguage = targetLanguage,
            detectedSourceLanguage = resolveDominantLanguage(listOf(document), detectedLanguages),
            blocks =
                document.blocks.map { block ->
                    block.copy(
                        tokens =
                            block.tokens.map { token ->
                                when {
                                    token.kind != TranslationTokenKind.Translatable || token.text.isBlank() -> {
                                        token
                                    }

                                    else -> {
                                        token.copy(
                                            text =
                                                translatedTexts[token.text]
                                                    ?: error("Missing translated text for token '${token.text.take(50)}'"),
                                        )
                                    }
                                }
                            },
                    )
                },
        )

    fun applyTranslations(
        document: PreTranslationBatchDocument,
        targetLanguage: String,
        translatedTexts: Map<String, String>,
        detectedLanguages: Map<String, String?> = emptyMap(),
    ): PreTranslationBatchDocument =
        document.copy(
            targetLanguage = targetLanguage,
            items =
                document.items.map { item ->
                    val payload = item.payload
                    item.copy(
                        payload =
                            payload?.let {
                                applyTranslations(
                                    payload = it,
                                    targetLanguage = targetLanguage,
                                    translatedTexts = translatedTexts,
                                    detectedLanguages = detectedLanguages,
                                )
                            },
                        detectedSourceLanguage =
                            resolveDominantLanguage(
                                listOfNotNull(
                                    payload?.content,
                                    payload?.contentWarning,
                                    payload?.title,
                                    payload?.description,
                                ),
                                detectedLanguages,
                            ),
                    )
                },
        )

    private fun MutableSet<String>.collectTranslatableTexts(payload: PreTranslationBatchPayload?) {
        if (payload == null) {
            return
        }
        collectTranslatableTexts(payload.content)
        collectTranslatableTexts(payload.contentWarning)
        collectTranslatableTexts(payload.title)
        collectTranslatableTexts(payload.description)
    }

    private fun MutableSet<String>.collectTranslatableTexts(document: TranslationDocument?) {
        if (document == null) {
            return
        }
        addAll(collectUniqueTranslatableTexts(document))
    }

    private fun applyTranslations(
        payload: PreTranslationBatchPayload,
        targetLanguage: String,
        translatedTexts: Map<String, String>,
        detectedLanguages: Map<String, String?>,
    ): PreTranslationBatchPayload =
        PreTranslationBatchPayload(
            content = payload.content?.let { applyTranslations(it, targetLanguage, translatedTexts, detectedLanguages) },
            contentWarning =
                payload.contentWarning?.let { applyTranslations(it, targetLanguage, translatedTexts, detectedLanguages) },
            title = payload.title?.let { applyTranslations(it, targetLanguage, translatedTexts, detectedLanguages) },
            description = payload.description?.let { applyTranslations(it, targetLanguage, translatedTexts, detectedLanguages) },
        )

    private fun resolveDominantLanguage(
        documents: Iterable<TranslationDocument?>,
        detectedLanguages: Map<String, String?>,
    ): String? {
        if (detectedLanguages.isEmpty()) {
            return null
        }
        val weights = LinkedHashMap<String, Int>()
        documents.forEach { document ->
            document?.blocks?.forEach { block ->
                block.tokens.forEach { token ->
                    if (token.kind == TranslationTokenKind.Translatable && token.text.isNotBlank()) {
                        val language = LanguageDetector.sanitizeLanguageTag(detectedLanguages[token.text])
                        if (language != null) {
                            val weight = token.text.trim().length
                            if (weight > 0) {
                                weights[language] = (weights[language] ?: 0) + weight
                            }
                        }
                    }
                }
            }
        }
        return weights.maxByOrNull { it.value }?.key
    }
}

internal object GoogleWebTranslationWhitespaceSupport {
    fun trimBoundaryWhitespace(text: String): String = text.trim { it.isWhitespace() }

    fun normalizeExpandedInternalNewlines(
        sourceText: String,
        translatedText: String,
    ): String {
        if (!sourceText.contains('\n') || sourceText.contains("\n\n")) {
            return translatedText
        }
        return translatedText.replace(Regex("\\n{2,}"), "\n")
    }

    fun preserveSourceBoundaryWhitespace(
        sourceText: String,
        translatedText: String,
    ): String {
        val leadingWhitespace = sourceText.takeWhile { it.isWhitespace() }
        val trailingWhitespace = sourceText.reversed().takeWhile { it.isWhitespace() }.reversed()
        val translatedCore = trimBoundaryWhitespace(translatedText)
        return buildString(sourceText.length + translatedCore.length) {
            append(leadingWhitespace)
            append(translatedCore)
            append(trailingWhitespace)
        }
    }
}

private class PluginTranslationEngine(
    private val pluginId: String,
) : TranslationEngine {
    override suspend fun translateDocumentJson(
        sourceTemplate: String,
        sourceJson: String,
        targetLanguage: String,
        prompt: String,
    ): String? = service().translate(pluginId, sourceTemplate, sourceJson, targetLanguage, prompt, batch = false)

    override suspend fun translateBatchDocumentJson(
        sourceJson: String,
        sourceDocument: PreTranslationBatchDocument,
        targetLanguage: String,
        prompt: String,
    ): String? = service().translate(pluginId, null, sourceJson, targetLanguage, prompt, batch = true)

    private fun service(): PluginTranslationService = checkNotNull(pluginTranslationServiceOrNull()) { "Plugin translation is unavailable" }
}
