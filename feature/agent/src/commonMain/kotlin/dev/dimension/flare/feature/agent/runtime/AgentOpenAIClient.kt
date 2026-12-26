package dev.dimension.flare.feature.agent.runtime

import ai.koog.agents.core.tools.ToolDescriptor
import ai.koog.agents.core.tools.ToolParameterDescriptor
import ai.koog.agents.core.tools.ToolParameterType
import ai.koog.http.client.KoogHttpClient
import ai.koog.http.client.KoogHttpClientException
import ai.koog.prompt.Prompt
import ai.koog.prompt.dsl.ModerationResult
import ai.koog.prompt.executor.clients.LLMClient
import ai.koog.prompt.executor.clients.LLMClientException
import ai.koog.prompt.llm.LLMCapability.OpenAIEndpoint
import ai.koog.prompt.llm.LLMProvider
import ai.koog.prompt.llm.LLModel
import ai.koog.prompt.message.AttachmentContent
import ai.koog.prompt.message.AttachmentSource
import ai.koog.prompt.message.Message
import ai.koog.prompt.message.MessagePart
import ai.koog.prompt.message.ResponseMetaInfo
import ai.koog.prompt.params.LLMParams
import ai.koog.utils.time.KoogClock
import dev.dimension.flare.data.datastore.model.AiRequestHeader
import dev.dimension.flare.data.network.ai.openAIRequestHeaders
import dev.dimension.flare.data.network.ai.redactAiHeaderValues
import dev.dimension.flare.feature.agent.common.upstreamErrorMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import kotlin.uuid.Uuid

internal const val AGENT_RESPONSES_SCOPE = "flare_responses_scope"
internal const val OPENAI_RESPONSES_REPLAY_ITEMS = "openai_responses_replay_items"

internal val OpenAIEndpoint.scopeKey: String
    get() =
        when (this) {
            OpenAIEndpoint.Completions -> "flare_completions_scope"
            OpenAIEndpoint.Responses -> AGENT_RESPONSES_SCOPE
        }

internal class AgentOpenAIClient(
    apiKey: String,
    private val customHeaders: List<AiRequestHeader>,
    baseUrl: String,
    httpClientFactory: KoogHttpClient.Factory,
    private val scope: JsonPrimitive,
    private val preferredEndpoint: OpenAIEndpoint,
    private val pinnedEndpoint: OpenAIEndpoint?,
    private val chatCompletionsPath: String = "chat/completions",
    private val responsesApiPath: String = "responses",
    private val confirmEndpoint: (OpenAIEndpoint) -> Unit,
) : LLMClient() {
    override val clientName: String = OPENAI_CLIENT_NAME

    private val httpClient: KoogHttpClient =
        httpClientFactory.create(
            clientName = OPENAI_CLIENT_NAME,
            baseUrl = baseUrl,
            headers = openAIRequestHeaders(apiKey, customHeaders),
            queryParameters = emptyMap(),
            requestTimeoutMillis = DEFAULT_REQUEST_TIMEOUT_MS,
            connectTimeoutMillis = DEFAULT_CONNECT_TIMEOUT_MS,
            socketTimeoutMillis = DEFAULT_SOCKET_TIMEOUT_MS,
            json = OPEN_AI_JSON,
        )

    private var confirmedEndpoint: OpenAIEndpoint? = null

    override fun llmProvider(): LLMProvider = LLMProvider.OpenAI

    override suspend fun moderate(
        prompt: Prompt,
        model: LLModel,
    ): ModerationResult = throw UnsupportedOperationException("Moderation is not supported by Flare's OpenAI agent client")

    override fun close() {
        httpClient.close()
    }

    override suspend fun execute(
        prompt: Prompt,
        model: LLModel,
        tools: List<ToolDescriptor>,
    ): Message.Assistant {
        val pinned = pinnedEndpoint ?: confirmedEndpoint
        var endpoint = pinned ?: preferredEndpoint
        val response =
            try {
                try {
                    executeOn(endpoint, prompt, model, tools)
                } catch (error: Exception) {
                    currentCoroutineContext().ensureActive()
                    if (error is CancellationException || pinned != null || !error.rejectsEndpoint(endpoint)) throw error
                    endpoint =
                        when (endpoint) {
                            OpenAIEndpoint.Completions -> OpenAIEndpoint.Responses
                            OpenAIEndpoint.Responses -> OpenAIEndpoint.Completions
                        }
                    executeOn(endpoint, prompt, model, tools)
                }
            } catch (error: Exception) {
                if (error is CancellationException || customHeaders.isEmpty()) throw error
                throw error.withoutEchoedHeaders(customHeaders)
            }
        if (tools.isNotEmpty() && confirmedEndpoint == null) {
            confirmedEndpoint = endpoint
            confirmEndpoint(endpoint)
        }
        return response
    }

    private suspend fun executeOn(
        endpoint: OpenAIEndpoint,
        prompt: Prompt,
        model: LLModel,
        tools: List<ToolDescriptor>,
    ): Message.Assistant {
        val scopedPrompt =
            prompt.withMessages { messages ->
                messages.mapNotNull { message ->
                    if (message !is Message.Assistant) return@mapNotNull message
                    if (message.metaInfo.metadata?.get(endpoint.scopeKey) == scope) return@mapNotNull message
                    val parts = message.parts.filterNot { it is MessagePart.Reasoning }
                    parts.takeIf { it.isNotEmpty() }?.let {
                        message.copy(parts = it, metaInfo = message.metaInfo.copy(metadata = null), rawResponse = null)
                    }
                }
            }
        val response =
            when (endpoint) {
                OpenAIEndpoint.Completions -> executeChatCompletions(scopedPrompt, model, tools)
                OpenAIEndpoint.Responses -> executeResponses(scopedPrompt, model, tools)
            }
        return response.copy(
            metaInfo =
                response.metaInfo.copy(
                    metadata = JsonObject(response.metaInfo.metadata.orEmpty() + (endpoint.scopeKey to scope)),
                ),
        )
    }

    private suspend fun executeChatCompletions(
        prompt: Prompt,
        model: LLModel,
        tools: List<ToolDescriptor>,
    ): Message.Assistant {
        val requestJson = buildChatCompletionsRequest(prompt, model, tools)
        val raw =
            httpClient.post(
                path = chatCompletionsPath,
                requestBody = requestJson,
                requestBodyType = String::class,
                responseType = String::class,
            )
        return parseChatCompletionsResponse(raw)
    }

    private suspend fun executeResponses(
        prompt: Prompt,
        model: LLModel,
        tools: List<ToolDescriptor>,
    ): Message.Assistant {
        val requestJson = buildResponsesRequest(prompt, model, tools)
        val raw =
            httpClient.post(
                path = responsesApiPath,
                requestBody = requestJson,
                requestBodyType = String::class,
                responseType = String::class,
            )
        return parseResponsesResponse(raw)
    }

    private fun buildChatCompletionsRequest(
        prompt: Prompt,
        model: LLModel,
        tools: List<ToolDescriptor>,
    ): String {
        val params = prompt.params
        val body =
            buildJsonObject {
                params.additionalProperties.orEmpty().forEach { (key, value) ->
                    if (key !in CHAT_RESERVED_FIELDS && (params.maxTokens == null || key != "max_tokens")) {
                        put(key, value)
                    }
                }
                put("model", model.id)
                put("messages", buildChatMessages(prompt.messages))
                params.temperature?.let { put("temperature", it) }
                params.maxTokens?.let { put("max_completion_tokens", it) }
                params.numberOfChoices?.let { put("n", it) }
                params.user?.let { put("user", it) }
                if (tools.isNotEmpty()) {
                    putJsonArray("tools") {
                        tools.forEach { tool ->
                            addJsonObject {
                                put("type", "function")
                                putJsonObject("function") {
                                    put("name", tool.name)
                                    if (tool.description.isNotEmpty()) put("description", tool.description)
                                    put("parameters", tool.toJsonSchema())
                                }
                            }
                        }
                    }
                }
                params.toolChoice?.let { choice ->
                    put("tool_choice", choice.toChatJson())
                }
            }
        return OPEN_AI_JSON.encodeToString(JsonObject.serializer(), body)
    }

    private fun buildChatMessages(messages: List<Message>): JsonArray =
        buildJsonArray {
            messages.forEach { message ->
                when (message) {
                    is Message.System -> {
                        addJsonObject {
                            put("role", "system")
                            put("content", message.textContent())
                        }
                    }

                    is Message.User -> {
                        val toolResults = message.parts.filterIsInstance<MessagePart.Tool.Result>()
                        val contentParts = message.parts.filterIsInstance<MessagePart.ContentPart>()
                        val toolImages = mutableListOf<MessagePart.Attachment>()
                        toolResults.forEach { result ->
                            addJsonObject {
                                put("role", "tool")
                                put("tool_call_id", result.id ?: Uuid.random().toString())
                                put("content", result.output)
                            }
                            result.parts.forEach { part ->
                                if (part is MessagePart.Attachment && part.source is AttachmentSource.Image) {
                                    toolImages += part
                                }
                            }
                        }
                        val userParts = toolImages + contentParts
                        if (userParts.isNotEmpty()) {
                            addJsonObject {
                                put("role", "user")
                                put("content", buildChatContent(userParts))
                            }
                        }
                    }

                    is Message.Assistant -> {
                        val contentParts = message.parts.filterIsInstance<MessagePart.ContentPart>()
                        val reasoningTexts = message.parts.filterIsInstance<MessagePart.Reasoning>().flatMap { it.content }
                        val toolCalls = message.parts.filterIsInstance<MessagePart.Tool.Call>()
                        addJsonObject {
                            put("role", "assistant")
                            if (contentParts.isNotEmpty()) {
                                put("content", buildChatContent(contentParts))
                            } else {
                                put("content", JsonNull)
                            }
                            if (reasoningTexts.isNotEmpty()) {
                                put("reasoning_content", reasoningTexts.joinToString("\n"))
                            }
                            if (toolCalls.isNotEmpty()) {
                                putJsonArray("tool_calls") {
                                    toolCalls.forEach { call ->
                                        addJsonObject {
                                            put("id", call.id ?: Uuid.random().toString())
                                            put("type", "function")
                                            putJsonObject("function") {
                                                put("name", call.tool)
                                                put("arguments", call.args)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

    private fun buildChatContent(parts: List<MessagePart.ContentPart>): JsonElement {
        val hasAttachment = parts.any { it is MessagePart.Attachment }
        if (!hasAttachment) {
            return JsonPrimitive(parts.filterIsInstance<MessagePart.Text>().joinToString("") { it.text })
        }
        return buildJsonArray {
            parts.forEach { part ->
                when (part) {
                    is MessagePart.Text -> {
                        addJsonObject {
                            put("type", "text")
                            put("text", part.text)
                        }
                    }

                    is MessagePart.Attachment -> {
                        addJsonObject {
                            put("type", "image_url")
                            putJsonObject("image_url") {
                                put("url", part.imageUrlOrDataUri())
                            }
                        }
                    }
                }
            }
        }
    }

    private fun parseChatCompletionsResponse(raw: String): Message.Assistant {
        val root = OPEN_AI_JSON.parseToJsonElement(raw).jsonObject
        root.extractErrorMessage()?.let { throw LLMClientException(clientName, it) }
        val choice =
            root.arrayOrNull("choices")?.firstOrNull()?.jsonObject
                ?: throw LLMClientException(clientName, "Empty choices in response")
        val message =
            choice["message"] as? JsonObject
                ?: throw LLMClientException(clientName, "Missing assistant message in response")
        val parts =
            buildList {
                val reasoning = message.stringOrNull("reasoning_content") ?: message.stringOrNull("reasoning")
                if (!reasoning.isNullOrBlank()) {
                    add(MessagePart.Reasoning(content = listOf(reasoning)))
                }
                val toolCalls = message.arrayOrNull("tool_calls").orEmpty()
                when (val content = message["content"]) {
                    is JsonPrimitive -> {
                        if (!content.isString) {
                            // Ignore non-string primitives such as null represented as JsonNull.
                        } else if (content.content.isNotEmpty() || toolCalls.isEmpty()) {
                            add(MessagePart.Text(content.content))
                        }
                    }

                    is JsonArray -> {
                        content.forEach { item ->
                            val obj = item as? JsonObject ?: return@forEach
                            val text = obj.stringOrNull("text") ?: obj.stringOrNull("refusal")
                            if (text != null) add(MessagePart.Text(text))
                        }
                    }

                    else -> Unit
                }
                message.stringOrNull("refusal")?.takeIf { it.isNotEmpty() }?.let { add(MessagePart.Text(it)) }
                toolCalls.forEach { item ->
                    val call = item as? JsonObject ?: return@forEach
                    val function = call["function"] as? JsonObject ?: return@forEach
                    add(
                        MessagePart.Tool.Call(
                            id = call.stringOrNull("id"),
                            tool = function.stringOrNull("name").orEmpty(),
                            args = function.stringOrNull("arguments").orEmpty(),
                        ),
                    )
                }
            }
        val usage = root["usage"] as? JsonObject
        val metaInfo =
            ResponseMetaInfo.create(
                clock = KoogClock.System,
                totalTokensCount = usage?.intOrNull("total_tokens"),
                inputTokensCount = usage?.intOrNull("prompt_tokens"),
                outputTokensCount = usage?.intOrNull("completion_tokens"),
                modelId = root.stringOrNull("model"),
            )
        return Message.Assistant(
            parts = parts,
            metaInfo = metaInfo,
            finishReason = choice.stringOrNull("finish_reason"),
            rawResponse = root,
        )
    }

    private fun buildResponsesRequest(
        prompt: Prompt,
        model: LLModel,
        tools: List<ToolDescriptor>,
    ): String {
        val params = prompt.params.forResponses()
        val body =
            buildJsonObject {
                params.additionalProperties.forEach { (key, value) ->
                    if (key !in RESPONSES_BODY_OWNED_FIELDS) put(key, value)
                }
                put("model", model.id)
                put("input", buildResponsesInput(prompt.messages))
                put("store", false)
                params.temperature?.let { put("temperature", it) }
                params.maxTokens?.let { put("max_output_tokens", it) }
                prompt.params.user?.let { put("user", it) }
                if (tools.isNotEmpty()) {
                    putJsonArray("tools") {
                        tools.forEach { tool ->
                            addJsonObject {
                                put("type", "function")
                                put("name", tool.name)
                                if (tool.description.isNotEmpty()) put("description", tool.description)
                                put("parameters", tool.toJsonSchema())
                            }
                        }
                    }
                }
                params.toolChoice?.let { choice ->
                    put("tool_choice", choice.toResponsesJson())
                }
            }
        return OPEN_AI_JSON.encodeToString(JsonObject.serializer(), body)
    }

    private fun buildResponsesInput(messages: List<Message>): JsonArray =
        buildJsonArray {
            messages.forEach { message ->
                when (message) {
                    is Message.System -> {
                        addJsonObject {
                            put("type", "message")
                            put("role", "developer")
                            putJsonArray("content") {
                                message.parts.forEach { part ->
                                    addJsonObject {
                                        put("type", "input_text")
                                        put("text", part.text)
                                    }
                                }
                            }
                        }
                    }

                    is Message.User -> {
                        val toolResults = message.parts.filterIsInstance<MessagePart.Tool.Result>()
                        val contentParts = message.parts.filterIsInstance<MessagePart.ContentPart>()
                        toolResults.forEach { result ->
                            addJsonObject {
                                put("type", "function_call_output")
                                put("call_id", result.id ?: Uuid.random().toString())
                                put("output", buildResponsesToolOutput(result))
                            }
                        }
                        if (contentParts.isNotEmpty()) {
                            addJsonObject {
                                put("type", "message")
                                put("role", "user")
                                putJsonArray("content") {
                                    contentParts.forEach { part -> add(part.toResponsesInputContent()) }
                                }
                            }
                        }
                    }

                    is Message.Assistant -> {
                        buildResponsesAssistantItems(message).forEach(::add)
                    }
                }
            }
        }

    private fun buildResponsesAssistantItems(message: Message.Assistant): List<JsonObject> {
        val replayItems =
            (message.metaInfo.metadata?.get(OPENAI_RESPONSES_REPLAY_ITEMS) as? JsonArray)
                ?.mapNotNull { it as? JsonObject }
                .orEmpty()
        if (replayItems.isEmpty()) {
            return message.parts.map(::toResponsesFallbackItem)
        }
        val remainingReasoning = message.parts.filterIsInstance<MessagePart.Reasoning>().toMutableList()
        val remainingTexts = message.parts.filterIsInstance<MessagePart.Text>().toMutableList()
        val remainingCalls = message.parts.filterIsInstance<MessagePart.Tool.Call>().toMutableList()
        val emitted = mutableListOf<JsonObject>()
        replayItems.forEach { item ->
            when (item.stringOrNull("type")) {
                "reasoning" -> {
                    val itemId = item.stringOrNull("id")
                    val itemEncrypted = item.stringOrNull("encrypted_content")
                    val matchIndex =
                        remainingReasoning.indexOfFirst { part ->
                            (itemId != null && part.id == itemId) ||
                                (itemEncrypted != null && part.encrypted == itemEncrypted) ||
                                (itemId == null && itemEncrypted == null && part.id == null && part.encrypted == null)
                        }
                    if (matchIndex >= 0) {
                        remainingReasoning.removeAt(matchIndex)
                        emitted += item
                    }
                }

                "message" -> {
                    val texts = item.extractOutputMessageTexts()
                    if (texts.isEmpty()) return@forEach
                    val matchedIndices = mutableListOf<Int>()
                    var searchFrom = 0
                    for (text in texts) {
                        val idx =
                            (searchFrom..remainingTexts.lastIndex).firstOrNull { remainingTexts[it].text == text }
                                ?: remainingTexts.indexOfFirst { it.text == text }
                        if (idx >= 0 && idx !in matchedIndices) {
                            matchedIndices += idx
                            searchFrom = idx + 1
                        }
                    }
                    if (matchedIndices.size == texts.size) {
                        matchedIndices.sortedDescending().forEach { remainingTexts.removeAt(it) }
                        emitted += item
                    }
                }

                "function_call" -> {
                    val callId = item.stringOrNull("call_id")
                    val matchIndex = remainingCalls.indexOfFirst { it.id == callId }
                    if (matchIndex >= 0) {
                        remainingCalls.removeAt(matchIndex)
                        emitted += item
                    }
                }
            }
        }
        remainingReasoning.forEach { emitted += toResponsesFallbackItem(it) }
        remainingTexts.forEach { emitted += toResponsesFallbackItem(it) }
        remainingCalls.forEach { emitted += toResponsesFallbackItem(it) }
        return emitted
    }

    private fun toResponsesFallbackItem(part: MessagePart.ResponsePart): JsonObject =
        when (part) {
            is MessagePart.Reasoning -> {
                buildJsonObject {
                    put("type", "reasoning")
                    part.id?.let { put("id", it) }
                    part.encrypted?.let { put("encrypted_content", it) }
                    putJsonArray("summary") {
                        part.summary.orEmpty().forEach { text ->
                            addJsonObject {
                                put("type", "summary_text")
                                put("text", text)
                            }
                        }
                    }
                    if (part.content.isNotEmpty()) {
                        putJsonArray("content") {
                            part.content.forEach { text ->
                                addJsonObject {
                                    put("type", "reasoning_text")
                                    put("text", text)
                                }
                            }
                        }
                    }
                }
            }

            is MessagePart.Text -> {
                buildJsonObject {
                    put("type", "message")
                    put("role", "assistant")
                    putJsonArray("content") {
                        addJsonObject {
                            put("type", "output_text")
                            put("text", part.text)
                        }
                    }
                }
            }

            is MessagePart.Tool.Call -> {
                buildJsonObject {
                    put("type", "function_call")
                    put("call_id", part.id ?: Uuid.random().toString())
                    put("name", part.tool)
                    put("arguments", part.args)
                }
            }

            is MessagePart.Attachment -> {
                buildJsonObject {
                    put("type", "message")
                    put("role", "assistant")
                    putJsonArray("content") {
                        add(part.toResponsesInputContent())
                    }
                }
            }
        }

    private fun buildResponsesToolOutput(result: MessagePart.Tool.Result): JsonElement {
        val hasAttachment = result.parts.any { it is MessagePart.Attachment }
        if (!hasAttachment) {
            return JsonPrimitive(result.output)
        }
        return buildJsonArray {
            result.parts.forEach { part ->
                add(part.toResponsesInputContent())
            }
        }
    }

    private fun MessagePart.ContentPart.toResponsesInputContent(): JsonObject =
        when (this) {
            is MessagePart.Text -> {
                buildJsonObject {
                    put("type", "input_text")
                    put("text", text)
                }
            }

            is MessagePart.Attachment -> {
                buildJsonObject {
                    put("type", "input_image")
                    put("image_url", imageUrlOrDataUri())
                }
            }
        }

    private fun parseResponsesResponse(raw: String): Message.Assistant {
        val root = OPEN_AI_JSON.parseToJsonElement(raw).jsonObject
        val status = root.stringOrNull("status")?.lowercase()
        val errorMessage = root.extractErrorMessage()
        if (errorMessage != null || (status != null && status != "completed")) {
            val incompleteReason = (root["incomplete_details"] as? JsonObject)?.stringOrNull("reason")
            val detail = errorMessage ?: incompleteReason ?: "status=$status"
            throw LLMClientException(clientName, "Responses API failed ($status): $detail")
        }
        val output =
            root.arrayOrNull("output")?.mapNotNull { it as? JsonObject }
                ?: throw LLMClientException(clientName, "Empty output in response")
        if (output.isEmpty()) {
            throw LLMClientException(clientName, "Empty output in response")
        }
        val replayItems = mutableListOf<JsonObject>()
        val parts =
            buildList {
                output.forEach { item ->
                    when (item.stringOrNull("type")) {
                        "reasoning" -> {
                            replayItems += item
                            val content =
                                item.arrayOrNull("content").orEmpty().mapNotNull { entry ->
                                    (entry as? JsonObject)?.stringOrNull("text")
                                }
                            val summary =
                                item.arrayOrNull("summary").orEmpty().mapNotNull { entry ->
                                    (entry as? JsonObject)?.stringOrNull("text")
                                }
                            add(
                                MessagePart.Reasoning(
                                    content = content,
                                    summary = summary,
                                    encrypted = item.stringOrNull("encrypted_content"),
                                    id = item.stringOrNull("id"),
                                ),
                            )
                        }

                        "message" -> {
                            replayItems += item
                            item.extractOutputMessageTexts().forEach { text ->
                                add(MessagePart.Text(text))
                            }
                        }

                        "function_call" -> {
                            val callStatus = item.stringOrNull("status")?.lowercase()
                            if (callStatus != null && callStatus != "completed") {
                                throw LLMClientException(clientName, "Function call failed with status: $callStatus")
                            }
                            replayItems += item
                            add(
                                MessagePart.Tool.Call(
                                    id = item.stringOrNull("call_id"),
                                    tool = item.stringOrNull("name").orEmpty(),
                                    args = item.stringOrNull("arguments").orEmpty(),
                                ),
                            )
                        }

                        else -> Unit
                    }
                }
            }
        val usage = root["usage"] as? JsonObject
        val metadata =
            if (replayItems.isNotEmpty()) {
                buildJsonObject {
                    put(OPENAI_RESPONSES_REPLAY_ITEMS, JsonArray(replayItems))
                }
            } else {
                null
            }
        val metaInfo =
            ResponseMetaInfo.create(
                clock = KoogClock.System,
                totalTokensCount = usage?.intOrNull("total_tokens"),
                inputTokensCount = usage?.intOrNull("input_tokens"),
                outputTokensCount = usage?.intOrNull("output_tokens"),
                modelId = root.stringOrNull("model"),
                metadata = metadata,
            )
        return Message.Assistant(
            parts = parts,
            metaInfo = metaInfo,
            finishReason = status,
            rawResponse = root,
        )
    }

    private fun MessagePart.Attachment.imageUrlOrDataUri(): String {
        val image =
            source as? AttachmentSource.Image
                ?: throw LLMClientException(clientName, "Unsupported attachment source: ${source::class}")
        return when (val content = image.content) {
            is AttachmentContent.URL -> content.url
            is AttachmentContent.Binary -> "data:${image.mimeType};base64,${content.asBase64()}"
            else -> throw LLMClientException(clientName, "Unsupported image content: ${content::class}")
        }
    }

    private companion object {
        const val OPENAI_CLIENT_NAME = "OpenAILLMClient"
        const val DEFAULT_REQUEST_TIMEOUT_MS = 900_000L
        const val DEFAULT_CONNECT_TIMEOUT_MS = 60_000L
        const val DEFAULT_SOCKET_TIMEOUT_MS = 900_000L

        val OPEN_AI_JSON =
            Json {
                ignoreUnknownKeys = true
                isLenient = true
                encodeDefaults = true
                explicitNulls = false
            }

        val CHAT_RESERVED_FIELDS = setOf("model", "messages", "tools", "tool_choice", "stream", "stream_options", "n")
        val RESPONSES_BODY_OWNED_FIELDS = setOf("model", "input", "tools", "tool_choice", "store", "temperature", "user")
    }
}

private data class ResponsesRequestParams(
    val temperature: Double?,
    val maxTokens: Int?,
    val toolChoice: LLMParams.ToolChoice?,
    val additionalProperties: Map<String, JsonElement>,
)

private fun LLMParams.forResponses(): ResponsesRequestParams {
    val extra = additionalProperties.orEmpty()
    val reasoning = (extra["reasoning"] as? JsonObject).orEmpty().toMutableMap()
    extra["reasoning_effort"]?.let { reasoning["effort"] = it }
    val reasoningDisabled = reasoning["effort"] == JsonPrimitive("none")
    val properties = extra.filterKeys { it !in RESPONSES_RESERVED_FIELDS && (reasoningDisabled || it !in SAMPLING_FIELDS) }.toMutableMap()
    if (reasoning.isNotEmpty()) properties["reasoning"] = JsonObject(reasoning)
    if (maxTokens == null) {
        (extra["max_output_tokens"] ?: extra["max_completion_tokens"] ?: extra["max_tokens"])?.let {
            properties["max_output_tokens"] = it
        }
    }
    val include = properties["include"] as? JsonArray
    if (!reasoningDisabled && include != null && LOGPROBS_INCLUDE in include) {
        val filtered = include.filterNot { it == LOGPROBS_INCLUDE }
        if (filtered.isEmpty()) properties.remove("include") else properties["include"] = JsonArray(filtered)
    }
    return ResponsesRequestParams(
        temperature = temperature.takeIf { reasoningDisabled },
        maxTokens = maxTokens,
        toolChoice = toolChoice,
        additionalProperties = properties,
    )
}

private fun LLMParams.ToolChoice.toChatJson(): JsonElement =
    when (this) {
        LLMParams.ToolChoice.Auto -> {
            JsonPrimitive("auto")
        }

        LLMParams.ToolChoice.None -> {
            JsonPrimitive("none")
        }

        LLMParams.ToolChoice.Required -> {
            JsonPrimitive("required")
        }

        is LLMParams.ToolChoice.Named -> {
            buildJsonObject {
                put("type", "function")
                putJsonObject("function") {
                    put("name", name)
                }
            }
        }
    }

private fun LLMParams.ToolChoice.toResponsesJson(): JsonElement =
    when (this) {
        LLMParams.ToolChoice.Auto -> {
            JsonPrimitive("auto")
        }

        LLMParams.ToolChoice.None -> {
            JsonPrimitive("none")
        }

        LLMParams.ToolChoice.Required -> {
            JsonPrimitive("required")
        }

        is LLMParams.ToolChoice.Named -> {
            buildJsonObject {
                put("type", "function")
                put("name", name)
            }
        }
    }

private fun ToolDescriptor.toJsonSchema(): JsonObject =
    buildJsonObject {
        put("type", "object")
        putJsonObject("properties") {
            (requiredParameters + optionalParameters).forEach { parameter ->
                put(parameter.name, parameter.toJsonSchema())
            }
        }
        putJsonArray("required") {
            requiredParameters.forEach { add(it.name) }
        }
    }

private fun ToolParameterDescriptor.toJsonSchema(): JsonObject =
    buildJsonObject {
        if (description.isNotEmpty()) put("description", description)
        fillJsonSchema(type)
    }

private fun JsonObjectBuilder.fillJsonSchema(type: ToolParameterType) {
    when (type) {
        ToolParameterType.Boolean -> {
            put("type", "boolean")
        }

        ToolParameterType.Float -> {
            put("type", "number")
        }

        ToolParameterType.Integer -> {
            put("type", "integer")
        }

        ToolParameterType.String -> {
            put("type", "string")
        }

        ToolParameterType.Null -> {
            put("type", "null")
        }

        is ToolParameterType.Enum -> {
            put("type", "string")
            putJsonArray("enum") {
                type.entries.forEach { add(it) }
            }
        }

        is ToolParameterType.List -> {
            put("type", "array")
            putJsonObject("items") {
                fillJsonSchema(type.itemsType)
            }
        }

        is ToolParameterType.Object -> {
            put("type", "object")
            type.additionalProperties?.let { allowAdditional ->
                if (allowAdditional && type.additionalPropertiesType != null) {
                    putJsonObject("additionalProperties") {
                        fillJsonSchema(requireNotNull(type.additionalPropertiesType))
                    }
                } else {
                    put("additionalProperties", allowAdditional)
                }
            }
            putJsonObject("properties") {
                type.properties.forEach { property ->
                    put(property.name, property.toJsonSchema())
                }
            }
            putJsonArray("required") {
                type.requiredProperties.forEach { add(it) }
            }
        }

        is ToolParameterType.AnyOf -> {
            putJsonArray("anyOf") {
                type.types.forEach { candidate ->
                    add(candidate.toJsonSchema())
                }
            }
        }
    }
}

private fun JsonObject.extractOutputMessageTexts(): List<String> =
    arrayOrNull("content").orEmpty().mapNotNull { entry ->
        val content = entry as? JsonObject ?: return@mapNotNull null
        when (content.stringOrNull("type")) {
            "output_text", "text" -> content.stringOrNull("text")
            "refusal" -> content.stringOrNull("refusal")
            else -> null
        }
    }

private fun JsonObject.extractErrorMessage(): String? {
    val error = get("error") ?: return null
    if (error is JsonNull) return null
    return when (error) {
        is JsonPrimitive -> error.contentOrNull?.takeIf(String::isNotBlank)
        is JsonObject -> error.stringOrNull("message") ?: error.stringOrNull("code") ?: error.toString()
        else -> error.toString()
    }
}

private fun JsonObject.stringOrNull(key: String): String? =
    (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

private fun JsonObject.intOrNull(key: String): Int? =
    (get(key) as? JsonPrimitive)?.intOrNull

private fun JsonObject.arrayOrNull(key: String): JsonArray? = get(key) as? JsonArray

private fun Exception.withoutEchoedHeaders(headers: List<AiRequestHeader>): Exception {
    val causes = generateSequence<Throwable>(this) { it.cause }.take(16).toList()
    val http = causes.filterIsInstance<KoogHttpClientException>().firstOrNull()
    val body = http?.errorBody?.redactAiHeaderValues(headers)
    val messages = causes.mapNotNull(Throwable::message)
    val redacted = messages.map { it.redactAiHeaderValues(headers) }
    if (body == http?.errorBody && messages == redacted) return this
    val message = redacted.lastOrNull()
    // Koog logs exceptions and their causes, so propagate only the redacted response.
    return if (http != null) {
        KoogHttpClientException(http.clientName, http.statusCode, body, message.takeIf { body.isNullOrBlank() })
    } else {
        IllegalStateException(message)
    }
}

private fun Exception.rejectsEndpoint(endpoint: OpenAIEndpoint): Boolean {
    val error = generateSequence<Throwable>(this) { it.cause }.filterIsInstance<KoogHttpClientException>().firstOrNull() ?: return false
    val status = error.statusCode
    if (status == 405) return true
    if (status != 400 && status != 404 && status != 422) return false
    val body = error.errorBody.orEmpty().take(16_384)
    val objectBody = runCatching { Json.parseToJsonElement(body) as? JsonObject }.getOrNull()
    val details = objectBody?.get("error") as? JsonObject ?: objectBody
    val code = (details?.get("code") as? JsonPrimitive)?.contentOrNull?.lowercase()
    if (code == "model_not_found" || (details?.get("param") as? JsonPrimitive)?.contentOrNull == "model") return false
    if (code in setOf("unsupported_endpoint", "endpoint_not_found", "route_not_found")) return true
    val message = body.upstreamErrorMessage().trim().lowercase()
    if (status == 404 && (message in ROUTE_NOT_FOUND_MESSAGES || (message.startsWith("<") && "404 not found" in message))) return true
    val (path, name, alternativePath) =
        when (endpoint) {
            OpenAIEndpoint.Completions -> Triple("/chat/completions", "chat completions", "/responses")
            OpenAIEndpoint.Responses -> Triple("/responses", "responses api", "/chat/completions")
        }
    val prefix = """(?:/[a-z0-9._~-]+)*"""
    val requiresAlternate =
        path in message &&
            "not supported" in message &&
            Regex("""\bto use function tools,\s*use $prefix$alternativePath\b""").containsMatchIn(message)
    return Regex("""\b(?:cannot post|unrecognized request url \(post) $prefix$path\b""").containsMatchIn(message) ||
        Regex("""^(?:the )?(?:$prefix$path|$name)(?: endpoint)? is (?:not supported|not implemented)\b""").containsMatchIn(message) ||
        requiresAlternate
}

private val ROUTE_NOT_FOUND_MESSAGES = setOf("", "not found", "404", "404 not found", "404 page not found", "route not found")
private val SAMPLING_FIELDS = setOf("temperature", "top_p", "top_logprobs")
private val LOGPROBS_INCLUDE = JsonPrimitive("message.output_text.logprobs")
private val RESPONSES_RESERVED_FIELDS =
    setOf(
        "input",
        "background",
        "conversation",
        "previous_response_id",
        "store",
        "reasoning_effort",
        "reasoning",
        "max_output_tokens",
        "max_completion_tokens",
        "max_tokens",
        "seed",
        "frequency_penalty",
        "presence_penalty",
        "response_format",
        "logprobs",
    )
